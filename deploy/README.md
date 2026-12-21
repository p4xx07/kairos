# Server deployment with pre-built images

`docker-compose.yaml` is a pull-only stack for a server that runs Docker Compose and the published images. It serves the PWA, API, and MCP on one web port. PostgreSQL, Valkey, OCR worker, private LibreOffice converter, maintenance worker, scheduler, and MCP have no published port. The OCR worker handles new documents and retries; the maintenance worker handles rule rechecks and backups, so a long archive scan does not hold new uploads. Put an HTTPS reverse proxy in front of the web port, then install the PWA from that HTTPS origin. An [optional gateway example](gateway/README.md) provides a separate sign-in layer for external access.

The images are built and published to GHCR by `.github/workflows/verify-and-publish.yml` after a `v*` release tag passes the automated jobs. No release images are published by the draft PR. Each successful version-tag release also updates `kairos-api:latest` and `kairos-web:latest` for installations with an external automatic image updater. Branch pushes only verify; Docker Compose itself does not poll for updates. The updater must watch those tags and replace the API, MCP, OCR and maintenance workers, scheduler, and web services together; pinned digests and older version tags stay pinned. The workflow summary prints image digest references. Set `KAIROS_API_IMAGE` and `KAIROS_WEB_IMAGE` in the stack's environment to those full `ghcr.io/...@sha256:...` values. A digest pins exactly what the server runs. If the packages are private, log the server in to GHCR (`docker login ghcr.io`) or give your Compose tool read access; public packages can be pulled anonymously.

Required environment variables:

The checked-in [environment example](env.example) collects the values in one place. Set its variables wherever your Compose tool reads them (for example an `.env` file next to the Compose file) with your own secrets, paths, and published image digests; the file's image tags are placeholders and cannot deploy the current draft PR.

| Variable | Example | Purpose |
| --- | --- | --- |
| `KAIROS_API_IMAGE` | `ghcr.io/p4xx07/kairos-api@sha256:...` | API, OCR worker, maintenance worker, scheduler, MCP image |
| `KAIROS_WEB_IMAGE` | `ghcr.io/p4xx07/kairos-web@sha256:...` | PWA and reverse proxy image |
| `KAIROS_SECRET_KEY` | long random value | Django signing key |
| `KAIROS_SETUP_KEY` | long random value | First-owner setup key |
| `KAIROS_DB_PASSWORD` | long random value | PostgreSQL password |
| `KAIROS_PUBLIC_ORIGIN` | `https://kairos.example.com` | Exact browser/MCP origin and sticker QR links |
| `KAIROS_ALLOWED_HOSTS` | `kairos.example.com` | Hostname accepted by API and MCP |
| `KAIROS_MEDIA_PATH` | `/srv/kairos/media` | Immutable originals and derived PDFs |
| `KAIROS_DB_PATH` | `/srv/kairos/postgres` | PostgreSQL state |
| `KAIROS_BACKUP_PATH` | `/srv/kairos/backups` | Snapshot output for your backup tool |

Set `KAIROS_DEBUG=0`. `KAIROS_PORT` defaults to 8080 and is the **host** port connected to your reverse proxy. Create the three host folders before deployment. The API, workers, and MCP server run as `KAIROS_UID:KAIROS_GID` (default `10001:10001`); set both to the owner of the host folders, for example `KAIROS_UID=1026` and `KAIROS_GID=100` for a Synology user (`id <user>` on the NAS shows them). Before starting, the API and workers check that they can write their folders and otherwise stop with a message naming the running user, the folder owner, and the values to set. Docker named volumes are created for UID 10001, so with another `KAIROS_UID` use host folders (`KAIROS_MODELS_PATH` too if you run the `semantic` profile). When you change `KAIROS_UID` on an existing installation, give the new user the files already there, for example `chown -R 1026:100` on the media, backup, consume, and models folders: the start-up check only tests the top of each folder, and older files would otherwise fail later on deletion, retention, or source moves. The OCR worker needs media write access, and the maintenance worker needs media and backup write access for snapshots and permanent deletion. The PostgreSQL image must be able to write its own database folder. Test those permissions on the server before adding personal documents.

The API and MCP container healthchecks connect through loopback while sending the public origin's hostname as the `Host` header. Keep `KAIROS_ALLOWED_HOSTS` limited to the intended hostname; local probe addresses do not need to be added to it.

### A server set up before the rename to Kairos

The product was renamed from Ripiano to Kairos. A running server keeps working, and nothing has to change at once: <!-- legacy name -->

- **Settings:** the stack and the server read each `KAIROS_*` variable first and fall back to the older `RIPIANO_*` name, so an existing stack environment keeps working. Rename the variables when convenient. <!-- legacy name -->
- **Images:** releases after the rename are published as `ghcr.io/p4xx07/kairos-api` and `ghcr.io/p4xx07/kairos-web`. Update this Compose file together with the image references: the new images start `kairos.wsgi` and `celery -A kairos`.
- **Data:** this Compose file keeps the project name, the volume names, and the database name and user from before the rename (`ripiano`), so an existing stack finds its data. Do not rename them. <!-- legacy name -->
- **Credentials:** personal API tokens (`rip_…`), phones signed in through the browser (`ripd_…`), and agent tokens (`rpa_…`) created before the rename keep working; new ones start with `kai_`, `kaid_`, and `kaia_`. <!-- legacy name -->
- **Phones:** the Android test app from before the rename still signs in to an updated server. The Kairos test app is a separate app; its **Sign in with the browser** needs a server updated to Kairos.
- **Address:** keep the address the server already answers on. Printed sticker and location QR codes, bookmarks, and phones encode the old host (for example `ripiano.<domain>`); if you move to a new address, keep the old one answering or redirecting to it, and update `KAIROS_PUBLIC_ORIGIN` and `KAIROS_ALLOWED_HOSTS` together. The gateway in [gateway/](gateway/README.md) keeps the `ripiano` subdomain unless its `.env` sets `KAIROS_SUBDOMAIN`. <!-- legacy name -->
- **During the upgrade:** sign-in throttle counters start again from zero, and a phone's browser sign-in that is in progress while the server restarts must be started again.
- **Pulling the new images:** the `kairos-api` and `kairos-web` packages on ghcr.io may start private. Make them public, or log the server in to ghcr.io (`docker login ghcr.io`), before pulling.

`KAIROS_BACKUP_HOUR`, `KAIROS_BACKUP_MINUTE`, and `KAIROS_BACKUP_RETENTION` are optional. The schedule is in Europe/Rome. Point your backup tool at `<KAIROS_BACKUP_PATH>/complete`; Kairos needs no credentials for an external backup destination. See [backup and restore](../docs/BACKUP_RESTORE.md) before an upgrade.

The converter is the pinned Gotenberg LibreOffice image on a private Compose network. The OCR worker sends `.docx`, `.xlsx`, and `.pptx` files to it; no public port or cloud API is involved. Leave the `converter` service and worker network/URL settings in place when customizing the stack. The API accepts up to 25 MiB by default, and Gotenberg's 27 MB request-body cap leaves room for the multipart envelope. The converter may need extra server memory for large Office files; test representative files before relying on it for personal archives.

The **Build browse copy** action in Backups creates an owner-scoped, on-demand folder at `<KAIROS_BACKUP_PATH>/browse/owners/<owner-id>/complete/<run-id>`. It contains year folders, tag folders, readable titles, original files, available searchable PDFs, OCR text, metadata JSON, and a checksum manifest. Tag paths use hard links to the files in the year view when supported, so they usually do not multiply storage inside the same volume. This is a disposable navigation copy, not a restorable backup or a writable source of truth; edit documents in Kairos and rebuild the copy afterward. Kairos keeps the newest two completed browse copies by default. `KAIROS_BROWSE_RETENTION` changes that count. A rebuild temporarily needs enough free space for the old and new copies. The separate `<KAIROS_BACKUP_PATH>/complete` folder remains the destination for your backup tool.

Telegram and S3 inputs are set up in the app under **Sources** (see [Sources in the user guide](../docs/USER_GUIDE.md#sources-external-storage)); they need no Compose profile or environment variable. A Telegram source must be added deliberately, because Telegram handles forwarded files before Kairos receives them.

`KAIROS_CONSUME_PATH` mounts the consume folder at `/consume` (read-only in the API, read-write in the maintenance worker): files dropped there are imported for the archive owner and removed, with no setup in the app. `KAIROS_SOURCES_PATH` mounts one host folder at `/sources` (read-only in the API for Preview, read-write in the maintenance worker). The archive owner then adds **Folder on the server** sources in the app for its subfolders. Create the folder and give `KAIROS_UID` read access (and write access if sources move or delete imported files) before deploying. The former `watch` profile and its variables are gone.

MCP uploads retain the read-only MCP media mount: chunks go to the API service over the private network with the restricted agent credential. Non-Compose MCP deployments may set `KAIROS_INTERNAL_API_ORIGIN` to their private API origin. The agent operations update includes migration `0077`; API startup must apply migrations before other application services start.
