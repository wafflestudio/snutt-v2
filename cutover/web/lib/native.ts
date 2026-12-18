/**
 * 네이티브 앱의 웹뷰 컨테이너 흉내.
 * 근거:
 *  - Android 3.13.2: feature/reviews/ReviewWebViewContainer.kt, feature/thememarket/ThemeMarketWebViewContainer.kt,
 *    ReviewBottomSheetRoute.kt (addJavascriptInterface(CloseBridge, "Snutt"))
 *  - iOS 4.2.0: ReviewsWebViewModel.swift, ThemeMarketViewModel.swift, AppMetadata.swift(keyForHeader),
 *    SwiftUIWebView.swift (setColorScheme: theme 쿠키 + changeTheme 호출), ReviewsWebScene.swift (handler "snutt")
 */
import { devices, type BrowserContext, type BrowserContextOptions, type Page } from '@playwright/test';

export type Native = 'android' | 'ios';
export type WebView = 'reviews' | 'theme-market';
export type Theme = 'light' | 'dark';

const ANDROID = { appVersion: '3.13.2', sdkInt: '35' };
const IOS = { appVersion: '4.2.0', build: '1', osVersion: '18.5', model: 'iPhone15,4', deviceId: '0C0FFEE0-0000-4000-8000-000000000001' };

export function nativeContextOptions(native: Native): BrowserContextOptions {
  const d = native === 'android' ? devices['Pixel 7'] : devices['iPhone 14'];
  // 브라우저 엔진은 프로젝트(chromium)가 정한다. 뷰포트·UA·터치만 기기 값을 쓴다.
  const { defaultBrowserType: _ignored, ...rest } = d;
  return rest;
}

type CookieInput = { origin: string; token: string; apiKey: string; theme?: Theme };

/** 네이티브가 웹뷰를 열기 직전에 심는 쿠키 묶음. 전부 HttpOnly 아님(웹이 js-cookie 로 읽는다). */
export function nativeCookies(native: Native, view: WebView, { origin, token, apiKey, theme = 'light' }: CookieInput) {
  const pairs: Record<string, string> =
    native === 'android'
      ? {
          'x-access-apikey': apiKey,
          'x-access-token': token,
          'x-os-type': 'android',
          'x-os-version': ANDROID.sdkInt,
          'x-app-version': ANDROID.appVersion,
          'x-app-type': 'release',
          // Android 는 강의평 웹뷰에만 theme 쿠키를 심는다. 테마 마켓은 로드 뒤 changeTheme 만 부른다.
          ...(view === 'reviews' ? { theme } : {}),
        }
      : {
          'x-access-token': token,
          'x-app-version': IOS.appVersion,
          'x-app-type': 'release',
          'x-os-type': 'ios',
          'x-os-version': IOS.osVersion,
          'x-access-apikey': apiKey,
          'x-build-number': IOS.build,
          'x-device-id': IOS.deviceId,
          'x-device-model': IOS.model,
          'x-language': 'ko',
          theme,
        };
  return Object.entries(pairs).map(([name, value]) => ({ name, value, url: origin }));
}

/**
 * JS 브릿지 스텁. 웹이 보낸 메시지를 테스트가 읽을 수 있게 모은다.
 * Android 는 강의평 상세 바텀시트에서만 window.Snutt 를 등록한다(withBridge=false 로 탭 진입을 흉내).
 */
export async function installBridge(context: BrowserContext, native: Native, { withBridge = true } = {}) {
  const messages: string[] = [];
  await context.exposeBinding('__cutoverBridge', (_source, message: string) => {
    messages.push(message);
  });
  if (withBridge) {
    await context.addInitScript((native) => {
      const post = { postMessage: (message: string) => (window as any).__cutoverBridge(message) };
      if (native === 'android') (window as any).Snutt = post;
      else Object.defineProperty(window, 'webkit', { value: { messageHandlers: { snutt: post } }, configurable: true });
    }, native);
  }
  return messages;
}

/** 다크/라이트 전환 때 네이티브가 하는 일 */
export async function nativeChangeTheme(page: Page, native: Native, view: WebView, theme: Theme) {
  if (native === 'ios') {
    await page.context().addCookies([{ name: 'theme', value: theme, url: new URL(page.url()).origin }]);
    await page.evaluate((t) => (window as any).changeTheme(t), theme);
  } else if (view === 'theme-market') {
    await page.evaluate((t) => (window as any).changeTheme && (window as any).changeTheme(t), theme);
  } else {
    // Android 강의평 웹뷰는 changeTheme 을 부르지 않는다. 쿠키를 바꾸고 다시 연다(reload()).
    await page.context().addCookies([{ name: 'theme', value: theme, url: new URL(page.url()).origin }]);
    await page.reload();
  }
}
