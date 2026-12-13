#!/usr/bin/env node
// 컷오버 E2E 대시보드: 1~3단계 시나리오 목록, 통과/실패, 돌고 있는 실행의 실제 화면.
// 의존성 없음. 사용법: node cutover/dashboard/server.mjs  →  http://localhost:18095
//   DASHBOARD_PORT=18095  LAB_CONTROL_URL=http://127.0.0.1:18081  ADB=~/Android/Sdk/platform-tools/adb  ANDROID_SERIAL=(첫 에뮬레이터)
// 읽기만 한다. 랩을 바꾸는 호출(phase 전환 등)은 하지 않는다.
import http from 'node:http';
import fs from 'node:fs';
import path from 'node:path';
import os from 'node:os';
import { execFile } from 'node:child_process';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const CUT = path.resolve(HERE, '..');
const ROOT = path.resolve(CUT, '..');
const OUT = path.join(CUT, 'out');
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
const fileUrl = (abs) => (abs && abs.startsWith(CUT + path.sep) ? '/files/' + path.relative(CUT, abs).split(path.sep).map(encodeURIComponent).join('/') : null);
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
        const known = s.expectFail ? c.name.split(' - ')[0] : undefined;
        // 알려진 결함 재현 테스트는 실패해야 정상(결함이 아직 있다). 통과하면 고쳐진 것.
        const verdict = s.expectFail ? (c.status === 'failed' ? 'known' : c.status === 'passed' ? 'fixed' : c.status) : c.status;
        return { ...c, cls, known, verdict };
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
    const byKnown = {};
    for (const f of list) {
      const k = f.knownFailure ?? '(NEW)';
      byKnown[k] = (byKnown[k] ?? 0) + 1;
    }
    const byClient = {};
    for (const f of list) {
      const c = f.finding?.client ?? '?';
      byClient[c] = (byClient[c] ?? 0) + 1;
    }
    findings = {
      run: latest,
      total: list.length,
      byKnown,
      byClient,
      newOnes: list.filter((f) => !f.knownFailure).slice(0, 50).map((f) => f.finding),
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
  const known = parseKnownFailures();
  return { suites, findings, replays: replays.slice(0, 10), manifests, known };
}

function parseKnownFailures() {
  const text = read(path.join(ROOT, 'parity/src/test/resources/cutover/known-failures.yml')) ?? '';
  const items = [];
  let cur = null;
  let block = null;
  for (const line of text.split('\n')) {
    const id = line.match(/^- id:\s*(.+)$/);
    if (id) {
      cur = { id: id[1].trim().replace(/^["']|["']$/g, ''), accepted: false };
      items.push(cur);
      block = null;
      continue;
    }
    if (!cur) continue;
    if (block && /^    \S/.test(line)) {
      cur[block] = (cur[block] ? cur[block] + ' ' : '') + line.trim();
      continue;
    }
    block = null;
    const kv = line.match(/^  (\w+):\s*(.*)$/);
    if (!kv) continue;
    const v = kv[2].trim();
    if (/^[>|]-?$/.test(v)) {
      block = kv[1];
      cur[block] = '';
    } else cur[kv[1]] = kv[1] === 'accepted' ? v === 'true' : v.replace(/^["']|["']$/g, '');
  }
  return items;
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
  const running = !summary && !exists(path.join(dir, 'infra-errors.txt')) && Date.now() - lastWrite < 30 * 60 * 1000 && labUp.value;
  const head = summary?.match(/결과: 실패 (\d+)건 중 NEW (\d+)건/);
  const current = currentStep(log);
  return {
    id,
    running,
    finished: !!summary,
    infraErrors: read(path.join(dir, 'infra-errors.txt'))?.trim() || null,
    failures: head ? Number(head[1]) : null,
    newFailures: head ? Number(head[2]) : null,
    steps,
    current: running ? current : null,
    appVersion: read(path.join(dir, 'android/state.env'))?.match(/^APP_VERSION=(.+)$/m)?.[1] ?? null,
  };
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

/** summary.md 의 "실패와 알려진 결함" 표: [{client, stage, failure, known}] */
function parseSummaryFailures(dir) {
  const md = read(path.join(dir, 'summary.md'));
  if (!md) return [];
  const sec = md.split('## 실패와 알려진 결함')[1]?.split('\n## ')[0] ?? '';
  return sec
    .split('\n')
    .filter((l) => l.startsWith('| ') && !l.startsWith('| 클라이언트') && !l.startsWith('|---'))
    .map((l) => {
      const cells = l.slice(2, -2).split(' | ');
      return { client: cells[0], stage: cells[1], failure: cells.slice(2, -1).join(' | '), known: cells.at(-1) };
    });
}

function knownFor(fails, client, text) {
  const hit = fails.find((f) => f.client === client && (f.failure === text || f.failure.startsWith(text) || text.startsWith(f.failure)));
  return hit?.known ?? null;
}

function webResults(dir, fails) {
  const out = [];
  for (const stage of ['pre', 'down', 'post']) {
    for (const app of ['webclient', 'ev-web', 'theme-market']) {
      for (const kind of ['ui', 'traffic']) {
        const res = readJson(path.join(dir, 'web', stage, app, kind, 'results.json'));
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
                  const copied = a.path.replace(path.join(CUT, 'web', 'reports', stage) + path.sep, path.join(dir, 'web', stage) + path.sep);
                  return { name: a.name, url: fileUrl(exists(copied) ? copied : a.path) };
                })
                .filter((a) => a.url);
              out.push({
                layer: 2,
                client: 'web',
                stage,
                app,
                kind,
                file: spec.file ?? file,
                title,
                status,
                ms: r.duration,
                error: r.errors?.length ? stripAnsi(r.errors.map((e) => e.message).join('\n')).slice(0, 3000) : null,
                shots,
                known: status === 'failed' ? knownFor(fails.filter((f) => f.stage === stage), 'web', title) : null,
              });
            }
          }
          for (const s of suite.suites ?? []) visit(s, suite.file ?? file);
        };
        for (const s of res.suites ?? []) visit(s, s.file);
      }
      const html = path.join(dir, 'web', stage, app, 'ui', 'html', 'index.html');
      if (exists(html)) out.push({ layer: 2, client: 'web', stage, app, kind: 'report', title: `${app} ${stage} HTML 리포트`, status: 'report', url: fileUrl(html) });
    }
  }
  return out;
}

function androidResults(dir, fails) {
  const base = path.join(dir, 'android');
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
      client: 'android',
      stage,
      group,
      seq: Number(m?.[1] ?? 0),
      title: `${group} › ${flow}`,
      flow,
      status,
      ms: Math.round((c.time ?? 0) * 1000),
      error: [c.message, failLine && `failures.txt: ${failLine}`].filter(Boolean).join('\n') || null,
      shots,
      known: status === 'failed' ? knownFor(fails, 'android', failLine ?? `${key}/${flow}`) : null,
    });
  }
  // JUnit 이 없는 판정(화면 비교, 링크, 메일 등). 트래픽은 아래 요약에서 따로 본다.
  for (const line of failures) {
    if (used.has(line) || line.startsWith('traffic/')) continue;
    const stage = line.split('/')[0];
    out.push({ layer: 2, client: 'android', stage, group: 'checks', seq: 9999, title: line, flow: line, status: 'failed', error: null, shots: [], known: knownFor(fails, 'android', line) });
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
      client: 'android',
      stage: name.split('-')[0],
      group: 'traffic',
      seq: 10000,
      title: `트래픽 판정 ${name} (요청 ${j?.total ?? '?'}건)`,
      flow: `traffic/${name}`,
      status: failed ? 'failed' : 'passed',
      error: bad.length ? bad.map((b) => `${b.what} ×${b.count}`).join('\n') : null,
      shots: [],
      // summary.md 는 트래픽 항목을 "traffic <이름>" 단계 줄로 나눠 적는다
      known: failed ? [...new Set(fails.filter((f) => f.client === 'android' && f.stage === `traffic ${name}` && !f.known.startsWith('(')).map((f) => f.known))].join(', ') || null : null,
    });
  }
  // 스크린샷 비교에 쓰는 화면들
  const gallery = {};
  for (const stage of ['pre', 'post']) {
    for (const e of ls(path.join(base, stage, 'shots'))) {
      if (!e.isDirectory()) continue;
      gallery[`${stage}/${e.name}`] = walk(path.join(base, stage, 'shots', e.name), (p) => p.endsWith('.png') && !p.includes(`${path.sep}debug-`)).map((p) => ({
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
  const fails = parseSummaryFailures(dir);
  const android = androidResults(dir, fails);
  return {
    ...runHeader(id),
    migration: readJson(path.join(dir, 'migration-report.json')),
    summaryFailures: fails,
    web: webResults(dir, fails),
    android: android.results,
    gallery: android.gallery,
    logs: ls(dir)
      .filter((e) => e.isFile() && e.name.endsWith('.log'))
      .map((e) => ({ name: e.name, url: fileUrl(path.join(dir, e.name)) })),
    summaryUrl: fileUrl(path.join(dir, 'summary.md')),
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
    exploration: exploration(),
  };
}

/** 3단계: docs/cutover-e2e.md 의 탐색 기록 표 */
function exploration() {
  const md = read(path.join(ROOT, 'docs', 'cutover-e2e.md')) ?? '';
  const sections = [];
  const re = /^## (.*탐색.*)$/gm;
  let m;
  while ((m = re.exec(md))) {
    const body = md.slice(m.index + m[0].length).split(/\n## /)[0];
    const rows = body
      .split('\n')
      .filter((l) => l.startsWith('| ') && !/^\|\s*-/.test(l))
      .map((l) => l.slice(2, -2).split(' | '));
    const header = rows.shift() ?? [];
    const notes = body
      .split('\n')
      .filter((l) => l.trim() && !l.startsWith('|'))
      .join('\n');
    sections.push({ title: m[1], header, rows, notes });
  }
  return sections;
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

/** 진행 중인 Android 흐름: 단계 로그의 마지막 "maestro: X -> Y" */
function androidNow(runId) {
  if (!runId) return null;
  const dir = path.join(RUNS, runId);
  const logs = ls(dir)
    .filter((e) => /^android-\w+\.log$/.test(e.name))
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
    lab: lab && { phase: lab.phase, runId: lab.runId, trafficLog: lab.trafficLog, downMode: lab.downMode, seedWarnings: lab.seedWarnings?.length ?? 0 },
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
    web: webNow(),
  };
}

// ---------- HTTP ----------
const MIME = { '.html': 'text/html; charset=utf-8', '.js': 'text/javascript', '.css': 'text/css', '.json': 'application/json; charset=utf-8', '.png': 'image/png', '.jpg': 'image/jpeg', '.jpeg': 'image/jpeg', '.webm': 'video/webm', '.zip': 'application/zip', '.md': 'text/plain; charset=utf-8', '.log': 'text/plain; charset=utf-8', '.txt': 'text/plain; charset=utf-8', '.tsv': 'text/plain; charset=utf-8', '.jsonl': 'text/plain; charset=utf-8', '.xml': 'text/plain; charset=utf-8', '.svg': 'image/svg+xml' };
function send(res, code, body, type = 'application/json; charset=utf-8') {
  res.writeHead(code, { 'content-type': type, 'cache-control': 'no-store' });
  res.end(typeof body === 'string' || Buffer.isBuffer(body) ? body : JSON.stringify(body));
}
function sendFile(res, abs) {
  const real = fs.existsSync(abs) ? fs.realpathSync(abs) : null;
  if (!real || !(real.startsWith(CUT + path.sep) || real.startsWith(fs.realpathSync(CUT) + path.sep)) || !fs.statSync(real).isFile()) return send(res, 404, { error: 'not found' });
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
    if (p === '/api/layer1') return send(res, 200, layer1());
    if (p === '/api/catalog') return send(res, 200, catalog());
    if (p === '/live/android.png') {
      const png = await androidScreen();
      return png ? send(res, 200, png, 'image/png') : send(res, 404, { error: 'no device' });
    }
    if (p.startsWith('/live/')) return sendFile(res, path.join(LIVE, path.basename(p)));
    if (p.startsWith('/files/')) return sendFile(res, path.join(CUT, p.slice('/files/'.length)));
    send(res, 404, { error: 'not found' });
  } catch (e) {
    send(res, 500, { error: String(e?.stack ?? e) });
  }
});
server.listen(PORT, HOST, () => console.log(`컷오버 대시보드: http://${HOST === '0.0.0.0' ? 'localhost' : HOST}:${PORT}  (랩 ${LAB}, adb ${ADB})`));
