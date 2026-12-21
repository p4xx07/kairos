import { useEffect, useState } from "react";
import { Car, ChevronRight, CalendarClock, HeartPulse, House, Receipt, Zap } from "lucide-react";
import { formatDate, request } from "./api";
import { locale, useLanguage } from "./i18n";

const icons = { bills: Zap, payments: Receipt, home: House, auto: Car, health: HeartPulse, deadlines: CalendarClock };
type Group = keyof typeof icons;
type Result = {
  counts: Record<Group, number>; selected: Group; offset: number; page_size: number; remaining: number; today: string;
  items: { id: string; title: string; date: string | null; due: string | null; cents: number | null; usage: Record<string, string> }[];
  months: { month: string; cents: number }[];
};

export default function AutomaticCollections({ open }: { open: (id: string) => void }) {
  const it = useLanguage() === "it";
  const names = it
    ? { bills: "Bollette", payments: "Pagamenti", home: "Casa", auto: "Auto", health: "Salute", deadlines: "Scadenze" }
    : { bills: "Bills", payments: "Payments", home: "Home", auto: "Vehicles", health: "Health", deadlines: "Deadlines" };
  const [group, setGroup] = useState<Group>("bills");
  const [offset, setOffset] = useState(0);
  const [refresh, setRefresh] = useState(0);
  const [result, setResult] = useState<Result | null>(null);
  const [failed, setFailed] = useState(false);
  const money = new Intl.NumberFormat(locale(), { style: "currency", currency: "EUR" });
  const month = new Intl.DateTimeFormat(locale(), { month: "short", year: "2-digit" });
  useEffect(() => {
    let active = true;
    let timer: number | undefined;
    let inFlight = false;
    function load() {
      if (inFlight) return;
      window.clearTimeout(timer);
      inFlight = true;
      request<Result>("/api/overview?collection=" + group + "&offset=" + offset).then(data => {
        if (!active) return;
        if (!data.counts) { setFailed(true); return; }
        setResult(data);
        setFailed(false);
        if (data.remaining) timer = window.setTimeout(load, 30000);
      }).catch(() => { if (active) setFailed(true); }).finally(() => { inFlight = false; });
    }
    load();
    window.addEventListener("focus", load);
    return () => { active = false; window.clearTimeout(timer); window.removeEventListener("focus", load); };
  }, [group, offset, refresh]);
  const data = result?.selected === group ? result : null;
  const max = Math.max(1, ...(data?.months.map(m => m.cents) ?? []));
  return <section className="overview-card automatic" aria-labelledby="automatic-heading">
    <div className="automatic-head">
      <h2 id="automatic-heading">{it ? "Raccolte automatiche" : "Automatic collections"}</h2>
      <button className="text-action" onClick={() => setRefresh(n => n + 1)}>{it ? "Aggiorna raccolte" : "Refresh collections"}</button>
    </div>
    <div className="automatic-tabs">
      {(Object.keys(icons) as Group[]).map(key => {
        const Icon = icons[key];
        return <button key={key} aria-pressed={group === key} onClick={() => { setGroup(key); setOffset(0); }}>
          <Icon size={18} aria-hidden="true"/>{names[key]}<strong>{result?.counts[key] ?? "…"}</strong>
        </button>;
      })}
    </div>
    {failed ? <p role="alert">{it ? "Impossibile aggiornare le raccolte. Riprova." : "Could not load collections. Try again."}</p>
      : !data ? <p role="status">{it ? "Caricamento…" : "Loading…"}</p> : <>
      {data.remaining > 0 && <p role="status">{it ? "Documenti ancora da classificare" : "Documents still being classified"} · {data.remaining}</p>}
      {group === "bills" && data.months.length > 0 && <>
        <h3>{it ? "Totali per mese del documento" : "Totals by document month"}</h3>
        <div className="automatic-chart">{data.months.map(row => <div key={row.month}>
          <strong>{money.format(row.cents / 100)}</strong>
          <div><i style={{height: (100 * row.cents / max) + "%"}} /></div>
          <span>{month.format(new Date(row.month + "-01T12:00:00"))}</span>
        </div>)}</div>
        <small>{it ? "Solo bollette con data e importo riconosciuti. Copie identiche contate una volta." : "Only dated bills with a recognized total. Identical files count once."}</small>
      </>}
      <h3>{names[group]} · {data.counts[group]}</h3>
      {!data.items.length ? <p>{it ? "Nessun documento riconosciuto qui. Carica i documenti nell’Archivio, senza creare regole." : "No matches yet. Upload documents to the Library, no rules needed."}</p>
        : <small>{it ? "Dati letti automaticamente. Apri il documento per verificarli prima di pagare." : "Automatically extracted details. Check the original before paying."}</small>}
      {data.items.map(doc => <button key={doc.id} className="automatic-row" onClick={() => open(doc.id)}>
        <span><strong>{doc.title}</strong>{doc.date && <small>{formatDate(doc.date)}</small>}</span>
        <span>{doc.cents !== null && <strong>{money.format(doc.cents / 100)}</strong>}
          {Object.entries(doc.usage).map(([unit, value]) => <small key={unit}>{Number(value).toLocaleString(locale())} {unit}</small>)}
          {doc.due && <small className={doc.due < data.today ? "automatic-past" : ""}>
            {doc.due < data.today ? (it ? "Scaduto" : "Past due") : (it ? "Scadenza" : "Due")} · {formatDate(doc.due)}
          </small>}
        </span><ChevronRight size={16} aria-hidden="true"/>
      </button>)}
      {data.counts[group] > data.page_size && <div className="automatic-head">
        <button className="text-action" disabled={!data.offset} onClick={() => setOffset(data.offset - data.page_size)}>{it ? "Indietro" : "Previous"}</button>
        <span>{data.offset + 1}–{data.offset + data.items.length} / {data.counts[group]}</span>
        <button className="text-action" disabled={data.offset + data.items.length >= data.counts[group]} onClick={() => setOffset(data.offset + data.page_size)}>{it ? "Avanti" : "Next"}</button>
      </div>}
    </>}
  </section>;
}
