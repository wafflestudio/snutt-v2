import fs from 'node:fs';
import path from 'node:path';
import type { Page, TestInfo } from '@playwright/test';
import { STAGE } from './env';

/**
 * 대시보드(cutover/dashboard)가 보여 줄 "지금 화면". 마지막으로 연 페이지를 1초마다 JPEG 로 남긴다.
 * LIVE_SHOT_DIR 이 있을 때만 켠다(run-all.sh 가 켠다). LIVE_SHOT=0 이면 끈다.
 * 스크린샷 비교(toHaveScreenshot)와 겹치지 않게, ref.shot 이 도는 동안에는 쉰다.
 */
const DIR = process.env.LIVE_SHOT === '0' ? '' : (process.env.LIVE_SHOT_DIR ?? '');
const INTERVAL_MS = Number(process.env.LIVE_SHOT_INTERVAL_MS ?? 1000);

let current: Page | null = null;
let info: TestInfo | null = null;
let timer: NodeJS.Timeout | null = null;
let busy = false;
let paused = 0;

export const liveEnabled = () => DIR !== '';

export function watchPage(page: Page) {
  if (!DIR) return;
  current = page;
  page.on('framenavigated', (f) => {
    if (f === page.mainFrame()) current = page;
  });
  page.on('close', () => {
    if (current === page) current = null;
  });
}

/** 픽셀 비교 같은 민감한 구간 동안 캡처를 멈춘다. */
export async function withoutLive<T>(fn: () => Promise<T>): Promise<T> {
  paused++;
  while (busy) await new Promise((r) => setTimeout(r, 50));
  try {
    return await fn();
  } finally {
    paused--;
  }
}

export function startLive(testInfo: TestInfo) {
  if (!DIR) return;
  info = testInfo;
  fs.mkdirSync(DIR, { recursive: true });
  if (timer) return;
  timer = setInterval(capture, INTERVAL_MS);
  timer.unref();
}

export function stopLive(status?: string) {
  if (!DIR || !info) return;
  writeMeta({ status: status ?? 'done' });
  info = null;
  current = null;
}

function writeMeta(extra: Record<string, unknown> = {}) {
  if (!info) return;
  const meta = {
    at: Date.now(),
    worker: info.workerIndex,
    stage: STAGE,
    project: info.project.name,
    title: info.titlePath.slice(1).join(' › '),
    url: current && !current.isClosed() ? current.url() : null,
    status: 'running',
    ...extra,
  };
  atomicWrite(path.join(DIR, `web-${info.workerIndex}.json`), JSON.stringify(meta));
}

async function capture() {
  if (busy || paused || !info) return;
  const page = current;
  busy = true;
  try {
    if (page && !page.isClosed()) {
      const buf = await page.screenshot({ type: 'jpeg', quality: 55, animations: 'allow', caret: 'initial', timeout: 2000 });
      if (info) atomicWrite(path.join(DIR, `web-${info.workerIndex}.jpg`), buf);
    }
    writeMeta();
  } catch {
    /* 페이지가 닫히는 중이거나 탐색 중. 다음 틱에 다시 찍는다 */
  } finally {
    busy = false;
  }
}

function atomicWrite(file: string, data: string | Buffer) {
  const tmp = `${file}.${process.pid}.tmp`;
  fs.writeFileSync(tmp, data);
  fs.renameSync(tmp, file);
}
