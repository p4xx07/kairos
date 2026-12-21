import os

from celery import Celery
from celery.schedules import crontab
from celery.signals import worker_ready
from django.conf import settings

os.environ.setdefault("DJANGO_SETTINGS_MODULE", "kairos.settings")

app = Celery("kairos")
app.config_from_object("django.conf:settings", namespace="CELERY")
app.autodiscover_tasks()

app.conf.beat_schedule = {
    # Does nothing while semantic search is off; catches up after the embedding service was unreachable.
    "storage-sources": {
        "task": "archive.tasks.poll_storage_sources",
        "schedule": 60.0,
    },
    "semantic-index": {
        "task": "archive.tasks.semantic_index",
        "schedule": 900.0,
    },
    # Indexes documents that predate the stored search vector (after an upgrade); a quick no-op afterwards.
    "index-collections": {"task": "archive.tasks.index_collections", "schedule": 60.0},
    "index-search-text": {
        "task": "archive.tasks.index_search_text",
        "schedule": 300.0,
    },
    "reconcile-pending-documents": {
        "task": "archive.tasks.reconcile_pending_documents",
        "schedule": 60.0,
    },
    "reconcile-purge-jobs": {
        "task": "archive.tasks.reconcile_purge_jobs",
        "schedule": 300.0,
    },
    "purge-expired-trash": {
        "task": "archive.tasks.purge_expired_trash",
        "schedule": crontab(hour=3, minute=0),
    },
    "reconcile-browse-exports": {
        "task": "archive.tasks.reconcile_browse_exports",
        "schedule": 300.0,
    },
    "reconcile-backup-runs": {
        "task": "archive.tasks.reconcile_backup_runs",
        "schedule": 300.0,
    },
    "poll-mail-accounts": {
        "task": "archive.tasks.poll_mail_accounts",
        "schedule": settings.KAIROS_MAIL_POLL_MINUTES * 60.0,
    },
    "scheduled-workflows": {
        "task": "archive.tasks.run_scheduled_workflows",
        "schedule": crontab(hour=6, minute=15),
    },
    "expire-share-bundles": {
        "task": "archive.tasks.expire_share_bundles",
        "schedule": 3600.0,
    },
    "train-filing-models": {
        "task": "archive.tasks.train_filing_models",
        "schedule": crontab(hour=4, minute=30),
    },
    "scheduled-backup": {
        "task": "archive.tasks.backup_archive",
        "schedule": crontab(hour=settings.KAIROS_BACKUP_HOUR, minute=settings.KAIROS_BACKUP_MINUTE),
    },
}


@worker_ready.connect
def _remove_leftover_work_folders(**_kwargs):
    """A worker that was killed left its temporary files behind; remove them as soon as a worker is back."""
    import logging

    try:
        from archive.tasks import remove_stale_work_dirs

        remove_stale_work_dirs()
    except Exception:  # noqa: BLE001 - never stop a worker from starting; the scheduler cleans up every minute too
        logging.getLogger(__name__).warning("Could not remove leftover work folders at start", exc_info=True)


@worker_ready.connect
def _start_worker_heartbeat(sender=None, **_kwargs):
    """Report every 30 s that this worker is alive, so the owner learns when no OCR worker is running (round 11, M1)."""
    import logging

    try:
        from archive.processing_status import WorkerBeat

        queues = [queue.name for queue in sender.task_consumer.queues]
        WorkerBeat(queues, getattr(sender, "hostname", "") or "").start()
    except Exception:  # noqa: BLE001 - a missing heartbeat only means a warning in the Overview
        logging.getLogger(__name__).warning("Could not start the worker heartbeat", exc_info=True)
