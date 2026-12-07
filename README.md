# Ancilla — five seeds

A personal ancilla built from five Android apps that live only on your phone, talk only to each other, and grow.

| Seed | What it does | What it can grow |
|---|---|---|
| **Core** | The voice you talk to (on-device AI). Governs every change the seeds make. | Tunes how much memory/library it uses per answer |
| **Memory** | A self-linking web of memories. Spreading activation, Hebbian links, hot → warm → compressed tiers, lossless archive. | *Guard* skills: words whose memories are never compressed |
| **Body** | Sleep, steps, heart rate, food, exercise from Health Connect (Samsung Health feeds it). | *Alert* skills: flag values that are unusual for you |
| **Mind** | Mood check-ins, notes, places (as ~200 m grid cells), screen & social-app time. Finds patterns. | *Rule* skills: test whether X relates to your mood |
| **Knowledge** | Offline library of files you import (txt, md, html). Feeds answers. | *Watch* skills: topics it keeps feeding to Memory |

## How the seeds grow (and why they stay safe)

- Each seed has a **genome**: numbers it is allowed to tune, each with **bounds written in code** that no seed can change.
- Once a day each seed **reflects** and sends **proposals** to Core — to tune itself or a sibling, or to give a sibling a new skill (e.g. Mind notices sleep affects your mood → proposes Body grows a sleep alert).
- Core's **locked governor** applies a proposal only if: one change per seed is on trial at a time, at most 2 changes per seed per day, and the target passes its own self-test. After **24 hours**, the change is kept only if that seed's fitness didn't drop — otherwise it's **rolled back automatically**.
- Skills that are tried 21 times and never help are **pruned**.
- Everything is written to each seed's **journal**. Core can show all journals and **reset all evolution** in one tap.

**Locked core (never self-modified):** the message bus, the permission wall, gene bounds, the governor rules, self-tests, rollback, Core's values.

**The privacy wall:** none of the apps has the `INTERNET` permission (it's actively stripped even if a library asks for it), so Android itself blocks any network access. The seeds talk through a signature-protected channel that only apps signed with *your* key can use. Backups and device transfer are disabled.

## Getting the apps onto your phone

The five APKs are built in the cloud by GitHub Actions (`.github/workflows/build.yml`).

1. Put this project in a **private** GitHub repository (it contains your signing key — see below).
2. Every push builds the apps. Open the repo → **Releases** → **seeds-latest** and download the five `.apk` files on your phone.
3. Tap each to install (allow "install unknown apps" for your browser/Files app when asked).

Or build on a computer: open the folder in Android Studio → **Build → Build APK(s)**.

## First run

1. Open **Core** → tap **Start**. This wakes all the other seeds.
2. Open **Body** → **Start** → allow the health permissions (and in Health Connect, "access data in background").
   In Samsung Health → Settings → Health Connect, let Samsung Health share its data.
3. Open **Mind** → **Start** → allow location, then "Allow all the time". Tap **Allow usage access** and switch on Ancilla Mind.
4. Open **Knowledge** → **Import files** to add articles or notes.
5. Optional but recommended: in Core, **Load model file** with a MediaPipe `.task` model (e.g. Gemma 3 1B int4, downloaded in your browser). Without a model, Core still shows what the seeds found.

Patterns need at least 7 days of data, so the ancilla gets more interesting after the first week or two.

## Signing key

`keystore/seed.keystore` signs all five apps. They **must** share it: the seeds only trust apps signed with it.
Anyone with this file could build an app that joins your seed network, so keep the repository private.
Keep the same key forever too: updates signed with a different key can't install over the old apps without wiping their data.
To make your own key: `keytool -genkeypair -keystore keystore/seed.keystore -storepass ancilla-seed -keypass ancilla-seed -alias seed -keyalg RSA -keysize 2048 -validity 20000 -dname "CN=Ancilla Seed"` (before first install).

## Version 0.1 — honest limits

- Skills grow as *data* (new rules, alerts, watches, guards) that the seeds already know how to run. Seeds don't rewrite their own program code; that's the planned v0.2 (sandboxed scripts).
- No on-device fine-tuning yet; the AI model is used as-is.
- Location "time away" is approximate: one sample per ~30-minute background tick, which Android may delay.
- Memory linking uses shared words, not meaning; a small on-device embedding model would make it much smarter (v0.2).
- Mind's patterns are correlations, not proof, and the ancilla is not a doctor.
