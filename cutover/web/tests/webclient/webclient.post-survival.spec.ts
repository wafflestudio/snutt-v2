/**
 * post-survival (랩 phase v2): pre 의 브라우저 상태를 그대로 되살려(다시 로그인하지 않고) 로그인이 유지되고 컷오버 전과 같은 화면인지 본다.
 * post 하위 단계: post-survival → post-features → post-fresh (Android·iOS 와 같다. 웹에는 post-links 가 없다).
 */
import { expect, test } from '../../lib/fixtures';
import { persona } from '../../lib/lab';
import { loadJson, requireStorage, restoreSessionStorage } from '../../lib/state';
import { WebClient } from '../../lib/webclient';
import { captureMainReference, captureMyPageReference, type WebCreated } from './shared';

// 테스트끼리 기대는 데이터가 없도록 짰다. 하나가 실패해도 나머지 기능은 계속 본다(serial 이면 뒤가 건너뛰어진다).

async function restoredMain(newContext: (o?: object) => Promise<import('@playwright/test').BrowserContext>) {
  const page = await (await newContext({ storageState: requireStorage('webclient-main') })).newPage();
  return new WebClient(page);
}

test('기존 로그인 유지 세션: 다시 로그인하지 않아도 로그인 상태이고, 컷오버 전과 같은 화면이다', async ({ newContext }) => {
  const p = await persona('web-main');
  const created = loadJson<WebCreated>('webclient/created.json');
  const wc = await restoredMain(newContext);
  await wc.goto('/');
  await wc.expectMainReady(p.localId);
  expect((await wc.storedToken()).local, '클라이언트가 가진 v1 토큰이 그대로여야 한다').toBe(created.token);
  expect(await wc.currentCourseBook(), '기본 학기').toBe(created.courseBook);
  expect(await wc.page.evaluate(() => localStorage.getItem('timetable_display_mode')), '시간표 모드 설정').toBe(
    loadJson<string | null>('webclient/display-mode.json'),
  );

  await captureMainReference(wc, 'default');
  await wc.selectTimetable(created.timetable);
  await captureMainReference(wc, 'created');
  await captureMyPageReference(wc, 'web-main');
});

test('로그인 유지 없이 열어 둔 탭(sessionStorage)도 그대로 로그인되어 있다', async ({ newContext }) => {
  const p = await persona('web-delete');
  const context = await newContext();
  await restoreSessionStorage(context, 'webclient-session');
  const wc = new WebClient(await context.newPage());
  await wc.goto('/');
  await wc.expectMainReady(p.localId);
});

test('소셜 전용 계정: 연동 표시가 컷오버 전과 같다', async ({ newContext }) => {
  const page = await (await newContext({ storageState: requireStorage('webclient-social') })).newPage();
  const wc = new WebClient(page);
  await wc.goto('/');
  await wc.expectMainReady();
  await captureMyPageReference(wc, 'web-social');
});
