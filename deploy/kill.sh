#!/usr/bin/env bash
# API Gateway 포털 중지 (Docker swarm) — 스택을 지운다. $PORTAL_HOME/data(DB) 와 설정 파일은 서버에 그대로 남는다.
# 포털은 SIGTERM 을 받으면 요청을 마치고 DB 를 닫고 끝난다 (docker-compose.yml stop_grace_period 40s).
set -euo pipefail
cd "$(dirname "$0")"

STACK_NAME=apigw-portal
if [ -f .env ]; then
  set -a
  # shellcheck disable=SC1091
  . ./.env
  set +a
fi

if ! docker stack ls --format '{{.Name}}' | grep -qx "$STACK_NAME"; then
  echo "스택 '$STACK_NAME' 이 떠 있지 않습니다."
  exit 0
fi

echo "중지: $STACK_NAME"
docker stack rm "$STACK_NAME"

# 컨테이너가 완전히 내려갈 때까지 기다린다 (바로 start.sh 를 돌리면 H2 파일이 아직 잠겨 있을 수 있다)
for _ in $(seq 1 40); do
  if [ -z "$(docker ps -q --filter "label=com.docker.stack.namespace=$STACK_NAME")" ]; then
    echo "중지 완료."
    exit 0
  fi
  sleep 2
done
echo "[경고] 컨테이너가 아직 남아 있습니다: docker ps --filter label=com.docker.stack.namespace=$STACK_NAME" >&2
