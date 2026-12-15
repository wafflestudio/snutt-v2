/**
 * post-survival (랩 phase v2): pre 의 쿠키(v1 토큰 포함)를 그대로 가진 웹뷰가 v2 에서도 로그인된 채 같은 화면을 보이는지.
 */
import { expect, test } from '../../lib/fixtures';
import { loadJson, requireStorage } from '../../lib/state';
import { captureDetailReference, captureMainReference, captureMyEvaluationsReference, evState, openWebView, type EvCreated } from './shared';

// 테스트끼리 기대는 데이터가 없도록 짰다. 하나가 실패해도 나머지 기능은 계속 본다(serial 이면 뒤가 건너뛰어진다).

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

test('쿠키를 새로 받은 웹뷰(인증 캐시 쿠키 없음)도 인증된 사용자로 열린다', async ({ newContext, native }) => {
  const created = loadJson<EvCreated>(evState(native));
  const { ev, context } = await openWebView(newContext, native, { token: created.token, nativeCookiesOnly: true });
  expect((await context.cookies()).some((c) => c.name === 'is-email-verified')).toBe(false);
  await ev.gotoMain();
});
