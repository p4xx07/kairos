"""The production healthcheck must work with a narrow allowed-host setting."""

from unittest.mock import patch

import pytest

from archive.health_probe import probe


def test_health_probe_uses_public_hostname_for_local_request(monkeypatch):
    monkeypatch.setenv("RIPIANO_PUBLIC_ORIGIN", "https://ripiano.example.test")
    with patch("archive.health_probe.urlopen") as open_url:
        open_url.return_value.__enter__.return_value.status = 200
        probe("http://127.0.0.1:8000/healthz")

    request = open_url.call_args.args[0]
    assert request.full_url == "http://127.0.0.1:8000/healthz"
    assert request.get_header("Host") == "ripiano.example.test"
    assert open_url.call_args.kwargs["timeout"] == 3


def test_health_probe_rejects_non_ok_response(monkeypatch):
    monkeypatch.setenv("RIPIANO_PUBLIC_ORIGIN", "https://ripiano.example.test")
    with patch("archive.health_probe.urlopen") as open_url:
        open_url.return_value.__enter__.return_value.status = 503
        with pytest.raises(RuntimeError) as error:
            probe("http://127.0.0.1:8001/healthz")
    assert error.value.args == (503,)
