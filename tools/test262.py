#!/usr/bin/env python3
"""Run the test262 parity test, or replay its corpus on one platform. CONTRIBUTING.md describes both.

  python3 tools/test262.py parity [--filter built-ins/Array]
  python3 tools/test262.py replay --platform jvm|android|js|wasmJs|linuxX64|macosArm64|iosSimulatorArm64|tvosSimulatorArm64|...
  python3 tools/test262.py replay --engine quickjs --platform jvm [--update]

Both runs set KITEJS_TEST262, which makes build-plugins/test262 add the test262 sources to the tests of
the engine's module. Requires Python 3.11 or later.
"""
import argparse
import json
import os
from pathlib import Path
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[1]
PYTHON = sys.executable or "python3"
if sys.platform == "win32":
    # kotlin.bat unpacks the toolchain with the tar of Windows. In Git Bash another tar comes first,
    # which takes C: for the name of a host.
    os.environ["PATH"] = os.path.join(os.environ["SystemRoot"], "System32") + os.pathsep + os.environ["PATH"]
KOTLIN = str(ROOT / ("kotlin.bat" if sys.platform == "win32" else "kotlin"))
DEFAULT_BUNDLE = ROOT / "kitejs-rhino/build/test262/corpus"
# The producer's heap, so a case that fits there does not run out of memory in a replay.
HEAP = "-Xmx4g"


def parity(args):
    env = dict(os.environ, KITEJS_TEST262="parity")
    jvm_args = f"{HEAP} -Dtest262.filter={args.filter} -Dtest262.root={args.root}"
    subprocess.run([KOTLIN, "test", "-m", "kitejs-rhino", "-p", "jvm",
                    "--include-classes=io.github.yuroyami.kitejs.rhino.Test262ParityTest",
                    "--include-classes=io.github.yuroyami.kitejs.rhino.Test262ModuleTest",
                    f"--jvm-args={jvm_args}"], cwd=ROOT, env=env, check=True)
    subprocess.run([PYTHON, str(ROOT / "tools/test262-corpus.py"), "pack", "--corpus", str(args.root)],
                   cwd=ROOT, check=True)


def replay(args):
    bundle = Path(args.bundle).resolve()
    corpus = str(ROOT / "tools/test262-corpus.py")
    subprocess.run([PYTHON, corpus, "validate", "--bundle", str(bundle)], cwd=ROOT, check=True)
    module = f"kitejs-{args.engine}"
    env = dict(os.environ, KITEJS_TEST262="replay", KITEJS_TEST262_BUNDLE=str(bundle))
    if args.platform in ("js", "wasmJs"):
        command = [PYTHON, str(ROOT / "tools/web-tests/run.py"), "--module", module,
                   "--platform", args.platform, "--filter", "Test262SliceTest"]
    elif args.platform in ("tvosSimulatorArm64", "watchosSimulatorArm64"):
        command = [PYTHON, str(ROOT / "tools/simulator-tests/run.py"), "--module", module,
                   "--platform", args.platform, "--filter", "*Test262SliceTest*"]
    else:
        command = [KOTLIN, "test", "-m", module, "-p", args.platform,
                   "--include-classes=*Test262SliceTest", f"--jvm-args={HEAP}"]
    results = ROOT / module / "build/test-results" / args.platform
    results.mkdir(parents=True, exist_ok=True)
    log = results / "replay.log"
    # The console output carries the TEST262_RESULT line on every platform, so it is kept for the report.
    with log.open("w", encoding="utf-8") as out:
        process = subprocess.Popen(command, cwd=ROOT, env=env, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                                   text=True, encoding="utf-8", errors="replace")
        for line in process.stdout:
            sys.stdout.write(line)
            out.write(line)
        code = process.wait()
        out.write(f"TEST262_REPLAY_EXIT={code}\n")
    if args.update:
        update(log, bundle)
        return
    if code != 0:
        sys.exit(code)
    subprocess.run([PYTHON, corpus, "report", "--bundle", str(bundle), "--output", str(results)], cwd=ROOT, check=True)


def update(log, bundle):
    """Writes the failures of a finished QuickJS replay to the list, under the comment that it begins with."""
    if json.loads((bundle / "manifest.json").read_text(encoding="utf-8")).get("filter"):
        sys.exit("test262: the corpus holds a part of the cases only, so the list stays as it is")
    text = log.read_text(encoding="utf-8", errors="replace")
    if "TEST262_RESULT=" not in text:
        sys.exit("test262: the replay did not finish, so the list stays as it is")
    failing = ROOT / "kitejs-quickjs/test262/failing.tsv"
    comment = [line for line in failing.read_text(encoding="utf-8").splitlines() if line.startswith("#")]
    cases = sorted({line.split("TEST262_FAILING=", 1)[1] for line in text.splitlines() if "TEST262_FAILING=" in line})
    failing.write_text("\n".join(comment + cases) + "\n", encoding="utf-8")
    print(f"{failing.relative_to(ROOT)}: {len(cases)} cases")


def main():
    # A Windows console encodes as cp1252, which has no "✓" for the toolchain's test lines, so
    # the replay stopped on the first one it echoed. Write UTF-8 here and in the scripts it runs.
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    os.environ.setdefault("PYTHONIOENCODING", "utf-8")
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    commands = parser.add_subparsers(dest="command", required=True)
    p = commands.add_parser("parity", help="compare both engines on test262 and package the corpus")
    p.add_argument("--filter", default="", help="a test262 path prefix, such as built-ins/Array")
    p.add_argument("--root", type=Path, default=ROOT / "reference/test262", help="the test262 checkout")
    p.set_defaults(run=parity)
    r = commands.add_parser("replay", help="replay the packaged corpus on one platform")
    r.add_argument("--engine", choices=("rhino", "quickjs"), default="rhino", help="the engine that runs the cases")
    r.add_argument("--update", action="store_true", help="quickjs only: write the failures to kitejs-quickjs/test262/failing.tsv")
    r.add_argument("--platform", required=True, help="a platform of the module, such as jvm or linuxX64")
    r.add_argument("--bundle", default=str(DEFAULT_BUNDLE), help="the corpus that parity packaged")
    r.set_defaults(run=replay)
    args = parser.parse_args()
    if args.command == "replay" and args.update and args.engine != "quickjs":
        parser.error("--update needs --engine quickjs; the outcomes of Rhino come from parity")
    try:
        args.run(args)
    except subprocess.CalledProcessError as error:
        sys.exit(error.returncode or 1)


if __name__ == "__main__":
    main()
