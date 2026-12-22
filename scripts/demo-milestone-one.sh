#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."

# 使用 Testcontainers 临时 PostgreSQL、本地模型和两个依次启动的应用上下文。
# 测试内使用随机端口及隔离账户，不连接开发数据库或真实提供方。
if [[ -z "${DOCKER_HOST:-}" ]] && command -v docker >/dev/null; then
  endpoint="$(docker context inspect --format '{{.Endpoints.docker.Host}}' 2>/dev/null || true)"
  if [[ "$endpoint" == unix://* ]]; then
    export DOCKER_HOST="$endpoint"
  fi
fi
mvn -pl application -am test \
  -Dtest=SecurityIntegrationTest#milestoneOneRestartDemo \
  -Dsurefire.failIfNoSpecifiedTests=false "$@"
