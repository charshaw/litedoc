#!/usr/bin/env bash
set -Eeuo pipefail

if [[ $# -ne 1 ]]; then
  echo "用法: ./scripts/upgrade.sh /path/to/new/litedoc-server.jar" >&2
  exit 1
fi

APP_HOME="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
NEW_JAR="$1"
TARGET_JAR="$APP_HOME/litedoc-server.jar"
APP_LOG="${LOG_FILE:-$APP_HOME/logs/litedoc.log}"

if [[ ! -f "$NEW_JAR" ]]; then
  echo "[LiteDoc] 新 JAR 不存在: $NEW_JAR" >&2
  exit 1
fi

echo "[LiteDoc] 校验新 JAR..."
if command -v jar >/dev/null 2>&1; then
  jar tf "$NEW_JAR" > /dev/null
elif command -v unzip >/dev/null 2>&1; then
  unzip -t "$NEW_JAR" > /dev/null
else
  echo "[LiteDoc] 未找到 jar 或 unzip，无法校验新 JAR。" >&2
  exit 1
fi

echo "[LiteDoc] 停止旧服务..."
"$APP_HOME/scripts/server.sh" stop || true
sleep 1

if command -v pgrep >/dev/null 2>&1; then
  REMAINING="$(pgrep -f '[j]ava.*litedoc-server\.jar' || true)"
  if [[ -n "$REMAINING" ]]; then
    echo "[LiteDoc] 检测到仍在运行的旧 Java 进程，请先手工停止后再升级:" >&2
    ps -fp $REMAINING >&2 || true
    exit 1
  fi
fi

mkdir -p "$(dirname "$TARGET_JAR")" "$(dirname "$APP_LOG")"
if [[ -s "$APP_LOG" ]]; then
  mv "$APP_LOG" "$APP_LOG.before-upgrade-$(date '+%Y%m%d-%H%M%S')"
fi

TEMP_JAR="$APP_HOME/.litedoc-server.jar.new.$$"
cp "$NEW_JAR" "$TEMP_JAR"
chmod 644 "$TEMP_JAR"
mv -f "$TEMP_JAR" "$TARGET_JAR"

echo "[LiteDoc] 已原子替换 JAR: $TARGET_JAR"
if command -v sha256sum >/dev/null 2>&1; then
  sha256sum "$TARGET_JAR"
fi

SKIP_BUILD=1 "$APP_HOME/scripts/server.sh" start
"$APP_HOME/scripts/server.sh" status || true
echo "[LiteDoc] 最新启动日志:"
tail -n 60 "$APP_LOG" 2>/dev/null || true

