#!/usr/bin/env bash
# 배포된 ref 를 체크아웃해 운영과 같은 방식으로 프로덕션 빌드한다.
# 바꾸는 값은 API 주소·API 키, 그리고 Truffle 전송 차단뿐이다.
#
#   build.sh <webclient|ev-web|theme-market|all> [lab|mock]
#
# lab  : API 를 LAB_API_URL(기본 http://localhost:18080)로 향하게 빌드
# mock : 앱 자체 mock 모드(webclient build:mock, ev-web APP_ENV=test).
#        theme-market 은 mock 모드가 없어 STUB_API_URL(기본 http://localhost:18090)의 스텁을 본다.
set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT="$(dirname "$HERE")"
BUILD="$ROOT/.build"
source "$HERE/refs.sh"

APP="${1:?app: webclient|ev-web|theme-market|all}"
VARIANT="${2:-lab}"
LAB_API_URL="${LAB_API_URL:-http://localhost:18080}"
STUB_API_URL="${STUB_API_URL:-http://localhost:18090}"
YARN1="yarn@1.22.22"

[[ "$VARIANT" == lab || "$VARIANT" == mock ]] || { echo "variant: lab|mock" >&2; exit 2; }
mkdir -p "$BUILD/out"

# 맥에는 sha256sum 이 없다.
sha256() { if command -v sha256sum >/dev/null 2>&1; then sha256sum "$@"; else shasum -a 256 "$@"; fi; }
with_node() { local v="$1"; shift; fnm exec --using="$v" -- "$@"; }

# lab 빌드에 넣을 API 키. 주지 않으면 랩 컨트롤 API(/status)에서 읽는다.
lab_api_key() {
  if [[ -n "${LAB_API_KEY:-}" ]]; then echo "$LAB_API_KEY"; return; fi
  node "$HERE/lab-api-key.mjs" web
}

checkout() { # <dir> <repo> <ref>
  local dir="$1" repo="$2" ref="$3"
  if [[ ! -d "$dir/.git" ]]; then git clone -q "$repo" "$dir"; fi
  git -C "$dir" rev-parse -q --verify "$ref^{commit}" >/dev/null 2>&1 || git -C "$dir" fetch -q --tags origin
  git -C "$dir" checkout -q --detach "$ref"
  git -C "$dir" reset -q --hard "$ref"
}

write_info() { # <app> <srcdir> <ref> <node major> <api url> [빌드에 넣은 api key]
  local app="$1" src="$2" ref="$3" nodev="$4" api="$5" key="${6:-}"
  # 키 자체는 남기지 않고 앞 12자리 해시만 남긴다. stage.mjs 가 랩의 키와 같은지 확인한다.
  local keysha=""
  [[ -n "$key" ]] && keysha="$(printf %s "$key" | sha256 | cut -c1-12)"
  cat > "$BUILD/out/$app-$VARIANT.json" <<JSON
{
  "app": "$app",
  "variant": "$VARIANT",
  "ref": "$ref",
  "commit": "$(git -C "$src" rev-parse HEAD)",
  "node": "$(with_node "$nodev" node -v)",
  "apiUrl": "$api",
  "apiKeySha": "$keysha",
  "builtAt": "$(date -u +%Y-%m-%dT%H:%M:%SZ)"
}
JSON
}

build_webclient() {
  local src="$BUILD/webclient-src" app="$BUILD/webclient-src/apps/snutt-webclient" out="$BUILD/out/webclient-$VARIANT"
  checkout "$src" "$SNUTT_FRONTEND_REPO" "$WEBCLIENT_REF"
  (cd "$app" && with_node "$WEBCLIENT_NODE" npx -y "$YARN1" install --frozen-lockfile --non-interactive)
  local api key=""
  if [[ "$VARIANT" == mock ]]; then
    api="(msw)"
    (cd "$app" && with_node "$WEBCLIENT_NODE" npx -y "$YARN1" build:mock)
  else
    api="$LAB_API_URL"
    # 배포 workflow(deploy-snutt-webclient-prod.yml)와 같은 명령. .env.prod 의 VITE_BASE_URL 만 환경변수로 덮는다.
    # VITE_TRUFFLE_API_KEY 는 주지 않는다. 그래도 클라이언트는 전송을 시도하므로 테스트가 truffle 호스트를 막고 횟수를 센다.
    key="$(lab_api_key)"
    (cd "$app" && VITE_BASE_URL="$LAB_API_URL" VITE_API_KEY="$key" \
      VITE_GIT_SHA="$(git -C "$src" rev-parse HEAD)" VITE_GIT_TAG="$WEBCLIENT_REF" \
      with_node "$WEBCLIENT_NODE" npx -y "$YARN1" build:prod)
  fi
  rm -rf "$out" && cp -r "$app/dist" "$out"
  write_info webclient "$src" "$WEBCLIENT_REF" "$WEBCLIENT_NODE" "$api" "$key"
}

build_ev_web() {
  local src="$BUILD/ev-web-src" yarn=".yarn/releases/yarn-4.2.2.cjs"
  checkout "$src" "$SNUTT_EV_WEB_REPO" "$EV_WEB_REF"
  cd "$src"
  with_node "$EV_WEB_NODE" node "$yarn" install --immutable
  local api
  # Dockerfile: .env.<APP_ENV> 를 .env.production 으로 복사한 뒤 NODE_ENV=production 으로 빌드
  if [[ "$VARIANT" == mock ]]; then
    api="(msw)"
    cp .env.test .env.production
  else
    api="$LAB_API_URL"
    sed -e "s#https://snutt-api.wafflestudio.com#$LAB_API_URL#g" \
        -e "s#^NEXT_PUBLIC_ENABLE_TRUFFLE=.*#NEXT_PUBLIC_ENABLE_TRUFFLE=false#" .env.prod > .env.production
  fi
  {
    echo "NEXT_PUBLIC_SNUTT_ASSETS_URL=https://dn04mybwr5t2y.cloudfront.net"
    echo "NEXT_PUBLIC_GIT_SHA=$(git rev-parse HEAD)"
    echo "NEXT_PUBLIC_GIT_TAG=$EV_WEB_REF"
  } > .env
  rm -rf .next
  NODE_ENV=production NEXT_TELEMETRY_DISABLED=1 with_node "$EV_WEB_NODE" node "$yarn" build
  rm -rf ".next-$VARIANT" && mv .next ".next-$VARIANT"
  cp .env.production ".env.production.$VARIANT.built"
  git checkout -q .env
  write_info ev-web "$src" "$EV_WEB_REF" "$EV_WEB_NODE" "$api"
}

build_theme_market() {
  local src="$BUILD/theme-market-src" app="$BUILD/theme-market-app"
  checkout "$src" "$SNUTT_FRONTEND_REPO" "$THEME_MARKET_REF"
  # 배포 workflow 처럼 apps/theme-market 만 떼어 루트 yarn.lock 을 복사해 넣고 단독으로 설치·빌드한다.
  mkdir -p "$app"
  find "$app" -mindepth 1 -maxdepth 1 ! -name node_modules ! -name '.next-*' -exec rm -rf {} +
  cp -a "$src/apps/theme-market/." "$app/"
  cp "$src/yarn.lock" "$app/yarn.lock"
  cd "$app"
  local api key
  if [[ "$VARIANT" == mock ]]; then api="$STUB_API_URL"; key="stub"; else api="$LAB_API_URL"; key="$(lab_api_key)"; fi
  sed -e "s#https://snutt-api.wafflestudio.com#$api#g" .env.prod > .env
  echo "NEXT_PUBLIC_API_KEY=$key" >> .env
  with_node "$THEME_MARKET_NODE" npx -y "$YARN1" install --non-interactive
  rm -rf .next
  NEXT_TELEMETRY_DISABLED=1 with_node "$THEME_MARKET_NODE" npx -y "$YARN1" build
  rm -rf ".next-$VARIANT" && mv .next ".next-$VARIANT"
  cp .env ".env.$VARIANT.built"
  write_info theme-market "$src" "$THEME_MARKET_REF" "$THEME_MARKET_NODE" "$api" "$( [[ "$VARIANT" == lab ]] && echo "$key" )"
}

case "$APP" in
  webclient) build_webclient ;;
  ev-web) build_ev_web ;;
  theme-market) build_theme_market ;;
  all) (build_webclient); (build_ev_web); (build_theme_market) ;;
  *) echo "unknown app: $APP" >&2; exit 2 ;;
esac
echo "built $APP ($VARIANT)"
