import fs from 'node:fs';
import path from 'node:path';
import { test as base, expect, type Browser, type BrowserContext, type BrowserContextOptions, type Locator, type Page } from '@playwright/test';
import { APPS_TAG, LAB_API_URL, STAGE, STATE_DIR, STUB_API_URL, TRUFFLE_HOST } from './env';
import type { Native } from './native';
import { startLive, stopLive, watchPage, withoutLive } from './live';

type ApiError = { method: string; url: string; status: number; errcode?: number; body?: string; at: number };

/** 테스트 한 건 동안 브라우저에서 관찰한 것. 리포트에 diagnostics.json 으로 붙는다. */
export class Diagnostics {
  consoleErrors: string[] = [];
  pageErrors: string[] = [];
  failedRequests: { method: string; url: string; failure: string }[] = [];
  apiErrors: ApiError[] = [];
  /** 클라이언트가 Truffle(에러 수집)로 보내려던 이벤트. 실제 전송은 막는다. */
  truffleEvents: string[] = [];
  private allowed: ((e: ApiError) => boolean)[] = [];

  /**
   * 테스트가 일부러 낸 실패 응답(예: 탈퇴한 계정으로 로그인)을 위반에서 뺀다.
   * 뺀 응답은 .state/expected/<stage>-<앱 묶음>.json 에 남겨 트래픽 판정에서도 같은 건수만큼 뺀다.
   */
  expectFailure(method: string, path: RegExp, statuses: number[], { errcode, after }: { errcode?: number; after?: number } = {}) {
    this.allowed.push(
      (e) =>
        e.method === method &&
        path.test(new URL(e.url).pathname) &&
        statuses.includes(e.status) &&
        (errcode === undefined || e.errcode === errcode) &&
        (after === undefined || e.at >= after),
    );
  }

  /** 관찰 여부와 상관없이 트래픽 판정에서 정확히 한 건을 빼 줄 예상 실패 (브라우저가 응답 본문을 못 읽고 지나간 경우 대비) */
  declared: ExpectedFailure[] = [];

  /**
   * 동작 하나가 확정적으로 부르는 실패 응답 한 건. 화면 판정에서는 빼고, 트래픽 판정에서는 딱 한 건을 뺀다.
   * (같은 응답을 관찰해도 두 번 세지 않는다)
   */
  declareFailure(method: string, pathname: string, status: number, errcode?: number) {
    this.declared.push({ method, path: pathname, status, errcode });
    this.allowedSilently.push((e) => e.method === method && new URL(e.url).pathname === pathname && e.status === status && (errcode === undefined || e.errcode === errcode));
  }
  private allowedSilently: ((e: ApiError) => boolean)[] = [];

  expectedFailures(): ApiError[] {
    return this.apiErrors.filter((e) => this.allowed.some((ok) => ok(e)));
  }

  /** v2 에서 하나도 없어야 하는 응답: 5xx, 404/405, 인증 errcode 8192~8194 */
  violations(): ApiError[] {
    return this.apiErrors
      .filter((e) => e.status >= 500 || e.status === 404 || e.status === 405 || (e.errcode !== undefined && e.errcode >= 8192 && e.errcode <= 8194))
      .filter((e) => !this.allowed.some((ok) => ok(e)) && !this.allowedSilently.some((ok) => ok(e)));
  }

  async track(context: BrowserContext) {
    await context.route(
      (url) => url.hostname === TRUFFLE_HOST,
      async (route) => {
        this.truffleEvents.push(route.request().postData() ?? '');
        await route.fulfill({ status: 200, contentType: 'application/json', body: '{}' });
      },
    );
    context.on('console', (msg) => {
      if (msg.type() === 'error') this.consoleErrors.push(msg.text());
    });
    context.on('weberror', (err) => this.pageErrors.push(String(err.error())));
    context.on('page', watchPage);
    context.on('requestfailed', (req) => {
      this.failedRequests.push({ method: req.method(), url: req.url(), failure: req.failure()?.errorText ?? '' });
    });
    context.on('response', async (res) => {
      if (res.status() < 400) return;
      const url = res.url();
      const isApi = url.startsWith(LAB_API_URL) || url.startsWith(STUB_API_URL) || /\/(v1|ev-service|api)\//.test(new URL(url).pathname);
      if (!isApi) return;
      const body = await res.text().catch(() => '');
      let errcode: number | undefined;
      try {
        const json = JSON.parse(body);
        errcode = json?.errcode ?? json?.errCode;
      } catch {
        /* JSON 이 아닌 본문 */
      }
      this.apiErrors.push({ method: res.request().method(), url, status: res.status(), errcode, body: body.slice(0, 500), at: Date.now() });
    });
  }
}

type Fixtures = {
  diag: Diagnostics;
  /** 진단이 붙은 새 컨텍스트를 만든다. 테스트가 끝나면 닫힌다. */
  newContext: (options?: BrowserContextOptions) => Promise<BrowserContext>;
  /** pre 에서 기준을 남기고 post 에서 그것과 비교한다. */
  ref: Ref;
};

type Options = {
  /** 웹뷰 프로젝트가 흉내 내는 네이티브 컨테이너 */
  native: Native;
};

export const test = base.extend<Fixtures & Options>({
  native: ['android', { option: true }],

  diag: [
    async ({}, use, testInfo) => {
      const diag = new Diagnostics();
      startLive(testInfo);
      await use(diag);
      stopLive(testInfo.status);
      await testInfo.attach('diagnostics.json', {
        contentType: 'application/json',
        body: JSON.stringify(
          {
            consoleErrors: diag.consoleErrors,
            pageErrors: diag.pageErrors,
            failedRequests: diag.failedRequests,
            apiErrors: diag.apiErrors,
            truffleEvents: diag.truffleEvents,
          },
          null,
          2,
        ),
      });
      const expected = diag.expectedFailures().map((e) => ({ method: e.method, path: new URL(e.url).pathname, status: e.status, errcode: e.errcode }));
      if (expected.length || diag.declared.length) appendExpected([...expected, ...diag.declared]);
      // v2 에서는 브라우저가 직접 받은 응답만으로도 판정한다. (SSR 구간은 랩 트래픽 분석이 본다)
      if (STAGE === 'post') {
        expect.soft(diag.violations(), '브라우저가 받은 5xx · 404/405 · errcode 8192~8194').toEqual([]);
        expect.soft(diag.truffleEvents.length, '클라이언트가 에러 수집 서버로 보내려던 이벤트 수').toBe(0);
      }
    },
    { auto: true },
  ],

  context: async ({ context, diag }, use) => {
    await diag.track(context);
    await use(context);
  },

  newContext: async ({ browser, diag, contextOptions }, use) => {
    const opened: BrowserContext[] = [];
    await use(async (options = {}) => {
      const context = await (browser as Browser).newContext({ ...contextOptions, ...options });
      await diag.track(context);
      opened.push(context);
      return context;
    });
    for (const c of opened) await c.close().catch(() => {});
  },

  ref: async ({}, use, testInfo) => {
    await use(new Ref(testInfo.project.name));
  },
});

export { expect };

export type ExpectedFailure = { method: string; path: string; status: number; errcode?: number };
export const expectedFile = () => path.join(STATE_DIR, 'expected', `${STAGE}-${APPS_TAG}.json`);
function appendExpected(list: ExpectedFailure[]) {
  const file = expectedFile();
  const prev: ExpectedFailure[] = fs.existsSync(file) ? JSON.parse(fs.readFileSync(file, 'utf8')) : [];
  fs.mkdirSync(path.dirname(file), { recursive: true });
  fs.writeFileSync(file, JSON.stringify([...prev, ...list], null, 2));
}

/**
 * 읽기 전용 화면의 기준값.
 * pre: 저장만 한다. post: 저장된 값과 같아야 한다. mock: 붙이기만 한다.
 */
export class Ref {
  constructor(private project: string) {}

  private textFile(name: string) {
    return path.join(STATE_DIR, 'text', this.project, `${name}.txt`);
  }

  /** 화면 글자를 그대로 비교한다. 픽셀 비교가 놓치는 한두 글자 차이를 잡는다. */
  async text(name: string, target: Locator) {
    await expect(target).toBeVisible();
    const actual = normalize(await target.innerText());
    await test.info().attach(`${name}.txt`, { contentType: 'text/plain', body: actual });
    const file = this.textFile(name);
    if (STAGE === 'pre') {
      fs.mkdirSync(path.dirname(file), { recursive: true });
      fs.writeFileSync(file, actual);
    } else if (STAGE === 'post') {
      expect(fs.existsSync(file), `pre 단계의 기준 글자가 없다: ${file}`).toBe(true);
      // 기준과 다르면 실패로 남기되, 같은 테스트의 나머지 기능 확인은 계속한다
      expect.soft(actual, `'${name}' 화면 글자가 컷오버 전과 같아야 한다`).toBe(fs.readFileSync(file, 'utf8'));
    }
  }

  /** 스크린샷 비교. 기준 파일은 playwright.config.ts 의 snapshotPathTemplate(.state/shots)에 쌓인다. */
  async shot(name: string, target: Page | Locator, options: { mask?: Locator[]; fullPage?: boolean } = {}) {
    const page = 'page' in target ? target.page() : target;
    await page.evaluate(() => document.fonts.ready);
    if (STAGE === 'pre') {
      await withoutLive(() => expect(target as Page).toHaveScreenshot(`${name}.png`, { animations: 'disabled', caret: 'hide', ...options }));
    } else if (STAGE === 'post') {
      await withoutLive(() => expect.soft(target as Page).toHaveScreenshot(`${name}.png`, { animations: 'disabled', caret: 'hide', ...options }));
    } else {
      const body = await target.screenshot({ animations: 'disabled', caret: 'hide', ...options });
      await test.info().attach(`${name}.png`, { contentType: 'image/png', body });
    }
  }
}

const normalize = (s: string) =>
  s
    .split('\n')
    .map((l) => l.replace(/\s+/g, ' ').trim())
    .filter(Boolean)
    .join('\n');

/** 실패 여부와 무관하게 "사용자가 지금 보는 화면"을 리포트에 남긴다. */
export async function attachScreen(page: Page, name: string) {
  await test.info().attach(`${name}.png`, { contentType: 'image/png', body: await page.screenshot({ fullPage: true }) });
  await test.info().attach(`${name}.txt`, {
    contentType: 'text/plain',
    body: normalize(await page.locator('body').innerText().catch(() => '(본문 없음)')),
  });
}
