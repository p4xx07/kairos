"""Legacy name: ``celery -A ripiano`` gets the one Kairos Celery app (tasks are discovered once, there)."""

from kairos.celery import app  # legacy name

__all__ = ("app",)
