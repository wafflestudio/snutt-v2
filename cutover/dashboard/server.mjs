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
import * as GUIDE from './guide.mjs';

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

// ---------- 시나리오 모델(개편된 화면이 쓰는 하나의 형태) ----------
// scenario = { id, layer, client, stage, kind, title, description, judge, source, status, known[], instances[] }
// instance = { label, status, ms, error, shots[], known }

const RANK = { failed: 5, known: 4, observed: 3, passed: 2, skipped: 1, notrun: 0 };
const worst = (xs) => xs.reduce((a, b) => (RANK[b] > RANK[a] ? b : a), 'notrun');
const effStatus = (status, known) => (status === 'failed' && known ? 'known' : status === 'flaky' ? 'passed' : status);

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
  const knownById = new Map(l1.known.map((k) => [k.id, k]));
  const byClientKnown = {};
  for (const f of l1.findingsList ?? []) {
    const c = f.finding?.client;
    if (!c) continue;
    (byClientKnown[c] ??= {})[f.knownFailure ?? '(NEW)'] = ((byClientKnown[c] ?? {})[f.knownFailure ?? '(NEW)'] ?? 0) + 1;
  }
  const out = [];
  const [replay, repro] = l1.suites;
  for (const c of replay.cases) {
    const name = c.name.replace(/\(\)$/, '');
    const m = manifests.get(name);
    let status = c.status;
    let known = [];
    let description = docs.get(name) ?? '';
    if (m) {
      // 클라이언트별 재생: 알려진 차이는 테스트를 실패시키지 않으니, 그 클라이언트에 걸린 결함을 따로 보여 준다
      const hits = byClientKnown[name] ?? {};
      known = Object.keys(hits).filter((id) => id !== '(NEW)');
      if (hits['(NEW)']) status = 'failed';
      else if (status === 'passed' && known.some((id) => !knownById.get(id)?.accepted)) status = 'known';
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
      judge: m ? '앱별 API 목록의 디코더 규칙 + v1 응답과 비교. 차이는 known-failures.yml 에 있으면 실패로 치지 않는다.' : '테스트 안의 단언',
      source: 'parity/src/test/kotlin/.../cutover/replay/CutoverReplayTest.kt',
      status,
      known,
      instances: [
        {
          label: 'cutoverTest',
          status,
          ms: Math.round(c.time * 1000),
          error: c.message ?? (known.length ? Object.entries(byClientKnown[name] ?? {}).map(([k, n]) => `${k}: 차이 ${n}건`).join('\n') : null),
          shots: [],
        },
      ],
      endpoints: m?.endpoints,
    });
  }
  for (const c of repro.cases) {
    const name = c.name.replace(/\(\)$/, '');
    const id = c.known?.replaceAll('_', '.');
    const k = knownById.get(id) ?? knownById.get(c.known);
    const status = c.verdict === 'known' ? 'known' : c.verdict === 'fixed' ? 'passed' : c.status;
    out.push({
      id: `l1:repro:${name}`,
      layer: 1,
      client: clientOfL1(name.split(' - ')[1] ?? name) === 'all' ? clientOfL1(id ?? '') : clientOfL1(name.split(' - ')[1] ?? name),
      stage: 'post',
      kind: 'repro',
      title: `결함 재현: ${name.split(' - ').slice(1).join(' - ') || name}`,
      description: docs.get(name) || k?.reason || '',
      judge: '결함이 있으면 실패하도록 쓴 테스트. FAIL = 아직 안 고쳐짐, PASS = 고쳐졌으니 known-failures.yml 에서 지울 차례.',
      source: 'parity/src/test/kotlin/.../cutover/replay/CutoverKnownFailureTest.kt',
      status,
      known: k ? [k.id] : [],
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
    const m = spec.file.match(/tests\/([^/]+)\/[^.]+\.(pre|down|post)\.spec\.ts$/);
    const app = m?.[1] === 'traffic' ? 'traffic' : m?.[1];
    const stage = m?.[2] ?? 'post';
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
    if (r.kind === 'traffic') id = `web:traffic:${r.app}:${r.stage}`;
    if (!groups.has(id)) {
      groups.set(id, {
        id,
        layer: 2,
        client: r.app,
        stage: r.stage,
        kind: r.kind === 'traffic' ? 'web-traffic' : 'web-ui',
        title: r.kind === 'traffic' ? `${r.app} 트래픽 판정` : title,
        description: r.kind === 'traffic' ? `${r.stage} 구간 동안 이 앱이 랩에 보낸 요청 전체를 본다. 테스트가 일부러 낸 실패만 뺀다.` : docs.get(title) ?? '',
        steps: steps.get(title) ?? [],
        source: `cutover/web/${file}`,
        instances: [],
      });
    }
    const g = groups.get(id);
    if (g.client === 'web') g.client = r.app;
    g.instances.push({ label: r.kind === 'traffic' ? r.app : project, status: effStatus(r.status, r.known), ms: r.ms, error: r.error, shots: r.shots ?? [], known: r.known });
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
  const descOf = new Map(cat.android.map((f) => [f.name, f]));
  // common/ 의 흐름(앱 띄우기, 로그아웃 등)은 다른 흐름의 준비 과정이다. 실패했을 때만 시나리오로 보인다.
  const helpers = new Set(walk(path.join(CUT, 'android', 'maestro', 'common'), (p) => p.endsWith('.yaml')).map((p) => path.basename(p, '.yaml')));
  for (const r of run?.android ?? []) {
    if (helpers.has(r.flow) && r.status === 'passed') continue;
    const isTraffic = r.group === 'traffic';
    const isCheck = r.group === 'checks';
    const flow = isTraffic ? r.flow : isCheck ? r.flow : r.flow;
    const id = `android:${r.stage}:${isCheck ? 'check:' + flow : flow}`;
    const f = descOf.get(r.flow);
    if (!out.has(id)) {
      out.set(id, {
        id,
        layer: 2,
        client: 'android',
        stage: r.stage,
        kind: isTraffic ? 'android-traffic' : isCheck ? 'android-check' : 'android-flow',
        title: isTraffic ? `Android 트래픽 판정 (${r.flow.replace('traffic/', '')})` : isCheck ? `스크립트 판정: ${r.flow}` : GUIDE.FLOW_TITLES[r.flow] ?? r.flow.replace(/_/g, ' '),
        name: r.flow,
        description: isTraffic
          ? '이 묶음 동안 앱이 랩에 보낸 요청 전체에서 5xx, 404/405, 인증 오류를 센다. 허용 목록(traffic-allowlist.tsv)에 있는 것만 뺀다.'
          : isCheck
            ? 'Maestro 흐름 밖에서 스크립트가 직접 본 것(메일, 화면 비교, 링크 등)'
            : f?.description ?? '',
        judge: isTraffic
          ? '랩 트래픽 로그'
          : isCheck
            ? 'run-cutover.sh 의 판정'
            : r.stage === 'down'
              ? 'Maestro 화면 단언 + 저장된 토큰이 그대로인지'
              : r.stage === 'pre'
                ? 'Maestro 화면 단언. 화면과 토큰을 post 비교 기준으로 저장'
                : 'Maestro 화면 단언 + 저장된 토큰 + 컷오버 전 스크린샷과 픽셀 비교',
        source: f ? `cutover/android/maestro/${f.group}/${f.name}.yaml` : 'cutover/android/scripts/run-cutover.sh',
        instances: [],
      });
    }
    out.get(id).instances.push({ label: r.group, status: effStatus(r.status, r.known), ms: r.ms, error: r.error, shots: r.shots ?? [], known: r.known });
  }
  // 이 실행에서 안 돈 Android 흐름, iOS 흐름 전부
  const ranFlows = new Set((run?.android ?? []).map((r) => r.flow));
  for (const [platform, list] of [['android', cat.android], ['ios', cat.ios]]) {
    for (const f of list) {
      if (platform === 'android' && ranFlows.has(f.name)) continue;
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
        judge: platform === 'ios' ? 'Maestro 화면 단언(맥에서 돌릴 때)' : 'Maestro 화면 단언',
        source: `cutover/${platform}/maestro/${f.group}/${f.name}.yaml`,
        instances: [],
      });
    }
  }
  return [...out.values()];
}

function layer3Scenarios() {
  return exploration().map((s, i) => ({
    id: `l3:${i}`,
    layer: 3,
    client: /iOS/.test(s.title) ? 'ios' : 'android',
    stage: 'post',
    kind: 'explore',
    title: `${/iOS/.test(s.title) ? 'iOS' : 'Android'} AI agent 자유 사용 시험${/v2/.test(s.title) ? ' (컷오버 뒤 v2)' : ''}`,
    description: s.notes.replace(/`/g, ''),
    judge: '랩 트래픽 로그(시작 표시 이후)의 5xx, 404/405, 인증 오류와 logcat 크래시가 0건',
    source: 'docs/cutover-e2e.md',
    instances: s.rows.map((r) => ({ label: r[0].replace(/`/g, ''), status: 'passed', error: (r[1] ?? '').replace(/`/g, ''), shots: [] })),
  }));
}

function finalize(s) {
  if (!s.instances.length) {
    s.status ??= 'notrun';
  } else if (!s.status) {
    s.status = worst(s.instances.map((i) => i.status));
  }
  const ids = new Set(s.known ?? []);
  for (const i of s.instances) for (const k of String(i.known ?? '').split(/,\s*/)) if (k && !k.startsWith('(')) ids.add(k);
  s.known = [...ids];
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
      expected.push('모든 응답이 이 앱의 디코더 규칙(필드, 타입, 필수 여부)을 만족한다', 'v2 응답이 v1 응답과 같다(KNOWN ISSUE로 등록한 차이는 따로 센다)');
    } else if (s.kind === 'repro') {
      given.push('앱: 없음(테스트가 결함 조건을 직접 만든다)');
      const t = s.title.replace(/^결함 재현:\s*/, '');
      const m = t.match(/^(.+?(?:하면|으면|면))\s+(.+)$/);
      const steps = GUIDE.REPRO_WHEN[s.known[0]];
      if (steps) when.push(...steps);
      else when.push(m ? m[1].replace(/하면$/, '한다').replace(/으면$/, '는다') : '결함이 나타나는 요청을 v2에 보낸다');
      expected.push(m ? m[2] : t, '결함이 남아 있으면 이 기대결과가 깨져 KNOWN ISSUE로 보인다. 고치면 PASS가 된다');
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
    given.push(`앱: Android ${run?.appVersion ?? '3.13.2'}, 사용자 rich로 로그인`);
    when.push('AI agent가 정해진 순서 없이 앱을 쓴다. 한 일은 아래 실제결과에 있다');
    expected.push(`랩 트래픽 로그(시작 표시 이후)에서 ${NO_ERRORS}`, '앱이 죽지 않는다(logcat 크래시 0건)');
  } else if (s.kind === 'web-ui' || s.kind === 'web-traffic') {
    const app = GUIDE.CLIENTS.find((c) => c.id === s.client);
    given.push(`앱: ${app?.name ?? s.client} ${app?.versions ?? ''}, 서버 주소만 랩으로 바꿔 빌드`);
    for (const i of s.instances) if (WEB_PROJECT[i.label]) conds.add(`환경: ${WEB_PROJECT[i.label]}`);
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
    const ver = s.client === 'android' ? `Android ${run?.appVersion ?? ''} 릴리스 빌드(서버 주소만 랩으로 바꿈), 에뮬레이터` : 'iOS 앱(맥이 없어 아직 돌리지 않았다)';
    given.push(`앱: ${ver}`);
    // 결과마다 시작 조건이 다를 수 있다(로그인해 둔 앱, 새로 설치한 앱). 조건이 같은 결과끼리 묶는다.
    const byCond = new Map();
    for (const i of s.instances) {
      const segs = String(i.label).split('/');
      const last = segs.at(-1);
      if (PERSONA_NAMES.has(last)) personas.add(last);
      const key = androidConditions(String(i.label))
        .map((c) => (s.stage === 'pre' && c.startsWith('pre에서') ? 'v1에서 이 사용자로 로그인해 둔 앱(로그인 흐름 다음)' : c))
        .join(', ');
      if (!byCond.has(key)) byCond.set(key, []);
      byCond.get(key).push(i.label);
    }
    if (byCond.size === 1) for (const c of [...byCond.keys()][0].split(', ').filter(Boolean)) conds.add(c);
    else for (const [k, labels] of byCond) if (k) conds.add(`${labels.join(', ')}: ${k}`);
    if (s.kind === 'android-traffic') {
      when.push(`${s.title.match(/\((.+)\)/)?.[1] ?? s.stage} 묶음 동안 앱이 랩에 보낸 요청을 모두 모은다`);
      expected.push(`${NO_ERRORS}. 허용 목록(traffic-allowlist.tsv)에 있는 것만 뺀다`);
    } else if (s.kind === 'android-check') {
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
      if (link) expected.push('링크가 가리키는 화면(v1 때와 같은 화면)으로 간다', '로그인 화면이나 빈 화면으로 가지 않는다');
      else if (s.stage === 'pre') expected.push('흐름에 적힌 화면이 모두 나타난다', ...(compares || /^pre_/.test(s.name ?? '') ? ['이 화면과 저장된 토큰을 post 비교 기준으로 남긴다'] : []));
      else if (s.stage === 'down') expected.push('앱이 죽지 않는다', '저장된 로그인이 지워지지 않는다');
      else if (fresh && kept) expected.push('로그인해 둔 앱: 로그인 화면 없이 흐름에 적힌 화면이 모두 나타난다', '새로 설치한 앱: 로그인부터 해서 흐름에 적힌 화면이 모두 나타난다');
      else if (fresh) expected.push('흐름에 적힌 화면이 모두 나타난다');
      else {
        expected.push('로그인 화면 없이 흐름에 적힌 화면이 모두 나타난다');
        if (compares) expected.push('저장된 토큰이 pre와 같다', '읽기 전용 화면이 pre 스크린샷과 픽셀 단위로 같다');
      }
      if (s.stage === 'post') expected.push(`이 구간 트래픽에서 ${NO_ERRORS}(트래픽 판정 시나리오에서 따로 본다)`);
    }
  }
  if (personas.size) given.push(`사용자: ${[...personas].join(', ')}`);
  for (const c of conds) given.push(c);
  s.given = given;
  s.when = when;
  s.expected = expected;
  return s;
}

function buildModel(runId) {
  const l1 = layer1();
  const latest = l1.findings?.run;
  l1.findingsList = latest ? readJson(path.join(OUT, latest, 'findings.json')) ?? [] : [];
  const runs = listRuns();
  const id = runId && runs.some((r) => r.id === runId) ? runId : runs.find((r) => r.finished && r.steps.length >= 6)?.id ?? runs[0]?.id;
  const run = id ? runDetail(id) : null;
  const scenarios = [...layer1Scenarios(l1), ...webScenarios(run), ...mobileScenarios(run), ...layer3Scenarios()].map(finalize).map((x) => addGwt(x, run));
  const defects = l1.known.map((k) => {
    const hits = scenarios.filter((s) => s.known.includes(k.id)).map((s) => s.id);
    const repro = scenarios.find((s) => s.kind === 'repro' && s.known.includes(k.id));
    return {
      ...k,
      ...(GUIDE.DEFECT_EXTRA[k.id] ?? {}),
      replayHits: l1.findings?.byKnown?.[k.id] ?? 0,
      reproStatus: repro?.status ?? null,
      scenarios: hits,
    };
  });
  return {
    guide: GUIDE,
    runs,
    run: run && { ...runHeader(run.id), migration: run.migration, summaryUrl: run.summaryUrl, logs: run.logs, gallery: run.gallery, reports: run.web.filter((r) => r.kind === 'report') },
    layer1: { ranAt: l1.suites[0].ranAt, reproRanAt: l1.suites[1].ranAt, replay: l1.findings && { run: l1.findings.run, total: l1.findings.total, report: l1.findings.report, downReport: l1.findings.downReport, newCount: l1.findings.byKnown['(NEW)'] ?? 0 } },
    scenarios,
    defects,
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
    if (p === '/api/model') {
      await labStatus();
      return send(res, 200, buildModel(url.searchParams.get('run')));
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
