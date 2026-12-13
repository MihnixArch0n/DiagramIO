"""Run 20 async exporters + 50 concurrent readers."""

import os
import sys
import secrets
import subprocess
from pathlib import Path

import requests
from seed import json_call, diagram_payload

ROOT = Path(__file__).resolve().parents[2]
BASE = "http://127.0.0.1:8081"
RESULTS = ROOT / "benchmarks/concurrency/results/mixed"

RESULTS.mkdir(parents=True, exist_ok=True)

session = requests.Session()
suffix = secrets.token_hex(6)
username = "bench_export_" + suffix
email = username + "@example.com"
password = secrets.token_urlsafe(24)

json_call(
    session, "POST", BASE + "/api/v1/auth/register",
    [201], json={
        "username": username,
        "email": email,
        "password": password,
    }
)

auth = json_call(
    session, "POST", BASE + "/api/v1/auth/login",
    [200], json={
        "email": email,
        "password": password,
    }
)

bearer = auth["accessToken"]
session.headers["Authorization"] = "Bearer " + bearer

title = "BENCH_EXPORT_" + suffix

created = json_call(
    session, "POST", BASE + "/api/v1/diagrams",
    [201], json={
        "title": title,
        "diagramType": "ERD",
    }
)

diagram_id = created["id"]
payload, size = diagram_payload(128, 0)

json_call(
    session, "PUT",
    BASE + "/api/v1/diagrams/" + diagram_id,
    [200], json={
        "title": title,
        "diagramType": "ERD",
        "version": created["version"],
        "data": payload,
        "isPublic": False,
    }
)

print("Export fixture created:", diagram_id, flush=True)
print("Payload KiB:", round(size / 1024, 2), flush=True)

env = os.environ.copy()
env["DIAGRAMIO_FIXTURES"] = str(
    ROOT / "benchmarks/concurrency/fixtures.json"
)
env["DIAGRAMIO_EXPORT_DIAGRAM_ID"] = diagram_id
env["DIAGRAMIO_EXPORT_BEARER_TOKEN"] = bearer
env["DIAGRAMIO_ACCEPT_ENCODING"] = "gzip"

command = [
    sys.executable, "-m", "locust",
    "-f", "tests/locust/locustfile.py",
    "ExportSubmitUser", "BulkheadReadUser",
    "--headless",
    "--host", BASE,
    "--users", "70",
    "--spawn-rate", "70",
    "--run-time", "90s",
    "--only-summary",
    "--csv", str(RESULTS / "mixed_70"),
    "--html", str(RESULTS / "mixed_70.html"),
    "--exit-code-on-error", "1",
]

result = subprocess.run(command, cwd=ROOT, env=env)

print("Locust exit code:", result.returncode)
print("Export fixture retained for inspection:", diagram_id)

sys.exit(result.returncode)
