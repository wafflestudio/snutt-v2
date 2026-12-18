#!/usr/bin/env node
// 단계 하나를 돌린다:  node scripts/stage.mjs <pre|down|post|post-survival|post-features|post-links|post-fresh|mock> [playwright 인자...]
// post 는 Android·iOS 와 같은 네 하위 단계(post-survival → post-features → post-links → post-fresh)를 차례로 부른다.
// 하위 단계마다 화면 스펙(tests/<앱>/*.<하위 단계>.spec.ts)과 트래픽 판정을 따로 돈다. 그 단계 스펙이 없는 앱 묶음은 건너뛴다.
// 랩 단계(pre/down/post)는 랩이 기대하는 phase 인지 먼저 확인하고, 화면 스펙 → 트래픽 판정 순으로 돌린 뒤
// 무엇을 테스트했는지(빌드한 ref·커밋, 랩 주소·phase, 결과)를 reports/<stage>/run.json 에 남긴다.
import { spawnSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const ROOT = path.join(path.dirname(fileURLToPath(import.meta.url)), '..');
const [stage, ...rest] = process.argv.slice(2);
const POST_STEPS = ['post-survival', 'post-features', 'post-links', 'post-fresh'];
const EXPECTED_PHASE = { pre: 'v1', down: 'down', ...Object.fromEntries(POST_STEPS.map((s) => [s, 'v2'])) };
if (!['pre', 'down', 'post', ...POST_STEPS, 'mock'].includes(stage)) {
  console.error(`usage: stage.mjs <pre|down|post|${POST_STEPS.join('|')}|mock> [playwright args]`);
  process.exit(2);
}
if (stage === 'post') {
  let code = 0;
  for (const step of POST_STEPS) {
    const r = spawnSync(process.execPath, [fileURLToPath(import.meta.url), step, ...rest], { stdio: 'inherit', env: process.env });
    code ||= r.status ?? 1;
  }
  process.exit(code);
}
const variant = stage === 'mock' ? 'mock' : 'lab';
const LAB_API_URL = process.env.LAB_API_URL ?? 'http://localhost:18080';
const LAB_CONTROL_URL = process.env.LAB_CONTROL_URL ?? 'http://127.0.0.1:18081';
const APPS = (process.env.APPS ?? 'webclient,ev-web,theme-market').split(',');
// 앱별로 나눠 돌리면 리포트도 앱 묶음별로 남긴다 (reports/<stage>/<a+b>/...). lib/env.ts 의 APPS_TAG 와 같다.
const reportDir = path.join(ROOT, 'reports', stage, APPS.join('+'));
if (stage !== 'mock') {
  const specs = APPS.flatMap((app) => {
    const dir = path.join(ROOT, 'tests', app);
    return fs.existsSync(dir) ? fs.readdirSync(dir).filter((f) => f.endsWith(`.${stage}.spec.ts`)) : [];
  });
  if (!specs.length) {
    console.log(`${stage}: ${APPS.join(', ')} 에는 이 단계 스펙이 없어 건너뛴다`);
    fs.rmSync(reportDir, { recursive: true, force: true });
    process.exit(0);
  }
}

const builds = {};
for (const app of APPS) {
  const file = path.join(ROOT, '.build', 'out', `${app}-${variant}.json`);
  if (!fs.existsSync(file)) {
    console.error(`${app} (${variant}) 빌드가 없다: bash build/build.sh ${app} ${variant}`);
    process.exit(1);
  }
  builds[app] = JSON.parse(fs.readFileSync(file, 'utf8'));
  if (variant === 'lab' && builds[app].apiUrl !== LAB_API_URL) {
    console.error(`${app} 빌드의 API 주소(${builds[app].apiUrl})가 LAB_API_URL(${LAB_API_URL})과 다르다. 다시 빌드한다.`);
    process.exit(1);
  }
}

let lab = null;
if (stage !== 'mock') {
  const res = await fetch(`${LAB_CONTROL_URL}/status`).catch((e) => {
    console.error(`랩 컨트롤 API(${LAB_CONTROL_URL})에 닿지 않는다: ${e.message}`);
    process.exit(1);
  });
  const status = await res.json();
  if (status.phase !== EXPECTED_PHASE[stage] && process.env.FORCE !== '1') {
    console.error(`${stage} 단계는 랩 phase '${EXPECTED_PHASE[stage]}' 에서 돌린다. 지금은 '${status.phase}'. (무시하려면 FORCE=1)`);
    process.exit(1);
  }
  lab = { apiUrl: LAB_API_URL, controlUrl: LAB_CONTROL_URL, phase: status.phase };
  // PC 웹·테마 마켓은 API 키를 빌드에 굽는다. 랩의 web 키와 다르면(예: 임시 키로 빌드) 다시 빌드해야 한다.
  const webKey = (status.apiKeys ?? status.api_keys ?? {}).web;
  const sha = webKey ? createHash('sha256').update(webKey).digest('hex').slice(0, 12) : null;
  for (const app of ['webclient', 'theme-market'].filter((a) => APPS.includes(a))) {
    if (builds[app].apiKeySha !== sha) {
      console.error(`${app} 빌드의 API 키가 랩 /status 의 web 키와 다르다. 랩을 띄운 채 다시 빌드한다: bash build/build.sh ${app} lab`);
      process.exit(1);
    }
  }
  // pre 를 처음부터 다시 돌리면 이전 실행의 상태(.state)를 지운다. 일부만 다시 돌릴 때(인자 있음)는 남긴다.
  // 앱별로 나눠 돌릴 때(메모리) 두 번째부터는 KEEP_STATE=1 로 앞 앱의 상태를 남긴다.
  if (stage === 'pre' && !rest.length && process.env.KEEP_STATE !== '1') fs.rmSync(path.join(ROOT, '.state'), { recursive: true, force: true });
}

fs.rmSync(reportDir, { recursive: true, force: true });
fs.rmSync(path.join(ROOT, '.state', 'expected', `${stage}-${APPS.join('+')}.json`), { force: true });
fs.mkdirSync(reportDir, { recursive: true });
const startedAt = new Date().toISOString();
const runFile = path.join(reportDir, 'run.json');
const env = { ...process.env, STAGE: stage, STAGE_STARTED_AT: startedAt, LAB_API_URL, LAB_CONTROL_URL, APPS: APPS.join(',') };
const record = (extra) => fs.writeFileSync(runFile, JSON.stringify({ stage, apps: APPS, startedAt, lab, builds, ...extra }, null, 2));
record({});

const playwright = (extraEnv, args) => spawnSync('npx', ['playwright', 'test', ...args], { cwd: ROOT, stdio: 'inherit', env: { ...env, ...extraEnv } }).status ?? 1;

const mark = (label) => (lab ? fetch(`${LAB_CONTROL_URL}/traffic/mark?label=${encodeURIComponent(label)}`, { method: 'POST' }).catch(() => {}) : null);
await mark(`web-e2e ${stage} start ${startedAt}`);
const ui = playwright({}, rest);
await mark(`web-e2e ${stage} ui-done`);
const trafficExit = stage === 'mock' ? null : playwright({ TRAFFIC_ONLY: '1' }, []);

record({ finishedAt: new Date().toISOString(), exitCode: { ui, traffic: trafficExit } });
console.log(`\n화면 리포트:   ${path.join(reportDir, 'ui', 'html', 'index.html')}`);
if (trafficExit !== null) console.log(`트래픽 리포트: ${path.join(reportDir, 'traffic', 'html', 'index.html')}`);
console.log(`요약:          ${runFile}`);
process.exit(ui || trafficExit || 0);
