#!/usr/bin/env python3
"""Link the Apple frameworks of the KiteJS libraries from the klibs that `./kotlin build` writes.

The Kotlin Toolchain compiles a library to klibs but links no Apple framework. This script runs the
toolchain's own Kotlin/Native compiler on those klibs, as the Kotlin Gradle plugin does:

  debug frameworks   <module>/build/bin/<platform>/debugFramework/<Name>.framework
  release frameworks <module>/build/bin/<platform>/releaseFramework/<Name>.framework
  XCFrameworks       <module>/build/XCFrameworks/<debug|release>/<Name>.xcframework (with --xcframework)

Each framework is complete: an engine, the API and the coroutine support. Two Kotlin frameworks in one
app have a Kotlin runtime each and cannot share an object, so an app links exactly one of them.

Run `./kotlin build -p <platform> ...` first, for every platform you link. For example:

  ./kotlin build -p macosArm64 && python3 tools/apple_frameworks.py --platforms macosArm64 --build-type debug
"""
import argparse
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[1]
CACHE = Path.home() / ("Library/Caches/JetBrains/Kotlin" if sys.platform == "darwin" else ".cache/JetBrains/Kotlin")

# Framework name -> the module it is built from, and the modules whose API it carries next to that one.
# Without the export, Swift would see only the declarations of a dependency that the module's own API
# mentions, under names such as Kitejs_apiJsValue, and none of its functions.
FRAMEWORKS = {
    "KiteJSRhino": {"module": "kitejs-rhino", "export": ["kitejs-api", "kitejs-coroutines"]},
    "KiteJSQuickJS": {"module": "kitejs-quickjs", "export": ["kitejs-api", "kitejs-coroutines"]},
    # Both engines.
    "KiteJS": {"module": "kitejs-rhino", "export": ["kitejs-quickjs", "kitejs-api", "kitejs-coroutines"]},
}
# The file that holds settings.kotlin.version.
KOTLIN_VERSION_FILE = "common.module-template.yaml"
# Toolchain platform -> Kotlin/Native target, and the XCFramework slice that lipo merges it into.
PLATFORMS = {
    "iosArm64": ("ios_arm64", "ios"),
    "iosSimulatorArm64": ("ios_simulator_arm64", "ios-simulator"),
    "iosX64": ("ios_x64", "ios-simulator"),
    "macosArm64": ("macos_arm64", "macos"),
    "tvosArm64": ("tvos_arm64", "tvos"),
    "tvosSimulatorArm64": ("tvos_simulator_arm64", "tvos-simulator"),
    "watchosArm64": ("watchos_arm64", "watchos"),
    "watchosDeviceArm64": ("watchos_device_arm64", "watchos"),
    "watchosSimulatorArm64": ("watchos_simulator_arm64", "watchos-simulator"),
}


def run(*args, capture=False):
    print("Running " + " ".join(str(a) for a in args[:4]) + (" ..." if len(args) > 4 else ""), flush=True)
    return subprocess.run([str(a) for a in args], cwd=ROOT, check=True, text=True,
                          stdout=subprocess.PIPE if capture else None).stdout


def kotlin_version():
    text = (ROOT / KOTLIN_VERSION_FILE).read_text()
    return re.search(r"(?m)^\s+version:\s*([0-9][^\s#]*)\s*(?:#.*)?$", text.split("kotlin:", 1)[1]).group(1)


def konanc(version):
    found = sorted(d for d in (CACHE / "extract.cache").glob(f"*kotlin-native-prebuilt-{version}-macos-*") if d.is_dir())
    if not found:
        raise RuntimeError(f"No Kotlin/Native {version} in {CACHE}/extract.cache. Run `./kotlin build -p iosArm64` first.")
    return found[-1] / "bin/konanc"


def module_klib(module, platform):
    task = platform[0].upper() + platform[1:]
    klib = ROOT / f"build/tasks/_{module}_compile{task}Debug/{module}.klib"
    if not klib.exists():
        raise RuntimeError(f"No klib at {klib}. Run `./kotlin build -p {platform}` first.")
    return klib


def cinterop_klibs(module, platform):
    """The C interop klibs of a module, such as kitejs_quickjs in kitejs-quickjs. Most modules have none."""
    return sorted((ROOT / f"build/generated/{module}/{platform}/cinterop").glob("*.klib"))


def dependency_klibs(module, platform):
    """Klibs of the module's dependencies on one platform, as `./kotlin show dependencies` resolves them."""
    tree = run("./kotlin", "show", "dependencies", "-m", module, "-p", platform, capture=True)
    klibs = {}
    for name in re.findall(r"─── Module (\S+)", tree):
        if name != module:
            klibs[name] = module_klib(name, platform)
    # The module's own C interop klibs, and those of the modules it depends on.
    for name in {module, *re.findall(r"─── Module (\S+)", tree)}:
        for klib in cinterop_klibs(name, platform):
            klibs[f"{name}:{klib.stem}"] = klib
    suffix = platform.lower()
    # "a -> b" means the build resolved version b. A folder can hold cinterop klibs next to the main one.
    pattern = rf"([\w.\-]+):([\w.\-]+)-{suffix}:([\w.\-]+)(?: -> ([\w.\-]+))?"
    for group, artifact, declared, resolved in re.findall(pattern, tree):
        version = resolved or declared
        jar_dir = CACHE / ".m2.cache" / group.replace(".", "/") / f"{artifact}-{suffix}" / version
        files = sorted(jar_dir.glob("*.klib"))
        if not files:
            raise RuntimeError(f"No klib for {group}:{artifact}-{suffix}:{version} in {jar_dir}")
        for klib in files:
            name = klib.name.removesuffix(".klib").removeprefix(f"{artifact}-{suffix}-{version}")
            klibs[artifact + name] = klib
    return klibs


def link(name, spec, platform, build_type, compiler):
    module = spec["module"]
    target, _ = PLATFORMS[platform]
    out_dir = ROOT / f"{module}/build/bin/{platform}/{build_type}Framework"
    shutil.rmtree(out_dir / f"{name}.framework", ignore_errors=True)
    out_dir.mkdir(parents=True, exist_ok=True)
    deps = dependency_klibs(module, platform)
    for exported in spec["export"]:
        deps |= dependency_klibs(exported, platform)
        deps[exported] = module_klib(exported, platform)
    args = [compiler, "-produce", "framework", "-target", target, "-o", out_dir / name,
            f"-Xinclude={module_klib(module, platform)}", "-Xexport-kdoc"]
    for library in deps.values():
        args += ["-library", library]
    args += [f"-Xexport-library={deps[e]}" for e in spec["export"]]
    args += ["-g"] if build_type == "debug" else ["-opt"]
    run(*args)
    return out_dir / f"{name}.framework"


def fat_framework(frameworks, destination):
    """Merges the frameworks of one slice, such as iosSimulatorArm64 and iosX64, with lipo."""
    first = frameworks[0]
    shutil.rmtree(destination, ignore_errors=True)
    shutil.copytree(first, destination, symlinks=True)
    if len(frameworks) == 1:
        return destination
    binary = first.name.removesuffix(".framework")
    headers = {(f / "Headers" / f"{binary}.h").read_text() for f in frameworks}
    if len(headers) != 1:
        raise RuntimeError(f"The {binary} headers differ between {[f.parent.parent.name for f in frameworks]}")
    # macOS frameworks keep the binary under Versions/A; the others keep it at the root.
    relative = Path(os.path.relpath(os.path.realpath(first / binary), first))
    run("lipo", "-create", *[f / relative for f in frameworks], "-output", destination / relative)
    return destination


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--platforms", default=",".join(PLATFORMS), help="comma-separated toolchain platforms")
    parser.add_argument("--build-type", choices=("debug", "release"), default="release")
    parser.add_argument("--xcframework", action="store_true", help="also gather the frameworks into XCFrameworks")
    parser.add_argument("--framework", action="append", choices=tuple(FRAMEWORKS),
                        help="link only this framework; repeat it for more")
    args = parser.parse_args()
    platforms = [p for p in args.platforms.split(",") if p]
    compiler = konanc(kotlin_version())
    for name, spec in FRAMEWORKS.items():
        if args.framework and name not in args.framework:
            continue
        linked = {p: link(name, spec, p, args.build_type, compiler) for p in platforms}
        if not args.xcframework:
            continue
        slices = {}
        for platform, framework in linked.items():
            slices.setdefault(PLATFORMS[platform][1], []).append(framework)
        work = ROOT / f"{spec['module']}/build/XCFrameworks/{args.build_type}/slices"
        shutil.rmtree(work, ignore_errors=True)
        merged = [fat_framework(fs, work / slice_name / f"{name}.framework") for slice_name, fs in slices.items()]
        output = ROOT / f"{spec['module']}/build/XCFrameworks/{args.build_type}/{name}.xcframework"
        shutil.rmtree(output, ignore_errors=True)
        command = ["xcodebuild", "-create-xcframework"]
        for framework in merged:
            command += ["-framework", framework]
        run(*command, "-output", output)
        shutil.rmtree(work)
        print(f"Wrote {output.relative_to(ROOT)}", flush=True)


if __name__ == "__main__":
    try:
        main()
    except (subprocess.CalledProcessError, RuntimeError, OSError) as error:
        print(str(error), file=sys.stderr)
        sys.exit(1)
