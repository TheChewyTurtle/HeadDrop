# HeadDrop 26.3 tested candidate

Candidate: `5.4.7-26.3-test2`, built October 15, 2026.

The source targets JDK 25 and `dev.folia:folia-api:26.3.build.3-alpha` and declares API 26.3/Folia support. It retains the tested holiday/head compatibility changes from the original working copy. Death database work uses Folia's async scheduler, captures the player name before dispatch, serializes read/modify/write, and uses a concurrent spawner-tracking set. The original Git base is `ed21bcccf1fd4a491cb30340dabeb121393b9872`, including its existing local commits.

## Build

Use JDK 25 and Maven with the POM dependencies available:

```text
mvn package
```

The tested artifact was packaged offline using a populated Maven dependency cache. This repository has no automated test suite for this candidate. No test-skipping option was used. The unchanged legacy tracked build outputs are historical files; this publication adds no generated jars or classes.

## Verified artifact and runtime

| Artifact | SHA-256 |
| --- | --- |
| `HeadDrop-Free-5.4.7-26.3-test2.jar` | `71689a67d1d532f24d5a9a146d32fcbeff1792fef09e0e5c20fc8894f7f8f286` |

The SHA identifies the artifact actually installed and tested, rather than promising byte-for-byte reproducibility of a later Maven package. The server was Folia 26.3 build 3, commit `597e413`, on Java 25.0.4.1. This is an alpha Folia build. Startup and a clean restart passed alongside all 15 target plugins.

The local database was initially disabled, and an intermediate nested-path SQLite URL failed. Test-server setup was corrected to local `jdbc:sqlite:HeadDrop.sqlite`; live configuration is not included here. A real Survival player's forced chicken drop produced one saved head counter and the actual leaderboard displayed it. The counter and displayed leaderboard survived restart. Force mode was returned to OFF. The test date enabled Halloween textures.

Natural probabilities, other deaths/textures, looting/spawner restrictions, multiplayer contention and optional external database/web integrations remain open. Full plugin acceptance is incomplete.
