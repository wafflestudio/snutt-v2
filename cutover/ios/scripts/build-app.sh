#!/usr/bin/env bash
# 출시 태그를 설정만 바꿔 시뮬레이터용으로 빌드한다. 앱 소스는 고치지 않는다.
#
# 하는 일
#   1. IOS_REPO 의 IOS_TAG 를 깨끗한 디렉터리에 체크아웃
#   2. XCConfigs/Dev.xcconfig, Prod.xcconfig 생성 (랩 호스트, API 키, 웹뷰 호스트, 더미 소셜 키)
#   3. Firebase plist 자리표시자 생성 (구조만 유효)
#   4. 커밋된 스펙으로 OpenAPI 코드 생성 (스펙을 내려받지 않는다)
#   5. mise 로 태그가 고정한 Tuist 를 써서 install/generate
#   6. xcodebuild 로 iphonesimulator 빌드 (인증서 없이 ad-hoc "-" 서명)
#
# 출력: $IOS_BUILD_DIR/SNUTT.app, $IOS_BUILD_DIR/build-info.txt (IOS_BUILD_DIR 기본 $OUT_DIR/build)
#
# 맥에서 실행해 보지 못했다. README 의 "맥에서 먼저 확인할 것"을 볼 것.
source "$(dirname "${BASH_SOURCE[0]}")/common.sh"
load_config
require_macos
require git xcodebuild xcrun mise mint plutil

: "${IOS_REPO:?}" "${IOS_TAG:?}"
BUILD_CONFIGURATION="${BUILD_CONFIGURATION:-Prod}"
case "$BUILD_CONFIGURATION" in
  Prod) SCHEME="SNUTT Prod"; OPENAPI_ENV=prod ;;
  Dev)  SCHEME="SNUTT Dev";  OPENAPI_ENV=dev ;;
  *) die "BUILD_CONFIGURATION 은 Prod 또는 Dev" ;;
esac

WORK="$IOS_BUILD_DIR/src"
DERIVED="$IOS_BUILD_DIR/DerivedData"
mkdir -p "$IOS_BUILD_DIR"

# ---- 1. 체크아웃 ----
if [[ -d "$WORK/.git" ]]; then
  git -C "$WORK" fetch --tags --quiet origin || true
else
  rm -rf "$WORK"
  git clone --quiet --no-checkout "$IOS_REPO" "$WORK"
fi
git -C "$WORK" checkout --quiet --force "refs/tags/$IOS_TAG"
git -C "$WORK" clean -fdxq
COMMIT="$(git -C "$WORK" rev-parse HEAD)"
log "checked out $IOS_TAG ($COMMIT)"
cd "$WORK"

# ---- 도구 버전 확인 ----
# 태그의 배포 워크플로가 고정한 Xcode 버전과 현재 Xcode 를 비교한다.
WANT_XCODE="$(sed -n 's/^ *XCODE_VERSION: *"\{0,1\}\([0-9.]*\)"\{0,1\}.*/\1/p' .github/workflows/snutt-deploy.yml | head -1)"
HAVE_XCODE="$(xcodebuild -version | awk 'NR==1{print $2}')"
if [[ -n "$WANT_XCODE" && "$HAVE_XCODE" != "$WANT_XCODE"* ]]; then
  if [[ "${ALLOW_XCODE_MISMATCH:-0}" != 1 ]]; then
    die "태그는 Xcode $WANT_XCODE 로 배포됐는데 현재 Xcode 는 $HAVE_XCODE 다 (xcode-select 로 바꾸거나 ALLOW_XCODE_MISMATCH=1)"
  fi
  log "경고: Xcode $HAVE_XCODE (출시 빌드는 $WANT_XCODE)"
fi

# ---- 2. xcconfig ----
# Base.xcconfig 의 MARKETING_VERSION 은 태그에서도 낡은 값(4.3.3 태그에서 4.2.0)이다.
# 배포 레인(fastlane update_version)이 빌드 직전에 태그 버전으로 고치므로 여기서도 덮어써서 x-app-version 헤더를 맞춘다.
if [[ -z "${MARKETING_VERSION:-}" ]]; then
  MARKETING_VERSION="$(bash Scripts/parse_tag.sh "$IOS_TAG" | sed -n 's/^VERSION=//p' | tr -d '"')"
fi
[[ -n "$MARKETING_VERSION" ]] || die "MARKETING_VERSION 을 정할 수 없다"

if [[ -z "${API_KEY:-}" ]]; then
  API_KEY="$("$IOS_E2E_DIR/scripts/lab.sh" api-key)"
fi
[[ -n "$API_KEY" ]] || die "API_KEY 가 비었다"

TLS_HOST="${TLS_HOST:-localhost}"
API_HOST="$TLS_HOST:${API_TLS_PORT:-18443}"
SNUEV_HOST="$TLS_HOST:${SNUEV_TLS_PORT:-18444}"
THEME_HOST="$TLS_HOST:${THEME_TLS_PORT:-18445}"

# xcconfig 에서 // 는 주석이라 값에 쓸 수 없다. Info.plist 템플릿이 https:// 를 붙인다
# (Tuist/ProjectDescriptionHelpers/InfoPlist.swift: "API_SERVER_URL": "https://$(API_SERVER_URL)").
for v in "$API_HOST" "$SNUEV_HOST" "$THEME_HOST"; do
  [[ "$v" != *"//"* ]] || die "호스트 값에 // 를 쓸 수 없다: $v"
done

write_xcconfig() {
  cat > "$1" <<EOF
// cutover/ios/scripts/build-app.sh 가 생성. 커밋하지 않는다(.gitignore 대상).
#include "Base.xcconfig"

MARKETING_VERSION = $MARKETING_VERSION
CURRENT_PROJECT_VERSION = ${BUILD_NUMBER:-1}

PRODUCT_BUNDLE_IDENTIFIER = ${PRODUCT_BUNDLE_IDENTIFIER:-com.wafflestudio.snutt}
URL_SCHEME = ${URL_SCHEME:-snutt}

API_SERVER_URL = $API_HOST
API_KEY = $API_KEY
SNUEV_WEB_URL = $SNUEV_HOST
THEME_WEB_URL = $THEME_HOST

// 소셜 로그인은 시뮬레이터에서 쓰지 않는다. SDK 초기화가 죽지 않을 모양의 더미 값.
KAKAO_APP_KEY = 00000000000000000000000000000000
GOOGLE_CLIENT_ID = 000000000000-cutovere2e.apps.googleusercontent.com
GOOGLE_REVERSED_CLIENT_ID = com.googleusercontent.apps.000000000000-cutovere2e
FACEBOOK_APP_ID = 000000000000000
FACEBOOK_DISPLAY_NAME = SNUTT
FACEBOOK_CLIENT_TOKEN = 00000000000000000000000000000000
EOF
}
write_xcconfig XCConfigs/Prod.xcconfig
write_xcconfig XCConfigs/Dev.xcconfig

# ---- 3. Firebase plist 자리표시자 ----
# 없으면 DEBUG 에서 assertionFailure (SNUTT/Sources/AppDelegate+ThirdPartySDKs.swift configureFirebase).
# FirebaseApp.configure 는 GOOGLE_APP_ID 형식을 검사하므로 형식만 맞춘다. 실제 프로젝트와 연결되지 않는다.
write_firebase_plist() {
  cat > "$1" <<EOF
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
  <key>API_KEY</key><string>AIzaSyA00000000000000000000000000000000</string>
  <key>GCM_SENDER_ID</key><string>000000000000</string>
  <key>PLIST_VERSION</key><string>1</string>
  <key>BUNDLE_ID</key><string>${PRODUCT_BUNDLE_IDENTIFIER:-com.wafflestudio.snutt}</string>
  <key>PROJECT_ID</key><string>snutt-cutover-e2e</string>
  <key>STORAGE_BUCKET</key><string>snutt-cutover-e2e.appspot.com</string>
  <key>IS_ADS_ENABLED</key><false/>
  <key>IS_ANALYTICS_ENABLED</key><false/>
  <key>IS_APPINVITE_ENABLED</key><false/>
  <key>IS_GCM_ENABLED</key><true/>
  <key>IS_SIGNIN_ENABLED</key><false/>
  <key>GOOGLE_APP_ID</key><string>1:000000000000:ios:0000000000000000000000</string>
</dict>
</plist>
EOF
  plutil -lint "$1" >/dev/null
}
write_firebase_plist SNUTT/Resources/GoogleServiceDebugInfo.plist
write_firebase_plist SNUTT/Resources/GoogleServiceReleaseInfo.plist

# ---- 4. OpenAPI 코드 생성 ----
# 배포 레인은 `just openapi-prod` = OpenAPIDownloader.swift + OpenAPIGenerator.sh 를 돈다.
# OpenAPIDownloader 는 OpenAPI/openapi-<env>.json 이 이미 있으면 내려받지 않고 후처리(validated)만 한다.
# 그래서 커밋된 스펙이 있는지 먼저 확인하고 같은 스크립트를 그대로 부른다. 스펙이 없으면 라이브 서버에서
# 받게 되므로 실패시킨다.
for spec in "OpenAPI/openapi-$OPENAPI_ENV.json" "OpenAPI/openapi-ev-$OPENAPI_ENV.json"; do
  [[ -f "$spec" ]] || die "커밋된 스펙이 없다: $spec (내려받기를 피하려고 중단)"
done
SPEC_SHA_BEFORE="$(shasum -a 256 "OpenAPI/openapi-$OPENAPI_ENV.json" | cut -c1-16)"
swift Scripts/OpenAPIDownloader.swift "$OPENAPI_ENV"
# 생성기 버전은 저장소가 고정하지 않는다(`mint run apple/swift-openapi-generator`).
# OPENAPI_GENERATOR_VERSION 을 주면 그 버전을 먼저 설치해 둔다. 주지 않으면 출시 때처럼 mint 가 고른다.
if [[ -n "${OPENAPI_GENERATOR_VERSION:-}" ]]; then
  mint install "apple/swift-openapi-generator@$OPENAPI_GENERATOR_VERSION"
fi
bash Scripts/OpenAPIGenerator.sh "$OPENAPI_ENV"
GEN_VERSION="$(mint run apple/swift-openapi-generator swift-openapi-generator --version 2>/dev/null | tail -1 || echo unknown)"

# ---- 5. Tuist ----
# 체크아웃한 태그의 .mise.toml 을 신뢰 목록에 넣는다(mise 는 처음 보는 설정 파일을 거부한다).
export MISE_TRUSTED_CONFIG_PATHS="$WORK${MISE_TRUSTED_CONFIG_PATHS:+:$MISE_TRUSTED_CONFIG_PATHS}"
mise trust "$WORK/.mise.toml" >/dev/null 2>&1 || true
mise install
mise exec -- tuist install
mise exec -- tuist generate --no-open
TUIST_VERSION="$(mise exec -- tuist version 2>/dev/null || echo unknown)"

# ---- 6. 시뮬레이터 빌드 ----
# 인증서 없이 ad-hoc("-") 서명한다. 서명을 아예 끄면(CODE_SIGNING_ALLOWED=NO) 엔타이틀먼트가 빠져
# 시뮬레이터에서 키체인 쓰기가 실패할 수 있고, 그러면 토큰 저장(AuthKeychainRepository)이 깨진다.
rc=0
xcodebuild \
  -workspace SNUTT.xcworkspace \
  -scheme "$SCHEME" \
  -configuration "$BUILD_CONFIGURATION" \
  -sdk iphonesimulator \
  -destination 'generic/platform=iOS Simulator' \
  -derivedDataPath "$DERIVED" \
  ARCHS="${SIM_ARCHS:-arm64}" ONLY_ACTIVE_ARCH=NO \
  CODE_SIGN_IDENTITY=- CODE_SIGN_STYLE=Manual DEVELOPMENT_TEAM= PROVISIONING_PROFILE_SPECIFIER= \
  build > "$IOS_BUILD_DIR/xcodebuild.log" 2>&1 || rc=$?
grep -E '^(\*\*|.*error:)' "$IOS_BUILD_DIR/xcodebuild.log" | tail -20 >&2 || true
[[ "$rc" == 0 ]] || die "xcodebuild 실패 (로그: $IOS_BUILD_DIR/xcodebuild.log)"

APP="$(find "$DERIVED/Build/Products" -maxdepth 2 -name 'SNUTT.app' -path "*${BUILD_CONFIGURATION}-iphonesimulator*" | head -1)"
[[ -n "$APP" ]] || die "SNUTT.app 을 찾지 못했다"
rm -rf "$IOS_BUILD_DIR/SNUTT.app"
cp -R "$APP" "$IOS_BUILD_DIR/SNUTT.app"

# 빌드 결과가 의도대로인지 Info.plist 로 확인한다.
INFO="$IOS_BUILD_DIR/SNUTT.app/Info.plist"
for k in CFBundleIdentifier CFBundleShortVersionString API_SERVER_URL SNUEV_WEB_URL THEME_WEB_URL; do
  log "Info.plist $k = $(/usr/libexec/PlistBuddy -c "Print :$k" "$INFO")"
done
[[ "$(/usr/libexec/PlistBuddy -c 'Print :API_SERVER_URL' "$INFO")" == "https://$API_HOST" ]] || die "API_SERVER_URL 이 예상과 다르다"

cat > "$IOS_BUILD_DIR/build-info.txt" <<EOF
tag=$IOS_TAG
commit=$COMMIT
configuration=$BUILD_CONFIGURATION
marketing_version=$MARKETING_VERSION
xcode=$HAVE_XCODE (deploy workflow pins $WANT_XCODE)
tuist=$TUIST_VERSION
openapi_generator=$GEN_VERSION
openapi_spec_sha256_16=$SPEC_SHA_BEFORE
api_server_url=https://$API_HOST
api_key_sha256_12=$(printf '%s' "$API_KEY" | shasum -a 256 | cut -c1-12)
EOF
log "built $IOS_BUILD_DIR/SNUTT.app"
