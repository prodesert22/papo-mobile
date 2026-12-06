"""Escolhe um iPhone do simulador para os testes: o do iOS mais novo instalado. Imprime o UDID.
Uso: xcrun simctl list devices available --json | python3 -I iosApp/scripts/pick_simulator.py
"""

import json
import re
import sys


def runtime_version(runtime):
    # com.apple.CoreSimulator.SimRuntime.iOS-18-2 -> (18, 2)
    match = re.search(r"iOS-(\d+)-(\d+)", runtime)
    return tuple(int(part) for part in match.groups()) if match else None


def pick(listing):
    candidates = []
    for runtime, devices in listing["devices"].items():
        version = runtime_version(runtime)
        if version is None:
            continue
        for device in devices:
            if device.get("isAvailable", True) and device["name"].startswith("iPhone"):
                candidates.append((version, device["name"], device["udid"]))
    if not candidates:
        raise SystemExit("nenhum iPhone disponível no simulador")
    candidates.sort()
    return candidates[-1]


if __name__ == "__main__":
    version, name, udid = pick(json.load(sys.stdin))
    print(f"{name} (iOS {version[0]}.{version[1]})", file=sys.stderr)
    print(udid)
