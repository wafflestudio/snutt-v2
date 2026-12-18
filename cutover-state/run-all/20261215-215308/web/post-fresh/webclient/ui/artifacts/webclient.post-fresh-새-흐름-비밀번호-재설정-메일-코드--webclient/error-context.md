# Instructions

- Following Playwright test failed.
- Explain why, be concise, respect Playwright best practices.
- Provide a snippet of code with the fix, if possible.

# Test info

- Name: tests/webclient/webclient.post-fresh.spec.ts >> 새 흐름: 비밀번호 재설정(메일 코드)
- Location: tests/webclient/webclient.post-fresh.spec.ts:80:1

# Error details

```
Error: expect(locator).toHaveText(expected) failed

Locator:  getByTestId('login-reset-password-info')
Expected: "인증코드를 입력해주세요."
Received: "아래 이메일로 인증코드를 전송합니다."
Timeout:  10000ms

Call log:
  - Expect "toHaveText" with timeout 10000ms
  - waiting for getByTestId('login-reset-password-info')
    24 × locator resolved to <p class="sc-leSCGb jIlSnU" data-testid="login-reset-password-info">아래 이메일로 인증코드를 전송합니다.</p>
       - unexpected value "아래 이메일로 인증코드를 전송합니다."

```

```yaml
- paragraph: 아래 이메일로 인증코드를 전송합니다.
```

# Test source

```ts
  1   | /**
  2   |  * PC 웹(snutt-webclient) 화면 조작. 셀렉터는 배포 ref 의 e2e/ 스펙과 소스의 data-testid 를 따른다.
  3   |  * 랩 스펙과 mock 스펙이 같은 함수를 쓰므로, mock 에서 통과하면 셀렉터와 흐름은 검증된 것이다.
  4   |  */
  5   | import { expect, type Locator, type Page, type Request } from '@playwright/test';
  6   | 
  7   | export const TOKEN_KEY = 'snutt_token';
  8   | 
  9   | export class WebClient {
  10  |   constructor(readonly page: Page) {}
  11  | 
  12  |   id = (testId: string) => this.page.getByTestId(testId);
  13  | 
  14  |   // ---- 공통 -----------------------------------------------------------------
  15  |   get myInfo() {
  16  |     return this.id('layout-my-info');
  17  |   }
  18  |   get wrongTokenDialog() {
  19  |     return this.id('wrong-token-dialog-logout');
  20  |   }
  21  |   get landing() {
  22  |     return this.id('landing');
  23  |   }
  24  | 
  25  |   async goto(path = '/') {
  26  |     await this.page.goto(path);
  27  |   }
  28  | 
  29  |   /** 로그인된 메인 화면이 끝까지 그려졌는지. 무한 스피너면 여기서 실패한다. */
  30  |   async expectMainReady(localIdOrLabel?: string | RegExp) {
  31  |     await expect(this.landing, '로그인 상태여야 한다(랜딩 화면이 보이면 토큰을 잃은 것)').toHaveCount(0);
  32  |     await expect(this.id('course-book-select'), '학기 목록이 떠야 한다(안 뜨면 첫 화면 스피너에서 멈춘 것)').toBeVisible({ timeout: 20_000 });
  33  |     await expect(this.id('main-timetable').or(this.id('mt-empty-create-timetable')).first()).toBeVisible();
  34  |     if (localIdOrLabel) await expect(this.myInfo).toHaveText(typeof localIdOrLabel === 'string' ? `${localIdOrLabel}님` : localIdOrLabel);
  35  |     await expect(this.wrongTokenDialog, '"인증정보가 올바르지 않아요" 대화상자가 뜨면 안 된다').toHaveCount(0);
  36  |   }
  37  | 
  38  |   async storedToken() {
  39  |     return this.page.evaluate((k) => ({ local: localStorage.getItem(k), session: sessionStorage.getItem(k) }), TOKEN_KEY);
  40  |   }
  41  | 
  42  |   // ---- 랜딩 -----------------------------------------------------------------
  43  |   async login(id: string, password: string, { keep }: { keep: boolean }) {
  44  |     await expect(this.landing).toBeVisible();
  45  |     await this.id('id-input').fill(id);
  46  |     await this.id('password-input').fill(password);
  47  |     const keepBox = this.page.locator('#keepSignIn');
  48  |     if ((await keepBox.isChecked()) !== keep) await keepBox.click();
  49  |     const res = this.page.waitForResponse((r) => r.request().method() === 'POST' && r.url().includes('/v1/auth/login_local'));
  50  |     await this.id('local-signin-button').click();
  51  |     return res;
  52  |   }
  53  | 
  54  |   async signup({ id, password, email }: { id: string; password: string; email: string }) {
  55  |     await this.id('login-signup-link').click();
  56  |     await this.id('signup-id').fill(id);
  57  |     await this.id('signup-pw').fill(password);
  58  |     await this.id('signup-pwc').fill(password);
  59  |     await this.id('signup-email').fill(email);
  60  |     await this.id('signup-submit').click();
  61  |   }
  62  | 
  63  |   async findId(email: string) {
  64  |     await this.id('login-find-id').click();
  65  |     await this.id('login-find-id-email').fill(email);
  66  |     await this.id('login-find-id-submit').click();
  67  |     return this.id('login-find-id-result');
  68  |   }
  69  | 
  70  |   /** 비밀번호 재설정 4단계. code 는 메일이 온 뒤에 불린다. */
  71  |   async resetPassword(userId: string, getCode: () => Promise<string>, newPassword: string) {
  72  |     const info = this.id('login-reset-password-info');
  73  |     const input = this.id('login-reset-password-input');
  74  |     const cta = this.id('login-reset-password-cta');
  75  |     await this.id('login-reset-password').click();
  76  |     await expect(info).toHaveText('아래에 아이디를 입력해 주세요.');
  77  |     await input.fill(userId);
  78  |     await cta.click();
  79  |     await expect(info).toHaveText('아래 이메일로 인증코드를 전송합니다.');
  80  |     await cta.click();
> 81  |     await expect(info).toHaveText('인증코드를 입력해주세요.');
      |                        ^ Error: expect(locator).toHaveText(expected) failed
  82  |     await input.fill(await getCode());
  83  |     await cta.click();
  84  |     await expect(info).toHaveText('새 비밀번호를 입력해주세요.');
  85  |     await input.fill(newPassword);
  86  |     await cta.click();
  87  |     await expect(info).toHaveText('비밀번호가 재설정되었습니다.');
  88  |     await cta.click();
  89  |   }
  90  | 
  91  |   // ---- 학기 / 시간표 탭 -----------------------------------------------------
  92  |   get tabs() {
  93  |     return this.id('mt-tab');
  94  |   }
  95  |   tab(title: string) {
  96  |     return this.tabs.filter({ has: this.page.getByText(title, { exact: true }) });
  97  |   }
  98  | 
  99  |   async currentCourseBook() {
  100 |     return this.id('course-book-select').inputValue();
  101 |   }
  102 | 
  103 |   async createTimetable(title: string) {
  104 |     const created = this.page.waitForResponse((r) => r.request().method() === 'POST' && /\/v1\/tables\/?$/.test(new URL(r.url()).pathname));
  105 |     await (await this.id('mt-empty-create-timetable').isVisible() ? this.id('mt-empty-create-timetable') : this.id('mt-create-timetable')).click();
  106 |     await this.id('mt-create-timetable-title').fill(title);
  107 |     await this.id('mt-create-timetable-confirm').click();
  108 |     expect((await created).ok(), '시간표 생성 응답').toBe(true);
  109 |     await expect(this.id('mt-create-timetable-title')).toHaveCount(0);
  110 |   }
  111 | 
  112 |   async selectTimetable(title: string) {
  113 |     const tab = this.tab(title);
  114 |     if ((await tab.getAttribute('aria-selected')) !== 'true') await tab.click();
  115 |     await expect(tab).toHaveAttribute('aria-selected', 'true');
  116 |   }
  117 | 
  118 |   async renameTimetable(from: string, to: string) {
  119 |     await this.selectTimetable(from);
  120 |     await this.tab(from).getByText(from, { exact: true }).click();
  121 |     await this.id('mt-tt-change-name-input').fill(to);
  122 |     const res = this.page.waitForResponse((r) => r.request().method() === 'PUT' && /\/v1\/tables\/[^/]+$/.test(r.url()));
  123 |     await this.id('mt-tt-change-name-submit').click();
  124 |     expect((await res).ok(), '시간표 이름 변경 응답').toBe(true);
  125 |   }
  126 | 
  127 |   async deleteTimetable(title: string) {
  128 |     await this.selectTimetable(title);
  129 |     await this.tab(title).getByTestId('mt-tab-delete').click();
  130 |     await this.id('mt-tt-delete-input').fill(title);
  131 |     const res = this.page.waitForResponse((r) => r.request().method() === 'DELETE' && /\/v1\/tables\/[^/]+$/.test(r.url()));
  132 |     await this.id('mt-tt-delete-submit').click();
  133 |     const response = await res;
  134 |     expect(response.ok(), '시간표 삭제 응답').toBe(true);
  135 |     return new URL(response.url()).pathname;
  136 |   }
  137 | 
  138 |   // ---- 강의 목록 ------------------------------------------------------------
  139 |   get listItems() {
  140 |     return this.id('main-lecture-listitem');
  141 |   }
  142 |   listItem(title: string) {
  143 |     return this.listItems.filter({ has: this.page.getByTestId('main-lecture-listitem-title').getByText(title, { exact: true }) });
  144 |   }
  145 |   timetableLecture(title: string) {
  146 |     return this.id('main-timetable-lecture').filter({ hasText: title });
  147 |   }
  148 | 
  149 |   async openTab(tab: 'current' | 'result' | 'bookmark') {
  150 |     await this.id(`ml-${tab}-tab`).click();
  151 |     await expect(this.id(`ml-${tab}-tab`)).toHaveAttribute('aria-selected', 'true');
  152 |   }
  153 | 
  154 |   /** 검색하고 검색 요청 본문을 돌려준다 */
  155 |   async search(query: string): Promise<Request> {
  156 |     await this.id('main-searchbar-input').fill(query);
  157 |     const req = this.page.waitForRequest((r) => r.method() === 'POST' && r.url().includes('/v1/search_query'));
  158 |     await this.id('main-searchbar-search').click();
  159 |     const request = await req;
  160 |     await expect(this.id('ml-result-tab')).toHaveAttribute('aria-selected', 'true');
  161 |     return request;
  162 |   }
  163 | 
  164 |   /** 상세조건 대화상자에서 체크박스 하나를 켜고 검색한다. 켠 항목 이름과 요청을 돌려준다. */
  165 |   async searchWithFirstFilter(): Promise<{ label: string; request: Request }> {
  166 |     await this.id('layout-searchbar-filter-button').click();
  167 |     await expect(this.page.getByText('상세조건 설정')).toBeVisible();
  168 |     const label = this.page.locator('label:has(input[type=checkbox]:not([data-testid]))').first();
  169 |     const text = (await label.innerText()).trim();
  170 |     await label.locator('input').check();
  171 |     const req = this.page.waitForRequest((r) => r.method() === 'POST' && r.url().includes('/v1/search_query'));
  172 |     await this.id('main-searchbar-filter-dialog-submit').click();
  173 |     return { label: text, request: await req };
  174 |   }
  175 | 
  176 |   /** 검색 결과에서 지금 시간표에 없는 강의를 앞에서부터 하나 추가하고 그 제목을 돌려준다. */
  177 |   async addFirstAddableResult(skip: string[] = []): Promise<string> {
  178 |     await expect(this.listItems.first()).toBeVisible();
  179 |     const count = await this.listItems.count();
  180 |     for (let i = 0; i < count; i++) {
  181 |       const item = this.listItems.nth(i);
```