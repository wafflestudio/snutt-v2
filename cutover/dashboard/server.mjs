#!/usr/bin/env node
// 컷오버 E2E 대시보드: 1~3단계 시나리오 목록, 통과/실패, 돌고 있는 실행의 실제 화면.
// 의존성 없음. 사용법: node cutover/dashboard/server.mjs  →  http://localhost:18095
//   DASHBOARD_PORT=18095  LAB_CONTROL_URL=http://127.0.0.1:18081  ADB=~/Android/Sdk/platform-tools/adb  ANDROID_SERIAL=(첫 에뮬레이터)
//   SNUTT_DUMP_DIR=(운영 덤프 디렉터리, "운영 덤프로 실행"의 기본값. 없으면 ~/secure/snutt-prod-dump/ 아래 두 파일을 다 가진 가장 최근 디렉터리)
// 결과는 읽기만 한다. 바꾸는 것은 둘뿐이다: cutover-state/test-cases/(사람이 정한 상태), 그리고 단계별 실행
// (1단계 ./gradlew cutoverTest, 2단계 cutover/run-all.sh, 3단계 claude -p /cutover-explore 를 하나씩 띄우고 멈춘다).
// 모든 상태(시험 회차, 1·3단계 기록, test case 상태)는 저장소 루트의 cutover-state/ 에 파일로 남는다. git 에 올리는 범위는 cutover-state/.gitignore.
// 랩 phase 를 직접 바꾸지 않는다(run-all.sh 가 한다).
import http from 'node:http';
import fs from 'node:fs';
import path from 'node:path';
import os from 'node:os';
import crypto from 'node:crypto';
import { execFile, execFileSync, spawn } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import * as GUIDE from './guide.mjs';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const CUT = path.resolve(HERE, '..');
const ROOT = path.resolve(CUT, '..');
const STATE = path.join(ROOT, 'cutover-state');
const OUT = STATE;
const RUNS = path.join(OUT, 'run-all');
const LIVE = path.join(OUT, 'live');
const PORT = Number(process.env.DASHBOARD_PORT ?? 18095);
const HOST = process.env.DASHBOARD_HOST ?? '127.0.0.1';
const LAB = process.env.LAB_CONTROL_URL ?? 'http://127.0.0.1:18081';
const ADB = process.env.ADB ?? [path.join(os.homedir(), 'Android/Sdk/platform-tools/adb'), 'adb'].find((p) => p === 'adb' || fs.existsSync(p));

// ---------- 작은 도구 ----------
const exists = (p) => fs.existsSync(p);
const read = (p) => (exists(p) ? fs.readFileSync(p, 'utf8') : null);
const readJson = (p) => {
  try {
    return JSON.parse(fs.readFileSync(p, 'utf8'));
  } catch {
    return null;
  }
};
const mtime = (p) => (exists(p) ? fs.statSync(p).mtimeMs : 0);
const ls = (p) => (exists(p) ? fs.readdirSync(p, { withFileTypes: true }) : []);
const stripAnsi = (s) => String(s ?? '').replace(/\u001b\[[0-9;]*m/g, '');
/** 대시보드가 내주는 파일은 cutover/ 와 cutover-state/ 아래뿐이다. URL 은 저장소 루트 기준 경로. */
const servable = (abs) => !!abs && [CUT, STATE].some((d) => abs.startsWith(d + path.sep));
const fileUrl = (abs) => (servable(abs) ? '/files/' + path.relative(ROOT, abs).split(path.sep).map(encodeURIComponent).join('/') : null);
function walk(dir, pred, acc = []) {
  for (const e of ls(dir)) {
    const p = path.join(dir, e.name);
    if (e.isDirectory()) walk(p, pred, acc);
    else if (pred(p)) acc.push(p);
  }
  return acc;
}
const decodeXml = (s) =>
  String(s ?? '')
    .replace(/&#(\d+);/g, (_, n) => String.fromCodePoint(Number(n)))
    .replace(/&#x([0-9a-f]+);/gi, (_, n) => String.fromCodePoint(parseInt(n, 16)))
    .replace(/&quot;/g, '"')
    .replace(/&apos;/g, "'")
    .replace(/&lt;/g, '<')
    .replace(/&gt;/g, '>')
    .replace(/&amp;/g, '&');
const attr = (tag, name) => {
  const m = tag.match(new RegExp(`\\s${name}="([^"]*)"`));
  return m ? decodeXml(m[1]) : undefined;
};

/** JUnit XML(Gradle, Maestro) → [{name, classname, time, status, message}] */
function parseJunit(file) {
  const xml = read(file);
  if (!xml) return [];
  const cases = [];
  const re = /<testcase\b([^>]*?)(\/>|>([\s\S]*?)<\/testcase>)/g;
  let m;
  while ((m = re.exec(xml))) {
    const head = m[1];
    const body = m[3] ?? '';
    let status = 'passed';
    let message;
    const f = body.match(/<(failure|error)\b([^>]*)>?([\s\S]*?)(<\/\1>|$)/);
    if (f) {
      status = 'failed';
      message = attr(f[2], 'message') ?? decodeXml(f[3]).slice(0, 2000);
    } else if (/<skipped\b/.test(body)) status = 'skipped';
    const st = attr(head, 'status');
    if (st && st !== 'SUCCESS' && status === 'passed') status = st === 'SKIPPED' ? 'skipped' : 'failed';
    cases.push({ name: attr(head, 'name'), classname: attr(head, 'classname'), time: Number(attr(head, 'time') ?? 0), status, message: message && stripAnsi(message) });
  }
  return cases;
}

/** Maestro/XCTest flow 파일의 첫 주석 줄들 */
function flowDescription(file) {
  const lines = (read(file) ?? '').split('\n');
  const out = [];
  for (const l of lines) {
    if (!l.startsWith('#')) break;
    out.push(l.replace(/^#\s?/, ''));
  }
  return out.join(' ');
}

// ---------- 1단계: API 재생 ----------
function layer1() {
  const suites = [
    { task: 'cutoverTest', dir: path.join(ROOT, 'parity/build/test-results/cutoverTest'), expectFail: false },
    { task: 'cutoverKnownFailureTest', dir: path.join(ROOT, 'parity/build/test-results/cutoverKnownFailureTest'), expectFail: true },
  ].map((s) => {
    const files = walk(s.dir, (p) => p.endsWith('.xml'));
    const cases = files.flatMap((f) =>
      parseJunit(f).map((c) => {
        const cls = c.classname?.split('.').pop();
        const reproOf = s.expectFail ? c.name.split(' - ')[0] : undefined;
        return { ...c, cls, reproOf };
      }),
    );
    return { task: s.task, ranAt: Math.max(0, ...files.map(mtime)) || null, cases };
  });
  const replays = ls(OUT)
    .filter((e) => e.isDirectory() && e.name.startsWith('replay-'))
    .map((e) => e.name)
    .sort()
    .reverse();
  const latest = replays[0];
  let findings = null;
  if (latest) {
    const list = readJson(path.join(OUT, latest, 'findings.json')) ?? [];
    const byClient = {};
    for (const f of list) {
      const c = f.finding?.client ?? '?';
      byClient[c] = (byClient[c] ?? 0) + 1;
    }
    findings = {
      run: latest,
      total: list.length,
      byClient,
      report: fileUrl(path.join(OUT, latest, 'findings.md')),
      downReport: fileUrl(path.join(OUT, latest, 'down-phase.md')),
    };
  }
  const manifests = walk(path.join(ROOT, 'parity/src/test/resources/cutover/clients'), (p) => /\.ya?ml$/.test(p))
    .sort()
    .map((p) => {
      const text = read(p) ?? '';
      const label = text.match(/^label:\s*(.+)$/m)?.[1];
      const ref = text.match(/^\s+ref:\s*(.+)$/m)?.[1];
      const endpoints = [];
      let cur = null;
      for (const line of (text.split(/^endpoints:\s*$/m)[1] ?? '').split('\n')) {
        const n = line.match(/^  - name:\s*(.+)$/);
        if (n) endpoints.push((cur = { name: n[1].trim() }));
        const kv = cur && line.match(/^    (method|path|auth):\s*(.+)$/);
        if (kv) cur[kv[1]] = kv[2].trim();
      }
      return { name: path.basename(p).replace(/\.ya?ml$/, ''), label, ref, endpoints };
    });
  return { suites, findings, replays: replays.slice(0, 10), manifests };
}

// ---------- 2단계: 실제 클라이언트 E2E ----------
function listRuns() {
  return ls(RUNS)
    .filter((e) => e.isDirectory())
    .map((e) => e.name)
    .sort()
    .reverse()
    .map((id) => runHeader(id));
}

function runHeader(id) {
  const dir = path.join(RUNS, id);
  const steps = parseSteps(dir);
  const summary = read(path.join(dir, 'summary.md'));
  const log = read(path.join(dir, 'run.log')) ?? '';
  const lastWrite = Math.max(mtime(path.join(dir, 'run.log')), mtime(path.join(dir, 'steps.tsv')));
  // 대시보드가 띄운 실행은 runner.json 의 pid 로 판단한다. 터미널에서 띄운 실행은 로그가 최근에 바뀌었고 랩이 떠 있으면 진행 중으로 본다.
  const runner = readJson(path.join(dir, 'runner.json'));
  const running = runner
    ? runAllAlive(runner) && !summary && !exists(path.join(dir, 'infra-errors.txt'))
    : !summary && !exists(path.join(dir, 'infra-errors.txt')) && Date.now() - lastWrite < 30 * 60 * 1000 && labUp.value;
  const head = summary?.match(/결과: 실패 (\d+)건/);
  const current = currentStep(log);
  return {
    id,
    running,
    finished: !!summary,
    infraErrors: read(path.join(dir, 'infra-errors.txt'))?.trim() || null,
    failures: head ? Number(head[1]) : null,
    steps,
    current: running ? current : null,
    appVersion: read(path.join(dir, 'android/state.env'))?.match(/^APP_VERSION=(.+)$/m)?.[1] ?? null,
    iosVersion: read(path.join(dir, 'ios/build-info.txt'))?.match(/^marketing_version=(.+)$/m)?.[1] ?? null,
    clients: (read(path.join(dir, 'clients.txt')) ?? '').split('\n').filter(Boolean),
    // 운영 덤프 모드(run-all.sh DUMP_DIR)와 돌리지 않은 클라이언트·단계(skipped.tsv: client, stage, 이유)
    dump: !!runner?.dump || exists(path.join(dir, 'dump-personas.json')),
    skipped: (read(path.join(dir, 'skipped.tsv')) ?? '').split('\n').filter(Boolean).map((l) => {
      const [client, stage, why] = l.split('\t');
      return { client, stage, why };
    }),
    byDashboard: !!runner,
    exitCode: runner?.exitCode ?? null,
    // 선택 실행(run-all.sh ONLY): 고른 test case id 와, 그중 돌지 못한 것의 이유
    only: exists(path.join(dir, 'only.txt')) ? (read(path.join(dir, 'only.txt')) ?? '').split('\n').filter(Boolean) : null,
    onlySkipped: Object.fromEntries(
      (read(path.join(dir, 'only-skipped.tsv')) ?? '')
        .split('\n')
        .filter((l) => l.includes('\t'))
        .map((l) => [l.slice(0, l.indexOf('\t')), l.slice(l.indexOf('\t') + 1)]),
    ),
    // 회차 시작 시각과 그때의 커밋(대시보드가 띄운 회차만 커밋을 안다)
    startedAt: (runner?.startedAt && Date.parse(runner.startedAt)) || idTime(id),
    commit: runner?.commit ?? null,
  };
}

/** 회차 이름(<YYYYMMDD-HHMMSS>-<머신>)의 시각(로컬 시간). 모르면 null */
function idTime(id) {
  const m = String(id).match(/^(\d{4})(\d{2})(\d{2})-(\d{2})(\d{2})(\d{2})/);
  return m ? new Date(+m[1], +m[2] - 1, +m[3], +m[4], +m[5], +m[6]).getTime() : null;
}

function parseSteps(dir) {
  return (read(path.join(dir, 'steps.tsv')) ?? '')
    .split('\n')
    .filter(Boolean)
    .map((l) => {
      const [client, stage, exit, secs] = l.split('\t');
      return { client, stage, exit: Number(exit), secs: Number(secs) };
    });
}

/** run.log 에서 시작했지만 끝나지 않은 단계 */
function currentStep(log) {
  let cur = null;
  for (const l of log.split('\n')) {
    const s = l.match(/== (\S+) (\S+): /);
    if (s) cur = { client: s[1], stage: s[2], since: l.slice(1, 9) };
    if (/== \S+ \S+ exit=/.test(l)) cur = null;
    if (/컷오버 완료|요약:/.test(l)) cur = null;
  }
  if (!cur && /phase\/v2|컷오버/.test(log.split('\n').filter(Boolean).pop() ?? '')) cur = { client: 'lab', stage: 'cutover' };
  return cur;
}

// 웹 post 는 Android·iOS 와 같은 하위 단계 디렉터리(web/post-survival 등)로 남는다. 구간은 post, 하위 단계는 sub 로 둔다.
const WEB_STAGE_DIRS = ['pre', 'down', 'post-survival', 'post-features', 'post-links', 'post-fresh'];
function webResults(dir) {
  const out = [];
  for (const stageDir of WEB_STAGE_DIRS) {
    const stage = stageDir.startsWith('post-') ? 'post' : stageDir;
    const sub = stageDir.startsWith('post-') ? stageDir.slice('post-'.length) : null;
    for (const app of ['webclient', 'ev-web', 'theme-market']) {
      for (const kind of ['ui', 'traffic']) {
        const res = readJson(path.join(dir, 'web', stageDir, app, kind, 'results.json'));
        if (!res) continue;
        const visit = (suite, file) => {
          for (const spec of suite.specs ?? []) {
            for (const t of spec.tests ?? []) {
              const r = t.results?.at(-1) ?? {};
              const status = t.status === 'expected' ? 'passed' : t.status === 'skipped' ? 'skipped' : t.status === 'flaky' ? 'flaky' : r.status === 'passed' ? 'passed' : 'failed';
              const title = `${t.projectName} › ${spec.title}`;
              const shots = (r.attachments ?? [])
                .filter((a) => a.path && /image\//.test(a.contentType ?? ''))
                .map((a) => {
                  // 리포트는 실행 디렉터리로 복사된다. 다음 실행이 덮어쓰는 작업 디렉터리 대신 그 복사본을 쓴다.
                  const copied = a.path.replace(path.join(CUT, 'web', 'reports', stageDir) + path.sep, path.join(dir, 'web', stageDir) + path.sep);
                  return { name: a.name, url: fileUrl(exists(copied) ? copied : a.path) };
                })
                .filter((a) => a.url);
              out.push({
                layer: 2,
                client: 'web',
                stage,
                sub,
                app,
                kind,
                file: spec.file ?? file,
                title,
                status,
                ms: r.duration,
                error: r.errors?.length ? stripAnsi(r.errors.map((e) => e.message).join('\n')).slice(0, 3000) : null,
                shots,
              });
            }
          }
          for (const s of suite.suites ?? []) visit(s, suite.file ?? file);
        };
        for (const s of res.suites ?? []) visit(s, s.file);
      }
      const html = path.join(dir, 'web', stageDir, app, 'ui', 'html', 'index.html');
      if (exists(html)) out.push({ layer: 2, client: 'web', stage, sub, app, kind: 'report', title: `${app} ${stageDir} HTML 리포트`, status: 'report', url: fileUrl(html) });
    }
  }
  return out;
}

/** Android(cutover/android)와 iOS(cutover/ios) 실행 결과. 두 스크립트는 같은 모양으로 남긴다:
 *  <단계>/<묶음…>/<순번>-<플로>-junit.xml, debug-<순번>-<플로>/, failures.txt, traffic/, <단계>/shots/<페르소나>/*.png */
function mobileResults(dir, platform = 'android') {
  const base = path.join(dir, platform);
  const failures = (read(path.join(base, 'failures.txt')) ?? '').split('\n').map((s) => s.trim()).filter(Boolean);
  const out = [];
  const used = new Set();
  // failures.txt 한 줄이 이 흐름을 가리키는가: <stage>/<group>/<flow> 이거나 <stage>/<group> 의 앞부분
  const lineFor = (key, flow) => failures.find((x) => x === `${key}/${flow}` || x === key || key.startsWith(x + '/'));
  for (const f of walk(base, (p) => p.endsWith('-junit.xml'))) {
    const rel = path.relative(base, f);
    const parts = rel.split(path.sep);
    const stage = parts[0];
    const group = parts.slice(1, -1).join('/');
    const m = path.basename(f).match(/^(\d+)-(.+)-junit\.xml$/);
    const flow = m?.[2] ?? path.basename(f);
    const c = parseJunit(f)[0] ?? { status: 'failed', message: 'JUnit 이 비어 있다' };
    const debugDir = path.join(path.dirname(f), `debug-${m?.[1]}-${flow}`);
    const shots = walk(debugDir, (p) => p.endsWith('.png'))
      .sort((a, b) => mtime(a) - mtime(b))
      .slice(-8)
      .map((p) => ({ name: path.basename(p), url: fileUrl(p) }));
    const key = `${stage}/${group}`;
    const failLine = lineFor(key, flow);
    if (failLine && c.status === 'failed') used.add(failLine);
    // 흐름은 실패했지만 스크립트가 실패로 세지 않은 것(관찰용 흐름, 예: reset-probe): observed
    const status = c.status === 'failed' ? (failLine ? 'failed' : 'observed') : failLine === `${key}/${flow}` ? 'failed' : c.status;
    if (status === 'failed' && failLine) used.add(failLine);
    out.push({
      layer: 2,
      client: platform,
      stage,
      group,
      seq: Number(m?.[1] ?? 0),
      title: `${group} › ${flow}`,
      flow,
      status,
      ms: Math.round((c.time ?? 0) * 1000),
      error: [c.message, failLine && `failures.txt: ${failLine}`].filter(Boolean).join('\n') || null,
      shots,
    });
  }
  // JUnit 이 없는 판정(화면 비교, 링크, 메일 등). 트래픽은 아래 요약에서 따로 본다.
  // "<단계>/<묶음>/<플로>:<이유>" 는 그 플로의 판정이다. "…:skipped:<이유>" 는 앞 단계(행 위치 찾기 등)가 실패해 그 플로를
  // 돌리지 못한 것(run-post-features.sh skipped). 둘 다 그 플로의 test case 에 FAIL 로 붙여 미실행으로 보이지 않게 한다.
  const known = new Set(walk(path.join(CUT, platform, 'maestro'), (p) => p.endsWith('.yaml')).map((p) => path.basename(p, '.yaml')));
  for (const line of failures) {
    if (used.has(line) || line.startsWith('traffic/')) continue;
    const m = line.match(/^((?:pre|down|post)(?:\/[^/:]+)*)\/([a-z0-9_]+):(skipped:)?(.+)$/);
    if (m && known.has(m[2])) {
      const [stage, ...rest] = m[1].split('/');
      out.push({
        layer: 2,
        client: platform,
        stage,
        group: rest.join('/'),
        seq: 9998,
        title: `${rest.join('/')} › ${m[2]}`,
        flow: m[2],
        status: 'failed',
        error: m[3] ? `앞 단계가 실패해 이 플로를 돌리지 못했다: ${m[4]}` : m[4],
        shots: [],
      });
      continue;
    }
    const stage = line.split('/')[0];
    out.push({ layer: 2, client: platform, stage, group: 'checks', seq: 9999, title: line, flow: line, status: 'failed', error: null, shots: [] });
  }
  // iOS 트래픽 판정: check-traffic.sh 가 traffic/<이름>.tsv 에 "종류\t요청\t횟수" 를 남기고, 허용 목록 밖이면 failures.txt 에 traffic/<이름>
  for (const t of platform === 'ios' ? walk(path.join(base, 'traffic'), (p) => p.endsWith('.tsv')) : []) {
    const name = path.basename(t, '.tsv');
    const lines = (read(t) ?? '').split('\n').filter((l) => l.trim());
    out.push({
      layer: 2,
      client: platform,
      stage: name.split('-')[0],
      group: 'traffic',
      seq: 10000,
      title: `트래픽 판정 ${name}`,
      flow: `traffic/${name}`,
      status: failures.includes(`traffic/${name}`) ? 'failed' : 'passed',
      error: lines.length ? lines.map((l) => l.split('\t')).map(([k, w, c]) => `${k} ${w} ×${c}`).join('\n') : null,
      shots: [],
    });
  }
  // 트래픽 판정 요약
  for (const s of walk(path.join(base, 'traffic'), (p) => p.endsWith('.summary.json'))) {
    const j = readJson(s);
    const name = path.basename(s, '.summary.json');
    const bad = (j?.groups ?? []).flatMap((g) => [...(g.serverErrors ?? []), ...(g.notServed ?? []), ...(g.authErrors ?? [])]);
    const tsv = path.basename(s, '.summary.json');
    const failed = failures.includes(`traffic/${tsv}`);
    out.push({
      layer: 2,
      client: platform,
      stage: name.split('-')[0],
      group: 'traffic',
      seq: 10000,
      title: `트래픽 판정 ${name} (요청 ${j?.total ?? '?'}건)`,
      flow: `traffic/${name}`,
      status: failed ? 'failed' : 'passed',
      error: bad.length ? bad.map((b) => `${b.what} ×${b.count}`).join('\n') : null,
      shots: [],
    });
  }
  // 스크린샷 비교에 쓰는 화면들
  const gallery = {};
  for (const stage of ['pre', 'post']) {
    for (const e of ls(path.join(base, stage, 'shots'))) {
      if (!e.isDirectory()) continue;
      // 비교 대상 화면만: 디버그·테스트 출력과 비교 결과(diff/)는 뺀다
      const noise = (p) => [`${path.sep}debug-`, `${path.sep}out-`, `${path.sep}diff${path.sep}`].some((x) => p.includes(x));
      gallery[`${stage}/${e.name}`] = walk(path.join(base, stage, 'shots', e.name), (p) => p.endsWith('.png') && !noise(p)).map((p) => ({
        name: path.basename(p),
        url: fileUrl(p),
      }));
    }
  }
  out.sort((a, b) => ['pre', 'down', 'post'].indexOf(a.stage) - ['pre', 'down', 'post'].indexOf(b.stage) || a.seq - b.seq);
  return { results: out, gallery };
}

function runDetail(id) {
  const dir = path.join(RUNS, id);
  if (!exists(dir) || id.includes('..')) return null;
  const android = mobileResults(dir, 'android');
  const ios = mobileResults(dir, 'ios');
  return {
    ...runHeader(id),
    migration: readJson(path.join(dir, 'migration-report.json')),
    web: webResults(dir),
    android: android.results,
    gallery: android.gallery,
    ios: ios.results,
    iosGallery: ios.gallery,
    logs: ls(dir)
      .filter((e) => e.isFile() && e.name.endsWith('.log'))
      .map((e) => ({ name: e.name, url: fileUrl(path.join(dir, e.name)) })),
    summaryUrl: fileUrl(path.join(dir, 'summary.md')),
    ...dumpInfo(dir),
  };
}

/** 운영 덤프 회차: 페르소나 이름, 선정 설명, 기대만 낸다(토큰·이메일·닉네임·시간표 제목은 run-all.sh 가 처음부터 남기지 않는다). */
function dumpInfo(dir) {
  const list = readJson(path.join(dir, 'dump-personas.json'));
  const profile = path.join(dir, 'dump-profile.md');
  return {
    dumpPersonas: Array.isArray(list) ? list.map((p) => ({ name: String(p.name), description: String(p.description ?? ''), expect: p.expect === 'logout' ? 'logout' : 'survive' })) : null,
    dumpProfileUrl: exists(profile) ? fileUrl(profile) : null,
  };
}

// ---------- 시나리오 카탈로그(실행 여부와 상관없이 정의된 것) ----------
function catalog() {
  const flows = (base) =>
    walk(base, (p) => p.endsWith('.yaml'))
      .sort()
      .map((p) => ({ group: path.relative(base, path.dirname(p)), name: path.basename(p, '.yaml'), description: flowDescription(p) }));
  const webSpecs = walk(path.join(CUT, 'web', 'tests'), (p) => p.endsWith('.spec.ts'))
    .sort()
    .map((p) => {
      const src = read(p) ?? '';
      const titles = [...src.matchAll(/\btest(?:\.(?:fixme|skip|only|fail))?\(\s*(['`"])((?:\\.|(?!\1).)*)\1/g)].map((m) => m[2]);
      return { file: path.relative(path.join(CUT, 'web'), p), tests: titles };
    });
  return {
    android: flows(path.join(CUT, 'android', 'maestro')).filter((f) => f.group !== 'common'),
    ios: flows(path.join(CUT, 'ios', 'maestro')).filter((f) => f.group !== 'common'),
    web: webSpecs,
    exploration: exploreSessions(),
  };
}

/** 3단계: cutover/explore/explore.sh 가 남긴 기록(cutover-state/explore/<시각>/result.json). 최신이 앞. 판정을 마친 것만 */
const EXPLORE = path.join(OUT, 'explore');
function exploreSessions() {
  return ls(EXPLORE)
    .filter((e) => e.isDirectory())
    .map((e) => ({ dir: path.join(EXPLORE, e.name), r: readJson(path.join(EXPLORE, e.name, 'result.json')) }))
    .filter((x) => x.r && (x.r.status === 'passed' || x.r.status === 'failed'))
    .sort((a, b) => b.r.id.localeCompare(a.r.id));
}

// ---------- 실시간 ----------
const labUp = { value: false, at: 0 };
async function labStatus() {
  try {
    const r = await fetch(`${LAB}/status`, { signal: AbortSignal.timeout(1500) });
    const j = await r.json();
    labUp.value = true;
    labUp.at = Date.now();
    return j;
  } catch {
    labUp.value = false;
    return null;
  }
}
/** 지금 랩이 운영 덤프 랩인가(시드 랩에는 rich 가 있다). 덤프 페르소나는 이름, 선정 설명, 기대만 낸다. 분포 리포트는 cutover/ 아래일 때만 링크한다. */
function labDump(lab) {
  const personas = Array.isArray(lab.personas) ? lab.personas : [];
  if (personas.some((p) => p.name === 'rich')) return { dump: false };
  return {
    dump: true,
    dumpPersonas: personas.filter((p) => String(p.name).startsWith('dump-')).map((p) => ({ name: p.name, description: p.description ?? '', expect: p.ids?.legacyTokenMigrated === false ? 'logout' : 'survive' })),
    dumpProfileUrl: lab.dumpProfile ? fileUrl(path.resolve(lab.dumpProfile)) : null,
  };
}
async function labTraffic(query) {
  try {
    const r = await fetch(`${LAB}/traffic/summary?${query}`, { signal: AbortSignal.timeout(3000) });
    return await r.json();
  } catch {
    return null;
  }
}

function sh(cmd, args, opts = {}) {
  return new Promise((resolve) => {
    execFile(cmd, args, { encoding: 'buffer', maxBuffer: 64 << 20, timeout: 8000, ...opts }, (err, stdout, stderr) => resolve({ err, stdout, stderr }));
  });
}

let serialCache = { at: 0, value: null };
async function androidSerial() {
  if (process.env.ANDROID_SERIAL) return process.env.ANDROID_SERIAL;
  if (Date.now() - serialCache.at < 5000) return serialCache.value;
  const { stdout } = await sh(ADB, ['devices']);
  const line = stdout
    ?.toString()
    .split('\n')
    .find((l) => /^emulator-\d+\s+device/.test(l) || /\tdevice$/.test(l));
  serialCache = { at: Date.now(), value: line ? line.split(/\s+/)[0] : null };
  return serialCache.value;
}

let shotCache = { at: 0, png: null, pending: null };
async function androidScreen() {
  if (Date.now() - shotCache.at < 700 && shotCache.png) return shotCache.png;
  if (shotCache.pending) return shotCache.pending;
  shotCache.pending = (async () => {
    const serial = await androidSerial();
    if (!serial) return null;
    const { stdout, err } = await sh(ADB, ['-s', serial, 'exec-out', 'screencap', '-p']);
    if (err || !stdout?.length) return null;
    shotCache = { at: Date.now(), png: stdout, pending: null };
    return stdout;
  })().finally(() => (shotCache.pending = null));
  return shotCache.pending;
}

// iOS 시뮬레이터 화면(맥에서만): 이 스크립트가 만든 시뮬레이터(snutt-cutover-<페르소나>) 중 켜진 것
let iosShot = { at: 0, png: null, pending: null, sim: null };
async function iosSim() {
  if (os.platform() !== 'darwin') return null;
  const { stdout } = await sh('xcrun', ['simctl', 'list', 'devices', 'booted', '-j'], { encoding: 'utf8' });
  try {
    const devs = Object.values(JSON.parse(stdout).devices).flat();
    const d = devs.find((x) => x.name?.startsWith('snutt-cutover-'));
    return d ? { udid: d.udid, name: d.name.replace('snutt-cutover-', '') } : null;
  } catch {
    return null;
  }
}
async function iosScreen() {
  if (Date.now() - iosShot.at < 900 && iosShot.png) return iosShot;
  if (iosShot.pending) return iosShot.pending;
  iosShot.pending = (async () => {
    const sim = await iosSim();
    if (!sim) return { png: null, sim: null };
    const tmp = path.join(os.tmpdir(), `cutover-ios-live-${process.pid}.png`);
    const { err } = await sh('xcrun', ['simctl', 'io', sim.udid, 'screenshot', '--type=png', tmp]);
    const png = !err && exists(tmp) ? fs.readFileSync(tmp) : null;
    iosShot = { at: Date.now(), png, sim, pending: null };
    return iosShot;
  })().finally(() => (iosShot.pending = null));
  return iosShot.pending;
}

/** 진행 중인 Android·iOS 흐름: 단계 로그의 마지막 "maestro: X -> Y" */
function androidNow(runId, platform = 'android') {
  if (!runId) return null;
  const dir = path.join(RUNS, runId);
  const logs = ls(dir)
    .filter((e) => new RegExp(`^${platform}-\\w+\\.log$`).test(e.name))
    .map((e) => path.join(dir, e.name))
    .sort((a, b) => mtime(b) - mtime(a));
  if (!logs.length) return null;
  const lines = (read(logs[0]) ?? '').split('\n').filter(Boolean);
  const idx = lines.findLastIndex((l) => /maestro: /.test(l));
  const flow = idx >= 0 ? lines[idx].replace(/^\[[^\]]+\]\s*/, '') : null;
  const done = idx >= 0 && lines.slice(idx + 1).some((l) => /^\[(Passed|Failed)\]/.test(l));
  return { log: path.basename(logs[0]), flow, flowDone: done, tail: lines.slice(-12) };
}

function webNow() {
  const metas = ls(LIVE)
    .filter((e) => /^web-\d+\.json$/.test(e.name))
    .map((e) => ({ ...readJson(path.join(LIVE, e.name)), file: e.name.replace('.json', '.jpg') }))
    .filter((m) => m.at)
    .sort((a, b) => b.at - a.at);
  return metas.map((m) => ({ ...m, pageUrl: m.url, fresh: Date.now() - m.at < 15000, url: `/live/${m.file}?t=${m.at}` }));
}

async function live() {
  const lab = await labStatus();
  const runs = listRuns();
  const running = runs.find((r) => r.running) ?? null;
  const traffic = lab ? await labTraffic(new URLSearchParams({ phase: lab.phase ?? '' }).toString()) : null;
  const serial = await androidSerial();
  return {
    now: Date.now(),
    lab: lab && { phase: lab.phase, runId: lab.runId, trafficLog: lab.trafficLog, downMode: lab.downMode, seedWarnings: lab.seedWarnings?.length ?? 0, ...labDump(lab) },
    traffic:
      traffic &&
      (traffic.groups ?? []).map((g) => ({
        phase: g.phase,
        client: g.client,
        requests: g.requests,
        serverErrors: g.serverErrors ?? [],
        notServed: g.notServed ?? [],
        authErrors: g.authErrors ?? [],
      })),
    run: running,
    android: { serial, now: androidNow(running?.id ?? runs[0]?.id) },
    ios: { mac: os.platform() === 'darwin', sim: (await iosSim())?.name ?? null, now: androidNow(running?.id ?? runs[0]?.id, 'ios') },
    web: webNow(),
  };
}

// ---------- 시나리오 모델(개편된 화면이 쓰는 하나의 형태) ----------
// test case = { id, layer, client, stage, kind, title, description, judge, source, result, status, 상태, 중요도, 원인, instances[] }
// instance = { label, status, ms, error, shots[] }
// result 는 테스트가 낸 결과 그대로(PASS/FAIL/기록용/건너뜀/미실행)다. KNOWN ISSUE, 이슈 아님은 사람이 cutover-state/test-cases/ 의 "상태"로 정한다.

const RANK = { failed: 5, observed: 3, passed: 2, skipped: 1, notrun: 0 };
const worst = (xs) => xs.reduce((a, b) => (RANK[b] > RANK[a] ? b : a), 'notrun');
const effStatus = (status) => (status === 'flaky' ? 'passed' : status);

/** Kotlin/TS 소스에서 테스트 바로 위의 /** *\/ 주석 */
function docComments(file, nameRe) {
  const lines = (read(file) ?? '').split('\n');
  const out = new Map();
  lines.forEach((line, i) => {
    const m = line.match(nameRe);
    if (!m) return;
    let j = i - 1;
    while (j >= 0 && /^\s*(@|\/\/)/.test(lines[j])) j--;
    if (j < 0 || !/\*\/\s*$/.test(lines[j])) return;
    const doc = [];
    for (; j >= 0; j--) {
      doc.unshift(lines[j]);
      if (/\/\*\*/.test(lines[j])) break;
    }
    out.set(
      m[1],
      doc
        .map((l) => l.replace(/^\s*\/?\*+\/?\s?/, '').replace(/\*\/\s*$/, ''))
        .join(' ')
        .replace(/\s+/g, ' ')
        .trim(),
    );
  });
  return out;
}

function stageOfTitle(name) {
  if (/^v1 단계/.test(name)) return 'pre';
  if (/^down 단계/.test(name)) return 'down';
  if (/^컷오버/.test(name)) return 'cutover';
  return 'post';
}
function clientOfL1(name) {
  if (/^android|Android/.test(name)) return 'android';
  if (/^ios|iOS/.test(name)) return 'ios';
  if (/^web-pc|PC 웹/.test(name)) return 'webclient';
  if (/^web-ev|강의평/.test(name)) return 'ev-web';
  if (/^web-theme|테마 마켓/.test(name)) return 'theme-market';
  if (/^rn-friends/.test(name)) return 'android';
  return 'all';
}

function layer1Scenarios(l1) {
  const src = path.join(ROOT, 'parity/src/test/kotlin/com/wafflestudio/snutt/parity/cutover/replay');
  const docs = new Map([...docComments(path.join(src, 'CutoverReplayTest.kt'), /fun `(.+?)`/), ...docComments(path.join(src, 'CutoverKnownFailureTest.kt'), /fun `(.+?)`/), ...docComments(path.join(src, 'CutoverSnapshotTest.kt'), /fun `(.+?)`/)]);
  const manifests = new Map(l1.manifests.map((m) => [m.name, m]));
  // 클라이언트별 차이: 건수와, 같은 검사와 요청(숫자는 #)으로 묶은 목록
  const diffs = {};
  for (const f of l1.findingsList ?? []) {
    const x = f.finding;
    if (!x?.client) continue;
    const d = (diffs[x.client] ??= { n: 0, kinds: new Set() });
    d.n++;
    d.kinds.add(`[${x.check}] ${x.request}`.replace(/\d+/g, '#'));
  }
  const out = [];
  const [replay, repro] = l1.suites;
  for (const c of replay.cases) {
    const name = c.name.replace(/\(\)$/, '');
    const m = manifests.get(name);
    let status = c.status;
    let description = docs.get(name) ?? '';
    if (m) {
      // 클라이언트별 재생: findings.json 에 이 클라이언트의 차이가 하나라도 있으면 FAIL
      if (diffs[name]) status = 'failed';
      description = `${m.label ?? name}(${m.ref ?? ''}) 소스에서 옮긴 엔드포인트 ${m.endpoints.length}개를 컷오버 전 토큰으로 모든 페르소나에 보낸다. 응답이 이 앱의 디코더 규칙을 만족하고 v1과 같아야 한다.`;
    }
    out.push({
      id: `l1:${name}`,
      layer: 1,
      client: clientOfL1(name),
      stage: stageOfTitle(name),
      kind: m ? 'replay-client' : 'replay',
      title: m ? `${m.label ?? name} 앱의 API 응답 비교` : name.replace('매니페스트의 요청', '앱별 API 목록의 API'),
      description,
      judge: m ? '앱별 API 목록의 디코더 규칙 + v1 응답과 비교. v1과 다른 곳이 하나라도 있으면 FAIL.' : '테스트 안의 단언',
      source: 'parity/src/test/kotlin/.../cutover/replay/CutoverReplayTest.kt',
      status,
      instances: [
        {
          label: 'cutoverTest',
          status,
          ms: Math.round(c.time * 1000),
          error: c.message ?? (diffs[name] ? `v1과 다른 곳 ${diffs[name].n}건. 전체 목록은 1단계 리포트(findings.md)에 있다.\n${[...diffs[name].kinds].sort().join('\n')}` : null),
          shots: [],
        },
      ],
      endpoints: m?.endpoints,
    });
  }
  for (const c of repro.cases) {
    const name = c.name.replace(/\(\)$/, '');
    const reproOf = c.reproOf?.replaceAll('_', '.');
    // 재현 테스트는 차이가 남아 있으면 실패한다. 통과하면 고쳐진 것.
    const status = c.status;
    out.push({
      id: `l1:repro:${name}`,
      layer: 1,
      client: clientOfL1(name.split(' - ')[1] ?? name) === 'all' ? clientOfL1(reproOf ?? '') : clientOfL1(name.split(' - ')[1] ?? name),
      stage: 'post',
      kind: 'repro',
      title: `재현: ${name.split(' - ').slice(1).join(' - ') || name}`,
      description: docs.get(name) || '',
      judge: '시험에서 본 v1과의 차이를 따로 떼어 재현하는 테스트. 기대결과는 v1과 같게 동작하는 것이라, 차이가 남아 있으면 FAIL이다.',
      source: 'parity/src/test/kotlin/.../cutover/replay/CutoverKnownFailureTest.kt',
      status,
      reproOf,
      instances: [{ label: 'cutoverKnownFailureTest', status, ms: Math.round(c.time * 1000), error: c.message, shots: [] }],
    });
  }
  return out;
}

function webScenarios(run) {
  const docs = new Map();
  const steps = new Map();
  for (const f of walk(path.join(CUT, 'web', 'tests'), (p) => p.endsWith('.spec.ts'))) {
    for (const [k, v] of docComments(f, /^\s*test\(\s*['`"](.+?)['`"]/)) docs.set(k, v);
    // 테스트 본문의 // 주석 = 하는 일의 단계
    let cur = null;
    for (const line of (read(f) ?? '').split('\n')) {
      const t = line.match(/^\s*test\(\s*['`"](.+?)['`"]/);
      if (t) {
        cur = t[1];
        steps.set(cur, []);
        continue;
      }
      if (/^\}\);/.test(line)) cur = null;
      const c = cur && line.match(/^\s{2,}\/\/\s?(.+)$/);
      if (c) steps.get(cur).push(c[1]);
    }
  }
  const cat = catalog().web;
  const groups = new Map();
  // 정의된 테스트(실행 안 됐어도 보이게)
  for (const spec of cat) {
    const m = spec.file.match(/tests\/([^/]+)\/[^.]+\.(pre|down|post(?:-[a-z]+)?)\.spec\.ts$/);
    const app = m?.[1] === 'traffic' ? 'traffic' : m?.[1];
    const stage = m?.[2]?.startsWith('post') ? 'post' : m?.[2] ?? 'post';
    for (const t of spec.tests) {
      if (t.includes('${')) continue; // 매개변수로 만드는 테스트는 실행 결과의 실제 이름으로 보인다
      const id = `web:${spec.file}:${t}`;
      groups.set(id, { id, layer: 2, client: app, stage, kind: 'web-ui', title: t, description: docs.get(t) ?? '', steps: steps.get(t) ?? [], source: `cutover/web/${spec.file}`, instances: [] });
    }
  }
  for (const r of run?.web ?? []) {
    if (r.kind === 'report') continue;
    const title = r.title.split(' › ').slice(1).join(' › ');
    const project = r.title.split(' › ')[0];
    const file = r.file?.startsWith('tests/') ? r.file : r.file ? `tests/${r.file}` : '';
    let id = `web:${file}:${title}`;
    if (r.kind === 'traffic') id = `web:traffic:${r.app}:${r.stage}${r.sub ? `-${r.sub}` : ''}`;
    if (!groups.has(id)) {
      groups.set(id, {
        id,
        layer: 2,
        client: r.app,
        stage: r.stage,
        kind: r.kind === 'traffic' ? 'web-traffic' : 'web-ui',
        title: r.kind === 'traffic' ? `${r.app} 트래픽 판정${r.sub ? ` (post-${r.sub})` : ''}` : title,
        description: r.kind === 'traffic' ? `${r.sub ? `post-${r.sub}` : r.stage} 동안 이 앱이 랩에 보낸 요청 전체를 본다. 테스트가 일부러 낸 실패만 뺀다.` : docs.get(title) ?? '',
        steps: steps.get(title) ?? [],
        source: `cutover/web/${file}`,
        instances: [],
      });
    }
    const g = groups.get(id);
    if (g.client === 'web') g.client = r.app;
    // post 의 결과 이름은 Android·iOS 처럼 <하위 단계>/<환경>(트래픽은 traffic/<환경>)이다
    const who = r.kind === 'traffic' ? r.app : project;
    const label = r.kind === 'traffic' && r.sub ? `traffic/${who}` : r.sub ? `${r.sub}/${who}` : who;
    g.instances.push({ label, status: effStatus(r.status), ms: r.ms, error: r.error, shots: r.shots ?? [] });
  }
  for (const g of groups.values()) {
    g.judge =
      g.kind === 'web-traffic'
        ? '랩 트래픽 로그에서 이 앱의 5xx, 404/405, 인증 오류(errcode 8192~8194)가 0건'
        : g.stage === 'pre'
          ? '화면 단언. 이 구간의 화면 글자와 스크린샷을 post 비교 기준으로 저장'
          : g.stage === 'down'
            ? '서버가 내려간 동안의 화면 단언. 저장된 로그인이 지워지지 않아야 한다'
            : '화면 단언 + pre 기준 글자, 스크린샷과 비교 + 브라우저가 받은 5xx, 404/405, 인증 오류 0건';
  }
  return [...groups.values()];
}

function flowStage(group, name) {
  if (/^pre_/.test(name)) return 'pre';
  if (/^down(_|$)/.test(name)) return 'down';
  if (/^post_/.test(name)) return 'post';
  return 'post';
}

function mobileScenarios(run) {
  const out = new Map();
  const cat = catalog();
  for (const platform of ['android', 'ios']) {
  const PNAME = { android: 'Android', ios: 'iOS' }[platform];
  const descOf = new Map(cat[platform].map((f) => [f.name, f]));
  // common/ 의 흐름(앱 띄우기, 로그아웃 등)은 다른 흐름의 준비 과정이다. 실패했을 때만 시나리오로 보인다.
  const helpers = new Set(walk(path.join(CUT, platform, 'maestro', 'common'), (p) => p.endsWith('.yaml')).map((p) => path.basename(p, '.yaml')));
  for (const r of run?.[platform] ?? []) {
    if (helpers.has(r.flow) && r.status === 'passed') continue;
    const isTraffic = r.group === 'traffic';
    const isCheck = r.group === 'checks';
    const flow = r.flow;
    const id = `${platform}:${r.stage}:${isCheck ? 'check:' + flow : flow}`;
    const f = descOf.get(r.flow);
    if (!out.has(id)) {
      out.set(id, {
        id,
        layer: 2,
        client: platform,
        stage: r.stage,
        kind: isTraffic ? `${platform}-traffic` : isCheck ? `${platform}-check` : `${platform}-flow`,
        title: isTraffic ? `${PNAME} 트래픽 판정 (${r.flow.replace('traffic/', '')})` : isCheck ? `스크립트 판정: ${r.flow}` : GUIDE.FLOW_TITLES[r.flow] ?? r.flow.replace(/_/g, ' '),
        name: r.flow,
        description: isTraffic
          ? '이 묶음 동안 앱이 랩에 보낸 요청 전체에서 5xx, 404/405, 인증 오류를 센다. 허용 목록(traffic-allowlist.tsv)에 있는 것만 뺀다.'
          : isCheck
            ? 'Maestro 흐름 밖에서 스크립트가 직접 본 것(메일, 화면 비교, 링크 등)'
            : f?.description ?? '',
        judge: isTraffic
          ? '랩 트래픽 로그'
          : isCheck
            ? `cutover/${platform}/scripts/run-cutover.sh 의 판정`
            : r.stage === 'down'
              ? 'Maestro 화면 단언 + 저장된 토큰이 그대로인지'
              : r.stage === 'pre'
                ? 'Maestro 화면 단언. 화면과 토큰을 post 비교 기준으로 저장'
                : 'Maestro 화면 단언 + 저장된 토큰 + 컷오버 전 스크린샷과 픽셀 비교',
        source: f ? `cutover/${platform}/maestro/${f.group}/${f.name}.yaml` : `cutover/${platform}/scripts/run-cutover.sh`,
        instances: [],
      });
    }
    out.get(id).instances.push({ label: r.group, status: effStatus(r.status), ms: r.ms, error: r.error, shots: r.shots ?? [] });
  }
  }
  // 이 실행에서 안 돈 흐름. 다른 플로가 runFlow 로만 부르는 하위 플로(snapshots.yaml 이 KIND=rich 일 때 부르는 snapshots_rich 등)는
  // 부모 플로 안에서 돌고 결과도 부모(JUnit)에 붙으므로 따로 test case 로 두지 않는다.
  for (const [platform, list] of [['android', cat.android], ['ios', cat.ios]]) {
    const ranFlows = new Set((run?.[platform] ?? []).map((r) => r.flow));
    const subs = subflowsOnly(platform);
    for (const f of list) {
      if (ranFlows.has(f.name) || subs.has(f.name)) continue;
      const stage = flowStage(f.group, f.name);
      const id = `${platform}:${stage}:${f.name}`;
      if (out.has(id)) continue;
      out.set(id, {
        id,
        layer: 2,
        client: platform,
        stage,
        kind: `${platform}-flow`,
        title: GUIDE.FLOW_TITLES[f.name] ?? f.name.replace(/_/g, ' '),
        name: f.name,
        description: f.description,
        judge: 'Maestro 화면 단언',
        source: `cutover/${platform}/maestro/${f.group}/${f.name}.yaml`,
        instances: [],
      });
    }
  }
  return [...out.values()];
}

/** 다른 플로가 runFlow 로 부르기만 하고 스크립트(cutover/<platform>/scripts)가 직접 돌리지 않는 플로 이름 */
function subflowsOnly(platform) {
  const base = path.join(CUT, platform, 'maestro');
  const scripts = walk(path.join(CUT, platform, 'scripts'), (p) => p.endsWith('.sh')).map((p) => read(p) ?? '').join('\n');
  const out = new Set();
  for (const f of walk(base, (p) => p.endsWith('.yaml'))) {
    for (const m of (read(f) ?? '').matchAll(/(?:runFlow:|file:)\s*["']?([^\s"']+\.yaml)/g)) {
      const name = path.basename(m[1], '.yaml');
      if (!m[1].includes('common/') && !scripts.includes(`${name}.yaml`)) out.add(name);
    }
  }
  return out;
}

/** 선택 실행으로 다시 돌릴 수 없는 2단계 test case 의 이유(run-all.sh ONLY 의 SKIP 과 같은 규칙). 돌릴 수 있으면 null */
function rerunBlock(id) {
  if (id === 'android:post:post_expect_logout') return '운영 덤프 전용(시드 랩에는 토큰을 옮기지 않는 사용자가 없다)';
  if (id.startsWith('android:freeze:')) return '단계적 컷오버 전용 구간';
  if (id.startsWith('ios:')) return '선택 실행은 웹·Android 만 한다(iOS 는 맥에서 전체 실행)';
  return /^(web|android):/.test(id) ? null : '2단계 test case 가 아니다';
}

/** 선택 실행 회차: 고르지 않은 2단계 test case 는 "고르지 않음"(집계와 판정에서 뺀다), 골랐지만 돌지 못한 것은 이유와 함께 건너뜀 */
function applyOnly(s, run) {
  if (s.layer !== 2 || !run?.only) return s;
  if (!run.only.includes(s.id)) {
    Object.assign(s, { status: 'unselected', result: 'unselected', 상태: null, 풀린상태: null, 중요도: null, 원인: null });
  } else if (run.onlySkipped?.[s.id] && !s.instances.length) {
    s.instances.push({ label: '선택 실행', status: 'skipped', error: run.onlySkipped[s.id], shots: [] });
    s.status = s.result = 'skipped';
  }
  return s;
}

function layer3Scenarios() {
  // client 마다 test case 하나. 결과는 그 client 의 가장 최근 시험이다.
  const latest = new Map();
  for (const x of exploreSessions()) if (!latest.has(x.r.client)) latest.set(x.r.client, x);
  if (!latest.size) latest.set('android', null);
  return [...latest].map(([client, x]) => {
    const r = x?.r;
    const shot = (a) => (a.shot ? [{ name: a.shot, url: fileUrl(path.join(x.dir, a.shot)) }].filter((v) => v.url) : []);
    const instances = r
      ? [
          ...(r.findings ?? []).filter((f) => !f.allowed).map((f) => ({ label: `트래픽 ${f.kind}`, status: 'failed', error: `${f.what} x${f.count}`, shots: [] })),
          ...(r.crashes ?? []).map((c) => ({ label: '크래시', status: 'failed', error: c, shots: [] })),
          ...(r.actions ?? []).map((a) => ({ label: a.did, status: 'observed', error: a.saw, shots: shot(a) })),
        ]
      : [];
    return {
      id: `l3:${client}`,
      layer: 3,
      client,
      stage: 'post',
      kind: 'explore',
      title: `${client === 'ios' ? 'iOS' : 'Android'} AI agent 자유 사용 시험 (컷오버 뒤 v2)`,
      description: r ? `${r.id} 시험, 앱 ${r.appVersion}, 사용자 ${r.persona}, ${r.minutes}분, 앱 요청 ${r.requests}건, 판정 밖 4xx ${(r.otherClientErrors ?? []).length}종류` : '',
      judge: '랩 트래픽 로그(시작 표시 이후)의 5xx, 404/405, 인증 오류와 logcat 크래시가 0건(cutover/explore/explore.sh finish)',
      source: r ? `cutover-state/explore/${r.id}/result.json` : 'cutover/explore/explore.sh',
      appVersion: r?.appVersion,
      persona: r?.persona,
      status: r?.status,
      instances,
    };
  });
}

function finalize(s) {
  if (!s.instances.length) {
    s.status ??= 'notrun';
  } else if (!s.status) {
    s.status = worst(s.instances.map((i) => i.status));
  }
  s.result = s.status;
  const note = NOTES[s.id] ?? {};
  // 중요도와 원인은 agent 가 조사할 때의 실패 내용에만 붙는다. 실패 내용이 바뀌거나 FAIL 이 아니면 비운다.
  const investigated = s.result === 'failed' && note.원인 && note.조사한실패내용 === failureSignature(s);
  s.중요도 = investigated ? note.중요도 ?? null : null;
  s.원인 = investigated ? note.원인 : null;
  s.상태 = null;
  s.풀린상태 = null;
  if (s.result === 'failed' && TRIAGE[note.상태]) {
    // 상태는 정할 때의 실패 내용에만 붙는다. 실패 내용이 바뀌면 상태를 풀어 다시 FAIL로 보인다.
    if (note.실패내용 === failureSignature(s)) {
      s.상태 = note.상태;
      s.status = TRIAGE[note.상태];
    } else s.풀린상태 = { 상태: note.상태, 회차: note.회차 ?? null, 실패내용: note.실패내용 ?? '' };
  }
  return s;
}

// ---------- Given / When / 기대결과 ----------
// 시나리오마다 손으로 적지 않고, 구간, 클라이언트, 페르소나, 테스트 이름과 주석, 판정 방식에서 만든다.
const PERSONA_NAMES = new Set(['rich', 'webrich', 'friend', 'newbie', 'unverified', 'multi', 'kakao', 'google', 'apple', 'facebook', 'admin']);
const SERVER_GIVEN = {
  pre: '랩 서버가 v1(지금 운영 중인 기존 서버)이다',
  down: '랩 서버가 내려가 있다(v1을 멈췄고 v2는 아직 안 떴다)',
  cutover: '랩 서버가 v1이고 시험용 사용자 데이터가 들어 있다',
  post: '컷오버를 마쳤다: v1 데이터를 실제 이관 코드로 v2에 옮기고 랩 서버를 v2로 바꿨다',
};
const WEB_PROJECT = {
  webclient: 'PC 브라우저(Chromium)',
  'ev-android': 'Android 앱 안의 강의평 웹뷰(앱이 넣는 쿠키를 흉내)',
  'ev-ios': 'iOS 앱 안의 강의평 웹뷰(앱이 넣는 쿠키를 흉내)',
  'tm-android': 'Android 앱 안의 테마 마켓 웹뷰(앱이 넣는 쿠키를 흉내)',
  'tm-ios': 'iOS 앱 안의 테마 마켓 웹뷰(앱이 넣는 쿠키를 흉내)',
};
const NO_ERRORS = '서버가 5xx, 404/405, 인증 오류(errcode 8192~8194)를 내지 않는다';

function androidConditions(label) {
  const seg = label.split('/');
  const out = [];
  const head = seg[0];
  if (['503', 'refused', 'reset'].includes(head)) out.push(`서버를 ${{ 503: '503 응답으로', refused: '연결 거부로', reset: '연결 끊김으로' }[head]} 내렸다`);
  if (head === 'baseline') out.push('v1에서 같은 동작을 먼저 해 보는 기준값 측정');
  if (head === 'fresh') out.push('앱을 새로 설치했다(저장된 로그인 없음)');
  if (['survival', 'features', 'shots', 'webviews'].includes(head)) out.push('pre에서 로그인해 둔 앱 데이터를 그대로 두었다');
  if (head === 'links') {
    const k = seg[1] ?? '';
    out.push(/push-v1/.test(k) ? 'v1 시절 형식으로 만든 푸시나 링크' : /push-v2/.test(k) ? 'v2가 새로 만든 푸시나 링크' : /push-fixed/.test(k) ? '고정 주소로 여는 푸시' : '컷오버 전에 발급한 링크');
  }
  if (head === 'reset-probe') out.push('이메일을 인증하지 않은 사용자');
  return out;
}

function splitTitle(title) {
  // "상황: 내용" 형태면 상황은 Given 으로, 내용은 "…다"로 끝나면 기대결과, 아니면 When 으로 본다
  const m = title.match(/^([^:]{1,40}):\s*(.+)$/);
  const situation = m ? m[1] : null;
  const rest = m ? m[2] : title;
  return /다$/.test(rest.trim()) ? { situation, expected: rest, when: null } : { situation, expected: null, when: rest };
}

function addGwt(s, run) {
  const given = [];
  const when = [];
  const expected = [];
  if (SERVER_GIVEN[s.stage]) given.push(`서버: ${SERVER_GIVEN[s.stage]}`);
  const personas = new Set();
  const conds = new Set();

  if (s.layer === 1) {
    if (s.kind === 'replay-client') {
      given.push(`앱: ${s.title.replace(/ 앱의 API 응답 비교$/, '')}의 앱별 API 목록(API ${s.endpoints?.length ?? 0}개)`);
      given.push('사용자: 모든 페르소나와 시드 사용자, 컷오버 전에 v1이 발급한 토큰');
      when.push(`API ${s.endpoints?.length ?? 0}개를 사용자마다 v1과 v2에 똑같이 보낸다`);
      expected.push('모든 응답이 이 앱의 디코더 규칙(필드, 타입, 필수 여부)을 만족한다', 'v2 응답이 v1 응답과 같다');
    } else if (s.kind === 'repro') {
      given.push('앱: 없음(테스트가 차이가 나는 조건을 직접 만든다)');
      const t = s.title.replace(/^재현:\s*/, '');
      const m = t.match(/^(.+?(?:하면|으면|면))\s+(.+)$/);
      const steps = GUIDE.REPRO_WHEN[s.reproOf];
      if (steps) when.push(...steps);
      else when.push(m ? m[1].replace(/하면$/, '한다').replace(/으면$/, '는다') : '차이가 나는 요청을 v2에 보낸다');
      expected.push(m ? m[2] : t, 'v2가 v1과 다르게 동작하면 이 기대결과가 깨져 FAIL이다. 고치면 PASS가 된다');
    } else {
      given.push('앱: 없음(테스트가 앱 대신 요청한다)');
      const [topic, ...rest] = s.title.split(' - ');
      const body = rest.length ? rest.join(' - ') : s.title;
      if (s.stage === 'pre') {
        when.push(body);
        expected.push('모든 사용자의 요청이 응답을 받고, v2와 비교할 기준 응답으로 저장된다');
      } else if (s.stage === 'down') {
        when.push(body);
        expected.push('앱이 시작할 때 보내는 요청마다 중단 방식(503 응답, 연결 거부, 연결 끊김)별 응답이 기록된다');
      } else if (s.stage === 'cutover') {
        when.push(body);
        expected.push('이관이 실패 없이 끝나고, 같은 주소에서 v2가 응답한다');
      } else {
        when.push(s.description || `${topic}: 해당 API를 v1과 v2에 똑같이 보낸다`);
        expected.push(body);
      }
    }
  } else if (s.layer === 3) {
    given.push(s.appVersion ? `앱: Android ${s.appVersion}, 사용자 ${s.persona}로 로그인` : '앱: Android, 사용자 rich로 로그인');
    when.push('AI agent가 정해진 순서 없이 앱을 쓴다. 한 일은 아래 실제결과에 있다');
    expected.push(`랩 트래픽 로그(시작 표시 이후)에서 ${NO_ERRORS}`, '앱이 죽지 않는다(logcat 크래시 0건)');
  } else if (s.kind === 'web-ui' || s.kind === 'web-traffic') {
    const app = GUIDE.CLIENTS.find((c) => c.id === s.client);
    given.push(`앱: ${app?.name ?? s.client} ${app?.versions ?? ''}, 서버 주소만 랩으로 바꿔 빌드`);
    for (const i of s.instances) {
      const env = WEB_PROJECT[String(i.label).split('/').at(-1)];
      if (env) conds.add(`환경: ${env}`);
    }
    if (s.kind === 'web-traffic') {
      when.push(`${s.stage} 구간의 웹 시험이 랩에 보낸 요청을 모두 모은다`);
      expected.push(`${NO_ERRORS}. 테스트가 일부러 낸 실패만 뺀다`);
    } else {
      const t = splitTitle(s.title);
      if (t.situation && t.situation !== '새 흐름') given.push(`상황: ${t.situation}`);
      else if (s.stage === 'post' || s.stage === 'down') given.push('상황: pre에서 같은 브라우저로 로그인하고 데이터를 만들어 두었다');
      if (/^새 흐름/.test(s.title)) given.push('상황: 새로 시작하는 흐름(기존 세션을 쓰지 않는다)');
      if (s.steps?.length) when.push(...s.steps);
      else if (t.when) when.push(t.when);
      else if (s.stage === 'down') when.push('서버가 내려간 동안 페이지를 열거나 새로고침한다');
      else if (/세션/.test(t.situation ?? '')) when.push('pre에서 쓰던 브라우저 세션 그대로 페이지를 연다(다시 로그인하지 않는다)');
      else when.push('페이지를 열어 화면을 확인한다');
      if (t.expected) expected.push(t.expected);
      else if (s.stage === 'post') expected.push('위 흐름이 오류 없이 끝까지 된다');
      if (s.stage === 'pre') expected.push('이 화면의 글자와 스크린샷을 post 비교 기준으로 저장한다');
      if (s.stage === 'down') expected.push('브라우저에 저장된 로그인이 지워지지 않는다');
      if (s.stage === 'post') expected.push(`브라우저가 받은 응답에서 ${NO_ERRORS}`);
    }
  } else {
    // Android, iOS
    const ver =
      s.client === 'android'
        ? `Android ${run?.appVersion ?? ''} 릴리스 빌드(서버 주소만 랩으로 바꿈), 에뮬레이터`
        : `iOS ${run?.iosVersion ?? '4.3.3'} 출시 태그 빌드(서버 주소만 랩으로 바꿈), 시뮬레이터(맥)`;
    given.push(`앱: ${ver}`);
    // 결과마다 시작 조건이 다를 수 있다(로그인해 둔 앱, 새로 설치한 앱). 조건이 같은 결과끼리 묶는다.
    const byCond = new Map();
    for (const i of s.instances) {
      const segs = String(i.label).split('/');
      const last = segs.at(-1);
      const isPersona = (x) => PERSONA_NAMES.has(x) || x.startsWith('dump-');
      const who = segs.find(isPersona) ?? last;
      if (isPersona(who)) personas.add(s.client === 'ios' ? `ios${who}` : who);
      const key = androidConditions(String(i.label))
        .map((c) => (s.stage === 'pre' && c.startsWith('pre에서') ? 'v1에서 이 사용자로 로그인해 둔 앱(로그인 흐름 다음)' : c))
        .join(', ');
      if (!byCond.has(key)) byCond.set(key, []);
      byCond.get(key).push(i.label);
    }
    if (byCond.size === 1) for (const c of [...byCond.keys()][0].split(', ').filter(Boolean)) conds.add(c);
    else for (const [k, labels] of byCond) if (k) conds.add(`${labels.join(', ')}: ${k}`);
    if (s.kind === 'android-traffic' || s.kind === 'ios-traffic') {
      when.push(`${s.title.match(/\((.+)\)/)?.[1] ?? s.stage} 묶음 동안 앱이 랩에 보낸 요청을 모두 모은다`);
      expected.push(`${NO_ERRORS}. 허용 목록(traffic-allowlist.tsv)에 있는 것만 뺀다`);
    } else if (s.kind === 'android-check' || s.kind === 'ios-check') {
      when.push(s.title.replace(/^스크립트 판정:\s*/, ''));
      expected.push('스크립트가 본 값(메일 도착, 화면, 링크)이 v1 때와 같다');
    } else {
      when.push(s.title);
      if (s.description) when.push(s.description);
      const fresh = [...conds].some((c) => c.includes('앱을 새로 설치'));
      const kept = [...conds].some((c) => c.includes('로그인해 둔 앱'));
      const link = [...conds].some((c) => /푸시|링크/.test(c)) || /^(notification_tap|push_tap|expect)$/.test(s.name ?? '');
      // 토큰과 스크린샷 비교는 생존 확인 흐름과 스냅샷 흐름에서만 한다
      const compares = /^(post_survival|post_resume|snapshots|snapshots_rich)$/.test(s.name ?? '');
      if (s.name === 'post_expect_logout') expected.push('v2가 저장된 토큰을 받지 않아 앱이 로그아웃하고 온보딩 화면이 나온다(이관 규칙상 이 사용자의 토큰은 옮기지 않는다)');
      else if (link) expected.push('링크가 가리키는 화면(v1 때와 같은 화면)으로 간다', '로그인 화면이나 빈 화면으로 가지 않는다');
      else if (s.stage === 'pre') expected.push('흐름에 적힌 화면이 모두 나타난다', ...(compares || /^pre_/.test(s.name ?? '') ? ['이 화면과 저장된 토큰을 post 비교 기준으로 남긴다'] : []));
      else if (s.stage === 'down') expected.push('앱이 죽지 않는다', '저장된 로그인이 지워지지 않는다');
      else if (fresh && kept) expected.push('로그인해 둔 앱: 로그인 화면 없이 흐름에 적힌 화면이 모두 나타난다', '새로 설치한 앱: 로그인부터 해서 흐름에 적힌 화면이 모두 나타난다');
      else if (fresh) expected.push('흐름에 적힌 화면이 모두 나타난다');
      else {
        expected.push('로그인 화면 없이 흐름에 적힌 화면이 모두 나타난다');
        if (compares) expected.push('저장된 토큰이 pre와 같다', '읽기 전용 화면이 pre 스크린샷과 픽셀 단위로 같다');
      }
      if (s.stage === 'post' && s.name !== 'post_expect_logout') expected.push(`이 구간 트래픽에서 ${NO_ERRORS}(트래픽 판정 시나리오에서 따로 본다)`);
    }
  }
  if (personas.size) given.push(`사용자: ${[...personas].join(', ')}`);
  for (const c of conds) given.push(c);
  s.given = given;
  s.when = when;
  s.expected = expected;
  return s;
}

// ---------- test case 메모(사람이 정하는 상태, agent 가 채우는 중요도와 원인) ----------
// test case 하나에 파일 하나(cutover-state/test-cases/<id>.json). 여러 사람이 다른 test case 를 고쳐도 git 에서 부딪히지 않는다.
// 파일 이름은 id 에서 경로에 못 쓰는 글자를 _ 로 바꾸고(바꿨으면 겹치지 않게 id 해시를 붙인다), 파일 이름 255바이트 제한 안으로 줄인 것이다. 진짜 id 는 파일 안의 "id".
const NOTES_DIR = path.join(STATE, 'test-cases');
function noteFile(id) {
  let name = id.replace(/[\/\\:*?"<>|\x00-\x1f]/g, '_').replace(/^\.+/, '_');
  if (name !== id || Buffer.byteLength(name) > 200) {
    while (Buffer.byteLength(name) > 180) name = name.slice(0, -1);
    name = `${name}-${crypto.createHash('sha1').update(id).digest('hex').slice(0, 8)}`;
  }
  return path.join(NOTES_DIR, name + '.json');
}
const TRIAGE = { 'KNOWN ISSUE': 'known', '이슈 아님': 'accepted' };
let NOTES = {};
/** 실패 내용: 실패한 결과마다 이름표와 오류 문구(ObjectId 는 <id>, 숫자는 #). 픽셀 수, 시간, 건수처럼 매번 바뀌는 값은 비교하지 않는다. */
function failureSignature(s) {
  return s.instances
    .filter((i) => i.status === 'failed')
    .map((i) => `${i.label}: ${String(i.error ?? '').replace(/\b[0-9a-f]{24}\b/g, '<id>').replace(/\d+/g, '#').replace(/\s+/g, ' ').trim()}`)
    .sort()
    .join('\n');
}
function loadNotes() {
  NOTES = {};
  for (const e of ls(NOTES_DIR)) {
    if (!e.isFile() || !e.name.endsWith('.json')) continue;
    const { id, ...note } = readJson(path.join(NOTES_DIR, e.name)) ?? {};
    if (id) NOTES[id] = note;
  }
}
function setTriage(id, value, runId) {
  const s = buildModel(runId).scenarios.find((x) => x.id === id);
  if (!s) throw new Error(`test case 없음: ${id}`);
  if (value && s.result !== 'failed') throw new Error('FAIL인 test case에만 상태를 정한다');
  loadNotes();
  const note = (NOTES[id] ??= {});
  delete note.상태;
  delete note.실패내용;
  delete note.회차;
  if (value) Object.assign(note, { 상태: value, 실패내용: failureSignature(s), 회차: s.layer === 2 ? runId ?? null : null });
  saveNote(id);
}

const SEVERITY = ['상', '중', '하'];
/** agent(.claude/skills/cutover-triage)가 조사한 중요도와 원인. 그때의 실패 내용을 같이 남겨, 실패 내용이 바뀌면 비어 보이게 한다. */
function setNote(id, { 중요도, 원인 }, runId) {
  const m = buildModel(runId);
  const s = m.scenarios.find((x) => x.id === id);
  if (!s) throw new Error(`test case 없음: ${id}`);
  if (s.result !== 'failed') throw new Error('FAIL인 test case에만 중요도와 원인을 적는다');
  if (!SEVERITY.includes(중요도)) throw new Error('중요도는 상, 중, 하 중 하나');
  if (typeof 원인 !== 'string' || !원인.trim()) throw new Error('원인이 비었다');
  loadNotes();
  Object.assign((NOTES[id] ??= {}), { 중요도, 원인: 원인.trim(), 조사한실패내용: failureSignature(s), 조사회차: s.layer === 2 ? m.run?.id ?? null : null });
  saveNote(id);
}
/** 그 test case 의 파일만 다시 쓴다. 남은 값이 없으면 파일을 지운다. */
function saveNote(id) {
  const file = noteFile(id);
  const note = NOTES[id];
  if (!note || !Object.keys(note).length) {
    delete NOTES[id];
    fs.rmSync(file, { force: true });
    return;
  }
  fs.mkdirSync(NOTES_DIR, { recursive: true });
  const tmp = file + '.tmp';
  fs.writeFileSync(tmp, JSON.stringify({ id, ...note }, null, 2) + '\n');
  fs.renameSync(tmp, file);
}

function buildModel(runId) {
  loadNotes();
  const l1 = layer1();
  const latest = l1.findings?.run;
  l1.findingsList = latest ? readJson(path.join(OUT, latest, 'findings.json')) ?? [] : [];
  const runs = listRuns();
  const id = runId && runs.some((r) => r.id === runId) ? runId : runs.find((r) => r.finished && r.steps.length >= 6)?.id ?? runs[0]?.id;
  const run = id ? runDetail(id) : null;
  const scenarios = [...layer1Scenarios(l1), ...webScenarios(run), ...mobileScenarios(run), ...layer3Scenarios()]
    .map(finalize)
    .map((x) => applyOnly(x, run))
    .map((x) => addGwt(x, run))
    .map((x) => (x.layer === 2 ? { ...x, rerunBlock: rerunBlock(x.id) } : x));
  return {
    guide: GUIDE,
    runs,
    run: run && { ...runHeader(run.id), migration: run.migration, summaryUrl: run.summaryUrl, logs: run.logs, gallery: run.gallery, iosGallery: run.iosGallery, reports: run.web.filter((r) => r.kind === 'report'), dumpPersonas: run.dumpPersonas, dumpProfileUrl: run.dumpProfileUrl },
    layer1: { ranAt: l1.suites[0].ranAt, reproRanAt: l1.suites[1].ranAt, replay: l1.findings && { run: l1.findings.run, total: l1.findings.total, report: l1.findings.report, downReport: l1.findings.downReport } },
    // 3단계 결과는 고른 2단계 회차와 상관없이 가장 최근 시험이다. 화면이 "따로 돈 결과"로 표시하게 시각을 같이 낸다.
    layer3: layer3Latest(),
    scenarios,
  };
}

// ---------- 시험 실행: 대시보드에서 cutover/run-all.sh 를 띄우고 멈춘다 ----------
// 한 번에 하나만 돈다(랩 포트가 고정이고 같은 사용자를 바꾼다). 대시보드가 띄운 실행은 <회차>/runner.json 에 pid 를 남겨
// 대시보드를 다시 띄워도 진행 여부를 알고 멈출 수 있다. 실행은 새 프로세스 그룹이라 대시보드를 꺼도 계속 돈다.
const RUN_ALL = path.join(CUT, 'run-all.sh');
const IS_MAC = os.platform() === 'darwin';
const ENV_IDS = ['web', 'android', 'ios'];
const ANDROID_VERSIONS = ['3.13.2', '3.13.3-rc.2'];

function pidAlive(pid) {
  if (!pid) return false;
  try {
    process.kill(pid, 0);
    return true;
  } catch (e) {
    return e.code === 'EPERM';
  }
}

/** runner.json 의 실행이 아직 도는가. 끝난 기록이 있으면 아니고, pid 가 살아 있어도 그 pid 가 run-all.sh 가 아니면(재사용된 pid) 아니다. */
function runAllAlive(info) {
  if (!info?.pid || info.exitCode != null || info.endedAt || !pidAlive(info.pid)) return false;
  try {
    // 대시보드가 띄운 그대로의 명령(bash <절대 경로>/run-all.sh)일 때만
    return execFileSync('ps', ['-o', 'command=', '-p', String(info.pid)], { encoding: 'utf8', timeout: 3000 }).trim() === `bash ${RUN_ALL}`;
  } catch {
    return false;
  }
}

function findCmd(cmd, extraDirs = []) {
  for (const d of [...extraDirs, ...(process.env.PATH ?? '').split(path.delimiter)]) {
    if (!d) continue;
    const p = path.join(d, cmd);
    try {
      fs.accessSync(p, fs.constants.X_OK);
      if (fs.statSync(p).isFile()) return p;
    } catch {}
  }
  return null;
}

/** KEY=VALUE 줄만 읽는다(스크립트의 load_config 와 같은 규칙: 환경 변수가 우선) */
function envFile(p) {
  const out = {};
  for (const line of (read(p) ?? '').split('\n')) {
    const m = line.match(/^\s*([A-Za-z_][A-Za-z0-9_]*)=(.*)$/);
    if (m) out[m[1]] = m[2].replace(/^"(.*)"$/, '$1');
  }
  return out;
}
const cfgVal = (cfg, key) => process.env[key] ?? cfg[key] ?? '';

/** 이 머신에서 각 환경을 돌릴 수 있는지. 실패 항목이 있으면 그 환경은 고를 수 없다. 10초 동안 기억한다. */
let envCache = { at: 0, value: null };
async function environments() {
  if (Date.now() - envCache.at < 10000 && envCache.value) return envCache.value;
  const item = (name, ok, hint = '') => ({ name, ok: !!ok, hint });
  const cmd = (c, hint, extra) => item(c, findCmd(c, extra), hint);
  const home = os.homedir();

  const common = [
    cmd('bash', '셸'),
    cmd('curl', '랩 제어'),
    cmd('jq', 'brew install jq / pacman -S jq'),
    cmd('python3', '결과 요약'),
    // 맥의 /usr/bin/java 는 JDK 가 없어도 있는 안내용 실행 파일이라 java_home 으로 본다
    IS_MAC
      ? item('java', (() => { try { execFileSync('/usr/libexec/java_home', [], { stdio: 'ignore', timeout: 3000 }); return true; } catch { return false; } })(), '랩(Gradle). JDK 를 설치한다(brew install --cask temurin)')
      : cmd('java', '랩(Gradle, JDK 25 툴체인은 Gradle 이 받는다)'),
    cmd('docker', '랩 컨테이너(Docker Desktop, OrbStack 등)'),
  ];

  const web = [cmd('fnm', '웹 앱별 Node 버전(brew install fnm)')];

  const andCfgFile = exists(path.join(CUT, 'android', 'config.env')) ? path.join(CUT, 'android', 'config.env') : path.join(CUT, 'android', 'config.example.env');
  const andCfg = envFile(andCfgFile);
  const sdk = cfgVal(andCfg, 'ANDROID_SDK') || process.env.ANDROID_HOME || (IS_MAC ? path.join(home, 'Library/Android/sdk') : path.join(home, 'Android/Sdk'));
  const apks = ls(path.join(CUT, 'android', '.build', 'apk')).filter((e) => e.name.endsWith('.apk')).map((e) => e.name);
  const cfgSrc = cfgVal(andCfg, 'APP_CONFIG_SRC');
  const jdk = cfgVal(andCfg, 'JAVA_HOME_ANDROID') || (exists(path.join(home, '.jdks/graalvm-jdk-21.0.7')) ? path.join(home, '.jdks/graalvm-jdk-21.0.7') : '') || process.env.JAVA_HOME || '';
  const macJdk = IS_MAC && (() => { try { execFileSync('/usr/libexec/java_home', ['-v', '17+'], { stdio: 'ignore', timeout: 3000 }); return true; } catch { return false; } })();
  const android = [
    item('adb', findCmd('adb', [path.join(sdk, 'platform-tools')]), `Android SDK platform-tools (${sdk})`),
    item('emulator', findCmd('emulator', [path.join(sdk, 'emulator')]), `Android SDK emulator (${sdk})`),
    cmd('maestro', 'curl -fsSL https://get.maestro.mobile.dev | bash', [path.join(home, '.maestro/bin'), path.join(home, '.maestro/maestro/bin')]),
    cmd('perl', 'Android 스크립트'),
    cmd('fnm', '강의평·테마 마켓 웹뷰 빌드'),
    item('JDK 17+', jdk || macJdk || (!IS_MAC && findCmd('java')), 'JAVA_HOME_ANDROID 또는 JAVA_HOME'),
    item(
      '앱 빌드 설정',
      apks.length || (cfgSrc && exists(path.join(cfgSrc, 'google-services.json'))),
      apks.length ? `빌드된 APK 재사용: ${apks.join(', ')}` : 'cutover/android/config.env 의 APP_CONFIG_SRC(snutt-android app/src/live: google-services.json, res/values/strings.xml)',
    ),
  ];

  let bash4 = false;
  const bashPath = findCmd('bash');
  if (bashPath) {
    const { stdout } = await sh(bashPath, ['-c', 'echo ${BASH_VERSINFO[0]}'], { encoding: 'utf8', timeout: 3000 });
    bash4 = Number(String(stdout ?? '').trim()) >= 4;
  }
  const iosBuilt = exists(path.join(CUT, 'ios', '.build', 'SNUTT.app'));
  const ios = [
    item('macOS', IS_MAC, '시뮬레이터는 맥에서만 돈다'),
    ...(IS_MAC
      ? [
          cmd('xcrun', 'Xcode 26.2 + iOS 26.2 시뮬레이터 런타임'),
          cmd('maestro', 'curl -fsSL https://get.maestro.mobile.dev | bash', [path.join(home, '.maestro/bin'), path.join(home, '.maestro/maestro/bin')]),
          cmd('caddy', 'brew install caddy'),
          cmd('magick', 'brew install imagemagick'),
          cmd('mise', 'brew install mise'),
          cmd('mint', 'brew install mint'),
          item('bash 4+', bash4, 'brew install bash 뒤 PATH 앞에 둔다(macOS 기본 bash 는 3.2)'),
          item('앱 빌드', true, iosBuilt ? '빌드된 SNUTT.app 재사용(태그·API 키가 같으면)' : '처음 실행 때 빌드한다(30분 이상)'),
        ]
      : []),
  ];

  const commonOk = common.every((c) => c.ok);
  const env = (id, label, desc, checks) => ({ id, label, desc, checks, ok: commonOk && checks.every((c) => c.ok) });
  const value = {
    platform: `${os.platform()} ${os.arch()}`,
    common,
    commonOk,
    envs: [
      env('web', '웹', 'PC 웹, 강의평 웹뷰, 테마 마켓 웹뷰를 브라우저(Playwright)로', web),
      env('android', 'Android', `출시 APK 를 에뮬레이터(${os.arch() === 'arm64' ? 'arm64-v8a' : 'x86_64'})에서 Maestro 로`, android),
      env('ios', 'iOS', '출시 태그 빌드를 시뮬레이터에서 Maestro 로(맥만, iOS 전용 사용자 iosrich 등)', ios),
    ],
    androidVersions: ANDROID_VERSIONS,
    dumpDefault: process.env.SNUTT_DUMP_DIR ?? latestDumpDir(),
  };
  envCache = { at: Date.now(), value };
  return value;
}

// prod-dump.sh 가 받는 위치(<UTC 시각> 디렉터리). 이름이 시각이라 사전순 마지막이 최신이다.
function latestDumpDir() {
  const base = path.join(os.homedir(), 'secure/snutt-prod-dump');
  const dirs = ls(base)
    .filter((e) => e.isDirectory())
    .map((e) => path.join(base, e.name))
    .filter((d) => ['snutt.archive.gz', 'snutt-ev.sql.gz'].every((f) => exists(path.join(d, f))))
    .sort();
  return dirs.at(-1) ?? '';
}

function tail(p, n) {
  return (read(p) ?? '').split('\n').filter(Boolean).slice(-n).map(stripAnsi);
}

async function runnerState() {
  await labStatus();
  const runs = listRuns();
  const active = runs.find((r) => r.running) ?? null;
  const last = active ?? runs.find((r) => r.byDashboard) ?? null;
  const dir = last && path.join(RUNS, last.id);
  return {
    ...(await environments()),
    active: active && { id: active.id, byDashboard: active.byDashboard, clients: active.clients, current: active.current, steps: active.steps, dump: active.dump },
    last: last && {
      id: last.id,
      running: last.running,
      finished: last.finished,
      clients: last.clients,
      dump: last.dump,
      exitCode: last.exitCode,
      infraErrors: last.infraErrors,
      runner: readJson(path.join(dir, 'runner.json')),
      log: tail(path.join(dir, 'run.log'), 30),
      console: tail(path.join(dir, 'console.log'), 15),
    },
  };
}

const pad = (n) => String(n).padStart(2, '0');
/** 회차 이름: <시각>-<머신>. 여러 사람의 회차가 cutover-state/run-all/ 에 모여도 겹치지 않고, 이름순이 시각순이다. run-all.sh 의 기본값과 같은 규칙. */
const MACHINE = (process.env.CUTOVER_MACHINE || os.hostname().split('.')[0]).toLowerCase().replace(/[^a-z0-9-]+/g, '-').replace(/^-+|-+$/g, '') || 'local';
const stamp = (d) => `${d.getFullYear()}${pad(d.getMonth() + 1)}${pad(d.getDate())}-${pad(d.getHours())}${pad(d.getMinutes())}${pad(d.getSeconds())}-${MACHINE}`;

async function startRun(body) {
  const clients = [...new Set(Array.isArray(body.clients) ? body.clients : [])];
  if (!clients.length) throw Object.assign(new Error('환경을 하나 이상 고른다'), { code: 400 });
  const bad = clients.filter((c) => !ENV_IDS.includes(c));
  if (bad.length) throw Object.assign(new Error(`모르는 환경: ${bad.join(', ')}`), { code: 400 });
  const androidVersion = body.androidVersion ?? ANDROID_VERSIONS[0];
  if (!ANDROID_VERSIONS.includes(androidVersion)) throw Object.assign(new Error(`Android 버전은 ${ANDROID_VERSIONS.join(', ')} 중 하나`), { code: 400 });
  // 운영 덤프 모드: 디렉터리에 덤프 두 파일이 있어야 한다. 웹·iOS 는 run-all.sh 가 SKIP 으로 남기므로 준비 검사에서 뺀다.
  const dumpDir = body.dump ? String(body.dumpDir ?? '').trim() : '';
  if (body.dump) {
    if (!dumpDir || !path.isAbsolute(dumpDir) || /\s/.test(dumpDir)) throw Object.assign(new Error('덤프 디렉터리는 공백 없는 절대 경로'), { code: 400 });
    const missing = ['snutt.archive.gz', 'snutt-ev.sql.gz'].filter((f) => !fs.statSync(path.join(dumpDir, f), { throwIfNoEntry: false })?.isFile());
    if (missing.length) throw Object.assign(new Error(`덤프 디렉터리에 ${missing.join(', ')} 가 없다`), { code: 400 });
  }
  envCache.at = 0;
  const envs = await environments();
  const blocked = envs.envs.filter((e) => clients.includes(e.id) && !e.ok && !(dumpDir && e.id !== 'android'));
  if (blocked.length) {
    const why = (e) => [...envs.common, ...e.checks].filter((c) => !c.ok).map((c) => c.name).join(', ');
    throw Object.assign(new Error(`이 머신에서 돌릴 수 없다: ${blocked.map((e) => `${e.label}(${why(e)} 없음)`).join('; ')}`), { code: 400 });
  }
  // 선택 실행: 고른 2단계 test case id(run-all.sh ONLY_FILE). 고른 것의 클라이언트가 clients 에 있어야 돈다(없으면 run-all.sh 가 SKIP)
  let only = null;
  if (body.only != null) {
    if (!Array.isArray(body.only) || !body.only.length || body.only.length > 500) throw Object.assign(new Error('only 는 test case id 1~500개'), { code: 400 });
    only = [...new Set(body.only.map(String))];
    const bad = only.filter((x) => !x || x.length > 500 || /[\r\n\t]/.test(x) || !/^(web|android|ios):/.test(x));
    if (bad.length) throw Object.assign(new Error(`2단계 test case id 가 아니다: ${bad.slice(0, 3).join(', ')}`), { code: 400 });
    if (dumpDir) throw Object.assign(new Error('선택 실행은 시드 랩에서만 돈다'), { code: 400 });
  }
  await labStatus();
  const busy = listRuns().find((r) => r.running);
  if (busy) throw Object.assign(new Error(`이미 도는 시험이 있다: ${busy.id}`), { code: 409 });
  await assertIdle();

  let d = new Date();
  while (exists(path.join(RUNS, stamp(d)))) d = new Date(d.getTime() + 1000);
  const id = stamp(d);
  const dir = path.join(RUNS, id);
  fs.mkdirSync(dir, { recursive: true });
  // 고른 목록은 파일로 넘긴다(웹 테스트 이름에 쉼표가 있다). run-all.sh 가 회차의 only.txt 로 다시 남긴다
  const onlyFile = only && path.join(dir, 'only-request.txt');
  if (onlyFile) fs.writeFileSync(onlyFile, only.join('\n') + '\n');
  const fd = fs.openSync(path.join(dir, 'console.log'), 'a');
  // order 대로가 아니라 run-all.sh 가 정한 순서로 돈다(같은 사용자를 동시에 바꾸지 않게)
  const ordered = ENV_IDS.filter((c) => clients.includes(c));
  const child = spawn('bash', [RUN_ALL], {
    cwd: ROOT,
    detached: true,
    stdio: ['ignore', fd, fd],
    // 대시보드가 maestro 를 찾은 곳을 run-all.sh 와 그 아래 스크립트도 보게 한다
    env: { ...process.env, PATH: [path.join(os.homedir(), '.maestro/bin'), path.join(os.homedir(), '.maestro/maestro/bin'), process.env.PATH].join(path.delimiter), CLIENTS: ordered.join(' '), ANDROID_VERSION: androidVersion, KEEP_RUNNING: body.keepRunning ? '1' : '0', RUN_TS: id, LAB_CONTROL_URL: LAB, DUMP_DIR: dumpDir, ONLY: '', ONLY_FILE: onlyFile ?? '' },
  });
  fs.closeSync(fd);
  const runnerFile = path.join(dir, 'runner.json');
  // 덤프 경로는 남기지 않는다(회차 디렉터리를 남에게 보여 줄 때 경로가 따라가지 않게). 덤프 모드였다는 것만.
  const info = { pid: child.pid, clients: ordered, androidVersion, keepRunning: !!body.keepRunning, dump: !!dumpDir, ...(only ? { only } : {}), startedAt: new Date().toISOString(), commit: gitHead(), exitCode: null };
  fs.writeFileSync(runnerFile, JSON.stringify(info, null, 2) + '\n');
  child.on('exit', (code, signal) => {
    const cur = readJson(runnerFile) ?? info;
    fs.writeFileSync(runnerFile, JSON.stringify({ ...cur, exitCode: code, signal, endedAt: new Date().toISOString() }, null, 2) + '\n');
  });
  child.on('error', (e) => fs.appendFileSync(path.join(dir, 'console.log'), `run-all.sh 를 띄우지 못했다: ${e.message}\n`));
  return { id, pid: child.pid, clients: ordered, dump: !!dumpDir, only };
}

function stopRun(id) {
  const dir = path.join(RUNS, path.basename(String(id ?? '')));
  const runnerFile = path.join(dir, 'runner.json');
  const info = readJson(runnerFile);
  if (!info) throw Object.assign(new Error('대시보드가 띄운 실행이 아니다. 터미널에서 띄운 실행은 그 터미널에서 Ctrl+C 로 멈춘다'), { code: 400 });
  if (!runAllAlive(info)) throw Object.assign(new Error('이미 끝났다'), { code: 409 });
  // 프로세스 그룹 전체(run-all.sh, 빌드, Playwright, Maestro, 에뮬레이터)에 보낸다. run-all.sh 는 정리(cleanup) 뒤 끝난다.
  // 랩은 따로 세션을 잡아 이 신호를 받지 않고, run-all.sh 의 cleanup 이 KEEP_RUNNING 이 아니면 내린다.
  process.kill(-info.pid, 'SIGTERM');
  fs.writeFileSync(runnerFile, JSON.stringify({ ...info, stopRequestedAt: new Date().toISOString() }, null, 2) + '\n');
  setTimeout(() => {
    if (pidAlive(info.pid)) {
      try {
        process.kill(-info.pid, 'SIGKILL');
      } catch {}
    }
  }, 180000).unref();
  return { ok: true };
}

// ---------- 단계별 실행: 1단계(./gradlew cutoverTest), 3단계(claude -p /cutover-explore). 2단계는 위 startRun(run-all.sh) ----------
// 셋은 한 번에 하나만 돈다. 1단계는 포트(18180)가 따로지만 docker 의 v1 컨테이너와 CPU 를 같이 쓰고, 3단계는 2단계가 남긴 랩과 에뮬레이터를 쓴다.
// 대시보드가 띄운 실행은 cutover-state/stage<N>-runs/<시각>-<머신>/ 에 runner.json(pid, 시작 커밋, 종료 코드)과 console.log 를 남긴다.
// 명령을 bash -c 로 감싸 종료 코드를 exit-code 파일에도 쓴다. 대시보드가 그사이 꺼져도 종료 코드가 남고, 다시 띄우면 pid 로 이어서 본다.
const STAGE_RUNS = { 1: path.join(STATE, 'stage1-runs'), 3: path.join(STATE, 'stage3-runs') };
const EXPLORE_SH = path.join(CUT, 'explore', 'explore.sh');
const EXPLORE_CURRENT = path.join(EXPLORE, 'current');
const STAGE1_TASKS = [':parity:cutoverTest', ':parity:cutoverKnownFailureTest'];
const claudeBin = () => process.env.CLAUDE_BIN || findCmd('claude', [path.join(os.homedir(), '.local/bin')]);

function gitHead() {
  try {
    return execFileSync('git', ['rev-parse', '--short', 'HEAD'], { cwd: ROOT, encoding: 'utf8', timeout: 3000 }).trim() || null;
  } catch {
    return null;
  }
}

/** 이 머신의 프로세스 목록(pid, 명령줄). 터미널에서 띄운 실행을 찾는 데 쓴다. 2초 동안 기억한다. */
let psCache = { at: 0, value: [] };
function processes() {
  if (Date.now() - psCache.at < 2000) return psCache.value;
  let out = '';
  try {
    out = execFileSync('ps', ['-eo', 'pid=,args='], { encoding: 'utf8', timeout: 3000, maxBuffer: 16 << 20 });
  } catch {}
  const value = out
    .split('\n')
    .map((l) => l.trim().match(/^(\d+)\s+(.*)$/))
    .filter(Boolean)
    .map((m) => ({ pid: Number(m[1]), args: m[2] }))
    .filter((p) => p.pid !== process.pid);
  psCache = { at: Date.now(), value };
  return value;
}
function argsOf(pid) {
  try {
    return execFileSync('ps', ['-o', 'args=', '-p', String(pid)], { encoding: 'utf8', timeout: 3000 }).trim();
  } catch {
    return '';
  }
}

/** 대시보드가 띄운 N단계 실행 하나. 명령줄에 실행 디렉터리가 들어 있을 때만 살아 있다고 본다(재사용된 pid 를 거른다). */
function stageRun(n, id) {
  const dir = path.join(STAGE_RUNS[n], id);
  const info = readJson(path.join(dir, 'runner.json'));
  if (!info) return null;
  const code = read(path.join(dir, 'exit-code'))?.trim();
  const exitCode = info.exitCode ?? (code ? Number(code) : null);
  const running = exitCode == null && !info.endedAt && pidAlive(info.pid) && argsOf(info.pid).includes(dir);
  return { id, ...info, exitCode, running, startedAt: Date.parse(info.startedAt) || idTime(id), endedAt: (info.endedAt && Date.parse(info.endedAt)) || null };
}
function stageRuns(n) {
  return ls(STAGE_RUNS[n])
    .filter((e) => e.isDirectory())
    .map((e) => e.name)
    .sort()
    .reverse()
    .map((id) => stageRun(n, id))
    .filter(Boolean);
}

/** 열린 3단계 기록(explore.sh start 뒤 finish·abort 전). 정한 시간 + 20분이 지났으면 끝내지 못하고 남은 기록(stale)이다. */
function exploreOpen() {
  const dir = read(EXPLORE_CURRENT)?.trim();
  if (!dir) return null;
  const s = readJson(path.join(dir, 'session.json')) ?? {};
  const startedAt = s.startedEpoch ? s.startedEpoch * 1000 : mtime(EXPLORE_CURRENT);
  return { id: path.basename(dir), startedAt, minutes: s.minutes ?? null, persona: s.persona ?? null, stale: Date.now() - startedAt > ((s.minutes ?? 25) + 20) * 60000 };
}

// 터미널에서 띄운 실행의 명령줄. 실행 파일 자리만 본다(그 글자를 인자로 가진 셸, grep 등은 거른다).
const EXTERNAL = {
  1: (a) => /^\S*java\s.*(GradleWrapperMain|gradle-wrapper\.jar|org\.gradle\.launcher\.GradleMain).*\bcutover(KnownFailure)?Test\b/.test(a),
  2: (a) => /^(\S*\/)?bash\s+(\S*\/)?run-all\.sh(\s|$)/.test(a),
  3: (a) => /^(\S*\/)?(claude|node)\s/.test(a) && /\bclaude\b/.test(a) && /cutover-explore/.test(a),
};
/** 지금 도는 단계들. 대시보드가 띄운 것을 먼저 보고, 없으면 터미널에서 띄운 것(명령줄, run-all 회차 로그, 열린 3단계 기록)을 찾는다. */
async function stagesBusy() {
  await labStatus();
  const out = [];
  const ps = processes();
  const short = (a) => a.replace(/\s+/g, ' ').slice(0, 160);
  const s1 = stageRuns(1).find((r) => r.running);
  const s1ext = ps.find((p) => EXTERNAL[1](p.args));
  if (s1) out.push({ stage: 1, byDashboard: true, id: s1.id, since: s1.startedAt });
  else if (s1ext) out.push({ stage: 1, byDashboard: false, pid: s1ext.pid, what: short(s1ext.args) });
  const s2 = listRuns().find((r) => r.running);
  const s2ext = ps.find((p) => EXTERNAL[2](p.args));
  if (s2) out.push({ stage: 2, byDashboard: s2.byDashboard, id: s2.id, since: s2.startedAt });
  else if (s2ext) out.push({ stage: 2, byDashboard: false, pid: s2ext.pid, what: short(s2ext.args) });
  const s3 = stageRuns(3).find((r) => r.running);
  const s3ext = ps.find((p) => EXTERNAL[3](p.args));
  const open = exploreOpen();
  if (s3) out.push({ stage: 3, byDashboard: true, id: s3.id, since: s3.startedAt });
  else if (s3ext) out.push({ stage: 3, byDashboard: false, pid: s3ext.pid, what: short(s3ext.args) });
  else if (open && !open.stale) out.push({ stage: 3, byDashboard: false, id: open.id, since: open.startedAt, what: `열린 3단계 기록 cutover-state/explore/${open.id}(explore.sh start 뒤 finish 전)` });
  return out;
}
async function assertIdle() {
  const busy = await stagesBusy();
  if (busy.length) throw Object.assign(new Error(`${busy.map((b) => `${b.stage}단계`).join(', ')}가 돌고 있다. 끝난 뒤 시작한다`), { code: 409 });
}

/** N단계 명령을 새 프로세스 그룹으로 띄운다. 출력은 console.log, 종료 코드는 exit-code 와 runner.json. */
function spawnStage(n, cmd, extra) {
  const base = STAGE_RUNS[n];
  let d = new Date();
  while (exists(path.join(base, stamp(d)))) d = new Date(d.getTime() + 1000);
  const id = stamp(d);
  const dir = path.join(base, id);
  fs.mkdirSync(dir, { recursive: true });
  const fd = fs.openSync(path.join(dir, 'console.log'), 'a');
  const child = spawn('bash', ['-c', '"$@"; code=$?; echo "$code" > "$0/exit-code"; exit "$code"', dir, ...cmd], {
    cwd: ROOT,
    detached: true,
    stdio: ['ignore', fd, fd],
    env: { ...process.env, PATH: [path.join(os.homedir(), '.local/bin'), path.join(os.homedir(), '.maestro/bin'), process.env.PATH].join(path.delimiter), LAB_CONTROL_URL: LAB },
  });
  fs.closeSync(fd);
  const runnerFile = path.join(dir, 'runner.json');
  const info = { stage: n, pid: child.pid, cmd: cmd.map((a) => (path.isAbsolute(a) && a.startsWith(ROOT + path.sep) ? path.relative(ROOT, a) : a)), ...extra, startedAt: new Date().toISOString(), commit: gitHead(), exitCode: null };
  fs.writeFileSync(runnerFile, JSON.stringify(info, null, 2) + '\n');
  child.on('exit', (code, signal) => {
    const cur = readJson(runnerFile) ?? info;
    fs.writeFileSync(runnerFile, JSON.stringify({ ...cur, exitCode: code, signal, endedAt: new Date().toISOString() }, null, 2) + '\n');
  });
  child.on('error', (e) => fs.appendFileSync(path.join(dir, 'console.log'), `${n}단계를 띄우지 못했다: ${e.message}\n`));
  return { stage: n, id, pid: child.pid };
}

async function startStage1(body) {
  envCache.at = 0;
  const envs = await environments();
  const miss = envs.common.filter((c) => ['java', 'docker'].includes(c.name) && !c.ok);
  if (miss.length) throw Object.assign(new Error(`이 머신에서 돌릴 수 없다: ${miss.map((c) => c.name).join(', ')} 없음`), { code: 400 });
  await assertIdle();
  // 재현 테스트(cutoverKnownFailureTest)는 차이가 남아 있으면 실패하는 테스트라 종료 코드가 0이 아닐 수 있다. --continue 로 둘 다 끝까지 돈다.
  const tasks = body.repro === false ? STAGE1_TASKS.slice(0, 1) : STAGE1_TASKS;
  return spawnStage(1, [path.join(ROOT, 'gradlew'), ...tasks, '--continue'], { tasks });
}

/** 3단계 전제: claude CLI, 랩 phase v2, cutover/android/config.env 의 에뮬레이터, 그 에뮬레이터의 앱. 5초 동안 기억한다. */
let s3Cache = { at: 0, value: null };
async function stage3Ready(fresh = false) {
  if (!fresh && Date.now() - s3Cache.at < 5000 && s3Cache.value) return s3Cache.value;
  const lab = await labStatus();
  const andCfgFile = exists(path.join(CUT, 'android', 'config.env')) ? path.join(CUT, 'android', 'config.env') : path.join(CUT, 'android', 'config.example.env');
  const cfg = envFile(andCfgFile);
  const serial = `emulator-${cfgVal(cfg, 'EMU_PORT') || 5584}`;
  const appId = cfgVal(cfg, 'APP_ID') || 'com.wafflestudio.snutt2.live';
  const state = await sh(ADB, ['-s', serial, 'get-state'], { encoding: 'utf8', timeout: 3000 });
  const device = !state.err && String(state.stdout ?? '').trim() === 'device';
  let appVersion = null;
  if (device) {
    const d = await sh(ADB, ['-s', serial, 'shell', 'dumpsys', 'package', appId], { encoding: 'utf8', timeout: 5000 });
    appVersion = String(d.stdout ?? '').match(/versionName=(\S+)/)?.[1] ?? null;
  }
  const claude = claudeBin();
  const open = exploreOpen();
  const item = (name, ok, hint) => ({ name, ok: !!ok, hint });
  const checks = [
    item('claude CLI', claude, claude ?? '~/.local/bin/claude 가 없다'),
    item('랩이 v2', lab?.phase === 'v2', !lab ? `랩이 꺼져 있다(${LAB})` : lab.phase === 'v2' ? 'phase v2' : `지금 phase ${lab.phase}. 2단계를 "끝나도 랩과 에뮬레이터를 둔다"로 끝까지 돌리면 v2로 남는다`),
    item('에뮬레이터', device, `${serial}${device ? '' : '. cutover/android/scripts/emu.sh boot'}`),
    item('앱 설치', appVersion, appVersion ? `${appId} ${appVersion}` : `${serial}에 ${appId} 가 없다`),
    item('열린 3단계 기록 없음', !open, open ? `cutover-state/explore/${open.id}${open.stale ? '(끝내지 못하고 남은 기록, 접기로 정리한다)' : '(진행 중)'}` : ''),
  ];
  s3Cache = { at: Date.now(), value: { ok: checks.every((c) => c.ok), checks, serial, appId, appVersion, phase: lab?.phase ?? null } };
  return s3Cache.value;
}

async function startStage3(body) {
  const persona = String(body.persona ?? 'rich').trim();
  if (!/^[a-z][a-z0-9-]{0,40}$/.test(persona)) throw Object.assign(new Error('사용자는 페르소나 이름(영문 소문자, 숫자, -)'), { code: 400 });
  const minutes = Number(body.minutes ?? 25);
  if (!Number.isInteger(minutes) || minutes < 1 || minutes > 120) throw Object.assign(new Error('시간은 1~120분'), { code: 400 });
  const ready = await stage3Ready(true);
  if (!ready.ok) throw Object.assign(new Error(`3단계 전제가 맞지 않다: ${ready.checks.filter((c) => !c.ok).map((c) => `${c.name}(${c.hint})`).join('; ')}`), { code: 400 });
  await assertIdle();
  // 권한 프롬프트에 답할 사람이 없으므로 권한 검사를 끈다. skill 이 explore.sh 와 adb 만 쓰고 랩 단계를 바꾸지 않는다(.claude/skills/cutover-explore).
  const prompt = `/cutover-explore 사용자 ${persona}, ${minutes}분`;
  return spawnStage(3, [claudeBin(), '-p', prompt, '--dangerously-skip-permissions', '--output-format', 'stream-json', '--verbose'], { persona, minutes });
}

function stopStage(n) {
  const run = stageRuns(n).find((r) => r.running);
  if (!run) {
    // 대시보드가 띄운 3단계가 없어도 끝내지 못하고 남은 기록은 접을 수 있다(explore.sh abort)
    if (n === 3 && exploreOpen() && !processes().some((p) => EXTERNAL[3](p.args))) {
      execFile('bash', [EXPLORE_SH, 'abort'], { cwd: ROOT, timeout: 30000 }, () => {});
      return { ok: true, aborted: true };
    }
    throw Object.assign(new Error(`대시보드가 띄운 ${n}단계 실행이 돌고 있지 않다. 터미널에서 띄운 실행은 그 터미널에서 Ctrl+C 로 멈춘다`), { code: 409 });
  }
  const dir = path.join(STAGE_RUNS[n], run.id);
  const runnerFile = path.join(dir, 'runner.json');
  process.kill(-run.pid, 'SIGTERM');
  fs.writeFileSync(runnerFile, JSON.stringify({ ...readJson(runnerFile), stopRequestedAt: new Date().toISOString() }, null, 2) + '\n');
  if (n === 3) {
    // agent 가 멈춘 뒤 판정하지 않고 기록을 접는다. result.json 은 invalid 로 남는다.
    setTimeout(() => {
      if (!exists(EXPLORE_CURRENT)) return;
      execFile('bash', [EXPLORE_SH, 'abort'], { cwd: ROOT, timeout: 30000 }, (err, stdout, stderr) =>
        fs.appendFileSync(path.join(dir, 'console.log'), `\n[대시보드] explore.sh abort${err ? ` 실패: ${err.message}` : ''}\n${stdout ?? ''}${stderr ?? ''}`),
      );
    }, 3000).unref();
  }
  setTimeout(() => {
    if (pidAlive(run.pid)) {
      try {
        process.kill(-run.pid, 'SIGKILL');
      } catch {}
    }
  }, 60000).unref();
  return { ok: true };
}

/** 파일 끝 n 바이트만 읽는다(3단계 출력은 길다) */
function readEnd(p, bytes = 256 << 10) {
  if (!exists(p)) return '';
  const size = fs.statSync(p).size;
  const fd = fs.openSync(p, 'r');
  try {
    const buf = Buffer.alloc(Math.min(size, bytes));
    fs.readSync(fd, buf, 0, buf.length, size - buf.length);
    return buf.toString('utf8');
  } finally {
    fs.closeSync(fd);
  }
}
/** claude -p --output-format stream-json 출력에서 agent 가 한 말과 부른 도구만 줄로 */
function claudeTail(p, n) {
  const out = [];
  for (const line of readEnd(p).split('\n').filter(Boolean)) {
    let j;
    try {
      j = JSON.parse(line);
    } catch {
      out.push(stripAnsi(line));
      continue;
    }
    if (j.type === 'assistant') {
      for (const c of j.message?.content ?? []) {
        if (c.type === 'text' && c.text.trim()) out.push(c.text.trim().replace(/\s+/g, ' ').slice(0, 300));
        if (c.type === 'tool_use') out.push(`> ${c.name} ${String(c.input?.command ?? c.input?.file_path ?? c.input?.skill ?? '').replace(/\s+/g, ' ').slice(0, 200)}`);
      }
    } else if (j.type === 'result') out.push(`[끝] ${j.subtype ?? ''} ${String(j.result ?? '').replace(/\s+/g, ' ').slice(0, 400)}`);
  }
  return out.slice(-n);
}

// 테스트가 낸 결과 그대로(사람이 정한 상태와 상관없이) 센다
const countBy = (list) => ({ pass: list.filter((s) => (s.result ?? s.status) === 'passed').length, fail: list.filter((s) => (s.result ?? s.status) === 'failed').length, total: list.length });
/** 그 시각을 덮는 대시보드 실행의 시작 커밋. 터미널에서 돈 결과면 null(모름) */
function commitAt(n, at) {
  if (!at) return null;
  const r = stageRuns(n).find((x) => x.startedAt <= at && at <= (x.endedAt ?? Date.now()) + 5 * 60000);
  return r?.commit ?? null;
}
function layer3Latest() {
  const x = exploreSessions()[0];
  return x ? { id: x.r.id, at: x.r.startedEpoch ? x.r.startedEpoch * 1000 : idTime(x.r.id), status: x.r.status } : null;
}

// 2단계 마지막 회차의 test case PASS/FAIL 수. 회차가 끝났으면 바뀌지 않으므로 기억한다.
let s2Cache = { key: null, value: null };
function stage2Result() {
  const r = listRuns()[0];
  if (!r) return null;
  const key = `${r.id}:${r.finished}`;
  if (s2Cache.key !== key || r.running) {
    loadNotes();
    const run = runDetail(r.id);
    s2Cache = { key, value: countBy([...webScenarios(run), ...mobileScenarios(run)].map(finalize).map((x) => applyOnly(x, run)).filter((s) => !['notrun', 'unselected'].includes(s.status))) };
  }
  return { id: r.id, at: r.startedAt, running: r.running, finished: r.finished, failures: r.failures, infraErrors: r.infraErrors, clients: r.clients, commit: r.commit, only: r.only?.length ?? null, ...s2Cache.value };
}

async function stagesState() {
  const busy = await stagesBusy();
  const l1 = layer1();
  l1.findingsList = l1.findings ? readJson(path.join(OUT, l1.findings.run, 'findings.json')) ?? [] : [];
  const l1s = layer1Scenarios(l1);
  const s1runs = stageRuns(1);
  const s3runs = stageRuns(3);
  const s1last = s1runs[0] ?? null;
  const s3last = s3runs[0] ?? null;
  const ex = exploreSessions()[0];
  const exAt = ex && (ex.r.startedEpoch ? ex.r.startedEpoch * 1000 : idTime(ex.r.id));
  const ranAt = l1.suites[0].ranAt;
  return {
    now: Date.now(),
    busy,
    s1: {
      cmd: `./gradlew ${STAGE1_TASKS.join(' ')} --continue`,
      active: s1runs.find((r) => r.running) ?? null,
      last: s1last,
      log: s1last ? tail(path.join(STAGE_RUNS[1], s1last.id, 'console.log'), 30) : [],
      result: ranAt || l1.suites[1].ranAt
        ? { at: ranAt, reproAt: l1.suites[1].ranAt, replay: l1.findings?.run ?? null, commit: commitAt(1, ranAt), ...countBy(l1s), repro: countBy(l1s.filter((s) => s.kind === 'repro')) }
        : null,
    },
    s2: { result: stage2Result() },
    s3: {
      active: s3runs.find((r) => r.running) ?? null,
      last: s3last,
      log: s3last ? claudeTail(path.join(STAGE_RUNS[3], s3last.id, 'console.log'), 30) : [],
      open: exploreOpen(),
      ready: await stage3Ready(),
      result: ex
        ? {
            id: ex.r.id,
            at: exAt,
            status: ex.r.status,
            persona: ex.r.persona,
            minutes: ex.r.minutes,
            appVersion: ex.r.appVersion,
            findings: (ex.r.findings ?? []).filter((f) => !f.allowed).length,
            crashes: (ex.r.crashes ?? []).length,
            actions: (ex.r.actions ?? []).length,
            commit: commitAt(3, exAt),
          }
        : null,
    },
  };
}

/** 실행을 바꾸는 요청은 이 머신에서만, 그리고 다른 사이트가 보낼 수 없는 헤더가 있을 때만 받는다(CSRF). */
// Host 도 본다: DNS 리바인딩으로 다른 사이트가 127.0.0.1 을 같은 출처처럼 부르면 Host 가 그 사이트 이름이 된다.
function runControlAllowed(req) {
  if (req.headers['x-dashboard'] !== 'run') return false;
  if (process.env.DASHBOARD_ALLOW_REMOTE_RUN === '1') return true;
  const local = ['127.0.0.1', '::1', '::ffff:127.0.0.1'].includes(req.socket.remoteAddress);
  const host = String(req.headers.host ?? '').toLowerCase();
  const okHost = [`localhost:${PORT}`, `127.0.0.1:${PORT}`, `[::1]:${PORT}`].includes(host);
  const origin = req.headers.origin;
  const okOrigin = !origin || origin === `http://${host}`;
  return local && okHost && okOrigin;
}
async function readBody(req) {
  let body = '';
  for await (const chunk of req) body += chunk;
  return JSON.parse(body || '{}');
}

// ---------- HTTP ----------
const MIME = { '.html': 'text/html; charset=utf-8', '.js': 'text/javascript', '.css': 'text/css', '.json': 'application/json; charset=utf-8', '.png': 'image/png', '.jpg': 'image/jpeg', '.jpeg': 'image/jpeg', '.webm': 'video/webm', '.zip': 'application/zip', '.md': 'text/plain; charset=utf-8', '.log': 'text/plain; charset=utf-8', '.txt': 'text/plain; charset=utf-8', '.tsv': 'text/plain; charset=utf-8', '.jsonl': 'text/plain; charset=utf-8', '.xml': 'text/plain; charset=utf-8', '.svg': 'image/svg+xml' };
function send(res, code, body, type = 'application/json; charset=utf-8') {
  res.writeHead(code, { 'content-type': type, 'cache-control': 'no-store' });
  res.end(typeof body === 'string' || Buffer.isBuffer(body) ? body : JSON.stringify(body));
}
function sendFile(res, abs) {
  const real = fs.existsSync(abs) ? fs.realpathSync(abs) : null;
  const inside = (dir) => real.startsWith(dir + path.sep) || (exists(dir) && real.startsWith(fs.realpathSync(dir) + path.sep));
  if (!real || !(inside(CUT) || inside(STATE)) || !fs.statSync(real).isFile()) return send(res, 404, { error: 'not found' });
  res.writeHead(200, { 'content-type': MIME[path.extname(real).toLowerCase()] ?? 'application/octet-stream', 'cache-control': 'no-store' });
  fs.createReadStream(real).pipe(res);
}

const server = http.createServer(async (req, res) => {
  const url = new URL(req.url, 'http://x');
  const p = decodeURIComponent(url.pathname);
  try {
    if (p === '/' || p === '/index.html') return sendFile(res, path.join(HERE, 'index.html'));
    if (p === '/api/live') return send(res, 200, await live());
    if (p === '/api/runs') {
      await labStatus();
      return send(res, 200, listRuns());
    }
    if (p.startsWith('/api/runs/')) {
      await labStatus();
      const d = runDetail(p.slice('/api/runs/'.length));
      return d ? send(res, 200, d) : send(res, 404, { error: 'no run' });
    }
    if (p === '/api/model') {
      await labStatus();
      return send(res, 200, buildModel(url.searchParams.get('run')));
    }
    if (p.startsWith('/api/test-cases/') && req.method === 'POST') {
      // 다른 사이트의 폼·fetch 가 상태를 바꾸지 못하게: 브라우저가 붙인 Origin 은 이 대시보드여야 한다
      if (req.headers.origin && req.headers.origin !== `http://${req.headers.host}`) return send(res, 403, { error: '다른 출처의 요청' });
      const id = p.slice('/api/test-cases/'.length);
      let body = '';
      for await (const chunk of req) body += chunk;
      const { 상태: value = null, run = null } = JSON.parse(body || '{}');
      if (value !== null && !TRIAGE[value]) return send(res, 400, { error: '상태는 KNOWN ISSUE, 이슈 아님, null 중 하나' });
      await labStatus();
      try {
        setTriage(id, value, run);
      } catch (e) {
        return send(res, 400, { error: e.message });
      }
      return send(res, 200, { ok: true });
    }
    if (p === '/api/runner' && req.method === 'GET') return send(res, 200, await runnerState());
    if ((p === '/api/runner/start' || p === '/api/runner/stop') && req.method === 'POST') {
      if (!runControlAllowed(req)) return send(res, 403, { error: '시험 실행은 대시보드를 띄운 머신의 브라우저에서만 한다(DASHBOARD_ALLOW_REMOTE_RUN=1 로 풀 수 있다)' });
      try {
        const body = await readBody(req);
        return send(res, 200, p.endsWith('start') ? await startRun(body) : stopRun(body.id));
      } catch (e) {
        return send(res, e.code === 409 ? 409 : 400, { error: e.message });
      }
    }
    if (p === '/api/stages' && req.method === 'GET') return send(res, 200, await stagesState());
    const sm = p.match(/^\/api\/stages\/([13])\/(start|stop)$/);
    if (sm && req.method === 'POST') {
      if (!runControlAllowed(req)) return send(res, 403, { error: '시험 실행은 대시보드를 띄운 머신의 브라우저에서만 한다(DASHBOARD_ALLOW_REMOTE_RUN=1 로 풀 수 있다)' });
      try {
        const body = await readBody(req);
        const n = Number(sm[1]);
        if (sm[2] === 'stop') return send(res, 200, stopStage(n));
        return send(res, 200, n === 1 ? await startStage1(body) : await startStage3(body));
      } catch (e) {
        return send(res, e.code === 409 ? 409 : 400, { error: e.message });
      }
    }
    if (p === '/api/layer1') return send(res, 200, layer1());
    if (p === '/api/catalog') return send(res, 200, catalog());
    if (p === '/live/ios.png') {
      const shot = await iosScreen();
      return shot?.png ? send(res, 200, shot.png, 'image/png') : send(res, 404, { error: 'no simulator' });
    }
    if (p === '/live/android.png') {
      const png = await androidScreen();
      return png ? send(res, 200, png, 'image/png') : send(res, 404, { error: 'no device' });
    }
    if (p.startsWith('/live/')) return sendFile(res, path.join(LIVE, path.basename(p)));
    if (p.startsWith('/files/')) return sendFile(res, path.join(ROOT, p.slice('/files/'.length)));
    send(res, 404, { error: 'not found' });
  } catch (e) {
    send(res, 500, { error: String(e?.stack ?? e) });
  }
});
// agent 용(.claude/skills/cutover-triage). 랩이나 화면 없이 cutover-state/test-cases/ 만 읽고 쓴다.
//   node server.mjs --fails [시험 회차]       FAIL인 test case 와 그 실패 내용, 증거 위치를 JSON 으로. 중요도와 원인이 비었으면 needsCause
//   node server.mjs --note <id> [시험 회차]   표준 입력의 {"중요도": "상|중|하", "원인": "..."} 를 그 test case 에 적는다
if (process.argv[2] === '--fails') {
  const m = buildModel(process.argv[3]);
  const runDir = m.run && path.relative(ROOT, path.join(RUNS, m.run.id));
  const fails = m.scenarios
    .filter((s) => s.result === 'failed')
    .map((s) => ({
      id: s.id,
      layer: s.layer,
      client: s.client,
      stage: s.stage,
      title: s.title,
      source: s.source,
      given: s.given,
      when: s.when,
      expected: s.expected,
      failures: s.instances.filter((i) => i.status === 'failed').map((i) => ({ label: i.label, error: i.error, shots: (i.shots ?? []).map((x) => x.url && decodeURIComponent(x.url.slice('/files/'.length))) })),
      상태: s.상태,
      중요도: s.중요도,
      원인: s.원인,
      needsCause: !s.원인,
    }));
  // 파이프로 넘길 때 process.exit 가 출력을 자르지 않게 동기로 쓴다. 읽는 쪽이 먼저 닫으면(EPIPE) 조용히 끝낸다.
  try { fs.writeSync(
    1,
    JSON.stringify(
      {
        run: m.run?.id ?? null,
        evidence: {
          layer1: m.layer1.replay ? path.join('cutover-state', m.layer1.replay.run) : null,
          layer1Results: 'parity/build/test-results',
          layer2: runDir,
          layer3: m.scenarios.filter((s) => s.layer === 3 && s.source.startsWith('cutover-state')).map((s) => path.dirname(s.source)),
        },
        fails,
      },
      null,
      2,
    ) + '\n',
  ); } catch (e) {
    if (e.code !== 'EPIPE') throw e;
  }
  process.exit(0);
}
if (process.argv[2] === '--note') {
  const [id, runId] = process.argv.slice(3);
  try {
    setNote(id, JSON.parse(fs.readFileSync(0, 'utf8')), runId);
  } catch (e) {
    console.error(e.message);
    process.exit(1);
  }
  process.exit(0);
}
// run-all.sh 가 끝에 부른다: node server.mjs --check <시험 회차>. 그 회차의 2단계 test case 중 사람이 상태를 정하지 않은 FAIL을
// summary.md 에 붙일 마크다운으로 찍고, 하나라도 있으면 종료 코드 1.
if (process.argv[2] === '--check') {
  const runId = process.argv[3];
  const m = buildModel(runId);
  if (m.run?.id !== runId) {
    console.error(`시험 회차를 찾지 못했다: ${runId}`);
    process.exit(2);
  }
  const fails = m.scenarios.filter((s) => s.layer === 2 && s.result === 'failed');
  const open = fails.filter((s) => !s.상태);
  console.log(`\n## 상태를 정하지 않은 FAIL ${open.length}건 (FAIL ${fails.length}건 중)\n`);
  console.log('상태(KNOWN ISSUE, 이슈 아님)는 대시보드에서 사람이 정한다(cutover-state/test-cases/). 실패 내용이 상태를 정할 때와 다르면 상태가 풀린다.\n');
  for (const s of open) console.log(`- ${s.id}${s.풀린상태 ? ` (실패 내용이 바뀌어 ${s.풀린상태.상태} 상태가 풀렸다)` : ''}`);
  for (const s of fails.filter((x) => x.상태)) console.log(`- ${s.상태}: ${s.id}`);
  process.exit(open.length ? 1 : 0);
}

server.listen(PORT, HOST, () => console.log(`컷오버 대시보드: http://${HOST === '0.0.0.0' ? 'localhost' : HOST}:${PORT}  (랩 ${LAB}, adb ${ADB})`));
