/**
 * post-survival (랩 phase v2): pre 의 쿠키(v1 토큰)로 다시 연 테마 마켓이 같은 내 테마를 보이고 내 테마로 인식하는지.
 */
import { expect, test } from '../../lib/fixtures';
import { loadJson, requireStorage } from '../../lib/state';
import { captureMyReference, openThemeMarket, tmState, type TmCreated } from './shared';

// 테스트끼리 기대는 데이터가 없도록 짰다. 하나가 실패해도 나머지 기능은 계속 본다(serial 이면 뒤가 건너뛰어진다).

const restored = async (newContext: Parameters<typeof openThemeMarket>[0], native: 'android' | 'ios') => {
  const created = loadJson<TmCreated>(tmState(native));
  return { created, ...(await openThemeMarket(newContext, native, { token: created.token, storageState: requireStorage(`tm-${native}`) })) };
};

test('기존 세션: 내 테마가 컷오버 전과 같고(내 테마로 인식되고) 게시 상태가 남아 있다', async ({ newContext, native }) => {
  const { created, tm } = await restored(newContext, native);
  await captureMyReference(tm);
  await tm.openSheet(tm.myCard(created.publishedTheme), '내가 올린 테마');
  const sheetText = (await tm.sheet.innerText()).split('\n').map((l) => l.trim()).filter(Boolean).slice(0, 6).join(' | ');
  expect(sheetText, '게시한 내 테마 시트가 컷오버 전과 같아야 한다').toBe(created.sheetText);
  await tm.closeSheet();

  for (const name of created.seededPublished) {
    await tm.openSheet(tm.myCard(name), '내가 올린 테마');
    await tm.closeSheet();
  }

  await tm.search(created.publishName);
  await expect(tm.marketCard(created.publishName)).toHaveCount(1);
  // 마켓에서 내 테마를 열면 "담기" 가 없어야 한다 (theme.userId == user.id 가 v2 에서도 맞아야 한다)
  await tm.openSheet(tm.marketCard(created.publishName), '테마 다운로드');
  await expect(tm.sheet.getByText('담기', { exact: true })).toHaveCount(0);
  await tm.closeSheet();
});
