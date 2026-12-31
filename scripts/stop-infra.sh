#!/usr/bin/env bash
# 停止项目专用 MySQL(3307)、Redis(6379) 与 Kafka(9092)，不触碰本机其他服务
set -uo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
LOCAL="$ROOT/.local"
MYSQL_BASEDIR="${MYSQL_BASEDIR:-/d/mysql-8.2.0-winx64}"
MYSQL_PORT="${MYSQL_PORT:-3307}"
REDIS_PORT="${REDIS_PORT:-6379}"
KAFKA_PORT="${KAFKA_PORT:-9092}"

# Kafka（KRaft）：按端口定位并结束进程
KAFKA_PIDS=$(netstat -ano 2>/dev/null | grep -E ":${KAFKA_PORT}[[:space:]].*LISTENING" | awk '{print $NF}' | sort -u)
if [ -n "$KAFKA_PIDS" ]; then
  for pid in $KAFKA_PIDS; do
    taskkill //F //PID "$pid" >/dev/null 2>&1 && echo "[infra] Kafka 已停止 PID=$pid" || echo "[infra] Kafka 停止失败 PID=$pid"
  done
else
  echo "[infra] Kafka 未在运行"
fi

REDIS_CLI="$LOCAL/redis/redis-cli.exe"
if [ -x "$REDIS_CLI" ] && "$REDIS_CLI" -h 127.0.0.1 -p "$REDIS_PORT" ping 2>/dev/null | grep -q PONG; then
  "$REDIS_CLI" -h 127.0.0.1 -p "$REDIS_PORT" shutdown nosave 2>/dev/null || true
  echo "[infra] Redis 已停止"
else
  echo "[infra] Redis 未在运行"
fi

MYSQLADMIN="$MYSQL_BASEDIR/bin/mysqladmin.exe"
if [ -x "$MYSQLADMIN" ] && "$MYSQLADMIN" -h127.0.0.1 -P"$MYSQL_PORT" -uroot ping 2>/dev/null | grep -q alive; then
  "$MYSQLADMIN" -h127.0.0.1 -P"$MYSQL_PORT" -uroot shutdown 2>/dev/null || true
  echo "[infra] MySQL 已停止"
else
  echo "[infra] MySQL 未在运行"
fi
