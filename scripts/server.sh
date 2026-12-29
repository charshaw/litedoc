#!/usr/bin/env bash
set -Eeuo pipefail

APP_HOME="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
PID_FILE="${PID_FILE:-$APP_HOME/data/litedoc.pid}"
APP_LOG="${LOG_FILE:-$APP_HOME/logs/litedoc.log}"

usage() {
  echo "用法: ./scripts/server.sh {start|stop|restart|status|logs}"
}

is_running() {
  [[ -f "$PID_FILE" ]] && kill -0 "$(cat "$PID_FILE")" 2>/dev/null
}

build_if_needed() {
  if [[ "${SKIP_BUILD:-0}" != "1" && -f "$APP_HOME/pom.xml" ]]; then
    if [[ -f "$APP_HOME/frontend/package.json" ]]; then
      if ! command -v npm >/dev/null 2>&1; then
        echo "[LiteDoc] 未找到 Node.js/npm，无法构建前端。" >&2
        exit 1
      fi
      if [[ ! -d "$APP_HOME/frontend/node_modules" ]]; then
        echo "[LiteDoc] 正在安装前端依赖..."
        (cd "$APP_HOME/frontend" && npm ci)
      fi
      echo "[LiteDoc] 正在构建前端..."
      (cd "$APP_HOME/frontend" && npm run build)
    fi
    if ! command -v mvn >/dev/null 2>&1; then
      echo "[LiteDoc] 未找到 mvn，无法构建。可在本机打包后上传 JAR 与脚本并设置 SKIP_BUILD=1。" >&2
      exit 1
    fi
    echo "[LiteDoc] 正在构建可执行 JAR..."
    (cd "$APP_HOME" && mvn -q -DskipTests package)
  fi
}

start() {
  if is_running; then
    echo "[LiteDoc] 服务已在运行，PID=$(cat "$PID_FILE")"
    return 0
  fi
  build_if_needed
  mkdir -p "$(dirname "$PID_FILE")" "$(dirname "$APP_LOG")"
  rm -f "$PID_FILE"
  nohup env SKIP_BUILD=1 LITEDOC_BACKGROUND=1 "$APP_HOME/scripts/run.sh" > /dev/null 2>&1 &
  local pid=$!
  echo "$pid" > "$PID_FILE"
  sleep 2
  if ! kill -0 "$pid" 2>/dev/null; then
    rm -f "$PID_FILE"
    echo "[LiteDoc] 启动失败，请查看日志: $APP_LOG" >&2
    tail -n 40 "$APP_LOG" >&2 || true
    echo "[LiteDoc] 可前台执行 ./scripts/run.sh 查看完整启动错误。" >&2
    exit 1
  fi
  echo "[LiteDoc] 启动成功，PID=$pid"
  echo "[LiteDoc] 访问地址: http://服务器IP:${SERVER_PORT:-8080}/sd/"
}

stop() {
  if ! is_running; then
    echo "[LiteDoc] 服务未运行"
    rm -f "$PID_FILE"
    return 0
  fi
  local pid
  pid="$(cat "$PID_FILE")"
  kill "$pid" 2>/dev/null || true
  for _ in $(seq 1 20); do
    if ! kill -0 "$pid" 2>/dev/null; then
      rm -f "$PID_FILE"
      echo "[LiteDoc] 服务已停止"
      return 0
    fi
    sleep 1
  done
  echo "[LiteDoc] 等待超时，强制停止 PID=$pid"
  kill -9 "$pid" 2>/dev/null || true
  rm -f "$PID_FILE"
}

status() {
  if is_running; then
    local pid
    pid="$(cat "$PID_FILE")"
    echo "[LiteDoc] 运行中，PID=$pid，端口=${SERVER_PORT:-8080}"
    if command -v ps >/dev/null 2>&1; then
      echo "[LiteDoc] 进程启动时间: $(ps -o lstart= -p "$pid" 2>/dev/null || echo 未知)"
    fi
    if [[ -f "$APP_HOME/litedoc-server.jar" ]]; then
      echo "[LiteDoc] JAR: $APP_HOME/litedoc-server.jar ($(date -r "$APP_HOME/litedoc-server.jar" '+%Y-%m-%d %H:%M:%S' 2>/dev/null || echo 未知))"
    elif [[ -f "$APP_HOME/target/litedoc-server.jar" ]]; then
      echo "[LiteDoc] JAR: $APP_HOME/target/litedoc-server.jar ($(date -r "$APP_HOME/target/litedoc-server.jar" '+%Y-%m-%d %H:%M:%S' 2>/dev/null || echo 未知))"
    fi
  else
    echo "[LiteDoc] 未运行"
    return 1
  fi
}

case "${1:-}" in
  start) start ;;
  stop) stop ;;
  restart) stop; start ;;
  status) status ;;
  logs) tail -f "$APP_LOG" ;;
  *) usage; exit 1 ;;
esac

