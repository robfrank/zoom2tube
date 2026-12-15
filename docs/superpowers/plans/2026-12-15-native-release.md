# Native Binaries and Homebrew Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Releases carry native binaries for macOS arm64, Linux x86-64, Linux arm64 and Windows x86-64, and a Homebrew tap formula is updated by the release.

**Architecture:** A Maven `native` profile builds the binary with GraalVM CE 25. The release workflow becomes prepare → native matrix → publish (draft release, push `main`, publish) → tap. A bash smoke test exercises every binary without network.

**Tech Stack:** GraalVM CE 25, `org.graalvm.buildtools:native-maven-plugin` 1.1.21, `picocli-codegen` 4.7.7, GitHub Actions, bash.

**Spec:** `docs/superpowers/specs/2026-12-15-native-release-design.md`

## Global Constraints

- Targets: macOS arm64 (`macos-latest`), Linux x86-64 (`ubuntu-22.04`), Linux arm64 (`ubuntu-22.04-arm`), Windows x86-64 (`windows-latest`). No Intel macOS.
- No signing or notarization of any binary.
- Archives: `zoom2tube-<version>-<os>-<arch>.tar.gz` (macOS, Linux) or `.zip` (Windows); `os` is `macos|linux|windows`, `arch` is `arm64|x86_64`; each holds the executable and `README.md`. `SHA256SUMS` covers every release file.
- x86-64 builds use `-march=compatibility`. Linux builds run on Ubuntu 22.04 images.
- GraalVM CE 25 (build JDK is 25). Actions are pinned to commit SHAs with a `# vX.Y.Z` comment, as in the existing workflows.
- Release inputs stay `version` (`^[0-9]+\.[0-9]+\.[0-9]+$`) and `next_version` (`...-SNAPSHOT`); the jar stays attached.
- License: Apache-2.0. The tap is `robfrank/homebrew-tap`, written with the secret `TAP_TOKEN`.
- The tool's behavior does not change; the only code change is `--version`.
- Spec addition: the release workflow gets a boolean input `dry_run` (default false) that runs prepare and the native matrix but never reaches publish, so the pipeline can be tested without releasing.

## Review Focus

- A meeting folder with spaces and an apostrophe in its name (as real Zoom folders have) is listed by the native binary on all four systems.
- `--version` from an unfiltered build (an IDE run) prints `unknown`, never the literal `${project.version}`.
- A failed earlier release run left a `release/v<version>` branch or a draft release: a rerun starts clean instead of failing.
- The `tap` job rerun for an unchanged release makes no commit and succeeds.
- The archive and checksum scripts handle a path with spaces and a Windows `.exe`.

---

### Task 1: License and `--version`

**Files:**
- Create: `LICENSE` (Apache-2.0 text from `gh api licenses/apache-2.0 --jq .body`), `src/main/resources/zoom2tube.properties`
- Modify: `pom.xml`, `src/main/java/dev/robfrank/zoom2tube/adapter/in/cli/Cli.java`, `src/test/java/dev/robfrank/zoom2tube/adapter/in/cli/CliTest.java`

**Interfaces:**
- Produces: `zoom2tube --version` prints one line `zoom2tube <version>` (exit 0), where `<version>` is the Maven project version, or `unknown` when the resource is unfiltered or missing.

- [ ] **Step 1: Write the failing tests in `CliTest`:** `printsVersion` runs `run("--version")` and asserts the output matches `zoom2tube \d+\.\d+\.\d+(-SNAPSHOT)?\R` and exit is 0. `unfilteredVersionIsUnknown` calls `Cli.Version.parse("${project.version}")` and `Cli.Version.parse(null)` (package-private static `String parse(String raw)`) and asserts both give `unknown`.
- [ ] **Step 2: Run** `mvn -q test -Dtest=CliTest` and see both fail.
- [ ] **Step 3: Implement.** `zoom2tube.properties` holds `version=${project.version}`; enable `<resources>` filtering for it in `pom.xml` only. In `Cli`, add a nested `static final class Version implements CommandLine.IVersionProvider` returning `{"zoom2tube " + parse(...)}`, reading the properties file from the classpath, and set `@Command(versionProvider = Cli.Version.class)`. Add `<licenses>` (Apache-2.0, `https://www.apache.org/licenses/LICENSE-2.0`) to the pom.
- [ ] **Step 4: Run** `mvn -q verify`; expect success, then `java -jar target/zoom2tube.jar --version` prints `zoom2tube 26.12.3-SNAPSHOT`.
- [ ] **Step 5: Commit** `feat: add LICENSE and --version`.

### Task 2: Native profile, smoke test and a local native build

**Files:**
- Create: `.github/smoke/smoke.sh`, `.github/smoke/sample/2026-01-02 03.04.05 Smoke's test/video1.mp4` (a 44-byte file: `ftyp` box, then a `moov` box holding a version 0 `mvhd` with timescale 1000 and duration 60000; generate it with a printf one-liner and commit it)
- Modify: `pom.xml`, `.gitignore` (nothing new expected; `target/` already ignored)

**Interfaces:**
- Produces: `mvn -Pnative -DskipTests package` writes `target/zoom2tube` (`target/zoom2tube.exe` on Windows). Property `native.extraArgs` (default `--no-fallback`) is appended to the build arguments; CI sets `-Dnative.extraArgs=-march=compatibility` on x86-64.
- Produces: `.github/smoke/smoke.sh <path-to-binary>` exits 0 only if all of the following hold, with `ZOOM2TUBE_HOME` set to a fresh temp dir: `--version` output starts with `zoom2tube `; `status` exits 0 and prints `Start date: not set yet`; `sync --dry-run` with `ZOOM2TUBE_FOLDER_PATH` pointing at `.github/smoke/sample` prints exactly `Would upload: Smoke's test - 2026-01-02`.

- [ ] **Step 1: Write `smoke.sh`** (bash, `set -euo pipefail`, assertions via a small `expect` helper that prints the failing command and output). Run it with `java -jar target/zoom2tube.jar` wrapped in a one-line shim script to see it pass on the jar first: `bash .github/smoke/smoke.sh <(…)` is not possible, so accept a command string in `$ZOOM2TUBE_CMD` that defaults to the first argument.
- [ ] **Step 2: Run it against the jar** and confirm it passes; this proves the assertions are right before any native build.
- [ ] **Step 3: Add the `native` profile** with `native-maven-plugin` (imageName `zoom2tube`, main class `dev.robfrank.zoom2tube.bootstrap.Main`, goal `compile-no-fork` bound to `package`, build args `${native.extraArgs}` and `-Ob` off), and `picocli-codegen` as an annotation processor (`-Aproject=dev.robfrank/zoom2tube`) in the compiler plugin of that profile only. Keep the default build unchanged.
- [ ] **Step 4: Build locally** with GraalVM 25: `JAVA_HOME=/Library/Java/JavaVirtualMachines/graalvm-community-openjdk-25/Contents/Home mvn -Pnative -DskipTests package`. Expect a `target/zoom2tube` binary. Run `smoke.sh target/zoom2tube`. If it fails for missing reflection, note the failing class; Task 3 fixes it. Anything that only the smoke test needs (for example Jackson on the state file) may be added to the metadata here as a stopgap.
- [ ] **Step 5: Commit** `build: native profile and smoke test`.

### Task 3: Reflection metadata, recorded by the owner

**Files:**
- Create: `src/main/resources/META-INF/native-image/dev.robfrank/zoom2tube/reachability-metadata.json`
- Modify: `README.md` (contributor note, see Task 7)

**Interfaces:**
- Produces: a committed metadata file so the native binary runs `auth`, a real `sync` upload and a folder `sync` like the jar.

This task needs the owner's real accounts; the executor prepares the commands and the owner runs them.

- [ ] **Step 1: Prepare** `scripts/record-metadata.sh`: runs the jar with `-agentlib:native-image-agent=config-output-dir=target/agent` for `auth`, `sync` and `status` (arguments passed through, run once per invocation with `config-merge-dir` so the runs accumulate), then copies the result to the path above. It must refuse to run unless `JAVA_HOME` is GraalVM.
- [ ] **Step 2: Owner runs** `scripts/record-metadata.sh auth`, then `sync --since <a date with one unuploaded recording>` (or a scratch profile and channel), then `sync` against a folder recording, then `status`.
- [ ] **Step 3: Rebuild natively** (Task 2 step 4 command) and have the owner run the native binary through `auth` and a real `sync`. Expected: same behavior as the jar. Record any failure and add the missing entry.
- [ ] **Step 4: Run** `smoke.sh target/zoom2tube`; expect pass.
- [ ] **Step 5: Commit** `build: native reachability metadata`.

### Task 4: Native smoke test in CI

**Files:**
- Create: `.github/workflows/native-ci.yml`

**Interfaces:**
- Consumes: Task 2's profile and `smoke.sh`.

- [ ] **Step 1: Write the workflow:** trigger `pull_request` with `paths` = `pom.xml`, `src/main/resources/**`, `.github/smoke/**`, `.github/workflows/native-ci.yml`; one job on `ubuntu-22.04` with `graalvm/setup-graalvm` (`java-version: 25`, `distribution: graalvm-community`, `github-token`), `mvn -Pnative -DskipTests -Dnative.extraArgs=-march=compatibility package`, then `smoke.sh target/zoom2tube`. Permissions `contents: read`. Pin actions to SHAs: `graalvm/setup-graalvm` is `aa9f8f0403ea5923f3136e7d965d41f98c28ac37 # v1.6.11`.
- [ ] **Step 2: Run** `actionlint`; expect no output.
- [ ] **Step 3: Open the PR** and expect the job to run and pass (the PR touches the listed paths).
- [ ] **Step 4: Commit** `ci: native smoke test on pull requests`.

### Task 5: Packaging and formula scripts

**Files:**
- Create: `scripts/package.sh`, `scripts/formula.sh`, `scripts/scripts_test.sh`

**Interfaces:**
- Produces: `scripts/package.sh <version> <os> <arch> <binary> <outdir>` writes `<outdir>/zoom2tube-<version>-<os>-<arch>.tar.gz` (or `.zip` for `windows`) holding the binary under its own name and `README.md`; prints the archive path.
- Produces: `scripts/formula.sh <version> <sums-file>` reads a `SHA256SUMS` file and prints `Formula/zoom2tube.rb` to stdout: class `Zoom2tube`, `license "Apache-2.0"`, homepage and url base `https://github.com/robfrank/zoom2tube`, `on_macos`/`on_linux` blocks with `on_arm`/`on_intel` for macos-arm64, linux-x86_64 and linux-arm64 archives with their checksums, `def install; bin.install "zoom2tube"; end` and `test do; assert_match version.to_s, shell_output("#{bin}/zoom2tube --version"); end`.

- [ ] **Step 1: Write `scripts_test.sh`:** in a temp dir whose name contains a space, create a fake `bin dir/zoom2tube.exe`, run `package.sh 1.2.3 windows x86_64`, and assert the zip lists both files; run `package.sh 1.2.3 linux arm64` on a fake `zoom2tube` and assert the tar lists both; build a sample `SHA256SUMS` with three archives and assert `formula.sh` output contains each checksum once, the three URLs, and `license "Apache-2.0"`.
- [ ] **Step 2: Run** `bash scripts/scripts_test.sh` and see it fail (scripts missing).
- [ ] **Step 3: Implement both scripts** in bash (`zip` on Windows runners is available in Git Bash via `7z` or `powershell Compress-Archive`; use `7z a -tzip` and fall back to `zip`, and say which in a comment).
- [ ] **Step 4: Run** the test; expect `PASS`.
- [ ] **Step 5: Commit** `build: package and formula scripts`.

### Task 6: The release workflow

**Files:**
- Modify: `.github/workflows/release.yml`

**Interfaces:**
- Consumes: Task 2's profile and `smoke.sh`, Task 5's scripts, the secret `TAP_TOKEN`.
- Produces: inputs `version`, `next_version`, `dry_run` (boolean, default false); jobs `prepare`, `native`, `publish`, `tap`, `cleanup`.

- [ ] **Step 1: `prepare`** (ubuntu-latest, `contents: write`): keep the existing input checks and the tag-free check. Delete a stale `release/v<version>` branch and a stale draft release of that tag if present. Set the version, `mvn verify`, commit `release: <version>`, record that commit's SHA as output `release_sha`, set `next_version`, commit `release: prepare <next_version>`, record `next_sha`, and push `HEAD:refs/heads/release/v<version>`. Upload `target/zoom2tube.jar` as an artifact.
- [ ] **Step 2: `native`** (`needs: prepare`, matrix of the four targets with `os`, `arch`, `runner` and `extra` fields, `fail-fast: false`, `contents: read`): check out `release_sha`, `graalvm/setup-graalvm` 25, build with `-Pnative -Dnative.extraArgs=<extra>` (`-march=compatibility` only on x86-64; `--no-fallback` elsewhere), run `bash .github/smoke/smoke.sh`, run `scripts/package.sh`, upload the archive.
- [ ] **Step 3: `publish`** (`needs: native`, skipped when `dry_run`): download all artifacts, write `SHA256SUMS`, `gh release create v<version> --draft --target <release_sha> --title v<version> --generate-notes` with the jar, the archives and `SHA256SUMS`; `git push origin <next_sha>:refs/heads/main` (fast-forward only, no force); `gh release edit v<version> --draft=false`; delete the temporary branch.
- [ ] **Step 4: `tap`** (`needs: publish`): check out `robfrank/homebrew-tap` with `TAP_TOKEN`, run `formula.sh` on the release's `SHA256SUMS` into `Formula/zoom2tube.rb`, commit and push only if the file changed. Skip with a clear message when `TAP_TOKEN` is empty.
- [ ] **Step 5: `cleanup`** (`if: failure() || cancelled()`, `needs: [prepare, native, publish]`): delete the temporary branch and any draft release of that tag.
- [ ] **Step 6: Run** `actionlint`; expect no output. Then dispatch the workflow with `version=0.0.1`, `next_version=0.0.2-SNAPSHOT`, `dry_run=true` from the PR's branch is not allowed (the check requires `main`), so after merge, dispatch it from `main` with `dry_run=true` and expect all four `native` jobs green and no tag, release or `main` change.
- [ ] **Step 7: Commit** `ci: release workflow builds and publishes native binaries`.

### Task 7: README and first release

**Files:**
- Modify: `README.md`

- [ ] **Step 1: Document** under "Build" a new section "Install": `brew install robfrank/tap/zoom2tube`; the archive downloads and a checksum check; for macOS downloaded directly, `xattr -d com.apple.quarantine zoom2tube`; Windows runs `zoom2tube.exe` from a terminal. Add a "Contributing" note: how to rebuild natively and rerun `scripts/record-metadata.sh` when dependencies change.
- [ ] **Step 2: Owner prerequisites** (executor asks, owner does): create the public repo `robfrank/homebrew-tap` with a `Formula/` folder, create a fine-grained token with contents write on that repo only, and add it as the Actions secret `TAP_TOKEN` of `robfrank/zoom2tube`.
- [ ] **Step 3: Dry run** as in Task 6 step 6, then a real release `version=26.12.3`, `next_version=26.12.4-SNAPSHOT`. Expect: a release `v26.12.3` with the jar, four archives and `SHA256SUMS`; `main` at `26.12.4-SNAPSHOT`; the formula in the tap; `brew install robfrank/tap/zoom2tube && zoom2tube --version` prints `zoom2tube 26.12.3`.
- [ ] **Step 4: Commit** `docs: install instructions`.
