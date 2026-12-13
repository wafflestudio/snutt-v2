#!/usr/bin/env bash
# 앱 데이터 확인과 페르소나별 보관/복원. 출시 빌드라 run-as 가 안 되어 에뮬레이터 adb root 로 접근한다(emu.sh).
# 에뮬레이터 하나에 앱 설치 하나라 세션은 한 번에 하나다. pre 에서 페르소나마다 로그인한 뒤 앱 데이터 디렉터리를 통째로
# 보관하고, down/post 에서 그대로 되돌려 "그 사용자의 휴대폰" 상태를 만든다. APK 는 다시 설치하지 않는다.
#
# 사용법:
#   appstate.sh token                 저장된 토큰: "present sha256:<12자>" | "empty" | "missing"(prefs 파일 없음)
#   appstate.sh token-of <persona>    랩이 아는 그 페르소나 v1 토큰의 같은 해시(비교용)
#   appstate.sh assert-token <persona>  저장된 토큰이 그 페르소나의 v1 토큰과 같으면 0
#   appstate.sh save <name>           앱 정지 후 /data/data/<app> 를 .build/state/<name>.tar 로(토큰이 들어 있어 git 밖)
#   appstate.sh restore <name>        앱 정지 후 데이터 디렉터리를 비우고 그 tar 로 되돌린다
#   appstate.sh inject-token <persona>  앱 데이터를 지우고 그 페르소나의 v1 토큰과 사용자 id 만 SharedPreferences 에 넣는다.
#                                     로컬 로그인이 없는 소셜 전용 사용자의 "로그인해 둔 휴대폰" 상태를 만든다(앱은 소셜 SDK 토큰 없이
#                                     x-access-token 만으로 API 를 부른다). 형식은 PrefStorageImpl: 토큰은 문자열 그대로, 사용자 id 는 {"value":..} JSON.
#   appstate.sh stop                  am force-stop
#   appstate.sh pid                   앱 프로세스 pid (없으면 빈 값)
#   appstate.sh logcat <file>         지금까지의 logcat 중 앱 관련 줄(앱 pid, AndroidRuntime, ActivityManager)을 파일로
source "$(dirname "${BASH_SOURCE[0]}")/common.sh"
load_config

STATE_DIR="$BUILD_DIR/state"
DATA="/data/data/$APP_ID"
PREFS="$DATA/shared_prefs/com.wafflestudio.snutt2.live_preferences.xml"   # SNUTTStorage.DOMAIN_SCOPE_LOGIN

hash12() { printf '%s' "$1" | sha256sum | cut -c1-12; }

stored_token() {
  local xml
  xml="$(adbs exec-out cat "$PREFS" 2>/dev/null || true)"
  if [[ -z "$xml" || "$xml" == *"No such file"* ]]; then echo missing; return; fi
  python3 -I -c '
import sys, re, html, hashlib
xml = sys.stdin.read()
m = re.search(r"<string name=\"pref_key_x_access_token\">(.*?)</string>", xml, re.S)
if not m: print("empty"); sys.exit()
v = html.unescape(m.group(1)).strip()
if v.startswith("\"") and v.endswith("\""): v = v[1:-1]
print("present sha256:" + hashlib.sha256(v.encode()).hexdigest()[:12] if v else "empty")
' <<<"$xml"
}

case "${1:-}" in
  token) stored_token ;;
  token-of) echo "present sha256:$(hash12 "$("$AND_E2E_DIR/scripts/lab.sh" persona "${2:?persona}" token)")" ;;
  assert-token)
    got="$(stored_token)"; want="$("$0" token-of "${2:?persona}")"
    if [[ "$got" == "$want" ]]; then log "token ok (${2}): $got"; else log "token MISMATCH (${2}): stored=$got lab=$want"; exit 1; fi ;;
  save)
    name="${2:?name}"; mkdir -p "$STATE_DIR"
    adbs shell am force-stop "$APP_ID"
    adbs exec-out "cd $DATA && tar cf - --exclude=./cache --exclude=./code_cache ." > "$STATE_DIR/$name.tar"
    [[ -s "$STATE_DIR/$name.tar" ]] || die "보관 실패: $name"
    log "app state saved: $name ($(du -h "$STATE_DIR/$name.tar" | cut -f1))"
    ;;
  restore)
    name="${2:?name}"; f="$STATE_DIR/$name.tar"
    [[ -s "$f" ]] || die "보관본이 없다: $f"
    adbs shell am force-stop "$APP_ID"
    uid="$(adbs shell stat -c %u "$DATA" | tr -d '\r')"
    adbs shell "cd $DATA && find . -mindepth 1 -maxdepth 1 ! -name lib ! -name cache ! -name code_cache -exec rm -rf {} +"
    adbs exec-in sh -c "cd $DATA && tar xf -" < "$f"
    # 소유자와 SELinux 레이블을 앱 것으로 되돌린다(root 로 풀었으므로)
    adbs shell "chown -R $uid:$uid $DATA && restorecon -R $DATA" >/dev/null 2>&1
    log "app state restored: $name"
    ;;
  inject-token)
    persona="${2:?persona}"
    token="$("$AND_E2E_DIR/scripts/lab.sh" persona "$persona" token)"; uidv1="$("$AND_E2E_DIR/scripts/lab.sh" persona "$persona" userId)"
    [[ -n "$token" && -n "$uidv1" ]] || die "$persona 의 토큰/사용자 id 가 없다"
    adbs shell pm clear "$APP_ID" >/dev/null
    "$AND_E2E_DIR/scripts/emu.sh" locale
    adbs shell pm grant "$APP_ID" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true
    uid="$(adbs shell stat -c %u "$DATA" | tr -d '\r')"
    tmp="$(mktemp)"
    python3 -I - "$token" "$uidv1" > "$tmp" <<'PY'
import sys, html, json
token, uid = sys.argv[1], sys.argv[2]
q = lambda v: html.escape(json.dumps(v), quote=True)
print("<?xml version='1.0' encoding='utf-8' standalone='yes' ?>")
print("<map>")
print('    <string name="pref_key_x_access_token">%s</string>' % html.escape(token, quote=True))
print('    <string name="pref_key_user_id">%s</string>' % q({"value": uid}))
print("</map>")
PY
    adbs shell "mkdir -p $DATA/shared_prefs"
    adbs exec-in sh -c "cat > $PREFS" < "$tmp"; rm -f "$tmp"
    adbs shell "chown -R $uid:$uid $DATA/shared_prefs && restorecon -R $DATA" >/dev/null 2>&1
    log "token injected for $persona: $(stored_token)"
    ;;
  stop) adbs shell am force-stop "$APP_ID" ;;
  pid) adbs shell pidof "$APP_ID" 2>/dev/null | tr -d '\r' || true ;;
  logcat)
    out="${2:?file}"; mkdir -p "$(dirname "$out")"
    adbs logcat -d -v threadtime > "$out.all" 2>/dev/null || true
    # 앱 pid 는 단계 중 바뀌므로 패키지 이름·앱 태그로 거른다. 원본도 남긴다(.all).
    grep -E "$APP_ID|AndroidRuntime|okhttp|OkHttp|SNUTT|snutt|FATAL" "$out.all" > "$out" || true
    ;;
  *) sed -n '2,16p' "$0"; exit 2 ;;
esac
