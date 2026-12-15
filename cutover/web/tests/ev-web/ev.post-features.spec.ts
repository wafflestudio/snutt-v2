/**
 * post-features (랩 phase v2): 컷오버 전 세션 그대로 강의평 기능(좋아요, 신고, 쓰기·고치기·지우기, 검색, 화면 모드)이 되는지.
 */
import { expect, test } from '../../lib/fixtures';
import { nativeChangeTheme } from '../../lib/native';
import { loadJson, requireStorage } from '../../lib/state';
import { evContent, evState, openWebView, type EvCreated } from './shared';

// 테스트끼리 기대는 데이터가 없도록 짰다. 하나가 실패해도 나머지 기능은 계속 본다(serial 이면 뒤가 건너뛰어진다).

const restored = async (newContext: Parameters<typeof openWebView>[0], native: 'android' | 'ios') => {
  const created = loadJson<EvCreated>(evState(native));
  return { created, ...(await openWebView(newContext, native, { token: created.token, storageState: requireStorage(`ev-${native}`) })) };
};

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
  // 대화상자는 닫혀도 DOM 에 남고(투명) 성공하면 입력이 비워진다
  await expect(ev.id('detail-evaluation-report-reason')).toHaveValue('');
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
