from pathlib import Path
from urllib.parse import urlparse

from archive.env import env

BASE_DIR = Path(__file__).resolve().parent.parent
SECRET_KEY = env("SECRET_KEY", "development-only-change-me")
KAIROS_SETUP_KEY = env("SETUP_KEY", "")
DEBUG = env("DEBUG") == "1"
ALLOWED_HOSTS = [host.strip() for host in env("ALLOWED_HOSTS", "localhost,127.0.0.1,testserver").split(",") if host.strip()]
PUBLIC_ORIGIN = env("PUBLIC_ORIGIN", "http://localhost:8000")
parsed_origin = urlparse(PUBLIC_ORIGIN)
CSRF_TRUSTED_ORIGINS = [PUBLIC_ORIGIN]

if not DEBUG:
    if SECRET_KEY == "development-only-change-me" or len(SECRET_KEY) < 32:
        raise RuntimeError("Set a strong KAIROS_SECRET_KEY before production startup")
    if parsed_origin.scheme != "https":
        raise RuntimeError("KAIROS_PUBLIC_ORIGIN must use HTTPS in production")
    if len(KAIROS_SETUP_KEY) < 24:
        raise RuntimeError("Set a KAIROS_SETUP_KEY of at least 24 characters before production startup")

INSTALLED_APPS = [
    "django.contrib.admin",
    "django.contrib.auth",
    "django.contrib.contenttypes",
    "django.contrib.sessions",
    "django.contrib.messages",
    "django.contrib.staticfiles",
    "django.contrib.postgres",
    "rest_framework",
    "archive",
]
MIDDLEWARE = [
    "django.middleware.security.SecurityMiddleware",
    "archive.cache_headers.PrivateApiCacheMiddleware",
    "archive.api_language.ApiLanguageMiddleware",
    "archive.cache_headers.ApiNotFoundMiddleware",
    "archive.cache_headers.ApiErrorMiddleware",
    "django.contrib.sessions.middleware.SessionMiddleware",
    "django.middleware.common.CommonMiddleware",
    "django.middleware.csrf.CsrfViewMiddleware",
    "django.contrib.auth.middleware.AuthenticationMiddleware",
    "archive.api_tokens.ApiTokenMiddleware",
    "archive.idempotency.IdempotencyMiddleware",
    "django.contrib.messages.middleware.MessageMiddleware",
    "django.middleware.clickjacking.XFrameOptionsMiddleware",
]
ROOT_URLCONF = "kairos.urls"
TEMPLATES = [{
    "BACKEND": "django.template.backends.django.DjangoTemplates",
    "DIRS": [BASE_DIR / "templates"],
    "APP_DIRS": True,
    "OPTIONS": {"context_processors": [
        "django.template.context_processors.debug",
        "django.template.context_processors.request",
        "django.contrib.auth.context_processors.auth",
        "django.contrib.messages.context_processors.messages",
    ]},
}]
WSGI_APPLICATION = "kairos.wsgi.application"

if env("DB_HOST"):
    DATABASES = {"default": {
        "ENGINE": "django.db.backends.postgresql",
        "NAME": env("DB_NAME", "kairos"),
        "USER": env("DB_USER", "kairos"),
        "PASSWORD": env("DB_PASSWORD", ""),
        "HOST": env("DB_HOST"),
        "PORT": env("DB_PORT", "5432"),
    }}
else:
    DATABASES = {"default": {"ENGINE": "django.db.backends.sqlite3", "NAME": BASE_DIR / "db.sqlite3"}}

AUTH_PASSWORD_VALIDATORS = [
    {"NAME": "django.contrib.auth.password_validation.UserAttributeSimilarityValidator"},
    {"NAME": "django.contrib.auth.password_validation.MinimumLengthValidator", "OPTIONS": {"min_length": 12}},
    {"NAME": "django.contrib.auth.password_validation.CommonPasswordValidator"},
    {"NAME": "django.contrib.auth.password_validation.NumericPasswordValidator"},
    {"NAME": "archive.password_rules.ContainsUsernameValidator"},
    {"NAME": "archive.password_rules.GuessablePatternValidator"},
]
REST_FRAMEWORK = {"DEFAULT_AUTHENTICATION_CLASSES": ["rest_framework.authentication.SessionAuthentication"]}

LANGUAGE_CODE = "en-us"
TIME_ZONE = "Europe/Rome"
USE_I18N = True
USE_TZ = True
STATIC_URL = "static/"
STATIC_ROOT = BASE_DIR / "staticfiles"
MEDIA_ROOT = Path(env("MEDIA_ROOT", BASE_DIR / "data"))
KAIROS_CONVERTER_URL = env("CONVERTER_URL", "")
DEFAULT_AUTO_FIELD = "django.db.models.BigAutoField"

SESSION_COOKIE_HTTPONLY = True
SESSION_COOKIE_SAMESITE = "Lax"
CSRF_COOKIE_SAMESITE = "Lax"
SESSION_COOKIE_SECURE = not DEBUG
CSRF_COOKIE_SECURE = not DEBUG
SECURE_PROXY_SSL_HEADER = ("HTTP_X_FORWARDED_PROTO", "https")
SECURE_CONTENT_TYPE_NOSNIFF = True
X_FRAME_OPTIONS = "DENY"
# A refused CSRF check answers in JSON (and in the person's language), like every other API error.
CSRF_FAILURE_VIEW = "archive.security_views.csrf_failure"

CELERY_BROKER_URL = env("BROKER_URL", "redis://localhost:6379/0")
# Shared cache (sign-in throttling) in the same Valkey as the queue when the stack provides it.
if env("BROKER_URL"):
    CACHES = {"default": {"BACKEND": "django.core.cache.backends.redis.RedisCache",
                          "LOCATION": env("BROKER_URL").rsplit("/", 1)[0] + "/1", "KEY_PREFIX": "kairos",
                          # Fail fast when Valkey is down: sign-in throttling then fails open (archive/throttle.py).
                          "OPTIONS": {"socket_connect_timeout": 2, "socket_timeout": 2}}}
CELERY_TASK_ACKS_LATE = True
CELERY_WORKER_PREFETCH_MULTIPLIER = 1
CELERY_TASK_TIME_LIMIT = 3600
CELERY_TIMEZONE = "Europe/Rome"
CELERY_TASK_DEFAULT_QUEUE = "celery"
CELERY_TASK_ROUTES = {
    "archive.tasks.reclassify_owner": {"queue": "maintenance"},
    # Stall detection and the cleanup after a stopped run must not wait behind the text recognition they watch.
    "archive.tasks.index_collections": {"queue": "maintenance"},
    "archive.tasks.reconcile_pending_documents": {"queue": "maintenance"},
    "archive.tasks.train_filing_model": {"queue": "maintenance"},
    "archive.tasks.train_filing_models": {"queue": "maintenance"},
    "archive.tasks.reclassify_filing_candidates": {"queue": "maintenance"},
    "archive.tasks.reclassify_tag_candidates": {"queue": "maintenance"},
    "archive.tasks.backup_archive": {"queue": "maintenance"},
    "archive.tasks.build_browse_export": {"queue": "maintenance"},
    "archive.tasks.reconcile_browse_exports": {"queue": "maintenance"},
    # Was missing: every 5 minutes it landed in the OCR queue, waiting behind scans or piling up while the OCR worker
    # was stopped (round 11 fix check).
    "archive.tasks.reconcile_backup_runs": {"queue": "maintenance"},
    "archive.tasks.purge_document": {"queue": "maintenance"},
    "archive.tasks.reconcile_purge_jobs": {"queue": "maintenance"},
    "archive.tasks.purge_expired_trash": {"queue": "maintenance"},
    "archive.tasks.poll_mail_accounts": {"queue": "maintenance"},
    "archive.tasks.send_workflow_notifications": {"queue": "maintenance"},
    "archive.tasks.send_document_email": {"queue": "maintenance"},
    "archive.tasks.build_share_bundle": {"queue": "maintenance"},
    "archive.tasks.expire_share_bundles": {"queue": "maintenance"},
    "archive.tasks.run_scheduled_workflows": {"queue": "maintenance"},
    "archive.tasks.poll_mail_account": {"queue": "maintenance"},
    "archive.tasks.semantic_index": {"queue": "maintenance"},
    "archive.tasks.index_search_text": {"queue": "maintenance"},
    "archive.tasks.poll_storage_source": {"queue": "maintenance"},
    "archive.tasks.poll_storage_sources": {"queue": "maintenance"},
}

KAIROS_BACKUP_ROOT = Path(env("BACKUP_ROOT", "/backup"))
KAIROS_BROWSE_RETENTION = max(1, int(env("BROWSE_RETENTION", "2")))
KAIROS_BACKUP_HOUR = int(env("BACKUP_HOUR", "2"))
KAIROS_BACKUP_MINUTE = int(env("BACKUP_MINUTE", "0"))
KAIROS_BACKUP_RETENTION = max(1, int(env("BACKUP_RETENTION", "7")))
if not 0 <= KAIROS_BACKUP_HOUR <= 23 or not 0 <= KAIROS_BACKUP_MINUTE <= 59:
    raise RuntimeError("Backup hour and minute must be valid local times")

KAIROS_MAX_UPLOAD_BYTES = int(env("MAX_UPLOAD_BYTES", str(25 * 1024 * 1024)))
KAIROS_INTERNAL_API_ORIGIN = env("INTERNAL_API_ORIGIN", "http://api:8000").rstrip("/")
# Optional Fernet key for stored mailbox secrets; otherwise derived from KAIROS_SECRET_KEY.
KAIROS_MAIL_KEY = env("MAIL_KEY", "")
KAIROS_MAIL_OAUTH = {
    "gmail": (env("GMAIL_OAUTH_CLIENT_ID", ""), env("GMAIL_OAUTH_CLIENT_SECRET", "")),
    "outlook": (env("OUTLOOK_OAUTH_CLIENT_ID", ""), env("OUTLOOK_OAUTH_CLIENT_SECRET", "")),
}
KAIROS_MAIL_POLL_MINUTES = max(1, int(env("MAIL_POLL_MINUTES", "5")))
# Paper workflows: separator sheets split scans, ASN labels number documents, TAG: codes add tags.
KAIROS_BARCODES = env("BARCODES", "1") == "1"
# Read a document date from its text during processing; DMY (default), MDY, or YMD decides ambiguous numeric dates.
KAIROS_DATE_DETECTION = env("DATE_DETECTION", "1") == "1"
KAIROS_DATE_ORDER = env("DATE_ORDER", "DMY").strip().upper()
if KAIROS_DATE_ORDER not in {"DMY", "MDY", "YMD"}:
    KAIROS_DATE_ORDER = "DMY"
KAIROS_BARCODE_SEPARATOR = env("BARCODE_SEPARATOR", "PATCHT")
KAIROS_BARCODE_ASN_PREFIX = env("BARCODE_ASN_PREFIX", "ASN")
KAIROS_BARCODE_TAG_PREFIX = env("BARCODE_TAG_PREFIX", "TAG:")
KAIROS_BARCODE_MAX_PAGES = max(1, int(env("BARCODE_MAX_PAGES", "100")))
KAIROS_BARCODE_DPI = max(72, int(env("BARCODE_DPI", "200")))
# Optional outgoing mail for workflow emails.
EMAIL_HOST = env("SMTP_HOST", "")
EMAIL_PORT = int(env("SMTP_PORT", "587"))
EMAIL_HOST_USER = env("SMTP_USER", "")
EMAIL_HOST_PASSWORD = env("SMTP_PASSWORD", "")
EMAIL_USE_TLS = env("SMTP_SECURITY", "starttls") == "starttls"
EMAIL_USE_SSL = env("SMTP_SECURITY", "starttls") == "ssl"
EMAIL_TIMEOUT = 20
DEFAULT_FROM_EMAIL = env("SMTP_FROM", "kairos@localhost")
# Webhooks to LAN services (e.g. home automation) must be allowed explicitly.
KAIROS_WEBHOOK_ALLOW_PRIVATE = env("WEBHOOK_ALLOW_PRIVATE", "0") == "1"
# Optional NAS embedder service for semantic search (Compose profile "semantic"); unused while the feature is off.
KAIROS_EMBEDDER_URL = env("EMBEDDER_URL", "http://embedder:8002")
# NAS folder mounted for folder sources (Sources -> Folder on the NAS); subfolders are chosen in the app.
KAIROS_SOURCES_ROOT = env("SOURCES_ROOT", "/sources")
# Drop-in consume folder: files placed here are imported for the archive owner and then removed.
KAIROS_CONSUME_ROOT = env("CONSUME_ROOT", "/consume")
# Emailing documents from the app is off unless the operator turns it on (SMTP alone is not enough).
KAIROS_DOCUMENT_EMAIL = env("DOCUMENT_EMAIL", "0") == "1"
KAIROS_EMAIL_ATTACH_MAX_BYTES = int(env("EMAIL_ATTACH_MAX_BYTES", str(10 * 1024 * 1024)))
KAIROS_OCR_LANGUAGES = env("OCR_LANGUAGES", "eng+ita")
