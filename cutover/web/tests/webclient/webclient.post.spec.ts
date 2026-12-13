/**
 * post (랩 phase v2): pre 의 브라우저 상태를 그대로 되살려(다시 로그인하지 않고) 컷오버 뒤를 확인한다.
 * 순서: 기존 세션 유지 → 기준 화면 비교 → 만든 데이터 확인·수정·삭제 → 기능 한 바퀴 → 새 흐름(로그아웃·로그인·가입·찾기·변경).
 */
import { expect, test, type Diagnostics } from '../../lib/fixtures';
import { lastMailSeq, mailCode, mailMentions, persona, waitForMail } from '../../lib/lab';
import { loadJson, requireStorage, restoreSessionStorage } from '../../lib/state';
import { WebClient } from '../../lib/webclient';
import { captureMainReference, captureMyPageReference, type WebCreated } from './shared';

// 테스트끼리 기대는 데이터가 없도록 짰다. 하나가 실패해도 나머지 기능은 계속 본다(serial 이면 뒤가 건너뛰어진다).

const NEW_PASSWORD = 'cutoverPw2!';

/** 시간표를 지운 직후 클라이언트가 그 시간표를 한 번 더 부른다(404 errcode 40400). 랩 v1 도 같은 응답이다. */
const expectDeletedTableFetch = (diag: Diagnostics, deletedPath: string) =>
  diag.expectFailure('GET', new RegExp(`^${deletedPath}$`), [404], { errcode: 40400 });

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

test('pre 에서 만든 데이터가 보이고, 고치고 지울 수 있다', async ({ newContext, diag }) => {
  const created = loadJson<WebCreated>('webclient/created.json');
  const wc = await restoredMain(newContext);
  const page = wc.page;
  await wc.goto('/');
  await wc.expectMainReady();

  await expect(wc.tab(created.spareTimetable)).toHaveCount(1);
  await wc.selectTimetable(created.timetable);
  await wc.openTab('current');
  await expect(wc.listItem(created.lecture)).toHaveCount(1);
  await expect(wc.listItem(created.custom.title)).toHaveCount(1);
  await expect(wc.timetableLecture(created.custom.title).first()).toContainText(created.custom.place);
  await wc.openTab('bookmark');
  await expect(wc.listItem(created.bookmark)).toHaveCount(1);

  // 직접 만든 강의: 기존 값이 그대로 열리고 고칠 수 있다
  await wc.openLecture(created.custom.title);
  await expect(page.getByTestId('main-lecture-edit-form-instructor')).toHaveValue(created.custom.instructor);
  await expect.soft(wc.color(created.custom.colorIndex), 'pre 에서 고른 색이 그대로여야 한다').toHaveAttribute('aria-selected', 'true');
  await page.getByTestId('main-lecture-edit-form-instructor').fill('컷오버 뒤 교수');
  await wc.submitLectureEdit();

  // 색 바꾸기는 따로 본다: PC 웹은 시간표 테마와 상관없이 SNUTT 1~9 를 보여 주고, v1 은 어느 번호든 받았다.
  await wc.openLecture(created.custom.title);
  await wc.color(7).click();
  const colorRes = page.waitForResponse((r) => r.request().method() === 'PUT' && /\/v1\/tables\/[^/]+\/lecture\/[^/]+$/.test(r.url()));
  await page.getByTestId('main-lecture-edit-dialog-submit').click();
  const colorResponse = await colorRes;
  expect.soft(colorResponse.ok(), `색 7 로 바꾸기 응답 ${colorResponse.status()} ${await colorResponse.text().catch(() => '')}`).toBe(true);
  if (!colorResponse.ok()) {
    await wc.id('error-dialog-confirm').getByRole('button').click().catch(() => {});
    await page.getByTestId('main-lecture-edit-dialog-cancel').click();
  }

  await page.reload();
  await wc.expectMainReady();
  await wc.selectTimetable(created.timetable);
  await wc.openLecture(created.custom.title);
  await expect(page.getByTestId('main-lecture-edit-form-instructor')).toHaveValue('컷오버 뒤 교수');
  if (colorResponse.ok()) await expect(wc.color(7)).toHaveAttribute('aria-selected', 'true');
  await wc.deleteOpenLecture();
  await expect(wc.listItem(created.custom.title)).toHaveCount(0);

  // 검색으로 넣은 강의: pre 에서 바꾼 색이 남아 있고, 뺄 수 있다
  await wc.openLecture(created.lecture);
  await expect.soft(wc.color(5), 'pre 에서 바꾼 색이 그대로여야 한다').toHaveAttribute('aria-selected', 'true');
  await page.getByTestId('main-lecture-edit-dialog-cancel').click();
  await wc.removeLectureFromCurrent(created.lecture);
  await expect(wc.listItem(created.lecture)).toHaveCount(0);

  // 관심강좌 제거
  await wc.openTab('bookmark');
  await wc.removeBookmark(wc.listItem(created.bookmark));
  await expect(wc.listItem(created.bookmark)).toHaveCount(0);

  // 시간표 이름 바꾸기, 삭제
  const renamed = `${created.timetable} 바뀜`;
  await wc.renameTimetable(created.timetable, renamed);
  await expect(wc.tab(renamed)).toHaveCount(1);
  expectDeletedTableFetch(diag, await wc.deleteTimetable(renamed));
  expectDeletedTableFetch(diag, await wc.deleteTimetable(created.spareTimetable));

  await page.reload();
  await wc.expectMainReady();
  await expect(wc.tab(renamed)).toHaveCount(0);
  await expect(wc.tab(created.spareTimetable)).toHaveCount(0);
});

test('기능 한 바퀴: 시간표·검색(필터)·강의·직접 강의·관심강좌·알림·피드백·시간표 모드·없는 주소', async ({ newContext, diag }) => {
  const created = loadJson<WebCreated>('webclient/created.json');
  const wc = await restoredMain(newContext);
  const page = wc.page;
  await wc.goto('/');
  await wc.expectMainReady();

  const title = `컷오버 v2 ${created.run}`;
  await wc.createTimetable(title);
  await expect(wc.tab(title)).toHaveCount(1);
  await wc.selectTimetable(title);
  await expect(page.getByTestId('main-timetable-credit')).toHaveText('0학점');

  const plain = await wc.search('');
  expect(plain.postDataJSON()).toMatchObject({ title: '' });
  await expect(wc.listItems.first()).toBeVisible();

  await wc.search('');
  const added = await wc.addFirstAddableResult();
  await wc.openTab('current');
  await expect(wc.listItem(added)).toHaveCount(1);
  await expect(wc.timetableLecture(added).first()).toBeVisible();

  const custom = `컷오버 v2 직접 ${created.run}`;
  await wc.createCustomLecture({ title: custom, instructor: 'v2', day: 6, place: '83-101', colorIndex: 2 });
  await expect(wc.listItem(custom)).toHaveCount(1);
  await wc.openLecture(custom);
  await page.getByTestId('main-lecture-edit-form-remark').fill('컷오버 비고');
  await wc.submitLectureEdit();
  await expect(wc.listItem(custom).getByTestId('main-lecture-listitem-remark')).toHaveText('컷오버 비고');
  await wc.openLecture(custom);
  await wc.deleteOpenLecture();

  const already = await wc.bookmarkedTitles();
  await wc.search('');
  const { item: target, title: bookmarked } = await wc.firstResultExcept([added, ...already]);
  await wc.addBookmark(target);
  await expect(wc.listItem(bookmarked)).toHaveCount(1);
  await wc.removeBookmark(wc.listItem(bookmarked));
  await expect(wc.listItem(bookmarked)).toHaveCount(0);

  // 상세조건은 검색창에 남아 이후 검색에도 걸리므로 맨 마지막에 본다
  const filtered = await wc.searchWithFirstFilter();
  expect(JSON.stringify(filtered.request.postDataJSON()), '필터 값이 검색 요청에 실려야 한다').toContain(filtered.label);
  await expect(wc.listItems.first().or(page.getByText('검색 결과가 없습니다.')).first()).toBeVisible();

  await wc.removeLectureFromCurrent(added);
  expectDeletedTableFetch(diag, await wc.deleteTimetable(title));
  await expect(wc.tab(title)).toHaveCount(0);

  const items = await wc.openNotifications();
  await test.info().attach('notifications.txt', { contentType: 'text/plain', body: (await items.allInnerTexts()).join('\n---\n') });
  await page.mouse.click(5, 5);

  await wc.sendFeedback('cutover@example.com', `컷오버 E2E 피드백 ${created.run}`);

  await wc.gotoMyPage();
  const toggle = page.getByTestId('display-mode-toggle');
  const before = await toggle.innerText();
  await toggle.click();
  await expect(toggle).not.toHaveText(before);
  await toggle.click();
  await expect(toggle).toHaveText(before);

  await wc.goto('/this-path-does-not-exist');
  await page.getByTestId('404-return-home').click();
  await wc.expectMainReady();
});

test('로그인 유지 없이 열어 둔 탭(sessionStorage)도 그대로 로그인되어 있고, 그 계정으로 탈퇴할 수 있다', async ({ newContext, diag }) => {
  // 탈퇴한 계정으로 다시 로그인해 보는 것은 일부러 낸 실패다
  diag.expectFailure('POST', /^\/v1\/auth\/login_local$/, [401, 403, 404]);
  const p = await persona('web-delete');
  const context = await newContext();
  await restoreSessionStorage(context, 'webclient-session');
  const wc = new WebClient(await context.newPage());
  await wc.goto('/');
  await wc.expectMainReady(p.localId);

  await wc.gotoMyPage();
  // 탈퇴 직후 클라이언트가 지운 토큰으로 내 정보를 한 번 더 부른다(8194). 탈퇴 뒤에 온 것만 예상된 실패로 친다.
  diag.expectFailure('GET', /^\/v1\/(user\/info|users\/me\/auth-providers)$/, [403], { errcode: 8194, after: Date.now() });
  expect((await wc.closeAccount()).ok(), '탈퇴 응답').toBe(true);
  await expect(wc.landing).toBeVisible();
  expect(await wc.storedToken()).toEqual({ local: null, session: null });

  await wc.login(p.localId!, p.password!, { keep: false });
  await expect(wc.id('error-message'), '탈퇴한 계정으로는 로그인되면 안 된다').not.toHaveText('');
  await expect(wc.landing).toBeVisible();
});

test('소셜 전용 계정: 연동 표시가 컷오버 전과 같고, 아이디/비밀번호를 추가해 그것으로 로그인할 수 있다', async ({ newContext, diag }) => {
  const created = loadJson<WebCreated>('webclient/created.json');
  const page = await (await newContext({ storageState: requireStorage('webclient-social') })).newPage();
  const wc = new WebClient(page);
  await wc.goto('/');
  await wc.expectMainReady();
  await captureMyPageReference(wc, 'web-social');

  // 아이디/비밀번호를 붙이면 서버가 토큰을 새로 준다(POST /v1/user/password 응답의 token). 배포된 PC 웹은 그 토큰을 버리고
  // 옛 토큰을 계속 써서 곧바로 8194 → "인증정보가 올바르지 않아요" 가 뜬다. v1 도 똑같다(랩 v1 에서 google 페르소나로
  // 같은 호출을 해 옛 토큰이 8194 가 되는 것을 확인했다). 컷오버와 무관한 기존 동작이라 v1 과 같은지만 본다.
  diag.expectFailure('GET', /^\/v1\//, [403], { errcode: 8194, after: Date.now() });
  const newId = `cut${created.run}`.slice(0, 20);
  const res = await wc.addIdPassword(newId, NEW_PASSWORD);
  expect(res.ok(), `아이디 추가 응답 ${res.status()}`).toBe(true);
  expect(((await res.json()) as { token?: string }).token, '응답에 새 토큰').toBeTruthy();
  await expect(wc.wrongTokenDialog, 'v1 과 같은 기존 동작: 옛 토큰이 무효가 되어 대화상자가 뜬다').toBeVisible();
  await wc.wrongTokenDialog.click();
  await expect(wc.landing).toBeVisible();

  await wc.login(newId, NEW_PASSWORD, { keep: false });
  // 로그인은 되지만(아래 /v1/user/info 200) 앞서 뜬 대화상자 상태가 앱에 남아 다시 보일 수 있다(v1 과 같은 클라이언트 동작).
  // 사용자가 새로 고친 것처럼 첫 화면을 다시 연다.
  await wc.goto('/');
  await wc.expectMainReady(newId);
  await wc.gotoMyPage();
  await expect(page.getByTestId('mypage-change-password-old'), '로컬 아이디가 생겼으니 비밀번호 관리 행').toBeVisible();
});

test('새 흐름: 로그아웃 → 다시 로그인(로그인 유지)', async ({ newContext }) => {
  const p = await persona('web-main');
  const wc = await restoredMain(newContext);
  await wc.goto('/');
  await wc.expectMainReady(p.localId);
  await wc.gotoMyPage();
  await wc.logout();
  expect(await wc.storedToken()).toEqual({ local: null, session: null });
  await wc.login(p.localId!, p.password!, { keep: true });
  await wc.expectMainReady(p.localId);
  expect((await wc.storedToken()).local).toBeTruthy();
  await wc.page.reload();
  await wc.expectMainReady(p.localId);
});

test('새 흐름: 회원가입하면 바로 로그인된다', async ({ newContext }) => {
  const created = loadJson<WebCreated>('webclient/created.json');
  const wc = new WebClient(await (await newContext()).newPage());
  await wc.goto('/');
  const id = `cutnew${created.run}`.slice(0, 20);
  await wc.signup({ id, password: NEW_PASSWORD, email: `${id}@snu.ac.kr` });
  await wc.expectMainReady(id);
  expect((await wc.storedToken()).session, '가입 직후 토큰은 sessionStorage 에 남는다').toBeTruthy();
});

test('새 흐름: 아이디 찾기 메일', async ({ newContext }) => {
  const p = await persona('web-password');
  expect(p.email, 'web-password 페르소나는 랩이 메일을 잡는 이메일이 있어야 한다').toBeTruthy();
  const wc = new WebClient(await (await newContext()).newPage());
  await wc.goto('/');
  const findSeq = await lastMailSeq(p.email!);
  await expect(await wc.findId(p.email!)).toHaveText('이메일이 전송되었어요');
  const idMail = await waitForMail(p.email!, { afterSeq: findSeq });
  expect(mailMentions(idMail, p.localId!), '아이디 찾기 메일에 아이디가 있어야 한다').toBe(true);
});

/*
 * 배포된 PC 웹은 1단계(email/check)가 돌려준 가린 주소(lab*****@snu.ac.kr)를 그대로 2단계(email/send)에 보낸다.
 * 랩 v1 은 이 요청을 400 errcode 40021("앱 버전을 업데이트해주세요")로 거절했다(v1 에서도 이 흐름은 끝까지 못 간다).
 * v2 는 200 {"message":"ok"} 를 주지만 메일을 보내지 않는다. 그래서 이 테스트는 코드 메일을 기다리다 실패한다(발견 사항).
 */
test('새 흐름: 비밀번호 재설정(메일 코드)', async ({ newContext }) => {
  const p = await persona('web-password');
  const wc = new WebClient(await (await newContext()).newPage());
  await wc.goto('/');
  const resetSeq = await lastMailSeq(p.email!);
  const resetPassword = 'cutoverReset3!';
  await wc.resetPassword(p.localId!, async () => mailCode(await waitForMail(p.email!, { afterSeq: resetSeq, withCode: true })), resetPassword);
  await wc.login(p.localId!, resetPassword, { keep: false });
  await wc.expectMainReady(p.localId);
});

test('새 흐름: 마이페이지 비밀번호 변경 후 새 비밀번호로 로그인', async ({ newContext, diag }) => {
  const p = await persona('web-password');
  // 옛 비밀번호로 로그인해 보는 것은 일부러 낸 실패다
  diag.expectFailure('POST', /^\/v1\/auth\/login_local$/, [401, 403, 404]);
  const wc = new WebClient(await (await newContext()).newPage());
  await wc.goto('/');
  await wc.login(p.localId!, p.password!, { keep: false });
  await wc.expectMainReady(p.localId);
  await wc.gotoMyPage();
  expect(await wc.changePassword(p.password!, NEW_PASSWORD)).toBe('비밀번호가 변경되었습니다.');
  // 변경 응답으로 받은 새 토큰으로 계속 쓸 수 있어야 한다
  await wc.page.reload();
  await wc.expectMainReady(p.localId);
  await wc.gotoMyPage();
  await wc.logout();
  await wc.login(p.localId!, p.password!, { keep: false });
  await expect(wc.id('error-message'), '옛 비밀번호로는 로그인되면 안 된다').not.toHaveText('');
  await wc.login(p.localId!, NEW_PASSWORD, { keep: false });
  await wc.expectMainReady(p.localId);
});
