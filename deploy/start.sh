#!/usr/bin/env bash
# API Gateway 포털 기동 / 재배포 (Docker swarm)
#
#   ./start.sh            .env 의 PORTAL_TAG 로 배포
#   ./start.sh 0.2.0      태그를 지정해 배포
#
# 같은 스택 이름으로 다시 실행하면 새 이미지로 교체한다 (stop-first: 잠깐 끊긴다 — H2 파일 DB 를 둘이 열 수 없다).
set -euo pipefail
cd "$(dirname "$0")"

if [ ! -f .env ]; then
  echo "[오류] .env 가 없습니다. .env.example 을 .env 로 복사해 값을 채우세요." >&2
  exit 1
fi
set -a
# shellcheck disable=SC1091
. ./.env
set +a
if [ "${1:-}" != "" ]; then
  PORTAL_TAG="$1"
fi

missing=""
for v in STACK_NAME PORTAL_IMAGE PORTAL_TAG PORTAL_NODE PORTAL_HOME PORTAL_PORT APISIX_NETWORK; do
  if [ -z "${!v:-}" ]; then missing="$missing $v"; fi
done
if [ -n "$missing" ]; then
  echo "[오류] .env 에 값이 없습니다:$missing" >&2
  exit 1
fi

if ! docker info --format '{{.Swarm.LocalNodeState}}' 2>/dev/null | grep -q active; then
  echo "[오류] 이 서버는 swarm 모드가 아닙니다 (docker swarm init / join 필요)." >&2
  exit 1
fi

CONFIG="$PORTAL_HOME/config/application-server.yml"
if [ ! -f "$CONFIG" ]; then
  echo "[오류] 설정 파일이 없습니다: $CONFIG" >&2
  echo "       deploy/config/application-server.yml.example 을 복사해 Knox 개인키 · Admin 키 · AI 키 등을 채우세요." >&2
  exit 1
fi
if grep -q "PASTE_" "$CONFIG"; then
  echo "[경고] $CONFIG 에 아직 채우지 않은 값이 있습니다:" >&2
  grep -n "PASTE_" "$CONFIG" | sed 's/:.*PASTE_/: PASTE_/' >&2
fi
mkdir -p "$PORTAL_HOME/data"

driver=$(docker network inspect -f '{{.Driver}}' "$APISIX_NETWORK" 2>/dev/null || true)
if [ -z "$driver" ]; then
  echo "[오류] 네트워크 '$APISIX_NETWORK' 가 없습니다 (docker network ls 로 APISIX 네트워크 이름을 확인)." >&2
  exit 1
fi
if [ "$driver" != "overlay" ]; then
  echo "[오류] '$APISIX_NETWORK' 는 $driver 네트워크입니다. swarm 서비스는 overlay 네트워크에만 붙을 수 있습니다." >&2
  echo "       APISIX 를 swarm 스택으로 띄우거나, attachable overlay 네트워크로 옮기세요." >&2
  exit 1
fi

echo "배포: $STACK_NAME  이미지 $PORTAL_IMAGE:$PORTAL_TAG  노드 $PORTAL_NODE  포트 $PORTAL_PORT  네트워크 $APISIX_NETWORK"
# --with-registry-auth: 이 서버의 docker login 자격 증명을 작업 노드에 넘긴다
docker stack deploy --with-registry-auth --prune -c docker-compose.yml "$STACK_NAME"

echo
echo "상태 확인 (Ctrl+C 로 빠져나와도 서비스는 계속 돈다):"
for _ in $(seq 1 30); do
  state=$(docker service ps "${STACK_NAME}_portal" --filter desired-state=running --format '{{.CurrentState}}' 2>/dev/null | head -1)
  echo "  ${state:-대기 중}"
  case "$state" in
    Running*) break ;;
  esac
  sleep 4
done
docker stack services "$STACK_NAME"
echo
echo "로그: docker service logs -f ${STACK_NAME}_portal"
