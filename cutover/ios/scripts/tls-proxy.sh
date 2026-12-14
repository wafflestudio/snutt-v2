#!/usr/bin/env bash
# 맥 위의 로컬 TLS 종단 프록시와 테스트 전용 CA.
#
# 왜 필요한가: 출시 앱의 Info.plist 템플릿은 API_SERVER_URL 앞에 https:// 를 고정으로 붙이고
# ATS 예외가 없다(Tuist/ProjectDescriptionHelpers/InfoPlist.swift). 랩은 평문 HTTP(18080) 이므로
# 시뮬레이터가 믿는 인증서로 HTTPS 를 받아 랩으로 넘겨 줄 무언가가 필요하다.
#
# 선택한 방식: 테스트 전용 루트 CA 를 만들고, 그 CA 로 서명한 인증서를 Caddy 가 내놓으며,
# CA 는 `xcrun simctl keychain <udid> add-root-cert` 로 시뮬레이터에만 넣는다.
# 앱 바이너리와 Info.plist 는 출시본과 같다(ATS 도 그대로 켜져 있다).
# 대안(Info.plist 템플릿을 http:// 와 NSAllowsArbitraryLoads 로 고치기)은 README 에 비교해 두었다.
#
# 사용법:
#   tls-proxy.sh certs              CA 와 서버 인증서 생성(이미 있으면 재사용)
#   tls-proxy.sh start              Caddy 를 백그라운드로 띄운다
#   tls-proxy.sh stop
#   tls-proxy.sh install-ca <udid>  시뮬레이터에 CA 를 넣는다(부팅된 상태여야 한다)
#   tls-proxy.sh check              https://$TLS_HOST:$API_TLS_PORT 로 CA 를 써서 요청해 본다
source "$(dirname "${BASH_SOURCE[0]}")/common.sh"
load_config
require_macos
require openssl curl

# 실행마다 OUT_DIR 이 바뀌어도 CA 와 떠 있는 Caddy 가 같도록 빌드 디렉터리 쪽에 둔다.
TLS_DIR="$IOS_BUILD_DIR/tls"
TLS_HOST="${TLS_HOST:-localhost}"
API_TLS_PORT="${API_TLS_PORT:-18443}"
SNUEV_TLS_PORT="${SNUEV_TLS_PORT:-18444}"
THEME_TLS_PORT="${THEME_TLS_PORT:-18445}"
mkdir -p "$TLS_DIR"

make_certs() {
  if [[ -f "$TLS_DIR/ca.pem" && -f "$TLS_DIR/server.pem" ]]; then
    log "인증서 재사용: $TLS_DIR"; return
  fi
  # 루트 CA. 이 키는 이 디렉터리 밖으로 나가지 않는다.
  openssl req -x509 -new -newkey rsa:2048 -nodes -sha256 -days 365 \
    -subj "/CN=SNUTT cutover e2e test CA" \
    -addext "basicConstraints=critical,CA:TRUE" \
    -addext "keyUsage=critical,keyCertSign,cRLSign" \
    -keyout "$TLS_DIR/ca.key" -out "$TLS_DIR/ca.pem"
  # 서버 인증서. iOS 는 SAN, serverAuth EKU, 825일 이하 유효기간을 요구한다.
  openssl req -new -newkey rsa:2048 -nodes -sha256 \
    -subj "/CN=$TLS_HOST" -keyout "$TLS_DIR/server.key" -out "$TLS_DIR/server.csr"
  cat > "$TLS_DIR/server.ext" <<EOF
basicConstraints=CA:FALSE
keyUsage=critical,digitalSignature,keyEncipherment
extendedKeyUsage=serverAuth
subjectAltName=DNS:$TLS_HOST,DNS:localhost,IP:127.0.0.1
EOF
  openssl x509 -req -in "$TLS_DIR/server.csr" -CA "$TLS_DIR/ca.pem" -CAkey "$TLS_DIR/ca.key" \
    -CAcreateserial -days 365 -sha256 -extfile "$TLS_DIR/server.ext" -out "$TLS_DIR/server.pem"
  log "인증서 생성: $TLS_DIR"
}

site() {
  local port="$1" upstream="$2"
  [[ -n "$upstream" ]] || return 0
  cat <<EOF
https://$TLS_HOST:$port {
	tls $TLS_DIR/server.pem $TLS_DIR/server.key
	reverse_proxy $upstream {
		header_up Host {upstream_hostport}
	}
}
EOF
}

write_caddyfile() {
  : "${LAB_API_UPSTREAM:?LAB_API_UPSTREAM 이 필요하다}"
  {
    printf '{\n\tauto_https off\n\tadmin off\n}\n'
    site "$API_TLS_PORT" "$LAB_API_UPSTREAM"
    site "$SNUEV_TLS_PORT" "${LAB_SNUEV_WEB_UPSTREAM:-}"
    site "$THEME_TLS_PORT" "${LAB_THEME_WEB_UPSTREAM:-}"
  } > "$TLS_DIR/Caddyfile"
}

cmd="${1:-}"; shift || true
case "$cmd" in
  certs) make_certs ;;
  start)
    require caddy
    make_certs
    write_caddyfile
    if [[ -f "$TLS_DIR/caddy.pid" ]] && kill -0 "$(cat "$TLS_DIR/caddy.pid")" 2>/dev/null; then
      log "caddy 이미 실행 중"; exit 0
    fi
    caddy run --config "$TLS_DIR/Caddyfile" --adapter caddyfile > "$TLS_DIR/caddy.log" 2>&1 &
    echo $! > "$TLS_DIR/caddy.pid"
    sleep 2
    kill -0 "$(cat "$TLS_DIR/caddy.pid")" || die "caddy 가 뜨지 않았다: $TLS_DIR/caddy.log"
    log "caddy started (pid $(cat "$TLS_DIR/caddy.pid"))"
    ;;
  stop)
    [[ -f "$TLS_DIR/caddy.pid" ]] && kill "$(cat "$TLS_DIR/caddy.pid")" 2>/dev/null || true
    rm -f "$TLS_DIR/caddy.pid"
    ;;
  install-ca)
    udid="${1:?udid}"
    make_certs
    xcrun simctl keychain "$udid" add-root-cert "$TLS_DIR/ca.pem"
    log "CA 설치: $udid"
    ;;
  check)
    # 상태 코드와 상관없이 TLS 핸드셰이크와 프록시 연결만 본다.
    code="$(curl -sS -o /dev/null -w '%{http_code}' --cacert "$TLS_DIR/ca.pem" \
      "https://$TLS_HOST:$API_TLS_PORT/v1/configs" || true)"
    [[ "$code" =~ ^[1-5][0-9][0-9]$ ]] || die "프록시 경유 요청 실패 (code=$code)"
    log "proxy ok (GET /v1/configs -> $code)"
    ;;
  *) sed -n '2,20p' "$0"; exit 2 ;;
esac
