---
name: cutover-triage
description: 컷오버 E2E 대시보드의 FAIL test case 중 중요도와 원인이 빈 것을 조사해 채운다. "중요도 채워", "원인 채워", "FAIL 조사", "cutover triage", 시험 회차(run-all, replay, 3단계)를 마친 뒤 실패를 분석할 때 사용.
---

# 컷오버 FAIL 조사: 중요도와 원인 채우기

컷오버 E2E(`docs/cutover-e2e.md`)는 사람 없이 돌고 PASS와 FAIL만 낸다. 이 skill은 그 뒤에 FAIL마다 원인을 찾아 `cutover-state/test-cases/<id>.json`의 `중요도`와 `원인`을 채운다. 대시보드는 이 값을 "agent 제안"으로 보여 주고, 사람이 그걸 참고해 상태(KNOWN ISSUE, 이슈 아님)를 정한다.

## 지킬 것

- 쓰기는 `node cutover/dashboard/server.mjs --note`로만 한다. `cutover-state/test-cases/`를 직접 고치지 않는다. `--note`가 조사할 때의 실패 내용을 같이 남겨야, 다음 회차에 실패 내용이 바뀌면 중요도와 원인이 비어 다시 조사 대상이 된다.
- `상태`(KNOWN ISSUE, 이슈 아님)는 건드리지 않는다. 사람이 정하는 값이다.
- 테스트, 스크립트, 기대값을 고쳐 FAIL을 없애지 않는다. 이 skill은 조사와 기록만 한다. 테스트 문제로 보이면 원인에 그렇게 적는다.
- 확인한 사실과 추정을 나눈다. 레포나 증거로 확인하지 못한 것은 "확인하지 않았다"고 적는다. 사람은 원인을 보고 상태를 정하므로, 틀린 단정이 빈칸보다 해롭다.
- 하위 agent에 나눠 맡기면 결과(id, 중요도, 원인)만 받아 `--note`는 한 곳에서 차례로 부른다. `--note`는 파일 전체를 다시 쓰므로 동시에 부르면 앞의 쓰기가 사라질 수 있다.

## 순서

1. 조사할 목록을 뽑는다. 시험 회차를 안 주면 가장 최근에 끝난 run-all 회차다.

   ```bash
   node cutover/dashboard/server.mjs --fails [회차] > /tmp/fails.json
   jq '{run, evidence, todo: [.fails[] | select(.needsCause) | .id]}' /tmp/fails.json
   ```

   `run`은 4단계에서 `--note`에 그대로 넘긴다(2단계 test case의 실패 내용이 회차마다 다르다). 사용자가 특정 test case만 말했으면 그것만 한다. `needsCause`가 false인 것은 사용자가 다시 하라고 할 때만 한다.

2. 원인이 같은 FAIL을 묶는다. 1단계 앱별 응답 비교(`l1:<클라이언트>`), 재현 테스트(`l1:repro:…`), 2단계 화면과 트래픽 FAIL은 서버 차이 하나에서 같이 나오는 일이 많다. 묶음마다 한 번 조사하고, 원인 글은 test case마다 그 test case에 해당하는 부분만 쓴다.

3. 묶음마다 조사한다. 증거 위치는 `/tmp/fails.json`의 `evidence`와 각 FAIL의 `source`, `failures[].shots`에 있다.

   | 단계 | 먼저 볼 것 |
   |---|---|
   | 1단계(`l1:`) | `<evidence.layer1>/findings.md`(클라이언트별 v1과 v2 차이), `findings.json`, `parity/build/test-results/**/TEST-*.xml`, 앱별 API 목록 `parity/src/test/resources/cutover/clients/` |
   | 2단계 웹(`web:`) | `<evidence.layer2>/summary.md`, `web/<구간>/<앱>/{ui,traffic}/results.json`과 스크린샷, 정의 `cutover/web/tests/` |
   | 2단계 Android(`android:`) | `<evidence.layer2>/android/failures.txt`, `android/<구간>/…`의 Maestro 결과와 스크린샷, `android/traffic/<구간>.tsv`와 `.evidence.jsonl`, 정의 `cutover/android/maestro/` |
   | 3단계(`l3:`) | `<evidence.layer3>/result.json`(이상 응답, 크래시, 한 일), `traffic-summary.json`, `logcat.txt`, `shots/` |

   원인을 찾을 때 확인할 것:
   - v1에서도 같은가. 2단계는 같은 회차 pre(v1) 결과와 `android/app-findings.txt`(v1 기준선에서도 같은 앱 동작)를, 1단계는 findings의 v1 응답을 본다. v1과 같으면 컷오버 회귀가 아니다.
   - v2 쪽 코드: `v1compat/`(구 클라이언트 호환 API), `migration/`(이관), `api/`, `core/`에서 해당 경로와 응답 필드를 찾아 파일과 함수를 적는다.
   - 클라이언트가 그 응답을 어떻게 쓰는가: 앱별 API 목록의 디코더 규칙, 웹 빌드 소스(`cutover/web`), 앱 저장소가 로컬에 있으면 그 소스. 사용자가 화면에서 무엇을 겪는지까지 적는다.
   - 테스트나 랩 문제인가: 단언 문구, 타이밍, 랩 경로 템플릿, 시드. 그렇다면 원인에 그렇게 적는다.
   - 사람이 이미 정한 비슷한 FAIL의 원인(`cutover-state/test-cases/`의 다른 파일)이 있으면 같은 말로 맞춘다.

4. 중요도를 정하고 적는다.

   | 중요도 | 기준 |
   |---|---|
   | 상 | 컷오버 뒤 사용자가 로그인을 잃거나, 앱이 죽거나, 시간표를 보거나 고치지 못하거나, 데이터가 사라진다 |
   | 중 | 기능 하나가 실패하거나 잘못된 값이 화면에 보이지만 앱은 쓸 수 있다 |
   | 하 | 순서나 표시만 다르다, v1에서도 같다, 테스트나 랩 문제다 |

   ```bash
   jq -n --arg s 중 --arg c "$CAUSE" '{"중요도": $s, "원인": $c}' \
     | node cutover/dashboard/server.mjs --note '<test case id>' <run>
   ```

   JSON은 `jq -n`으로 만든다(원인 글의 따옴표와 줄바꿈). 실패하면 오류 문구가 나오고 종료 코드가 1이다.

5. 원인 글 쓰는 법: 평서문으로 무엇이 다른지, 왜 다른지(파일과 함수), 사용자가 무엇을 겪는지를 쓴다. 원인이 여럿이면 `- `로 시작하는 줄로 나눈다. 수정 PR이 있으면 번호를 적는다. 예:

   > v1은 빈 강사를 ""로 줬고 v2는 키를 뺀다(이관이 빈 문자열을 NULL로 바꾸고 v1compat이 null을 생략). PC 웹 검색 목록은 `${instructor} / ${credit}학점`으로 그려서 "undefined / 2학점"이 보인다.

6. 끝나면 `node cutover/dashboard/server.mjs --fails <run> | jq '[.fails[] | select(.needsCause) | .id]'`가 빈 목록인지(또는 남긴 것이 의도한 것인지) 본다. 사용자에게 test case id, 중요도, 원인 한 줄씩의 표와, 조사하지 못한 것과 그 이유를 알린다.
