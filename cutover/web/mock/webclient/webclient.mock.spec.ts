/**
 * PC 웹 셀렉터·흐름 검증 (앱 자체 MSW mock 빌드 대상).
 * mock 은 상태가 없으므로 "요청이 맞게 나가는가 / 화면 요소가 있는가" 까지만 본다. 상태 검증은 랩 스펙이 한다.
 * mock 데이터: 토큰 t1 = woohm402(로컬), t2 = 페이스북 전용, never = 없는 유저(errcode 8194).
 */
import { expect, test } from '../../lib/fixtures';
import { TOKEN_KEY, WebClient } from '../../lib/webclient';

const withToken = async (page: import('@playwright/test').Page, token: string) =>
  page.addInitScript(([k, t]) => localStorage.getItem(k) ?? localStorage.setItem(k, t), [TOKEN_KEY, token] as const);

test('로그인 유지로 로그인하면 localStorage 에, 아니면 sessionStorage 에 토큰이 남는다', async ({ page }) => {
  const wc = new WebClient(page);
  await wc.goto();
  await wc.login('woohm402', '1234', { keep: true });
  await wc.expectMainReady('woohm402');
  expect((await wc.storedToken()).local).toBeTruthy();

  await page.evaluate(() => {
    localStorage.clear();
    sessionStorage.clear();
  });
  await page.reload();
  await wc.login('woohm402', '1234', { keep: false });
  await wc.expectMainReady('woohm402');
  const stored = await wc.storedToken();
  expect(stored.session).toBeTruthy();
  expect(stored.local).toBeNull();
});

test('잘못된 토큰(errcode 8194)이면 차단 대화상자가 뜬다 — 랩 post 의 음성 판정이 이 셀렉터에 기댄다', async ({ page }) => {
  const wc = new WebClient(page);
  await withToken(page, 'never');
  await wc.goto();
  await expect(wc.wrongTokenDialog).toBeVisible();
  await wc.wrongTokenDialog.click();
  await expect(wc.landing).toBeVisible();
});

test('시간표 만들기·이름 바꾸기·삭제', async ({ page }) => {
  const wc = new WebClient(page);
  await withToken(page, 't1');
  await wc.goto('/?year=1001&semester=1');
  await wc.expectMainReady('woohm402');
  await expect(wc.tabs).toHaveCount(2);
  await wc.createTimetable('컷오버 시간표');
  await wc.renameTimetable('나무의 시간표', '소나무의 시간표');
  await wc.deleteTimetable('나무의 시간표');
});

test('검색·필터·강의 추가(겹치면 다음 강의)·삭제', async ({ page }) => {
  const wc = new WebClient(page);
  await withToken(page, 't1');
  await wc.goto('/?year=2001&semester=2');
  await wc.expectMainReady();
  const req = await wc.search('컴');
  expect(req.postDataJSON()).toMatchObject({ title: '컴', year: 2001, semester: 2 });
  const added = await wc.addFirstAddableResult();
  expect(added).toBeTruthy();
  const filtered = await wc.searchWithFirstFilter();
  expect(JSON.stringify(filtered.request.postDataJSON())).toContain(filtered.label);

  await wc.goto('/');
  await wc.expectMainReady();
  await wc.removeLectureFromCurrent('고급수학 2');
});

test('직접 만든 강의 생성·수정(색 포함)·삭제', async ({ page }) => {
  const wc = new WebClient(page);
  await withToken(page, 't1');
  await wc.goto('/');
  await wc.expectMainReady();
  const create = page.waitForRequest((r) => r.method() === 'POST' && r.url().includes('/v1/tables/123/lecture'));
  await wc.createCustomLecture({ title: '컷오버 직접 강의', instructor: '랩', day: 5, place: '301-101', colorIndex: 3 });
  expect((await create).postDataJSON()).toMatchObject({
    course_title: '컷오버 직접 강의',
    instructor: '랩',
    colorIndex: 3,
    class_time_json: [{ day: 5, place: '301-101' }],
  });

  await wc.openLecture('컴퓨터프로그래밍');
  await page.getByTestId('main-lecture-edit-form-instructor').fill('바뀐 교수');
  await wc.color(8).click();
  const edit = page.waitForRequest((r) => r.method() === 'PUT');
  await wc.submitLectureEdit();
  expect((await edit).postDataJSON()).toMatchObject({ instructor: '바뀐 교수', colorIndex: 8 });

  await wc.openLecture('상상력과 문화');
  await wc.deleteOpenLecture();
});

test('관심강좌 추가·제거, 알림, 피드백', async ({ page }) => {
  const wc = new WebClient(page);
  await withToken(page, 't1');
  await wc.goto('/');
  await wc.expectMainReady();
  await wc.search('');
  await wc.addBookmark(wc.listItems.nth(1));
  await wc.openTab('result');
  await wc.removeBookmark(wc.listItems.nth(0));

  const items = await wc.openNotifications();
  await expect(items.first()).toBeVisible();
  await page.keyboard.press('Escape');
  await page.mouse.click(5, 5);

  await wc.sendFeedback('cutover@example.com', '컷오버 테스트 피드백');
});

test('마이페이지: 시간표 모드, 비밀번호 변경, 소셜 연동 표시, 로그아웃', async ({ page }) => {
  const wc = new WebClient(page);
  await withToken(page, 't1');
  await wc.goto('/');
  await wc.expectMainReady();
  await wc.gotoMyPage();
  const toggle = page.getByTestId('display-mode-toggle');
  const before = await toggle.innerText();
  await toggle.click();
  await expect(toggle).not.toHaveText(before);
  expect(await wc.changePassword('1234', 'snuttSNUTT1!')).toBe('비밀번호가 변경되었습니다.');
  await expect(page.getByTestId('facebook-row')).toBeVisible();
  await wc.logout();
});

test('마이페이지: 탈퇴', async ({ page }) => {
  const wc = new WebClient(page);
  await withToken(page, 't1');
  await wc.goto('/mypage');
  await wc.gotoMyPage();
  expect((await wc.closeAccount()).ok()).toBe(true);
  await expect(wc.landing).toBeVisible();
});

test('마이페이지: 소셜 전용 계정에 아이디/비밀번호 추가', async ({ page }) => {
  const wc = new WebClient(page);
  await withToken(page, 't2');
  await wc.goto('/');
  await wc.expectMainReady();
  await wc.gotoMyPage();
  expect((await wc.addIdPassword('woohm403', 'snuttSNUTT1!')).ok()).toBe(true);
});

test('아이디 찾기, 비밀번호 재설정, 회원가입', async ({ page }) => {
  const wc = new WebClient(page);
  await wc.goto('/');
  await expect(await wc.findId('woohm402@snu.ac.kr')).toHaveText('이메일이 전송되었어요');
  await page.getByTestId('login-find-id-cancel').click();
  await wc.resetPassword('woohm402', async () => '코드', 'qwerqwer1');
  await wc.signup({ id: 'woohm403', password: 'snuttSNUTT1!', email: 'snutt@snu.ac.kr' });
  await expect(wc.myInfo).toBeVisible();
});
