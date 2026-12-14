/** 단계(pre → down → post) 사이에 넘기는 상태. 전부 .state/ 아래 파일이다. */
import fs from 'node:fs';
import path from 'node:path';
import type { BrowserContext, Page } from '@playwright/test';
import { STATE_DIR } from './env';

const file = (name: string) => path.join(STATE_DIR, name);

export function saveJson(name: string, value: unknown) {
  fs.mkdirSync(path.dirname(file(name)), { recursive: true });
  fs.writeFileSync(file(name), JSON.stringify(value, null, 2));
}

export function loadJson<T>(name: string): T {
  if (!fs.existsSync(file(name))) throw new Error(`${name} 이 없다. 앞 단계(pre)를 먼저 돌려야 한다: ${file(name)}`);
  return JSON.parse(fs.readFileSync(file(name), 'utf8')) as T;
}

export const hasState = (name: string) => fs.existsSync(file(name));

/** Playwright storage state(쿠키 + localStorage) 파일 경로 */
export const storagePath = (name: string) => file(`storage/${name}.json`);

export async function saveStorage(context: BrowserContext, name: string) {
  fs.mkdirSync(path.dirname(storagePath(name)), { recursive: true });
  await context.storageState({ path: storagePath(name) });
}

export function requireStorage(name: string): string {
  const p = storagePath(name);
  if (!fs.existsSync(p)) throw new Error(`storage state '${name}' 이 없다. pre 단계를 먼저 돌려야 한다.`);
  return p;
}

/**
 * sessionStorage 는 storage state 에 들어가지 않는다.
 * "로그인 유지"를 켜지 않은 사용자가 탭을 열어 둔 채 컷오버를 넘기는 경우를 재현하려고 따로 저장·복원한다.
 */
export async function saveSessionStorage(page: Page, name: string) {
  const entries = await page.evaluate(() => Object.entries(sessionStorage));
  saveJson(`session/${name}.json`, { origin: new URL(page.url()).origin, entries });
}

export async function restoreSessionStorage(context: BrowserContext, name: string) {
  const { origin, entries } = loadJson<{ origin: string; entries: [string, string][] }>(`session/${name}.json`);
  await context.addInitScript(
    ({ origin, entries }) => {
      if (location.origin !== origin) return;
      // 같은 탭에서 이미 복원했으면 건드리지 않는다 (로그아웃 후 새로고침이 다시 로그인되면 안 된다)
      if (sessionStorage.getItem('__cutover_restored')) return;
      for (const [k, v] of entries) sessionStorage.setItem(k, v);
      sessionStorage.setItem('__cutover_restored', '1');
    },
    { origin, entries },
  );
}
