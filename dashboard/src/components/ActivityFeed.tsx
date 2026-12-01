import { useMemo, useState } from "react";
import type { Activity, Snapshot } from "../data";
import { SessionDetails, type Session } from "./SessionDetails";

const INITIAL_ROWS = 12;

const VERB: Record<Activity["activity_type"], string> = {
  register: "registered",
  stock_opname: "counted",
  move: "moved",
  stock_out: "checked out",
  stock_in: "checked in",
  void: "voided",
};

const PREPOSITION: Record<Activity["activity_type"], string> = {
  register: "in",
  stock_opname: "in",
  move: "to",
  stock_out: "at",
  stock_in: "at",
  void: "at",
};

const timeFmt = new Intl.DateTimeFormat("en-GB", { hour: "2-digit", minute: "2-digit" });
const dayFmt = new Intl.DateTimeFormat("en-GB", { weekday: "short", day: "numeric", month: "short" });

function dayLabel(d: Date): string {
  const today = new Date();
  const startOf = (x: Date) => new Date(x.getFullYear(), x.getMonth(), x.getDate()).getTime();
  const diff = Math.round((startOf(today) - startOf(d)) / 86_400_000);
  if (diff === 0) return "Today";
  if (diff === 1) return "Yesterday";
  return dayFmt.format(d);
}

/**
 * One handheld Send/Register tap writes one activity row per tag, all sharing a batch_id.
 * The feed shows one line per batch ("registered 12 items in Gudang A"), not one per tag.
 */
function groupIntoSessions(snapshot: Snapshot): Session[] {
  const sessions = new Map<string, Session>();
  for (const a of snapshot.activities) {
    const key = a.batch_id ?? `single-${a.id}`;
    let s = sessions.get(key);
    if (!s) {
      // Activities arrive newest first, so the first row seen carries the session's time.
      sessions.set(key, (s = { key, type: a.activity_type, userId: a.user_id, location: a.location, time: new Date(a.activity_time), epcs: [] }));
    }
    if (!s.epcs.includes(a.epc)) s.epcs.push(a.epc);
  }
  return [...sessions.values()];
}

/** "Laptop Dell Latitude 5440 ×8, Handheld Chainway C72 ×4 and 2 more" */
function productSummary(session: Session, snapshot: Snapshot): string {
  const itemByEpc = new Map(snapshot.items.map((i) => [i.epc, i]));
  const counts = new Map<string, number>();
  for (const epc of session.epcs) {
    const item = itemByEpc.get(epc);
    const name = (item && snapshot.products.get(item.product_id)?.product_name) || "Unknown product";
    counts.set(name, (counts.get(name) ?? 0) + 1);
  }
  const parts = [...counts.entries()].sort((a, b) => b[1] - a[1]).map(([name, n]) => `${name} ×${n}`);
  return parts.length > 2 ? `${parts.slice(0, 2).join(", ")} and ${parts.length - 2} more` : parts.join(", ");
}

export function ActivityFeed({ snapshot }: { snapshot: Snapshot }) {
  const [expanded, setExpanded] = useState(false);
  const [open, setOpen] = useState<Session | null>(null);

  const sessions = useMemo(() => groupIntoSessions(snapshot), [snapshot]);
  const hidden = expanded ? 0 : Math.max(0, sessions.length - INITIAL_ROWS);

  const days = useMemo(() => {
    const groups: { label: string; rows: Session[] }[] = [];
    for (const s of expanded ? sessions : sessions.slice(0, INITIAL_ROWS)) {
      const label = dayLabel(s.time);
      let group = groups[groups.length - 1];
      if (!group || group.label !== label) groups.push((group = { label, rows: [] }));
      group.rows.push(s);
    }
    return groups;
  }, [sessions, expanded]);

  return (
    <section className="panel" aria-labelledby="activity-title">
      <h2 id="activity-title" className="panel-title">
        Recent activity
      </h2>
      {days.length === 0 ? (
        <p className="empty">Nothing recorded yet. Scans from the handheld show up here.</p>
      ) : (
        days.map((day) => (
          <div key={day.label} className="day">
            <h3 className="day-label">{day.label}</h3>
            <ol className="feed">
              {day.rows.map((s) => {
                const n = s.epcs.length;
                const who = snapshot.people.get(s.userId)?.full_name ?? "Someone";
                const where = s.location ? ` ${PREPOSITION[s.type]} ${s.location}` : "";
                return (
                  <li key={s.key}>
                    <time>{timeFmt.format(s.time)}</time>
                    <div className="feed-body">
                      <p>
                        <strong>{who}</strong> {VERB[s.type]} {n} {n === 1 ? "item" : "items"}
                        {where}
                      </p>
                      <p className="feed-products">{productSummary(s, snapshot)}</p>
                    </div>
                    <button
                      className="btn btn-small"
                      onClick={() => setOpen(s)}
                      aria-label={`Details: ${who} ${VERB[s.type]} ${n} items${where}`}
                    >
                      Details
                    </button>
                  </li>
                );
              })}
            </ol>
          </div>
        ))
      )}
      {hidden > 0 && (
        <button className="btn feed-more" onClick={() => setExpanded(true)}>
          Show {hidden} older {hidden === 1 ? "session" : "sessions"}
        </button>
      )}

      {open && <SessionDetails session={open} snapshot={snapshot} onClose={() => setOpen(null)} />}
    </section>
  );
}
