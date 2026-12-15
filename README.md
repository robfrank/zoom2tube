# zoom2tube

Copies your Zoom cloud recordings to a YouTube channel as **unlisted** videos.

Before you use it, know that:

- **Every** new recording is uploaded. Anyone with the link can watch an unlisted video, so tell your meeting participants.
- The first `sync` starts from that day. Older recordings need `--since`.
- Videos you uploaded by hand are not recognised, so `--since` over those dates uploads them again.

## Install

**Homebrew** (macOS on Apple Silicon, and Linux):

```sh
brew install robfrank/tap/zoom2tube
```

**Download** the archive for your system from the [latest release](https://github.com/robfrank/zoom2tube/releases/latest): macOS Apple Silicon, Linux x86-64, Linux ARM64 or Windows x86-64. Each is a single program that needs no Java. Check it against `SHA256SUMS`, unpack it and put `zoom2tube` somewhere on your `PATH`.

- **macOS:** the binary is not signed, so a downloaded copy is blocked the first time. Allow it with `xattr -d com.apple.quarantine zoom2tube`. Homebrew installs are not affected.
- **Windows:** run `zoom2tube.exe` from a terminal.
- **Any system with Java 25:** the release also has `zoom2tube.jar`; run it with `java -jar zoom2tube.jar`.

The examples below use `java -jar zoom2tube.jar`; with a binary, write `zoom2tube` instead.

## Build

Needs Java 25 or later and Maven.

```sh
mvn verify
java -jar target/zoom2tube.jar --help
```

To build the native binary, use a GraalVM 25 JDK:

```sh
mvn -Pnative -DskipTests clean package
.github/smoke/smoke.sh target/zoom2tube
```

### Native build metadata

The native binary needs a record of what the Google libraries and Jackson load by reflection, kept in `src/main/resources/META-INF/native-image/`. After a dependency change that breaks the native build, record it again with GraalVM 25 as `JAVA_HOME`, after `mvn package`:

```sh
scripts/record-metadata.sh auth
scripts/record-metadata.sh sync
scripts/record-metadata.sh status
```

Each run is merged into the committed files. Run `auth` and `sync` with a real account, so the sign-in and the upload are recorded.

## Zoom setup

1. You need a paid plan with cloud recording.
2. In the [Zoom App Marketplace](https://marketplace.zoom.us/), create a **Server-to-Server OAuth** app. This needs admin rights or an admin's approval.
3. Add the scope `cloud_recording:read:list_user_recordings:admin`.
4. Activate the app and note its account ID, client ID and client secret.

## Google setup

1. In the [Google Cloud console](https://console.cloud.google.com/), create a project and enable **YouTube Data API v3**.
2. Configure the consent screen and publish it **In production**. In "Testing", the sign-in expires after 7 days. Google shows an "unverified app" warning at sign-in.
3. Add the scopes `youtube.upload` and `youtube.readonly`.
4. Create an OAuth client of type **Desktop app** and download its JSON file.
5. [Verify your channel by phone](https://www.youtube.com/verify), or videos longer than 15 minutes are rejected.

The default limit is 100 uploads per day per project.

## Configuration

Create `~/.config/zoom2tube/profiles/default/config.properties`:

```properties
zoom.account-id=...
zoom.client-id=...
zoom.client-secret=...
# The user whose recordings are copied
zoom.user=you@example.com
# The downloaded JSON; a relative path is relative to this folder
google.client-secrets=google-client.json
```

Each key can be overridden by an environment variable, for example `ZOOM2TUBE_ZOOM_CLIENT_SECRET`. `ZOOM2TUBE_HOME` replaces `~/.config/zoom2tube`.

## Recordings on this computer

To also upload what Zoom saved locally, add:

```properties
folder.path=~/Documents/Zoom
```

Without any `zoom.*` key, only the folder is synced.

- Each subfolder is a meeting, and each MP4 in it becomes a video. Your files are only read.
- **Everything** in the folder is uploaded; the start date does not apply. Check with `sync --dry-run` first.
- Recordings Zoom has not converted yet wait for a later run.
- Renaming a meeting folder or file after upload uploads it again.
- A meeting recorded both to the cloud and locally is uploaded twice.

## Commands

| Command | What it does |
|---|---|
| `auth` | Sign in to YouTube in the browser and pick the channel |
| `sync` | Upload everything new |
| `sync --dry-run` | List what would be uploaded; change nothing |
| `sync --since 2026-09-01` | Also include recordings from that date |
| `status` | Show each recording, its state and last error |

Exit codes: `0` all good, `1` something failed or was deferred, `2` configuration or sign-in problem. There are no notifications, so check `status` now and then; Zoom may delete old recordings.

A status of `gone` means the recording disappeared from Zoom before it was uploaded.

## Several accounts or channels

Every command takes `--profile <name>`. Each profile has its own folder with its own settings, sign-in and history:

```sh
java -jar zoom2tube.jar auth --profile work
java -jar zoom2tube.jar sync --profile work
```

Do not give two profiles the same Zoom user and YouTube channel.

## Scheduling

Schedule one entry per profile.

With `cron` (hourly):

```cron
0 * * * * /opt/homebrew/opt/openjdk/bin/java -jar /path/to/zoom2tube.jar sync --profile default >> $HOME/zoom2tube.log 2>&1
```

With `launchd`, save as `~/Library/LaunchAgents/dev.robfrank.zoom2tube.default.plist` and run `launchctl load` on it:

```xml
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
  <key>Label</key><string>dev.robfrank.zoom2tube.default</string>
  <key>ProgramArguments</key>
  <array>
    <string>/opt/homebrew/opt/openjdk/bin/java</string>
    <string>-jar</string>
    <string>/path/to/zoom2tube.jar</string>
    <string>sync</string>
    <string>--profile</string>
    <string>default</string>
  </array>
  <key>StartInterval</key><integer>3600</integer>
  <key>StandardOutPath</key><string>/tmp/zoom2tube.log</string>
  <key>StandardErrorPath</key><string>/tmp/zoom2tube.log</string>
</dict>
</plist>
```

## Manual end-to-end check

The automated tests never call Zoom or Google, so run this once with real accounts:

1. `auth` opens the browser and prints a channel ID.
2. Record a short test meeting to the Zoom cloud.
3. `sync --dry-run` lists it.
4. `sync` uploads it. A download error here means the Zoom app's token is not accepted for downloads.
5. In YouTube Studio, the video is **Unlisted**.
6. `sync` again uploads nothing.
7. `status` shows it as `UPLOADED`.
