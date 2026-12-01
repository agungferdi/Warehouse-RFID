import { useCallback, useEffect, useRef, useState } from "react";
import { clearSession, loadSession, logOut, type Session } from "./auth";
import { loadSnapshot, LoginRequiredError, type Snapshot } from "./data";
import { Login } from "./components/Login";
import { Floor } from "./components/Floor";
import { Products } from "./components/Products";
import { ActivityFeed } from "./components/ActivityFeed";

const REFRESH_MS = 30_000;
const clock = new Intl.DateTimeFormat("en-GB", { hour: "2-digit", minute: "2-digit" });

export default function App() {
  const [session, setSession] = useState<Session | null>(loadSession);
  const [notice, setNotice] = useState<string | null>(null);

  if (!session) {
    return (
      <Login
        notice={notice}
        onLoggedIn={(s) => {
          setNotice(null);
          setSession(s);
        }}
      />
    );
  }

  return (
    <Dashboard
      session={session}
      onSessionEnded={(message) => {
        clearSession();
        setNotice(message);
        setSession(null);
      }}
      onLogOut={async () => {
        await logOut(session);
        setSession(null);
      }}
    />
  );
}

function Dashboard({
  session,
  onSessionEnded,
  onLogOut,
}: {
  session: Session;
  onSessionEnded: (message: string) => void;
  onLogOut: () => void;
}) {
  const [snapshot, setSnapshot] = useState<Snapshot | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [refreshing, setRefreshing] = useState(false);
  // The "tags being read" entrance plays once, on the first load — not on every refresh.
  const firstLoad = useRef(true);
  const [animate, setAnimate] = useState(false);
  // Kept in a ref so a new callback identity from the parent doesn't restart the refresh timer.
  const sessionEnded = useRef(onSessionEnded);
  sessionEnded.current = onSessionEnded;

  const refresh = useCallback(async () => {
    setRefreshing(true);
    try {
      const next = await loadSnapshot(session.token);
      setAnimate(firstLoad.current);
      firstLoad.current = false;
      setSnapshot(next);
      setError(null);
    } catch (err) {
      if (err instanceof LoginRequiredError) {
        sessionEnded.current("Your session ended. Log in again to keep watching the floor.");
        return;
      }
      setError(err instanceof Error ? err.message : "Unknown error");
    } finally {
      setRefreshing(false);
    }
  }, [session.token]);

  useEffect(() => {
    refresh();
    const id = window.setInterval(refresh, REFRESH_MS);
    return () => window.clearInterval(id);
  }, [refresh]);

  return (
    <div className="app">
      <header className="topbar">
        <div className="brand">
          <span className="brand-mark" aria-hidden />
          RFID Warehouse
        </div>
        <div className="topbar-right">
          <span className="updated" aria-live="polite">
            {snapshot ? `Updated ${clock.format(snapshot.loadedAt)}` : "Loading…"}
          </span>
          <button className="btn" onClick={refresh} disabled={refreshing}>
            {refreshing ? "Refreshing…" : "Refresh"}
          </button>
          <span className="who" title={`Logged in as ${session.user.username}`}>
            {session.user.fullName}
          </span>
          <button className="btn btn-quiet" onClick={onLogOut}>
            Log out
          </button>
        </div>
      </header>

      <main className="content">
        {error && (
          <div className="banner" role="alert">
            Couldn't load warehouse data: {error}
            <button className="btn" onClick={refresh}>
              Try again
            </button>
          </div>
        )}

        {snapshot ? (
          <>
            <Floor snapshot={snapshot} animate={animate} />
            <div className="columns">
              <Products snapshot={snapshot} />
              <ActivityFeed snapshot={snapshot} />
            </div>
          </>
        ) : (
          !error && <p className="loading">Reading the warehouse…</p>
        )}
      </main>
    </div>
  );
}
