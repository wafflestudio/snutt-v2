/**
 * post-features (랩 phase v2): 컷오버 전 세션 그대로 게시·내리기·다운로드·검색·화면 모드가 되는지.
 */
import { expect, test } from '../../lib/fixtures';
import { nativeChangeTheme } from '../../lib/native';
import { loadJson, requireStorage } from '../../lib/state';
import { openThemeMarket, tmState, type TmCreated } from './shared';

// 테스트끼리 기대는 데이터가 없도록 짰다. 하나가 실패해도 나머지 기능은 계속 본다(serial 이면 뒤가 건너뛰어진다).

const restored = async (newContext: Parameters<typeof openThemeMarket>[0], native: 'android' | 'ios') => {
  const created = loadJson<TmCreated>(tmState(native));
  return { created, ...(await openThemeMarket(newContext, native, { token: created.token, storageState: requireStorage(`tm-${native}`) })) };
};

test('내리기 → 다시 게시', async ({ newContext, native }) => {
  const { created, tm } = await restored(newContext, native);
  await tm.gotoMy();
  await tm.unpublish(tm.myCard(created.publishedTheme));
  await tm.openSheet(tm.myCard(created.publishedTheme), '내 테마 올리기');
  await tm.closeSheet();
  await tm.search(created.publishName);
  await expect(tm.marketCard(created.publishName)).toHaveCount(0);

  const again = `${created.publishName} v2`;
  await tm.gotoMy();
  await tm.publish(tm.myCard(created.publishedTheme), again);
  await tm.search(again);
  await expect(tm.marketCard(again)).toHaveCount(1);
});

test('다운로드 탭: Best·친구, 전체 보기, 남의 테마 담기', async ({ newContext, native }) => {
  const { created, tm } = await restored(newContext, native);
  await tm.gotoDownload();
  await expect(tm.marketCards.filter({ hasNotText: created.publishName }).first(), 'Best 에 남의 테마가 있어야 한다(랩 시드)').toBeVisible();

  // 담기: 이 페르소나가 아직 받지 않은 테마여야 한다(시드의 Best 테마는 이미 받은 것일 수 있다).
  // 다른 네이티브 프로젝트가 pre 에 게시한 테마를 검색해서 담는다.
  const other = (['android', 'ios'] as const).find((n) => n !== native)!;
  const otherName = loadJson<TmCreated>(tmState(other)).publishName;
  await tm.search(otherName);
  await tm.download(tm.marketCards.filter({ hasText: otherName }).first());

  await tm.goto('/download/best');
  await expect(tm.marketCards.first()).toBeVisible();
  await tm.page.getByText('돌아가기', { exact: true }).click();
  await tm.goto('/download/friends');
  await expect(tm.page.getByText('돌아가기', { exact: true })).toBeVisible();

  await tm.search(`없는-테마-${created.run}`);
  await expect(tm.page.getByText('일치하는 테마가 없습니다.')).toBeVisible();
});

test('네이티브 다크/라이트 전환', async ({ newContext, native }) => {
  const { tm } = await restored(newContext, native);
  await tm.gotoMy();
  await nativeChangeTheme(tm.page, native, 'theme-market', 'dark');
  await expect(tm.page.locator('html')).toHaveAttribute('data-theme', 'dark');
  await nativeChangeTheme(tm.page, native, 'theme-market', 'light');
  await expect(tm.page.locator('html')).toHaveAttribute('data-theme', 'light');
});
