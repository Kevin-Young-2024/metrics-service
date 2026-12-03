#!/usr/bin/env bash
# 本机部署：构建 jar -> 重建镜像 -> 重启容器 -> 写入一条部署事件
# 用法：./scripts/deploy-local.sh [--failed]
set -euo pipefail
cd "$(dirname "$0")/.."

# Maven 可能指向 JDK 8，这里切到 17；找不到就报错，不猜
if mvn -version 2>/dev/null | grep -q "Java version: 1.8"; then
  for cand in "/c/Program Files/Java/jdk-17" "/c/Program Files/Eclipse Adoptium/jdk-17" "/usr/lib/jvm/java-17-openjdk-amd64"; do
    if [ -d "$cand" ]; then export JAVA_HOME="$cand"; echo "JAVA_HOME 切到 $cand"; break; fi
  done
fi
if mvn -version 2>/dev/null | grep -q "Java version: 1.8"; then
  echo "错误：Maven 仍在用 JDK 8。请把 JAVA_HOME 指向 JDK 17 后重试。" >&2
  exit 1
fi

PORT="${METRICS_PORT:-18080}"

# 服务名可配：默认取 origin 的仓库名，这样同一个脚本能报多个仓库
SERVICE="${SERVICE:-$(basename "$(git remote get-url origin 2>/dev/null || echo metrics-service)" .git)}"
SERVICE="${SERVICE:-metrics-service}"
FAILED=false
[ "${1:-}" = "--failed" ] && FAILED=true

SHA=$(git rev-parse HEAD 2>/dev/null || echo "no-git")
COMMITTED=$(git show -s --format=%cI "$SHA" 2>/dev/null || date -u +%Y-%m-%dT%H:%M:%SZ)
PROMOTION="local-$(date +%s)"

echo "== 构建 =="
mvn -B -q -DskipTests package

echo "== 重建并启动容器 =="
docker compose up -d --build

echo "== 等待就绪 =="
for i in $(seq 1 30); do
  if curl -sf --max-time 2 http://127.0.0.1:${PORT}/api/ping >/dev/null; then
    echo "服务已就绪（第 $i 次探测）"
    break
  fi
  [ "$i" = "30" ] && { echo "服务未就绪，查看日志：docker compose logs" >&2; exit 1; }
  sleep 2
done

DEPLOYED=$(date -u +%Y-%m-%dT%H:%M:%SZ)

# 需求提出时间可选：REQUIREMENT_AT=2026-12-03T09:20:00Z ./scripts/deploy-local.sh
# 不传就写 null，这条不计入"需求交付时间"，只计入"部署前置时间"
if [ -n "${REQUIREMENT_AT:-}" ]; then
  REQ_JSON="\"$REQUIREMENT_AT\""
else
  REQ_JSON="null"
fi
BODY=$(cat <<JSON
{"service":"$SERVICE","sha":"$SHA","promotionId":"$PROMOTION",
 "committedAt":"$COMMITTED","deployedAt":"$DEPLOYED","failed":$FAILED,
 "requirementAt":$REQ_JSON,"note":"local deploy"}
JSON
)

echo "== 写入部署事件 =="
curl -sS -X POST http://127.0.0.1:${PORT}/api/deployments \
  -H 'Content-Type: application/json' -d "$BODY"
echo
echo "完成。看板：http://127.0.0.1:${PORT}/"
echo "本次 service=$SERVICE promotionId=$PROMOTION sha=${SHA:0:7}"
