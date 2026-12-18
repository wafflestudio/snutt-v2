# Instructions

- Following Playwright test failed.
- Explain why, be concise, respect Playwright best practices.
- Provide a snippet of code with the fix, if possible.

# Test info

- Name: tests/ev-web/ev.post-fresh.spec.ts >> 이메일 미인증 사용자: 메일 코드로 인증하고 메인으로 간다
- Location: tests/ev-web/ev.post-fresh.spec.ts:11:1

# Error details

```
Error: 인증 메일 요청 응답 400 {"errcode":40017,"title":"인증 요청 실패","message":"인증 코드는 1분에 1회, 1시간에 최대 5회까지 요청할 수 있습니다","displayMessage":"인증 코드는 1분에 1회, 1시간에 최대 5회까지 요청할 수 있습니다"}

expect(received).toBe(expected) // Object.is equality

Expected: true
Received: false
```

# Page snapshot

```yaml
- generic [ref=e1]:
  - generic [ref=e3]:
    - banner [ref=e4]:
      - img [ref=e6]
      - heading "이메일 인증" [level=1] [ref=e9]
    - generic [ref=e10]:
      - generic [ref=e12]:
        - heading "강의평 서비스 이용을 위해" [level=1] [ref=e13]
        - heading "이메일 인증이 필요합니다." [level=1] [ref=e14]
      - generic [ref=e15]:
        - heading "이메일" [level=2] [ref=e16]
        - generic [ref=e17]:
          - textbox "이메일을 입력하세요" [ref=e18]: labunverified
          - heading "@snu.ac.kr" [level=2] [ref=e20]
          - button "다시 요청" [active] [ref=e21]
      - generic [ref=e22]:
        - heading "인증번호" [level=2] [ref=e23]
        - generic [ref=e24]:
          - spinbutton [ref=e25]
          - heading "02:59" [level=2] [ref=e27]
      - paragraph [ref=e29]: 인증 코드는 1분에 1회, 1시간에 최대 5회까지 요청할 수 있습니다
      - button "완료" [disabled] [ref=e30]
  - alert [ref=e31]
```

# Test source

```ts
  1   | /**
  2   |  * 강의평 웹뷰(snutt-ev-web) 화면 조작. 셀렉터는 배포 ref 의 e2e/ 스펙과 소스의 data-testid 를 따른다.
  3   |  * data-testid 가 없는 곳(내 강의평 메뉴, 검색 태그 시트)은 화면 글자로 찾는다.
  4   |  */
  5   | import { expect, test, type Locator, type Page, type Response } from '@playwright/test';
  6   | 
  7   | export class EvWeb {
  8   |   constructor(readonly page: Page) {}
  9   | 
  10  |   id = (testId: string) => this.page.getByTestId(testId);
  11  | 
  12  |   get cards() {
  13  |     return this.id('detail-evaluation-card');
  14  |   }
  15  |   card(marker: string) {
  16  |     return this.cards.filter({ hasText: marker });
  17  |   }
  18  | 
  19  |   async gotoMain() {
  20  |     const res = await this.page.goto('/main');
  21  |     await this.expectNotVerifyRedirect();
  22  |     await expect(this.id('main-category-picker'), '강의평 둘러보기 영역').toBeVisible();
  23  |     await expect(this.id('app-bar')).toContainText('강의평');
  24  |     return res;
  25  |   }
  26  | 
  27  |   async expectNotVerifyRedirect() {
  28  |     await expect(this.page, '이메일 인증된 사용자가 /verify 로 튕기면 안 된다').not.toHaveURL(/\/verify/);
  29  |   }
  30  | 
  31  |   /** 네이티브가 여는 딥링크 그대로 */
  32  |   async gotoDetail(lectureId: number, { onBackClose = true } = {}): Promise<Response | null> {
  33  |     const res = await this.page.goto(`/detail?id=${lectureId}${onBackClose ? '&on_back=close' : ''}`);
  34  |     await this.expectNotVerifyRedirect();
  35  |     await expect(this.id('app-bar')).toContainText('강의평');
  36  |     return res;
  37  |   }
  38  | 
  39  |   /** 메인 피드에서 아직 안 쓴 강의를 골라 상세로 들어간다. 고른 강의 id 를 돌려준다. */
  40  |   async pickLectureFromFeed(exclude: number[]): Promise<number> {
  41  |     await this.gotoMain();
  42  |     const cards = this.id('main-evaluation-card');
  43  |     await expect(cards.first(), '메인 피드에 강의평이 있어야 한다(랩 시드)').toBeVisible();
  44  |     const n = await cards.count();
  45  |     for (let i = 0; i < n; i++) {
  46  |       await cards.nth(i).click();
  47  |       await expect(this.page).toHaveURL(/\/detail\?/);
  48  |       const id = Number(new URL(this.page.url()).searchParams.get('id'));
  49  |       if (!exclude.includes(id) && !(await this.hasMyEvaluationHere())) return id;
  50  |       await this.gotoMain();
  51  |     }
  52  |     throw new Error('메인 피드에서 고를 수 있는 강의가 없다');
  53  |   }
  54  | 
  55  |   /** 지금 상세 화면의 강의에 내가 쓴 강의평이 있는지 (SSR 로 받은 myLectureEvaluation) */
  56  |   async hasMyEvaluationHere(): Promise<boolean> {
  57  |     // 앱 안 이동이면 __NEXT_DATA__ 가 이전 페이지 것이라 상세를 새로 연다
  58  |     await this.page.goto(this.page.url());
  59  |     await expect(this.id('app-bar')).toBeVisible();
  60  |     return this.page.evaluate(() => {
  61  |       const queries = (window as any).__NEXT_DATA__?.props?.pageProps?.dehydratedState?.queries ?? [];
  62  |       const mine = queries.find((q: any) => q.queryKey?.[0] === 'myLectureEvaluation')?.state?.data?.evaluations ?? [];
  63  |       return mine.length > 0;
  64  |     });
  65  |   }
  66  | 
  67  |   /**
  68  |    * /verify 화면에서 메일 인증. nextCode 는 새 인증 메일의 코드를 기다려 돌려준다.
  69  |    * 배포된 웹은 코드를 Number(code) 로 보내서 0 으로 시작하는 코드는 서버가 거절한다. 랩 v1 에서도 똑같이 거절됨을
  70  |    * 확인했다(v1 기존 버그, 컷오버와 무관). 그런 코드가 오면 사용자가 하듯 틀린 코드 안내를 본 뒤 다시 요청한다.
  71  |    */
  72  |   async verifyEmail(emailLocalPart: string, nextCode: () => Promise<string>, { maxRetries = 5 } = {}) {
  73  |     await expect(this.page).toHaveURL(/\/verify$/);
  74  |     await this.id('verify-email-input').fill(emailLocalPart);
  75  |     for (let attempt = 0; ; attempt++) {
  76  |       const requested = this.page.waitForResponse((r) => r.request().method() === 'POST' && /\/v1\/user\/email\/verification$/.test(r.url()));
  77  |       await this.id('verify-request-code-button').click();
  78  |       const req = await requested;
> 79  |       expect(req.ok(), `인증 메일 요청 응답 ${req.status()} ${await req.text().catch(() => '')}`).toBe(true);
      |                                                                                           ^ Error: 인증 메일 요청 응답 400 {"errcode":40017,"title":"인증 요청 실패","message":"인증 코드는 1분에 1회, 1시간에 최대 5회까지 요청할 수 있습니다","displayMessage":"인증 코드는 1분에 1회, 1시간에 최대 5회까지 요청할 수 있습니다"}
  80  |       const code = await nextCode();
  81  |       await this.id('verify-code-input').fill(code);
  82  |       const verified = this.page.waitForResponse((r) => r.request().method() === 'POST' && r.url().includes('/verification/code'));
  83  |       await this.id('verify-submit-button').click();
  84  |       const res = await verified;
  85  |       if (code.startsWith('0') && attempt < maxRetries) {
  86  |         expect(res.status(), '0 으로 시작하는 코드는 v1 과 같이 거절된다').toBe(400);
  87  |         test.info().annotations.push({ type: 'known-v1-bug', description: `인증코드 ${code}: 웹이 숫자로 보내 앞자리 0 이 빠져 거절됨 → 다시 요청` });
  88  |         await this.id('verify-code-input').fill('');
  89  |         continue;
  90  |       }
  91  |       expect(res.ok(), `코드 확인 응답 ${res.status()} (보낸 본문 ${res.request().postData()}, 메일 코드 ${code})`).toBe(true);
  92  |       break;
  93  |     }
  94  |     await expect(this.page).toHaveURL(/\/main$/);
  95  |     await expect(this.id('main-category-picker')).toBeVisible();
  96  |   }
  97  | 
  98  |   /** 메인의 태그 칩을 하나씩 눌러 본다. 각 칩마다 목록 요청이 성공하고 설명이 바뀌어야 한다. */
  99  |   async switchMainTags() {
  100 |     const chips = this.id('main-category-toggle-chip');
  101 |     const n = await chips.count();
  102 |     expect(n, '메인 태그 칩').toBeGreaterThan(0);
  103 |     const seen: string[] = [];
  104 |     for (let i = n - 1; i >= 0; i--) {
  105 |       const chip = chips.nth(i);
  106 |       if ((await chip.getAttribute('aria-selected')) === 'true') continue;
  107 |       const res = this.page.waitForResponse((r) => /\/v1\/tags\/main\/\d+\/evaluations/.test(r.url()) && r.request().method() === 'GET');
  108 |       await chip.click();
  109 |       expect((await res).ok(), '태그별 강의평 응답').toBe(true);
  110 |       await expect(chip).toHaveAttribute('aria-selected', 'true');
  111 |       await expect(this.id('main-evaluation-card').first().or(this.id('main-empty-review')).first()).toBeVisible();
  112 |       seen.push(await this.id('main-category-detail').innerText());
  113 |     }
  114 |     return seen;
  115 |   }
  116 | 
  117 |   /** 강의평 작성 전체 흐름. 끝나면 상세로 돌아와 있다. */
  118 |   async writeEvaluation(lectureId: number, content: string, { rating = 4, navigate = true } = {}) {
  119 |     if (navigate) await this.page.goto(`/create?id=${lectureId}`);
  120 |     await expect(this.page).toHaveURL(new RegExp(`/create\\?id=${lectureId}$`));
  121 |     await this.expectNotVerifyRedirect();
  122 |     await this.id('create-header-semester-button').click();
  123 |     await this.id('create-header-semester-listitem').first().click();
  124 |     await this.id('create-score-slider-top').fill('4', { force: true });
  125 |     await this.id('create-score-slider-left').fill('2', { force: true });
  126 |     await this.id('create-cta-button').click();
  127 |     await this.id('create-rating-star').nth(rating - 1).click();
  128 |     await this.id('create-content-input').fill(content);
  129 |     const res = this.page.waitForResponse((r) => r.request().method() === 'POST' && /\/v1\/semester-lectures\/\d+\/evaluations/.test(r.url()));
  130 |     await this.id('create-cta-button').click();
  131 |     const response = await res;
  132 |     expect(response.ok(), `강의평 작성 응답 ${response.status()} ${await response.text().catch(() => '')}`).toBe(true);
  133 |     await expect(this.page).toHaveURL(new RegExp(`/detail\\?id=${lectureId}$`));
  134 |     return (await response.json().catch(() => ({}))) as { id?: number };
  135 |   }
  136 | 
  137 |   async openMoreMenu(card: Locator) {
  138 |     await card.getByTestId('detail-evaluation-more-button').first().click();
  139 |   }
  140 | 
  141 |   /** 내 강의평 수정: 메뉴 → 수정 → 학기 다시 고름 → 다음 → 내용 바꿈 → 완료 */
  142 |   async editMyEvaluation(card: Locator, newContent: string) {
  143 |     await this.openMoreMenu(card);
  144 |     await this.page.getByText('강의평 수정', { exact: true }).click();
  145 |     await expect(this.page).toHaveURL(/\/lectures\/\d+\/evaluations\/edit\/\d+/);
  146 |     await this.id('create-header-semester-button').click();
  147 |     await this.id('create-header-semester-listitem').first().click();
  148 |     await this.id('create-cta-button').click();
  149 |     await this.id('create-content-input').fill(newContent);
  150 |     const res = this.page.waitForResponse((r) => r.request().method() === 'PATCH' && /\/v1\/evaluations\/\d+$/.test(r.url()));
  151 |     await this.id('create-cta-button').click();
  152 |     expect((await res).ok(), '강의평 수정 응답').toBe(true);
  153 |     await expect(this.page).toHaveURL(/\/detail\?id=\d+$/);
  154 |   }
  155 | 
  156 |   async deleteMyEvaluation(card: Locator) {
  157 |     await this.openMoreMenu(card);
  158 |     await this.page.getByText('강의평 삭제', { exact: true }).click();
  159 |     await expect(this.page.getByText('이 강의평을 삭제하시겠습니까?')).toBeVisible();
  160 |     const res = this.page.waitForResponse((r) => r.request().method() === 'DELETE' && /\/v1\/evaluations\/\d+$/.test(r.url()));
  161 |     await this.page.getByRole('button', { name: '삭제', exact: true }).click();
  162 |     expect((await res).ok(), '강의평 삭제 응답').toBe(true);
  163 |   }
  164 | 
  165 |   /** 좋아요 토글. 요청이 간 강의평 id 와 바뀐 상태를 돌려준다. */
  166 |   async toggleLike(card: Locator): Promise<{ evaluationId: number; liked: boolean }> {
  167 |     const button = card.getByTestId('like-button');
  168 |     const before = (await button.getAttribute('aria-checked')) === 'true';
  169 |     const res = this.page.waitForResponse((r) => /\/v1\/evaluations\/\d+\/likes$/.test(r.url()) && ['POST', 'DELETE'].includes(r.request().method()));
  170 |     await button.click();
  171 |     const response = await res;
  172 |     expect(response.ok(), '좋아요 응답').toBe(true);
  173 |     expect(response.request().method()).toBe(before ? 'DELETE' : 'POST');
  174 |     await expect(button).toHaveAttribute('aria-checked', String(!before));
  175 |     return { evaluationId: Number(response.url().match(/evaluations\/(\d+)\/likes/)![1]), liked: !before };
  176 |   }
  177 | 
  178 |   async report(card: Locator, reason: string) {
  179 |     await this.openMoreMenu(card);
```