/**
 * down (랩 phase down): 이관 중에 앱이 강의평 웹뷰를 열면 무엇이 보이는지 남긴다.
 * 판정: 웹이 토큰 쿠키를 지우거나 바꾸면 안 된다(다음에 열 때 로그아웃된 것처럼 된다). 화면은 기록만 한다.
 */
import { attachScreen, expect, test } from '../../lib/fixtures';
import { loadJson, requireStorage } from '../../lib/state';
import { evState, openWebView, type EvCreated } from './shared';

for (const entry of ['main', 'detail'] as const) {
  test(`이관 중 ${entry} 진입`, async ({ newContext, native }) => {
    const created = loadJson<EvCreated>(evState(native));
    const { context, ev, messages } = await openWebView(newContext, native, { token: created.token, storageState: requireStorage(`ev-${native}`) });
    const url = entry === 'main' ? '/main' : `/detail?id=${created.lectureId}&on_back=close`;
    const res = await ev.page.goto(url).catch((e: Error) => e);
    await ev.page.waitForTimeout(5_000);
    await attachScreen(ev.page, `down-${entry}`);

    const closeButton = await ev.id('close-button').count();
    if (closeButton) await ev.id('close-button').click().catch(() => {});
    const observed = {
      status: res instanceof Error ? res.message : res?.status(),
      url: ev.page.url(),
      closeButtonShown: closeButton > 0,
      bridgeMessages: [...messages],
    };
    await test.info().attach(`down-${entry}-observed.json`, { contentType: 'application/json', body: JSON.stringify(observed, null, 2) });

    const cookies = await context.cookies();
    expect(cookies.find((c) => c.name === 'x-access-token')?.value, '토큰 쿠키가 그대로여야 한다').toBe(created.token);
  });
}
