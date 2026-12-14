import type { BrowserContext, BrowserContextOptions } from '@playwright/test';
import { EvWeb } from '../../lib/evweb';
import { ORIGINS } from '../../lib/env';
import { expect, Ref, test } from '../../lib/fixtures';
import { apiKey } from '../../lib/lab';
import { installBridge, nativeCookies, type Native, type Theme } from '../../lib/native';
import { hasState, loadJson } from '../../lib/state';

/** pre 가 만들고 post 가 확인하는 것 (.state/ev/<native>.json) */
export type EvCreated = {
  native: Native;
  run: string;
  token: string;
  unverifiedToken: string;
  lectureId: number;
  /** 내 강의평 내용 맨 앞의 표지. 카드를 찾을 때 쓴다(긴 내용은 접혀 보이므로 앞부분으로 찾는다) */
  marker: string;
  /** 좋아요를 눌러 둔 남의 강의평 내용 앞부분 */
  likedText: string;
  /** 이 페르소나가 쓴 강의평 내용 앞부분들(다른 네이티브 프로젝트가 좋아요 대상에서 뺀다) */
  myReviewTexts: string[];
};

export const evState = (native: Native) => `ev/${native}.json`;

/** 다른 네이티브 프로젝트가 이미 고른 강의 (같은 단계에서 먼저 돈 쪽) */
export function lecturesUsedByOthers(native: Native): number[] {
  return (['android', 'ios'] as const)
    .filter((n) => n !== native && hasState(evState(n)))
    .map((n) => loadJson<EvCreated>(evState(n)).lectureId);
}

/** 다른 네이티브 프로젝트의 페르소나가 쓴 강의평. 그 글에 좋아요를 누르면 그쪽 기준 화면(좋아요 수)이 바뀐다. */
export function reviewTextsOfOthers(native: Native): string[] {
  return (['android', 'ios'] as const)
    .filter((n) => n !== native && hasState(evState(n)))
    .flatMap((n) => loadJson<EvCreated>(evState(n)).myReviewTexts ?? []);
}

export const evContent = (marker: string, suffix = '') =>
  `${marker} 컷오버 E2E 가 남긴 강의평입니다. 서른 글자 제한을 넘기려고 조금 길게 씁니다.${suffix}`;

/**
 * 네이티브 앱이 웹뷰를 여는 것처럼 컨텍스트를 만든다: 쿠키 묶음 + JS 브릿지.
 * storageState 가 있으면 그 쿠키 위에 네이티브 쿠키를 다시 심는다(앱은 열 때마다 심는다).
 */
export async function openWebView(
  newContext: (o?: BrowserContextOptions) => Promise<BrowserContext>,
  native: Native,
  { token, storageState, theme = 'light', nativeCookiesOnly = false }: { token: string; storageState?: string; theme?: Theme; nativeCookiesOnly?: boolean },
) {
  const context = await newContext(storageState && !nativeCookiesOnly ? { storageState } : {});
  await context.addCookies(nativeCookies(native, 'reviews', { origin: ORIGINS.evWeb, token, apiKey: await apiKey(native), theme }));
  const messages = await installBridge(context, native);
  return { context, messages, ev: new EvWeb(await context.newPage()) };
}

export const ref = () => new Ref(test.info().project.name);

/** 상세 화면 기준: 요약 + 카드 글자 전체, 그리고 첫 화면 스크린샷 */
export async function captureDetailReference(ev: EvWeb, name: string) {
  await expect(ev.cards.first()).toBeVisible();
  await ref().text(`detail-${name}`, ev.page.locator('#__next'));
  await ref().shot(`detail-${name}`, ev.page);
}

export async function captureMyEvaluationsReference(ev: EvWeb) {
  await ev.gotoMyEvaluations();
  await expect(ev.id('my-evaluations-evaluation-card').first()).toBeVisible();
  await ref().text('my-evaluations', ev.page.locator('#__next'));
}

export async function captureMainReference(ev: EvWeb) {
  await ev.gotoMain();
  await ref().text('main-tags', ev.id('main-category-picker'));
}
