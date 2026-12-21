# <img src="design/kairos/png/kairos-mark-96.png" width="48" alt=""> Kairos

**A self-hosted document archive for any server: snap or upload a document, let Kairos read it, find it again in seconds, and know where the paper original is.**

**Overview** automatically groups documents into Bills, Payments, Home, Vehicles, Health and Deadlines. It reads local OCR text, titles, tags, senders and document types. Review extracted amounts, usage and dates beside the original. No manual search, MCP, or model is required. Only derived facts are added to the existing document record.

Kairos can name timestamped scans and match existing tags from local OCR text, including Enel Energia notices, utility bills, MAV and pagoPA payment notices. No MCP connection or training is needed for these matches. For older scans, open the document to review suggested changes before saving.

<p align="center">
  <img src="qa-artifacts/20261119-readme/desktop-library.png" alt="The Kairos Library on desktop: a search bar, filters, and filed household documents with dates, senders, types, and tags" width="880">
</p>

<p align="center">
  <img src="qa-artifacts/20261119-readme/desktop-document.png" alt="An electricity bill open in Kairos: first-page preview beside its title, date, a one-line filing summary, and task and paper-copy actions" width="620">
  &nbsp;
  <img src="qa-artifacts/20261119-readme/mobile-library.png" alt="The Kairos Library on a phone" width="200">
</p>

## What it does

- **Scan or upload**: phone camera, photos, PDFs, Office files, and emails; the text is recognised automatically. The document opens with a short filing summary, task and paper actions; manual fields and portable exports stay one tap away. If text recognition is stopped, the Library and document view explain why the file is waiting; people opening a shared waiting document see the same problem and are asked to contact its owner.
- **Starter tags**: new accounts begin with a short English set (Home, Finance and taxes, Health, Vehicles, Personal, Events and travel, Warranties, with a few nested tags) that lines up with the paper categories. Rename, delete, or add your own at any time.
- **Find a bill** — Type `enel` or `mav` in Overview or Library. Recommended order favours matching senders, titles, document types, tags and filenames over passing mentions. Try `enel 2025` to include the document year or `enel luce` to combine a sender with a title word. Choose a date filter for a strict date range.
- **Recently added** — Overview opens the five latest documents directly. Choose **Without tags** to work through documents that still need filing.
- Shared Library searches apply the same field restrictions to exclusions and OR groups as to individual terms.
- **Android Library** — Refreshing the list or finishing an upload keeps the current search and selection. Tap Search to apply what you’re typing.
- **Find anything fast**: search the words inside every document, or filter by sender, tag, type, or date.
- **Filing help**: matching rules and optional, locally learned automatic filing can add tags, senders, and document types. Create nested tags such as `Home / Utilities / Bills` in one step; existing groups are reused. The learned automatic mode starts off; OCR search works before you configure any filing. Email suggestions ignore recurring recipient and header noise.
- **Dates that matter**: Kairos can point out an explicit future payment deadline or event date in a document. You decide whether to save a task; **Add to calendar** downloads a local calendar file without an account connection.
- **pagoPA notices**: the QR code on an Italian payment notice gives the document its amount, notice code, and creditor fiscal code to copy, plus a payment follow-up you can mark paid. An app can also create the document from the QR code alone.
- **Personal dashboard**: pin up to six live saved searches for bills, tickets, house papers, or anything else; see counts and recent matches, and optionally open the dashboard first on that device.
- **Paper originals**: keep a paper copy only when useful; Kairos suggests a broad topic from an unambiguous matching tag, then gives it a sequential code such as `MED-00042`. Its QR label finds the document and its current location. Create a full path such as `Home / Shelf / Box` in one step, or move paper later without changing its sticker code. New paper labels omit the location so they stay accurate after a move; older labels that printed a location can be reprinted. Digital-only documents need no code, but an advanced option can reserve one for a paper copy you may keep later. ASN remains an optional barcode number for uploaded scans, separate from the paper sticker. Add or rename paper categories in the Paper archive; if you replace a mistaken label, the old QR still finds the copy. Old `R-…` and location labels still scan.
- **Works on your phone**: install the PWA from the browser on iPhone or Android. An installable native Android test build now covers capture, share-sheet intake, Library, and basic document filing; full PWA parity remains in progress.
- **Family accounts**: everyone gets a private archive, and you can share single documents or send a link that expires. Optional document email shows the server's sending address before you send.
- **Automatic imports**: optionally pull in files from email, a mounted folder, cloud storage, or a Telegram bot.
- **Readable workflows**: choose a recipe, then configure it in a full-width editor with a live plain-language summary; optional conditions and specialist actions remain available.
- **Private and backed up**: everything stays on your server, with two-step sign-in and scheduled, checked backups. Security has separate, clearly labelled fields for changing your password; a change signs out other devices and revokes tokens, agents, and sharing links. The Android app can sign in through the phone's browser (also behind a sign-in gateway), and **Security → Signed-in devices** lists and signs out each phone. Optional folder templates shape the readable browse copy without moving originals.
- **AI if you want it**: give an AI assistant limited, revocable MCP access to import documents, read and organize them, manage follow-ups, or retry failed processing. Each capability has its own permission; Kairos never sends your files to a paid AI service. See [agent access](docs/AGENT_ACCESS.md#import-and-daily-document-work-2026-12-21).

Original file bytes are synced before an upload completes. If a mounted filesystem rejects directory sync, Kairos retries, completes the upload, and records a durability warning in server logs. Other storage I/O errors still fail the upload.

English and Italian interface. Full list: [user guide](docs/USER_GUIDE.md#features-at-a-glance) and [feature parity with Paperless-ngx](docs/FEATURE_PARITY.md).

## Install

You need Docker with the Compose plugin. The stack is defined in [`compose.yaml`](compose.yaml) and builds the images from source:

```sh
git clone https://github.com/p4xx07/kairos.git
cd kairos
cp .env.example .env   # set long random KAIROS_SECRET_KEY, KAIROS_SETUP_KEY, KAIROS_DB_PASSWORD
docker compose up --build -d
```

Open <http://localhost:8080> and enter the `KAIROS_SETUP_KEY` from `.env` to create the owner account. All settings are in the [user guide](docs/USER_GUIDE.md#install-and-run).

- **Pre-built images**: follow [deploy/README.md](deploy/README.md); it works with plain `docker compose` or any tool that runs Compose files.
- **Access from outside** behind one sign-in: see the [optional gateway example](deploy/gateway/README.md).

## Documentation

- [User guide](docs/USER_GUIDE.md): every feature, setting, and how-to, plus development commands.
- [Backup and restore](docs/BACKUP_RESTORE.md) (with the `/healthz` and `/livez` health checks) and [AI agent access (MCP)](docs/AGENT_ACCESS.md)
- [Android native test build](apps/android/README.md) and [architecture](docs/ARCHITECTURE.md)
- [Contributing](CONTRIBUTING.md) and [security policy](SECURITY.md)

**Status:** pre-release; see the [quality judges](docs/QUALITY_JUDGES.md) for what still blocks a release. Kairos is an independent alternative to Paperless-ngx and includes none of its code. License: [LICENSE](LICENSE).
