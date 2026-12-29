#!/usr/bin/env bash
set -Eeuo pipefail

APP_HOME="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$APP_HOME"
PID_FILE="${PID_FILE:-$APP_HOME/data/litedoc.pid}"

if [[ "${LITEDOC_BACKGROUND:-0}" != "1" && -f "$PID_FILE" ]]; then
  RUNNING_PID="$(cat "$PID_FILE" 2>/dev/null || true)"
  if [[ -n "$RUNNING_PID" ]] && kill -0 "$RUNNING_PID" 2>/dev/null; then
    echo "[LiteDoc] 服务正在运行，PID=$RUNNING_PID。" >&2
    echo "[LiteDoc] 为避免运行中覆盖 JAR，请先执行 ./scripts/server.sh stop；升级可使用 ./scripts/server.sh restart。" >&2
    exit 1
  fi
fi

build_frontend() {
  if [[ ! -f "$APP_HOME/frontend/package.json" ]]; then
    return 0
  fi
  if ! command -v npm >/dev/null 2>&1; then
    echo "[LiteDoc] 未找到 Node.js/npm。从源码构建需要安装 Node.js，或设置 SKIP_BUILD=1 使用预构建 JAR。" >&2
    exit 1
  fi
  if [[ ! -d "$APP_HOME/frontend/node_modules" ]]; then
    echo "[LiteDoc] 正在安装前端依赖..."
    (cd "$APP_HOME/frontend" && npm ci)
  fi
  echo "[LiteDoc] 正在构建前端..."
  (cd "$APP_HOME/frontend" && npm run build)
}

if [[ "${SKIP_BUILD:-0}" != "1" && -f "$APP_HOME/pom.xml" ]]; then
  build_frontend
  if ! command -v mvn >/dev/null 2>&1; then
    echo "[LiteDoc] 未找到 mvn。请安装 Maven，或设置 SKIP_BUILD=1 并使用已构建的 JAR。" >&2
    exit 1
  fi
  echo "[LiteDoc] 正在构建可执行 JAR..."
  mvn -q -DskipTests package
fi

if [[ -n "${JAR_FILE:-}" ]]; then
  JAR_PATH="$JAR_FILE"
elif [[ -f "$APP_HOME/litedoc-server.jar" ]]; then
  JAR_PATH="$APP_HOME/litedoc-server.jar"
elif [[ -f "$APP_HOME/target/litedoc-server.jar" ]]; then
  JAR_PATH="$APP_HOME/target/litedoc-server.jar"
else
  echo "[LiteDoc] 未找到 litedoc-server.jar。请先执行 mvn -DskipTests package。" >&2
  exit 1
fi

if ! command -v java >/dev/null 2>&1; then
  echo "[LiteDoc] 未找到 Java，请安装 JDK 8 或更高版本。" >&2
  exit 1
fi

export SERVER_PORT="${SERVER_PORT:-8080}"
export STORAGE_ROOT="${STORAGE_ROOT:-$APP_HOME/data}"
export SQLITE_PATH="${SQLITE_PATH:-$STORAGE_ROOT/litedoc.db}"
export LOG_FILE="${LOG_FILE:-$APP_HOME/logs/litedoc.log}"
export SEED_DEMO="${SEED_DEMO:-false}"
export COOKIE_SECURE="${COOKIE_SECURE:-false}"

mkdir -p "$STORAGE_ROOT" "$(dirname "$SQLITE_PATH")" "$(dirname "$LOG_FILE")"

if [[ -z "${ADMIN_PASSWORD:-}" && ! -f "$SQLITE_PATH" ]]; then
  ADMIN_PASSWORD_FILE="$STORAGE_ROOT/.admin_password"
  if [[ ! -s "$ADMIN_PASSWORD_FILE" ]]; then
    if command -v openssl >/dev/null 2>&1; then
      openssl rand -hex 16 > "$ADMIN_PASSWORD_FILE"
    else
      od -An -N16 -tx1 /dev/urandom | tr -d ' \n' > "$ADMIN_PASSWORD_FILE"
    fi
    chmod 600 "$ADMIN_PASSWORD_FILE"
  fi
  ADMIN_PASSWORD="$(tr -d '\r\n' < "$ADMIN_PASSWORD_FILE")"
  echo "[LiteDoc] 首次管理员密码已生成: $ADMIN_PASSWORD_FILE"
fi
if [[ -n "${ADMIN_PASSWORD:-}" ]]; then
  export ADMIN_PASSWORD
fi

if [[ -z "${JWT_SECRET:-}" ]]; then
  SECRET_FILE="$STORAGE_ROOT/.jwt_secret"
  if [[ ! -s "$SECRET_FILE" ]]; then
    if command -v openssl >/dev/null 2>&1; then
      openssl rand -hex 32 > "$SECRET_FILE"
    else
      od -An -N32 -tx1 /dev/urandom | tr -d ' \n' > "$SECRET_FILE"
    fi
    chmod 600 "$SECRET_FILE"
  fi
  JWT_SECRET="$(tr -d '\r\n' < "$SECRET_FILE")"
fi
export JWT_SECRET

JAVA_OPTS="${JAVA_OPTS:--Xms256m -Xmx512m}"
echo "[LiteDoc] 启动端口: $SERVER_PORT"
echo "[LiteDoc] 数据目录: $STORAGE_ROOT"
echo "[LiteDoc] 访问地址: http://服务器IP:$SERVER_PORT/sd/"

# shellcheck disable=SC2086
exec java $JAVA_OPTS -jar "$JAR_PATH" "$@"

