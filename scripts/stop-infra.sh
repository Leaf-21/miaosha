#!/usr/bin/env bash
# 停止项目专用 MySQL(3307) 与 Redis(6379)，不触碰本机其他服务
set -uo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
LOCAL="$ROOT/.local"
MYSQL_BASEDIR="${MYSQL_BASEDIR:-/d/mysql-8.2.0-winx64}"
MYSQL_PORT="${MYSQL_PORT:-3307}"
REDIS_PORT="${REDIS_PORT:-6379}"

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
