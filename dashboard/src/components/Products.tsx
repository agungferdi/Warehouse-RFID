import { useMemo } from "react";
import type { Snapshot } from "../data";

type Row = { id: string; name: string; sku: string; available: number; out: number; missing: number; total: number };

export function Products({ snapshot }: { snapshot: Snapshot }) {
  const rows = useMemo(() => {
    const byProduct = new Map<string, Row>();
    for (const p of snapshot.products.values()) {
      byProduct.set(p.id, { id: p.id, name: p.product_name, sku: p.sku, available: 0, out: 0, missing: 0, total: 0 });
    }
    for (const item of snapshot.items) {
      const row = byProduct.get(item.product_id);
      if (!row || item.status === "void") continue;
      row.total += 1;
      if (item.status === "available") row.available += 1;
      else if (item.status === "checked_out") row.out += 1;
      else if (item.status === "missing") row.missing += 1;
    }
    return [...byProduct.values()].sort((a, b) => b.total - a.total || a.name.localeCompare(b.name));
  }, [snapshot]);

  return (
    <section className="panel" aria-labelledby="products-title">
      <h2 id="products-title" className="panel-title">
        Products
      </h2>
      {rows.length === 0 ? (
        <p className="empty">No products in the catalog yet.</p>
      ) : (
        <table className="products">
          <thead>
            <tr>
              <th scope="col">Product</th>
              <th scope="col" className="num">
                In stock
              </th>
              <th scope="col" className="num">
                Out
              </th>
              <th scope="col" className="num">
                Missing
              </th>
              <th scope="col" className="num">
                Total
              </th>
            </tr>
          </thead>
          <tbody>
            {rows.map((r) => (
              <tr key={r.id}>
                <th scope="row">
                  <span className="product-name">{r.name}</span>
                  <span className="product-sku">{r.sku}</span>
                </th>
                <td className={r.available ? "num" : "num zero"}>{r.available}</td>
                <td className={r.out ? "num" : "num zero"}>{r.out}</td>
                <td className={r.missing ? "num num-missing" : "num zero"}>{r.missing}</td>
                <td className="num num-total">{r.total}</td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
    </section>
  );
}
