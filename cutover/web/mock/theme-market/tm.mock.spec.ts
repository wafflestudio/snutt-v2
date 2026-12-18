/**
 * 테마 마켓 셀렉터·흐름 검증. 앱에 mock 모드가 없어 mock/theme-market-stub.mjs(18090)를 API 로 빌드한 것을 띄운다.
 * 스텁은 메모리 상태를 바꾸므로 테스트 순서에 기대는 부분이 있다(serial).
 */
import type { BrowserContext } from '@playwright/test';
import { expect, test } from '../../lib/fixtures';
import { installBridge, nativeChangeTheme, nativeCookies } from '../../lib/native';
import { ThemeMarket } from '../../lib/thememarket';

test.describe.configure({ mode: 'serial' });

const ORIGIN = 'http://localhost:15175';

async function open(newContext: () => Promise<BrowserContext>, native: 'android' | 'ios', token = 'stub-token') {
  const context = await newContext();
  await context.addCookies(nativeCookies(native, 'theme-market', { origin: ORIGIN, token, apiKey: 'stub' }));
  await installBridge(context, native, { withBridge: false });
  return new ThemeMarket(await context.newPage());
}

test('다운로드 탭: Best·친구 목록, 다른 사람 테마 담기', async ({ newContext, native }) => {
  const tm = await open(newContext, native);
  await tm.gotoDownload();
  await expect(tm.marketCard('친구가 올린 테마')).toHaveCount(2); // Best 와 친구 목록에 모두
  await tm.download(tm.marketCard('인기 테마 하나'));
  // 내 테마는 담기 버튼이 없다 (theme.userId == user.id)
  await tm.openSheet(tm.marketCard('내가 올린 둘째'), '테마 다운로드');
  await expect(tm.sheet.getByText('담기', { exact: true })).toHaveCount(0);
  await tm.closeSheet();
});

test('전체 보기(best/friends)와 돌아가기, 검색', async ({ newContext, native }) => {
  const tm = await open(newContext, native);
  await tm.goto('/download/best');
  await expect(tm.marketCards.first()).toBeVisible();
  await tm.goto('/download/friends');
  await expect(tm.marketCard('친구가 올린 테마')).toBeVisible();
  await tm.search('인기');
  await expect(tm.marketCards).toHaveCount(2);
  await tm.search('없는테마');
  await expect(tm.page.getByText('일치하는 테마가 없습니다.')).toBeVisible();
});

test('내 테마: 목록(다운로드 받은 것 제외), 올리기, 내리기', async ({ newContext, native }) => {
  const tm = await open(newContext, native);
  await tm.gotoMy();
  await expect(tm.myCards).toHaveCount(2);
  await expect(tm.myCard('받은 테마')).toHaveCount(0);
  await tm.publish(tm.myCard('내 첫 테마'), `컷오버 ${native}`);
  await tm.openSheet(tm.myCard('내 첫 테마'), '내가 올린 테마');
  await tm.closeSheet();
  await tm.unpublish(tm.myCard('내 첫 테마'));
  await tm.openSheet(tm.myCard('내 첫 테마'), '내 테마 올리기');
  await tm.closeSheet();
});

test('네이티브 다크/라이트 전환', async ({ newContext, native }) => {
  const tm = await open(newContext, native);
  await tm.gotoMy();
  expect(await tm.dataTheme()).toBe('light');
  await nativeChangeTheme(tm.page, native, 'theme-market', 'dark');
  await expect(tm.page.locator('html')).toHaveAttribute('data-theme', 'dark');
  await tm.page.reload();
  await expect(tm.page.locator('html'), 'changeTheme 이 쓴 theme 쿠키로 다시 열어도 어둡다').toHaveAttribute('data-theme', 'dark');
  await nativeChangeTheme(tm.page, native, 'theme-market', 'light');
  await expect(tm.page.locator('html')).toHaveAttribute('data-theme', 'light');
});

test('토큰이 틀리면 루트 레이아웃이 500 을 낸다 (랩 post 에서 이 화면이 나오면 실패)', async ({ newContext, native }) => {
  const tm = await open(newContext, native, 'wrong');
  const res = await tm.page.goto('/my');
  expect(res?.status()).toBe(500);
});
