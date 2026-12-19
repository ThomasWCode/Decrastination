import { useEffect, useRef, useState } from "react";
import { ASLEEP, api } from "./api";
import type { RestoreControls, SpendingControls, SwitchesChange, SwitchesView } from "./types";

// The switches' words, the phone's (engine's ui/SwitchesPage.kt holds the same).
const STOP_PC =
  "If you stop a PC job, wait for confirmation. Your PC checks every ten seconds while connected. A task you requested may have made changes already. Its step history may be incomplete. It won't run again. Other jobs can retry once the box is awake and Claude is on.";
const WORDS = {
  claude: "Claude",
  claudeNote: "Off, nothing is sent to Claude, and your PC is given no jobs: the rules do what they can.",
  box: "The box awake",
  boxNote:
    "Sleep pauses sync and maintenance until wake. The box makes no further Claude calls, even for work you let finish. The heartbeat continues. You can change switches or sign out. Your PC can confirm a stop. Other results wait for wake.",
  r2: "Copies to R2",
  r2Note:
    "The host checks every minute. Allow up to three minutes for confirmation. Once stopped, only the nightly file can back up changes off the box. That needs B2 set up and the box awake.",
  allOff: "Switch everything off",
  running: "Asking Claude now",
  finishing: "Let finish: once they're done, nothing more is sent.",
  asleepFinishing: "The box makes no further calls while asleep. A running PC job can finish.",
  askTitle: "Claude's busy",
  askText:
    "Cut it off stops new calls. Calls already sent are paid for and can still return. Let it finish allows current work to continue. The box can make further calls only while awake. No new jobs start. " + STOP_PC,
  askSleep:
    "Sleep stops further calls on the box, including chat rounds and searches. Calls already sent still count. Sleep now lets any current PC job finish. Cut it off also asks the PC to stop. " + STOP_PC,
  sleep: "Sleep now",
  cut: "Cut it off",
  finish: "Let it finish",
  keep: "Don't switch",
  unreached: "The box can't be reached: the switches are its own.",
};

const ALL_OFF: SwitchesChange = { claude: false, asleep: true, r2: false };

function describe(controls: SpendingControls) {
  return `Claude ${controls.claude ? "on" : "off"}, ${controls.capUsd == null ? "no monthly cap" : `monthly cap USD ${controls.capUsd}`}`;
}

/** Import keeps both controls. This separate choice goes through the switches, including any running work. */
export function SpendingOffer({ offer, done }: { offer: RestoreControls; done: (words?: string) => void }) {
  const [busy, setBusy] = useState(false);
  const [asking, setAsking] = useState<string[] | null>(null);
  const restore = (running?: "cut" | "finish") => {
    setBusy(true);
    void api.switch({ restore: offer, running }).then((answer) => {
      if (answer.problem) done(answer.problem);
      else if (answer.ask) setAsking(answer.running.map((one) => one.words));
      else done("Restored the Claude switch and spending cap.");
    }, () => done(WORDS.unreached)).finally(() => setBusy(false));
  };
  const title = asking ? WORDS.askTitle : "Restore Claude settings too?";
  return (
    <div className="asking" role="alertdialog" aria-label={title}>
      <p className="title">{title}</p>
      {asking ? (
        <>
          {asking.map((line) => <p key={line}>{line}</p>)}
          <p>{WORDS.askText}</p>
        </>
      ) : (
        <>
          <p>Kept {describe(offer.current)}.</p>
          <p>The backup has {describe(offer.saved)}.</p>
        </>
      )}
      <div className="buttons">
        {asking ? (
          <>
            <button className="button" disabled={busy} onClick={() => restore("cut")}>{WORDS.cut}</button>
            <button className="quiet" disabled={busy} onClick={() => restore("finish")}>{WORDS.finish}</button>
          </>
        ) : <button className="button" disabled={busy} onClick={() => restore()}>Restore both</button>}
        <button className="quiet" disabled={busy} onClick={() => done()}>{asking ? WORDS.keep : "Keep current"}</button>
      </div>
    </div>
  );
}

/**
 * Claude, the box and R2, each on or off, or all off at once (D-189, Q210). Sleep blocks further calls on the box
 * whichever choice is made for the PC. [woken], once the box is woken from here.
 */
export function Switches({ woken }: { woken?: () => void }) {
  const [view, setView] = useState<SwitchesView | null>(null);
  const [problem, setProblem] = useState<string | null>(null);
  const [asking, setAsking] = useState<{ change: SwitchesChange; running: SwitchesView["running"] } | null>(null);
  const [busy, setBusy] = useState(false);
  // A change invalidates every earlier read. A read while it's being applied could still see the old values.
  const newest = useRef(0);
  const changing = useRef(false);
  useEffect(() => {
    const read = () => {
      if (changing.current) return;
      const request = ++newest.current;
      api.switches().then(
        (now) => {
          if (request !== newest.current) return;
          setView(now);
          setProblem(null);
          // A decision about one set of jobs cannot carry over to another.
          setAsking((asked) => asked && JSON.stringify(asked.running) === JSON.stringify(now.running) ? asked : null);
          if (woken && !now.asleep) woken();
          if (!woken && now.asleep) window.dispatchEvent(new Event(ASLEEP));
        },
        () => {
          if (request === newest.current) setProblem(WORDS.unreached);
        },
      );
    };
    const visible = () => {
      if (!document.hidden) read();
    };
    read();
    const timer = setInterval(visible, 30_000);
    document.addEventListener("visibilitychange", visible);
    return () => {
      newest.current++;
      clearInterval(timer);
      document.removeEventListener("visibilitychange", visible);
    };
  }, [woken]);
  const change = (wanted: SwitchesChange) => {
    if (changing.current) return;
    changing.current = true;
    newest.current++;
    setBusy(true);
    api
      .switch(wanted)
      .then(
        (now) => {
          setView(now);
          setProblem(null);
          setAsking(now.ask ? { change: wanted, running: now.running } : null);
          if (woken && !now.asleep) woken();
          if (!woken && now.asleep) window.dispatchEvent(new Event(ASLEEP));
        },
        () => setProblem(WORDS.unreached),
      )
      .finally(() => {
        changing.current = false;
        setBusy(false);
      });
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
      {view.r2Status && <p className="note">{view.r2Status}</p>}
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
              <p className="note">{view.asleep ? WORDS.asleepFinishing : WORDS.finishing}</p>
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
          {asking.running.map((one) => (
            <p key={`${one.since}-${one.words}`}>{one.words}</p>
          ))}
          <p>{asking.change.asleep ? WORDS.askSleep : WORDS.askText}</p>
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
              {asking.change.asleep ? WORDS.sleep : WORDS.finish}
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

/** The site while the box is asleep (Q211): switches and a way to sign out without waking it. */
export function AsleepPage({ signOut, stillIn }: { signOut: () => void; stillIn: boolean }) {
  return (
    <main className="asleep">
      <h1>The box is asleep</h1>
      <p>What you change on the phone waits there till the box is woken. You can sign out without waking it.</p>
      <button className="quiet" onClick={signOut}>Sign out</button>
      {stillIn ? <p className="problem" role="status">You're still signed in: that didn't reach the server.</p> : null}
      <Switches woken={() => window.location.reload()} />
    </main>
  );
}
