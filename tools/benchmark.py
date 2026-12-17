"""Measure one release in the isolated AVD created by start-benchmark.ps1."""
import argparse
import hashlib
import json
import os
import queue
import re
import secrets
import statistics
import subprocess
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SDK = Path(os.environ.get("ANDROID_HOME") or Path.home() / "AppData/Local/Android/Sdk")
ADB = [str(SDK / "platform-tools/adb.exe"), "-s", "emulator-5560"]
PACKAGES = {"gecko": ("br.com.orla.browser", ".MainActivity"),
            "cws": ("br.com.orla.chromiumapp", "com.google.android.apps.chrome.Main")}
PAGE = b"""<!doctype html><meta charset=utf-8><title>Orla local</title>
<style>main{display:grid;grid-template-columns:repeat(4,1fr);gap:12px}
article{padding:1em;background:linear-gradient(20deg,#fcf7f3,#a4e7ce)}</style>
<main></main><script>
for(let i=0;i<240;i++){
 const item=document.createElement("article");
 item.textContent="Orla "+i+" - Lorem ipsum dolor sit amet. ".repeat(6);
 document.querySelector("main").appendChild(item);
}
addEventListener("load",()=>setTimeout(()=>{
 const n=performance.getEntriesByType("navigation")[0];
 fetch(location.href,{method:"POST",body:JSON.stringify({
   load_ms:n.loadEventEnd-n.startTime, dom_ms:n.domContentLoadedEventEnd-n.startTime,
   viewport:innerWidth, count:document.querySelectorAll("article").length
 })});
},0));
</script>"""


class Probe(BaseHTTPRequestHandler):
    def log_message(self, *_):
        pass

    def do_GET(self):
        if self.path != self.server.current_path:
            return self.send_error(404)
        self.send_response(200)
        self.send_header("Content-Type", "text/html; charset=utf-8")
        self.send_header("Cache-Control", "no-store")
        self.send_header("Content-Length", str(len(PAGE)))
        self.end_headers()
        self.wfile.write(PAGE)

    def do_POST(self):
        size = int(self.headers.get("Content-Length", 0))
        if self.path != self.server.current_path or not 0 < size < 256:
            return self.send_error(400)
        result = json.loads(self.rfile.read(size))
        self.send_response(204)
        self.end_headers()
        self.server.results.put((self.path, result, time.perf_counter()))


def adb(*args, timeout=30):
    proc = subprocess.run(ADB + list(args), capture_output=True, text=True,
                          encoding="utf-8", errors="replace", timeout=timeout)
    if proc.returncode:
        raise RuntimeError(proc.stderr[-300:] or proc.stdout[-300:])
    return proc.stdout.strip()


def shell(*args):
    return adb("shell", *args)


def launch(component, url=None):
    args = ["am", "start", "-W", "-n", component]
    if url is None:
        args.extend(["-a", "android.intent.action.MAIN", "-c", "android.intent.category.LAUNCHER"])
    else:
        args = ["am", "start", "-W", "-p", component.split("/")[0],
                "-a", "android.intent.action.VIEW", "-d", url]
    out = shell(*args)
    if "Status: ok" not in out:
        raise RuntimeError("Activity did not start")
    if url is None:
        if "LaunchState: COLD" not in out:
            raise RuntimeError("Expected cold start")
        return int(re.search(r"TotalTime:\s+(\d+)", out)[1])


def visit(component, server, port):
    path = "/" + secrets.token_hex(12)
    server.current_path = path
    start = time.perf_counter()
    launch(component, f"http://127.0.0.1:{port}{path}")
    try:
        returned_path, result, end = server.results.get(timeout=30)
    except queue.Empty as exc:
        raise RuntimeError("Local page did not report a load event") from exc
    if returned_path != path or result["count"] != 240 or result["load_ms"] < 0:
        raise RuntimeError("Invalid test page or load time")
    return {**result, "intent_to_report_ms": round((end-start)*1000)}


def battery():
    raw = shell("dumpsys", "battery")
    names = ("AC powered", "USB powered", "Wireless powered", "status",
             "level", "scale", "Charge counter", "charge counter", "voltage")
    values = {}
    for line in raw.splitlines():
        name, _, value = line.strip().partition(": ")
        if name in names:
            values[name] = value
    return values


def memory(package):
    # --package omits app zygotes and may miss native-only processes on API 37.
    for _ in range(3):
        processes = shell("ps -A -o PID,ARGS | grep -F br.com.orla.")
        pids = re.findall(r"(?m)^\s*(\d+)\s+" + re.escape(package) + r"(?=[:_ ]|$)", processes)
        if not pids:
            raise RuntimeError("App exited before PSS sampling")
        raw = shell("for p in " + " ".join(pids) +
                    "; do dumpsys meminfo --local -s $p | grep 'TOTAL PSS:'; done; true")
        values = re.findall(r"TOTAL PSS:\s*([\d,]+)", raw)
        if len(values) == len(pids):
            return sum(int(v.replace(",", "")) for v in values), len(pids)
    raise RuntimeError("Incomplete PSS sample")


def sample_cpu():
    # Drop the first cumulative interval. Filter the captured rows before they leave Android.
    return subprocess.Popen(ADB + ["shell", "top -b -n 16 -d 1 -o PID,%CPU,ARGS | "
        "grep -E 'PID|br[.]com[.]orla[.]'"], stdout=subprocess.PIPE,
        stderr=subprocess.PIPE, text=True, encoding="utf-8", errors="replace")


def finish_cpu(proc, package):
    stdout, stderr = proc.communicate(timeout=25)
    if proc.returncode:
        raise RuntimeError(stderr[-200:])
    readings = []
    counts = []
    for line in stdout.splitlines():
        fields = line.strip().split(maxsplit=2)
        if fields and fields[0] == "PID":
            readings.append(0.0)
            counts.append(0)
        elif len(fields) == 3 and fields[0].isdigit() and re.match(re.escape(package) + r"($|[:_ ])", fields[2]):
            cpu = fields[1]
            readings[-1] += float(cpu.strip("%"))
            counts[-1] += 1
    if len(readings) != 16 or min(counts[1:]) == 0:
        raise RuntimeError(f"Insufficient CPU samples: {counts}")
    return {"cpu_pct_one_core": [round(n, 1) for n in readings[1:]], "process_counts": counts[1:]}


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("engine", choices=PACKAGES)
    parser.add_argument("label", choices=("before", "after"))
    parser.add_argument("apk", type=Path)
    args = parser.parse_args()
    package, activity = PACKAGES[args.engine]
    component = package + "/" + activity
    if adb("emu", "avd", "name").splitlines()[0] != "OrlaBench37":
        raise RuntimeError("Use only the OrlaBench37 test AVD")
    if shell("getprop", "sys.boot_completed") != "1":
        raise RuntimeError("Boot is not complete")
    with args.apk.open("rb") as stream:
        apk_hash = hashlib.file_digest(stream, "sha256").hexdigest()
    apk_path = shell("pm", "path", package).splitlines()[0].removeprefix("package:")
    if shell("sha256sum", apk_path).split()[0] != apk_hash:
        raise RuntimeError("Installed APK is not the supplied APK")
    result = {"engine": args.engine, "variant": args.label, "apk_sha256": apk_hash,
              "apk_bytes": args.apk.stat().st_size, "page_sha256": hashlib.sha256(PAGE).hexdigest(),
              "android_api": shell("getprop", "ro.build.version.sdk"),
              "abi": shell("getprop", "ro.product.cpu.abi"),
              "mem_total_kib": int(shell("head -n 1 /proc/meminfo").split()[1]),
              "cores": int(shell("nproc")), "emulated_battery": True}
    with ThreadingHTTPServer(("127.0.0.1", 0), Probe) as server:
        server.current_path = None
        server.results = queue.Queue()
        port = adb("reverse", "tcp:0", f"tcp:{server.server_port}")
        threading.Thread(target=server.serve_forever, daemon=True).start()
        try:
            result["battery_before"] = battery()
            starts = []
            for n in range(6):
                shell("am", "force-stop", package)
                time.sleep(0.9)
                starts.append(launch(component))
                time.sleep(2.4)
                print(f"cold {n}: {starts[-1]} ms", flush=True)
            result["cold_ms"] = starts[1:]
            result["home_pss_kib"], result["home_processes"] = memory(package)
            visit(component, server, port)
            time.sleep(1.0)
            cpu = sample_cpu()
            start = time.perf_counter()
            pages = []
            for n in range(5):
                time.sleep(max(0, start + 1.3 + 1.5*n - time.perf_counter()))
                pages.append(visit(component, server, port))
                print(f"page {n+1}: {pages[-1]['load_ms']} ms", flush=True)
            result["pages"] = pages
            result["last_page_at_s"] = round(time.perf_counter() - start, 2)
            result.update(finish_cpu(cpu, package))
            result["tabs_pss_kib"], result["tabs_processes"] = memory(package)
            result["battery_after"] = battery()
        finally:
            adb("reverse", "--remove", "tcp:" + port)
            server.shutdown()
    result["median_cold_ms"] = statistics.median(result["cold_ms"])
    result["median_load_ms"] = statistics.median(p["load_ms"] for p in result["pages"])
    result["mean_cpu_pct_one_core"] = round(statistics.mean(result["cpu_pct_one_core"]), 1)
    output = ROOT / "benchmarks" / f"{args.engine}-{args.label}.json"
    output.parent.mkdir(exist_ok=True)
    output.write_text(json.dumps(result, indent=2) + "\n", encoding="utf-8")
    print("Saved", output.name)


if __name__ == "__main__":
    main()
