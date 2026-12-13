/**
 * pre (랩 phase v1): 네이티브처럼 로그인해 커스텀 테마를 만들고, 테마 마켓에서 게시해 둔다. 기준 화면을 남긴다.
 */
import { expect, test } from '../../lib/fixtures';
import { nativeCreateCustomTheme, nativeLogin, persona } from '../../lib/lab';
import { saveJson, saveStorage } from '../../lib/state';
import { captureMyReference, openThemeMarket, tmState, type TmCreated } from './shared';

test('내 테마 게시 후 기준 화면을 남긴다', async ({ newContext, native }) => {
  const p = await persona(`tm-${native}`);
  const { token } = await nativeLogin(native, p);
  const { context, tm } = await openThemeMarket(newContext, native, { token });

  await tm.gotoDownload();

  // 게시할 테마: 네이티브 앱처럼 API 로 커스텀 테마를 하나 만든다(웹에는 만드는 화면이 없다).
  const run = Date.now().toString(36);
  const target = `컷오버 테마 ${native} ${run}`;
  await nativeCreateCustomTheme(native, token, target);
  await tm.gotoMy();
  await expect(tm.myCard(target)).toHaveCount(1);

  // 시드에 이미 게시된 내 테마가 있으면 기억해 둔다 (post 에서도 "내가 올린 테마" 로 열려야 한다)
  const seededPublished: string[] = [];
  for (const name of (await tm.myCards.allInnerTexts()).map((t) => t.trim())) {
    if (name === target) continue;
    await tm.myCard(name).first().click();
    if (await tm.sheet.getByText('내가 올린 테마', { exact: true }).isVisible()) seededPublished.push(name);
    await tm.closeSheet();
  }
  await tm.openSheet(tm.myCard(target), '내 테마 올리기');
  await tm.closeSheet();

  const publishName = `컷오버 ${native} ${run}`;
  await tm.publish(tm.myCard(target), publishName);
  await tm.openSheet(tm.myCard(target), '내가 올린 테마');
  // 시트의 테마명은 publishInfo.publishName || name 이다. v1 의 GET /v1/themes 는 내 테마에 publishInfo 를 주지 않아
  // 테마 이름이 보인다. 무엇이 보였는지 남겨 두고 post 에서 같아야 한다.
  const sheetText = (await tm.sheet.innerText()).split('\n').map((l) => l.trim()).filter(Boolean).slice(0, 6).join(' | ');
  await tm.closeSheet();

  await tm.search(publishName);
  await expect(tm.marketCard(publishName)).toHaveCount(1);

  saveJson(tmState(native), { native, run, token, publishedTheme: target, publishName, seededPublished, sheetText } satisfies TmCreated);
  await captureMyReference(tm);
  await saveStorage(context, `tm-${native}`);
});
