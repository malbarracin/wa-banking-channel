#!/usr/bin/env python3
"""Verifica cada componente Maven con wrapper propio."""
import os
from pathlib import Path
import subprocess
import sys
import time

root = Path(__file__).resolve().parent.parent
skip = {".git", ".opensoma", ".agents", ".codex", "target", "build", "dist", "node_modules", ".venv"}
wrapper = "mvnw.cmd" if os.name == "nt" else "mvnw"
components = []
for directory, directories, files in os.walk(root):
    directories[:] = sorted(name for name in directories if name not in skip)
    if "pom.xml" in files and wrapper in files:
        components.append(Path(directory))
        directories[:] = []
failed = 0
for component in components:
    log = component / "target" / "verify.log"
    log.parent.mkdir(exist_ok=True)
    start = time.monotonic()
    command = [str(component / wrapper) if os.name == "nt" else "./mvnw", "-q", "-B", "verify"]
    with log.open("w", encoding="utf-8", errors="replace") as output:
        result = subprocess.run(command, cwd=component, stdout=output, stderr=subprocess.STDOUT, check=False)
    name = component.relative_to(root).as_posix()
    if result.returncode:
        failed += 1
        print(f"FALLÓ {name}: {log}")
        lines = log.read_text(encoding="utf-8", errors="replace").splitlines()
        print("\n".join([line for line in lines if "ERROR" in line or "FAIL" in line][-60:] or lines[-40:]))
    else:
        print(f"OK {name} ({time.monotonic() - start:.1f} s)")
print(f"{len(components)} componentes: {len(components) - failed} OK, {failed} falló")
sys.exit(bool(failed))
