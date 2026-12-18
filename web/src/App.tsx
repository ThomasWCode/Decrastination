import { useCallback, useEffect, useState, type MouseEvent, type ReactNode } from "react";
import { ASLEEP, SIGNED_OUT, api, endSession, sessionEnded } from "./api";
import { BackupPage } from "./Backup";
import { stopTelling } from "./BrowserPush";
import { ChatPage } from "./Chat";
import { FilesPage } from "./Files";
import { useLive } from "./live";
import { PhonePage } from "./Phone";
import { SettingsPageView } from "./Settings";
import { SetupPage } from "./Setup";
import { StatsPage } from "./Stats";
import { AsleepPage } from "./Switches";
import { ReviewsPage, WeekPage } from "./Week";
import { WorkPage } from "./Work";

/** Where you are, kept in the address so a reload and the back button work. */
function useLocation(): [URL, (to: string) => void] {
  const [url, setUrl] = useState(() => new URL(location.href));
  useEffect(() => {
    const moved = () => setUrl(new URL(location.href));
    addEventListener("popstate", moved);
    return () => removeEventListener("popstate", moved);
  }, []);
  const go = (to: string) => {
    history.pushState(null, "", to);
    setUrl(new URL(location.href));
  };
  return [url, go];
}

export type Go = (to: string) => void;

/** A link inside the site: the address changes, nothing reloads. */
export function Link({ to, go, current, date, className, children }: { to: string; go: Go; current?: boolean; date?: string; className?: string; children: ReactNode }) {
  const follow = (event: MouseEvent) => {
    if (event.metaKey || event.ctrlKey) return;
    event.preventDefault();
    go(to);
  };
  return (
    <a href={to} onClick={follow} aria-current={current ? "page" : undefined} data-date={date} className={className}>
      {children}
    </a>
  );
}

// In three groups, each first marked: what you do, how it's going, and the site's own, at the far end.
const PAGES = [
  { path: "/", name: "Chat" },
  { path: "/work", name: "Work" },
  { path: "/files", name: "Files" },
  { path: "/stats", name: "Stats", group: "group-start" },
  { path: "/week", name: "This week" },
  { path: "/reviews", name: "Reviews" },
  { path: "/settings", name: "Settings", group: "group-start last" },
  { path: "/backup", name: "Backup" },
  { path: "/setup", name: "Setup" },
  { path: "/phone", name: "Phone" },
];

/** What waits for you, wherever you are (W-9): his unread, by the bell and in the tab's title, but while you're [reading] them. */
function Bell({ go, reading, waiting }: { go: Go; reading: boolean; waiting: number }) {
  const [hidden, setHidden] = useState(document.hidden);
  useEffect(() => {
    const moved = () => setHidden(document.hidden);
    document.addEventListener("visibilitychange", moved);
    return () => document.removeEventListener("visibilitychange", moved);
  }, []);
  const unread = reading && !hidden ? 0 : waiting;
  useEffect(() => {
    document.title = unread > 0 ? `(${unread}) Decrastination` : "Decrastination";
  }, [unread]);
  return (
    <Link to="/" go={go}>
      <span className="bell" role="img" aria-label={unread > 0 ? `${unread} unread` : "Nothing unread"}>
        <svg viewBox="0 0 24 24" aria-hidden="true">
          <path d="M12 3a6 6 0 0 0-6 6v4l-2 3v1h16v-1l-2-3V9a6 6 0 0 0-6-6Zm-2 15a2 2 0 0 0 4 0" />
        </svg>
        {unread > 0 ? <span className="count">{unread}</span> : null}
      </span>
    </Link>
  );
}

/** The site's bar: its pages, Setup marked while it needs you (UI-18), the bell and signing out. */
function Bar({ url, go, signOut, stillIn }: { url: URL; go: Go; signOut: () => void; stillIn: boolean }) {
  const load = useCallback(() => api.notices(), []);
  const { value } = useLive(load);
  return (
    <header className="bar">
      <span className="name">Decrastination</span>
      <nav aria-label="Pages">
        {PAGES.map((page) => (
          <Link key={page.path} to={page.path} go={go} current={url.pathname === page.path} className={page.group}>
            {page.name}
            {page.path === "/setup" && value?.setup ? <span className="needs-you" role="img" aria-label="needs you" /> : null}
          </Link>
        ))}
      </nav>
      <Bell go={go} reading={url.pathname === "/"} waiting={value?.unread ?? 0} />
      {/* The storage near a free allowance's end (6.10.0): its line, to Settings. */}
      {value?.storage ? (
        <Link to="/settings" go={go} className="storage-notice">
          {value.storage}
        </Link>
      ) : null}
      {/* Claude's spend today looking wrong: its line, to Settings, where it can be switched off. */}
      {value?.spend ? (
        <Link to="/settings" go={go} className="storage-notice">
          {value.spend}
        </Link>
      ) : null}
      {stillIn ? (
        <span className="still-in" role="status">
          You're still signed in: that didn't reach the server.
        </span>
      ) : null}
      <button className="quiet" onClick={signOut}>
        Sign out
      </button>
    </header>
  );
}

export function App() {
  const [signedIn, setSignedIn] = useState<boolean | null>(null);
  const [stillIn, setStillIn] = useState(false);
  // The box asleep (Q211), heard from any refusal.
  const [asleep, setAsleep] = useState(false);
  const [url, go] = useLocation();
  useEffect(() => {
    let latest = 0;
    const check = () => {
      if (sessionEnded()) return;
      const request = ++latest;
      api.me().then(
        (me) => {
          if (request !== latest || sessionEnded()) return;
          if (me.signedIn) setSignedIn(true);
          else endSession();
        },
        () => {
          if (request === latest) setSignedIn((was) => was ?? false);
        },
      );
    };
    const ended = () => setSignedIn(false);
    const elsewhere = (event: StorageEvent) => {
      if (event.key === SIGNED_OUT) endSession(false);
    };
    const back = () => {
      if (!document.hidden) check();
    };
    const restored = (event: PageTransitionEvent) => {
      if (event.persisted) check();
    };
    window.addEventListener(SIGNED_OUT, ended);
    window.addEventListener("storage", elsewhere);
    document.addEventListener("visibilitychange", back);
    window.addEventListener("pageshow", restored);
    check();
    return () => {
      latest++;
      window.removeEventListener(SIGNED_OUT, ended);
      window.removeEventListener("storage", elsewhere);
      document.removeEventListener("visibilitychange", back);
      window.removeEventListener("pageshow", restored);
    };
  }, []);
  useEffect(() => {
    const heard = () => setAsleep(true);
    window.addEventListener(ASLEEP, heard);
    return () => window.removeEventListener(ASLEEP, heard);
  }, []);
  if (signedIn === null) return null;
  if (!signedIn) {
    return (
      <main className="signin">
        <h1>Decrastination</h1>
        <a className="button" href="/api/auth/github">
          Sign in with GitHub
        </a>
      </main>
    );
  }
  const signOut = () => {
    // Before it ends, as it takes the session to ask: whether or not that gets through, you're signed out.
    stopTelling(() => api.signOut())
      .then(() => endSession())
      .catch(() => setStillIn(true));
  };
  if (asleep) return <AsleepPage signOut={signOut} stillIn={stillIn} />;
  return (
    <div className="site">
      <Bar url={url} go={go} signOut={signOut} stillIn={stillIn} />
      {url.pathname === "/work" ? (
        <WorkPage url={url} go={go} />
      ) : url.pathname === "/files" ? (
        <FilesPage />
      ) : url.pathname === "/stats" ? (
        <StatsPage />
      ) : url.pathname === "/week" ? (
        <WeekPage />
      ) : url.pathname === "/reviews" ? (
        <ReviewsPage />
      ) : url.pathname === "/settings" ? (
        <SettingsPageView />
      ) : url.pathname === "/backup" ? (
        <BackupPage />
      ) : url.pathname === "/setup" ? (
        <SetupPage />
      ) : url.pathname === "/phone" ? (
        <PhonePage />
      ) : (
        <ChatPage go={go} />
      )}
    </div>
  );
}
