#!/usr/bin/env python3
"""
MuseCloud 转发代理 — Sprint 46 emulator 网络隔离突破方案 A

emuator 网络隔离,无法直连 115.191.42.13(MuseCloud)。
host 能通 115.191.42.13(已 ping 验证 42ms)。

本代理:
  1. host localhost:8443 监听 HTTP(emulator 通过 adb reverse 转发到这里)
  2. 收到请求后,以 HTTPS 转发到 https://115.191.42.13:443,带 MuseCloud 自签 CA 验签
  3. 把响应原样回给 emulator

依赖:
  - host localhost 安装了 MuseCloud 自签 CA(放 ./muse_cloud_ca.crt)
  - adb reverse tcp:8443 tcp:8443(由 museproxy.sh 启动脚本做)

用法:
  ./scripts/musecloud_proxy.py [--port 8443] [--target https://115.191.42.13:443]
"""

import argparse
import http.server
import json
import logging
import os
import ssl
import sys
import urllib.request
import urllib.error
from http import HTTPStatus

logging.basicConfig(
    level=logging.INFO,
    format='%(asctime)s [%(levelname)s] %(message)s',
    datefmt='%H:%M:%S',
)
log = logging.getLogger("musecloud-proxy")


class MuseCloudProxyHandler(http.server.BaseHTTPRequestHandler):
    target_base: str = "https://115.191.42.13:443"
    ca_cert_path: str = os.path.join(os.path.dirname(__file__), "muse_cloud_ca.crt")

    # 全局共享 SSL context(每个请求新建一次握手太慢)
    _ssl_ctx = None

    @classmethod
    def get_ssl_ctx(cls) -> ssl.SSLContext:
        if cls._ssl_ctx is not None:
            return cls._ssl_ctx
        ctx = ssl.create_default_context()
        if os.path.exists(cls.ca_cert_path):
            ctx.load_verify_locations(cls.ca_cert_path)
            log.info("Loaded MuseCloud CA: %s", cls.ca_cert_path)
        else:
            log.warning("MuseCloud CA not found at %s — falling back to system CAs (may fail TLS verify)",
                        cls.ca_cert_path)
        cls._ssl_ctx = ctx
        return cls._ssl_ctx

    def _proxy(self, method: str):
        # 1. 读 body
        content_length = int(self.headers.get('Content-Length', 0) or 0)
        body = self.rfile.read(content_length) if content_length > 0 else None

        # 2. 构造 upstream URL
        upstream_url = self.target_base.rstrip("/") + self.path

        # 3. 透传 headers(去掉 hop-by-hop + 长度相关)
        fwd_headers = {}
        skip = {
            "host", "content-length", "connection", "transfer-encoding",
            "accept-encoding",  # 关掉 gzip 避免要解压
            "proxy-connection",
        }
        for k, v in self.headers.items():
            if k.lower() not in skip:
                fwd_headers[k] = v

        # 4. 发 upstream 请求
        req = urllib.request.Request(
            url=upstream_url,
            data=body,
            method=method,
            headers=fwd_headers,
        )
        log.info("→ %s %s (body=%d bytes, host=%s)",
                 method, self.path, content_length, self.headers.get('Host', '?'))
        try:
            with urllib.request.urlopen(req, context=self.get_ssl_ctx(), timeout=30) as resp:
                resp_body = resp.read()
                resp_status = resp.status
                resp_headers = dict(resp.getheaders())
        except urllib.error.HTTPError as e:
            resp_body = e.read() if e.fp else b""
            resp_status = e.code
            resp_headers = dict(e.headers.items()) if e.headers else {}
            log.warning("upstream HTTP %d for %s %s: %s", resp_status, method, self.path, resp_body[:200])
        except Exception as e:
            log.exception("proxy error: %s", e)
            self.send_error(HTTPStatus.BAD_GATEWAY, str(e))
            return

        # 5. 回写响应
        self.send_response(resp_status)
        skip_resp = {"transfer-encoding", "connection", "content-encoding"}
        for k, v in resp_headers.items():
            if k.lower() not in skip_resp:
                # 用 lower 保持一致性(BaseHTTPRequestHandler 用 case-insensitive 找)
                self.send_header(k, v)
        self.send_header("Content-Length", str(len(resp_body)))
        self.end_headers()
        self.wfile.write(resp_body)
        log.info("← %d %s %s (%d bytes)", resp_status, method, self.path, len(resp_body))

    def do_GET(self): self._proxy("GET")
    def do_POST(self): self._proxy("POST")
    def do_PUT(self): self._proxy("PUT")
    def do_DELETE(self): self._proxy("DELETE")
    def do_PATCH(self): self._proxy("PATCH")
    def do_OPTIONS(self): self._proxy("OPTIONS")

    def log_message(self, fmt, *args):
        # 抑制 BaseHTTPServer 默认 stderr 日志(我们用 logging 接管)
        pass


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--port", type=int, default=8443, help="listen port (default 8443)")
    parser.add_argument("--target", default="https://115.191.42.13:443", help="upstream MuseCloud URL")
    parser.add_argument("--ca-cert", default=None, help="path to MuseCloud CA cert (default ./muse_cloud_ca.crt)")
    args = parser.parse_args()

    MuseCloudProxyHandler.target_base = args.target
    if args.ca_cert:
        MuseCloudProxyHandler.ca_cert_path = args.ca_cert

    server = http.server.ThreadingHTTPServer(("127.0.0.1", args.port), MuseCloudProxyHandler)
    log.info("MuseCloud proxy listening on http://127.0.0.1:%d → %s", args.port, args.target)
    log.info("Test: curl http://127.0.0.1:%d/api/v1/auth/register -X POST -d '{}' -H 'Content-Type: application/json'", args.port)
    log.info("adb reverse: adb reverse tcp:%d tcp:%d", args.port, args.port)
    log.info("Press Ctrl+C to stop")
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        log.info("shutting down")
        server.shutdown()


if __name__ == "__main__":
    main()
