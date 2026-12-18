---
name: cutover-explore
description: 컷오버 E2E 3단계(AI agent 자유 사용 시험)를 돌린다. 컷오버 뒤 v2에 붙은 Android 에뮬레이터의 실제 앱을 정해진 순서 없이 정해진 시간 동안 쓰고, 판정은 cutover/explore/explore.sh 가 랩 트래픽과 logcat 으로 한다. "3단계 돌려", "자유 사용 시험", "탐색 시험", "cutover explore" 요청 시 사용.
---

# 3단계 AI agent 자유 사용 시험

1·2단계 스크립트가 정해 둔 흐름 밖에서 구 앱을 사람처럼 써 보고, 컷오버 뒤 v2가 그 앱에 이상 응답을 주는지 찾는다. agent는 앱을 쓰고 한 일을 남기기만 한다. PASS와 FAIL은 `cutover/explore/explore.sh finish`가 정한다.

## 지킬 것

- 판정을 바꾸지 않는다. `result.json`, `traffic-allowlist.tsv`를 고치지 않고, 이상 응답을 "괜찮다"고 보고하지 않는다. 결과의 해석은 `/cutover-triage`와 사람이 한다. 판정이 agent 판단에 기대면 시험을 다시 돌려도 같은 결과가 나온다고 말할 수 없다.
- 랩 단계를 바꾸지 않는다(`/phase/*`, `/reset`). 시험은 v2 위에서만 의미가 있고, reset은 다른 세션이 쓰는 랩 상태를 지운다.
- 로그인한 사용자(기본 rich)의 탈퇴와 로그아웃은 시험 끝에만 한다. 그 뒤로는 그 사용자로 볼 수 있는 것이 없다.
- 앱 밖(Play 스토어, 설정 앱)으로 나가면 바로 돌아온다. 외부 브라우저로 열리는 링크는 열리는 것까지만 본다.
- 한 일은 할 때마다 `explore.sh note`로 남긴다. 나중에 몰아서 쓰면 트래픽 시각과 맞춰 볼 수 없다.

## 준비

랩이 v2이고, 에뮬레이터에 lab 빌드 앱이 떠 있고 로그인되어 있어야 한다. 가장 쉬운 길은 2단계를 끝까지 돌리고 남겨 두는 것이다.

```bash
KEEP_RUNNING=1 CLIENTS=android cutover/run-all.sh   # 끝나면 랩은 v2, 에뮬레이터가 남는다
```

run-all 뒤 앱이 로그아웃돼 있을 수 있다(post 새 흐름이 rich 로 비밀번호 재설정을 해 본다). 시작 전에 화면을 찍어 로그인 상태를 본다. 로그아웃돼 있으면 rich 의 비밀번호는 `lab.sh persona rich password`가 아니라 `E2e<RUN_TAG>pw3`로 바뀌어 있을 수 있다(`RUN_TAG`는 그 회차의 `cutover-state/run-all/<시각>-<머신>/android/state.env`, 규칙은 `cutover/android/scripts/run-post-features.sh`의 `pw3`). 둘 중 되는 것으로 앱 로그인 화면에서 로그인한다. 다른 페르소나(예: friend)로 시험해도 된다.

이미 랩과 에뮬레이터가 있으면 `curl -s localhost:18081/status | jq -r .phase`가 `v2`인지만 본다. 강의평 탭과 테마 마켓 웹뷰를 쓰려면 웹뷰 서버가 떠 있어야 한다(run-all.sh는 끝날 때 내린다).

```bash
(cd cutover/web && node build/serve.mjs ev-web lab &) ; (cd cutover/web && node build/serve.mjs theme-market lab &)
```

앱 조작에 쓰는 것(에뮬레이터 이름은 `cutover/android/config.env`의 `EMU_PORT`, 기본 5584):

```bash
ADB="$HOME/Android/Sdk/platform-tools/adb -s emulator-5584"
$ADB exec-out screencap -p > /tmp/s.png        # 화면을 보고(Read로 이미지 열기)
cutover/android/scripts/ui.sh center '설정'    # 글자로 요소 중심 좌표 찾기
$ADB shell input tap 540 1200                  # 누르기
$ADB shell input text 'abc'                    # 글자 넣기(한글은 안 된다)
$ADB shell input keyevent 4                    # 뒤로
$ADB shell input swipe 540 1600 540 600 300    # 스크롤
cutover/android/scripts/lab.sh trigger notification persona=rich title=t message=m push=true   # 푸시 받기
```

랩 트리거(`notification`, `vacancy`, `friend-request`, `diary`, `deeplink`)는 `docs/cutover-e2e.md`의 "제어 API" 표에 있다.

## 순서

1. 시작한다. 사용자와 시간(분)을 사용자가 정하지 않았으면 rich, 25분이다.

   ```bash
   cutover/explore/explore.sh start rich 25
   ```

   찍힌 기록 디렉터리(`cutover-state/explore/<시각>/`)를 기억한다. 랩이 v2가 아니거나 앱이 없으면 여기서 멈추고 사용자에게 준비 상태를 알린다.

2. 무엇을 할지 고른다. `cutover/android/maestro/features/`의 흐름 이름이 2단계가 이미 하는 일이다. 그 밖을 먼저 한다. 화면마다 메뉴와 버튼을 끝까지 눌러 보고, 같은 기능을 다른 입구(서랍, 강의 상세, 검색 결과, 알림, 딥링크)로 들어가 본다. 예: 강의 상세의 리마인더와 색, 빈자리 알림 편집, 관심강좌, 친구 이름과 대표 시간표, 테마 만들기와 고르기, 시간표 설정, 화면 모드, 피드백 보내기, 푸시와 딥링크로 열리는 화면.

3. 쓰면서 한 일을 남긴다. 한 동작(또는 한 화면에서 한 묶음)마다:

   ```bash
   cutover/explore/explore.sh note '강의 상세에서 강의 색 바꾸기(SNUTT 7)' '색이 바로 바뀌고 오류 없음' lecture-color
   ```

   세 번째 인자를 주면 지금 화면을 찍어 붙인다. 오류 화면, 빈 화면, 이상한 값이 보이면 꼭 찍는다. "본 것"에는 화면에 보인 것만 적고 판정(PASS, 회귀 등)은 적지 않는다.

4. 중간에 트래픽을 본다. 이상 응답이 보이면 그 화면 주변을 더 써서 어떤 동작이 그 요청을 내는지 좁힌다.

   ```bash
   mark=$(jq -r .mark cutover-state/explore/<시각>/session.json)
   curl -s "localhost:18081/traffic/summary?phase=v2&since=$mark" | jq '.groups[] | select(.client|startswith("android/")) | {serverErrors, notServed, authErrors, otherClientErrors}'
   cutover/explore/explore.sh status     # 지난 시간
   ```

5. 정한 시간이 지나면 끝낸다.

   ```bash
   cutover/explore/explore.sh finish; echo "exit=$?"
   ```

   종료 코드 0 = PASS, 1 = FAIL, 2 = 판정할 수 없음(앱 요청 0건이고 크래시도 없음, 랩이나 에뮬레이터 없음). 2이면 진행 중 표시가 남으므로, 고쳐서 `finish`를 다시 하거나 `explore.sh abort`로 접는다. 결과는 `result.json`에 있고 대시보드 test case `l3:android`에 보인다. 2이면 원인(랩, 에뮬레이터, 앱 요청이 랩으로 가지 않음)을 사용자에게 알리고 다시 시작할지 묻는다.

6. 사용자에게 알린다: 판정, 요청 수, 판정에 걸린 이상 응답과 크래시(`result.json`의 `findings`에서 `allowed`가 없는 것, `crashes`), 판정 밖 4xx(`otherClientErrors`), 해 본 것 수와 대표적인 것, 기록 디렉터리. FAIL이면 `/cutover-triage`로 `l3:android`의 중요도와 원인을 채울지 묻는다.
