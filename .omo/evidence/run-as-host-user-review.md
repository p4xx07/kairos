# Run as host user (KAIROS_UID/KAIROS_GID) review

Problem seen on the owner's Synology: the media folder belonged to UID 1026 with mode 0700, while the API image ran as UID 10001, so MCP uploads failed with a generic "Upload service unavailable".

Change: the API-image services run as `KAIROS_UID:KAIROS_GID` (default `10001:10001`), `HOME=/tmp`, the beat schedule is in `/tmp`, the image group is GID 10001 (was system GID 999), `KAIROS_MODELS_PATH` allows a host folder for the embedder, and `archive.storage_check` (no Django import) stops the API, workers, and embedder at start-up when a folder they must write is not writable, naming the running user, the folder owner and mode, and the values to set. Image size, RAM, and CPU are unchanged.

Verification:

- `docker compose config` passes with defaults, with `KAIROS_UID=1026 KAIROS_GID=100` (all API-image services switch), and with the `semantic` profile.
- Built image: on a volume owned by 1026:100 mode 0700, the check fails as 10001 with "Set … KAIROS_UID=1026 KAIROS_GID=100" and passes as 1026:100.
- Beat as 1026:100 starts with `--schedule /tmp/celerybeat-schedule`; without it, it fails with `PermissionError: 'celerybeat-schedule'`.
- `archive/test_storage_check.py`: writable folder (nothing left behind), missing folder, unwritable folder message.

An independent read-only reviewer found no runtime writes under `/app`, `$HOME`, or the working directory, no chown/chmod or GID assumptions, and correct `sh -c … && exec` wrappers.

| Severity | Finding | Resolution |
| --- | --- | --- |
| HIGH | Embedder crash-loops with another UID: the models volume is owned by 10001 and had no host-folder option. | `KAIROS_MODELS_PATH`, storage check on `/models`, documented. |
| MEDIUM | Existing files keep the old owner after changing `KAIROS_UID`; the top-level check passes but deletion, retention, and moves fail later. | The deployment README says to `chown -R` existing folders when changing the user. |
| LOW | Maintenance worker did not check `/consume`. | Added. `/sources` is not checked because it may be read-only by design. |
| LOW | User guide named the models volume `kairos_models` (it is `ripiano_models`). | Fixed. |

Not verified here: a deployment on the owner's NAS.
