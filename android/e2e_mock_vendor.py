# SPDX-License-Identifier: Apache-2.0
# e2e mock vendor upstream — OpenAI 兼容 /chat/completions 假上游(Sprint 59 支持 SSE 流式)
# 用途: adb reverse tcp:18080 tcp:18080 后,emulator 内基座直连 127.0.0.1:18080
import json
import time
from http.server import BaseHTTPRequestHandler, HTTPServer

class H(BaseHTTPRequestHandler):
    def do_POST(self):
        n = int(self.headers.get("Content-Length", 0))
        body = self.rfile.read(n)
        try:
            req = json.loads(body)
        except Exception:
            req = {}
        streaming = bool(req.get("stream"))
        model = req.get("model", "?")
        print(f"[mock] POST {self.path} auth={self.headers.get('Authorization')} model={model} stream={streaming}", flush=True)

        if streaming:
            # 注意:不手写 Transfer-Encoding: chunked 帧 —— Python BaseHTTPRequestHandler
            # 不会替我们转码,手写帧字节会原样进 body(Go 客户端按头解码反而看到帧)。
            # 不设 Content-Length + HTTP/1.0 默认 = 连接关闭语义,SSE 读取到 EOF 为止。
            self.send_response(200)
            self.send_header("Content-Type", "text/event-stream")
            self.end_headers()
            for piece in ["【云端", "流式", "·e2e】", "model=", model, " 配置成功"]:
                payload = json.dumps({
                    "choices": [{"index": 0, "delta": {"content": piece}, "finish_reason": None}],
                }, ensure_ascii=False)
                self.wfile.write(f"data: {payload}\n\n".encode())
                self.wfile.flush()
                time.sleep(0.15)
            self.wfile.write(b"data: [DONE]\n\n")
            self.wfile.flush()
            self.close_connection = True
            return

        resp = {
            "id": "chatcmpl-mock-e2e",
            "object": "chat.completion",
            "model": model,
            "choices": [{
                "index": 0,
                "message": {"role": "assistant", "content": f"【云端直连·e2e】model={model} 配置成功"},
                "finish_reason": "stop",
            }],
            "usage": {"prompt_tokens": 5, "completion_tokens": 9, "total_tokens": 14},
        }
        data = json.dumps(resp, ensure_ascii=False).encode()
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def log_message(self, *a):
        pass

if __name__ == "__main__":
    print("[mock] listening on 0.0.0.0:18080 (OpenAI compatible, stream supported)", flush=True)
    HTTPServer(("0.0.0.0", 18080), H).serve_forever()
