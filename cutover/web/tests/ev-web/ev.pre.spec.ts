/**
 * pre (랩 phase v1): 네이티브 앱처럼 로그인해 웹뷰를 열고, 강의평을 쓰고 좋아요를 눌러 둔다. 기준 화면을 남긴다.
 * Android/iOS 프로젝트가 같은 스펙을 각자 다른 페르소나·강의로 돈다.
 */
import { expect, test } from '../../lib/fixtures';
import { lastMailSeq, mailCode, nativeLogin, persona, waitForMail } from '../../lib/lab';
import { loadJson, saveJson, saveStorage } from '../../lib/state';
import {
  captureDetailReference,
  captureMainReference,
  captureMyEvaluationsReference,
  evContent,
  evState,
  lecturesUsedByOthers,
  openWebView,
  reviewTextsOfOthers,
  type EvCreated,
} from './shared';

test.describe.configure({ mode: 'serial' });

test('인증된 사용자: 강의평 작성·좋아요 후 기준 화면을 남긴다', async ({ newContext, native }) => {
  const p = await persona(`ev-${native}`);
  const { token } = await nativeLogin(native, p);
  const { context, ev, messages } = await openWebView(newContext, native, { token });

  // 랩에 인증된 로컬 계정이 하나뿐이라, 미인증 페르소나는 v1 에서 웹뷰의 인증 화면으로 먼저 인증한다.
  await ev.page.goto('/main');
  if (/\/verify$/.test(ev.page.url())) {
    expect(p.email?.endsWith('@snu.ac.kr'), `${p.name} 의 email 이 @snu.ac.kr 이어야 웹뷰에서 인증할 수 있다`).toBe(true);
    let seq = await lastMailSeq(p.email!);
    await ev.verifyEmail(p.email!.replace(/@snu\.ac\.kr$/, ''), async () => {
      const mail = await waitForMail(p.email!, { afterSeq: seq, withCode: true });
      seq = mail.seq;
      return mailCode(mail);
    });
  }
  await ev.gotoMain();
  // 남의 강의평(다른 네이티브 페르소나의 글 제외)이 있고, 아직 안 쓴 강의를 고른다
  const avoid = reviewTextsOfOthers(native);
  const exclude = lecturesUsedByOthers(native);
  let lectureId = 0;
  let likedText = '';
  for (let tries = 0; tries < 10 && !likedText; tries++) {
    lectureId = await ev.pickLectureFromFeed(exclude);
    const texts = await ev.cards.locator('[data-testid=collapsable-text-content]').allInnerTexts();
    likedText = texts.map((t) => t.trim().slice(0, 20)).find((t) => t && !avoid.some((a) => a.startsWith(t) || t.startsWith(a))) ?? '';
    exclude.push(lectureId);
  }
  expect(likedText, '좋아요를 누를 남의 강의평이 있는 강의가 피드에 있어야 한다(랩 시드)').toBeTruthy();

  const run = Date.now().toString(36);
  const marker = `[컷오버 ${native} ${run}]`;
  await ev.writeEvaluation(lectureId, evContent(marker));
  await expect(ev.card(marker)).toHaveCount(1);

  // 그 강의평에 좋아요가 눌린 상태로 만든다
  const other = ev.cards.filter({ hasText: likedText }).first();
  if ((await other.getByTestId('like-button').getAttribute('aria-checked')) !== 'true') await ev.toggleLike(other);
  await expect(other.getByTestId('like-button')).toHaveAttribute('aria-checked', 'true');

  const created: EvCreated = { native, run, token, unverifiedToken: '', lectureId, marker, likedText, myReviewTexts: [] };
  saveJson(evState(native), created);

  // 기준 화면: 네이티브가 여는 딥링크 그대로
  await ev.gotoDetail(lectureId);
  await captureDetailReference(ev, 'own');
  await ev.id('close-button').click();
  await expect.poll(() => messages, '닫기 버튼은 네이티브에 close 를 보낸다').toContainEqual(JSON.stringify({ name: 'close' }));

  await captureMyEvaluationsReference(ev);
  const mine = await ev.id('my-evaluations-evaluation-card').locator('[data-testid=collapsable-text-content]').allInnerTexts();
  saveJson(evState(native), { ...created, myReviewTexts: mine.map((t) => t.trim().slice(0, 20)) });
  await captureMainReference(ev);
  await saveStorage(context, `ev-${native}`);
});

test('이메일 미인증 사용자: 웹뷰를 열면 /verify 로 간다', async ({ newContext, native }) => {
  const p = await persona(`ev-unverified-${native}`);
  const { token } = await nativeLogin(native, p);
  const { context, ev } = await openWebView(newContext, native, { token });
  await ev.page.goto('/main');
  await expect(ev.page).toHaveURL(/\/verify$/);
  await expect(ev.id('verify-header')).toBeVisible();
  const created = loadJson<EvCreated>(evState(native));
  saveJson(evState(native), { ...created, unverifiedToken: token });
  await saveStorage(context, `ev-unverified-${native}`);
});
