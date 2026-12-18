/**
 * 강의평 웹뷰(snutt-ev-web) 화면 조작. 셀렉터는 배포 ref 의 e2e/ 스펙과 소스의 data-testid 를 따른다.
 * data-testid 가 없는 곳(내 강의평 메뉴, 검색 태그 시트)은 화면 글자로 찾는다.
 */
import { expect, test, type Locator, type Page, type Response } from '@playwright/test';

export class EvWeb {
  constructor(readonly page: Page) {}

  id = (testId: string) => this.page.getByTestId(testId);

  get cards() {
    return this.id('detail-evaluation-card');
  }
  card(marker: string) {
    return this.cards.filter({ hasText: marker });
  }

  async gotoMain() {
    const res = await this.page.goto('/main');
    await this.expectNotVerifyRedirect();
    await expect(this.id('main-category-picker'), '강의평 둘러보기 영역').toBeVisible();
    await expect(this.id('app-bar')).toContainText('강의평');
    return res;
  }

  async expectNotVerifyRedirect() {
    await expect(this.page, '이메일 인증된 사용자가 /verify 로 튕기면 안 된다').not.toHaveURL(/\/verify/);
  }

  /** 네이티브가 여는 딥링크 그대로 */
  async gotoDetail(lectureId: number, { onBackClose = true } = {}): Promise<Response | null> {
    const res = await this.page.goto(`/detail?id=${lectureId}${onBackClose ? '&on_back=close' : ''}`);
    await this.expectNotVerifyRedirect();
    await expect(this.id('app-bar')).toContainText('강의평');
    return res;
  }

  /** 메인 피드에서 아직 안 쓴 강의를 골라 상세로 들어간다. 고른 강의 id 를 돌려준다. */
  async pickLectureFromFeed(exclude: number[]): Promise<number> {
    await this.gotoMain();
    const cards = this.id('main-evaluation-card');
    await expect(cards.first(), '메인 피드에 강의평이 있어야 한다(랩 시드)').toBeVisible();
    const n = await cards.count();
    for (let i = 0; i < n; i++) {
      await cards.nth(i).click();
      await expect(this.page).toHaveURL(/\/detail\?/);
      const id = Number(new URL(this.page.url()).searchParams.get('id'));
      if (!exclude.includes(id) && !(await this.hasMyEvaluationHere())) return id;
      await this.gotoMain();
    }
    throw new Error('메인 피드에서 고를 수 있는 강의가 없다');
  }

  /** 지금 상세 화면의 강의에 내가 쓴 강의평이 있는지 (SSR 로 받은 myLectureEvaluation) */
  async hasMyEvaluationHere(): Promise<boolean> {
    // 앱 안 이동이면 __NEXT_DATA__ 가 이전 페이지 것이라 상세를 새로 연다
    await this.page.goto(this.page.url());
    await expect(this.id('app-bar')).toBeVisible();
    return this.page.evaluate(() => {
      const queries = (window as any).__NEXT_DATA__?.props?.pageProps?.dehydratedState?.queries ?? [];
      const mine = queries.find((q: any) => q.queryKey?.[0] === 'myLectureEvaluation')?.state?.data?.evaluations ?? [];
      return mine.length > 0;
    });
  }

  /**
   * /verify 화면에서 메일 인증. nextCode 는 새 인증 메일의 코드를 기다려 돌려준다.
   * 배포된 웹은 코드를 Number(code) 로 보내서 0 으로 시작하는 코드는 서버가 거절한다. 랩 v1 에서도 똑같이 거절됨을
   * 확인했다(v1 기존 버그, 컷오버와 무관). 그런 코드가 오면 사용자가 하듯 틀린 코드 안내를 본 뒤 다시 요청한다.
   */
  async verifyEmail(emailLocalPart: string, nextCode: () => Promise<string>, { maxRetries = 5 } = {}) {
    await expect(this.page).toHaveURL(/\/verify$/);
    await this.id('verify-email-input').fill(emailLocalPart);
    for (let attempt = 0; ; attempt++) {
      const requested = this.page.waitForResponse((r) => r.request().method() === 'POST' && /\/v1\/user\/email\/verification$/.test(r.url()));
      await this.id('verify-request-code-button').click();
      const req = await requested;
      expect(req.ok(), `인증 메일 요청 응답 ${req.status()} ${await req.text().catch(() => '')}`).toBe(true);
      const code = await nextCode();
      await this.id('verify-code-input').fill(code);
      const verified = this.page.waitForResponse((r) => r.request().method() === 'POST' && r.url().includes('/verification/code'));
      await this.id('verify-submit-button').click();
      const res = await verified;
      if (code.startsWith('0') && attempt < maxRetries) {
        expect(res.status(), '0 으로 시작하는 코드는 v1 과 같이 거절된다').toBe(400);
        test.info().annotations.push({ type: 'known-v1-bug', description: `인증코드 ${code}: 웹이 숫자로 보내 앞자리 0 이 빠져 거절됨 → 다시 요청` });
        await this.id('verify-code-input').fill('');
        // v2 는 인증 메일을 1분에 한 번만 보낸다(40017). 사용자처럼 1분 기다렸다 다시 요청한다.
        test.setTimeout(test.info().timeout + 70_000);
        await this.page.waitForTimeout(61_000);
        continue;
      }
      expect(res.ok(), `코드 확인 응답 ${res.status()} (보낸 본문 ${res.request().postData()}, 메일 코드 ${code})`).toBe(true);
      break;
    }
    await expect(this.page).toHaveURL(/\/main$/);
    await expect(this.id('main-category-picker')).toBeVisible();
  }

  /** 메인의 태그 칩을 하나씩 눌러 본다. 각 칩마다 목록 요청이 성공하고 설명이 바뀌어야 한다. */
  async switchMainTags() {
    const chips = this.id('main-category-toggle-chip');
    const n = await chips.count();
    expect(n, '메인 태그 칩').toBeGreaterThan(0);
    const seen: string[] = [];
    for (let i = n - 1; i >= 0; i--) {
      const chip = chips.nth(i);
      if ((await chip.getAttribute('aria-selected')) === 'true') continue;
      const res = this.page.waitForResponse((r) => /\/v1\/tags\/main\/\d+\/evaluations/.test(r.url()) && r.request().method() === 'GET');
      await chip.click();
      expect((await res).ok(), '태그별 강의평 응답').toBe(true);
      await expect(chip).toHaveAttribute('aria-selected', 'true');
      await expect(this.id('main-evaluation-card').first().or(this.id('main-empty-review')).first()).toBeVisible();
      seen.push(await this.id('main-category-detail').innerText());
    }
    return seen;
  }

  /** 강의평 작성 전체 흐름. 끝나면 상세로 돌아와 있다. */
  async writeEvaluation(lectureId: number, content: string, { rating = 4, navigate = true } = {}) {
    if (navigate) await this.page.goto(`/create?id=${lectureId}`);
    await expect(this.page).toHaveURL(new RegExp(`/create\\?id=${lectureId}$`));
    await this.expectNotVerifyRedirect();
    await this.id('create-header-semester-button').click();
    await this.id('create-header-semester-listitem').first().click();
    await this.id('create-score-slider-top').fill('4', { force: true });
    await this.id('create-score-slider-left').fill('2', { force: true });
    await this.id('create-cta-button').click();
    await this.id('create-rating-star').nth(rating - 1).click();
    await this.id('create-content-input').fill(content);
    const res = this.page.waitForResponse((r) => r.request().method() === 'POST' && /\/v1\/semester-lectures\/\d+\/evaluations/.test(r.url()));
    await this.id('create-cta-button').click();
    const response = await res;
    expect(response.ok(), `강의평 작성 응답 ${response.status()} ${await response.text().catch(() => '')}`).toBe(true);
    await expect(this.page).toHaveURL(new RegExp(`/detail\\?id=${lectureId}$`));
    return (await response.json().catch(() => ({}))) as { id?: number };
  }

  async openMoreMenu(card: Locator) {
    await card.getByTestId('detail-evaluation-more-button').first().click();
  }

  /** 내 강의평 수정: 메뉴 → 수정 → 학기 다시 고름 → 다음 → 내용 바꿈 → 완료 */
  async editMyEvaluation(card: Locator, newContent: string) {
    await this.openMoreMenu(card);
    await this.page.getByText('강의평 수정', { exact: true }).click();
    await expect(this.page).toHaveURL(/\/lectures\/\d+\/evaluations\/edit\/\d+/);
    await this.id('create-header-semester-button').click();
    await this.id('create-header-semester-listitem').first().click();
    await this.id('create-cta-button').click();
    await this.id('create-content-input').fill(newContent);
    const res = this.page.waitForResponse((r) => r.request().method() === 'PATCH' && /\/v1\/evaluations\/\d+$/.test(r.url()));
    await this.id('create-cta-button').click();
    expect((await res).ok(), '강의평 수정 응답').toBe(true);
    await expect(this.page).toHaveURL(/\/detail\?id=\d+$/);
  }

  async deleteMyEvaluation(card: Locator) {
    await this.openMoreMenu(card);
    await this.page.getByText('강의평 삭제', { exact: true }).click();
    await expect(this.page.getByText('이 강의평을 삭제하시겠습니까?')).toBeVisible();
    const res = this.page.waitForResponse((r) => r.request().method() === 'DELETE' && /\/v1\/evaluations\/\d+$/.test(r.url()));
    await this.page.getByRole('button', { name: '삭제', exact: true }).click();
    expect((await res).ok(), '강의평 삭제 응답').toBe(true);
  }

  /** 좋아요 토글. 요청이 간 강의평 id 와 바뀐 상태를 돌려준다. */
  async toggleLike(card: Locator): Promise<{ evaluationId: number; liked: boolean }> {
    const button = card.getByTestId('like-button');
    const before = (await button.getAttribute('aria-checked')) === 'true';
    const res = this.page.waitForResponse((r) => /\/v1\/evaluations\/\d+\/likes$/.test(r.url()) && ['POST', 'DELETE'].includes(r.request().method()));
    await button.click();
    const response = await res;
    expect(response.ok(), '좋아요 응답').toBe(true);
    expect(response.request().method()).toBe(before ? 'DELETE' : 'POST');
    await expect(button).toHaveAttribute('aria-checked', String(!before));
    return { evaluationId: Number(response.url().match(/evaluations\/(\d+)\/likes/)![1]), liked: !before };
  }

  async report(card: Locator, reason: string) {
    await this.openMoreMenu(card);
    await this.id('detail-evaluation-sheet-report').click();
    await this.id('detail-evaluation-report-reason').fill(reason);
    const res = this.page.waitForResponse((r) => r.request().method() === 'POST' && /\/v1\/evaluations\/\d+\/report$/.test(r.url()));
    await this.id('detail-evaluation-report-confirm').click();
    return res;
  }

  /** SSR 로 받아 둔 검색 태그 중 첫 그룹의 첫 태그 */
  async firstSearchTag(): Promise<{ id: number; name: string }> {
    return this.page.evaluate(() => {
      const queries = (window as any).__NEXT_DATA__?.props?.pageProps?.dehydratedState?.queries ?? [];
      const data = queries.find((q: any) => q.queryKey?.[0] === 'tagInfos')?.state?.data;
      const groups: any[] = data?.tag_groups ?? [];
      const tag = groups.flatMap((g: any) => g.tags ?? [])[0];
      return tag && { id: tag.id, name: tag.name };
    });
  }

  /** 검색: 글자 + (선택) 태그 하나. 태그는 시트의 "필터 적용"이 검색을 다시 부른다. 결과 응답을 돌려준다. */
  async search(text: string, { withTag = true } = {}) {
    await this.page.goto('/search');
    await this.expectNotVerifyRedirect();
    const input = this.page.getByPlaceholder('검색어를 입력하세요');
    await input.fill(text);
    const isSearch = (r: Response) => r.request().method() === 'GET' && /\/v1\/lectures(\?|$)/.test(r.url());
    if (!withTag) {
      const res = this.page.waitForResponse((r) => isSearch(r) && new URL(r.url()).searchParams.get('query') === (text || null));
      await input.press('Enter');
      return { tag: undefined, response: await res };
    }
    const tag = await this.firstSearchTag();
    expect(tag, '검색 태그 목록(SSR)이 있어야 한다').toBeTruthy();
    await this.id('app-bar').locator('button').last().click();
    await this.page.getByText(tag.name, { exact: true }).click();
    const res = this.page.waitForResponse((r) => isSearch(r) && new URL(r.url()).searchParams.get('tags') === String(tag.id));
    await this.page.getByText('필터 적용', { exact: true }).click();
    return { tag, response: await res };
  }

  async gotoMyEvaluations() {
    await this.page.goto('/me/evaluations');
    await this.expectNotVerifyRedirect();
    await expect(this.id('my-evaluations-total-count')).toBeVisible();
  }
}
