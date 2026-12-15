# Instructions

- Following Playwright test failed.
- Explain why, be concise, respect Playwright best practices.
- Provide a snippet of code with the fix, if possible.

# Test info

- Name: tests/webclient/webclient.post-features.spec.ts >> 소셜 전용 계정: 아이디/비밀번호를 추가해 그것으로 로그인할 수 있다
- Location: tests/webclient/webclient.post-features.spec.ts:157:1

# Error details

```
Test timeout of 90000ms exceeded.
```

```
Error: locator.fill: Target page, context or browser has been closed
Call log:
  - waiting for getByTestId('mypage-add-id-password-id')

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
      - generic [ref=e16]:
        - combobox [ref=e17] [cursor=pointer]:
          - option "2026년 2학기" [selected]
          - option "2026년 여름학기"
          - option "2026년 1학기"
          - option "2025년 2학기"
        - generic [ref=e18]:
          - 'textbox "원하는 강의를 검색하세요. (수강편람 최근 업데이트: 2026. 08. 20)" [ref=e19]'
          - button [ref=e20] [cursor=pointer]:
            - img [ref=e21]
          - button [ref=e23] [cursor=pointer]:
            - img [ref=e24]
      - generic [ref=e35]:
        - button [ref=e37]:
          - img [ref=e38] [cursor=pointer]
        - link "labkakao님" [ref=e40] [cursor=pointer]:
          - /url: /mypage
  - main [ref=e41]:
    - generic [ref=e42]:
      - generic [ref=e43]:
        - generic [ref=e44]:
          - generic [ref=e45] [cursor=pointer]: 검색 결과
          - generic [ref=e46] [cursor=pointer]: 현재 시간표
          - generic [ref=e47] [cursor=pointer]: 관심강좌
        - list [ref=e49]:
          - generic [ref=e51] [cursor=pointer]:
            - generic [ref=e52]:
              - generic [ref=e53]: 자료구조
              - generic [ref=e54]: 이자료 / 3학점
              - button "삭제" [ref=e55]
            - generic [ref=e56]:
              - generic [ref=e57]:
                - generic [ref=e58]:
                  - img [ref=e59]
                  - generic [ref=e61]: 컴퓨터공학부, 2학년
                - generic [ref=e62]:
                  - img [ref=e63]
                  - generic [ref=e67]: 화(09:00~10:15), 목(09:00~10:15)
                - generic [ref=e68]:
                  - img [ref=e69]
                  - generic [ref=e72]: 302-208, 302-208
              - link "강의계획서" [ref=e74]:
                - /url: https://snutt-proxy.wafflestudio.com/sugang/cc/cc103.action?openSchyy=2026&openShtmFg=U000200002&openDetaShtmFg=U000300001&sbjtCd=4190.209&ltNo=001&sbjtSubhCd=000
                - text: 강의계획서
                - img [ref=e75]
      - generic [ref=e78]:
        - generic [ref=e79]:
          - generic [ref=e80] [cursor=pointer]:
            - text: kakao 시간표
            - img [ref=e81]
          - img [ref=e83] [cursor=pointer]
        - generic [ref=e86]:
          - generic [ref=e87]: 월
          - generic [ref=e88]: 화
          - generic [ref=e89]: 수
          - generic [ref=e90]: 목
          - generic [ref=e91]: 금
          - generic [ref=e92]: "8"
          - generic [ref=e93]: "9"
          - generic [ref=e94]: "10"
          - generic [ref=e95]: "11"
          - generic [ref=e96]: "12"
          - generic [ref=e97]: "13"
          - generic [ref=e98]: "14"
          - generic [ref=e99]: "15"
          - generic [ref=e100]: "16"
          - generic [ref=e101]: "17"
          - generic [ref=e102]: "18"
          - generic [ref=e103]: "19"
          - generic [ref=e104]: "20"
          - generic [ref=e105]: "21"
          - generic [ref=e106]: "22"
          - generic [ref=e122] [cursor=pointer]:
            - text: 자료구조
            - text: 302-208
          - generic [ref=e123] [cursor=pointer]:
            - text: 자료구조
            - text: 302-208
          - button "직접 추가하기" [ref=e124] [cursor=pointer]
          - paragraph [ref=e125]: 3학점
  - contentinfo [ref=e126]:
    - generic [ref=e127]:
      - link "WaffleStudio SNUTT 팀" [ref=e128] [cursor=pointer]:
        - /url: http://localhost:18080/member
      - link "SNUTT Github" [ref=e130] [cursor=pointer]:
        - /url: https://github.com/wafflestudio/snutt-webclient-v2
      - button "개발자 괴롭히기" [ref=e132] [cursor=pointer]
    - navigation [ref=e133]:
      - link "약관" [ref=e134] [cursor=pointer]:
        - /url: http://localhost:18080/terms_of_service
      - link "개인정보 처리방침" [ref=e136] [cursor=pointer]:
        - /url: http://localhost:18080/privacy_policy
```

# Test source

```ts
  223 |   async addBookmark(item: Locator) {
  224 |     const res = this.page.waitForResponse((r) => r.request().method() === 'POST' && r.url().includes('/v1/bookmarks/lecture'));
  225 |     await item.getByTestId('main-lecture-listitem-bookmark').click();
  226 |     expect((await res).ok(), '관심강좌 추가 응답').toBe(true);
  227 |     await this.id('move-to-bookmark-confirm').click();
  228 |     await expect(this.id('ml-bookmark-tab')).toHaveAttribute('aria-selected', 'true');
  229 |   }
  230 | 
  231 |   async removeBookmark(item: Locator) {
  232 |     await item.getByTestId('main-lecture-listitem-bookmark').click();
  233 |     const res = this.page.waitForResponse((r) => r.request().method() === 'DELETE' && r.url().includes('/v1/bookmarks/lecture'));
  234 |     await this.id('bookmark-delete-confirm').click();
  235 |     expect((await res).ok(), '관심강좌 삭제 응답').toBe(true);
  236 |     await expect(this.id('bookmark-delete-confirm')).toHaveCount(0);
  237 |   }
  238 | 
  239 |   // ---- 직접 만든 강의 -------------------------------------------------------
  240 |   async createCustomLecture({ title, instructor, day, place, colorIndex }: { title: string; instructor: string; day: number; place: string; colorIndex: number }) {
  241 |     await this.id('mt-add-custom-lecture').click();
  242 |     await this.id('main-lecture-edit-form-title').fill(title);
  243 |     await this.id('main-lecture-edit-form-instructor').fill(instructor);
  244 |     await this.color(colorIndex).click();
  245 |     await this.id('main-lecture-edit-form-add-time').click();
  246 |     const row = this.id('main-lecture-edit-form-time').last();
  247 |     await row.locator('select').first().selectOption(String(day));
  248 |     await row.locator('input').nth(2).fill(place);
  249 |     const res = this.page.waitForResponse((r) => r.request().method() === 'POST' && /\/v1\/tables\/[^/]+\/lecture\/?$/.test(new URL(r.url()).pathname));
  250 |     await this.id('main-lecture-create-dialog-submit').click();
  251 |     expect((await res).ok(), '직접 만든 강의 생성 응답').toBe(true);
  252 |     await expect(this.id('main-lecture-create-dialog-content')).toHaveCount(0);
  253 |   }
  254 | 
  255 |   color(index: number) {
  256 |     return this.id('main-lecture-edit-form-color').filter({ hasText: new RegExp(`^\\s*SNUTT ${index}\\s*$`) });
  257 |   }
  258 | 
  259 |   /** 현재 시간표 탭에서 강의를 열어 수정 대화상자를 띄운다 */
  260 |   async openLecture(title: string) {
  261 |     await this.openTab('current');
  262 |     await this.listItem(title).click();
  263 |     await expect(this.id('main-lecture-edit-dialog-content')).toBeVisible();
  264 |     await expect(this.id('main-lecture-edit-form-title')).toHaveValue(title);
  265 |   }
  266 | 
  267 |   async submitLectureEdit() {
  268 |     const res = this.page.waitForResponse((r) => r.request().method() === 'PUT' && /\/v1\/tables\/[^/]+\/lecture\/[^/]+$/.test(r.url()));
  269 |     await this.id('main-lecture-edit-dialog-submit').click();
  270 |     expect((await res).ok(), '강의 수정 응답').toBe(true);
  271 |     await expect(this.id('main-lecture-edit-dialog-content')).toHaveCount(0);
  272 |   }
  273 | 
  274 |   async deleteOpenLecture() {
  275 |     await this.id('main-lecture-edit-dialog-delete').click();
  276 |     const res = this.page.waitForResponse((r) => r.request().method() === 'DELETE' && /\/v1\/tables\/[^/]+\/lecture\/[^/]+$/.test(r.url()));
  277 |     await this.id('ml-edit-delete-confirm').click();
  278 |     expect((await res).ok(), '강의 삭제 응답').toBe(true);
  279 |   }
  280 | 
  281 |   // ---- 그 밖의 화면 ----------------------------------------------------------
  282 |   async openNotifications() {
  283 |     const res = this.page.waitForResponse((r) => r.request().method() === 'GET' && /\/v1\/notification(\?|$)/.test(r.url()));
  284 |     await this.id('layout-notification').click();
  285 |     expect((await res).ok(), '알림 목록 응답').toBe(true);
  286 |     return this.id('layout-notification-listitem');
  287 |   }
  288 | 
  289 |   async sendFeedback(email: string, message: string) {
  290 |     await this.page.getByText('개발자 괴롭히기').click();
  291 |     await this.id('feedback-email').fill(email);
  292 |     await this.id('feedback-message').fill(message);
  293 |     const res = this.page.waitForResponse((r) => r.request().method() === 'POST' && r.url().includes('/v1/feedback'));
  294 |     await this.id('feedback-submit').click();
  295 |     expect((await res).ok(), '피드백 응답').toBe(true);
  296 |     await expect(this.page.getByText('피드백이 전달되었어요')).toBeVisible();
  297 |     await this.id('feedback-close').click();
  298 |   }
  299 | 
  300 |   async gotoMyPage() {
  301 |     await this.myInfo.click();
  302 |     await expect(this.page).toHaveURL(/\/mypage$/);
  303 |     await expect(this.page.getByRole('heading', { name: '마이페이지' })).toBeVisible();
  304 |     // 로그인 수단 목록이 와야 비밀번호/아이디 행이 정해진다
  305 |     await expect(this.id('mypage-change-password-old').or(this.id('mypage-add-id-password-id'))).toBeVisible();
  306 |   }
  307 | 
  308 |   async changePassword(oldPassword: string, newPassword: string) {
  309 |     const alert = new Promise<string>((resolve) =>
  310 |       this.page.once('dialog', async (d) => {
  311 |         resolve(d.message());
  312 |         await d.accept();
  313 |       }),
  314 |     );
  315 |     await this.id('mypage-change-password-old').fill(oldPassword);
  316 |     await this.id('mypage-change-password-new').fill(newPassword);
  317 |     await this.id('mypage-change-password-confirm').fill(newPassword);
  318 |     await this.id('mypage-change-password-submit').click();
  319 |     return alert;
  320 |   }
  321 | 
  322 |   async addIdPassword(id: string, password: string) {
> 323 |     await this.id('mypage-add-id-password-id').fill(id);
      |                                                ^ Error: locator.fill: Target page, context or browser has been closed
  324 |     await this.id('mypage-add-id-password-password').fill(password);
  325 |     await this.id('mypage-add-id-password-password-confirm').fill(password);
  326 |     const res = this.page.waitForResponse((r) => r.request().method() === 'POST' && r.url().includes('/v1/user/password'));
  327 |     await this.id('mypage-add-id-password-submit').click();
  328 |     return res;
  329 |   }
  330 | 
  331 |   async closeAccount() {
  332 |     await this.id('mypage-close-account').click();
  333 |     await this.id('mypage-close-account-input').fill('탈퇴');
  334 |     const res = this.page.waitForResponse((r) => r.request().method() === 'DELETE' && r.url().includes('/v1/user/account'));
  335 |     await this.id('mypage-close-account-submit').click();
  336 |     return res;
  337 |   }
  338 | 
  339 |   async logout() {
  340 |     await this.page.getByRole('button', { name: '로그아웃하기' }).click();
  341 |     await expect(this.landing).toBeVisible();
  342 |   }
  343 | }
  344 | 
```