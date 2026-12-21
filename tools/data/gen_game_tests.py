#!/usr/bin/env python3
"""Writes data/cultivar/test_instance and test_environment from the @CultivarTest methods (26.1 reads tests from data).

Run from anywhere after adding, renaming or removing a test: python3 tools/data/gen_game_tests.py
"""
import json
import pathlib
import re
import shutil

ROOT = pathlib.Path(__file__).resolve().parents[2]
SRC = ROOT / "src/main/java/com/kragnoth/cultivar/gametest"
DATA = ROOT / "src/main/resources/data/cultivar"
TEST = re.compile(r"@CultivarTest(?:\(([^)]*)\))?\s+(?:public )?static void (\w+)\(")
NOON = {"type": "minecraft:clock_time", "clock": "minecraft:overworld", "time": 6000}


def snake(name):
    return re.sub(r"([a-z0-9])([A-Z])", r"\1_\2", name).lower()


def write(path, data):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(data, indent=2) + "\n")


def main():
    for folder in ("test_instance", "test_environment"):
        shutil.rmtree(DATA / folder, ignore_errors=True)
    environments, count = {"noon"}, 0
    for java in sorted(SRC.glob("*Tests.java")):
        folder = snake(java.stem.removesuffix("Tests"))
        for args, method in TEST.findall(java.read_text()):
            ticks = re.search(r"ticks = (\d+)", args or "")
            env = re.search(r'environment = "(\w+)"', args or "")
            env = env.group(1) if env else "noon"
            environments.add(env)
            name = f"cultivar:{folder}/{snake(method)}"
            write(DATA / "test_instance" / folder / f"{snake(method)}.json", {
                "type": "minecraft:function",
                "function": name,
                "environment": f"cultivar:{env}",
                "structure": "cultivar:empty",
                "max_ticks": int(ticks.group(1)) if ticks else 100,
            })
            count += 1
    for env in environments:
        write(DATA / "test_environment" / f"{env}.json", NOON)
    print(f"{count} tests, {len(environments)} environments")


if __name__ == "__main__":
    main()
