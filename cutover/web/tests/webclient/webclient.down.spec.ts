/**
 * down (랩 phase down, 이관 중): 저장된 세션으로 다시 열었을 때 사용자가 보는 화면을 남긴다.
 * 판정은 하나뿐이다: 토큰을 잃으면(로그아웃되면) 안 된다. 화면 자체는 기록만 한다.
 */
import { attachScreen, expect, test } from '../../lib/fixtures';
import { loadJson, requireStorage, restoreSessionStorage } from '../../lib/state';
import { WebClient } from '../../lib/webclient';
import type { WebCreated } from './shared';

const SETTLE_MS = 15_000;

async function observe(wc: WebClient, name: string) {
  await wc.goto('/');
  // 서버가 없으니 화면이 "끝나는" 신호가 없다. 정해진 시간 동안 기다린 뒤의 모습을 남긴다.
  await wc.page.waitForTimeout(SETTLE_MS);
  await attachScreen(wc.page, name);
  const seen = {
    landing: await wc.landing.count(),
    wrongTokenDialog: await wc.wrongTokenDialog.count(),
    mainReady: await wc.id('course-book-select').count(),
    spinner: await wc.page.locator('svg circle').count(),
  };
  await test.info().attach(`${name}-observed.json`, { contentType: 'application/json', body: JSON.stringify(seen, null, 2) });
  return seen;
}

test('로그인 유지(localStorage) 사용자가 이관 중에 새로고침해도 토큰이 남는다', async ({ newContext }) => {
  const created = loadJson<WebCreated>('webclient/created.json');
  const page = await (await newContext({ storageState: requireStorage('webclient-main') })).newPage();
  const wc = new WebClient(page);
  const seen = await observe(wc, 'down-main');
  expect((await wc.storedToken()).local, '저장된 토큰이 그대로 있어야 한다').toBe(created.token);
  expect(seen.landing, '랜딩(로그인) 화면으로 떨어지면 안 된다').toBe(0);
  // 다시 한 번: 이관 중 사용자가 여러 번 새로고침해도 마찬가지여야 한다
  await page.reload();
  await page.waitForTimeout(3_000);
  expect((await wc.storedToken()).local).toBe(created.token);
});

test('로그인 유지를 안 한 탭(sessionStorage)도 이관 중 새로고침에 토큰이 남는다', async ({ newContext }) => {
  const context = await newContext();
  await restoreSessionStorage(context, 'webclient-session');
  const wc = new WebClient(await context.newPage());
  const seen = await observe(wc, 'down-session');
  expect((await wc.storedToken()).session, 'sessionStorage 토큰이 남아 있어야 한다').toBeTruthy();
  expect(seen.landing).toBe(0);
});
