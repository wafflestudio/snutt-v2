import type { BrowserContext, BrowserContextOptions } from '@playwright/test';
import { ORIGINS } from '../../lib/env';
import { expect, Ref, test } from '../../lib/fixtures';
import { apiKey } from '../../lib/lab';
import { installBridge, nativeCookies, type Native, type Theme } from '../../lib/native';
import { ThemeMarket } from '../../lib/thememarket';

/** pre 가 만들고 post 가 확인하는 것 (.state/tm/<native>.json) */
export type TmCreated = {
  native: Native;
  run: string;
  token: string;
  /** pre 에서 게시한 내 테마의 이름과 게시 이름 */
  publishedTheme: string;
  publishName: string;
  /** 시드에서 이미 게시되어 있던 내 테마 이름 */
  seededPublished: string[];
  /** pre 에서 게시한 내 테마 시트의 첫 줄들 (제목·테마명) */
  sheetText: string;
};

export const tmState = (native: Native) => `tm/${native}.json`;

/**
 * 네이티브가 테마 마켓 웹뷰를 여는 것처럼: 쿠키 묶음(Android 는 theme 쿠키 없음) + 브릿지 없음,
 * 로드 뒤 Android 는 changeTheme 을 부른다(ThemeMarketWebViewContainer).
 */
export async function openThemeMarket(
  newContext: (o?: BrowserContextOptions) => Promise<BrowserContext>,
  native: Native,
  { token, storageState, theme = 'light' }: { token: string; storageState?: string; theme?: Theme },
) {
  const context = await newContext(storageState ? { storageState } : {});
  await context.addCookies(nativeCookies(native, 'theme-market', { origin: ORIGINS.themeMarket, token, apiKey: await apiKey(native), theme }));
  await installBridge(context, native, { withBridge: false });
  return { context, tm: new ThemeMarket(await context.newPage()) };
}

const ref = () => new Ref(test.info().project.name);

/** 내 테마 탭 기준: 글자 + 스크린샷. 다운로드 수가 바뀌는 마켓 목록은 기준으로 삼지 않는다. */
export async function captureMyReference(tm: ThemeMarket) {
  await tm.gotoMy();
  await expect(tm.myCards.first()).toBeVisible();
  const section = tm.page.getByText('나의 커스텀 테마', { exact: true }).locator('..');
  await ref().text('my-themes', section);
  await ref().shot('my-themes', tm.page);
}
