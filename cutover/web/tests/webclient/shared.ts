import { expect, Ref, test } from '../../lib/fixtures';
import type { WebClient } from '../../lib/webclient';

/** pre 가 만들고 post 가 확인하는 것 (.state/webclient/created.json) */
export type WebCreated = {
  run: string;
  token: string;
  courseBook: string;
  timetable: string;
  spareTimetable: string;
  lecture: string;
  bookmark: string;
  custom: typeof CUSTOM_LECTURE;
  /** pre 시간표 테마의 색 수. 이관은 사용자 테마의 팔레트 밖 번호를 팔레트 안(1..색 수)으로 접는다. 없으면 9. */
  themeColorCount?: number;
};

/** 이관이 사용자 테마 시간표 강의의 colorIndex 를 접은 값(migration TimetableStep) */
export const migratedColorIndex = (colorIndex: number, themeColorCount = 9) => ((colorIndex - 1) % themeColorCount) + 1;

/** 토요일 저녁이라 시드 강의와 겹치지 않는다 */
export const CUSTOM_LECTURE = { title: '컷오버 직접 강의', instructor: '컷오버랩', day: 5, place: '301-118', colorIndex: 3 };

const ref = () => new Ref(test.info().project.name);

/** 메인 화면 기준: 현재 시간표 강의 목록 글자 + 시간표 격자 스크린샷 + 시간표 탭 글자 */
export async function captureMainReference(wc: WebClient, name: string) {
  await wc.openTab('current');
  await expect(wc.listItems.first().or(wc.id('ml-current-no-lecture')).or(wc.id('ml-current-no-timetable')).first()).toBeVisible();
  const hasTimetable = (await wc.tabs.count()) > 0;
  const hasLectures = (await wc.listItems.count()) > 0;
  await ref().text(`main-${name}-tabs`, hasTimetable ? wc.tabs.first().locator('..') : wc.id('mt-empty-create-timetable'));
  await ref().text(
    `main-${name}-lectures`,
    hasLectures ? wc.listItems.first().locator('..') : wc.id('ml-current-no-lecture').or(wc.id('ml-current-no-timetable')).first(),
  );
  if (hasTimetable) await ref().shot(`main-${name}-timetable`, wc.id('main-timetable'));
}

/** 마이페이지 기준: 비밀번호/아이디 행, 소셜 연동 행, 시간표 모드 글자 */
export async function captureMyPageReference(wc: WebClient, name: string) {
  await wc.gotoMyPage();
  const body = wc.page.getByRole('heading', { name: '마이페이지' }).locator('..');
  await ref().text(`mypage-${name}`, body);
  await ref().shot(`mypage-${name}`, body);
}

/** post 에서 아이디를 붙이거나 비밀번호를 바꿀 때 쓰는 새 비밀번호(post-features, post-fresh 가 같이 쓴다) */
export const NEW_PASSWORD = 'cutoverPw2!';
