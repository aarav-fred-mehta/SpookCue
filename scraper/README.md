# SpookCue Scraper & Metadata Pipeline

Python pipeline for collecting jump-scare timelines from [WhenJumpScare](https://www.whenjumpscare.com/) and enriching catalog metadata/tags via the [TMDB API](https://www.themoviedb.org/).

- Identifies honestly as `SpookCueBot/0.1`, honors per-host `robots.txt` and uncapped `Crawl-delay`, and trips a circuit breaker on HTTP 403 without bypass.
- Refreshes cached TMDB metadata every 150 days (safely under TMDB's 6-month cache retention limit).
- Preserves calibrated audio timing fields (`audio_offset_ms`, `audio_time_scale`, `audio_sync_segments`, `audio_sync_sig`) across re-scrapes.

## Setup

```bash
pip install -e ".[dev]"
pytest tests
```

## Running

```bash
# Daily TMDB metadata & NEW/HOT tag refresh (runs in GitHub Actions)
python -m spookcue_scraper --mode tmdb

# WhenJumpScare sitemap/timeline check (optional local residential run)
python -m spookcue_scraper --mode whenjumpscare
```

See [automation/](automation/) for optional Windows wake-task scripts parameterized via `SPOOKCUE_WIFI_SSID` and `SPOOKCUE_PYTHON_EXE`.
