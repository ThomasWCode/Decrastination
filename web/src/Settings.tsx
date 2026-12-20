import { useCallback, useState } from "react";
import { BrowserPush } from "./BrowserPush";
import { api, saying, telling } from "./api";
import { useLive } from "./live";
import { Switches } from "./Switches";
import { useDraftCommand } from "./useDraftCommand";
import type { Action, CredentialGroup, ListLine, SettingField, SettingsPage, SettingsView, StorageView } from "./types";

type Value = unknown;

/** Minutes of the day as a time field writes them. */
function clock(minute: number): string {
  return `${String(Math.floor(minute / 60)).padStart(2, "0")}:${String(minute % 60).padStart(2, "0")}`;
}

function minuteOf(time: string): number {
  const [hours, minutes] = time.split(":").map(Number);
  return (hours ?? 0) * 60 + (minutes ?? 0);
}

/** One field's input, by the kind the server says it is: what's typed goes back as the value it sent. */
function Input({ field, value, change, off }: { field: SettingField; value: Value; change: (value: Value) => void; off: boolean }) {
  const label = field.label;
  switch (field.kind) {
    case "switch":
      return (
        <label className="switch">
          <input type="checkbox" disabled={off} checked={value === true} onChange={(event) => change(event.target.checked)} />
          {label}
        </label>
      );
    case "time":
      return (
        <label>
          {label}
          <input type="time" disabled={off} value={clock(value as number)} onChange={(event) => change(minuteOf(event.target.value))} />
        </label>
      );
    case "number":
    case "optionalNumber":
      return (
        <label>
          {label}
          <input
            type="number"
            disabled={off}
            min={field.min ?? undefined}
            max={field.max ?? undefined}
            value={value === null ? "" : String(value)}
            onChange={(event) => change(event.target.value === "" ? null : Number(event.target.value))}
          />
        </label>
      );
    case "lines": {
      const problem = lineProblem(field, value);
      const description = `limits-${field.name}`;
      return (
        <>
          <label className="long">
            {label}
            <textarea disabled={off} rows={4} aria-invalid={!!problem} aria-describedby={description} value={(value as string[]).join("\n")} onChange={(event) => change(event.target.value.split("\n"))} />
          </label>
          <div id={description}>
            {problem ? <p role="alert" className="problem">{problem}</p> : field.maxLines != null && field.maxLineLength != null ? (
              <p className="note">Up to {field.maxLines} non-empty lines of {field.maxLineLength} characters each.</p>
            ) : null}
          </div>
        </>
      );
    }
    case "longText":
      return (
        <label className="long">
          {label}
          <textarea disabled={off} rows={14} maxLength={field.max ?? undefined} value={(value as string | null) ?? ""} onChange={(event) => change(event.target.value)} />
        </label>
      );
    case "classes": {
      const classes = value as Record<string, string>;
      return (
        <fieldset className="long" disabled={off}>
          <legend>{label}</legend>
          {field.codes.map((code) => (
            <label key={code}>
              {code} is
              <input
                value={classes[code] ?? ""}
                maxLength={field.max ?? undefined}
                onChange={(event) => {
                  const rest = Object.fromEntries(Object.entries(classes).filter(([name]) => name !== code));
                  change(event.target.value ? { ...rest, [code]: event.target.value } : rest);
                }}
              />
            </label>
          ))}
        </fieldset>
      );
    }
    default:
      return (
        <label className="long">
          {label}
          <input disabled={off} value={(value as string | null) ?? ""} maxLength={field.max ?? undefined} onChange={(event) => change(event.target.value)} />
        </label>
      );
  }
}

/** What a page changed from what the server sent: all that's sent, so a change made elsewhere to any other stands. */
function changes(fields: SettingField[], edits: Record<string, Value>): Record<string, Value> {
  const changed = Object.entries(edits).filter(([name, value]) => {
    const field = fields.find((one) => one.name === name);
    return field && JSON.stringify(field.value) !== JSON.stringify(cleaned(field, value));
  });
  return Object.fromEntries(changed.map(([name, value]) => [name, cleaned(fields.find((one) => one.name === name), value)]));
}

/** A list's lines as the phone keeps them: trimmed, none empty. */
function cleaned(field: SettingField | undefined, value: Value): Value {
  return field?.kind === "lines" ? (value as string[]).map((line) => line.trim()).filter(Boolean) : value;
}

/** Validate what will go to the server, numbering the lines as typed, including the empty ones. */
function lineProblem(field: SettingField, value: Value): string | null {
  if (field.kind !== "lines") return null;
  let count = 0;
  for (const [index, line] of (value as string[]).entries()) {
    const text = line.trim();
    if (!text) continue;
    count++;
    if (field.maxLines != null && count > field.maxLines) return `Line ${index + 1} exceeds the limit of ${field.maxLines} non-empty lines.`;
    if (field.maxLineLength != null && text.length > field.maxLineLength) return `Line ${index + 1} is too long. Use at most ${field.maxLineLength} characters per line.`;
  }
  return null;
}

/** A save clears only values it sent and that haven't changed while it waited. */
function remaining<T>(current: Record<string, T>, submitted: Record<string, T>): Record<string, T> {
  return Object.fromEntries(Object.entries(current).filter(([name, value]) => !(name in submitted) || value !== submitted[name]));
}

function Fields({ page, canChange }: { page: SettingsPage; canChange: boolean }) {
  const [edits, setEdits] = useState<Record<string, Value>>({});
  const [said, setSaid] = useState<string | null>(null);
  const [saved, setSaved] = useState(false);
  const [saving, setSaving] = useState(false);
  // Its answer can precede the next live view. Even a change back to the old value is then a new edit.
  const [accepted, setAccepted] = useState<{ page: SettingsPage; values: Record<string, Value> } | null>(null);
  const values = accepted?.page === page ? accepted.values : {};
  const fields = page.fields.map((field) => field.name in values ? { ...field, value: values[field.name] } : field);
  const changed = changes(fields, edits);
  const dirty = Object.keys(changed).length > 0;
  const invalid = fields.some((field) => field.name in edits && lineProblem(field, edits[field.name]) !== null);
  const save = () => {
    if (!canChange || saving || !dirty || invalid) return;
    const submitted = Object.fromEntries(Object.keys(changed).map((name) => [name, edits[name]]));
    setSaving(true);
    setSaid(null);
    setSaved(false);
    void saying({ type: "ChangeSettings", fields: changed }).then((why) => {
      setSaving(false);
      setSaid(why);
      if (why === null) {
        setAccepted({ page, values: { ...values, ...changed } });
        setEdits((current) => remaining(current, submitted));
        setSaved(true);
      }
    });
  };
  return (
    <form
      className="settings-fields"
      onSubmit={(event) => {
        event.preventDefault();
        save();
      }}
    >
      {fields.map((field) => (
        <div className={field.kind === "lines" || field.kind === "longText" || field.kind === "classes" ? "setting long" : "setting"} key={field.name}>
          <Input
            field={field}
            value={field.name in edits ? edits[field.name] : field.value}
            off={!canChange}
            change={(value) => {
              setSaved(false);
              setEdits({ ...edits, [field.name]: value });
            }}
          />
        </div>
      ))}
      {page.note ? <p className="note long">{page.note}</p> : null}
      {canChange ? (
        <div className="long">
          <button className="button" disabled={saving || !dirty || invalid}>
            Save
          </button>
          {saved ? <span className="said" role="status">{dirty ? " Unsaved changes." : " Saved."}</span> : null}
          {said ? (
            <p className="problem" role="status">
              {said}
            </p>
          ) : null}
        </div>
      ) : null}
    </form>
  );
}

function Lines({ lines, says }: { lines: ListLine[]; says: (why: string | null) => void }) {
  return (
    <ul className="lines">
      {lines.map((line) => (
        <li key={line.line}>
          <span>{line.line}</span>
          {line.delete ? (
            <button className="quiet" aria-label={`Delete ${line.line}`} onClick={() => line.delete && void saying(line.delete).then(says)}>
              Delete
            </button>
          ) : null}
        </li>
      ))}
    </ul>
  );
}

function School({ view }: { view: SettingsView }) {
  const [from, setFrom] = useState("");
  const [to, setTo] = useState("");
  const [label, setLabel] = useState("");
  const [half, setHalf] = useState("");
  const [ends, setEnds] = useState("12:30");
  const [said, setSaid] = useState<string | null>(null);
  const add = (action: Action) => void saying(action).then(setSaid);
  return (
    <section>
      {view.school.length === 0 ? <p className="note">No days off or half-days yet. A day off counts as a weekend.</p> : null}
      <Lines lines={view.school} says={setSaid} />
      {view.canChange ? (
        <>
          <form
            className="adding"
            aria-label="Days off"
            onSubmit={(event) => {
              event.preventDefault();
              if (from) add({ type: "AddNoSchool", entry: { from, to: to || from, label: label.trim() } });
            }}
          >
            <label>
              First day off
              <input type="date" value={from} onChange={(event) => setFrom(event.target.value)} />
            </label>
            <label>
              Last day off
              <input type="date" value={to} min={from} onChange={(event) => setTo(event.target.value)} />
            </label>
            <label>
              What it is
              <input value={label} maxLength={60} onChange={(event) => setLabel(event.target.value)} />
            </label>
            <button className="button" disabled={!from}>
              Add days off
            </button>
          </form>
          <form
            className="adding"
            aria-label="A half-day"
            onSubmit={(event) => {
              event.preventDefault();
              if (half) add({ type: "AddHalfDay", entry: { date: half, endsAtMin: minuteOf(ends) } });
            }}
          >
            <label>
              A half-day
              <input type="date" value={half} onChange={(event) => setHalf(event.target.value)} />
            </label>
            <label>
              Ends
              <input type="time" value={ends} onChange={(event) => setEnds(event.target.value)} />
            </label>
            <button className="button" disabled={!half}>
              Add a half-day
            </button>
          </form>
        </>
      ) : null}
      {said ? (
        <p className="problem" role="status">
          {said}
        </p>
      ) : null}
    </section>
  );
}

function Remembered({ view }: { view: SettingsView }) {
  const [rule, setRule] = useState("");
  const draft = useDraftCommand(rule, view.maxRule);
  const [tidyResult, setTidyResult] = useState<string | null>(null);
  const [said, setSaid] = useState<string | null>(null);
  const add = () => {
    if (!draft.ready) return;
    setSaid(null);
    void draft.save({ type: "Remember", given: [{ text: rule.trim(), kind: "rule" }] }).then((why) => {
      setSaid(why);
      if (why === null) setRule((current) => current === rule ? "" : current);
    });
  };
  return (
    <section>
      {view.rules.length > 0 ? <h3>How Felix should behave</h3> : null}
      <Lines lines={view.rules} says={setSaid} />
      {view.facts.length > 0 ? <h3>Remembered, newest first</h3> : null}
      <Lines lines={view.facts} says={setSaid} />
      {view.undoTidy ? (
        <button className="quiet" onClick={() => view.undoTidy && void telling(view.undoTidy).then(setTidyResult)}>
          Undo memory tidy
        </button>
      ) : null}
      {tidyResult ? <p role="status">{tidyResult}</p> : null}
      {view.factsRoom ? <p className="note">{view.factsRoom}</p> : null}
      {view.canChange ? (
        <form
          className="adding"
          aria-label="A standing instruction"
          onSubmit={(event) => {
            event.preventDefault();
            if (rule.trim()) add();
          }}
        >
          <label className="long">
            A standing instruction for Felix
            <input value={rule} onChange={(event) => setRule(event.target.value)} aria-invalid={draft.tooLong} aria-describedby="rule-limit" />
          </label>
          <button className="button" disabled={!draft.ready}>
            Add
          </button>
          <small id="rule-limit" role={draft.tooLong ? "alert" : undefined} className={draft.tooLong ? "problem" : undefined}>{draft.limit}</small>
        </form>
      ) : rule ? (
        <label>
          You can't add a standing instruction now. Copy your draft before leaving.
          <input value={rule} readOnly />
        </label>
      ) : null}
      {said ? (
        <p className="problem" role="status">
          {said}
        </p>
      ) : null}
    </section>
  );
}

/** Sign-ins, entered here and kept sealed on the server (W-19): it says which it holds, never what they are. */
function Credentials({ groups, mirroring }: { groups: CredentialGroup[]; mirroring: boolean }) {
  const [typed, setTyped] = useState<Record<string, string>>({});
  const [saving, setSaving] = useState(false);
  // What it says it holds, from its answer: a sign-in is in no store, so no revision says it's changed.
  const [held, setHeld] = useState<string[] | null>(null);
  const [said, setSaid] = useState<string | null>(null);
  // Only what's been filled in: to the server a blank takes one away, and a field typed in and cleared isn't asking for that.
  const given = Object.fromEntries(Object.entries(typed).filter(([, value]) => value.trim() !== ""));
  const save = () => {
    if (saving || !Object.keys(given).length) return;
    setSaving(true);
    setSaid(null);
    api
      .setCredentials(given)
      .then((answer) => {
        const kept = Object.fromEntries(Object.entries(given).filter(([name]) => answer.held.includes(name)));
        setTyped((current) => remaining(current, kept));
        if (Object.keys(kept).length !== Object.keys(given).length) setSaid("Some sign-ins weren't saved. Check the fields that still have text.");
        setHeld(answer.held);
      })
      .catch(() => setSaid("That didn't reach the server. Try again."))
      .finally(() => setSaving(false));
  };
  return (
    <form
      className="credentials"
      aria-label="Sign-ins"
      onSubmit={(event) => {
        event.preventDefault();
        save();
      }}
    >
      {groups.map((group) => (
        <fieldset key={group.title}>
          <legend>{group.title}</legend>
          {group.fields.map((field) => (
            <label key={field.name}>
              {field.label}
              <input
                type={field.secret ? "password" : "text"}
                autoComplete="off"
                placeholder={(held?.includes(field.name) ?? field.held) ? "Held" : "Not set"}
                value={typed[field.name] ?? ""}
                onChange={(event) => setTyped({ ...typed, [field.name]: event.target.value })}
              />
            </label>
          ))}
        </fieldset>
      ))}
      {mirroring ? <p className="note long">These can be set here already: they're the server's own, kept for when it reads Power Planner and Gmail itself, from the switch. Till then the phone reads them with its own.</p> : null}
      <button className="button" disabled={saving || Object.keys(given).length === 0}>
        Save sign-ins
      </button>
      {said ? (
        <p className="problem" role="status">
          {said}
        </p>
      ) : null}
    </form>
  );
}

/** How hard Claude thinks, and its recent calls, each to open. */
function Calls({ view }: { view: SettingsView }) {
  return (
    <section className="calls" aria-label="Claude's calls">
      <h3>How hard it thinks</h3>
      <ul className="stat-lines">
        {view.efforts.map((line) => (
          <li key={line}>{line}</li>
        ))}
      </ul>
      <p className="note">{view.effortNote}</p>
      <h3>Recent calls</h3>
      {view.calls.length === 0 ? <p className="note">None yet.</p> : null}
      {view.calls.map((call) => (
        <details key={call.at}>
          <summary>{call.line}</summary>
          <pre>{call.details}</pre>
        </details>
      ))}
    </section>
  );
}

/** Settings' Storage (6.10.0, D-161): what the box, R2 and B2 hold, each beside its free allowance, as the server read it once a day. */
function Storage({ storage }: { storage: StorageView | null }) {
  if (!storage) return <p className="note">The server hasn't read it yet: it's read once a day.</p>;
  return (
    <>
      <ul className="lines storage">
        {storage.lines.map((line) => (
          <li key={line.label} className={line.near ? "near" : undefined}>
            <span className="title">{line.label}</span>
            <span className="line">
              {line.used}: {line.percent}%{line.passes ? `, ${line.passes}` : ""}
            </span>
          </li>
        ))}
      </ul>
      {storage.box.map((line) => (
        <p key={line} className="note">
          {line}
        </p>
      ))}
      {storage.problems.map((line) => (
        <p key={line} className="problem">
          {line}
        </p>
      ))}
      <p className="note">{storage.read}</p>
    </>
  );
}

/** The settings that are shared state, a page at a time: what each takes is the server's to say, whichever client asks. */
export function SettingsPageView() {
  const load = useCallback(() => api.settings(), []);
  const { value: view, failed } = useLive(load);
  const [shown, setShown] = useState("about");
  if (!view) return failed ? <p className="problem">Settings couldn't be read. It tries again with the next change.</p> : null;
  const page = view.pages.find((one) => one.key === shown) ?? view.pages[0];
  if (!page) return null;
  return (
    <main className="settings-page">
      <header>
        <h1>Settings</h1>
        {view.canChange ? null : <p className="fresh">Read only for now: change these on the phone.</p>}
      </header>
      <div className="settings">
        <nav aria-label="Settings">
          {view.pages.map((one) => (
            <button key={one.key} aria-pressed={one.key === page.key} onClick={() => setShown(one.key)}>
              <span className="title">{one.title}</span>
              <span className="line">{one.says}</span>
            </button>
          ))}
          <p className="note">On the phone only: {view.phoneOnly.join(", ")}.</p>
        </nav>
        <div className="settings-body">
          <h2>{page.title}</h2>
          {page.key === "school" ? <School view={view} /> : null}
          {page.fields.length > 0 ? <Fields key={page.key} page={page} canChange={view.canChange} /> : null}
          {page.key === "felix" ? <Remembered view={view} /> : null}
          {page.key === "sources" ? <Credentials groups={view.credentials} mirroring={!view.canChange} /> : null}
          {page.key === "claude" ? <Calls view={view} /> : null}
          {page.key === "notifications" && view.push ? <BrowserPush push={view.push} /> : null}
          {page.key === "storage" ? <Storage storage={view.storage ?? null} /> : null}
          {page.key === "switches" ? <Switches /> : null}
        </div>
      </div>
    </main>
  );
}
