#!/usr/bin/env bash
# 录一条缺陷。用法：./scripts/seed-defect.sh <缺陷号> <服务> <pre|post>
# 缺陷号重复时按 (缺陷号, 服务) 覆盖，不会产生第二行。
set -euo pipefail

if [ $# -ne 3 ]; then
  echo "用法：$0 <缺陷号> <服务> <pre|post>" >&2
  exit 2
fi

DEFECT_ID="$1"
SERVICE="$2"
STAGE="$3"
PORT="${METRICS_PORT:-18080}"

case "$STAGE" in
  pre|post) ;;
  *) echo "阶段只接受 pre 或 post，收到：$STAGE" >&2; exit 2 ;;
esac

BODY=$(cat <<JSON
{"defectId":"$DEFECT_ID","service":"$SERVICE","stage":"$STAGE",
 "foundAt":"$(date -u +%Y-%m-%dT%H:%M:%SZ)"}
JSON
)

echo "写入缺陷：$DEFECT_ID / $SERVICE / $STAGE"
curl -sS -X POST "http://127.0.0.1:${PORT}/api/defects" \
  -H 'Content-Type: application/json' -d "$BODY"
echo
echo "看板：http://127.0.0.1:${PORT}/"
