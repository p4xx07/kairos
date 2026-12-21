"""Server settings from the environment: KAIROS_<NAME>, or the older name an existing server may still set.

Kept free of Django imports so settings.py and the container health probe can both use it.
"""
import os

LEGACY_PREFIX = "RIPIANO_"  # legacy name: settings from before the rename to Kairos keep working


def env(name, default=None):
    """KAIROS_<name> when it is set, otherwise the same name with LEGACY_PREFIX, otherwise ``default``."""
    for key in ("KAIROS_" + name, LEGACY_PREFIX + name):
        value = os.environ.get(key)
        if value is not None:
            return value
    return default
