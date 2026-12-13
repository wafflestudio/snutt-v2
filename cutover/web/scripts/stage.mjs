#!/usr/bin/env node
// 단계 하나를 돌린다:  node scripts/stage.mjs <pre|down|post|mock> [playwright 인자...]
// 랩 단계(pre/down/post)는 랩이 기대하는 phase 인지 먼저 확인하고, 무엇을 테스트했는지 run.json 에 남긴다.
import { spawnSync } from 'node:child_process';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const ROOT = path.join(path.dirname(fileURLToPath(import.meta.url)), '..');
const [stage, ...rest] = process.argv.slice(2);
const EXPECTED_PHASE = { pre: 'v1', down: 'down', post: 'v2' };
if (!['pre', 'down', 'post', 'mock'].includes(stage)) {
  console.error('usage: stage.mjs <pre|down|post|mock> [playwright args]');
  process.exit(2);
}
const variant = stage === 'mock' ? 'mock' : 'lab';
const LAB_API_URL = process.env.LAB_API_URL ?? 'http://localhost:18080';
const LAB_CONTROL_URL = process.env.LAB_CONTROL_URL ?? 'http://127.0.0.1:18081';
const reportDir = path.join(ROOT, 'reports', stage);

const builds = {};
for (const app of ['webclient', 'ev-web', 'theme-market']) {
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
  if (stage === 'pre' && !rest.length) fs.rmSync(path.join(ROOT, '.state'), { recursive: true, force: true });
}

fs.rmSync(reportDir, { recursive: true, force: true });
fs.mkdirSync(reportDir, { recursive: true });
const startedAt = new Date().toISOString();
const runFile = path.join(reportDir, 'run.json');
fs.writeFileSync(runFile, JSON.stringify({ stage, startedAt, lab, builds }, null, 2));

const result = spawnSync('npx', ['playwright', 'test', ...rest], {
  cwd: ROOT,
  stdio: 'inherit',
  env: { ...process.env, STAGE: stage, STAGE_STARTED_AT: startedAt, LAB_API_URL, LAB_CONTROL_URL },
});

fs.writeFileSync(runFile, JSON.stringify({ stage, startedAt, finishedAt: new Date().toISOString(), exitCode: result.status, lab, builds }, null, 2));
console.log(`\n리포트: ${path.join(reportDir, 'html', 'index.html')}\n요약:   ${runFile}`);
process.exit(result.status ?? 1);
