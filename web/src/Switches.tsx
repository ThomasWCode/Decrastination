import { useEffect, useState } from "react";
import { ASLEEP, api } from "./api";
import type { SwitchesChange, SwitchesView } from "./types";

// The switches' words, the phone's (engine's ui/SwitchesPage.kt holds the same).
const WORDS = {
  claude: "Claude",
  claudeNote: "Off, nothing is sent to Claude, and your PC is given no jobs: the rules do what they can.",
  box: "The box awake",
  boxNote:
    "Asleep, the box does nothing and answers only here, to be woken: what you change waits on the phone till then. Claude's off while it sleeps, whatever its switch says.",
  r2: "Copies to R2",
  r2Note:
    "Off, Litestream stops within three minutes. Till it's on again, what changes is copied off the box only by the nightly file to B2, and not at all while the box sleeps.",
  allOff: "Switch everything off",
  running: "Asking Claude now",
  finishing: "Let finish: once they're done, nothing more is sent.",
  askTitle: "Claude's busy",
  askText:
    "Cut off, nothing more of it is sent. A call already sent comes back, as it's paid for, and the PC's job stops at its next minute's check, to run again once Claude's on. Let finish, it goes on to its end, and nothing new starts.",
  cut: "Cut it off",
  finish: "Let it finish",
  keep: "Don't switch",
  unreached: "The box can't be reached: the switches are its own.",
};

const ALL_OFF: SwitchesChange = { claude: false, asleep: true, r2: false };

/**
 * Claude, the box and R2, each on or off, or all off at once (D-189, Q210), at the server, which holds them. One that stops Claude
 * while something's asking it asks first: cut it off, or let it finish. [woken], once the box is woken from here.
 */
export function Switches({ woken }: { woken?: () => void }) {
  const [view, setView] = useState<SwitchesView | null>(null);
  const [problem, setProblem] = useState<string | null>(null);
  const [asking, setAsking] = useState<{ change: SwitchesChange; running: string[] } | null>(null);
  const [busy, setBusy] = useState(false);
  useEffect(() => {
    api.switches().then(setView, () => setProblem(WORDS.unreached));
  }, []);
  const change = (wanted: SwitchesChange) => {
    setBusy(true);
    api
      .switch(wanted)
      .then(
        (now) => {
          setView(now);
          setProblem(null);
          if (now.ask) setAsking({ change: wanted, running: now.running.map((one) => one.words) });
          else if (wanted.asleep === false && !now.asleep) woken?.();
          // Put to sleep from here, the site's its switches alone at once, as the rest is refused now.
          else if (wanted.asleep === true && now.asleep) window.dispatchEvent(new Event(ASLEEP));
        },
        () => setProblem(WORDS.unreached),
      )
      .finally(() => setBusy(false));
  };
  if (!view) return <p className="note">{problem ?? "Reading them from the box…"}</p>;
  const row = (label: string, on: boolean, note: string, set: (on: boolean) => void) => (
    <>
      <label className="switch">
        <input type="checkbox" disabled={busy} checked={on} onChange={(event) => set(event.target.checked)} />
        {label}
      </label>
      <p className="note">{note}</p>
    </>
  );
  return (
    <section className="switches">
      {row(WORDS.claude, view.claude, WORDS.claudeNote, (on) => change({ claude: on }))}
      {row(WORDS.box, !view.asleep, WORDS.boxNote, (on) => change({ asleep: !on }))}
      {row(WORDS.r2, view.r2, WORDS.r2Note, (on) => change({ r2: on }))}
      <button className="quiet" disabled={busy || (!view.claude && view.asleep && !view.r2)} onClick={() => change(ALL_OFF)}>
        {WORDS.allOff}
      </button>
      {view.running.length > 0 ? (
        <>
          <h3>{WORDS.running}</h3>
          <ul className="lines">
            {view.running.map((one) => (
              <li key={`${one.since}-${one.words}`}>{one.words}</li>
            ))}
          </ul>
          {view.finishing ? (
            <>
              <p className="note">{WORDS.finishing}</p>
              <button className="quiet" disabled={busy} onClick={() => change({ claude: false, running: "cut" })}>
                {WORDS.cut}
              </button>
            </>
          ) : null}
        </>
      ) : null}
      {problem ? (
        <p className="problem" role="status">
          {problem}
        </p>
      ) : null}
      {asking ? (
        <div className="asking" role="alertdialog" aria-label={WORDS.askTitle}>
          <p className="title">{WORDS.askTitle}</p>
          {asking.running.map((line) => (
            <p key={line}>{line}</p>
          ))}
          <p>{WORDS.askText}</p>
          <div className="buttons">
            <button
              className="button"
              onClick={() => {
                setAsking(null);
                change({ ...asking.change, running: "cut" });
              }}
            >
              {WORDS.cut}
            </button>
            <button
              className="quiet"
              onClick={() => {
                setAsking(null);
                change({ ...asking.change, running: "finish" });
              }}
            >
              {WORDS.finish}
            </button>
            <button className="quiet" onClick={() => setAsking(null)}>
              {WORDS.keep}
            </button>
          </div>
        </div>
      ) : null}
    </section>
  );
}

/** The site while the box is asleep (Q211): all it answers is the switches, so they're all there is, to wake it. */
export function AsleepPage() {
  // Woken from elsewhere (the phone), the site's itself again: its switches read again each half minute while it's shown.
  useEffect(() => {
    const clock = setInterval(() => {
      if (document.hidden) return;
      api.switches().then(
        (now) => {
          if (!now.asleep) window.location.reload();
        },
        () => undefined,
      );
    }, 30_000);
    return () => clearInterval(clock);
  }, []);
  return (
    <main className="asleep">
      <h1>The box is asleep</h1>
      <p>It does nothing while it sleeps, and answers only here. What you change on the phone waits there till it's woken.</p>
      <Switches woken={() => window.location.reload()} />
    </main>
  );
}
