#!/usr/bin/env bash
# 启动后端（请先执行 scripts/setup-infra.sh 启动 MySQL 3307 与 Redis 6379）
# 用法：bash scripts/start-backend.sh [--bench]
#   --bench  压测模式：关闭图形验证码与接口限流，供 scripts/stress-test.js 使用
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT/backend"

BENCH=0
for arg in "$@"; do
  if [ "$arg" = "--bench" ]; then BENCH=1; fi
done
if [ "$BENCH" = "1" ]; then
  export CAPTCHA_ENABLED=false
  export RATE_LIMIT_ENABLED=false
  echo "[backend] 压测模式：CAPTCHA_ENABLED=false RATE_LIMIT_ENABLED=false（接口: http://127.0.0.1:8088）"
fi

# 本机 Git Bash 可能缺少 /bin/sh，此时退回 mvnw.cmd（Windows）
if [ -e /bin/sh ] || command -v sh >/dev/null 2>&1; then
  exec ./mvnw -q -DskipTests spring-boot:run
else
  exec cmd //c mvnw.cmd -q -DskipTests spring-boot:run
fi
