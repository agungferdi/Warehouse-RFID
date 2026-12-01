import { isLoginRequired, supabase } from "./supabase";

export type ItemStatus = "available" | "checked_out" | "missing" | "pending" | "void";

export type Product = {
  id: string;
  sku: string;
  product_name: string;
  part_number: string;
};

export type Item = {
  epc: string;
  product_id: string;
  serial_number: number;
  status: ItemStatus;
  location: string | null;
  updated_at: string;
};

export type Activity = {
  id: number;
  epc: string;
  activity_type: "register" | "stock_in" | "stock_out" | "stock_opname" | "move" | "void";
  location: string | null;
  user_id: string;
  /** One Send/Register tap on the handheld = one batch. Null only for very old rows. */
  batch_id: string | null;
  activity_time: string;
};

export type Person = { id: string; username: string; full_name: string; role: string };

export type Snapshot = {
  products: Map<string, Product>;
  items: Item[];
  activities: Activity[];
  people: Map<string, Person>;
  loadedAt: Date;
};

export class LoginRequiredError extends Error {}

export async function loadSnapshot(token: string): Promise<Snapshot> {
  const [products, items, activities, people] = await Promise.all([
    supabase.from("products").select("id, sku, product_name, part_number"),
    supabase.from("items").select("epc, product_id, serial_number, status, location, updated_at"),
    supabase
      .from("activities")
      .select("id, epc, activity_type, location, user_id, batch_id, activity_time")
      .order("activity_time", { ascending: false })
      // Rows are per tag; the feed groups them into sessions, so fetch enough for many sessions.
      .limit(2000),
    supabase.rpc("app_user_directory", { p_token: token }),
  ]);

  if (isLoginRequired(people.error)) throw new LoginRequiredError(people.error!.message);
  for (const r of [products, items, activities, people]) {
    if (r.error) throw new Error(r.error.message);
  }

  return {
    products: new Map((products.data as Product[]).map((p) => [p.id, p])),
    items: items.data as Item[],
    activities: activities.data as Activity[],
    people: new Map((people.data as Person[]).map((p) => [p.id, p])),
    loadedAt: new Date(),
  };
}

/** Display order everywhere: what's usable first, then what needs attention, then the rest. */
export const STATUS_ORDER: ItemStatus[] = ["available", "checked_out", "missing", "pending", "void"];

export const STATUS_LABEL: Record<ItemStatus, string> = {
  available: "In stock",
  checked_out: "Checked out",
  missing: "Missing",
  pending: "Awaiting label",
  void: "Voided",
};

export const NO_LOCATION = "No location";
