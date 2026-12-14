# zoom2tube: design

Date: 2026-12-14. Status: draft, awaiting approval.

Items marked **(proposed)** were filled in by the author and not discussed. Please check them.

## Intent

A small command-line tool that copies Zoom recordings to a YouTube channel, so it no longer has to be done by hand **(proposed reading of the why)**.

## Goals

- Every new Zoom recording is uploaded to YouTube as **unlisted**.
- Running the tool again never creates a duplicate video.
- It runs unattended.
- Different Zoom users and keys, and different YouTube keys and channels, can be configured.
- Java, Maven, ports-and-adapters architecture.

## Non-goals (proposed)

- Choosing or filtering meetings.
- Local (non-cloud) Zoom recordings.
- Audio-only files, chat logs, transcripts or captions.
- Playlists, thumbnails, editing video.
- Deleting anything from Zoom or YouTube.
- Zoom webhooks (they need a public server) or a long-running service.
- Several Zoom users or YouTube channels within one profile or one run.

## Anti-goals (proposed)

- A recording ends up public.
- The same recording is uploaded twice.
- A recording is silently never uploaded.

## Constraints and prerequisites

Zoom:

- A paid plan with cloud recording.
- A Server-to-Server OAuth app, which an account admin has to create or permit, with scopes to list a user's recordings.
- Listing recordings covers at most about one month per request.

YouTube:

- A Google Cloud project with YouTube Data API v3 enabled and an OAuth client of type "Desktop app".
- The consent screen must be published "In production". In "Testing", the refresh token expires after 7 days. An unverified app shows a warning at sign-in.
- Scopes: `youtube.upload` and `youtube.readonly`.
- The channel must be phone-verified to upload videos longer than 15 minutes.
- Default limit: 100 uploads per day per project.
- Since 2026-11-02 an upload with no privacy value defaults to public, so the tool always sets it.

People: unlisted videos can be watched by anyone who has the link. Since every recording is uploaded, telling meeting participants is the operator's responsibility.

## Assumptions to confirm

- The operator can create, or get approval for, the Zoom Server-to-Server OAuth app. Without it, Zoom needs a browser sign-in and a different adapter.
- Few or no recordings were already uploaded by hand. The tool cannot recognise those, so the README warns about it for `--since`.
- It runs on the operator's Mac, which has a browser for `auth`. Failures are checked with `zoom2tube status`; there are no notifications.

## Approaches

| Approach | Trade-off |
|---|---|
| Three Maven modules (`core`, `adapters`, `cli`) | The build enforces the boundaries; more setup |
| **One module, packages checked by ArchUnit (chosen)** | Simplest build; boundaries enforced by tests, not the compiler |
| One module per adapter | Strictest; too much `pom.xml` upkeep for this size |

The author recommended three modules. One module was chosen because the tool is small.

## Behavior

### Profiles (proposed)

A profile is one pairing of a Zoom source and a YouTube destination: Zoom account keys and user, Google client secrets, YouTube sign-in and sync state. Every command takes `--profile <name>` (default: `default`). One run handles one profile, so each profile gets its own scheduled entry. Each profile has its own start date and lock.

Give each Zoom user to only one profile per channel; two profiles that share both would upload everything twice. The tool refuses to run when it detects this.

### Commands (proposed)

| Command | What it does |
|---|---|
| `zoom2tube auth` | One-time browser sign-in to YouTube |
| `zoom2tube sync` | Upload everything new |
| `zoom2tube sync --dry-run` | List what would be uploaded; change nothing |
| `zoom2tube sync --since 2026-09-01` | Also include older recordings from that date |
| `zoom2tube status` | Show uploaded, pending and failed items, with the last error |

Exit codes: 0 all good, 1 at least one item failed or was deferred by an error, 2 configuration or sign-in problem.

Scheduling is left to cron or launchd; the README gives an example.

### What counts as new (proposed)

- The first `sync` (not a dry run) stores a start date of that day. Older recordings are ignored unless `--since` is given, which moves the start date back permanently.
- Each run lists recordings from the earlier of: the last successful listing minus 7 days, or the date of the oldest unfinished item. It never goes before the start date. Long ranges are split into one-month requests.

### Which files (proposed)

- Only the recordings of the profile's Zoom user, not the whole account.
- One video per recording segment (a meeting stopped and restarted has several). Only MP4.
- Where a segment has several views, take the first available of: shared screen with speaker view, shared screen with gallery view, active speaker, gallery view, shared screen.
- Files Zoom is still processing are left for a later run.

### Video details (proposed)

- Title: `<meeting topic> - YYYY-MM-DD`, plus ` (part N)` when there are several segments. Characters YouTube rejects are removed; the topic is shortened to fit 100 characters.
- Description: meeting start time and duration, then a marker line `zoom-id:<recording file id>`.
- Privacy `unlisted`, not made for kids, category 22 (People & Blogs).
- If YouTube reports a different privacy status after upload, the run reports it as an error.

### Failures (proposed)

- Each file is downloaded to a temporary directory, uploaded with a resumable upload, then deleted locally.
- Transient network errors are retried within the run. An item that still fails is recorded and tried again on the next run; the other items continue.
- When YouTube refuses further uploads for quota or channel limits, the run stops and the rest stay pending.
- An item is marked "uploading" before the upload starts. If a later run finds it in that state, it first looks for the marker among the channel's uploads and only uploads again if it is absent.
- A lock file stops two runs from overlapping.

### State and secrets (proposed)

All under `~/.config/zoom2tube/profiles/<name>/`:

- `config.properties`: Zoom account ID, client ID, client secret, Zoom user, path to the Google client secrets file. Environment variables override it.
- `token/`: the YouTube refresh token.
- `state.json`: start date, last successful listing, and one entry per recording file (status, YouTube video ID, last error). Written to a temporary file and renamed.

Files holding secrets are readable by the owner only. A damaged `state.json` stops the run with an error; it is never silently replaced.

## Architecture

One Maven module, base package `dev.robfrank.zoom2tube`.

| Package | Contents |
|---|---|
| `domain` | Recording, segment, video details, sync status; file choice and title rules |
| `application` | The sync and status use cases |
| `port.in` | `SyncRecordings`, `ShowStatus` |
| `port.out` | `RecordingSource` (list, download), `VideoPublisher` (upload, find by marker), `SyncStateStore` |
| `adapter.in.cli` | picocli commands and console output |
| `adapter.out.zoom` | Zoom API over the JDK HTTP client |
| `adapter.out.youtube` | Google's YouTube client library, sign-in, token storage |
| `adapter.out.state` | The JSON state file and lock |
| `bootstrap` | `main`, configuration loading, wiring |

Rules checked by ArchUnit:

- `domain` depends only on the JDK.
- `application` and `port` depend only on `domain`, each other and the JDK.
- Adapters do not depend on each other.
- Only `bootstrap` depends on concrete adapters.

Time comes from an injected `java.time.Clock`.

## Stack

Java 25, Maven, picocli, Jackson, Google's YouTube API client library, JUnit 5, ArchUnit, WireMock. Packaged as one runnable jar.

## Testing

- Domain and use cases: unit tests against in-memory fakes of the outbound ports, including reruns, interrupted uploads and quota stops.
- Adapters: tests against a local stub HTTP server. The build never calls Zoom or Google.
- A written manual checklist for one real end-to-end run.

## Left to the builder

Library versions, class names inside packages, console wording, retry counts and delays, and the exact Zoom scope names (confirm against current Zoom documentation).
