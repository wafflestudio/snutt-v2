# 테스트 대상: 지금 운영에 배포되어 있는 버전. 대상을 바꾸려면 여기만 고친다.
WEBCLIENT_REF="snutt-webclient-prod-26.11.28-1"
THEME_MARKET_REF="theme-market-prod-26.11.08.1"
EV_WEB_REF="prod/26.10.15-1"

# 원본 저장소. 로컬 클론 경로를 환경변수로 주면 네트워크 없이 그쪽에서 가져온다.
SNUTT_FRONTEND_REPO="${SNUTT_FRONTEND_REPO:-https://github.com/wafflestudio/snutt-frontend.git}"
SNUTT_EV_WEB_REPO="${SNUTT_EV_WEB_REPO:-https://github.com/wafflestudio/snutt-ev-web.git}"

# 운영 빌드가 쓰는 Node 메이저 버전 (배포 workflow / Dockerfile 기준)
WEBCLIENT_NODE=22
EV_WEB_NODE=22
THEME_MARKET_NODE=20

# 고정 포트. playwright.config.ts 와 lib/env.ts 가 같은 값을 쓴다.
WEBCLIENT_PORT=15173
EV_WEB_PORT=15174
THEME_MARKET_PORT=15175
