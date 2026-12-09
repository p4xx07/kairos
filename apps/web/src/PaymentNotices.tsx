import { useEffect, useState } from "react";
import { Check, Copy, Receipt } from "lucide-react";
import { formatDate, request, type Document, type PaymentNotice } from "./api";
import { locale, useMessages } from "./i18n";
import { Button } from "./ui";
import messages from "./locales/PaymentNotices";

/** 18 digits grouped 4-4-4-4-2, as printed on the paper notice. */
export function groupNoticeCode(code: string) {
  return code.replace(/(\d{4})(?=\d)/g, "$1 ");
}

export function formatAmount(cents: number) {
  return new Intl.NumberFormat(locale(), { style: "currency", currency: "EUR" }).format(cents / 100);
}

/** The pagoPA notices read from a document's QR code: details to copy, and Mark paid. Nothing when there are none. */
export default function PaymentNotices({ document, onChanged }: { document: Document; onChanged: (updated: Document) => void }) {
  const m = useMessages(messages);
  const [notices, setNotices] = useState<PaymentNotice[] | null>(document.payment_notices ?? null);
  const [busy, setBusy] = useState("");
  const [status, setStatus] = useState("");
  const [error, setError] = useState("");

  useEffect(() => {
    if (document.payment_notices) {
      setNotices(document.payment_notices);
      return;
    }
    // A document opened from a list has no notices yet: the detail answer carries them.
    let active = true;
    request<Document>(`/api/documents/${document.id}`)
      .then((detail) => { if (active) setNotices(detail.payment_notices ?? []); })
      .catch(() => { if (active) setNotices([]); });
    return () => { active = false; };
  }, [document.id, document.payment_notices]);

  if (!notices?.length) return null;
  const canEdit = (document.access ?? "owner") !== "view";

  async function copy(label: string, value: string) {
    setError("");
    try {
      await navigator.clipboard.writeText(value);
      setStatus(m.copied(label));
    } catch {
      setError(m.copyUnavailable);
    }
  }

  async function setPaid(notice: PaymentNotice, paid: boolean) {
    setBusy(notice.id);
    setError("");
    try {
      const updated = await request<Document>(`/api/documents/${document.id}/payment-notices/${notice.id}/paid`, {
        method: paid ? "POST" : "DELETE",
      });
      setNotices(updated.payment_notices ?? []);
      setStatus(paid ? m.markedPaid : m.markedUnpaid);
      onChanged(updated);
    } catch (cause) {
      setError(cause instanceof Error ? cause.message : m.saveError);
    } finally {
      setBusy("");
    }
  }

  function row(label: string, shown: string, raw: string | null) {
    return <div className="payment-notice-row">
      <dt>{label}</dt>
      <dd>
        <span className="payment-notice-value">{shown}</span>
        {raw !== null && <button type="button" className="payment-notice-copy" aria-label={m.copy(label)} title={m.copy(label)} onClick={() => void copy(label, raw)}>
          <Copy size={16} aria-hidden="true" />
        </button>}
      </dd>
    </div>;
  }

  return (
    <section className="detail-notes payment-notices" aria-labelledby={`payment-notices-${document.id}`}>
      <h3 id={`payment-notices-${document.id}`}><Receipt size={17} aria-hidden="true" /> {notices.length === 1 ? m.heading : m.headingMany(notices.length)}</h3>
      <p>{m.intro}</p>
      {error && <div className="inline-error" role="alert">{error}</div>}
      <p className="visually-hidden" role="status">{status}</p>
      {notices.map((notice) => {
        const code = groupNoticeCode(notice.notice_code);
        // The amount is copied the way banking apps accept it: digits with a decimal point.
        const amount = notice.amount_cents ? (notice.amount_cents / 100).toFixed(2) : null;
        return <div className={`payment-notice${notice.paid_at ? " payment-notice-paid" : ""}`} key={notice.id}>
          <dl>
            {row(m.amount, notice.amount_cents ? formatAmount(notice.amount_cents) : m.amountUnknown, amount)}
            {row(m.noticeCode, code, notice.notice_code)}
            {row(m.creditor, notice.creditor_fiscal_code, notice.creditor_fiscal_code)}
          </dl>
          {notice.paid_at ? <p className="payment-notice-status">
            <Check size={16} aria-hidden="true" /> {m.paidOn(formatDate(notice.paid_at))}
            {canEdit && <> · <button type="button" className="text-action" aria-label={m.undoLabel(code)} aria-disabled={busy === notice.id || undefined}
              onClick={() => { if (!busy) void setPaid(notice, false); }}>{m.undo}</button></>}
          </p> : canEdit && <Button type="button" variant="secondary" pending={busy === notice.id} aria-label={m.markPaidLabel(code)}
            onClick={() => void setPaid(notice, true)}><Check size={16} aria-hidden="true" /> {m.markPaid}</Button>}
        </div>;
      })}
    </section>
  );
}
