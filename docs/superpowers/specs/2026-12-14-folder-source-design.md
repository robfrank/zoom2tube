# Upload from local folders: design

Date: 2026-12-14. Status: approved 2026-12-14. Reverses the "local recordings" non-goal of the original design.

## Intent

Recordings Zoom saved on the computer (`~/Documents/Zoom`) reach YouTube the same way cloud recordings do.

## Approaches

| Approach | Trade-off |
|---|---|
| **Second adapter on `RecordingSource` (chosen)** | Reuses duplicate protection, history, logging and `status` |
| Separate port and command | Keeps folders apart from cloud sync, but duplicates the upload logic |

## Behavior

- `folder.path` in a profile's config enables it. With no `zoom.*` key set, only the folder is synced.
- One subfolder is one meeting, named `yyyy-MM-dd HH.mm.ss Topic` (otherwise the folder name is the topic). Each MP4 is one video.
- A folder with unconverted `.zoom` files, or an MP4 without its index, waits for a later run.
- The start date does not apply: everything in the folder is uploaded.
- Local files are only read.
- A missing folder is an error.
- Two profiles may not share a folder and a channel.

## Limits

- Renaming a meeting folder or file after upload uploads it again.
- A meeting recorded both to the cloud and locally is uploaded twice.
