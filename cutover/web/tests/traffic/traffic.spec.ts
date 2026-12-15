/**
 * 단계 마지막: 랩 트래픽 요약(/traffic/summary)으로 이번 phase 에 이 스위트의 클라이언트가 받은 응답을 판정한다.
 * v2(post 하위 단계마다): 5xx, 404/405, errcode 8192~8194 가 하나도 없어야 한다. v1(pre)·down 은 기록만 한다.
 * 이 단계 시작 표시 뒤의 요청만 본다(lib/lab.ts, 랩 since=).
 */
import fs from 'node:fs';
import { CLIENTS, IS_POST, STAGE } from '../../lib/env';
import { expect, expectedFile, test, type ExpectedFailure } from '../../lib/fixtures';
import { parseWhat, traffic, TRAFFIC_CLIENTS, type Phase, type TrafficEntry } from '../../lib/lab';

const PHASE: Phase = STAGE === 'pre' ? 'v1' : STAGE === 'down' ? 'down' : 'v2';
const APPS = (process.env.APPS ?? CLIENTS.join(',')).split(',');

/** 화면 스펙이 일부러 낸 실패(lib/fixtures.ts expectFailure)를 같은 건수만큼 뺀다 */
const expected: ExpectedFailure[] = fs.existsSync(expectedFile()) ? JSON.parse(fs.readFileSync(expectedFile(), 'utf8')) : [];
// 예상 실패는 실제 경로(/v1/tables/<ObjectId>)로, 랩 요약은 경로 템플릿(/v1/tables/{oid})으로 온다. 랩 TrafficLog.template 과 같은 규칙으로 맞춘다.
const template = (path: string) =>
  path
    .split('/')
    .map((s) => (/^[0-9a-fA-F]{24}$/.test(s) ? '{oid}' : /^-?[0-9]+$/.test(s) ? '{n}' : s))
    .join('/');
function withoutExpected(entries: TrafficEntry[]): TrafficEntry[] {
  const budget = new Map<string, number>();
  const key = (method: string, path: string, status: number) => `${method} ${path} ${status}`;
  for (const e of expected) {
    const k = key(e.method, template(e.path), e.status);
    budget.set(k, (budget.get(k) ?? 0) + 1);
  }
  return entries.flatMap((entry) => {
    const w = parseWhat(entry.what);
    if (!w) return [entry];
    const k = key(w.method, w.template, w.status);
    const take = Math.min(entry.count, budget.get(k) ?? 0);
    budget.set(k, (budget.get(k) ?? 0) - take);
    return entry.count - take > 0 ? [{ ...entry, count: entry.count - take }] : [];
  });
}

for (const client of CLIENTS.filter((c) => APPS.includes(c))) {
  for (const label of TRAFFIC_CLIENTS[client]) {
    test(`${label}: ${PHASE} 단계 트래픽 (${STAGE})`, async () => {
      const report = await traffic(label, PHASE);
      await test.info().attach(`traffic-${client}.json`, { contentType: 'application/json', body: JSON.stringify(report.raw, null, 2) });
      test.info().annotations.push({
        type: 'traffic',
        description: `requests=${report.total} 5xx=${report.serverErrors.length} 404/405=${report.notFoundOrMethod.length} auth=${report.authErrors.length} other4xx=${report.otherClientErrors.length}`,
      });
      if (!IS_POST) return;
      expect.soft(report.total, '이 phase 에 이 클라이언트 트래픽이 잡혀야 한다(라벨이 맞는지)').toBeGreaterThan(0);
      expect.soft(report.serverErrors, '5xx').toEqual([]);
      expect.soft(withoutExpected(report.notFoundOrMethod), '404/405 (스펙이 일부러 낸 실패는 뺌)').toEqual([]);
      expect.soft(withoutExpected(report.authErrors), 'errcode 8192~8194 (스펙이 일부러 낸 실패는 뺌)').toEqual([]);
    });
  }
}
