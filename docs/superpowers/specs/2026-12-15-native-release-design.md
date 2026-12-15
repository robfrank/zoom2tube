# Native binaries and Homebrew: design

Date: 2026-12-15. Status: approved 2026-12-15. Builder check done 2026-12-15.

Items marked **(call)** were decided by the author without discussion. Please check them.

## Intent

People who are not Java developers can run `zoom2tube` as one file, with no Java installed, on macOS, Linux and Windows. They get it from the GitHub release, or with `brew install robfrank/tap/zoom2tube`. The owner's own use is the same: cron or launchd without a JDK.

## Goals

- Every release carries native binaries for **macOS arm64, Linux x86-64, Linux arm64, Windows x86-64**, next to the existing jar.
- The release workflow builds and smoke-tests them before anything becomes public.
- A Homebrew tap formula is updated by the release.
- The repository is public before the first such release (decided by the owner).

## Non-goals

- Intel macOS.
- Signing or notarizing macOS or Windows binaries. The owner will not pay for an Apple account; Homebrew downloads carry no quarantine flag, and the README tells direct downloaders how to allow the file.
- Homebrew core, Scoop, winget, Docker images, auto-update.
- Native tests of the whole suite (`nativeTest`).
- Changing what the tool does.

## Anti-goals

- A tag or release that exists without all four binaries.
- A binary that starts but fails at sign-in or upload because reflection metadata is missing.
- A formula pointing at files that are not on the release.

## Constraints

- Native images cannot be cross-built, so each target builds on its own runner. Free hosted runners for these four (`macos-latest`, `ubuntu-22.04`, `ubuntu-22.04-arm`, `windows-latest`) need a **public** repository.
- A release made with the workflow's own token does not start other workflows, so everything happens inside the one release workflow.
- The tool depends on the Google API client, Apache HttpClient, Jackson, Gson, picocli and a local Jetty server for the sign-in redirect. They use reflection and resources that native image cannot discover by itself.
- GraalVM must match the build JDK: GraalVM for JDK 25 (the project compiles for release 25).
- The tracing-agent run needs real Zoom and Google accounts, so only the owner can do it. CI can smoke-test only paths that need no network.

## Approaches

| Approach | Trade-off |
|---|---|
| **Native builds inside the release workflow, publishing last (chosen)** | A failed native build leaves nothing public; the workflow is longer |
| Separate workflow triggered by the published release | Simpler to read, but needs a personal access token to trigger, and a failure leaves a release with missing files |
| Build on the owner's Mac and upload by hand | Cannot produce Windows or Linux binaries |

## Behavior

### Release flow

1. **prepare** (ubuntu): the current input checks, then sets `version`, runs `mvn verify`, makes the release commit and the next-version commit, and pushes them to a temporary branch `release/v<version>` (not `main`). It outputs the release commit's SHA and the jar.
2. **native** (matrix of four): checks out the release commit, builds with GraalVM CE 25 and the `native` Maven profile, runs the smoke test, and uploads the archive as a workflow artifact.
3. **publish** (ubuntu), only if all of the above passed, in this order **(call)**:
   1. Creates a **draft** GitHub release for `v<version>` targeting the release commit, with the jar, the four archives and `SHA256SUMS`. Nothing is public yet, and no tag exists.
   2. Pushes `main` to the next-version commit, fast-forward only, so a `main` that moved meanwhile fails the run (the draft is then deleted).
   3. Publishes the draft, which creates the tag on the release commit. If this step fails, `main` is already advanced; rerunning the failed job publishes the same draft.
   4. Deletes the temporary branch.
4. **tap** (ubuntu): writes `Formula/zoom2tube.rb` into `robfrank/homebrew-tap` from the published archives' checksums and pushes it. It can be rerun on its own.
5. If anything before **publish** fails, a final cleanup step deletes the temporary branch.

The inputs stay `version` and `next_version`, plus a boolean `dry_run` **(call)** that stops before **publish**, so the native builds can be tested without releasing. The jar is still attached.

### Archives

`zoom2tube-<version>-<os>-<arch>.tar.gz` (macOS and Linux) or `.zip` (Windows), each holding the executable and the README **(call)**. `os` is `macos`, `linux` or `windows`; `arch` is `arm64` or `x86_64`. `SHA256SUMS` covers all release files.

### Smoke test (every native build)

Runs the built binary with a temporary `ZOOM2TUBE_HOME`:

- `--version` prints the project version (new: the version is read from a Maven-filtered resource **(call)**).
- `status` on an empty profile succeeds.
- `sync --dry-run` with `folder.path` pointing at a small committed sample recording folder lists one video. This exercises config, the folder adapter, state files and JSON in the native binary, with no network.

The same bash script runs on all four systems (`shell: bash`, which is Git Bash on Windows). `ZOOM2TUBE_HOME` is read the same way on every OS **(call)**. Today `sync --dry-run` prints `Would upload: <title>` and `status` on an empty profile exits 0 with `Start date: not set yet`; the script asserts on those lines. The only change to the tool is the new `--version`.

### Reflection metadata

The tracing-agent recording is made on macOS only. Sign-in opens a browser with OS-specific code, and the Jetty redirect, file permissions and Apache HttpClient behave differently per OS, so the recording can miss classes on Linux or Windows, and CI cannot detect it **(call)**. To limit the risk:

- Before the first release the owner runs the macOS native binary through `auth` and a real `sync` (a native build runs locally with the installed GraalVM 25).
- The Linux binary is checked once in a Linux container or VM, and the Windows binary on a Windows machine, with at least `auth` (the tool already prints the sign-in address when no browser opens).
- The first release's notes say which of these were verified.

- picocli's annotation processor generates its own configuration at build time.
- Everything else is recorded with GraalVM's tracing agent on the owner's Mac, by running `auth`, a real `sync` upload and a folder `sync` on the JVM, and is committed under `src/main/resources/META-INF/native-image/dev.robfrank/zoom2tube/`.
- The recording is repeated when dependencies change in a way that breaks a binary. The README section for contributors says how.

### Continuous integration

CI also builds the Linux x86-64 binary and runs the smoke test on pull requests that change `pom.xml` or the native metadata, so a Dependabot bump that breaks the native build shows up before a release **(call)**.

### Homebrew

- Tap `robfrank/homebrew-tap`, a public repo created by the owner. The release workflow writes the formula using a fine-grained token stored as the secret `TAP_TOKEN` (contents write on the tap only).
- The formula lists macOS arm64, Linux x86-64 and Linux arm64 archives with their checksums and a `test do` that runs `--version`.

## Left to the builder

Maven profile details and plugin versions (`native-maven-plugin`), the exact GraalVM flags, pinning actions to commit SHAs as in the existing workflows, the formula template, the layout of the sample folder, and the wording of README changes.

## Decided by the owner

- **License: Apache-2.0** (decided by the owner 2026-12-15); the repository is public.

## Other calls
- **(call)** Linux binaries are built on Ubuntu 22.04 runners so they run on older glibc; x86-64 binaries use `-march=compatibility` so they start on any x86-64 CPU. ArcadeDB's release workflow records that the default build refuses to start on older CPUs and virtual machines.
