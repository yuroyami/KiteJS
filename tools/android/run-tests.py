#!/usr/bin/env python3
"""Runs the tests of kitejs-quickjs on Android's own virtual machine and C library, without an emulator.

An Android system image holds ART, bionic and the rest of the userland, and they run on an ordinary Linux
kernel in a chroot. So an x86_64 host runs the x86_64 and the x86 library, and an arm64 host runs the
arm64-v8a and the armeabi-v7a one, at full speed and without KVM. The heap of the arm64 image hands out
tagged pointers, as a device does.

The tests are the ones of the JVM target, compiled to dex: kitejs-quickjs has no source of its own for
Android. The libraries are the ones of kitejs-quickjs-android-natives, which needs the NDK. What this leaves
out is an app: the installer, the manifest and R8.

  ./kotlin test -m kitejs-quickjs -p jvm
  ./kotlin build -m kitejs-quickjs-android-natives -p jvm
  sudo python3 tools/android/run-tests.py --image <folder of an unpacked system image> --d8 <r8.jar>

--dex-only and --dex split the two halves, for a host that has no Kotlin build. --qemu runs the arm64 image
on another host with a static qemu-aarch64, slowly. It needs root, for the mounts, and Python 3.11.
"""
import argparse
import os
from pathlib import Path
import re
import shutil
import struct
import subprocess
import sys
import tempfile
import zipfile

ROOT = Path(__file__).resolve().parents[2]
TASKS = ROOT / "build/tasks"
TEST_CLASSES = ROOT / "build/artifacts/CompiledJvmArtifact/kitejs-quickjsjvmTest/kotlin-output"
MAVEN = Path.home() / ".cache/JetBrains/Kotlin/.m2.cache"
# It tests how a desktop JVM unpacks its library.
NOT_FOR_ANDROID = {"io.github.yuroyami.kitejs.quickjs.bridge.NativeLibraryTest"}
ABIS = {"x86_64": (("64", "x86_64"), ("32", "x86")), "aarch64": (("64", "arm64-v8a"), ("32", "armeabi-v7a"))}
ART = "/apex/com.android.art"


def run(*args, **options):
    return subprocess.run([str(a) for a in args], check=True, **options)


def library_jars():
    """The library jars of the test classpath. The cache of the toolchain can hold other versions too."""
    graph = subprocess.run([ROOT / "kotlin", "show", "dependencies", "-m", "kitejs-quickjs", "-p", "jvm",
                            "--include-tests", "--scope", "runtime"], cwd=ROOT, check=True, capture_output=True).stdout
    jars = {}
    for group, name, wanted, resolved in re.findall(
            r"([\w.\-]+):([\w.\-]+):(\d[\w.\-]*)(?: -> (\d[\w.\-]*))?", graph.decode("utf-8", "replace")):
        version = resolved or wanted
        jar = MAVEN / group.replace(".", "/") / name / version / f"{name}-{version}.jar"
        # A later line can name the version that this one lost to.
        if jar.is_file() and (name not in jars or resolved):
            jars[name] = jar
    if "kotlin-stdlib" not in jars or "junit" not in jars:
        sys.exit("run-tests: no Kotlin or JUnit in the test classpath; run ./kotlin test -m kitejs-quickjs -p jvm first")
    return list(jars.values())


def dex(d8, output):
    """Writes tests.jar with the dexed classes, their services and the list of test classes, and lib/."""
    output.mkdir(parents=True, exist_ok=True)
    ours = [TASKS / f"_{module}_jarJvm/{module}-jvm.jar"
            for module in ("kitejs-quickjs", "kitejs-coroutines", "kitejs-testkit", "kitejs-api")]
    jars = library_jars() + ours
    classes = output / "test-classes.jar"
    names = []
    with zipfile.ZipFile(classes, "w") as archive:
        for file in sorted(TEST_CLASSES.rglob("*.class")):
            name = file.relative_to(TEST_CLASSES).as_posix()
            archive.write(file, name)
            if name.endswith("Test.class") and "$" not in name:
                names.append(name.removesuffix(".class").replace("/", "."))
    target = output / "tests.jar"
    result = subprocess.run(["java", "-Xmx3g", "-cp", str(d8), "com.android.tools.r8.D8", "--min-api", "30",
                             "--output", str(target), *map(str, jars), str(classes)], capture_output=True, text=True)
    if result.returncode != 0:
        sys.exit(result.stderr)
    services = {}
    for jar in jars:
        with zipfile.ZipFile(jar) as archive:
            for name in archive.namelist():
                if name.startswith("META-INF/services/") and not name.endswith("/"):
                    services.setdefault(name, []).append(archive.read(name).decode())
    with zipfile.ZipFile(target, "a") as archive:
        for name, texts in services.items():
            archive.writestr(name, "\n".join(texts))
    (output / "tests.txt").write_text("\n".join(n for n in names if n not in NOT_FOR_ANDROID) + "\n")
    natives = TASKS / "_kitejs-quickjs-android-natives_build@quickjs-android/resources/lib"
    shutil.copytree(natives, output / "lib", dirs_exist_ok=True)
    print(f"{target}: {len(names)} test classes, {len(jars)} jars")


def system_partition(image):
    """The offset and the size of the system partition in system.img, or None when the file is that partition."""
    with image.open("rb") as file:
        def at(offset, size):
            file.seek(offset)
            return file.read(size)

        header = at(512, 92)
        if header[:8] != b"EFI PART":
            return None
        first, count, size = struct.unpack_from("<QII", header, 72)
        for i in range(count):
            entry = at(first * 512 + i * size, size)
            start = struct.unpack_from("<Q", entry, 32)[0] * 512
            if entry[56:128].decode("utf-16le").rstrip("\0") != "super":
                continue
            # The metadata of dynamic partitions, liblp's metadata_format.h.
            base = start + 12288
            lp = at(base, 256)
            magic, _, _, header_size = struct.unpack_from("<IHHI", lp)
            if magic != 0x414C5030:
                sys.exit("run-tests: the super partition has no metadata that this script reads")
            tables = at(base + header_size, struct.unpack_from("<I", lp, 44)[0])
            (parts, n_parts, part_size), (extents, _, extent_size) = (struct.unpack_from("<III", lp, 80 + 12 * k) for k in (0, 1))
            for j in range(n_parts):
                part = tables[parts + j * part_size:][:part_size]
                first_extent, extent_count = struct.unpack_from("<II", part, 40)
                if part[:36].rstrip(b"\0") in (b"system", b"system_a") and extent_count == 1:
                    sectors, _, offset, _ = struct.unpack_from("<QIQI", tables, extents + first_extent * extent_size)
                    return start + offset * 512, sectors * 512
    sys.exit("run-tests: no system partition in one piece in the image")


class Root:
    """The root folder of the image's system, with its APEX modules mounted, as init leaves them."""

    def __init__(self, image, qemu=None):
        self.image = image
        self.qemu = qemu
        self.dir = Path(tempfile.mkdtemp(prefix="kitejs-android-"))
        self.mounts = []

    def mount(self, source, target, *options):
        run("mount", *options, source, target)
        self.mounts.append(target)

    def __enter__(self):
        try:
            return self.open()
        except BaseException:
            self.__exit__()
            raise

    def open(self):
        tree, root = self.dir / "image", self.dir / "root"
        for name in ("apex", "data/local/tmp", "dev", "proc", "linkerconfig", "system"):
            (root / name).mkdir(parents=True)
        tree.mkdir()
        partition = system_partition(self.image / "system.img")
        where = f",offset={partition[0]},sizelimit={partition[1]}" if partition else ""
        self.mount(self.image / "system.img", tree, "-t", "ext4", "-o", f"ro,loop{where}")
        system = tree / "system" if (tree / "system/bin").is_dir() else tree
        self.mount(system, root / "system", "--bind")
        self.mount("proc", root / "proc", "-t", "proc")
        for device in ("null", "zero", "random", "urandom"):
            (root / "dev" / device).touch()
            self.mount(f"/dev/{device}", root / "dev" / device, "--bind")
        for apex in sorted((system / "apex").iterdir()):
            name = apex.name.removesuffix(".apex").removesuffix(".debug")
            if name == "com.android.vndk.current":
                name = "com.android.vndk.v30"
            target = root / "apex" / name
            target.mkdir()
            if apex.is_dir():
                self.mount(apex, target, "--bind")
                continue
            payload = self.dir / f"{name}.img"
            with zipfile.ZipFile(apex) as archive, payload.open("wb") as out, archive.open("apex_payload.img") as data:
                shutil.copyfileobj(data, out)
            self.mount(payload, target, "-t", "ext4", "-o", "ro,loop")
        for link, target in (("bin", "/system/bin"), ("etc", "/system/etc")):
            (root / link).symlink_to(target)
        self.root = root
        if self.qemu:
            shutil.copy(self.qemu, root / "qemu")
        self.run("/system/bin/linkerconfig", "--target", "/linkerconfig")
        return self

    def __exit__(self, *_):
        for target in reversed(self.mounts):
            subprocess.run(["umount", str(target)], check=False)
        if not any(os.path.ismount(target) for target in self.mounts):
            shutil.rmtree(self.dir, ignore_errors=True)

    def run(self, *command, timeout=1500, **options):
        jars = [f"{ART}/javalib/{name}.jar"
                for name in ("core-oj", "core-libart", "core-icu4j", "okhttp", "bouncycastle", "apache-xml")]
        environment = {
            "ANDROID_ROOT": "/system", "ANDROID_DATA": "/data", "ANDROID_ART_ROOT": ART,
            "ANDROID_I18N_ROOT": "/apex/com.android.i18n", "ANDROID_TZDATA_ROOT": "/apex/com.android.tzdata",
            "PATH": "/system/bin", "HOME": "/data", "TMPDIR": "/data/local/tmp",
            "BOOTCLASSPATH": ":".join(jars + ["/system/framework/framework.jar"]),
        }
        return subprocess.run([shutil.which("chroot") or "/usr/sbin/chroot", str(self.root), *(["/qemu"] if self.qemu else []), *command],
                              env=environment, timeout=timeout, **options)


def test(image, output, only, qemu):
    host = "aarch64" if qemu else os.uname().machine
    if host not in ABIS:
        sys.exit(f"run-tests: no Android library runs on {host}")
    classes = [c for c in (output / "tests.txt").read_text().split() if not only or only in c]
    if not classes:
        sys.exit(f"run-tests: no test class has {only} in its name")
    failed, ran = False, 0
    with Root(image, qemu) as android:
        shutil.copytree(output, android.root / "data/local/tmp/t")
        for bits, abi in ABIS[host]:
            vm = f"{ART}/bin/dalvikvm{bits}"
            if not (android.root / vm[1:]).exists():
                print(f"{abi}: the image has no {bits}-bit virtual machine")
                continue
            if bits == "32" and (qemu or android.run("/system/bin/linker", "--help", capture_output=True).returncode in (126, 127)):
                print(f"{abi}: this processor runs no {bits}-bit code")
                continue
            tests = "/data/local/tmp/t"
            result = android.run(vm, "-Xmx512m", f"-Djava.library.path={tests}/lib/{abi}", "-Djava.io.tmpdir=/data/local/tmp",
                                 "-cp", f"{tests}/tests.jar", "org.junit.runner.JUnitCore", *classes,
                                 stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
            ran += 1
            text = result.stdout.decode("utf-8", "replace")
            summary = re.search(r"^OK \((\d+) tests?\)|^Tests run: .*", text, re.MULTILINE)
            print(f"{abi}: {summary[0] if summary else 'the run did not finish'} (exit {result.returncode})", flush=True)
            if result.returncode != 0 or not summary or not summary[0].startswith("OK"):
                failed = True
                print(text[-20000:])
    if ran == 0:
        sys.exit("run-tests: no virtual machine of the image runs here, so no test ran")
    if failed:
        sys.exit(1)


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--image", type=Path, help="an unpacked system image: the folder with system.img")
    parser.add_argument("--d8", type=Path, help="the jar of R8, which holds D8")
    parser.add_argument("--dex", type=Path, default=ROOT / "kitejs-quickjs/build/android-tests", help="where the dexed tests are")
    parser.add_argument("--dex-only", action="store_true", help="write the dexed tests and stop")
    parser.add_argument("--qemu", type=Path, help="a static qemu-aarch64, to run the arm64 image on another host")
    parser.add_argument("--filter", help="run only the test classes whose name contains this text")
    args = parser.parse_args()
    if args.d8:
        dex(args.d8, args.dex)
    if not args.dex_only:
        if not args.image:
            parser.error("--image is needed to run the tests")
        test(args.image, args.dex, args.filter, args.qemu)


if __name__ == "__main__":
    main()
