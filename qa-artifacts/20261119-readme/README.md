# Kairos screenshots (refreshed 2026-12-14)

Captured from a local Kairos instance with 13 fictional household PDFs and a simulated OCR failure. All names and addresses are fictional. The local demo used prepopulated filing metadata. The scripts below also support creating the archive through the API. To capture the optional Inbox example, include a failed document titled `Unclear receipt` and set `KAIROS_DEMO_FAILED=1` for the screenshot command.

- `make_docs.py` writes the sample text PDFs (Python standard library only).
- `fill.py` signs in to an empty account and uploads and files them through the public API (OCR runs normally),
  then adds tags, senders, types, dates, and two paper-copy locations.
- `shots.mjs` captures the Library and an open document at 1440×900 (device scale 2) and the phone Library at
  390×844 (device scale 3), English, light theme. The PNGs are kept at full resolution so text stays sharp.

To regenerate (the password stays outside the repository):

```sh
python3 qa-artifacts/20261119-readme/make_docs.py /tmp/ripiano-demo-docs
KAIROS_DEMO_PASSWORD=... uv run --no-project --with httpx python qa-artifacts/20261119-readme/fill.py http://localhost:18080 demo-readme /tmp/ripiano-demo-docs
cd apps/web && KAIROS_DEMO_PASSWORD=... node ../../qa-artifacts/20261119-readme/shots.mjs http://localhost:18080 demo-readme ../../qa-artifacts/20261119-readme
```

Create the account first (as the owner in **People**, or with `manage.py shell` in the API container).
