# Instructions

- Following Playwright test failed.
- Explain why, be concise, respect Playwright best practices.
- Provide a snippet of code with the fix, if possible.

# Test info

- Name: tests/webclient/webclient.post-survival.spec.ts >> 기존 로그인 유지 세션: 다시 로그인하지 않아도 로그인 상태이고, 컷오버 전과 같은 화면이다
- Location: tests/webclient/webclient.post-survival.spec.ts:18:1

# Error details

```
Error: expect(locator).toHaveScreenshot(expected) failed

Locator: getByTestId('main-timetable')
  1117 pixels (ratio 0.01 of all image pixels) are different.

  Snapshot: main-created-timetable.png

Call log:
  - Expect "soft toHaveScreenshot(main-created-timetable.png)" with timeout 10000ms
    - verifying given screenshot expectation
  - waiting for getByTestId('main-timetable')
    - locator resolved to <div class="sc-bVHBsO bQMvIy" data-testid="main-timetable">…</div>
  - taking element screenshot
    - disabled all CSS animations
  - waiting for fonts to load...
  - fonts loaded
  - attempting scroll into view action
    - waiting for element to be stable
  - 1117 pixels (ratio 0.01 of all image pixels) are different.
  - waiting 100ms before taking screenshot
  - waiting for getByTestId('main-timetable')
    - locator resolved to <div class="sc-bVHBsO bQMvIy" data-testid="main-timetable">…</div>
  - taking element screenshot
    - disabled all CSS animations
  - waiting for fonts to load...
  - fonts loaded
  - attempting scroll into view action
    - waiting for element to be stable
  - captured a stable screenshot
  - 1117 pixels (ratio 0.01 of all image pixels) are different.

```

# Page snapshot

```yaml
- generic [ref=e3]:
  - banner [ref=e4]:
    - generic [ref=e5]:
      - link "SNUTT" [ref=e7] [cursor=pointer]:
        - /url: /
        - img [ref=e8]
        - heading "SNUTT" [level=1] [ref=e14]
      - generic [ref=e15]:
        - button [ref=e17]:
          - img [ref=e18] [cursor=pointer]
        - link "labwebrich님" [ref=e20] [cursor=pointer]:
          - /url: /mypage
  - main [ref=e21]:
    - generic [ref=e22]:
      - heading "마이페이지" [level=1] [ref=e23]
      - generic [ref=e24]:
        - generic [ref=e25]: 시간표 모드
        - button "실제 시간으로 보기" [ref=e26] [cursor=pointer]
      - generic [ref=e27]:
        - generic [ref=e28]: 비밀번호 관리
        - generic [ref=e29]:
          - textbox "현재 비밀번호" [ref=e30]
          - textbox "새 비밀번호" [ref=e31]
          - textbox "새 비밀번호 확인" [ref=e32]
          - button "변경하기" [disabled] [ref=e33]
      - generic [ref=e34]:
        - generic [ref=e35]: 페이스북
        - button "페이스북 연동하기" [ref=e36] [cursor=pointer]
      - generic [ref=e37]:
        - generic [ref=e38]: 구글
        - button "구글 연동하기" [ref=e39] [cursor=pointer]
      - generic [ref=e40]:
        - generic [ref=e41]: 카카오
        - button "카카오 연동하기" [ref=e42] [cursor=pointer]
      - generic [ref=e43]:
        - generic [ref=e44]: 로그아웃
        - button "로그아웃하기" [ref=e45] [cursor=pointer]
      - generic [ref=e46]:
        - generic [ref=e47]: 회원 탈퇴
        - button "탈퇴하기" [ref=e48] [cursor=pointer]
  - contentinfo [ref=e49]:
    - generic [ref=e50]:
      - link "WaffleStudio SNUTT 팀" [ref=e51] [cursor=pointer]:
        - /url: http://localhost:18080/member
      - link "SNUTT Github" [ref=e53] [cursor=pointer]:
        - /url: https://github.com/wafflestudio/snutt-webclient-v2
      - button "개발자 괴롭히기" [ref=e55] [cursor=pointer]
    - navigation [ref=e56]:
      - link "약관" [ref=e57] [cursor=pointer]:
        - /url: http://localhost:18080/terms_of_service
      - link "개인정보 처리방침" [ref=e59] [cursor=pointer]:
        - /url: http://localhost:18080/privacy_policy
```

# Test source

```ts
  106 | export const test = base.extend<Fixtures & Options>({
  107 |   native: ['android', { option: true }],
  108 | 
  109 |   diag: [
  110 |     async ({}, use, testInfo) => {
  111 |       const diag = new Diagnostics();
  112 |       startLive(testInfo);
  113 |       await use(diag);
  114 |       stopLive(testInfo.status);
  115 |       await testInfo.attach('diagnostics.json', {
  116 |         contentType: 'application/json',
  117 |         body: JSON.stringify(
  118 |           {
  119 |             consoleErrors: diag.consoleErrors,
  120 |             pageErrors: diag.pageErrors,
  121 |             failedRequests: diag.failedRequests,
  122 |             apiErrors: diag.apiErrors,
  123 |             truffleEvents: diag.truffleEvents,
  124 |           },
  125 |           null,
  126 |           2,
  127 |         ),
  128 |       });
  129 |       const expected = diag.expectedFailures().map((e) => ({ method: e.method, path: new URL(e.url).pathname, status: e.status, errcode: e.errcode }));
  130 |       if (expected.length || diag.declared.length) appendExpected([...expected, ...diag.declared]);
  131 |       // v2 에서는 브라우저가 직접 받은 응답만으로도 판정한다. (SSR 구간은 랩 트래픽 분석이 본다)
  132 |       if (IS_POST) {
  133 |         expect.soft(diag.violations(), '브라우저가 받은 5xx · 404/405 · errcode 8192~8194').toEqual([]);
  134 |         expect.soft(diag.truffleEvents.length, '클라이언트가 에러 수집 서버로 보내려던 이벤트 수').toBe(0);
  135 |       }
  136 |     },
  137 |     { auto: true },
  138 |   ],
  139 | 
  140 |   context: async ({ context, diag }, use) => {
  141 |     await diag.track(context);
  142 |     await use(context);
  143 |   },
  144 | 
  145 |   newContext: async ({ browser, diag, contextOptions }, use) => {
  146 |     const opened: BrowserContext[] = [];
  147 |     await use(async (options = {}) => {
  148 |       const context = await (browser as Browser).newContext({ ...contextOptions, ...options });
  149 |       await diag.track(context);
  150 |       opened.push(context);
  151 |       return context;
  152 |     });
  153 |     for (const c of opened) await c.close().catch(() => {});
  154 |   },
  155 | 
  156 |   ref: async ({}, use, testInfo) => {
  157 |     await use(new Ref(testInfo.project.name));
  158 |   },
  159 | });
  160 | 
  161 | export { expect };
  162 | 
  163 | export type ExpectedFailure = { method: string; path: string; status: number; errcode?: number };
  164 | export const expectedFile = () => path.join(STATE_DIR, 'expected', `${STAGE}-${APPS_TAG}.json`);
  165 | function appendExpected(list: ExpectedFailure[]) {
  166 |   const file = expectedFile();
  167 |   const prev: ExpectedFailure[] = fs.existsSync(file) ? JSON.parse(fs.readFileSync(file, 'utf8')) : [];
  168 |   fs.mkdirSync(path.dirname(file), { recursive: true });
  169 |   fs.writeFileSync(file, JSON.stringify([...prev, ...list], null, 2));
  170 | }
  171 | 
  172 | /**
  173 |  * 읽기 전용 화면의 기준값.
  174 |  * pre: 저장만 한다. post: 저장된 값과 같아야 한다. mock: 붙이기만 한다.
  175 |  */
  176 | export class Ref {
  177 |   constructor(private project: string) {}
  178 | 
  179 |   private textFile(name: string) {
  180 |     return path.join(STATE_DIR, 'text', this.project, `${name}.txt`);
  181 |   }
  182 | 
  183 |   /** 화면 글자를 그대로 비교한다. 픽셀 비교가 놓치는 한두 글자 차이를 잡는다. */
  184 |   async text(name: string, target: Locator) {
  185 |     await expect(target).toBeVisible();
  186 |     const actual = normalize(await target.innerText());
  187 |     await test.info().attach(`${name}.txt`, { contentType: 'text/plain', body: actual });
  188 |     const file = this.textFile(name);
  189 |     if (STAGE === 'pre') {
  190 |       fs.mkdirSync(path.dirname(file), { recursive: true });
  191 |       fs.writeFileSync(file, actual);
  192 |     } else if (IS_POST) {
  193 |       expect(fs.existsSync(file), `pre 단계의 기준 글자가 없다: ${file}`).toBe(true);
  194 |       // 기준과 다르면 실패로 남기되, 같은 테스트의 나머지 기능 확인은 계속한다
  195 |       expect.soft(actual, `'${name}' 화면 글자가 컷오버 전과 같아야 한다`).toBe(fs.readFileSync(file, 'utf8'));
  196 |     }
  197 |   }
  198 | 
  199 |   /** 스크린샷 비교. 기준 파일은 playwright.config.ts 의 snapshotPathTemplate(.state/shots)에 쌓인다. */
  200 |   async shot(name: string, target: Page | Locator, options: { mask?: Locator[]; fullPage?: boolean } = {}) {
  201 |     const page = 'page' in target ? target.page() : target;
  202 |     await page.evaluate(() => document.fonts.ready);
  203 |     if (STAGE === 'pre') {
  204 |       await withoutLive(() => expect(target as Page).toHaveScreenshot(`${name}.png`, { animations: 'disabled', caret: 'hide', ...options }));
  205 |     } else if (IS_POST) {
> 206 |       await withoutLive(() => expect.soft(target as Page).toHaveScreenshot(`${name}.png`, { animations: 'disabled', caret: 'hide', ...options }));
      |                                                           ^ Error: expect(locator).toHaveScreenshot(expected) failed
  207 |     } else {
  208 |       const body = await target.screenshot({ animations: 'disabled', caret: 'hide', ...options });
  209 |       await test.info().attach(`${name}.png`, { contentType: 'image/png', body });
  210 |     }
  211 |   }
  212 | }
  213 | 
  214 | const normalize = (s: string) =>
  215 |   s
  216 |     .split('\n')
  217 |     .map((l) => l.replace(/\s+/g, ' ').trim())
  218 |     .filter(Boolean)
  219 |     .join('\n');
  220 | 
  221 | /** 실패 여부와 무관하게 "사용자가 지금 보는 화면"을 리포트에 남긴다. */
  222 | export async function attachScreen(page: Page, name: string) {
  223 |   await test.info().attach(`${name}.png`, { contentType: 'image/png', body: await page.screenshot({ fullPage: true }) });
  224 |   await test.info().attach(`${name}.txt`, {
  225 |     contentType: 'text/plain',
  226 |     body: normalize(await page.locator('body').innerText().catch(() => '(본문 없음)')),
  227 |   });
  228 | }
  229 | 
```