"""Legacy name: the project package before the rename to Kairos.

A stack file written before the rename still starts ``ripiano.wsgi:application`` and
``celery -A ripiano``. These modules only re-export the ``kairos`` objects, so such a
stack keeps working with a new image. This is not a Django app and defines no tasks.
"""

from kairos.celery import app as celery_app  # legacy name

from . import celery  # noqa: F401 - lets ``celery -A ripiano`` find ripiano.celery.app

__all__ = ("celery_app",)
