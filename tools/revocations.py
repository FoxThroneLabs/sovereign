#!/usr/bin/env python3
"""Maintain Sovereign's signed module revocation list.

The list (revocations.json, published at the root of the
sovereign-modules repo) names module releases Sovereign has pulled:
module id + version_code, a short public reason, and a date. It is
trusted by the app only with its detached signature
(revocations.json.sig) verifying against the dedicated module
signing key — so every change here re-signs the list.

Usage (from the repo root):
  tools/revocations.py [--file revocations.json] list
  tools/revocations.py [--file revocations.json] add <id> <version_code> <reason>
  tools/revocations.py [--file revocations.json] remove <id> <version_code>
  tools/revocations.py [--file revocations.json] sign

add/remove rewrite the JSON (updated = today) and re-sign; sign
only re-signs the file as it stands. Signing runs
tools/SignModule.java with module-signing.properties (gitignored;
the keystore lives outside the repo) — the same key and tooling as
module signing. Publishing is a separate step: put both files at
the sovereign-modules repo root (the app fetches them from there).

Exit codes: 0 ok, 1 signing/IO failure, 2 usage.
"""

import json
import os
import subprocess
import sys
from datetime import date
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parent.parent
PROPS = os.environ.get("MODULE_SIGNING_PROPERTIES", "module-signing.properties")


def java_bin() -> str:
    java_home = os.environ.get("JAVA_HOME")
    if java_home and Path(java_home, "bin", "java").exists():
        return str(Path(java_home, "bin", "java"))
    return "java"


def sign(list_path: Path) -> None:
    sig_path = list_path.with_suffix(list_path.suffix + ".sig")
    result = subprocess.run(
        [
            java_bin(),
            str(REPO_ROOT / "tools" / "SignModule.java"),
            "--props",
            PROPS,
            "sign-file",
            str(list_path),
        ],
        cwd=REPO_ROOT,
        capture_output=True,
        text=True,
    )
    if result.returncode != 0:
        sys.stderr.write(result.stderr)
        raise SystemExit(f"signing failed for {list_path}")
    sig_path.write_text(result.stdout.strip() + "\n", encoding="utf-8")
    print(f"signed -> {sig_path}")


def load(list_path: Path) -> dict:
    if list_path.exists():
        return json.loads(list_path.read_text(encoding="utf-8"))
    return {"format": 1, "updated": str(date.today()), "revocations": []}


def save(list_path: Path, doc: dict) -> None:
    doc["updated"] = str(date.today())
    list_path.write_text(
        json.dumps(doc, indent=2, ensure_ascii=False) + "\n", encoding="utf-8"
    )
    print(f"wrote {list_path} ({len(doc['revocations'])} revocation(s))")


def main(argv: list[str]) -> int:
    args = list(argv)
    list_path = Path("revocations.json")
    if args[:1] == ["--file"]:
        if len(args) < 3:
            sys.stderr.write(__doc__)
            return 2
        list_path = Path(args[1])
        args = args[2:]
    if not args:
        sys.stderr.write(__doc__)
        return 2

    cmd, rest = args[0], args[1:]
    doc = load(list_path)

    if cmd == "list":
        if not doc["revocations"]:
            print("(empty — nothing revoked)")
        for entry in doc["revocations"]:
            print(
                f"{entry['id']} version_code={entry['version_code']} "
                f"date={entry.get('date', '')} reason={entry.get('reason', '')}"
            )
        return 0

    if cmd == "add":
        if len(rest) < 3:
            sys.stderr.write("usage: add <id> <version_code> <reason>\n")
            return 2
        module_id, version_code, reason = rest[0], int(rest[1]), " ".join(rest[2:])
        doc["revocations"] = [
            e
            for e in doc["revocations"]
            if not (e["id"] == module_id and int(e["version_code"]) == version_code)
        ]
        doc["revocations"].append(
            {
                "id": module_id,
                "version_code": version_code,
                "reason": reason,
                "date": str(date.today()),
            }
        )
        save(list_path, doc)
        sign(list_path)
        return 0

    if cmd == "remove":
        if len(rest) != 2:
            sys.stderr.write("usage: remove <id> <version_code>\n")
            return 2
        module_id, version_code = rest[0], int(rest[1])
        before = len(doc["revocations"])
        doc["revocations"] = [
            e
            for e in doc["revocations"]
            if not (e["id"] == module_id and int(e["version_code"]) == version_code)
        ]
        if len(doc["revocations"]) == before:
            print(f"no entry for {module_id} version_code={version_code}")
            return 0
        save(list_path, doc)
        sign(list_path)
        return 0

    if cmd == "sign":
        sign(list_path)
        return 0

    sys.stderr.write(__doc__)
    return 2


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:]))
