"""Run Knowledge Hub benchmark requests against local llama.cpp models and save raw replies."""

import argparse
import json
from pathlib import Path
import socket
import subprocess
import time
from urllib.error import URLError
from urllib.request import ProxyHandler, Request, build_opener


def run_model(binary: Path, weight: Path, cases: list, work: Path, index: int, threads: int):
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        port = sock.getsockname()[1]
    base = f"http://127.0.0.1:{port}"
    client = build_opener(ProxyHandler({}))
    with (work / f"llama-{index}.log").open("w") as log:
        server = subprocess.Popen([
            str(binary), "-m", str(weight), "--host", "127.0.0.1", "--port", str(port),
            "-c", "8192", "-t", str(threads), "-np", "1", "--no-webui",
            "--no-ui-mcp-proxy", "--alias", "benchmark-model",
        ], stdout=log, stderr=subprocess.STDOUT)
        try:
            for _ in range(120):
                if server.poll() is not None:
                    raise RuntimeError(f"Model process exited, see llama-{index}.log")
                try:
                    with client.open(base + "/health", timeout=2):
                        break
                except (URLError, TimeoutError):
                    time.sleep(0.5)
            else:
                raise TimeoutError(f"Model failed to load, see llama-{index}.log")
            for case in cases:
                start = time.monotonic()
                result = {"case": case["id"], "model": weight.name}
                try:
                    request = Request(base + "/v1/chat/completions", method="POST",
                                      data=json.dumps(case["body"], ensure_ascii=False).encode(),
                                      headers={"Content-Type": "application/json"})
                    with client.open(request, timeout=160) as reply:
                        result["result"] = json.load(reply)
                except (URLError, TimeoutError, ValueError) as error:
                    result["error"] = str(error)
                result["seconds"] = round(time.monotonic() - start, 3)
                print(f"{weight.name} {case['id']}: {result.get('error', 'OK')} {result['seconds']} s", flush=True)
                yield result
        finally:
            server.terminate()
            try:
                server.wait(timeout=10)
            except subprocess.TimeoutExpired:
                server.kill()
                server.wait()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("work", type=Path)
    parser.add_argument("server", type=Path)
    parser.add_argument("weights", type=Path, nargs="+")
    parser.add_argument("--threads", type=int, default=3)
    args = parser.parse_args()
    cases = json.loads((args.work / "requests.json").read_text())
    output = args.work / "responses.json"
    output.unlink(missing_ok=True)
    rows = []
    for index, weight in enumerate(args.weights):
        for row in run_model(args.server.resolve(), weight.resolve(), cases, args.work, index, args.threads):
            rows.append(row)
            temporary = output.with_suffix(".tmp")
            temporary.write_text(json.dumps(rows, ensure_ascii=False, indent=2))
            temporary.replace(output)


if __name__ == "__main__":
    main()
