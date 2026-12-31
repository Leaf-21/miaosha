#!/usr/bin/env bash
# 停止监听 8088 的后端进程（按端口定位，不影响本机其他 Java 程序）
set -uo pipefail

PORT="${SERVER_PORT:-8088}"
PIDS=$(netstat -ano 2>/dev/null | grep -E ":${PORT}[[:space:]].*LISTENING" | awk '{print $NF}' | sort -u)
if [ -z "$PIDS" ]; then
  echo "[backend] 未发现监听 ${PORT} 的进程"
  exit 0
fi
for pid in $PIDS; do
  if taskkill //F //PID "$pid" >/dev/null 2>&1; then
    echo "[backend] 已停止 PID=$pid (port ${PORT})"
  else
    echo "[backend] 停止 PID=$pid 失败（可能需要管理员权限）"
  fi
done
