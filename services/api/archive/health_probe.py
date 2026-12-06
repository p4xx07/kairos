"""Probe a local service using the configured public Host header."""

import os
import sys
from urllib.parse import urlparse
from urllib.request import Request, urlopen


def probe(url: str) -> None:
    host = urlparse(os.environ["RIPIANO_PUBLIC_ORIGIN"]).hostname
    if not host:
        raise ValueError
    request = Request(url, headers={"Host": host})
    with urlopen(request, timeout=3) as response:
        if response.status != 200:
            raise RuntimeError(response.status)


if __name__ == "__main__":
    probe(sys.argv[1])
