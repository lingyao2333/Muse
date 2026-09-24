#!/usr/bin/env bash
# MuseCloud emulator 转发代理 — Sprint 47 emulator 网络隔离突破
#
# 用法:
#   ./scripts/musecloud_proxy.sh start   # 启动 Python proxy + adb reverse
#   ./scripts/musecloud_proxy.sh stop    # 停 proxy + 撤 reverse
#   ./scripts/musecloud_proxy.sh status  # 查状态
#
# 设计:
#   1. host 跑 Python 代理:localhost:8443 → https://115.191.42.13:443(MuseCloud 自签 CA 验签)
#   2. adb reverse tcp:8443 tcp:8443:emulator 内 localhost:8443 → host localhost:8443
#   3. Muse MUSE_CLOUD_BASE_URL = "http://localhost:8443/" + network_security_config 允许 localhost cleartext
#   4. 真机 / 生产不受影响(还是走 https://115.191.42.13/)

set -e

PROXY_PORT=8443
PROXY_PID_FILE="/tmp/musecloud_proxy.pid"
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROXY_SCRIPT="$SCRIPT_DIR/musecloud_proxy.py"
CA_CERT="$SCRIPT_DIR/muse_cloud_ca.crt"
TARGET="https://115.191.42.13:443"
ADB="/e/dev/android-sdk/platform-tools/adb.exe"
EMU_SERIAL="${EMU_SERIAL:-emulator-5554}"

cmd_start() {
    echo "[musecloud-proxy] === START ==="

    # 1. 验证依赖
    if [ ! -f "$PROXY_SCRIPT" ]; then
        echo "[ERR] proxy script not found: $PROXY_SCRIPT"
        exit 1
    fi
    if [ ! -f "$CA_CERT" ]; then
        echo "[WARN] CA cert not found: $CA_CERT — TLS verify may fail against MuseCloud self-signed CA"
    fi

    # 2. 起 Python proxy(后台)
    if [ -f "$PROXY_PID_FILE" ] && kill -0 "$(cat "$PROXY_PID_FILE")" 2>/dev/null; then
        echo "[musecloud-proxy] already running (PID $(cat "$PROXY_PID_FILE"))"
    else
        cd "$SCRIPT_DIR"
        nohup python "$PROXY_SCRIPT" --port "$PROXY_PORT" --target "$TARGET" --ca-cert "$CA_CERT" \
            > /tmp/musecloud_proxy.log 2>&1 &
        echo $! > "$PROXY_PID_FILE"
        sleep 1
        if kill -0 "$(cat "$PROXY_PID_FILE")" 2>/dev/null; then
            echo "[musecloud-proxy] Python proxy started (PID $(cat "$PROXY_PID_FILE")) on host:$PROXY_PORT"
            echo "[musecloud-proxy] log → /tmp/musecloud_proxy.log"
        else
            echo "[ERR] proxy failed to start, see /tmp/musecloud_proxy.log"
            cat /tmp/musecloud_proxy.log
            exit 1
        fi
    fi

    # 3. adb reverse
    if ! command -v "$ADB" >/dev/null 2>&1; then
        echo "[WARN] adb not found at $ADB — skipping adb reverse (set ADB env var if not at default path)"
    else
        "$ADB" -s "$EMU_SERIAL" reverse tcp:$PROXY_PORT tcp:$PROXY_PORT 2>&1 | sed 's/^/[adb] /'
        "$ADB" -s "$EMU_SERIAL" reverse --list 2>&1 | sed 's/^/[adb] /'
    fi

    # 4. 本地验证
    echo "[musecloud-proxy] === local test ==="
    curl -s -X POST "http://127.0.0.1:$PROXY_PORT/api/v1/auth/register" \
        -H "Content-Type: application/json" \
        -d "{\"email\":\"proxy-smoke-$(date +%s)@muse.local\",\"password\":\"test1234\"}" \
        -k | head -c 200
    echo
    echo "[musecloud-proxy] === ready (Ctrl+C to stop proxy, run $0 stop to clean up adb reverse) ==="
    echo "[musecloud-proxy] tail -f /tmp/musecloud_proxy.log"
}

cmd_stop() {
    echo "[musecloud-proxy] === STOP ==="

    # 1. 撤 adb reverse
    if command -v "$ADB" >/dev/null 2>&1; then
        "$ADB" -s "$EMU_SERIAL" reverse --remove tcp:$PROXY_PORT 2>&1 | sed 's/^/[adb] /'
    fi

    # 2. 杀 Python proxy
    if [ -f "$PROXY_PID_FILE" ]; then
        PID="$(cat "$PROXY_PID_FILE")"
        if kill -0 "$PID" 2>/dev/null; then
            kill "$PID"
            echo "[musecloud-proxy] killed proxy PID $PID"
        fi
        rm -f "$PROXY_PID_FILE"
    fi

    # 3. 兜底:kill by port
    if command -v netstat >/dev/null 2>&1; then
        PIDS=$(netstat -ano 2>/dev/null | grep ":$PROXY_PORT " | grep LISTENING | awk '{print $NF}' | sort -u)
        for pid in $PIDS; do
            if [ -n "$pid" ] && [ "$pid" != "0" ]; then
                taskkill //PID "$pid" //F 2>/dev/null && echo "[musecloud-proxy] killed orphan PID $pid"
            fi
        done
    fi
}

cmd_status() {
    echo "[musecloud-proxy] === STATUS ==="

    # 1. Python proxy
    if [ -f "$PROXY_PID_FILE" ] && kill -0 "$(cat "$PROXY_PID_FILE")" 2>/dev/null; then
        echo "[proxy] running PID $(cat "$PROXY_PID_FILE")"
    else
        echo "[proxy] not running"
    fi

    # 2. adb reverse
    if command -v "$ADB" >/dev/null 2>&1; then
        echo "[adb reverse]"
        "$ADB" -s "$EMU_SERIAL" reverse --list 2>&1 | sed 's/^/  /'
    fi

    # 3. local test
    echo "[local test] curl localhost:$PROXY_PORT"
    curl -s -o /dev/null -w "HTTP %{http_code} (%{time_total}s)\n" \
        -X POST "http://127.0.0.1:$PROXY_PORT/api/v1/auth/register" \
        -H "Content-Type: application/json" \
        -d "{\"email\":\"proxy-status-$(date +%s)@muse.local\",\"password\":\"test1234\"}" 2>&1
}

case "${1:-}" in
    start) cmd_start ;;
    stop) cmd_stop ;;
    status) cmd_status ;;
    *) echo "Usage: $0 {start|stop|status}"; exit 1 ;;
esac
