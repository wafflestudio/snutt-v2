/**
 * 단계 마지막: 랩 트래픽 분석기로 이번 단계 동안 이 스위트의 클라이언트가 받은 응답을 판정한다.
 * v2(post): 5xx, 404/405, errcode 8192~8194 가 하나도 없어야 한다. v1(pre)·down 은 기록만 한다.
 */
import fs from 'node:fs';
import { CLIENTS, STAGE } from '../../lib/env';
import { expect, expectedFile, test, type ExpectedFailure } from '../../lib/fixtures';
import { traffic, TRAFFIC_CLIENTS, type Phase, type TrafficEntry } from '../../lib/lab';

const PHASE: Record<string, Phase> = { pre: 'v1', down: 'down', post: 'v2' };
const APPS = (process.env.APPS ?? CLIENTS.join(',')).split(',');
const since = process.env.STAGE_STARTED_AT;

/** 화면 스펙이 일부러 낸 실패(lib/fixtures.ts expectFailure)를 같은 건수만큼 뺀다 */
const expected: ExpectedFailure[] = fs.existsSync(expectedFile()) ? JSON.parse(fs.readFileSync(expectedFile(), 'utf8')) : [];
function withoutExpected(entries: TrafficEntry[]): TrafficEntry[] {
  const budget = new Map<string, number>();
  for (const e of expected) budget.set(`${e.method} ${e.path} ${e.status}`, (budget.get(`${e.method} ${e.path} ${e.status}`) ?? 0) + 1);
  return entries.flatMap((entry) => {
    const key = `${entry.method} ${entry.path} ${entry.status}`;
    const count = entry.count ?? 1;
    const take = Math.min(count, budget.get(key) ?? 0);
    budget.set(key, (budget.get(key) ?? 0) - take);
    return count - take > 0 ? [{ ...entry, count: count - take }] : [];
  });
}

for (const client of CLIENTS.filter((c) => APPS.includes(c))) {
  for (const name of TRAFFIC_CLIENTS[client]) {
    test(`${name}: ${PHASE[STAGE]} 단계 트래픽`, async () => {
      const report = await traffic(name, PHASE[STAGE], since);
      await test.info().attach(`traffic-${name}.json`, { contentType: 'application/json', body: JSON.stringify(report.raw, null, 2) });
      test.info().annotations.push({
        type: 'traffic',
        description: `total=${report.total ?? '?'} 5xx=${report.serverErrors.length} 404/405=${report.notFoundOrMethod.length} auth=${report.authErrors.length}`,
      });
      if (STAGE !== 'post') return;
      expect.soft(report.total ?? 1, '이 단계에 트래픽이 잡혀야 한다(클라이언트 구분이 맞는지)').toBeGreaterThan(0);
      expect.soft(report.serverErrors, '5xx').toEqual([]);
      expect.soft(withoutExpected(report.notFoundOrMethod), '404/405 (스펙이 일부러 낸 실패는 뺌)').toEqual([]);
      expect.soft(withoutExpected(report.authErrors), 'errcode 8192~8194 (스펙이 일부러 낸 실패는 뺌)').toEqual([]);
    });
  }
}
