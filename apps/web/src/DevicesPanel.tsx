import { useCallback, useEffect, useState } from "react";
import { formatDate, formatDateTime, request } from "./api";
import { Button } from "./ui";
import { useMessages } from "./i18n";
import messages from "./locales/DevicesPanel";

type Device = { id: string; name: string; prefix: string; created_at: string; expires_at: string; last_used_at: string | null; current: boolean };

/** Phones signed in through "Sign in with the browser" (D16), with Sign out for each. */
export default function DevicesPanel() {
  const m = useMessages(messages);
  const [devices, setDevices] = useState<Device[]>([]);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");

  const load = useCallback(async () => {
    try {
      setDevices((await request<{ devices: Device[] }>("/api/account/devices")).devices);
    } catch (cause) {
      setError(cause instanceof Error ? cause.message : m.loadError);
    }
  }, [m]);
  useEffect(() => { void load(); }, [load]);

  async function revoke(device: Device) {
    setBusy(true);
    setError("");
    try {
      await request(`/api/account/devices/${device.id}`, { method: "DELETE" });
      await load();
    } catch (cause) {
      setError(cause instanceof Error ? cause.message : m.revokeError);
    } finally {
      setBusy(false);
    }
  }

  return (
    <section className="tokens-panel" aria-labelledby="devices-heading">
      <div className="section-heading agent-activity-heading">
        <div>
          <h2 id="devices-heading">{m.heading}</h2>
          <p>{m.intro}</p>
          <p>{m.lost}</p>
        </div>
      </div>
      {error && <div className="inline-error" role="alert">{error}</div>}
      {devices.length === 0 ? <p className="agent-empty-activity">{m.none}</p> : (
        <div className="agent-list">
          {devices.map((device) => (
            <article className="agent-card mail-card" key={device.id}>
              <div className="agent-card-body">
                <strong>{device.name}</strong>
                <span>{m.signedIn(formatDate(device.created_at))} · {device.last_used_at ? m.lastUsed(formatDateTime(device.last_used_at)) : m.neverUsed} · {m.expires(formatDate(device.expires_at))}</span>
              </div>
              <div className="mail-actions">
                <Button type="button" variant="secondary" pending={busy} aria-label={m.revokeLabel(device.name)} onClick={() => void revoke(device)}>{m.revoke}</Button>
              </div>
            </article>
          ))}
        </div>
      )}
    </section>
  );
}
