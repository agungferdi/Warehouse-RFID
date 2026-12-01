import { createClient, type PostgrestError } from "@supabase/supabase-js";

const url = import.meta.env.VITE_SUPABASE_URL as string | undefined;
const key = import.meta.env.VITE_SUPABASE_PUBLISHABLE_KEY as string | undefined;

if (!url || !key) {
  throw new Error("Set VITE_SUPABASE_URL and VITE_SUPABASE_PUBLISHABLE_KEY in .env.local");
}

// Reads go through RLS SELECT policies; every write or user lookup goes through a token-checked RPC.
export const supabase = createClient(url, key, {
  auth: { persistSession: false, autoRefreshToken: false },
});

/** The DB raises SQLSTATE 28000 with hint LOGIN_REQUIRED when a session token is missing or expired. */
export function isLoginRequired(error: PostgrestError | null): boolean {
  return error?.hint === "LOGIN_REQUIRED";
}
