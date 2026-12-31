#!/usr/bin/env bash
# 一键搭建本地基础设施（仅监听 127.0.0.1，全部数据放在项目 .local/ 下）
#   - 项目专用 MySQL 8.2 实例：端口 3307，数据目录 .local/mysql-data（不影响本机已有 MySQL）
#   - Redis 5.0.14 便携版（Windows）：端口 6379，目录 .local/redis
# 用法：bash scripts/setup-infra.sh
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
LOCAL="$ROOT/.local"
LOGS="$LOCAL/logs"
MYSQL_BASEDIR="${MYSQL_BASEDIR:-/d/mysql-8.2.0-winx64}"
MYSQL_PORT="${MYSQL_PORT:-3307}"
REDIS_PORT="${REDIS_PORT:-6379}"
REDIS_VERSION="5.0.14.1"
REDIS_URL="https://github.com/tporadowski/redis/releases/download/v${REDIS_VERSION}/Redis-x64-${REDIS_VERSION}.zip"

win() { cygpath -m "$1"; }
mkdir -p "$LOCAL" "$LOGS"

MYSQLD="$MYSQL_BASEDIR/bin/mysqld.exe"
MYSQL="$MYSQL_BASEDIR/bin/mysql.exe"
MYSQLADMIN="$MYSQL_BASEDIR/bin/mysqladmin.exe"
if [ ! -x "$MYSQLD" ]; then
  echo "[infra] 未找到 MySQL: $MYSQLD ，请通过环境变量 MYSQL_BASEDIR 指定 MySQL 安装目录" >&2
  exit 1
fi

# ---------- 1. Redis 便携版 ----------
REDIS_DIR="$LOCAL/redis"
if [ ! -x "$REDIS_DIR/redis-server.exe" ]; then
  echo "[infra] 下载 Redis ${REDIS_VERSION} ..."
  curl -fL --retry 3 -o "$LOCAL/redis.zip" "$REDIS_URL"
  rm -rf "$REDIS_DIR" && mkdir -p "$REDIS_DIR"
  unzip -q -o "$LOCAL/redis.zip" -d "$REDIS_DIR"
  rm -f "$LOCAL/redis.zip"
fi
cat > "$REDIS_DIR/redis.conf" <<EOF
bind 127.0.0.1
port ${REDIS_PORT}
protected-mode yes
save ""
appendonly no
databases 16
EOF

REDIS_CLI="$REDIS_DIR/redis-cli.exe"
if "$REDIS_CLI" -h 127.0.0.1 -p "$REDIS_PORT" ping 2>/dev/null | grep -q PONG; then
  echo "[infra] Redis 已在运行 127.0.0.1:${REDIS_PORT}"
else
  echo "[infra] 启动 Redis 127.0.0.1:${REDIS_PORT} ..."
  # 重定向启动器自身的 stdio，避免后台进程继承调用方的管道导致管道调用等待不返回
  powershell.exe -NoProfile -Command "Start-Process -WindowStyle Hidden -FilePath '$(win "$REDIS_DIR/redis-server.exe")' -ArgumentList '$(win "$REDIS_DIR/redis.conf")' -RedirectStandardOutput '$(win "$LOGS/redis.out.log")' -RedirectStandardError '$(win "$LOGS/redis.err.log")'" > "$LOGS/launcher-redis.log" 2>&1 < /dev/null
  ok=0
  for _ in $(seq 1 30); do
    if "$REDIS_CLI" -h 127.0.0.1 -p "$REDIS_PORT" ping 2>/dev/null | grep -q PONG; then ok=1; break; fi
    sleep 0.5
  done
  if [ "$ok" != "1" ]; then echo "[infra] Redis 启动失败，见 $LOGS/redis.err.log" >&2; exit 1; fi
fi

# ---------- 2. 项目专用 MySQL 实例 ----------
MYSQL_DATA="$LOCAL/mysql-data"
MY_INI="$LOCAL/my.ini"
if [ ! -d "$MYSQL_DATA/mysql" ]; then
  echo "[infra] 初始化 MySQL 数据目录 $MYSQL_DATA ..."
  mkdir -p "$MYSQL_DATA"
  "$MYSQLD" --initialize-insecure --basedir="$(win "$MYSQL_BASEDIR")" --datadir="$(win "$MYSQL_DATA")" --console > "$LOGS/mysql-init.log" 2>&1 || {
    echo "[infra] MySQL 初始化失败，见 $LOGS/mysql-init.log" >&2; tail -20 "$LOGS/mysql-init.log" >&2; exit 1;
  }
fi
cat > "$MY_INI" <<EOF
[mysqld]
port=${MYSQL_PORT}
basedir=$(win "$MYSQL_BASEDIR")
datadir=$(win "$MYSQL_DATA")
character-set-server=utf8mb4
collation-server=utf8mb4_general_ci
default-storage-engine=InnoDB
max_connections=500
bind-address=127.0.0.1
log-error=$(win "$LOGS/mysql-error.log")
disable-log-bin
[client]
port=${MYSQL_PORT}
default-character-set=utf8mb4
EOF

if "$MYSQLADMIN" -h127.0.0.1 -P"$MYSQL_PORT" -uroot ping 2>/dev/null | grep -q alive; then
  echo "[infra] MySQL 已在运行 127.0.0.1:${MYSQL_PORT}"
else
  echo "[infra] 启动 MySQL 127.0.0.1:${MYSQL_PORT} ..."
  # 注意：重定向启动器与 mysqld 的 stdout/stderr 到文件，避免后台进程继承调用方管道
  powershell.exe -NoProfile -Command "Start-Process -WindowStyle Hidden -FilePath '$(win "$MYSQLD")' -ArgumentList '--defaults-file=$(win "$MY_INI")' -RedirectStandardOutput '$(win "$LOGS/mysql.out.log")' -RedirectStandardError '$(win "$LOGS/mysql-start.err.log")'" > "$LOGS/launcher-mysql.log" 2>&1 < /dev/null
  ok=0
  for _ in $(seq 1 60); do
    if "$MYSQLADMIN" -h127.0.0.1 -P"$MYSQL_PORT" -uroot ping 2>/dev/null | grep -q alive; then ok=1; break; fi
    sleep 0.5
  done
  if [ "$ok" != "1" ]; then echo "[infra] MySQL 启动失败，见 $LOGS/mysql-error.log" >&2; tail -20 "$LOGS/mysql-error.log" >&2 || true; exit 1; fi
fi

echo "[infra] 创建数据库 miaosha / miaosha_test ..."
"$MYSQL" -h127.0.0.1 -P"$MYSQL_PORT" -uroot --default-character-set=utf8mb4 -e \
  "CREATE DATABASE IF NOT EXISTS miaosha DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci;
   CREATE DATABASE IF NOT EXISTS miaosha_test DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci;"

if [ -f "$ROOT/sql/schema.sql" ]; then
  echo "[infra] 导入表结构 sql/schema.sql ..."
  "$MYSQL" -h127.0.0.1 -P"$MYSQL_PORT" -uroot --default-character-set=utf8mb4 miaosha < "$ROOT/sql/schema.sql"
  "$MYSQL" -h127.0.0.1 -P"$MYSQL_PORT" -uroot --default-character-set=utf8mb4 miaosha_test < "$ROOT/sql/schema.sql"
fi

# ---------- 3. Kafka（KRaft 单节点，下单消息队列） ----------
KAFKA_VERSION="${KAFKA_VERSION:-3.8.1}"
KAFKA_SCALA="${KAFKA_SCALA:-2.13}"
KAFKA_DIR="$LOCAL/kafka"
KAFKA_DATA="$LOCAL/kafka-data"
KAFKA_PORT="${KAFKA_PORT:-9092}"
KAFKA_URLS=(
  "https://mirrors.huaweicloud.com/apache/kafka/${KAFKA_VERSION}/kafka_${KAFKA_SCALA}-${KAFKA_VERSION}.tgz"
  "https://archive.apache.org/dist/kafka/${KAFKA_VERSION}/kafka_${KAFKA_SCALA}-${KAFKA_VERSION}.tgz"
)
if [ ! -d "$KAFKA_DIR/libs" ]; then
  echo "[infra] 下载 Kafka ${KAFKA_VERSION} ..."
  ok=0
  for url in "${KAFKA_URLS[@]}"; do
    if curl -fL --retry 2 -m 600 -o "$LOCAL/kafka.tgz" "$url"; then ok=1; break; fi
  done
  if [ "$ok" != "1" ]; then echo "[infra] Kafka 下载失败" >&2; exit 1; fi
  rm -rf "$KAFKA_DIR" && mkdir -p "$KAFKA_DIR"
  tar -xzf "$LOCAL/kafka.tgz" -C "$KAFKA_DIR" --strip-components=1
  rm -f "$LOCAL/kafka.tgz"
fi
mkdir -p "$KAFKA_DATA" "$LOGS/kafka"
cat > "$KAFKA_DIR/kraft-server.properties" <<EOF
process.roles=broker,controller
node.id=1
controller.quorum.voters=1@127.0.0.1:9093
listeners=PLAINTEXT://127.0.0.1:${KAFKA_PORT},CONTROLLER://127.0.0.1:9093
advertised.listeners=PLAINTEXT://127.0.0.1:${KAFKA_PORT}
inter.broker.listener.name=PLAINTEXT
controller.listener.names=CONTROLLER
listener.security.protocol.map=CONTROLLER:PLAINTEXT,PLAINTEXT:PLAINTEXT
log.dirs=$(win "$KAFKA_DATA")
num.partitions=3
offsets.topic.replication.factor=1
transaction.state.log.replication.factor=1
transaction.state.log.min.isr=1
group.initial.rebalance.delay.ms=0
auto.create.topics.enable=false
delete.topic.enable=true
log.retention.hours=72
EOF
# 直接用 java + 通配 classpath 启动 Kafka（官方 bin/windows/*.bat 在本机因 classpath 过长会报错）
cat > "$KAFKA_DIR/start-kafka.cmd" <<'EOF'
@echo off
set "KDIR=%~dp0"
java -Xmx512m -Xms512m -Dkafka.logs.dir=%KDIR%..\logs\kafka -Dlog4j.configuration=file:%KDIR%config\log4j.properties -cp "%KDIR%libs\*" kafka.Kafka "%KDIR%kraft-server.properties"
EOF
if [ ! -f "$KAFKA_DATA/meta.properties" ]; then
  echo "[infra] 初始化 Kafka KRaft 存储 ..."
  KUUID=$(java -cp "$(win "$KAFKA_DIR")/libs/*" kafka.tools.StorageTool random-uuid 2>/dev/null | tail -1)
  java -cp "$(win "$KAFKA_DIR")/libs/*" kafka.tools.StorageTool format -t "$KUUID" -c "$(win "$KAFKA_DIR/kraft-server.properties")" > "$LOGS/kafka-format.log" 2>&1 || {
    echo "[infra] Kafka 存储格式化失败，见 $LOGS/kafka-format.log" >&2; exit 1;
  }
fi
if netstat -ano 2>/dev/null | grep -qE ":${KAFKA_PORT}[[:space:]].*LISTENING"; then
  echo "[infra] Kafka 已在运行 127.0.0.1:${KAFKA_PORT}"
else
  echo "[infra] 启动 Kafka 127.0.0.1:${KAFKA_PORT} ..."
  powershell.exe -NoProfile -Command "Start-Process -WindowStyle Hidden -FilePath 'cmd.exe' -ArgumentList '/c','$(win "$KAFKA_DIR/start-kafka.cmd")' -RedirectStandardOutput '$(win "$LOGS/kafka.out.log")' -RedirectStandardError '$(win "$LOGS/kafka.err.log")'" > "$LOGS/launcher-kafka.log" 2>&1 < /dev/null
  ok=0
  for _ in $(seq 1 60); do
    if netstat -ano 2>/dev/null | grep -qE ":${KAFKA_PORT}[[:space:]].*LISTENING"; then ok=1; break; fi
    sleep 0.5
  done
  if [ "$ok" != "1" ]; then echo "[infra] Kafka 启动失败，见 $LOGS/kafka.out.log" >&2; exit 1; fi
fi

echo ""
echo "[infra] 基础设施就绪："
echo "  MySQL : 127.0.0.1:${MYSQL_PORT}  user=root  password=(空)  db=miaosha / miaosha_test"
echo "  Redis : 127.0.0.1:${REDIS_PORT}"
echo "  Kafka : 127.0.0.1:${KAFKA_PORT}  (KRaft 单节点，topic 由应用启动时自动创建)"
