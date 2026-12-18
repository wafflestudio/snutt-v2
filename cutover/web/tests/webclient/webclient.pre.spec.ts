/**
 * pre (랩 phase v1): 실제 UI 로 로그인하고, post 에서 확인할 데이터와 기준 화면을 남긴다.
 */
import { expect, test } from '../../lib/fixtures';
import { nativeTimetableThemeColorCount, persona } from '../../lib/lab';
import { saveJson, saveSessionStorage, saveStorage } from '../../lib/state';
import { TOKEN_KEY, WebClient } from '../../lib/webclient';
import { CUSTOM_LECTURE, captureMainReference, captureMyPageReference, type WebCreated } from './shared';

test.describe.configure({ mode: 'serial' });

test('web-main: 로그인 유지로 로그인하고 시간표·강의·관심강좌를 만든다', async ({ newContext }) => {
  const p = await persona('web-main');
  const context = await newContext();
  const page = await context.newPage();
  const wc = new WebClient(page);

  await wc.goto('/');
  await wc.login(p.localId!, p.password!, { keep: true });
  await wc.expectMainReady(p.localId);
  const token = (await wc.storedToken()).local;
  expect(token, '로그인 유지면 localStorage 에 토큰이 있어야 한다').toBeTruthy();

  // 꽉 찬/실제 시간 모드는 브라우저(localStorage)에만 남는 설정이다. 바꿔 두고 컷오버 뒤에도 남는지 본다.
  // 기준 화면이 이 모드로 그려지도록 가장 먼저 바꾼다.
  await wc.gotoMyPage();
  await page.getByTestId('display-mode-toggle').click();
  saveJson('webclient/display-mode.json', await page.evaluate(() => localStorage.getItem('timetable_display_mode')));
  await page.getByTestId('logo').click();
  await wc.expectMainReady(p.localId);


  const run = Date.now().toString(36);
  const created: WebCreated = {
    run,
    token: token!,
    courseBook: await wc.currentCourseBook(),
    timetable: `컷오버 ${run}`,
    spareTimetable: `컷오버 삭제용 ${run}`,
    lecture: '',
    bookmark: '',
    custom: { ...CUSTOM_LECTURE, title: `${CUSTOM_LECTURE.title} ${run}` },
  };

  await wc.createTimetable(created.spareTimetable);
  await expect(wc.tab(created.spareTimetable)).toHaveCount(1);
  await wc.createTimetable(created.timetable);
  await wc.selectTimetable(created.timetable);

  await wc.search('');
  created.lecture = await wc.addFirstAddableResult();
  await wc.openTab('current');
  await expect(wc.listItem(created.lecture)).toHaveCount(1);

  await wc.createCustomLecture(created.custom);
  await expect(wc.listItem(created.custom.title)).toHaveCount(1);
  created.themeColorCount = await nativeTimetableThemeColorCount('android', token!, created.timetable);

  // 검색 결과 강의 색을 바꿔 둔다 (post 에서 기준 화면으로 확인)
  await wc.openLecture(created.lecture);
  await wc.color(5).click();
  await wc.submitLectureEdit();

  const already = await wc.bookmarkedTitles();
  await wc.search('');
  const { item: candidate, title } = await wc.firstResultExcept([created.lecture, ...already]);
  created.bookmark = title;
  await wc.addBookmark(candidate);
  await expect(wc.listItem(created.bookmark)).toHaveCount(1);

  saveJson('webclient/created.json', created);

  // 새로고침해도 그대로인지 보고 나서 기준 화면을 찍는다
  await page.reload();
  await wc.expectMainReady(p.localId);
  // 새로 연 첫 화면(기본 학기·기본 시간표) 그대로. 시드된 시간표와 방금 만든 시간표 탭이 함께 보인다.
  await captureMainReference(wc, 'default');
  await wc.selectTimetable(created.timetable);
  await captureMainReference(wc, 'created');
  await captureMyPageReference(wc, 'web-main');

  await saveStorage(context, 'webclient-main');
  expect(await page.evaluate((k) => localStorage.getItem(k), TOKEN_KEY)).toBe(token);
});

test('web-delete: 로그인 유지 없이 로그인한 탭(sessionStorage 토큰)을 남긴다', async ({ newContext }) => {
  const p = await persona('web-delete');
  const page = await (await newContext()).newPage();
  const wc = new WebClient(page);
  await wc.goto('/');
  await wc.login(p.localId!, p.password!, { keep: false });
  await wc.expectMainReady(p.localId);
  const stored = await wc.storedToken();
  expect(stored.session).toBeTruthy();
  expect(stored.local).toBeNull();
  await saveSessionStorage(page, 'webclient-session');
});

test('web-social: 소셜 전용 계정(토큰만 있음)의 마이페이지 연동 상태를 남긴다', async ({ newContext }) => {
  const p = await persona('web-social');
  expect(p.token, 'web-social 페르소나는 v1 token 이 있어야 한다(소셜 로그인은 UI 로 못 한다)').toBeTruthy();
  const context = await newContext();
  await context.addInitScript(([k, t]) => localStorage.getItem(k) ?? localStorage.setItem(k, t), [TOKEN_KEY, p.token!] as const);
  const page = await context.newPage();
  const wc = new WebClient(page);
  await wc.goto('/');
  await wc.expectMainReady();
  await wc.gotoMyPage();
  await expect(page.getByTestId('mypage-add-id-password-id'), '로컬 아이디가 없으면 "아이디 만들기" 가 보여야 한다').toBeVisible();
  await captureMyPageReference(wc, 'web-social');
  await saveStorage(context, 'webclient-social');
});
