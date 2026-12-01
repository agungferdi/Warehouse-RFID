import { useMemo, useState } from "react";
import { NO_LOCATION, STATUS_LABEL, STATUS_ORDER, type Item, type ItemStatus, type Snapshot } from "../data";

type Bay = { name: string; items: Item[]; counts: Record<ItemStatus, number> };

function emptyCounts(): Record<ItemStatus, number> {
  return { available: 0, checked_out: 0, missing: 0, pending: 0, void: 0 };
}

function breakdown(counts: Record<ItemStatus, number>): string {
  const parts = STATUS_ORDER.filter((s) => counts[s] > 0).map((s) => `${counts[s]} ${STATUS_LABEL[s].toLowerCase()}`);
  return parts.join(", ");
}

const fmtTime = new Intl.DateTimeFormat("en-GB", { day: "numeric", month: "short", hour: "2-digit", minute: "2-digit" });

export function Floor({ snapshot, animate }: { snapshot: Snapshot; animate: boolean }) {
  const { items, products } = snapshot;
  const [inspected, setInspected] = useState<Item | null>(null);

  const { bays, totals } = useMemo(() => {
    const byLocation = new Map<string, Bay>();
    const totals = emptyCounts();
    for (const item of items) {
      const name = item.location?.trim() || NO_LOCATION;
      let bay = byLocation.get(name);
      if (!bay) byLocation.set(name, (bay = { name, items: [], counts: emptyCounts() }));
      bay.items.push(item);
      bay.counts[item.status] += 1;
      totals[item.status] += 1;
    }
    const sku = (i: Item) => products.get(i.product_id)?.sku ?? "";
    for (const bay of byLocation.values()) {
      bay.items.sort(
        (a, b) =>
          STATUS_ORDER.indexOf(a.status) - STATUS_ORDER.indexOf(b.status) ||
          sku(a).localeCompare(sku(b)) ||
          a.serial_number - b.serial_number,
      );
    }
    const bays = [...byLocation.values()].sort((a, b) => {
      if (a.name === NO_LOCATION) return 1;
      if (b.name === NO_LOCATION) return -1;
      return b.items.length - a.items.length || a.name.localeCompare(b.name);
    });
    return { bays, totals };
  }, [items, products]);

  const placed = bays.filter((b) => b.name !== NO_LOCATION).length;
  const unplaced = bays.find((b) => b.name === NO_LOCATION)?.items.length ?? 0;
  let dotIndex = 0;

  return (
    <section className="floor" aria-labelledby="floor-title">
      <header className="floor-head">
        <div>
          <h1 id="floor-title">Warehouse floor</h1>
          <p className="lede">
            Every dot is one tagged item. {items.length} {items.length === 1 ? "item" : "items"} across {placed}{" "}
            {placed === 1 ? "location" : "locations"}.
          </p>
        </div>
        {(totals.missing > 0 || unplaced > 0) && (
          <ul className="attention" aria-label="Needs attention">
            {totals.missing > 0 && (
              <li>
                <span className="swatch swatch-missing" aria-hidden />
                {totals.missing} {totals.missing === 1 ? "item is" : "items are"} marked missing
              </li>
            )}
            {unplaced > 0 && (
              <li>
                <span className="swatch swatch-unplaced" aria-hidden />
                {unplaced} {unplaced === 1 ? "item has" : "items have"} no location yet
              </li>
            )}
          </ul>
        )}
      </header>

      {items.length === 0 ? (
        <p className="empty">No tagged items yet. Register tags with the handheld and they'll appear here.</p>
      ) : (
        <div className="bays">
          {bays.map((bay) => (
            <article key={bay.name} className={bay.name === NO_LOCATION ? "bay bay-unplaced" : "bay"}>
              <div className="bay-head">
                <h2>{bay.name}</h2>
                <span className="bay-count">{bay.items.length}</span>
              </div>
              <p className="bay-breakdown">{breakdown(bay.counts)}</p>
              <ul className="dots">
                {bay.items.map((item) => {
                  const product = products.get(item.product_id);
                  const i = dotIndex++;
                  return (
                    <li key={item.epc}>
                    <button
                      type="button"
                      className={`dot dot-${item.status}${animate ? " dot-read" : ""}${
                        inspected?.epc === item.epc ? " dot-active" : ""
                      }`}
                      style={animate ? { animationDelay: `${Math.min(i * 22, 900)}ms` } : undefined}
                      aria-label={`${product?.product_name ?? "Unknown product"}, serial ${item.serial_number}, ${
                        STATUS_LABEL[item.status]
                      }`}
                      onMouseEnter={() => setInspected(item)}
                      onFocus={() => setInspected(item)}
                      onClick={() => setInspected(item)}
                    />
                    </li>
                  );
                })}
              </ul>
            </article>
          ))}
        </div>
      )}

      <div className="inspector" aria-live="polite">
        {inspected ? (
          <Inspected item={inspected} snapshot={snapshot} />
        ) : (
          <span className="inspector-hint">Point at a dot to see which item it is.</span>
        )}
      </div>

      <StatusBar totals={totals} total={items.length} />
    </section>
  );
}

function Inspected({ item, snapshot }: { item: Item; snapshot: Snapshot }) {
  const product = snapshot.products.get(item.product_id);
  return (
    <dl className="inspected">
      <div className="inspected-main">
        <dt className="visually-hidden">Product</dt>
        <dd className="inspected-name">{product?.product_name ?? "Unknown product"}</dd>
        <dd className="inspected-sub">
          {product?.sku} serial {item.serial_number}
        </dd>
      </div>
      <div>
        <dt>Status</dt>
        <dd>
          <span className={`swatch swatch-${item.status}`} aria-hidden />
          {STATUS_LABEL[item.status]}
        </dd>
      </div>
      <div>
        <dt>Location</dt>
        <dd>{item.location ?? "Not set"}</dd>
      </div>
      <div>
        <dt>Tag</dt>
        <dd className="epc">{item.epc}</dd>
      </div>
      <div>
        <dt>Last change</dt>
        <dd>{fmtTime.format(new Date(item.updated_at))}</dd>
      </div>
    </dl>
  );
}

function StatusBar({ totals, total }: { totals: Record<ItemStatus, number>; total: number }) {
  const shown = STATUS_ORDER.filter((s) => totals[s] > 0 || s === "available" || s === "checked_out" || s === "missing");
  return (
    <div className="status">
      {total > 0 && (
        <div className="status-bar" aria-hidden>
          {STATUS_ORDER.filter((s) => totals[s] > 0).map((s) => (
            <span key={s} className={`status-seg swatch-${s}`} style={{ flexGrow: totals[s] }} />
          ))}
        </div>
      )}
      <ul className="status-legend">
        {shown.map((s) => (
          <li key={s}>
            <span className={`swatch swatch-${s}`} aria-hidden />
            <span className="status-count">{totals[s]}</span> {STATUS_LABEL[s].toLowerCase()}
          </li>
        ))}
      </ul>
    </div>
  );
}
