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
    const afterSeq = await lastMailSeq(p.email!);
    await ev.verifyEmail(p.email!.replace(/@snu\.ac\.kr$/, ''), async () => mailCode(await waitForMail(p.email!, { afterSeq, withCode: true })));
  }
  await ev.gotoMain();
  const lectureId = await ev.pickLectureFromFeed(lecturesUsedByOthers(native));

  const run = Date.now().toString(36);
  const marker = `[컷오버 ${native} ${run}]`;
  await ev.writeEvaluation(lectureId, evContent(marker));
  await expect(ev.card(marker)).toHaveCount(1);

  // 남의 강의평 하나에 좋아요가 눌린 상태로 만든다
  const other = ev.cards.filter({ hasNotText: marker }).first();
  await expect(other, '이 강의에 남의 강의평이 있어야 한다(랩 시드)').toBeVisible();
  const likedText = (await other.getByTestId('collapsable-text-content').innerText()).trim().slice(0, 20);
  if ((await other.getByTestId('like-button').getAttribute('aria-checked')) !== 'true') await ev.toggleLike(other);
  await expect(other.getByTestId('like-button')).toHaveAttribute('aria-checked', 'true');

  const created: EvCreated = { native, run, token, unverifiedToken: '', lectureId, marker, likedText };
  saveJson(evState(native), created);

  // 기준 화면: 네이티브가 여는 딥링크 그대로
  await ev.gotoDetail(lectureId);
  await captureDetailReference(ev, 'own');
  await ev.id('close-button').click();
  await expect.poll(() => messages, '닫기 버튼은 네이티브에 close 를 보낸다').toContainEqual(JSON.stringify({ name: 'close' }));

  await captureMyEvaluationsReference(ev);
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
