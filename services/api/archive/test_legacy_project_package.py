"""A stack file from before the rename (``ripiano.wsgi``, ``celery -A ripiano``) works with a new image."""

import importlib

from celery.app.utils import find_app

import kairos.celery
import kairos.wsgi


def test_legacy_wsgi_is_the_kairos_application():
    legacy = importlib.import_module("ripiano.wsgi")  # legacy name
    assert legacy.application is kairos.wsgi.application


def test_legacy_celery_is_the_kairos_app():
    legacy = importlib.import_module("ripiano.celery")  # legacy name
    assert legacy.app is kairos.celery.app
    assert find_app("ripiano") is kairos.celery.app  # what ``celery -A ripiano`` resolves


def test_legacy_settings_match_kairos_settings():
    legacy = importlib.import_module("ripiano.settings")  # legacy name
    current = importlib.import_module("kairos.settings")
    assert legacy.INSTALLED_APPS == current.INSTALLED_APPS
    assert "ripiano" not in current.INSTALLED_APPS
    assert legacy.ROOT_URLCONF == current.ROOT_URLCONF
