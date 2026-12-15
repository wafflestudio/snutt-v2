/**
 * post-fresh (랩 phase v2): 컷오버 뒤에 새로 하는 일. 이메일을 인증하지 않은 사용자가 메일 코드로 인증한다.
 */
import { expect, test } from '../../lib/fixtures';
import { lastMailSeq, mailCode, persona, waitForMail } from '../../lib/lab';
import { loadJson, requireStorage } from '../../lib/state';
import { evState, openWebView, type EvCreated } from './shared';

// 테스트끼리 기대는 데이터가 없도록 짰다. 하나가 실패해도 나머지 기능은 계속 본다(serial 이면 뒤가 건너뛰어진다).

test('이메일 미인증 사용자: 메일 코드로 인증하고 메인으로 간다', async ({ newContext, native }) => {
  const p = await persona(`ev-unverified-${native}`);
  const created = loadJson<EvCreated>(evState(native));
  expect(p.email?.endsWith('@snu.ac.kr'), '미인증 페르소나의 email 은 @snu.ac.kr 이어야 한다(웹은 아이디만 받는다)').toBe(true);
  const { ev } = await openWebView(newContext, native, { token: created.unverifiedToken, storageState: requireStorage(`ev-unverified-${native}`) });
  await ev.page.goto('/main');
  await expect(ev.page).toHaveURL(/\/verify$/);

  let seq = await lastMailSeq(p.email!);
  await ev.verifyEmail(p.email!.replace(/@snu\.ac\.kr$/, ''), async () => {
    const mail = await waitForMail(p.email!, { afterSeq: seq, withCode: true });
    seq = mail.seq;
    return mailCode(mail);
  });
});
