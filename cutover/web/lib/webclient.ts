/**
 * PC 웹(snutt-webclient) 화면 조작. 셀렉터는 배포 ref 의 e2e/ 스펙과 소스의 data-testid 를 따른다.
 * 랩 스펙과 mock 스펙이 같은 함수를 쓰므로, mock 에서 통과하면 셀렉터와 흐름은 검증된 것이다.
 */
import { expect, type Locator, type Page, type Request } from '@playwright/test';

export const TOKEN_KEY = 'snutt_token';

export class WebClient {
  constructor(readonly page: Page) {}

  id = (testId: string) => this.page.getByTestId(testId);

  // ---- 공통 -----------------------------------------------------------------
  get myInfo() {
    return this.id('layout-my-info');
  }
  get wrongTokenDialog() {
    return this.id('wrong-token-dialog-logout');
  }
  get landing() {
    return this.id('landing');
  }

  async goto(path = '/') {
    await this.page.goto(path);
  }

  /** 로그인된 메인 화면이 끝까지 그려졌는지. 무한 스피너면 여기서 실패한다. */
  async expectMainReady(localIdOrLabel?: string | RegExp) {
    await expect(this.landing, '로그인 상태여야 한다(랜딩 화면이 보이면 토큰을 잃은 것)').toHaveCount(0);
    await expect(this.id('course-book-select'), '학기 목록이 떠야 한다(안 뜨면 첫 화면 스피너에서 멈춘 것)').toBeVisible({ timeout: 20_000 });
    await expect(this.id('main-timetable').or(this.id('mt-empty-create-timetable')).first()).toBeVisible();
    if (localIdOrLabel) await expect(this.myInfo).toHaveText(typeof localIdOrLabel === 'string' ? `${localIdOrLabel}님` : localIdOrLabel);
    await expect(this.wrongTokenDialog, '"인증정보가 올바르지 않아요" 대화상자가 뜨면 안 된다').toHaveCount(0);
  }

  async storedToken() {
    return this.page.evaluate((k) => ({ local: localStorage.getItem(k), session: sessionStorage.getItem(k) }), TOKEN_KEY);
  }

  // ---- 랜딩 -----------------------------------------------------------------
  async login(id: string, password: string, { keep }: { keep: boolean }) {
    await expect(this.landing).toBeVisible();
    await this.id('id-input').fill(id);
    await this.id('password-input').fill(password);
    const keepBox = this.page.locator('#keepSignIn');
    if ((await keepBox.isChecked()) !== keep) await keepBox.click();
    const res = this.page.waitForResponse((r) => r.request().method() === 'POST' && r.url().includes('/v1/auth/login_local'));
    await this.id('local-signin-button').click();
    return res;
  }

  async signup({ id, password, email }: { id: string; password: string; email: string }) {
    await this.id('login-signup-link').click();
    await this.id('signup-id').fill(id);
    await this.id('signup-pw').fill(password);
    await this.id('signup-pwc').fill(password);
    await this.id('signup-email').fill(email);
    await this.id('signup-submit').click();
  }

  async findId(email: string) {
    await this.id('login-find-id').click();
    await this.id('login-find-id-email').fill(email);
    await this.id('login-find-id-submit').click();
    return this.id('login-find-id-result');
  }

  /** 비밀번호 재설정 4단계. code 는 메일이 온 뒤에 불린다. */
  async resetPassword(userId: string, getCode: () => Promise<string>, newPassword: string) {
    const info = this.id('login-reset-password-info');
    const input = this.id('login-reset-password-input');
    const cta = this.id('login-reset-password-cta');
    await this.id('login-reset-password').click();
    await expect(info).toHaveText('아래에 아이디를 입력해 주세요.');
    await input.fill(userId);
    await cta.click();
    await expect(info).toHaveText('아래 이메일로 인증코드를 전송합니다.');
    await cta.click();
    await expect(info).toHaveText('인증코드를 입력해주세요.');
    await input.fill(await getCode());
    await cta.click();
    await expect(info).toHaveText('새 비밀번호를 입력해주세요.');
    await input.fill(newPassword);
    await cta.click();
    await expect(info).toHaveText('비밀번호가 재설정되었습니다.');
    await cta.click();
  }

  // ---- 학기 / 시간표 탭 -----------------------------------------------------
  get tabs() {
    return this.id('mt-tab');
  }
  tab(title: string) {
    return this.tabs.filter({ has: this.page.getByText(title, { exact: true }) });
  }

  async currentCourseBook() {
    return this.id('course-book-select').inputValue();
  }

  async createTimetable(title: string) {
    const created = this.page.waitForResponse((r) => r.request().method() === 'POST' && /\/v1\/tables\/?$/.test(new URL(r.url()).pathname));
    await (await this.id('mt-empty-create-timetable').isVisible() ? this.id('mt-empty-create-timetable') : this.id('mt-create-timetable')).click();
    await this.id('mt-create-timetable-title').fill(title);
    await this.id('mt-create-timetable-confirm').click();
    expect((await created).ok(), '시간표 생성 응답').toBe(true);
    await expect(this.id('mt-create-timetable-title')).toHaveCount(0);
  }

  async selectTimetable(title: string) {
    const tab = this.tab(title);
    if ((await tab.getAttribute('aria-selected')) !== 'true') await tab.click();
    await expect(tab).toHaveAttribute('aria-selected', 'true');
  }

  async renameTimetable(from: string, to: string) {
    await this.selectTimetable(from);
    await this.tab(from).getByText(from, { exact: true }).click();
    await this.id('mt-tt-change-name-input').fill(to);
    const res = this.page.waitForResponse((r) => r.request().method() === 'PUT' && /\/v1\/tables\/[^/]+$/.test(r.url()));
    await this.id('mt-tt-change-name-submit').click();
    expect((await res).ok(), '시간표 이름 변경 응답').toBe(true);
  }

  async deleteTimetable(title: string) {
    await this.selectTimetable(title);
    await this.tab(title).getByTestId('mt-tab-delete').click();
    await this.id('mt-tt-delete-input').fill(title);
    const res = this.page.waitForResponse((r) => r.request().method() === 'DELETE' && /\/v1\/tables\/[^/]+$/.test(r.url()));
    await this.id('mt-tt-delete-submit').click();
    const response = await res;
    expect(response.ok(), '시간표 삭제 응답').toBe(true);
    return new URL(response.url()).pathname;
  }

  // ---- 강의 목록 ------------------------------------------------------------
  get listItems() {
    return this.id('main-lecture-listitem');
  }
  listItem(title: string) {
    return this.listItems.filter({ has: this.page.getByTestId('main-lecture-listitem-title').getByText(title, { exact: true }) });
  }
  timetableLecture(title: string) {
    return this.id('main-timetable-lecture').filter({ hasText: title });
  }

  async openTab(tab: 'current' | 'result' | 'bookmark') {
    await this.id(`ml-${tab}-tab`).click();
    await expect(this.id(`ml-${tab}-tab`)).toHaveAttribute('aria-selected', 'true');
  }

  /** 검색하고 검색 요청 본문을 돌려준다 */
  async search(query: string): Promise<Request> {
    await this.id('main-searchbar-input').fill(query);
    const req = this.page.waitForRequest((r) => r.method() === 'POST' && r.url().includes('/v1/search_query'));
    await this.id('main-searchbar-search').click();
    const request = await req;
    await expect(this.id('ml-result-tab')).toHaveAttribute('aria-selected', 'true');
    return request;
  }

  /** 상세조건 대화상자에서 체크박스 하나를 켜고 검색한다. 켠 항목 이름과 요청을 돌려준다. */
  async searchWithFirstFilter(): Promise<{ label: string; request: Request }> {
    await this.id('layout-searchbar-filter-button').click();
    await expect(this.page.getByText('상세조건 설정')).toBeVisible();
    const label = this.page.locator('label:has(input[type=checkbox]:not([data-testid]))').first();
    const text = (await label.innerText()).trim();
    await label.locator('input').check();
    const req = this.page.waitForRequest((r) => r.method() === 'POST' && r.url().includes('/v1/search_query'));
    await this.id('main-searchbar-filter-dialog-submit').click();
    return { label: text, request: await req };
  }

  /** 검색 결과에서 지금 시간표에 없는 강의를 앞에서부터 하나 추가하고 그 제목을 돌려준다. */
  async addFirstAddableResult(skip: string[] = []): Promise<string> {
    await expect(this.listItems.first()).toBeVisible();
    const count = await this.listItems.count();
    for (let i = 0; i < count; i++) {
      const item = this.listItems.nth(i);
      const title = (await item.getByTestId('main-lecture-listitem-title').innerText()).trim();
      if (skip.includes(title)) continue;
      const button = item.getByTestId('main-lecture-listitem-button');
      if ((await button.innerText()).trim() !== '추가') continue;
      const res = this.page.waitForResponse((r) => r.request().method() === 'POST' && /\/v1\/tables\/[^/]+\/lecture\/[^/]+$/.test(r.url()));
      await button.click();
      const response = await res;
      if (response.ok()) return title;
      // 시간이 겹치면 오류 대화상자가 뜬다. 닫고 다음 강의로.
      await expect(this.id('error-dialog-message')).toBeVisible();
      await this.id('error-dialog-confirm').getByRole('button').click();
      await expect(this.id('error-dialog-message')).toHaveCount(0);
    }
    throw new Error('추가할 수 있는 검색 결과가 없다');
  }

  async removeLectureFromCurrent(title: string) {
    await this.openTab('current');
    await this.listItem(title).getByTestId('main-lecture-listitem-button').click();
    const res = this.page.waitForResponse((r) => r.request().method() === 'DELETE' && /\/v1\/tables\/[^/]+\/lecture\/[^/]+$/.test(r.url()));
    await this.id('ml-lecture-delete-submit').click();
    expect((await res).ok(), '강의 삭제 응답').toBe(true);
  }

  /** 관심강좌 탭의 강의 제목들 */
  async bookmarkedTitles(): Promise<string[]> {
    await this.openTab('bookmark');
    await expect(this.listItems.first().or(this.page.getByText('관심 강좌가 없습니다.')).first()).toBeVisible();
    return (await this.listItems.getByTestId('main-lecture-listitem-title').allInnerTexts()).map((t) => t.trim());
  }

  /** 지금 검색 결과에서 제목이 skip 에 없는 첫 강의 */
  async firstResultExcept(skip: string[]): Promise<{ item: Locator; title: string }> {
    await expect(this.listItems.first()).toBeVisible();
    const titles = (await this.listItems.getByTestId('main-lecture-listitem-title').allInnerTexts()).map((t) => t.trim());
    const index = titles.findIndex((t) => !skip.includes(t));
    if (index < 0) throw new Error(`검색 결과에 ${skip.join(', ')} 말고 다른 강의가 없다`);
    return { item: this.listItems.nth(index), title: titles[index] };
  }

  /** 관심강좌 추가 → "관심강좌 탭으로 이동" 확인까지. 끝나면 관심강좌 탭이 열려 있다. */
  async addBookmark(item: Locator) {
    const res = this.page.waitForResponse((r) => r.request().method() === 'POST' && r.url().includes('/v1/bookmarks/lecture'));
    await item.getByTestId('main-lecture-listitem-bookmark').click();
    expect((await res).ok(), '관심강좌 추가 응답').toBe(true);
    await this.id('move-to-bookmark-confirm').click();
    await expect(this.id('ml-bookmark-tab')).toHaveAttribute('aria-selected', 'true');
  }

  async removeBookmark(item: Locator) {
    await item.getByTestId('main-lecture-listitem-bookmark').click();
    const res = this.page.waitForResponse((r) => r.request().method() === 'DELETE' && r.url().includes('/v1/bookmarks/lecture'));
    await this.id('bookmark-delete-confirm').click();
    expect((await res).ok(), '관심강좌 삭제 응답').toBe(true);
    await expect(this.id('bookmark-delete-confirm')).toHaveCount(0);
  }

  // ---- 직접 만든 강의 -------------------------------------------------------
  async createCustomLecture({ title, instructor, day, place, colorIndex }: { title: string; instructor: string; day: number; place: string; colorIndex: number }) {
    await this.id('mt-add-custom-lecture').click();
    await this.id('main-lecture-edit-form-title').fill(title);
    await this.id('main-lecture-edit-form-instructor').fill(instructor);
    await this.color(colorIndex).click();
    await this.id('main-lecture-edit-form-add-time').click();
    const row = this.id('main-lecture-edit-form-time').last();
    await row.locator('select').first().selectOption(String(day));
    await row.locator('input').nth(2).fill(place);
    const res = this.page.waitForResponse((r) => r.request().method() === 'POST' && /\/v1\/tables\/[^/]+\/lecture\/?$/.test(new URL(r.url()).pathname));
    await this.id('main-lecture-create-dialog-submit').click();
    expect((await res).ok(), '직접 만든 강의 생성 응답').toBe(true);
    await expect(this.id('main-lecture-create-dialog-content')).toHaveCount(0);
  }

  color(index: number) {
    return this.id('main-lecture-edit-form-color').filter({ hasText: new RegExp(`^\\s*SNUTT ${index}\\s*$`) });
  }

  /** 현재 시간표 탭에서 강의를 열어 수정 대화상자를 띄운다 */
  async openLecture(title: string) {
    await this.openTab('current');
    await this.listItem(title).click();
    await expect(this.id('main-lecture-edit-dialog-content')).toBeVisible();
    await expect(this.id('main-lecture-edit-form-title')).toHaveValue(title);
  }

  async submitLectureEdit() {
    const res = this.page.waitForResponse((r) => r.request().method() === 'PUT' && /\/v1\/tables\/[^/]+\/lecture\/[^/]+$/.test(r.url()));
    await this.id('main-lecture-edit-dialog-submit').click();
    expect((await res).ok(), '강의 수정 응답').toBe(true);
    await expect(this.id('main-lecture-edit-dialog-content')).toHaveCount(0);
  }

  async deleteOpenLecture() {
    await this.id('main-lecture-edit-dialog-delete').click();
    const res = this.page.waitForResponse((r) => r.request().method() === 'DELETE' && /\/v1\/tables\/[^/]+\/lecture\/[^/]+$/.test(r.url()));
    await this.id('ml-edit-delete-confirm').click();
    expect((await res).ok(), '강의 삭제 응답').toBe(true);
  }

  // ---- 그 밖의 화면 ----------------------------------------------------------
  async openNotifications() {
    const res = this.page.waitForResponse((r) => r.request().method() === 'GET' && /\/v1\/notification(\?|$)/.test(r.url()));
    await this.id('layout-notification').click();
    expect((await res).ok(), '알림 목록 응답').toBe(true);
    return this.id('layout-notification-listitem');
  }

  async sendFeedback(email: string, message: string) {
    await this.page.getByText('개발자 괴롭히기').click();
    await this.id('feedback-email').fill(email);
    await this.id('feedback-message').fill(message);
    const res = this.page.waitForResponse((r) => r.request().method() === 'POST' && r.url().includes('/v1/feedback'));
    await this.id('feedback-submit').click();
    expect((await res).ok(), '피드백 응답').toBe(true);
    await expect(this.page.getByText('피드백이 전달되었어요')).toBeVisible();
    await this.id('feedback-close').click();
  }

  async gotoMyPage() {
    await this.myInfo.click();
    await expect(this.page).toHaveURL(/\/mypage$/);
    await expect(this.page.getByRole('heading', { name: '마이페이지' })).toBeVisible();
    // 로그인 수단 목록이 와야 비밀번호/아이디 행이 정해진다
    await expect(this.id('mypage-change-password-old').or(this.id('mypage-add-id-password-id'))).toBeVisible();
  }

  async changePassword(oldPassword: string, newPassword: string) {
    const alert = new Promise<string>((resolve) =>
      this.page.once('dialog', async (d) => {
        resolve(d.message());
        await d.accept();
      }),
    );
    await this.id('mypage-change-password-old').fill(oldPassword);
    await this.id('mypage-change-password-new').fill(newPassword);
    await this.id('mypage-change-password-confirm').fill(newPassword);
    await this.id('mypage-change-password-submit').click();
    return alert;
  }

  async addIdPassword(id: string, password: string) {
    await this.id('mypage-add-id-password-id').fill(id);
    await this.id('mypage-add-id-password-password').fill(password);
    await this.id('mypage-add-id-password-password-confirm').fill(password);
    const res = this.page.waitForResponse((r) => r.request().method() === 'POST' && r.url().includes('/v1/user/password'));
    await this.id('mypage-add-id-password-submit').click();
    return res;
  }

  async closeAccount() {
    await this.id('mypage-close-account').click();
    await this.id('mypage-close-account-input').fill('탈퇴');
    const res = this.page.waitForResponse((r) => r.request().method() === 'DELETE' && r.url().includes('/v1/user/account'));
    await this.id('mypage-close-account-submit').click();
    return res;
  }

  async logout() {
    await this.page.getByRole('button', { name: '로그아웃하기' }).click();
    await expect(this.landing).toBeVisible();
  }
}
