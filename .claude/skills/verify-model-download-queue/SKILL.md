---
name: verify-model-download-queue
description: Checks every order of start, pause, delete, resume and queue steps in Haku's model download queue with a TLA+ model (TLC), then replays the bad orders on the real Kotlin. Use before and after changing ModelDownloader.kt or DownloadQueue.kt, or when a model file is corrupt, a queued model never starts, a paused download restarts, or a deleted model misbehaves.
---

# Verify the model download queue

Run both from the repo root. They need Java 11+, Node 20+ and the Android SDK. The first run downloads TLC 1.7.4 (checksum pinned) to `~/.cache/tla`.

```sh
node .claude/skills/verify-model-download-queue/check.mjs            # the model, about 1.5 min; --trace prints the steps, --out DIR keeps TLC output
node .claude/skills/verify-model-download-queue/replay.mjs           # the real ModelDownloader.kt, about 15 s warm
```

`replay.mjs` uses Gradle. If `java` for Gradle is not found, set `JAVA_HOME` to Android Studio's `jbr` folder. It adds its tests through `replay/replay.init.gradle`, so the app's build files and normal test run do not change.

Exit 0 = every result is as recorded in `sync.json`. Exit 1 = a result changed, or the covered code changed (`STALE`). Exit 2 = it could not run, which proves nothing.

## The promises

| Promise | Harm when it breaks |
|---|---|
| `OneWriterPerFile`: two downloads never write the same `.part` at once | The model file can be corrupt with the right size, and the app shows it as finished |
| `DeleteSparesNewDownload`: `delete()` never removes what a later start downloaded | The app says "done" but the file is gone |
| `QueueNeverStuck`: a waiting model always has something that will start it | It waits forever, `busy` stays true, and the service keeps its notification and wake lock (up to 4 h) |
| `StoppedStaysStopped`: a model the user paused or deleted does not download until the user starts it | Unwanted gigabytes |

All four broke in commit `3376177` and hold since the fix on 2026-12-22. Four things in `ModelDownloader.kt` keep them. Each is a flag in `sync.json`, and a `without-*` line shows what breaks when it goes:

- `ChainHolds`: every job waits for the previous job on its model, even when it is cancelled itself (`CoroutineStart.ATOMIC` and the `NonCancellable` join in `startLocked`).
- `DeleteInChain`: `delete()` is a job in that chain, on the app scope.
- `StartLeavesQueue`: `startLocked` takes the model out of the queue.
- `ResumeAtomic`: `resumeIfPartial` checks and starts under one lock, and does nothing while a job is still at work on the model.

## What the model covers

| Model | Code |
|---|---|
| `UserStart`, `StartLocked` | `start`, `startLocked` |
| `UserPause`, `PauseAll`, `CancelQueued` | `pause`, `pauseAll`, `cancelQueued` |
| `ChainedDelete`, `ChainedDeleteFiles` | `delete`: the lock, then the launched job |
| `ResumeBegin`, `ResumeRecheck`, `ResumeStart` | `resumeIfPartial` |
| `JobDispatch`, `JobWaitOver` | the start of the coroutine in `startLocked`, the join on the previous job |
| `JobStopsEarly`, `JobOpensPart`, `JobStopsWriting`, `JobCompletes` | `download`, `write`, `rename` |
| `JobFinished` | `onJobFinished` |
| `DeleteBegin`, `DeleteCancel`, `DeleteFiles`, `DeletePop`, `DeleteScreenCloses` | the old `delete`, which ran on the screen's scope. Kept only for the `without-DeleteInChain` lines |

Bounds: two models, 4 jobs in a run (a delete is a job), one `resumeIfPartial` in flight.

Not covered: file contents and HTTP ranges (`DownloadResumeTest`), mobile-data consent, disk space, `ModelDownloadService` itself, process death, `ModelImporter`. A pass covers this model within these bounds, not the whole feature.

## Reading a result

- Read every TLC result with the pstack `/statechart` skill, on the spec and config that `--out` keeps.
- `UNEXPECTED ... BREAKS`: run with `--trace`, follow the steps through the table above, and write the same order as a test in `replay/kotlin/ModelDownloaderReplayTest.kt`. If the real code breaks too, it is a bug. If it does not, the model is wrong: fix the model.
- `UNEXPECTED ... holds` on a `without-*` line: the check has lost its teeth. Usually the bound is too small.
- An exception or a timeout in the test's own setup is not a finding.
- Never weaken a promise to make it hold.

## When the code changed

`STALE` means a covered file no longer matches `sync.json`.

1. The sync commit is the last one that changed `sync.json` (`git log -1 --format=%h -- .claude/skills/verify-model-download-queue/sync.json`). Compare the diff since then with the table above. Change the actions that no longer match.
2. If the change removes one of the four guards on purpose, set its flag to `false` under `code`, and list the replays that now break in `knownBreaks`.
3. Run both commands. Only when the model describes the new code, put the new hashes (`check.mjs --hashes`) in `sync.json` and commit it.
