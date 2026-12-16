# Instructions

- Following Playwright test failed.
- Explain why, be concise, respect Playwright best practices.
- Provide a snippet of code with the fix, if possible.

# Test info

- Name: tests/traffic/traffic.spec.ts >> web:http://localhost:15175: v2 단계 트래픽 (post-survival)
- Location: tests/traffic/traffic.spec.ts:41:5

# Error details

```
Error: 이 phase 에 이 클라이언트 트래픽이 잡혀야 한다(라벨이 맞는지)

expect(received).toBeGreaterThan(expected)

Expected: > 0
Received:   0
```

# Test source

```ts
  1  | /**
  2  |  * 단계 마지막: 랩 트래픽 요약(/traffic/summary)으로 이번 phase 에 이 스위트의 클라이언트가 받은 응답을 판정한다.
  3  |  * v2(post 하위 단계마다): 5xx, 404/405, errcode 8192~8194 가 하나도 없어야 한다. v1(pre)·down 은 기록만 한다.
  4  |  * 이 단계 시작 표시 뒤의 요청만 본다(lib/lab.ts, 랩 since=).
  5  |  */
  6  | import fs from 'node:fs';
  7  | import { CLIENTS, IS_POST, STAGE } from '../../lib/env';
  8  | import { expect, expectedFile, test, type ExpectedFailure } from '../../lib/fixtures';
  9  | import { parseWhat, traffic, TRAFFIC_CLIENTS, type Phase, type TrafficEntry } from '../../lib/lab';
  10 | 
  11 | const PHASE: Phase = STAGE === 'pre' ? 'v1' : STAGE === 'down' ? 'down' : 'v2';
  12 | const APPS = (process.env.APPS ?? CLIENTS.join(',')).split(',');
  13 | 
  14 | /** 화면 스펙이 일부러 낸 실패(lib/fixtures.ts expectFailure)를 같은 건수만큼 뺀다 */
  15 | const expected: ExpectedFailure[] = fs.existsSync(expectedFile()) ? JSON.parse(fs.readFileSync(expectedFile(), 'utf8')) : [];
  16 | // 예상 실패는 실제 경로(/v1/tables/<ObjectId>)로, 랩 요약은 경로 템플릿(/v1/tables/{oid})으로 온다. 랩 TrafficLog.template 과 같은 규칙으로 맞춘다.
  17 | const template = (path: string) =>
  18 |   path
  19 |     .split('/')
  20 |     .map((s) => (/^[0-9a-fA-F]{24}$/.test(s) ? '{oid}' : /^-?[0-9]+$/.test(s) ? '{n}' : s))
  21 |     .join('/');
  22 | function withoutExpected(entries: TrafficEntry[]): TrafficEntry[] {
  23 |   const budget = new Map<string, number>();
  24 |   const key = (method: string, path: string, status: number) => `${method} ${path} ${status}`;
  25 |   for (const e of expected) {
  26 |     const k = key(e.method, template(e.path), e.status);
  27 |     budget.set(k, (budget.get(k) ?? 0) + 1);
  28 |   }
  29 |   return entries.flatMap((entry) => {
  30 |     const w = parseWhat(entry.what);
  31 |     if (!w) return [entry];
  32 |     const k = key(w.method, w.template, w.status);
  33 |     const take = Math.min(entry.count, budget.get(k) ?? 0);
  34 |     budget.set(k, (budget.get(k) ?? 0) - take);
  35 |     return entry.count - take > 0 ? [{ ...entry, count: entry.count - take }] : [];
  36 |   });
  37 | }
  38 | 
  39 | for (const client of CLIENTS.filter((c) => APPS.includes(c))) {
  40 |   for (const label of TRAFFIC_CLIENTS[client]) {
  41 |     test(`${label}: ${PHASE} 단계 트래픽 (${STAGE})`, async () => {
  42 |       const report = await traffic(label, PHASE);
  43 |       await test.info().attach(`traffic-${client}.json`, { contentType: 'application/json', body: JSON.stringify(report.raw, null, 2) });
  44 |       test.info().annotations.push({
  45 |         type: 'traffic',
  46 |         description: `requests=${report.total} 5xx=${report.serverErrors.length} 404/405=${report.notFoundOrMethod.length} auth=${report.authErrors.length} other4xx=${report.otherClientErrors.length}`,
  47 |       });
  48 |       if (!IS_POST) return;
> 49 |       expect.soft(report.total, '이 phase 에 이 클라이언트 트래픽이 잡혀야 한다(라벨이 맞는지)').toBeGreaterThan(0);
     |                                                                           ^ Error: 이 phase 에 이 클라이언트 트래픽이 잡혀야 한다(라벨이 맞는지)
  50 |       expect.soft(report.serverErrors, '5xx').toEqual([]);
  51 |       expect.soft(withoutExpected(report.notFoundOrMethod), '404/405 (스펙이 일부러 낸 실패는 뺌)').toEqual([]);
  52 |       expect.soft(withoutExpected(report.authErrors), 'errcode 8192~8194 (스펙이 일부러 낸 실패는 뺌)').toEqual([]);
  53 |     });
  54 |   }
  55 | }
  56 | 
```