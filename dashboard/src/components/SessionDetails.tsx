import { useEffect, useMemo, useRef } from "react";
import { STATUS_LABEL, type Activity, type Snapshot } from "../data";

/** One handheld session: every tag sent in one Register / Send tap. */
export type Session = {
  key: string;
  type: Activity["activity_type"];
  userId: string;
  location: string | null;
  time: Date;
  epcs: string[];
};

const TITLE_VERB: Record<Activity["activity_type"], string> = {
  register: "Registered",
  stock_opname: "Counted",
  move: "Moved",
  stock_out: "Checked out",
  stock_in: "Checked in",
  void: "Voided",
};

const PREPOSITION: Record<Activity["activity_type"], string> = {
  register: "in",
  stock_opname: "in",
  move: "to",
  stock_out: "at",
  stock_in: "at",
  void: "at",
};

const whenFmt = new Intl.DateTimeFormat("en-GB", {
  weekday: "short",
  day: "numeric",
  month: "short",
  hour: "2-digit",
  minute: "2-digit",
});

export function SessionDetails({
  session,
  snapshot,
  onClose,
}: {
  session: Session;
  snapshot: Snapshot;
  onClose: () => void;
}) {
  const ref = useRef<HTMLDialogElement>(null);
  // The parent passes a fresh onClose each render (and re-renders on every 30s refresh); keep the
  // latest in a ref so the open/close wiring below runs once instead of re-opening the dialog.
  const onCloseRef = useRef(onClose);
  onCloseRef.current = onClose;

  useEffect(() => {
    const dialog = ref.current;
    if (!dialog) return;
    if (!dialog.open) dialog.showModal();
    // Escape fires "close"; route it (and the Close button) through onClose.
    const handle = () => onCloseRef.current();
    dialog.addEventListener("close", handle);
    return () => dialog.removeEventListener("close", handle);
  }, []);

  const { rows, byProduct } = useMemo(() => {
    const itemByEpc = new Map(snapshot.items.map((i) => [i.epc, i]));
    const rows = session.epcs.map((epc) => {
      const item = itemByEpc.get(epc);
      const product = item ? snapshot.products.get(item.product_id) : undefined;
      return {
        epc,
        name: product?.product_name ?? "Unknown product",
        sku: product?.sku ?? "",
        serial: item?.serial_number,
        status: item?.status,
        location: item?.location ?? null,
      };
    });
    rows.sort((a, b) => a.name.localeCompare(b.name) || (a.serial ?? 0) - (b.serial ?? 0));
    const byProduct = new Map<string, number>();
    for (const r of rows) byProduct.set(r.name, (byProduct.get(r.name) ?? 0) + 1);
    return { rows, byProduct };
  }, [session, snapshot]);

  const n = session.epcs.length;
  const who = snapshot.people.get(session.userId)?.full_name ?? "Someone";
  const where = session.location ? ` ${PREPOSITION[session.type]} ${session.location}` : "";
  const intro =
    session.type === "stock_opname"
      ? `${who} found these ${n === 1 ? "item" : `${n} items`} during the count.`
      : session.type === "register"
        ? `${who} tagged ${n === 1 ? "this item" : `these ${n} items`} on the handheld.`
        : `Recorded by ${who}.`;

  return (
    <dialog
      ref={ref}
      className="details"
      aria-labelledby="details-title"
      // A click on the backdrop lands on the <dialog> element itself.
      onClick={(e) => {
        if (e.target === ref.current) ref.current?.close();
      }}
    >
      <div className="details-inner">
        <header className="details-head">
          <div>
            <h2 id="details-title">
              {TITLE_VERB[session.type]} {n} {n === 1 ? "item" : "items"}
              {where}
            </h2>
            <p className="details-sub">
              {intro} {whenFmt.format(session.time)}.
            </p>
          </div>
          <button className="btn" onClick={() => ref.current?.close()} autoFocus>
            Close
          </button>
        </header>

        <ul className="details-products">
          {[...byProduct.entries()].map(([name, count]) => (
            <li key={name}>
              <span className="details-count">{count}</span> {name}
            </li>
          ))}
        </ul>

        <div className="details-table-wrap">
          <table className="details-table">
            <thead>
              <tr>
                <th scope="col">Product</th>
                <th scope="col" className="num">
                  Serial
                </th>
                <th scope="col">Now</th>
                <th scope="col" className="details-col-tag">
                  Tag
                </th>
              </tr>
            </thead>
            <tbody>
              {rows.map((r) => (
                <tr key={r.epc}>
                  <th scope="row">
                    <span className="product-name">{r.name}</span>
                    <span className="product-sku">{r.sku}</span>
                    <span className="product-sku epc details-epc-inline">{r.epc}</span>
                  </th>
                  <td className="num">{r.serial ?? "–"}</td>
                  <td>
                    {r.status ? (
                      <span className="details-status">
                        <span className={`swatch swatch-${r.status}`} aria-hidden />
                        {STATUS_LABEL[r.status]}
                        {r.location ? `, ${r.location}` : ""}
                      </span>
                    ) : (
                      "No longer registered"
                    )}
                  </td>
                  <td className="epc details-col-tag">{r.epc}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </div>
    </dialog>
  );
}
