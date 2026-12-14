/**
 * down (랩 phase down): 이관 중 테마 마켓을 열면 보이는 화면을 남긴다(루트 레이아웃이 /v1/users/me 를 기다리므로 500 이 예상된다).
 * 판정은 토큰 쿠키가 그대로인지 하나뿐이다.
 */
import { attachScreen, expect, test } from '../../lib/fixtures';
import { loadJson, requireStorage } from '../../lib/state';
import { openThemeMarket, tmState, type TmCreated } from './shared';

test('이관 중 /download 진입', async ({ newContext, native }) => {
  const created = loadJson<TmCreated>(tmState(native));
  const { context, tm } = await openThemeMarket(newContext, native, { token: created.token, storageState: requireStorage(`tm-${native}`) });
  const res = await tm.page.goto('/download').catch((e: Error) => e);
  await tm.page.waitForTimeout(3_000);
  await attachScreen(tm.page, 'down-download');
  await test.info().attach('down-observed.json', {
    contentType: 'application/json',
    body: JSON.stringify({ status: res instanceof Error ? res.message : res?.status(), url: tm.page.url() }, null, 2),
  });
  expect((await context.cookies()).find((c) => c.name === 'x-access-token')?.value).toBe(created.token);
});
