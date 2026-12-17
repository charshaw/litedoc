#!/usr/bin/env bash
set -Eeuo pipefail

APP_HOME="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$APP_HOME"

if ! command -v java >/dev/null 2>&1; then
  echo "[LiteDoc] 未找到 Java。" >&2
  exit 1
fi

if [[ -n "${JAR_FILE:-}" ]]; then
  JAR_PATH="$JAR_FILE"
elif [[ -f "$APP_HOME/litedoc-server.jar" ]]; then
  JAR_PATH="$APP_HOME/litedoc-server.jar"
elif [[ -f "$APP_HOME/target/litedoc-server.jar" ]]; then
  JAR_PATH="$APP_HOME/target/litedoc-server.jar"
else
  echo "[LiteDoc] 未找到 litedoc-server.jar。" >&2
  exit 1
fi

export STORAGE_ROOT="${STORAGE_ROOT:-$APP_HOME/data}"
export SQLITE_PATH="${SQLITE_PATH:-$STORAGE_ROOT/litedoc.db}"
export BACKUP_DIR="${BACKUP_DIR:-$STORAGE_ROOT/backups}"

echo "[LiteDoc] 正在备份数据库、Git 仓库和最新原始文件..."
java -jar "$JAR_PATH" --backup "$BACKUP_DIR"
echo "[LiteDoc] 备份完成。"

