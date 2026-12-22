# SpookCue

> **Offline horror-movie jump-scare alerter.** Listens to movie audio on-device → extracts acoustic landmark fingerprints in pure Kotlin → matches against horror film timelines (1,204 films, 10,018 jump scares; 627 acoustic-sync ready) → fires pocket-friendly haptic and subtle visual alerts before each scare.

[![License: MIT](https://img.shields.io/badge/License-MIT-lightgrey.svg)](LICENSE)

---

## Repository Structure

```
SpookCue/
├── .github/
│   └── workflows/
│       ├── ci.yml                   # CI: Python scraper pytest + Android unit tests
│       ├── daily_scrape.yml         # Daily TMDB metadata & tag sync (00:00 UTC)
│       └── release_apk.yml          # Builds signed release APK on version tag (v*)
├── scraper/                         # Python metadata pipeline (WhenJumpScare + TMDB)
│   ├── pyproject.toml
│   ├── automation/                  # Optional local wake-task scripts (env-parameterized)
│   ├── src/spookcue_scraper/        # Scraper, TMDB client, CLI orchestrator
│   └── tests/                       # Scraper unit tests
├── data/                            # Committed catalog & timelines (served via GitHub)
│   ├── version.json                 # { "v": 136, "updated": "...", "movie_count": 1204, "scare_count": 10018 }
│   ├── catalog.json                 # Horror movie catalog (metadata, tags, scare counts, calibration)
│   ├── sync_manifest.json           # TMDB IDs with published acoustic hash shards
│   └── movies/                      # Per-movie jump-scare timelines & calibration segments
├── app/                             # Android Kotlin app (Jetpack Compose, pure-Kotlin audio)
│   ├── build.gradle.kts             # `-PshowDebugMenu=true` compiles in debug console & file logger
│   ├── src/main/
│   │   ├── AndroidManifest.xml
│   │   ├── assets/                  # Bundled catalog + initial offline movie JSONs
│   │   ├── java/dev/spookcue/       # App code, acoustic engine, service, Compose UI
│   │   └── res/                     # Pure-black OLED theater theme & vector drawables
│   ├── src/debugMenu/               # Optional debug UI + AppLogger (excluded by default)
│   ├── src/noDebugMenu/             # Zero-cost no-op stubs for default & release builds
│   └── src/test/                    # Android unit tests
├── LICENSE                          # MIT License (Copyright 2026 Aarav Mehta)
└── NOTICE                           # Third-party data, algorithm, and library attributions
```

---

## Getting Started

### 1. Python Pipeline Setup

Requirements: Python 3.11+

```bash
cd scraper
python -m venv .venv
# Windows:
.venv\Scripts\activate
# Linux/macOS:
source .venv/bin/activate

pip install -e ".[dev]"
pytest tests
```

Run the pipeline locally:
```bash
# TMDB metadata enrichment & dynamic NEW/HOT tagging only
python -m spookcue_scraper --mode tmdb

# WhenJumpScare index/timeline check (respects robots.txt & Crawl-delay)
python -m spookcue_scraper --mode whenjumpscare
```

Optional local wake-task scripts live under `scraper/automation/`. Configure `SPOOKCUE_WIFI_SSID` and `SPOOKCUE_PYTHON_EXE` via environment variables (no credentials or personal paths are hardcoded in the repository).

### 2. Android App Setup

Requirements:
- Android Studio Ladybug or later
- JDK 17 or JDK 21
- Android SDK 35 (`minSdk 26`)

Build default APK (debug menu & file logging compiled out):
```bash
./gradlew assembleDebug
```

Build debug APK with the live acoustic debug console & `spookcue.log`:
```bash
./gradlew assembleDebug -PshowDebugMenu=true
```

Run unit tests:
```bash
./gradlew testDebugUnitTest
```

---

## CI/CD & Configuration

### Required GitHub Secrets

Under **Settings → Secrets and variables → Actions**:

| Secret | Description |
|---|---|
| `TMDB_API_KEY` | TMDB API v3 key or v4 Read Access Token for metadata and poster paths |
| `KEYSTORE_BASE64` | Base64-encoded release `.jks` keystore (`base64 -w 0 release-key.jks`) |
| `KEYSTORE_PASSWORD` | Keystore password |
| `KEY_ALIAS` | Key alias in the release keystore |
| `KEY_PASSWORD` | Private key password |

### Data Delivery & Hosting

The Android client checks endpoints in priority order:
1. **Raw GitHub** (`raw.githubusercontent.com`) — immediate visibility after daily metadata/calibration commits (with minute-level `_cb` cache-buster).
2. **jsDelivr CDN** (`cdn.jsdelivr.net`) — global fallback mirror.
3. **GitHub Pages** (`<user>.github.io/SpookCue/data/`) — static fallback (`Settings → Pages → Branch: main, Folder: /data`).
4. **GitHub Releases (`sync-0`..`sync-9`)** — acoustic landmark hash JSONs sharded by `tmdb_id % 10` and downloaded on demand so APKs remain under ~2 MB.

---

## Architecture Highlights

1. **Acoustic Landmark Fingerprinting (v2)**: 16 kHz, 1024-point FFT, 512-sample hop, 4 frequency bands with Rayleigh-calibrated per-band SNR gating and unclipped P95 amplitude normalization (up to 120× gain) for pocket-muffled movie audio. No hard temporal NMS is applied so room reverb smearing keeps recall high.
2. **Offset Histogram Voting & Multi-Hypothesis Consensus**: 300 ms histogram buckets with adjacent-bucket merging, stop-word pruning (`>35` occurrences), smooth IDF weighting, and forward-trajectory consensus across independent candidate tracks lock playback without false snaps.
3. **Calibrated Piecewise Alignment**: Optional `audio_offset_ms`, `audio_time_scale`, and `audio_sync_segments` align regional cuts or logo-shifted audio to canonical timestamps.
4. **Pure Kotlin Engine & Compile-Time Debug Split**: Zero native C++ binaries or neural models. The debug console and diagnostic logger live in `src/debugMenu/` and compile out completely unless `-PshowDebugMenu=true` is passed (~424 KB saved in release).
5. **Pocket Mode & Manual Pause**: Runs a foreground microphone service with a partial wake lock, distinct `Standard` (single buzz) / `Heartbeat` (twin buzz) patterns, and manual-only pause so quiet suspense scenes before scares are never muted. Swiping the app from recents stops listening immediately.

---

## Data Sources, Attribution & Legal Notes

<a href="https://www.themoviedb.org/">
  <img src="https://www.themoviedb.org/assets/2/v4/logos/v2/blue_square_2-d537fb228cf3ded904ef09b136fe3fec72548ebc1fea3fbbd1ad9e36364db38b.svg" alt="TMDB Logo" width="84" />
</a>

- **TMDB**: *This product uses the TMDB API but is not endorsed or certified by TMDB.* Metadata requests obey TMDB rate limits, HTTP 429 `Retry-After` handling, `/configuration` checks, and a **150-day refresh interval** (safely within TMDB's 6-month cache retention limit). The free developer API tier is strictly for **non-commercial** use.
- **WhenJumpScare**: Jump scare timestamps and descriptions originate from [WhenJumpScare](https://www.whenjumpscare.com/). Automated access identifies honestly as `SpookCueBot/0.1`, obeys `robots.txt` and `Crawl-delay`, and stops on HTTP 403 without bypassing protections.
- **Privacy**: Microphone audio is analyzed strictly in memory on-device to compute transient landmark hashes; no audio is recorded, saved, or uploaded.
- **Third-Party Notices**: See [NOTICE](NOTICE) for full open-source dependency and algorithm credits (Wang 2003 / Shazam & Dejavu concepts, AndroidX, Compose, Room, Hilt, Coil, OkHttp, httpx, BeautifulSoup 4, orjson).
- **Pre-Launch / Commercial Note**: SpookCue is currently a **non-commercial personal hobby project** shared directly for testing. Before any public or monetized Google Play Store launch: obtain a commercial TMDB license (if monetized), secure written permission from WhenJumpScare or rewrite/replace scare descriptions with original text, and complete legal review for hosted data/privacy policies. Rights holders seeking removal or correction may open a GitHub issue.

---

## License

Source code is released under the [MIT License](LICENSE) © 2026 Aarav Mehta.
