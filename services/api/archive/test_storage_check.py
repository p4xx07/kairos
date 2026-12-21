"""The start-up storage check explains a container user that cannot write a mounted folder."""

import os

import pytest

from archive.storage_check import main, problem


def test_writable_folder_passes_and_leaves_nothing(tmp_path):
    assert problem(tmp_path) is None
    assert list(tmp_path.iterdir()) == []
    assert main([str(tmp_path)]) == 0


def test_missing_folder_is_reported(tmp_path, capsys):
    missing = tmp_path / "absent"
    assert main([str(missing)]) == 1
    assert f"{missing}: cannot be reached as UID {os.getuid()}" in capsys.readouterr().err


@pytest.mark.skipif(os.getuid() == 0, reason="root bypasses folder permissions")
def test_unwritable_folder_names_user_owner_and_fix(tmp_path, capsys):
    locked = tmp_path / "media"
    locked.mkdir()
    locked.chmod(0o500)
    try:
        assert main([str(tmp_path), str(locked)]) == 1
    finally:
        locked.chmod(0o700)
    error = capsys.readouterr().err
    assert error.count("Storage check failed") == 1
    assert f"Kairos runs as UID {os.getuid()}, GID {os.getgid()} but cannot write here" in error
    assert "mode 0500" in error
    assert f"KAIROS_UID={os.getuid()} KAIROS_GID={os.getgid()}" in error
