#!/usr/bin/env node
// 빌드해 둔 앱 하나를 고정 포트에 띄운다 (포그라운드). Playwright 의 webServer 가 호출한다.
//   node build/serve.mjs <webclient|ev-web|theme-market> <lab|mock>
import { execFileSync, spawn } from 'node:child_process';
import fs from 'node:fs';
import http from 'node:http';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const BUILD = path.join(HERE, '..', '.build');
const PORTS = { webclient: 15173, 'ev-web': 15174, 'theme-market': 15175 };
const NODE = { 'ev-web': '22', 'theme-market': '20' };

const [app, variant = 'lab'] = process.argv.slice(2);
if (!(app in PORTS) || !['lab', 'mock'].includes(variant)) {
  console.error('usage: serve.mjs <webclient|ev-web|theme-market> <lab|mock>');
  process.exit(2);
}
const info = path.join(BUILD, 'out', `${app}-${variant}.json`);
if (!fs.existsSync(info)) {
  console.error(`${app} (${variant}) 빌드가 없다. 먼저: bash build/build.sh ${app} ${variant}`);
  process.exit(1);
}
const port = PORTS[app];

if (app === 'webclient') serveStatic(path.join(BUILD, 'out', `webclient-${variant}`), port);
else serveNext(app, variant, port);

/** S3 + CloudFront 배포처럼 정적 파일을 주고, 없는 경로는 index.html 로 돌린다. */
function serveStatic(root, port) {
  const types = { '.html': 'text/html; charset=utf-8', '.js': 'text/javascript', '.css': 'text/css', '.png': 'image/png', '.svg': 'image/svg+xml', '.ico': 'image/x-icon', '.json': 'application/json', '.woff2': 'font/woff2' };
  http
    .createServer((req, res) => {
      const pathname = decodeURIComponent(new URL(req.url, 'http://x').pathname);
      let file = path.join(root, path.normalize(pathname));
      if (!file.startsWith(root) || !fs.existsSync(file) || fs.statSync(file).isDirectory()) file = path.join(root, 'index.html');
      res.writeHead(200, { 'content-type': types[path.extname(file)] ?? 'application/octet-stream', 'cache-control': 'no-store' });
      fs.createReadStream(file).pipe(res);
    })
    .listen(port, () => console.log(`webclient (${variant}) http://localhost:${port}`));
}

function serveNext(app, variant, port) {
  const cwd = path.join(BUILD, app === 'ev-web' ? 'ev-web-src' : 'theme-market-app');
  // 빌드 산출물과 그때의 env 파일을 제자리에 둔다. (서버 쪽 API 주소는 실행 시점에 env 파일에서 읽힌다)
  const next = path.join(cwd, '.next');
  fs.rmSync(next, { recursive: true, force: true });
  fs.symlinkSync(`.next-${variant}`, next);
  if (app === 'ev-web') fs.copyFileSync(path.join(cwd, `.env.production.${variant}.built`), path.join(cwd, '.env.production'));
  else fs.copyFileSync(path.join(cwd, `.env.${variant}.built`), path.join(cwd, '.env'));

  const env = { ...process.env, NODE_ENV: 'production', NEXT_TELEMETRY_DISABLED: '1', PORT: String(port) };
  if (app === 'ev-web' && variant === 'mock') {
    // .env.test 는 3000 포트를 가정한다. msw 가 가로채므로 주소는 형식만 맞으면 된다.
    env.SERVER_SIDE_CORE_API_URL = env.SERVER_SIDE_EV_API_URL = `http://localhost:${port}/api`;
  }
  if (variant === 'lab' && process.env.SSR_TAG !== '0') {
    // SSR 요청은 Origin 이 없어 랩 트래픽 로그에서 구분되지 않는다. 앱 소스는 그대로 두고 헤더 하나만 덧붙인다.
    env.CUTOVER_CLIENT = `${app}-ssr`;
    env.NODE_OPTIONS = `${env.NODE_OPTIONS ?? ''} --require ${path.join(HERE, 'ssr-tag.cjs')}`.trim();
  }
  const cmd =
    app === 'ev-web'
      ? ['node', '.yarn/releases/yarn-4.2.2.cjs', 'next', 'start', '-p', String(port)]
      : ['node', 'node_modules/next/dist/bin/next', 'start', '-p', String(port)];
  // fnm exec 를 거치면 next-server 가 다른 프로세스 그룹에 남아, Playwright 가 서버를 내려도 고아로 남고
  // 표준출력 파이프를 붙잡아 Playwright 가 끝나지 않는다. node 경로만 fnm 에서 얻어 직접 띄운다.
  const node = execFileSync('fnm', ['exec', `--using=${NODE[app]}`, '--', 'node', '-p', 'process.execPath'], { encoding: 'utf8' }).trim();
  const child = spawn(node, cmd.slice(1), { cwd, env: { ...env, PATH: `${path.dirname(node)}:${env.PATH}` }, stdio: 'inherit' });
  const stop = () => child.kill('SIGTERM');
  process.on('SIGTERM', stop);
  process.on('SIGINT', stop);
  child.on('exit', (code) => process.exit(code ?? 0));
}
