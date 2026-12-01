import { supabase } from "./supabase";

export type User = {
  id: string;
  username: string;
  fullName: string;
  role: "admin" | "operator" | "viewer" | string;
};

export type Session = { token: string; user: User };

const STORAGE_KEY = "rfid-dashboard-session";

export function loadSession(): Session | null {
  try {
    const raw = localStorage.getItem(STORAGE_KEY);
    return raw ? (JSON.parse(raw) as Session) : null;
  } catch {
    return null;
  }
}

function saveSession(session: Session | null) {
  try {
    if (session) localStorage.setItem(STORAGE_KEY, JSON.stringify(session));
    else localStorage.removeItem(STORAGE_KEY);
  } catch {
    // Storage blocked (private window): the session simply lasts for this tab.
  }
}

export async function logIn(username: string, password: string): Promise<Session> {
  const { data, error } = await supabase.rpc("app_login", {
    p_username: username,
    p_password: password,
    p_device: "Web dashboard",
  });
  if (error) throw new Error(error.message);
  const session = data as Session;
  saveSession(session);
  return session;
}

export async function logOut(session: Session) {
  saveSession(null);
  // Best effort: the local session is gone either way.
  await supabase.rpc("app_logout", { p_token: session.token });
}

export function clearSession() {
  saveSession(null);
}
