"""Synthetic Gecko smoke test. Use adb reverse tcp:8897 tcp:8897 on a test device."""
import json
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlsplit

PAGE = b"""<!doctype html><title>Orla local</title>
<style>body{background:white;color:black;font:24px sans-serif}</style>
<h1>Orla</h1><a href="/?utm_source=teste&amp;utm_medium=email">Testar limpeza da URL</a>
<pre>Teste local em andamento</pre>
<script>
const r={gpc:navigator.globalPrivacyControl===true, hostIce:false, iceComplete:false,
         desktop:!navigator.userAgent.includes('Mobile'), ads:false, bundle:false, layout980:innerWidth===980};
(async()=>{
    let pc;
    try {
        pc=new RTCPeerConnection({iceServers:[]});
        pc.onicecandidate=e=>{
            if(e.candidate?.type==='host')r.hostIce=true;
            if(e.candidate===null)r.iceComplete=true;
        };
        pc.createDataChannel('local');
        await pc.setLocalDescription(await pc.createOffer());
    } finally {setTimeout(()=>pc?.close(),4000);}
})().catch(()=>{});
setTimeout(()=>{
    r.dark=document.documentElement.hasAttribute('data-darkreader-mode');
    document.querySelector('pre').textContent=JSON.stringify(r,null,2);
    fetch('/result',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify(r)});
},4500);
</script>
<script src="/ads/banner.js"></script>
<script src="/ads.bundle.min.js"></script>"""


class Probe(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def reply(self, status, data=b"", mime="text/plain"):
        self.send_response(status)
        self.send_header("Content-Type", mime)
        self.send_header("Cache-Control", "no-store")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def do_GET(self):
        url = urlsplit(self.path)
        if url.path == "/":
            print("utm_source present:", "utm_source" in parse_qs(url.query),
                  "Sec-GPC:", self.headers.get("Sec-GPC") == "1", flush=True)
            self.reply(200, PAGE, "text/html")
        elif url.path == "/ads/banner.js":
            self.reply(200, b"r.ads=true;", "text/javascript")
        elif url.path == "/ads.bundle.min.js":
            self.reply(200, b"r.bundle=true;", "text/javascript")
        else:
            self.reply(404)

    def do_POST(self):
        if self.path != "/result" or self.headers.get("Origin") != "http://127.0.0.1:8897":
            return self.reply(403)
        try:
            size = int(self.headers.get("Content-Length", "0"))
            if not 0 < size < 1024:
                return self.reply(400)
            data = json.loads(self.rfile.read(size))
            fields = ("gpc", "desktop", "layout980", "dark", "ads", "bundle", "hostIce", "iceComplete")
            if not isinstance(data, dict) or not all(isinstance(data.get(k), bool) for k in fields):
                return self.reply(400)
        except ValueError:
            return self.reply(400)
        print(json.dumps({k: data[k] for k in fields}), flush=True)
        self.reply(204)


if __name__ == "__main__":
    with ThreadingHTTPServer(("127.0.0.1", 8897), Probe) as server:
        server.serve_forever()
