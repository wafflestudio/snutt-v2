#!/usr/bin/env bash
# 출시 커밋을 설정만 바꿔 출시본과 같은 liveRelease(R8, 축소, BuildConfig.DEBUG=false) APK 로 빌드한다.
# 앱 소스 코드와 Gradle 스크립트는 건드리지 않는다.
#
# 사용법: build-app.sh [ref]          (기본 APP_REF. 예: d81abb79, origin/release-3.13.3)
# 결과:   .build/apk/snutt-<versionName>.apk, .build/apk/snutt-<versionName>.build-info.txt
#
# 출시본과 다른 점(build-info 에도 남긴다):
#   - 서명: 이 스크립트가 만든 테스트 키(.build/signing). 앱의 release signingConfig 가 읽는 경로(app/keystore/android.jks)와
#     환경 변수(SIGNING_*)로 넣는다. 출시 키가 아니라 Play 설치본 위에 덮어 설치할 수 없다.
#   - app/src/live/ 설정(gitignore 된 운영 설정 복사본)에서 api_server, api_key, review_base_url, theme_market_base_url 만 랩 값으로
#   - app/src/liveRelease/ 오버레이(overlay/): 랩 호스트 평문 허용 networkSecurityConfig, Firebase Analytics/Crashlytics 수집 끔
#   - Crashlytics 매핑 파일 업로드 태스크 제외(-x)
# debug 빌드는 쓰지 않는다: BuildConfig.DEBUG 일 때만 도는 네트워크 로그 인터셉터(NetworkLogger.createNewNetworkLog)가
# 랩 down 의 평문 503 본문을 JSON 으로 읽다가 OkHttp 스레드에서 죽어 앱이 꺼진다(출시본에는 없는 동작).
# 앱 데이터 확인(토큰)은 run-as 대신 root 가 되는 google_apis 에뮬레이터 이미지로 한다(emu.sh).
source "$(dirname "${BASH_SOURCE[0]}")/common.sh"
load_config
require git python3 curl jq perl

REF="${1:-${APP_REF:?APP_REF}}"
SRC="$BUILD_DIR/src"
APK_DIR="$BUILD_DIR/apk"
mkdir -p "$APK_DIR"

[[ -n "${JAVA_HOME_ANDROID:-}" ]] || die "JDK 를 찾지 못했다. JAVA_HOME_ANDROID(17 이상)를 준다"
[[ -d "${APP_CONFIG_SRC:?APP_CONFIG_SRC 가 필요하다(snutt-android 의 app/src/live: google-services.json, res/values/strings.xml)}/res/values" && -f "$APP_CONFIG_SRC/google-services.json" ]] \
  || die "APP_CONFIG_SRC 에 google-services.json, res/values/strings.xml 이 없다: $APP_CONFIG_SRC"

if [[ ! -d "$SRC/.git" ]]; then
  log "clone $APP_REPO -> $SRC"
  git clone --quiet "$APP_REPO" "$SRC"
fi
# APP_REPO 가 로컬 클론이면 그 클론의 원격 추적 브랜치(origin/release-*)도 가져온다.
git -C "$SRC" fetch --quiet origin '+refs/heads/*:refs/remotes/origin/*' '+refs/remotes/origin/*:refs/remotes/origin/*' 2>/dev/null \
  || git -C "$SRC" fetch --quiet origin '+refs/heads/*:refs/remotes/origin/*' || log "fetch 실패(로컬에 있는 커밋으로 진행)"
git -C "$SRC" checkout --quiet --force --detach "$REF"
# 이전 빌드의 설정·오버레이·키를 지운다(앱 저장소에서 gitignore 이거나 없는 경로).
rm -rf "$SRC/app/src/live" "$SRC/app/src/liveDebug" "$SRC/app/src/liveRelease" "$SRC/app/keystore"
git -C "$SRC" status --porcelain --untracked-files=no | grep -q . && die "체크아웃에 추적 파일 변경이 있다: $SRC"
COMMIT="$(git -C "$SRC" rev-parse HEAD)"
VERSION="$(sed -n 's/^snuttVersionName=//p' "$SRC/version.properties")"
log "ref=$REF commit=$COMMIT version=$VERSION"

# ---- 설정(app/src/live) ----
mkdir -p "$SRC/app/src/live"
cp -r "$APP_CONFIG_SRC/res" "$SRC/app/src/live/res"
cp "$APP_CONFIG_SRC/google-services.json" "$SRC/app/src/live/google-services.json"
API_KEY="${LAB_API_KEY:-}"
if [[ -z "$API_KEY" ]]; then
  API_KEY="$(curl -fsS --max-time 5 "$LAB_CONTROL_URL/status" | jq -r '.apiKeys.android')" \
    || die "랩($LAB_CONTROL_URL)에서 API 키를 읽지 못했다. 랩을 띄우거나 LAB_API_KEY 를 준다"
fi
# 값은 출력하지 않는다.
API_SERVER="$APP_API_SERVER" API_KEY="$API_KEY" REVIEW="$APP_REVIEW_BASE_URL" THEME="$APP_THEME_MARKET_BASE_URL" \
python3 -I - "$SRC/app/src/live/res/values/strings.xml" <<'PY'
import os, re, sys
path = sys.argv[1]
text = open(path, encoding="utf-8").read()
want = {
    "api_server": os.environ["API_SERVER"],
    "api_key": os.environ["API_KEY"],
    "review_base_url": os.environ["REVIEW"],
    "theme_market_base_url": os.environ["THEME"],
}
for name, value in want.items():
    pattern = re.compile(r'(<string name="%s"[^>]*>)(.*?)(</string>)' % name, re.S)
    if not pattern.search(text):
        sys.exit("strings.xml 에 %s 가 없다" % name)
    text = pattern.sub(lambda m: m.group(1) + value + m.group(3), text, count=1)
if not want["api_server"].endswith("/"):
    sys.exit("api_server 는 / 로 끝나야 한다")
open(path, "w", encoding="utf-8").write(text)
PY

# ---- 오버레이(app/src/liveRelease) ----
mkdir -p "$SRC/app/src/liveRelease"
cp -r "$AND_E2E_DIR/overlay/." "$SRC/app/src/liveRelease/"

# ---- 테스트 서명 키 ----
KS="$BUILD_DIR/signing/cutover.jks"
if [[ ! -f "$KS" ]]; then
  mkdir -p "$(dirname "$KS")"
  "${JAVA_HOME_ANDROID:?}/bin/keytool" -genkeypair -keystore "$KS" -storepass cutover-e2e -keypass cutover-e2e \
    -alias cutover -keyalg RSA -keysize 2048 -validity 3650 -dname "CN=snutt cutover e2e" >/dev/null 2>&1
fi
mkdir -p "$SRC/app/keystore"; cp "$KS" "$SRC/app/keystore/android.jks"
export SIGNING_KEY_ALIAS=cutover SIGNING_KEY_PASSWORD=cutover-e2e SIGNING_STORE_PASSWORD=cutover-e2e

printf 'sdk.dir=%s\n' "$ANDROID_SDK" > "$SRC/local.properties"

# ---- 빌드 ----
need_mem 5 "android gradle build"
export JAVA_HOME="${JAVA_HOME_ANDROID:?}"
log "gradle assembleLiveRelease (Xmx=${GRADLE_XMX:-3g}, workers=${GRADLE_WORKERS:-4}, no daemon)"
(
  cd "$SRC"
  ./gradlew --no-daemon --max-workers="${GRADLE_WORKERS:-4}" \
    -Dorg.gradle.jvmargs="-Xmx${GRADLE_XMX:-3g} -XX:+UseParallelGC -Dfile.encoding=UTF-8" \
    -Pkotlin.compiler.execution.strategy=in-process \
    -Dorg.gradle.configuration-cache=false \
    :app:assembleLiveRelease -x uploadCrashlyticsMappingFileLiveRelease
)
apk_src="$SRC/app/build/outputs/apk/live/release/app-live-release.apk"
[[ -f "$apk_src" ]] || die "APK 가 없다: $apk_src"
apk="$APK_DIR/snutt-$VERSION.apk"
cp "$apk_src" "$apk"

info="$APK_DIR/snutt-$VERSION.build-info.txt"
{
  echo "version=$VERSION"
  echo "ref=$REF"
  echo "commit=$COMMIT"
  echo "variant=liveRelease"
  echo "applicationId=com.wafflestudio.snutt2.live"
  echo "apk_sha256=$(sha256 "$apk" | cut -d' ' -f1)"
  echo "built_at=$(date -u +%Y-%m-%dT%H:%M:%SZ)"
  echo "api_server=$APP_API_SERVER"
  echo "review_base_url=$APP_REVIEW_BASE_URL"
  echo "theme_market_base_url=$APP_THEME_MARKET_BASE_URL"
  echo "api_key_sha256_12=$(printf '%s' "$API_KEY" | sha256 | cut -c1-12)"
  echo "differences_from_store_build:"
  echo "  - same build type as store (liveRelease: R8 + resource shrink, not debuggable, BuildConfig.DEBUG=false); signed with a test key (.build/signing), not the store key"
  echo "  - app/src/live strings: api_server, api_key, review_base_url, theme_market_base_url replaced with lab values; other keys as in APP_CONFIG_SRC"
  echo "  - app/src/liveRelease overlay: networkSecurityConfig permitting cleartext to 10.0.2.2/localhost/127.0.0.1; firebase analytics+crashlytics collection disabled"
  echo "  - gradle: -x uploadCrashlyticsMappingFileLiveRelease (no mapping upload)"
  echo "  - app source code: unchanged (git status clean at $COMMIT)"
} > "$info"
log "APK: $apk"
log "info: $info"
