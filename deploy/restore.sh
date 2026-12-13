#!/usr/bin/env bash
# DB 를 백업으로 복원 (Docker swarm) — PORTAL_NODE 에서 실행한다.
#
#   ./restore.sh                         백업 목록 (최신 먼저)
#   ./restore.sh <백업 파일 이름>          그 백업으로 복원 (확인을 묻는다)
#   ./restore.sh <백업 파일 이름> -y       묻지 않고 복원
#
# 하는 일: 복원 요청(backup/RESTORE)을 남기고 → ./kill.sh → ./start.sh
#          포털이 뜨면서 DB 를 열기 전에 ① 지금 DB 를 'pre-restore' 백업으로 따로 남기고 ② 고른 백업으로 바꾼다.
#          결과는 backup/last-restore.json (관리 > DB 백업 화면 · 변경 이력에도 보인다).
# 되돌리기: 방금 생긴 *-pre-restore.zip 으로 다시 ./restore.sh 를 실행하면 된다.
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
: "${PORTAL_HOME:?.env 에 PORTAL_HOME 이 없습니다}"
: "${PORTAL_NODE:?.env 에 PORTAL_NODE 가 없습니다}"
BACKUP_DIR="$PORTAL_HOME/backup"

this_node=$(docker info --format '{{.Name}}' 2>/dev/null || hostname)
if [ "$this_node" != "$PORTAL_NODE" ]; then
  echo "[오류] 이 서버($this_node)는 PORTAL_NODE($PORTAL_NODE)가 아닙니다. 백업 폴더가 있는 $PORTAL_NODE 에서 실행하세요." >&2
  exit 1
fi

meta() { # meta <zip> <키>  — 옆의 .json 에서 값 하나 (jq 없이)
  local json="${1%.zip}.json"
  [ -f "$json" ] && grep -o "\"$2\":\"[^\"]*\"" "$json" | head -1 | cut -d'"' -f4 || true
}

if [ "${1:-}" = "" ]; then
  echo "백업 폴더: $BACKUP_DIR"
  shopt -s nullglob
  files=("$BACKUP_DIR"/*.zip)
  if [ ${#files[@]} -eq 0 ]; then
    echo "  (백업이 없습니다 — 관리 > DB 백업 화면에서 '지금 백업' 을 누르세요)"
    exit 0
  fi
  printf '  %-44s %-12s %10s  %s\n' "파일" "종류" "크기" "메모"
  # shellcheck disable=SC2012
  ls -1t "$BACKUP_DIR"/*.zip | while read -r f; do
    printf '  %-44s %-12s %10s  %s\n' "$(basename "$f")" "$(meta "$f" kind)" "$(du -h "$f" | cut -f1)" "$(meta "$f" note)"
  done
  echo
  echo "복원: ./restore.sh <파일>   (지금 DB 는 pre-restore 백업으로 따로 남습니다)"
  exit 0
fi

name=$(basename "$1")
file="$BACKUP_DIR/$name"
if [ ! -f "$file" ]; then
  echo "[오류] 백업 파일이 없습니다: $file" >&2
  echo "       ./restore.sh 로 목록을 보세요." >&2
  exit 1
fi
if [ "$(head -c 2 "$file")" != "PK" ]; then
  echo "[오류] zip 파일이 아닙니다: $file" >&2
  exit 1
fi

echo "복원할 백업: $name ($(du -h "$file" | cut -f1), $(meta "$file" kind) $(meta "$file" createdAt))"
note=$(meta "$file" note)
[ -n "$note" ] && echo "  메모: $note"
echo "포털을 잠깐 멈추고(1분 안팎) 이 백업으로 DB 를 바꿉니다. 지금 DB 는 pre-restore 백업으로 따로 남습니다."
if [ "${2:-}" != "-y" ]; then
  read -r -p "계속하려면 yes 를 입력하세요: " answer
  if [ "$answer" != "yes" ]; then
    echo "취소했습니다."
    exit 0
  fi
fi

rm -f "$BACKUP_DIR/RESTORE.failed"
printf '%s\n' "$name" > "$BACKUP_DIR/RESTORE"
requested=$(date +%s)
./kill.sh
./start.sh

echo
echo "복원 결과 기다리는 중…"
for _ in $(seq 1 60); do
  result="$BACKUP_DIR/last-restore.json"
  if [ -f "$result" ] && [ "$(stat -c %Y "$result")" -ge "$requested" ] && [ ! -f "$BACKUP_DIR/RESTORE" ]; then
    status=$(grep -o '"status":"[^"]*"' "$result" | cut -d'"' -f4)
    message=$(grep -o '"message":"[^"]*"' "$result" | cut -d'"' -f4)
    safety=$(grep -o '"safety":"[^"]*"' "$result" | cut -d'"' -f4 || true)
    if [ "$status" = "ok" ]; then
      echo "복원 완료: $message"
      [ -n "$safety" ] && echo "복원 전 DB: $BACKUP_DIR/$safety  (되돌리려면 ./restore.sh $safety)"
      exit 0
    fi
    echo "[오류] $message" >&2
    exit 1
  fi
  sleep 2
done
echo "[경고] 2분 안에 복원 결과가 나오지 않았습니다. docker service logs ${STACK_NAME:-apigw-portal}_portal 로 확인하세요." >&2
exit 1
