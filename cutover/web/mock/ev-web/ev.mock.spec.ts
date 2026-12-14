/**
 * 강의평 웹뷰 셀렉터·흐름 검증 (APP_ENV=test 빌드, 서버·브라우저 MSW).
 * mock 데이터는 TEST_* 쿠키로 고른다. 상태가 없으므로 요청·화면 요소까지만 본다.
 */
import type { BrowserContext } from '@playwright/test';
import { EvWeb } from '../../lib/evweb';
import { expect, test } from '../../lib/fixtures';
import { installBridge, nativeChangeTheme, nativeCookies } from '../../lib/native';

const ORIGIN = 'http://localhost:15174';

async function open(newContext: () => Promise<BrowserContext>, native: 'android' | 'ios', testCookies: Record<string, string>) {
  const context = await newContext();
  await context.addCookies([
    ...nativeCookies(native, 'reviews', { origin: ORIGIN, token: 'mock-token', apiKey: 'mock-key' }),
    ...Object.entries(testCookies).map(([name, value]) => ({ name, value, url: ORIGIN })),
  ]);
  const messages = await installBridge(context, native);
  // 앱 mock 이 MSW 서비스워커를 await 없이 시작해서, 첫 화면의 브라우저 요청이 실제 서버(404)로 새어 나간다.
  // 서비스워커가 페이지를 잡을 때까지 한 번 데워 둔다. (mock 전용 우회, 랩과 무관)
  const ev = new EvWeb(await context.newPage());
  await ev.page.goto('/main');
  await ev.page.waitForFunction(() => !!navigator.serviceWorker?.controller, null, { timeout: 15_000 }).catch(async () => {
    await ev.page.reload();
    await ev.page.waitForFunction(() => !!navigator.serviceWorker?.controller, null, { timeout: 15_000 });
  });
  return { ev, messages, context };
}

test('메인: 태그 전환, 피드에서 강의 고르기', async ({ newContext, native }) => {
  const { ev } = await open(newContext, native, { TEST_MAIN_EVALUATION_EXIST: 'true', TEST_USER_EMAIL_VERIFIED: 'true' });
  await ev.gotoMain();
  const details = await ev.switchMainTags();
  expect(details.length).toBeGreaterThan(0);
  expect(await ev.pickLectureFromFeed([])).toBe(353);
});

test('상세 딥링크(on_back=close): 닫기 버튼이 네이티브 브릿지로 close 를 보낸다', async ({ newContext, native }) => {
  const { ev, messages } = await open(newContext, native, { TEST_DETAIL_EVALUATION_EXIST: 'true', TEST_USER_EMAIL_VERIFIED: 'true' });
  await ev.gotoDetail(353);
  await expect(ev.cards.first()).toBeVisible();
  await ev.id('close-button').click();
  await expect.poll(() => messages).toContainEqual(JSON.stringify({ name: 'close' }));
});

test('상세: 좋아요 요청, 신고', async ({ newContext, native }) => {
  const { ev } = await open(newContext, native, {
    TEST_DETAIL_EVALUATION_EXIST: 'true',
    TEST_DETAIL_MY_EVALUATION_EXIST: 'true',
    TEST_USER_EMAIL_VERIFIED: 'true',
  });
  await ev.gotoDetail(353);
  const other = ev.cards.nth(1);
  const like = ev.page.waitForRequest((r) => r.method() === 'DELETE' && r.url().includes('/v1/evaluations/27/likes'));
  await other.getByTestId('like-button').click();
  await like;
  expect((await ev.report(other, '컷오버 신고 테스트')).ok()).toBe(true);
});

test('강의평 작성 흐름', async ({ newContext, native }) => {
  const { ev } = await open(newContext, native, { TEST_USER_EMAIL_VERIFIED: 'true', TEST_RECENT_LECTURES_EXIST: 'true' });
  const content = '컷오버 mock 강의평입니다. 서른 글자를 넘기기 위해 조금 더 길게 씁니다.';
  const req = ev.page.waitForRequest((r) => r.method() === 'POST' && r.url().includes('/evaluations'));
  // 새로 연 페이지의 첫 요청은 mock 서비스워커를 빠져나가므로(위 open 주석) 앱 안에서 이동해 들어간다
  await ev.gotoMain();
  await ev.id('main-recent-lecture-card').filter({ hasText: '생물학' }).getByTestId('main-recent-lecture-write-button').click();
  await ev.writeEvaluation(2512, content, { navigate: false });
  expect((await req).postDataJSON()).toMatchObject({ content, rating: 4 });
});

test('내 강의평 수정·삭제 메뉴', async ({ newContext, native }) => {
  const { ev } = await open(newContext, native, {
    TEST_DETAIL_EVALUATION_EXIST: 'true',
    TEST_DETAIL_MY_EVALUATION_EXIST: 'true',
    TEST_USER_EMAIL_VERIFIED: 'true',
  });
  // 배포 ref 의 mock 에 없는 핸들러(강의평 단건 조회·수정·삭제)는 여기서 채운다
  await ev.page.context().route(/\/api\/v1\/evaluations\/\d+$/, (route) =>
    route.request().method() === 'GET'
      ? route.fulfill({ json: { id: 6260, content: '기존 내용', rating: 4, grade_satisfaction: 3, teaching_skill: 3, gains: 3, life_balance: 3, year: 2016, semester: 1 } })
      : route.fulfill({ json: {} }),
  );
  await ev.gotoDetail(353, { onBackClose: false });
  await ev.deleteMyEvaluation(ev.cards.first());
  await ev.editMyEvaluation(ev.cards.first(), '컷오버 mock 수정 강의평입니다. 서른 글자를 넘기기 위해 조금 더 길게 씁니다.');
});

test('검색(글자 + 태그), 내 강의평, 최근 강의', async ({ newContext, native }) => {
  const { ev } = await open(newContext, native, { TEST_USER_EMAIL_VERIFIED: 'true', TEST_MY_EVALUATION_EXIST: 'true', TEST_RECENT_LECTURES_EXIST: 'true' });
  // mock 의 /v1/tags/search 는 빈 tag_groups 를 준다(배포 ref 의 TODO). 태그 선택은 랩에서만 검증된다.
  await ev.page.goto('/search');
  expect(await ev.firstSearchTag()).toBeUndefined();
  // mock 에는 /v1/lectures(검색) 핸들러도 없다. 요청 모양까지만 본다.
  const { response } = await ev.search('컴', { withTag: false });
  expect(new URL(response.url()).searchParams.get('query')).toBe('컴');
  await ev.gotoMyEvaluations();
  await expect(ev.id('my-evaluations-evaluation-card').first()).toBeVisible();
  await ev.gotoMain();
  await ev.id('main-recent-more-link').click();
  await expect(ev.id('recent-semester').first()).toBeVisible();
});

test('이메일 미인증 사용자는 /verify 로 가고 메일 코드로 인증한다', async ({ newContext, native }) => {
  const { ev } = await open(newContext, native, { TEST_USER_EMAIL_VERIFIED: 'false', TEST_USER_EMAIL_VERIFICATION_CODE: '937702' });
  await ev.page.goto('/main');
  await expect(ev.page).toHaveURL(/\/verify$/);
  await ev.id('verify-email-input').fill('woohm402');
  await ev.id('verify-request-code-button').click();
  await ev.id('verify-code-input').fill('937702');
  const req = ev.page.waitForRequest((r) => r.method() === 'POST' && r.url().includes('/verification/code'));
  await ev.id('verify-submit-button').click();
  expect((await req).postData()).toBe(JSON.stringify({ code: 937702 }));
});

test('네이티브 다크/라이트 전환', async ({ newContext, native }) => {
  const { ev } = await open(newContext, native, { TEST_USER_EMAIL_VERIFIED: 'true' });
  await ev.gotoMain();
  const bg = () => ev.page.evaluate(() => getComputedStyle(document.body).backgroundColor);
  const light = await bg();
  await nativeChangeTheme(ev.page, native, 'reviews', 'dark');
  await expect.poll(bg).not.toBe(light);
  await nativeChangeTheme(ev.page, native, 'reviews', 'light');
  await expect.poll(bg).toBe(light);
});
