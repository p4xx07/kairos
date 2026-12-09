"""Italian pagoPA payment notices ("avviso di pagamento") read from their QR code.

The QR code on a printed notice (spec v2) holds ``PAGOPA|002|<notice code, 18 digits>|<creditor fiscal code,
11 digits>|<amount in euro cents>``. Parsing is tolerant of case and surrounding spaces, and an absent or zero
amount means "unknown"; anything else that does not match is not a pagoPA notice.
"""

import re
from dataclasses import dataclass

INVALID_PAYLOAD = "This is not a pagoPA payment notice QR code"
# The longest amount a notice can carry: 999,999,999.99 euro.
MAX_AMOUNT_DIGITS = 11
_DIGITS = re.compile(r"[0-9]+")


@dataclass(frozen=True)
class PaymentNotice:
    notice_code: str  # 18 digits; the first is the aux digit
    creditor_fiscal_code: str  # 11 digits
    amount_cents: int | None  # None when the code carries no amount


def parse(payload):
    """The notice in a QR text, or raise ValueError(INVALID_PAYLOAD)."""
    if not isinstance(payload, str) or len(payload) > 200:
        raise ValueError(INVALID_PAYLOAD)
    parts = [part.strip() for part in payload.strip().split("|")]
    if len(parts) == 4:
        parts.append("")  # a notice without an amount
    if len(parts) != 5 or parts[0].upper() != "PAGOPA" or parts[1] != "002":
        raise ValueError(INVALID_PAYLOAD)
    _, _, notice, creditor, amount = parts
    if not (_DIGITS.fullmatch(notice) and len(notice) == 18):
        raise ValueError(INVALID_PAYLOAD)
    if not (_DIGITS.fullmatch(creditor) and len(creditor) == 11):
        raise ValueError(INVALID_PAYLOAD)
    if amount and not (_DIGITS.fullmatch(amount) and len(amount) <= MAX_AMOUNT_DIGITS):
        raise ValueError(INVALID_PAYLOAD)
    cents = int(amount) if amount else 0
    return PaymentNotice(notice, creditor, cents or None)


def try_parse(payload):
    try:
        return parse(payload)
    except ValueError:
        return None


def group_notice_code(code):
    """18 digits grouped 4-4-4-4-2, as printed on notices."""
    return " ".join(code[index:index + 4] for index in range(0, len(code), 4))


def format_amount(cents):
    """English-style euro amount for stored notes: 8200 -> "€82.00", 123456 -> "€1,234.56"."""
    return f"€{cents // 100:,}.{cents % 100:02d}"


def follow_up_note(notices):
    """The follow-up note for one or more notices, at most 500 characters."""
    notices = list(notices)
    if len(notices) == 1:
        notice = notices[0]
        code = group_notice_code(notice.notice_code)
        if notice.amount_cents:
            # str.format, not an f-string: a stored note, not an API message for the translation catalog.
            return "Pay {} – pagoPA notice {}".format(format_amount(notice.amount_cents), code)
        return "Pay pagoPA notice {}".format(code)
    known = [notice.amount_cents for notice in notices if notice.amount_cents]
    total = f" ({format_amount(sum(known))} in total)" if len(known) == len(notices) else ""
    codes = ", ".join(group_notice_code(notice.notice_code) for notice in notices)
    return "Pay {} pagoPA notices{}: {}".format(len(notices), total, codes)[:500]
