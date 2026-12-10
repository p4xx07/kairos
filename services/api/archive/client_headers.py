"""Headers the web app, the Android app, and the web container send with a request (X-Kairos-…)."""

LEGACY_HEADER_PREFIX = "X-Ripiano-"  # legacy name: apps and web images from before the rename to Kairos still send these


def client_header(request, name, default=""):
    """The X-Kairos-<name> header, or the older header of the same name from an app installed before the rename."""
    value = request.headers.get("X-Kairos-" + name)
    return value if value is not None else request.headers.get(LEGACY_HEADER_PREFIX + name, default)
