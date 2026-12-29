#!/usr/bin/env python3
"""Run the tvOS and watchOS tests of KiteJS in Apple's simulators.

`./kotlin test` starts the test programs of these platforms outside a simulator, where they end at once.
This script links each module's tests with the Kotlin Toolchain and runs them with `simctl spawn`. It
needs a Mac with Xcode and a simulator device of each platform. It does not boot the device.

Usage: python3 tools/simulator-tests/run.py [--platform tvosSimulatorArm64|watchosSimulatorArm64]
                                            [--module <name>] [--filter <pattern>]
"""
import argparse
import json
from pathlib import Path
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[2]
# The modules with tests. kitejs-testkit has none of its own.
MODULES = ("kitejs-api", "kitejs-rhino", "kitejs-quickjs", "kitejs-coroutines", "kitejs")
# Toolchain platform -> how simctl names the runtimes of its system.
PLATFORMS = {"tvosSimulatorArm64": "tvOS", "watchosSimulatorArm64": "watchOS"}


def run(*args):
    print("Running " + " ".join(str(a) for a in args[:4]) + (" ..." if len(args) > 4 else ""), flush=True)
    subprocess.run([str(a) for a in args], cwd=ROOT, check=True)


def device(system):
    """The identifier of a simulator device on the newest installed runtime of [system]."""
    listed = subprocess.run(["xcrun", "simctl", "list", "devices", "available", "--json"],
                            check=True, text=True, stdout=subprocess.PIPE).stdout
    found = []
    for runtime, devices in json.loads(listed)["devices"].items():
        name = runtime.rsplit(".", 1)[-1]  # such as tvOS-27-2
        if name.startswith(system + "-") and devices:
            version = [int(part) for part in name.split("-")[1:] if part.isdigit()]
            found.append((version, devices[0]["udid"]))
    if not found:
        raise RuntimeError(f"No {system} simulator device. Run `xcodebuild -downloadPlatform {system}` first.")
    return max(found)[1]


def test(module, platform, udid, test_filter):
    task = platform[0].upper() + platform[1:]
    run(ROOT / "kotlin", "task", f":{module}:link{task}TestDebug")
    program = ROOT / f"build/tasks/_{module}_link{task}TestDebug/{module}_test.kexe"
    options = [f"--ktest_filter={test_filter}"] if test_filter else []
    print(f"{module} {platform}:", flush=True)
    run("xcrun", "simctl", "spawn", "--standalone", udid, program, *options)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--platform", choices=tuple(PLATFORMS), action="append",
                        help="run one platform; repeat it for both (default: both)")
    parser.add_argument("--module", action="append", choices=MODULES, help="run one module; repeat it for more")
    parser.add_argument("--filter", help="run only the tests whose full name matches this pattern, such as '*Date*'")
    args = parser.parse_args()
    failed = []
    # One failing module does not stop the others, so a run reports every failure at once.
    for platform in args.platform or PLATFORMS:
        udid = device(PLATFORMS[platform])
        for module in args.module or MODULES:
            try:
                test(module, platform, udid, args.filter)
            except subprocess.CalledProcessError:
                failed.append(f"{module} {platform}")
    if failed:
        raise RuntimeError("Failed: " + ", ".join(failed))


if __name__ == "__main__":
    try:
        main()
    except (subprocess.CalledProcessError, RuntimeError, OSError) as error:
        print(str(error), file=sys.stderr)
        sys.exit(1)
