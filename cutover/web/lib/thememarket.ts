/**
 * 테마 마켓 웹뷰(apps/theme-market) 화면 조작. data-testid 가 없어서 화면 글자와 구조로 찾는다.
 * (CSS 모듈 클래스 이름은 빌드마다 바뀌므로 쓰지 않는다.)
 */
import { expect, type Locator, type Page, type Response } from '@playwright/test';

export class ThemeMarket {
  constructor(readonly page: Page) {}

  get searchInput() {
    return this.page.getByPlaceholder('테마를 검색해보세요');
  }
  /** 마켓 목록의 테마 카드(게시 이름이 h2) */
  get marketCards() {
    return this.page.locator('article:has(h2)');
  }
  marketCard(publishName: string) {
    return this.page.locator('article').filter({ has: this.page.getByRole('heading', { name: publishName, exact: true }) });
  }
  /** "내 테마 올리기" 탭의 내 테마 카드(테마 이름이 span) */
  myCard(name: string) {
    return this.page.locator('article:not(:has(h2))').filter({ hasText: name });
  }
  get myCards() {
    return this.page.locator('article:not(:has(h2))');
  }
  /** 열려 있는 바텀시트 (헤더에 "취소" 가 있는 section) */
  get sheet() {
    return this.page.locator('section').filter({ has: this.page.getByText('취소', { exact: true }) }).filter({ visible: true });
  }

  async goto(path: string): Promise<Response | null> {
    const res = await this.page.goto(path);
    expect(res?.status(), `${path} 응답(루트 레이아웃의 /v1/users/me 가 실패하면 500 이 된다)`).toBe(200);
    return res;
  }

  async gotoDownload() {
    await this.goto('/download');
    await expect(this.page.getByText('Best', { exact: true })).toBeVisible();
    await expect(this.page.getByText('친구가 쓰고있어요', { exact: true })).toBeVisible();
  }

  async gotoMy() {
    await this.goto('/my');
    await expect(this.page.getByText('나의 커스텀 테마', { exact: true })).toBeVisible();
  }

  async openSheet(card: Locator, title: '테마 다운로드' | '내 테마 올리기' | '내가 올린 테마') {
    await card.first().click();
    await expect(this.sheet.getByText(title, { exact: true })).toBeVisible();
  }

  async closeSheet() {
    await this.sheet.getByText('취소', { exact: true }).click();
    await expect(this.sheet).toHaveCount(0);
  }

  /** 시트의 확인 동작(담기/등록/내리기) → 확인 모달 → 완료 알림까지. 완료 문구를 돌려준다. */
  private async confirmFlow(action: string, method: 'POST' | 'DELETE', path: RegExp, done: string) {
    await this.sheet.getByText(action, { exact: true }).click();
    const res = this.page.waitForResponse((r) => r.request().method() === method && path.test(new URL(r.url()).pathname));
    await this.page.getByText('확인', { exact: true }).click();
    const response = await res;
    expect(response.ok(), `${action} 응답 ${response.status()} ${await response.text().catch(() => '')}`).toBe(true);
    await expect(this.page.getByText(done, { exact: true })).toBeVisible();
    await this.page.getByText('확인', { exact: true }).click();
    await expect(this.sheet).toHaveCount(0);
  }

  async download(card: Locator) {
    await this.openSheet(card, '테마 다운로드');
    await this.confirmFlow('담기', 'POST', /^\/v1\/themes\/[^/]+\/download$/, '테마 다운로드가 완료되었습니다');
  }

  async publish(card: Locator, publishName: string, { anonymous = false } = {}) {
    await this.openSheet(card, '내 테마 올리기');
    const nameInput = this.sheet.locator('input:not([type=checkbox])');
    await nameInput.fill(publishName);
    if (anonymous) await this.sheet.locator('input[type=checkbox]').check({ force: true });
    await this.confirmFlow('등록', 'POST', /^\/v1\/themes\/[^/]+\/publish$/, '테마 등록이 완료되었습니다');
  }

  async unpublish(card: Locator) {
    await this.openSheet(card, '내가 올린 테마');
    await this.confirmFlow('내리기', 'DELETE', /^\/v1\/themes\/[^/]+\/publish$/, '테마 내리기가 완료되었습니다');
  }

  async search(query: string) {
    await this.searchInput.fill(query);
    await this.searchInput.press('Enter');
    await expect(this.page).toHaveURL(new RegExp(`/search\\?query=${encodeURIComponent(query).replace(/%20/g, '\\+')}`));
  }

  async dataTheme() {
    return this.page.locator('html').getAttribute('data-theme');
  }
}
