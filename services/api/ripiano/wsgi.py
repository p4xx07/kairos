"""Legacy name: ``ripiano.wsgi:application`` serves the Kairos WSGI application."""

from kairos.wsgi import application  # legacy name

__all__ = ("application",)
