import path from 'node:path';
import { fileURLToPath } from 'node:url';

/** post 는 Android·iOS 와 같은 네 하위 단계로 돈다(scripts/stage.mjs post 가 차례로 부른다). 웹에는 post-links 스펙이 없다. */
export const POST_STEPS = ['post-survival', 'post-features', 'post-links', 'post-fresh'] as const;
export type Stage = 'pre' | 'down' | (typeof POST_STEPS)[number] | 'mock';

export const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');

export const STAGE = (process.env.STAGE ?? 'mock') as Stage;
/** post 의 하위 단계인가(랩 phase v2, pre 기준과 비교) */
export const IS_POST = STAGE.startsWith('post-');

/** 랩의 고정 API 주소. 빌드에 구워 넣은 값과 같아야 한다. */
export const LAB_API_URL = process.env.LAB_API_URL ?? 'http://localhost:18080';
export const LAB_CONTROL_URL = process.env.LAB_CONTROL_URL ?? 'http://127.0.0.1:18081';
export const STUB_API_URL = process.env.STUB_API_URL ?? 'http://localhost:18090';

// build/refs.sh 의 포트와 같은 값
export const PORTS = { webclient: 15173, evWeb: 15174, themeMarket: 15175 } as const;
export const ORIGINS = {
  webclient: `http://localhost:${PORTS.webclient}`,
  evWeb: `http://localhost:${PORTS.evWeb}`,
  themeMarket: `http://localhost:${PORTS.themeMarket}`,
} as const;

/** 랩 트래픽 로그에서 이 스위트의 요청을 구분하는 클라이언트 이름 */
export const CLIENTS = ['webclient', 'ev-web', 'theme-market'] as const;
export type Client = (typeof CLIENTS)[number];

/** 단계 사이에 넘기는 상태(storage state, 만든 데이터 이름, 기준 스크린샷) */
export const STATE_DIR = path.join(ROOT, '.state');
/** 화면 스펙 다음에 따로 도는 트래픽 판정(scripts/stage.mjs 가 TRAFFIC_ONLY=1 로 한 번 더 부른다) */
export const TRAFFIC_ONLY = process.env.TRAFFIC_ONLY === '1';
/** 앱 묶음 이름. 앱별로 나눠 돌리면 리포트가 서로 덮어쓰지 않게 reports/<stage>/<묶음>/ 에 남는다. */
export const APPS_TAG = (process.env.APPS ?? 'webclient,ev-web,theme-market').split(',').join('+');
export const REPORT_DIR = path.join(ROOT, 'reports', STAGE, APPS_TAG, TRAFFIC_ONLY ? 'traffic' : 'ui');

export const TRUFFLE_HOST = 'truffle-api.wafflestudio.com';
