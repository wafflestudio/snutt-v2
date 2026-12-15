/**
 * post-fresh (랩 phase v2): 컷오버 뒤에 새로 하는 일. 로그아웃·다시 로그인, 탈퇴, 가입, 아이디 찾기, 비밀번호 재설정·변경.
 */
import { expect, test } from '../../lib/fixtures';
import { lastMailSeq, mailCode, mailMentions, persona, waitForMail } from '../../lib/lab';
import { loadJson, requireStorage, restoreSessionStorage } from '../../lib/state';
import { WebClient } from '../../lib/webclient';
import { NEW_PASSWORD, type WebCreated } from './shared';

// 테스트끼리 기대는 데이터가 없도록 짰다. 하나가 실패해도 나머지 기능은 계속 본다(serial 이면 뒤가 건너뛰어진다).

async function restoredMain(newContext: (o?: object) => Promise<import('@playwright/test').BrowserContext>) {
  const page = await (await newContext({ storageState: requireStorage('webclient-main') })).newPage();
  return new WebClient(page);
}

test('새 흐름: 로그인 유지 없이 열어 둔 탭에서 탈퇴하면 그 계정으로 다시 로그인되지 않는다', async ({ newContext, diag }) => {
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
  // 변경 응답으로 받은 새 토큰(sessionStorage)으로 계속 쓸 수 있어야 한다
  await wc.goto('/');
  await wc.expectMainReady(p.localId);
  await wc.gotoMyPage();
  await wc.logout();
  await wc.login(p.localId!, p.password!, { keep: false });
  await expect(wc.id('error-message'), '옛 비밀번호로는 로그인되면 안 된다').not.toHaveText('');
  await wc.login(p.localId!, NEW_PASSWORD, { keep: false });
  await wc.expectMainReady(p.localId);
});
