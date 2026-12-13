import { useState } from "react";
import { saying } from "./api";
import type { Action, NeedLine, NeedsView } from "./types";

/** One conversation someone's waiting on you in: what they want, who and when, a reply's draft to ask for, and a way to put it away. */
function Need({ need, act }: { need: NeedLine; act: (action: Action) => void }) {
  const [shown, setShown] = useState(false);
  return (
    <li className="need" data-testid="need">
      <span className="title">{need.what}</span>
      {need.subject ? <span className="subject">{need.subject}</span> : null}
      <span className="line">{need.line}</span>
      {need.by ? <span className="by">{need.by}</span> : null}
      {need.quote ? <q className="quote">{need.quote}</q> : null}
      {need.know ? <span className="know">{need.know}</span> : null}
      {need.draft ? (
        <span className="draft" role="status">
          {need.draft}
        </span>
      ) : null}
      {shown && need.draftText ? <pre className="draft-text">{need.draftText}</pre> : null}
      <span className="buttons">
        {need.askDraft ? (
          <button className="button" onClick={() => need.askDraft && act(need.askDraft.action)}>
            {need.askDraft.label}
          </button>
        ) : null}
        {need.draftText ? (
          <button className="quiet" aria-expanded={shown} onClick={() => setShown(!shown)}>
            {shown ? "Hide the draft" : "Read the draft"}
          </button>
        ) : null}
        {need.dismiss ? (
          <button className="quiet" onClick={() => need.dismiss && act(need.dismiss.action)}>
            {need.dismiss.label}
          </button>
        ) : null}
      </span>
    </li>
  );
}

/** What's waiting on you in your mail and messages, over the tasks: the server's list, in its words, each button sending what the server gave it. */
export function Needs({ needs }: { needs: NeedsView }) {
  const [said, setSaid] = useState<string | null>(null);
  const act = (action: Action) => {
    setSaid(null);
    void saying(action).then(setSaid);
  };
  return (
    <section className="needs" aria-labelledby="needs-title">
      <h2 id="needs-title">
        Needs you {needs.items.length > 0 ? <span className="count">{needs.items.length}</span> : null}
      </h2>
      {needs.items.length > 0 ? (
        <ul className="need-list">
          {needs.items.map((need) => (
            <Need key={need.key} need={need} act={act} />
          ))}
        </ul>
      ) : (
        <p className="fresh">Nothing in your mail or messages is waiting on you.</p>
      )}
      {said ? (
        <p className="problem" role="status">
          {said}
        </p>
      ) : null}
      {needs.putAway.length > 0 ? (
        <details className="put-away">
          <summary>Put away lately ({needs.putAway.length})</summary>
          <ul>
            {needs.putAway.map((need) => (
              <li key={need.key}>
                <span>
                  {need.what} · {need.line}
                </span>{" "}
                {need.reopen ? (
                  <button className="quiet" onClick={() => need.reopen && act(need.reopen.action)}>
                    {need.reopen.label}
                  </button>
                ) : null}
              </li>
            ))}
          </ul>
        </details>
      ) : null}
      <p className="fresh" data-testid="needs-status">
        {[needs.gmail, needs.chats, needs.school, needs.pc].filter(Boolean).join(" · ")}
        {needs.readSchool ? (
          <>
            {" "}
            <button className="quiet" onClick={() => needs.readSchool && act(needs.readSchool)}>
              {needs.readSchoolLabel}
            </button>
          </>
        ) : null}
      </p>
    </section>
  );
}
