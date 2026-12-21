"""Start-up check: the container user can write the mounted storage folders.

Runs before the API and workers start (no Django import, so it adds no noticeable start-up time).
A mismatch between the container user and the owner of a NAS folder otherwise shows up much later
as a generic failure on the first upload or OCR job.
"""

import os
import sys
import tempfile


def problem(path):
    """Return a readable explanation when `path` is not writable by this process, else None."""
    who = f"UID {os.getuid()}, GID {os.getgid()}"
    try:
        info = os.stat(path)
    except OSError as error:
        return f"{path}: cannot be reached as {who} ({error.strerror})."
    owner = f"owner UID {info.st_uid}, GID {info.st_gid}, mode {info.st_mode & 0o7777:04o}"
    try:
        with tempfile.NamedTemporaryFile(dir=path, prefix=".kairos-write-check-"):
            pass
    except OSError as error:
        return (
            f"{path}: Kairos runs as {who} but cannot write here ({owner}; {error.strerror}). "
            f"Set KAIROS_UID and KAIROS_GID in the stack to the folder owner "
            f"(here KAIROS_UID={info.st_uid} KAIROS_GID={info.st_gid}), "
            f"or give {who} read and write access to the host folder."
        )
    return None


def main(paths):
    problems = [message for message in map(problem, paths) if message]
    for message in problems:
        print(f"Storage check failed: {message}", file=sys.stderr)
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
