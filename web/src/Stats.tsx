import { useCallback, useState } from "react";
import { api } from "./api";
import { AskFirst } from "./AskFirst";
import { useLive } from "./live";
import type { DayBar, StatsView } from "./types";

function Tile({ label, value, note, warn }: StatsView["tiles"][number]) {
  return (
    <div className="stat-tile" data-testid="stat-tile">
      <span className="label">{label}</span>
      <span className={warn ? "value warn" : "value"}>{value}</span>
      <span className="note">{note}</span>
    </div>
  );
}

function Day({ day }: { day: DayBar }) {
  return (
    <li className={day.quiet ? "stat-day faded" : "stat-day"}>
      <span className={day.today ? "date today" : "date"}>{day.label}</span>
      <span className="stat-bar" aria-hidden="true">
        <i style={{ width: `${day.share * 100}%` }} />
      </span>
      <span className="line">{day.line}</span>
    </li>
  );
}

export function StatsPage() {
  const [period, setPeriod] = useState<string | null>(null);
  const [allDays, setAllDays] = useState(false);
  const load = useCallback(() => api.stats(period), [period]);
  const { value: view, failed } = useLive(load);
  if (!view) return failed ? <p className="problem">Stats couldn't be read. It tries again with the next change.</p> : null;
  const days = allDays ? view.days : view.days.slice(0, view.foldAfter);
  return (
    <main className="stats-page">
      <header>
        <h1>Stats</h1>
        <div className="ways" role="group" aria-label="Period">
          {view.periods.map((choice) => (
            <button key={choice.key} aria-pressed={choice.chosen} onClick={() => setPeriod(choice.key)}>
              {choice.label}
            </button>
          ))}
        </div>
        <a className="quiet" href="/api/record.zip" download>
          Export the record as CSV
        </a>
      </header>
      <section className="stat-section" aria-labelledby="stat-tiles">
        <h2 id="stat-tiles">{view.heading}</h2>
        <div className="stat-tiles">
          {view.tiles.map((tile) => (
            <Tile key={tile.label} {...tile} />
          ))}
        </div>
      </section>
      <section className="stat-section" aria-labelledby="stat-days">
        <h2 id="stat-days">
          Day by day <span className="count">Bars show tasks completed</span>
        </h2>
        <ul className="stat-days">
          {days.map((day) => (
            <Day key={day.label} day={day} />
          ))}
        </ul>
        {view.days.length > view.foldAfter ? (
          <button className="quiet" onClick={() => setAllDays(!allDays)}>
            {allDays ? "Show the last week only" : `Show all ${view.days.length} days`}
          </button>
        ) : null}
      </section>
      {view.subjects.length > 0 ? (
        <section className="stat-section" aria-labelledby="stat-subjects">
          <h2 id="stat-subjects">By subject</h2>
          <ul className="stat-lines">
            {view.subjects.map((line) => (
              <li key={line}>{line}</li>
            ))}
          </ul>
        </section>
      ) : null}
      <section className="stat-section" aria-labelledby="stat-sessions">
        <h2 id="stat-sessions">Focus sessions</h2>
        {view.noSessions ? <p>{view.noSessions}</p> : null}
        <ul className="stat-lines">
          {(view.sessions ?? []).map((line) => (
            <li key={line}>{line}</li>
          ))}
        </ul>
      </section>
      {(view.felix ?? []).length > 0 ? (
        <section className="stat-section" aria-labelledby="stat-felix">
          <h2 id="stat-felix">Felix's messages</h2>
          <ul className="stat-lines">
            {(view.felix ?? []).map((line) => (
              <li key={line}>{line}</li>
            ))}
          </ul>
        </section>
      ) : null}
      <section className="stat-section" aria-labelledby="stat-learned">
        <h2 id="stat-learned">What the app has learned</h2>
        {view.nothingLearned ? <p>{view.nothingLearned}</p> : null}
        <ul className="stat-lines">
          {view.learned.map((row) => (
            <li key={row.line}>
              <span>{row.line}</span>
              {row.forget ? <AskFirst button={row.forget} /> : null}
            </li>
          ))}
        </ul>
      </section>
      <details className="stat-section">
        <summary>In full</summary>
        <ul className="stat-lines">
          {view.inFull.map((line) => (
            <li key={line}>{line}</li>
          ))}
        </ul>
      </details>
    </main>
  );
}
