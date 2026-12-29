# Contributing to KiteJS

## Ground rules

- Every file that is ported from Mozilla Rhino starts with the three-line MPL 2.0 header that upstream uses.
- A ported file keeps upstream's file name, class names and method names, so a reader can compare the two side by side. Change the structure only where common Kotlin has no equivalent of a JVM API.
- `org.mozilla:rhino:1.9.3` is a test dependency only. It is the oracle of the differential tests and never ships.
- Every difference in the test262 parity run gets a fix, or an entry in the expected-difference list of `Test262ParityTest` with its reason in words. That entry is the only accepted way to leave a difference in place.
- A difference that a script author can see also gets a section in `docs/differences.md`.
- Write the failing test first.
- No em dashes in any file, comment, string or commit message.

## Build

KiteJS builds with the [Kotlin Toolchain](https://github.com/JetBrains/kotlin-toolchain). The `kotlin` script in the root downloads it on the first run, with the JDK, Kotlin/Native and Node that it needs.

```sh
./kotlin build                               # every platform this machine can build
./kotlin check abi klibAbi                   # the public API against the dumps in the api/ folder of each module
./kotlin do dokka && ./kotlin do dokkaSite   # the API reference, in build/dokka/html
```

`./kotlin check abi klibAbi` needs a build of every platform first.

## Tests and test262 coverage

`./kotlin test` runs the regression and API suites on the JVM, in the Android host tests and on the native platforms that the machine can build. `tools/web-tests/run.py` runs the same suites on JavaScript and Wasm in Node. Neither one replays the test262 corpus. A green build is not evidence of corpus coverage.

### Run the tests

```sh
./kotlin test -p jvm -p android -p macosArm64  # the platforms you name
./kotlin test -m kitejs-rhino -p linuxX64      # one module on one platform
python3 tools/web-tests/run.py                 # JavaScript and Wasm, in Node
python3 tools/web-tests/run.py --platform js --module kitejs-rhino
python3 tools/simulator-tests/run.py           # tvOS and watchOS, in their simulators
```

Always name the platforms. Without `-p`, `./kotlin test` also runs the Wasm tests in headless Chrome. There only kitejs-api passes, because the other modules import the npm package `@js-joda/timezone` and the toolchain cannot add it to its browser page. The toolchain runs no JavaScript tests at all, so `tools/web-tests/run.py` covers JavaScript and Wasm.

The toolchain starts the tvOS and watchOS test programs outside a simulator, where they end at once. `tools/simulator-tests/run.py` runs them in one. It needs Xcode with the tvOS and watchOS simulators.

Three JVM tests of kitejs-rhino are profiling probes for asm.js. They skip unless you set their
environment variables, so a normal run reports them as skipped. To run one, set the variables and
select it with `--include-classes`:

```sh
KITEJS_PROFILE=true ./kotlin test -m kitejs-rhino -p jvm --include-classes='*AsmProfileProbeTest'
KITEJS_ASM_FILE=/path/to/module.js ./kotlin test -m kitejs-rhino -p jvm --include-classes='*AsmRealModuleProbeTest'
KITEJS_PROFILE=true KITEJS_ASM_FILE=/path/to/module.js ./kotlin test -m kitejs-rhino -p jvm --include-classes='*AsmCodeHistogramTest'
```

`KITEJS_ASM_FILE` names a script that holds an asm.js module, such as Emscripten output.

kitejs-quickjs compiles C code. It needs [zig](https://ziglang.org) on the `PATH`, or its path in `ZIG`. For Android it also needs an NDK in `ANDROID_NDK_HOME` or in the Android SDK. The web tests need Node 26 or later and npm.

The C glue of kitejs-quickjs has one test of its own. It fails each allocation that `kite_new` makes, one at a time, under AddressSanitizer. It needs a C compiler with AddressSanitizer as `cc`, or in `CC`:

```sh
kitejs-quickjs/native/test/run.sh
```

### Produce a replay artifact

Run these commands from the repository root, with Python 3.11 or later:

```sh
bash tools/fetch-test262.sh
python3 tools/test262.py parity
```

For a bounded local run, add `--filter language/statements/for-in`. The artifact records the filter. A filtered artifact never establishes full-corpus coverage.

The parity run compares Rhino 1.9.3 with the port and records the known differences separately. Agreement includes cases that both engines fail.

`kitejs-rhino/build/test262/corpus/manifest.json` records the engine commit, a fingerprint of the local sources, the pinned corpus commit, the oracle version, the selection, the strict and sloppy denominators and the file checksums. The artifact holds the selected source files, the harness, the expected outcomes and the reason for each exclusion. A failed or interrupted parity run cannot produce a complete artifact.

### Replay on a target

1. Copy the complete artifact directory to the same path in a checkout of the exact producer revision.
2. Run the replay, for example:

   ```sh
   python3 tools/test262.py replay --platform jvm
   ```

Replace `jvm` with another platform of kitejs-rhino, such as `android`, `js`, `wasmJs`, `linuxX64` or `iosSimulatorArm64`. Use `--bundle /absolute/path` for an artifact in another place. The consumer does not need a test262 checkout. JavaScript and Wasm replay in Node.

Both commands set the environment variable `KITEJS_TEST262` to `parity` or `replay`. Only then does the build add the test262 sources (`kitejs-rhino/test262/`) to the tests of kitejs-rhino.

Validation rejects missing inputs, changed sources, a wrong corpus or oracle revision, modified files, duplicate cases and empty or wrong denominators. The test reads the validated manifest, runs every selected case and prints `TEST262_RESULT`. The replay command keeps the output in `kitejs-rhino/build/test-results/<platform>/replay.log`. Then it needs one complete successful result and writes `test262-result.json` next to the log. It reports expected non-passing outcomes and intentional platform differences apart from unexpected mismatches.

### Replay on QuickJS

`python3 tools/test262.py replay --engine quickjs --platform jvm` runs the same cases through `KiteJs(QuickJs)`. A case has to pass, or to end the way `kitejs-quickjs/test262/failing.tsv` says. The head of that file gives the reasons. After an update of QuickJS-ng, add `--update` to write the list again, and read its diff.

### CI evidence

The `test262 parity` workflow runs nightly and on manual dispatch. It creates one artifact and replays it on the JVM, Android host tests, JS and Wasm on Node, Linux x64, Windows x64, macOS arm64 and the arm64 simulators of iOS, tvOS and watchOS, and on QuickJS on the JVM and Wasm. Every consumer checks the provenance and must produce the full denominator.

- A matrix entry is not proof of a run. Read its result artifact before you claim that coverage.
- Android host tests are JVM tests. They do not qualify an Android device. `tools/android/run-tests.py` runs the tests of kitejs-quickjs on Android's own virtual machine and C library, from a system image and without an emulator. The QuickJS workflow does that for arm64-v8a, x86_64 and x86. No check runs the armeabi-v7a library.
- Simulator tests do not qualify a physical device. The watchOS simulator has 64-bit pointers, so nothing runs `watchosArm64`, which has 32-bit ones.
- Pull-request CI does not run this corpus pipeline.

### Tests of the artifact validation

```sh
python3 -B -m unittest discover -s tools -p 'test_test262_corpus.py'
```

## Release

The version of every published module is `publishing.version` in `library.module-template.yaml`.

1. Set the version there and in `KiteJsVersion.kt`, which a test compares. Move the `Unreleased` notes of `CHANGELOG.md` under it, and update the version in `README.md` and `docs/`.
2. Merge the change to `main`, and wait for the `CI` and `QuickJS` workflows to pass on that commit. The `Publish` workflow runs no tests, and it uploads nothing without a successful run of both. If `QuickJS` did not start for that commit, run it by hand on the tag.
3. Publish a GitHub release whose tag is the version, with or without a leading `v`. The `Publish` workflow then builds every platform on one Mac, runs the ABI checks, signs the artifacts and uploads them to Maven Central as one deployment. The multiplatform modules go out as Kotlin Archives (KAR), which the plugin in `build-plugins/kar-publish` packs. That folder is a copy of [kar-publish](https://github.com/yuroyami/kar-publish), so fix the plugin there and not here.

A release on Maven Central cannot be removed, and the upload is automatic, so Central releases the deployment without a manual review. To test a release first, run the `Publish` workflow by hand with `dry_run` on. A dry run builds, signs and checks the zip for Maven Central, lists its files and uploads nothing.

To repeat a release that was cancelled, run the workflow on the tag, as it uploads from nothing else:

```sh
gh workflow run publish.yml --ref v0.8.1 -f dry_run=false
```

Do not put `[skip ci]` on a commit that changes `kotlin`, `kotlin.bat`, `libs.versions.toml` or a module file. The run fills the caches that the nightly needs.

The workflow reads four repository secrets:

| Secret | Value |
| --- | --- |
| `MAVEN_CENTRAL_USERNAME` | The name of a user token of the Central Portal |
| `MAVEN_CENTRAL_PASSWORD` | The password of that user token |
| `SIGNING_KEY` | An ASCII-armored private PGP key |
| `SIGNING_KEY_PASSWORD` | The passphrase of that key |
