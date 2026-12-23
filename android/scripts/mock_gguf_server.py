#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
# Copyright (c) 2026 Muse (灵犀) Project
#
# mock_gguf_server.py — 假 GGUF 文件服务器(供端到端测试下载通路用)
#
# 为什么需要它:
#   LocalModelManager.downloadPack 要验证三件事 —— ① 下载真的落盘
#   ② 落盘用的是**清单里的规范名**而不是 URL 末段 ③ 两个文件都在才算装上。
#   真模型 1GB 太重,不适合做每次回归都跑的下发测试;真 hf-mirror 又依赖外网。
#   这里按需流式生成一个"够大且 magic 正确"的假 GGUF:
#     - 前 4 字节 "GGUF"(magic 校验用)
#     - 总长 ≥ MIN_MODEL_BYTES(100MB),其余为 0 —— 边生成边发,不落磁盘
#
# 用法(在 Muse/android 下):
#   python scripts/mock_gguf_server.py --port 8099
#   adb reverse tcp:8099 tcp:8099      # 让设备能访问宿主机的 127.0.0.1:8099
#
# 端点:
#   GET /health            → "ok"
#   GET /gguf/<name>.gguf  → 流式假 GGUF(Content-Length = 101MB)

import argparse
import http.server
import socketserver

CHUNK = b"\x00" * (1024 * 1024)
# 100MB 是 LocalModelManager.MIN_MODEL_BYTES 的门槛,留 1MB 余量
TOTAL_BYTES = 101 * 1024 * 1024


class Handler(http.server.BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def _send(self, body: bytes, status: int = 200):
        self.send_response(status)
        self.send_header("Content-Type", "application/octet-stream")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        if self.path.startswith("/health"):
            self._send(b"ok")
            return
        if self.path.startswith("/gguf/"):
            self.send_response(200)
            self.send_header("Content-Type", "application/octet-stream")
            self.send_header("Content-Length", str(TOTAL_BYTES))
            self.end_headers()
            try:
                self.wfile.write(b"GGUF")  # magic 必须是文件前 4 字节
                sent = 4
                while sent < TOTAL_BYTES:
                    n = min(len(CHUNK), TOTAL_BYTES - sent)
                    self.wfile.write(CHUNK[:n])
                    sent += n
            except (BrokenPipeError, ConnectionResetError):
                pass  # 客户端取消下载是正常路径
            return
        self._send(b"not found", 404)

    def log_message(self, fmt, *args):
        print("[mock-gguf] " + (fmt % args), flush=True)


class Server(socketserver.ThreadingTCPServer):
    allow_reuse_address = True
    daemon_threads = True


if __name__ == "__main__":
    ap = argparse.ArgumentParser()
    ap.add_argument("--port", type=int, default=8099)
    args = ap.parse_args()
    with Server(("127.0.0.1", args.port), Handler) as httpd:
        print(f"[mock-gguf] listening on 127.0.0.1:{args.port}", flush=True)
        httpd.serve_forever()
