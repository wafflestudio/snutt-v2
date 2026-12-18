# Instructions

- Following Playwright test failed.
- Explain why, be concise, respect Playwright best practices.
- Provide a snippet of code with the fix, if possible.

# Test info

- Name: tests/ev-web/ev.post-survival.spec.ts >> 기존 세션: 컷오버 전과 같은 화면이고 내 강의평·좋아요가 그대로다
- Location: tests/ev-web/ev.post-survival.spec.ts:15:1

# Error details

```
Error: 'main-tags' 화면 글자가 컷오버 전과 같아야 한다

expect(received).toBe(expected) // Object.is equality

- Expected  - 0
+ Received  + 1

  강의평 둘러보기
  내가 남긴 강의평
  최신
+ 교양
  추천
  명강
  꿀강
  고진감래
  최근 등록된 강의평
```

# Page snapshot

```yaml
- generic [active] [ref=e1]:
  - generic [ref=e3]:
    - banner [ref=e4]:
      - button [ref=e6]:
        - img [ref=e7]
      - generic [ref=e9]:
        - heading "강의평" [level=1] [ref=e10]
        - button [ref=e11]:
          - img [ref=e12]
    - generic [ref=e14]:
      - generic [ref=e15]:
        - generic [ref=e16]:
          - heading "선형대수학" [level=1] [ref=e17]
          - heading "한선형 / 3학점 (전선)" [level=2] [ref=e18]
        - generic [ref=e19]:
          - generic [ref=e20]:
            - img [ref=e21]
            - heading "4.0" [level=1] [ref=e23]
          - paragraph [ref=e24]: 2개의 강의평
      - generic [ref=e25]:
        - button [ref=e28]:
          - img [ref=e29]
        - generic [ref=e32]:
          - img [ref=e34]
          - generic [ref=e41]: 강의력
          - generic [ref=e42]: 성적 만족도
          - generic [ref=e43]: 수라밸
          - generic [ref=e44]: 얻어가는 것
        - generic [ref=e45]:
          - generic [ref=e47]:
            - generic [ref=e49]:
              - generic [ref=e50]:
                - img [ref=e51]
                - img [ref=e53]
                - img [ref=e55]
                - img [ref=e57]
                - img [ref=e59]
              - paragraph [ref=e62]: 2019년 1학기
              - img [ref=e65]
              - img [ref=e71]
            - paragraph [ref=e76]: "[컷오버 android mxsx5saw] 컷오버 E2E 가 남긴 강의평입니다. 서른 글자 제한을 넘기려고 조금 길게 씁니다."
            - generic [ref=e77]:
              - paragraph [ref=e78]: 강의평이 도움이 되었나요?
              - button "0" [ref=e79]:
                - img [ref=e80]
                - text: "0"
          - generic [ref=e83]:
            - generic [ref=e85]:
              - generic [ref=e86]:
                - img [ref=e87]
                - img [ref=e89]
                - img [ref=e91]
                - img [ref=e93]
                - img [ref=e95]
              - paragraph [ref=e98]: 2019년 1학기
              - img [ref=e100]
              - img [ref=e105]
              - img [ref=e111]
            - paragraph [ref=e116]: 예전 snuev에서 넘어온 강의평입니다. 선형대수 기본기를 다지기 좋습니다.
            - generic [ref=e117]:
              - paragraph [ref=e118]: 강의평이 도움이 되었나요?
              - button "1" [ref=e119]:
                - img [ref=e120]
                - text: "1"
  - generic:
    - generic:
      - generic:
        - generic: 이 강의평을 삭제하시겠습니까?
        - generic:
          - button "취소"
          - button "삭제"
    - generic:
      - generic:
        - generic: 강의평 신고
        - generic:
          - generic: 강의평 신고 사유를 적어주세요.
          - textbox
        - generic:
          - button "취소"
          - button "신고" [disabled]
  - alert [ref=e122]: 강의평
```

# Test source

```ts
  95  |   /** 진단이 붙은 새 컨텍스트를 만든다. 테스트가 끝나면 닫힌다. */
  96  |   newContext: (options?: BrowserContextOptions) => Promise<BrowserContext>;
  97  |   /** pre 에서 기준을 남기고 post 에서 그것과 비교한다. */
  98  |   ref: Ref;
  99  | };
  100 | 
  101 | type Options = {
  102 |   /** 웹뷰 프로젝트가 흉내 내는 네이티브 컨테이너 */
  103 |   native: Native;
  104 | };
  105 | 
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
> 195 |       expect.soft(actual, `'${name}' 화면 글자가 컷오버 전과 같아야 한다`).toBe(fs.readFileSync(file, 'utf8'));
      |                                                             ^ Error: 'main-tags' 화면 글자가 컷오버 전과 같아야 한다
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
  206 |       await withoutLive(() => expect.soft(target as Page).toHaveScreenshot(`${name}.png`, { animations: 'disabled', caret: 'hide', ...options }));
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