#!/usr/bin/env python3
"""Round 13: Module Store GitHub source label - the store card shows
GitHub as a source next to Sovereign Repo (founder decision,
2026-10-29). Not a new backend: ModuleRepositoryClient already pulls
the curated catalog from
raw.githubusercontent.com/biohazard12/sovereign-modules/main/repo.json,
so the honest label names both. Mechanical asserted edit on the
Round 12 v2 MainActivity.kt base (fa2724bf): the Module Store card
exists twice (two Modules-tab style variants), byte-identical blocks,
and BOTH change."""
import hashlib, pathlib

SRC = pathlib.Path.home() / "workspace/sovereign/code/MainActivity.kt"
DST = pathlib.Path.home() / "workspace/edit-round13/MainActivity.kt"
DST.parent.mkdir(parents=True, exist_ok=True)

data = SRC.read_bytes()
assert hashlib.sha256(data).hexdigest().startswith("fa2724bf"), "base hash drift"
text = data.decode("utf-8")

OLD = 'StatusRow("Source", "Sovereign Repo", true)'
NEW = 'StatusRow("Source", "Sovereign Repo + GitHub", true)'
n = text.count(OLD)
assert n == 2, f"Module Store Source anchor found {n} times (need exactly 2)"
text = text.replace(OLD, NEW)
print("ok both Module Store Source rows -> Sovereign Repo + GitHub")

out = text.encode("utf-8")
DST.write_bytes(out)
h = hashlib.sha256(out).hexdigest()
print(f"wrote {DST} {len(out)} bytes sha256 {h}")
assert len(out) == len(data) + 18, "delta must be +9 chars x 2 rows"
b_open, b_close = data.decode('utf-8').count('{'), data.decode('utf-8').count('}')
n_open, n_close = text.count('{'), text.count('}')
assert (n_open - b_open) == (n_close - b_close) == 0, "brace delta must be zero"
print("BUILD OK")
