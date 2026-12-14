import path from 'node:path';
import { defineConfig, devices } from '@playwright/test';
import { ORIGINS, PORTS, REPORT_DIR, STAGE, STATE_DIR, TRAFFIC_ONLY } from './lib/env';
import { nativeContextOptions, type Native } from './lib/native';

const variant = STAGE === 'mock' ? 'mock' : 'lab';
const dir = STAGE === 'mock' ? 'mock' : 'tests';
const match = `**/*.${STAGE}.spec.ts`;

/** 일부 앱만 돌릴 때: APPS=webclient,ev-web (기본은 셋 다). 메모리가 빠듯해서 필요한 서버만 띄운다. */
const APPS = (process.env.APPS ?? 'webclient,ev-web,theme-market').split(',');
const on = (app: string) => !TRAFFIC_ONLY && APPS.includes(app);

const server = (app: string, port: number) => ({
  command: `node build/serve.mjs ${app} ${variant}`,
  url: `http://localhost:${port}/${app === 'webclient' ? '' : 'api/health-check'}`,
  // 남아 있던 옛 서버(다른 빌드·API 주소)를 모르고 쓰지 않도록 재사용하지 않는다. 포트가 차 있으면 실패한다.
  // 예외: cutover/run-all.sh 는 Android 앱 웹뷰도 같은 서버를 쓰도록 강의평·테마 마켓을 먼저 띄우고 REUSE_SERVERS=1 을 준다.
  reuseExistingServer: process.env.REUSE_SERVERS === '1',
  timeout: 60_000,
  stdout: 'pipe' as const,
});

const webview = (name: string, app: 'ev-web' | 'theme-market', native: Native) => ({
  name,
  testDir: `${dir}/${app}`,
  testMatch: match,
  use: { ...nativeContextOptions(native), native, baseURL: app === 'ev-web' ? ORIGINS.evWeb : ORIGINS.themeMarket },
});

export default defineConfig<{ native: Native }>({
  // 단계가 앞 단계의 상태에 기대므로 순서대로 한 워커에서 돈다. 프로젝트도 아래 적힌 순서로 실행된다.
  workers: 1,
  fullyParallel: false,
  retries: 0,
  forbidOnly: true,
  timeout: 90_000,
  expect: { timeout: 10_000, toHaveScreenshot: { maxDiffPixels: 0 } },
  outputDir: path.join(REPORT_DIR, 'artifacts'),
  reporter: [
    ['list'],
    ['html', { outputFolder: path.join(REPORT_DIR, 'html'), open: 'never' }],
    ['json', { outputFile: path.join(REPORT_DIR, 'results.json') }],
  ],
  snapshotPathTemplate: path.join(STATE_DIR, 'shots', '{projectName}', '{arg}{ext}'),
  // pre 는 기준 스크린샷을 새로 쓰고, post 는 그것과 비교만 한다(없으면 실패).
  updateSnapshots: STAGE === 'pre' ? 'all' : 'none',
  use: {
    locale: 'ko-KR',
    timezoneId: 'Asia/Seoul',
    trace: 'retain-on-failure',
    screenshot: 'only-on-failure',
  },
  projects: [
    ...(on('webclient') ? [{
      name: 'webclient',
      testDir: `${dir}/webclient`,
      testMatch: match,
      use: { ...devices['Desktop Chrome'], viewport: { width: 1440, height: 900 }, baseURL: ORIGINS.webclient },
    }] : []),
    ...(on('ev-web') ? [webview('ev-android', 'ev-web', 'android'), webview('ev-ios', 'ev-web', 'ios')] : []),
    ...(on('theme-market') ? [webview('tm-android', 'theme-market', 'android'), webview('tm-ios', 'theme-market', 'ios')] : []),
    // 랩 트래픽 분석은 화면 스펙이 다 끝난 뒤 따로 부른다(의존 프로젝트로 묶으면 화면 스펙이 실패할 때 건너뛰어진다).
    ...(TRAFFIC_ONLY ? [{ name: 'traffic', testDir: 'tests/traffic', testMatch: '**/*.spec.ts' }] : []),
  ],
  webServer: [
    ...(on('webclient') ? [server('webclient', PORTS.webclient)] : []),
    ...(on('ev-web') ? [server('ev-web', PORTS.evWeb)] : []),
    ...(on('theme-market') ? [server('theme-market', PORTS.themeMarket)] : []),
    ...(STAGE === 'mock' && on('theme-market')
      ? [{ command: 'node mock/theme-market-stub.mjs', url: 'http://localhost:18090/health', reuseExistingServer: false, stdout: 'pipe' as const }]
      : []),
  ],
});
