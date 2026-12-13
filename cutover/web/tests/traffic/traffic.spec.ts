/**
 * 단계 마지막: 랩 트래픽 요약(/traffic/summary)으로 이번 phase 에 이 스위트의 클라이언트가 받은 응답을 판정한다.
 * v2(post): 5xx, 404/405, errcode 8192~8194 가 하나도 없어야 한다. v1(pre)·down 은 기록만 한다.
 * 랩 요약에는 시간 범위 필터가 없어서, 같은 phase 에서 단계를 다시 돌리면 앞 실행의 기록도 섞인다(랩을 /reset 하고 돌린다).
 */
import fs from 'node:fs';
import { CLIENTS, STAGE } from '../../lib/env';
import { expect, expectedFile, test, type ExpectedFailure } from '../../lib/fixtures';
import { parseWhat, traffic, TRAFFIC_CLIENTS, type Phase, type TrafficEntry } from '../../lib/lab';

const PHASE: Record<string, Phase> = { pre: 'v1', down: 'down', post: 'v2' };
const APPS = (process.env.APPS ?? CLIENTS.join(',')).split(',');

/** 화면 스펙이 일부러 낸 실패(lib/fixtures.ts expectFailure)를 같은 건수만큼 뺀다 */
const expected: ExpectedFailure[] = fs.existsSync(expectedFile()) ? JSON.parse(fs.readFileSync(expectedFile(), 'utf8')) : [];
function withoutExpected(entries: TrafficEntry[]): TrafficEntry[] {
  const budget = new Map<string, number>();
  const key = (method: string, path: string, status: number) => `${method} ${path} ${status}`;
  for (const e of expected) budget.set(key(e.method, e.path, e.status), (budget.get(key(e.method, e.path, e.status)) ?? 0) + 1);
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
    test(`${label}: ${PHASE[STAGE]} 단계 트래픽`, async () => {
      const report = await traffic(label, PHASE[STAGE]);
      await test.info().attach(`traffic-${client}.json`, { contentType: 'application/json', body: JSON.stringify(report.raw, null, 2) });
      test.info().annotations.push({
        type: 'traffic',
        description: `requests=${report.total} 5xx=${report.serverErrors.length} 404/405=${report.notFoundOrMethod.length} auth=${report.authErrors.length} other4xx=${report.otherClientErrors.length}`,
      });
      if (STAGE !== 'post') return;
      expect.soft(report.total, '이 phase 에 이 클라이언트 트래픽이 잡혀야 한다(라벨이 맞는지)').toBeGreaterThan(0);
      expect.soft(report.serverErrors, '5xx').toEqual([]);
      expect.soft(withoutExpected(report.notFoundOrMethod), '404/405 (스펙이 일부러 낸 실패는 뺌)').toEqual([]);
      expect.soft(withoutExpected(report.authErrors), 'errcode 8192~8194 (스펙이 일부러 낸 실패는 뺌)').toEqual([]);
    });
  }
}
