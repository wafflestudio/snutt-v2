/**
 * post (랩 phase v2): pre 의 쿠키(v1 토큰 포함)를 그대로 가진 웹뷰가 v2 에서도 같은 화면을 보이고, 모든 기능이 되는지.
 */
import { expect, test } from '../../lib/fixtures';
import { mailCode, persona, waitForMail } from '../../lib/lab';
import { nativeChangeTheme } from '../../lib/native';
import { loadJson, requireStorage } from '../../lib/state';
import {
  captureDetailReference,
  captureMainReference,
  captureMyEvaluationsReference,
  evContent,
  evState,
  openWebView,
  type EvCreated,
} from './shared';

test.describe.configure({ mode: 'serial' });

const restored = async (newContext: Parameters<typeof openWebView>[0], native: 'android' | 'ios') => {
  const created = loadJson<EvCreated>(evState(native));
  return { created, ...(await openWebView(newContext, native, { token: created.token, storageState: requireStorage(`ev-${native}`) })) };
};

test('기존 세션: 컷오버 전과 같은 화면이고 내 강의평·좋아요가 그대로다', async ({ newContext, native }) => {
  const { created, ev, messages } = await restored(newContext, native);

  await captureMainReference(ev);
  const details = await ev.switchMainTags();
  await test.info().attach('main-tag-details.txt', { contentType: 'text/plain', body: details.join('\n') });
  await expect(ev.id('main-evaluation-card').first()).toBeVisible();

  await ev.gotoDetail(created.lectureId);
  await captureDetailReference(ev, 'own');
  await expect(ev.card(created.marker)).toHaveCount(1);
  await expect(ev.cards.filter({ hasText: created.likedText }).first().getByTestId('like-button')).toHaveAttribute('aria-checked', 'true');
  await ev.id('close-button').click();
  await expect.poll(() => messages).toContainEqual(JSON.stringify({ name: 'close' }));

  await captureMyEvaluationsReference(ev);
  await ev.id('my-evaluations-evaluation-card').filter({ hasText: created.marker }).click();
  await expect(ev.page).toHaveURL(new RegExp(`/detail\\?id=${created.lectureId}`));
});

test('좋아요 취소·다시 좋아요, 신고', async ({ newContext, native }) => {
  const { created, ev } = await restored(newContext, native);
  await ev.gotoDetail(created.lectureId);
  const liked = () => ev.cards.filter({ hasText: created.likedText }).first();
  expect((await ev.toggleLike(liked())).liked).toBe(false);
  await ev.page.reload();
  await expect(liked().getByTestId('like-button')).toHaveAttribute('aria-checked', 'false');
  expect((await ev.toggleLike(liked())).liked).toBe(true);
  await ev.page.reload();
  await expect(liked().getByTestId('like-button')).toHaveAttribute('aria-checked', 'true');

  const res = await ev.report(liked(), `컷오버 E2E 신고 ${created.run}`);
  expect(res.ok(), `신고 응답 ${res.status()}`).toBe(true);
  await expect(ev.id('detail-evaluation-report-reason')).toHaveCount(0);
});

test('pre 에 쓴 강의평을 고치고 지우고, 새로 쓴다', async ({ newContext, native }) => {
  const { created, ev } = await restored(newContext, native);
  await ev.gotoMyEvaluations();
  const countText = async () => Number((await ev.id('my-evaluations-total-count').innerText()).match(/\d+/)![0]);
  const before = await countText();

  await ev.gotoDetail(created.lectureId, { onBackClose: false });
  const edited = `${created.marker} 수정됨`;
  await ev.editMyEvaluation(ev.card(created.marker), evContent(edited));
  await expect(ev.card(edited)).toHaveCount(1);
  await ev.page.reload();
  await expect(ev.card(edited)).toHaveCount(1);

  await ev.deleteMyEvaluation(ev.card(edited));
  await expect(ev.card(created.marker)).toHaveCount(0);
  await ev.gotoMyEvaluations();
  expect(await countText()).toBe(before - 1);

  const again = `${created.marker} v2`;
  await ev.writeEvaluation(created.lectureId, evContent(again));
  await expect(ev.card(again)).toHaveCount(1);
  await ev.gotoMyEvaluations();
  expect(await countText()).toBe(before);
});

test('검색(글자 + 태그) → 결과 → 상세, 최근 강의', async ({ newContext, native }) => {
  const { ev } = await restored(newContext, native);
  const { tag, response } = await ev.search('');
  expect(response.ok(), '검색 응답').toBe(true);
  expect(new URL(response.url()).searchParams.get('tags'), '고른 태그가 검색 요청에 실려야 한다').toBe(String(tag!.id));
  const body = (await response.json()) as { content?: { id: number; title: string }[] };
  const first = body.content?.[0];
  if (first) {
    await ev.page.getByText(first.title, { exact: true }).first().click();
    await expect(ev.page).toHaveURL(new RegExp(`/detail\\?id=${first.id}$`));
    await expect(ev.id('app-bar')).toContainText('강의평');
  } else {
    test.info().annotations.push({ type: 'note', description: `태그 '${tag!.name}' 검색 결과가 비어 상세 진입은 보지 않았다` });
  }

  await ev.gotoMain();
  if (await ev.id('main-recent').count()) {
    await ev.id('main-recent-more-link').click();
    await expect(ev.id('recent-semester').first().or(ev.id('recent-empty')).first()).toBeVisible();
  } else {
    test.info().annotations.push({ type: 'note', description: '지난 학기 수강 강의가 없어 /recent 는 보지 않았다' });
  }
});

test('쿠키를 새로 받은 웹뷰(인증 캐시 쿠키 없음)도 인증된 사용자로 열린다', async ({ newContext, native }) => {
  const created = loadJson<EvCreated>(evState(native));
  const { ev, context } = await openWebView(newContext, native, { token: created.token, nativeCookiesOnly: true });
  expect((await context.cookies()).some((c) => c.name === 'is-email-verified')).toBe(false);
  await ev.gotoMain();
});

test('네이티브 다크/라이트 전환', async ({ newContext, native }) => {
  const { ev } = await restored(newContext, native);
  await ev.gotoMain();
  const bg = () => ev.page.evaluate(() => getComputedStyle(document.body).backgroundColor);
  const light = await bg();
  await nativeChangeTheme(ev.page, native, 'reviews', 'dark');
  await expect.poll(bg).not.toBe(light);
  await nativeChangeTheme(ev.page, native, 'reviews', 'light');
  await expect.poll(bg).toBe(light);
});

test('이메일 미인증 사용자: 메일 코드로 인증하고 메인으로 간다', async ({ newContext, native }) => {
  const p = await persona(`ev-unverified-${native}`);
  const created = loadJson<EvCreated>(evState(native));
  expect(p.email?.endsWith('@snu.ac.kr'), '미인증 페르소나의 email 은 @snu.ac.kr 이어야 한다(웹은 아이디만 받는다)').toBe(true);
  const { ev } = await openWebView(newContext, native, { token: created.unverifiedToken, storageState: requireStorage(`ev-unverified-${native}`) });
  await ev.page.goto('/main');
  await expect(ev.page).toHaveURL(/\/verify$/);

  const since = new Date();
  await ev.id('verify-email-input').fill(p.email!.replace(/@snu\.ac\.kr$/, ''));
  const requested = ev.page.waitForResponse((r) => r.request().method() === 'POST' && /\/v1\/user\/email\/verification$/.test(r.url()));
  await ev.id('verify-request-code-button').click();
  expect((await requested).ok(), '인증 메일 요청 응답').toBe(true);
  const code = mailCode(await waitForMail(p.email!, { since }));
  await ev.id('verify-code-input').fill(code);
  const verified = ev.page.waitForResponse((r) => r.request().method() === 'POST' && r.url().includes('/verification/code'));
  await ev.id('verify-submit-button').click();
  const res = await verified;
  expect(res.ok(), `코드 확인 응답 ${res.status()} (웹은 코드를 Number(code) 로 보낸다: ${res.request().postData()})`).toBe(true);
  await expect(ev.page).toHaveURL(/\/main$/);
  await expect(ev.id('main-category-picker')).toBeVisible();
});
