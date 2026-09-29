# SPDX-License-Identifier: Apache-2.0
# e2e mock vendor upstream — OpenAI 兼容 /chat/completions 假上游
# 用途: adb reverse tcp:18080 tcp:18080 后,emulator 内基座直连 127.0.0.1:18080
import json
from http.server import BaseHTTPRequestHandler, HTTPServer

class H(BaseHTTPRequestHandler):
    def do_POST(self):
        n = int(self.headers.get("Content-Length", 0))
        body = self.rfile.read(n)
        try:
            req = json.loads(body)
        except Exception:
            req = {}
        print(f"[mock] POST {self.path} auth={self.headers.get('Authorization')} model={req.get('model')} msg={req.get('messages')}", flush=True)
        model = req.get("model", "?")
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
        data = json.dumps(resp).encode()
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def log_message(self, *a):
        pass

if __name__ == "__main__":
    print("[mock] listening on 0.0.0.0:18080 (OpenAI compatible)", flush=True)
    HTTPServer(("0.0.0.0", 18080), H).serve_forever()
