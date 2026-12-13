/**
 * pre (랩 phase v1): 네이티브처럼 로그인해 테마 마켓을 열고, 내 커스텀 테마 하나를 게시해 둔다. 기준 화면을 남긴다.
 */
import { expect, test } from '../../lib/fixtures';
import { nativeLogin, persona } from '../../lib/lab';
import { saveJson, saveStorage } from '../../lib/state';
import { captureMyReference, openThemeMarket, tmState, type TmCreated } from './shared';

test('내 테마 게시 후 기준 화면을 남긴다', async ({ newContext, native }) => {
  const p = await persona(`tm-${native}`);
  const { token } = await nativeLogin(native, p);
  const { context, tm } = await openThemeMarket(newContext, native, { token });

  await tm.gotoDownload();
  await tm.gotoMy();
  await expect(tm.myCards.first(), '내 커스텀 테마가 있어야 한다(랩 시드)').toBeVisible();

  // 아직 게시하지 않은 테마를 찾는다 (게시된 테마는 시트 제목이 "내가 올린 테마")
  const n = await tm.myCards.count();
  let target: string | undefined;
  for (let i = 0; i < n && !target; i++) {
    const card = tm.myCards.nth(i);
    await card.click();
    const unpublished = await tm.sheet.getByText('내 테마 올리기', { exact: true }).isVisible().catch(() => false);
    const name = (await card.innerText()).trim();
    await tm.closeSheet();
    if (unpublished) target = name;
  }
  expect(target, '게시하지 않은 커스텀 테마가 하나 있어야 한다(랩 시드)').toBeTruthy();

  const run = Date.now().toString(36);
  const publishName = `컷오버 ${native} ${run}`;
  await tm.publish(tm.myCard(target!), publishName);
  await tm.openSheet(tm.myCard(target!), '내가 올린 테마');
  await expect(tm.sheet.getByText(publishName, { exact: true })).toBeVisible();
  await tm.closeSheet();

  await tm.search(publishName);
  await expect(tm.marketCard(publishName)).toHaveCount(1);

  saveJson(tmState(native), { native, run, token, publishedTheme: target!, publishName } satisfies TmCreated);
  await captureMyReference(tm);
  await saveStorage(context, `tm-${native}`);
});
