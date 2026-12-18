import { useCallback, useEffect, useLayoutEffect, useRef, useState, type KeyboardEvent, type ReactNode } from "react";
import { api, putFile, readTo, saying, send, tryAgain } from "./api";
import { Link, type Go } from "./App";
import { useLive } from "./live";
import { Markdown } from "./Markdown";
import { NewTask } from "./NewTask";
import { PendingMessages, submitMessage, type Picture } from "./PendingMessages";
import { photoHash } from "./photos";
import { shrunk } from "./PhotoTasks";
import type { About, Action, ChangeRow, ChatAskView, ChatButton, ChatCard, ChatChip, ChatFile, ChatFileView, ChatPhotoView, ChatQuote, ChatRow, ChatView, OwnTaskFormView } from "./types";
import { Visit } from "./visit";
import { useDraftCommand } from "./useDraftCommand";

/** How close to the top of the list scrolling back loads the archive's next page, and to the foot counts as being there. */
const NEAR_TOP = 120;
const NEAR_FOOT = 48;

const DRAFT = "chat-draft";
const LOST = "chat-lost";

/** The most files a message takes (D-191): the server's own (`Conversation.MAX_FILES`). */
const MAX_FILES = 8;

/**
 * An earlier build left one lost message in the box. Keep its ID if it's still the same draft.
 */
function lostOne(): { text: string; id: string; photos?: string[]; files?: string[] } | null {
  const held = sessionStorage.getItem(LOST);
  return held ? (JSON.parse(held) as { text: string; id: string; photos?: string[]; files?: string[] }) : null;
}

/** A message's photos (6.8.0): each while its file's on the server, Felix's line of it in its place once it's gone. */
function Pictures({ photos }: { photos: ChatPhotoView[] }) {
  return (
    <div className="chat-photos">
      {photos.map((photo, index) =>
        photo.url ? (
          <img key={index} src={photo.url} alt={photo.note || "A photo"} loading="lazy" />
        ) : (
          <p key={index} className="photo-gone">
            {photo.note ? `[photo: ${photo.note}]` : "[photo]"}
          </p>
        ),
      )}
    </div>
  );
}

/** A message's files on the box (D-191): each its name and size, to download while Files keeps it, its metadata retained after deletion. */
function Attached({ files }: { files: ChatFileView[] }) {
  return (
    <ul className="chat-files" aria-label="Files">
      {files.map((file) => (
        <li key={file.id} className={file.url ? "chat-file" : "chat-file gone"}>
          <span className="name">{file.name}</span>
          <span className="size">{file.size}</span>
          {file.url ? (
            <a href={file.url} download aria-label={`Download ${file.name}`}>
              Download
            </a>
          ) : (
            <span className="size">(gone from Files)</span>
          )}
        </li>
      ))}
    </ul>
  );
}

/**
 * What a job on your PC asks of you (D-190): what it is in full, said where it would read your keys, and Allow or Deny while it waits,
 * sent as the server gave them; how it was answered after. Its time up, its buttons go: the view after says what came of it.
 */
function PcAsk({ ask }: { ask: ChatAskView }) {
  const [busy, setBusy] = useState(false);
  const [said, setSaid] = useState<string | null>(null);
  const [late, setLate] = useState(false);
  useEffect(() => {
    if (!ask.waiting) return;
    const timer = setTimeout(() => setLate(true), Math.max(0, ask.until - Date.now()));
    return () => clearTimeout(timer);
  }, [ask.waiting, ask.until]);
  const answer = (action: Action) => {
    setBusy(true);
    setSaid(null);
    void saying(action).then((why) => {
      setBusy(false);
      setSaid(why);
    });
  };
  return (
    <section className="chat-card pc-ask" aria-label={ask.heading} data-testid="pc-ask">
      <p className="heading">{ask.heading}</p>
      <pre className="what">{ask.what}</pre>
      {ask.keys ? <p className="problem">This would read your keys</p> : null}
      {ask.waiting && !late ? (
        <div className="chat-buttons">
          {ask.allow ? (
            <button className="action" disabled={busy} onClick={() => ask.allow && answer(ask.allow)}>
              {ask.yes}
            </button>
          ) : null}
          {ask.deny ? (
            <button className="action" disabled={busy} onClick={() => ask.deny && answer(ask.deny)}>
              {ask.no}
            </button>
          ) : null}
        </div>
      ) : ask.state ? (
        <p className="state">{ask.state}</p>
      ) : null}
      <Said said={said} />
    </section>
  );
}

/** What a button came to, in a line under it where that wasn't what was asked. */
function Said({ said }: { said: string | null }) {
  return said ? (
    <p className="problem" role="status">
      {said}
    </p>
  ) : null;
}

/** The buttons of a card or a change: sent at a press, asked first where they say so, or by way of the form. */
function Buttons({ buttons, form }: { buttons: ChatButton[]; form: OwnTaskFormView | null }) {
  const [busy, setBusy] = useState(false);
  const [said, setSaid] = useState<string | null>(null);
  const [editing, setEditing] = useState<ChatButton | null>(null);
  const press = (button: ChatButton) => {
    if (button.edit) {
      setEditing(button);
      return;
    }
    if (!button.action) return;
    setBusy(true);
    setSaid(null);
    void saying(button.action).then((why) => {
      setBusy(false);
      setSaid(why);
    });
  };
  const carrying = editing?.action;
  return (
    <>
      <div className="chat-buttons">
        {buttons.map((button) => (
          <button key={button.label} className={button.primary ? "button" : "quiet"} disabled={busy} onClick={() => press(button)}>
            {button.label}
          </button>
        ))}
      </div>
      <Said said={said} />
      {editing?.edit && form ? (
        <NewTask
          form={form}
          edit={carrying ? undefined : editing.edit}
          from={carrying ? editing.edit : undefined}
          making={carrying ? (task) => ({ ...carrying, edited: task }) : undefined}
          close={() => setEditing(null)}
        />
      ) : null}
    </>
  );
}

function Card({ card, form, go }: { card: ChatCard; form: OwnTaskFormView | null; go: Go }) {
  return (
    <section className={card.aside ? "chat-card aside" : "chat-card"} aria-label={card.title ?? card.heading}>
      <p className="heading">{card.heading}</p>
      {card.title ? <p className="title">{card.title}</p> : null}
      {card.line ? <p>{card.line}</p> : null}
      {card.steps.length > 0 ? (
        <ul>
          {card.steps.map((step) => (
            <li key={step}>{step}</li>
          ))}
        </ul>
      ) : null}
      {card.notes ? <p className="notes">{card.notes}</p> : null}
      {card.lines.length > 0 ? (
        <ul>
          {card.lines.map((line) => (
            <li key={line}>{line}</li>
          ))}
        </ul>
      ) : null}
      {card.note ? <p className="problem">{card.note}</p> : null}
      {card.open ? (
        <button className="button" onClick={() => go(`/work?task=${encodeURIComponent(card.open ?? "")}`)}>
          Open
        </button>
      ) : null}
      {card.state ? <p className="state">{card.state}</p> : null}
      {card.buttons.length > 0 ? <Buttons buttons={card.buttons} form={form} /> : null}
    </section>
  );
}

function Did({ row }: { row: ChatRow }) {
  const [said, setSaid] = useState<string | null>(null);
  return (
    <>
      {row.lines.map((line, index) => (
        <p key={index} className="chat-did">
          <span className={line.undone ? "undone" : undefined}>{line.line}</span>
          {line.undone ? <span className="state">Undone</span> : null}
          {line.undo ? (
            <button className="quiet" onClick={() => line.undo && void saying(line.undo).then(setSaid)}>
              Undo
            </button>
          ) : null}
        </p>
      ))}
      <Said said={said} />
    </>
  );
}

/** What's under one of his messages: what he looked up, his cards, what he remembered and did, each with its Undo; what a job on your PC did. */
function Under({ row, form, go }: { row: ChatRow; form: OwnTaskFormView | null; go: Go }) {
  return (
    <div className="chat-under">
      {row.searched ? <p className="chat-did">{row.searched}</p> : null}
      {row.sources.map((source) =>
        source.url ? (
          <a key={source.url} className="chat-source" href={source.url} target="_blank" rel="noreferrer noopener">
            {source.title}
          </a>
        ) : (
          <p key={source.title} className="chat-source">
            {source.title}
          </p>
        ),
      )}
      {row.cards.map((card) => (
        <Card key={card.id} card={card} form={form} go={go} />
      ))}
      <Did row={row} />
      {/* Each step of a job on your PC (D-190), the command or path in full. */}
      {row.steps && row.steps.length > 0 ? (
        <ul className="chat-steps" aria-label="What it did on your PC">
          {row.steps.map((step, index) => (
            <li key={index}>{step}</li>
          ))}
        </ul>
      ) : null}
    </div>
  );
}

/** Your rating of one of his (D-120): your thumb, what you'd say of it, and which of the texts he didn't send you'd rather have had. */
function Rate({ row, up, max, close }: { row: ChatRow; up: boolean; max: number; close: () => void }) {
  const [words, setWords] = useState(row.feedback);
  const [preferred, setPreferred] = useState(row.preferred);
  const [said, setSaid] = useState<string | null>(null);
  const rated = (thumb: boolean | null, feedback: string, pick: string) => {
    void saying({ type: "RateMessage", id: row.id, up: thumb, feedback, preferred: pick }).then((why) => {
      if (why === null) close();
      else setSaid(why);
    });
  };
  return (
    <form
      className="chat-rate"
      aria-label={up ? "Thumbs up" : "Thumbs down"}
      onSubmit={(event) => {
        event.preventDefault();
        rated(up, words, preferred);
      }}
    >
      {row.unsent.length > 0 ? (
        <div>
          <p className="heading">He also wrote: tap one you'd rather have had</p>
          {row.unsent.map((text) => (
            <button key={text} type="button" className="unsent" aria-pressed={text === preferred} onClick={() => setPreferred(text === preferred ? "" : text)}>
              {text}
            </button>
          ))}
        </div>
      ) : null}
      <label>
        {up ? "What was good? (optional)" : "What's off? (optional)"}
        <textarea value={words} onChange={(event) => setWords(event.target.value)} maxLength={max} rows={3} />
      </label>
      <div className="chat-buttons">
        <button className="button">Save</button>
        {row.rating ? (
          <button type="button" className="quiet" onClick={() => rated(null, "", "")}>
            Remove
          </button>
        ) : null}
        <button type="button" className="quiet" onClick={close}>
          Cancel
        </button>
      </div>
      <Said said={said} />
    </form>
  );
}

interface Doing {
  reply: (row: ChatRow) => void;
  mark: (action: Action) => void;
  quoted: (id: string) => void;
}

function Message({ row, view, doing, go }: { row: ChatRow; view: ChatView; doing: Doing; go: Go }) {
  const [open, setOpen] = useState(false);
  const [rating, setRating] = useState<boolean | null>(null);
  const [said, setSaid] = useState<string | null>(null);
  const copy = () => void navigator.clipboard.writeText(row.texts.join("\n"));
  const again = () => void tryAgain().then(setSaid);
  const back = (action: Action) => void saying(action).then(setSaid);
  const rated = row.rating === "Up" ? "thumbs up" : row.rating === "Down" ? "thumbs down" : null;
  const canRate = view.canChange && row.ratable;
  useEffect(() => {
    if (!canRate) setRating(null);
  }, [canRate]);
  return (
    <article className={row.yours ? "chat-message yours" : "chat-message his"} id={`message-${row.id}`} data-testid="message">
      {/* A photo or a file alone has no words: its bubble's the photo's (6.8.0), or the file's (D-191). */}
      {(row.texts.length > 0 ? row.texts : [""]).map((text, index, all) => (
        <div className="bubble" key={index}>
          {index === 0 && row.quote ? <Quoted quote={row.quote} open={doing.quoted} /> : null}
          {index === 0 && row.about ? <p className="about">{row.about}</p> : null}
          {index === 0 && row.photos && row.photos.length > 0 ? <Pictures photos={row.photos} /> : null}
          {/* His words as Markdown; yours as you wrote them. */}
          {text ? row.yours ? <p className="words">{text}</p> : <Markdown text={text} className="words" /> : null}
          {/* Its files under its words, in its last bubble. */}
          {index === all.length - 1 && row.files && row.files.length > 0 ? <Attached files={row.files} /> : null}
        </div>
      ))}
      <p className="time">
        {row.time}
        {row.waiting ? <span className="waiting"> · waiting for your answer</span> : null}
        {rated && !canRate ? <span>Rated {rated}</span> : null}
        {rated && canRate ? (
          <button className="rated" onClick={() => setRating(row.rating === "Up")}>
            Rated {rated}: change
          </button>
        ) : null}
        <span className="tools">
          {view.canChange ? (
            <button className="quiet" onClick={() => doing.reply(row)}>
              Reply
            </button>
          ) : null}
          {row.mark ? (
            <button className="quiet" onClick={() => row.mark && doing.mark(row.mark)}>
              Mark answered
            </button>
          ) : null}
          <button className="quiet" onClick={copy}>
            Copy
          </button>
          {canRate ? (
            <>
              <button className="quiet" onClick={() => setRating(true)}>
                Thumbs up
              </button>
              <button className="quiet" onClick={() => setRating(false)}>
                Thumbs down
              </button>
            </>
          ) : null}
        </span>
      </p>
      {row.note ? <p className="problem">{row.note}</p> : null}
      {row.said ? <p className="chat-did problem">{row.said}</p> : null}
      {row.tryAgain || row.takeBack ? (
        <div className="chat-buttons">
          {row.tryAgain ? (
            <button className="quiet" onClick={again}>
              Try again
            </button>
          ) : null}
          {row.takeBack ? (
            <button className="quiet" onClick={() => row.takeBack && back(row.takeBack)}>
              Take back
            </button>
          ) : null}
        </div>
      ) : null}
      <Said said={said} />
      {canRate && rating !== null ? <Rate key={String(rating)} row={row} up={rating} max={view.maxFeedback} close={() => setRating(null)} /> : null}
      {row.ask ? <PcAsk ask={row.ask} /> : null}
      {row.shown.map((card) => (
        <Card key={card.id} card={card} form={view.form ?? null} go={go} />
      ))}
      {row.folds ? (
        <>
          <button className={row.problem ? "chat-fold problem" : "chat-fold"} aria-expanded={open} onClick={() => setOpen(!open)}>
            <span className="visually-hidden">{open ? "Hide what he did" : "Show what he did"}</span>
            {row.did ? <span>{row.did}</span> : null}
            {row.did && row.wrong ? <span aria-hidden="true"> · </span> : null}
            {row.wrong ? <span className="wrong">{row.wrong}</span> : null}
            <span className="chevron" aria-hidden="true" />
          </button>
          {open ? <Under row={row} form={view.form ?? null} go={go} /> : null}
        </>
      ) : null}
    </article>
  );
}

function Quoted({ quote, open }: { quote: ChatQuote; open: (id: string) => void }) {
  return (
    <button className="chat-quote" onClick={() => open(quote.id)}>
      <span className="who">{quote.who}</span>
      <span className="line">{quote.line}</span>
    </button>
  );
}

function Typing({ view }: { view: ChatView }) {
  const [long, setLong] = useState(false);
  const since = view.sentAt ?? null;
  useEffect(() => {
    if (since === null) return;
    const timer = setTimeout(() => setLong(true), Math.max(0, since + view.cancelAfterMs - Date.now()));
    return () => {
      clearTimeout(timer);
      setLong(false);
    };
  }, [since, view.cancelAfterMs]);
  return (
    <div className="chat-typing">
      <span className="dots" role="status" aria-label={`${view.name} is typing`}>
        <span />
        <span />
        <span />
      </span>
      {long && view.cancel ? (
        <button className="quiet" onClick={() => view.cancel && void saying(view.cancel)}>
          Cancel
        </button>
      ) : null}
    </div>
  );
}

/** One of your changes (docs/spec/felix.md §Your changes): Claude's reading of it, and what's to do with it. */
function Change({ row, max, form, words, setWords }: {
  row: ChangeRow;
  max: number | undefined;
  form: OwnTaskFormView | null;
  words: string | null;
  setWords: (next: string | null, submitted?: string) => void;
}) {
  const draft = useDraftCommand(words ?? "", max);
  const [said, setSaid] = useState<string | null>(null);
  return (
    <li className="chat-change" data-testid="your-change">
      <p className="heading">{row.about}</p>
      <p className="words">“{row.words}”</p>
      {row.says ? <p className={row.problem ? "problem" : row.reading ? "reading" : undefined}>{row.says}</p> : null}
      {row.heading ? <p className="heading">{row.heading}</p> : null}
      {row.lines.length > 0 ? (
        <ul>
          {row.lines.map((line) => (
            <li key={line}>{line}</li>
          ))}
        </ul>
      ) : null}
      {row.note ? <p className="problem">{row.note}</p> : null}
      {words !== null ? (
        <form
          aria-label="Write it again"
          onSubmit={(event) => {
            event.preventDefault();
            if (!draft.ready || !row.rewrite) return;
            setSaid(null);
            void draft.save({ type: "RereadInstruction", id: row.id, text: words.trim() }).then((why) => {
              setSaid(why);
              if (why === null) setWords(null, words);
            });
          }}
        >
          <label>
            In your words
            <textarea value={words} onChange={(event) => setWords(event.target.value)} aria-invalid={draft.tooLong} aria-describedby={`rewrite-limit-${row.id}`} rows={3} autoFocus />
          </label>
          <small id={`rewrite-limit-${row.id}`} role={draft.tooLong ? "alert" : undefined} className={draft.tooLong ? "problem" : undefined}>{draft.limit}</small>
          <div className="chat-buttons">
            <button className="button" disabled={!row.rewrite || !draft.ready}>
              Send to Claude
            </button>
            <button type="button" className="quiet" onClick={() => setWords(null)}>
              Cancel
            </button>
          </div>
        </form>
      ) : null}
      {row.rewrite && words === null ? (
        <button className="button" onClick={() => setWords(row.words)}>
          Write again
        </button>
      ) : null}
      <Said said={said} />
      {row.buttons.length > 0 ? <Buttons buttons={row.buttons} form={form} /> : null}
    </li>
  );
}

function Changes({ view }: { view: ChatView }) {
  // A live view can move an instruction out of To check before the reply to its rewrite arrives.
  const [drafts, setDrafts] = useState(new Map<string, string>());
  const edit = (id: string, next: string | null, submitted?: string) => setDrafts((current) => {
    if (submitted !== undefined && current.get(id) !== submitted) return current;
    const changed = new Map(current);
    if (next === null) changed.delete(id);
    else changed.set(id, next);
    return changed;
  });
  const change = (row: ChangeRow) => (
    <Change key={row.id} row={row} max={view.maxRewrite} form={view.form ?? null}
      words={drafts.get(row.id) ?? null} setWords={(next, submitted) => edit(row.id, next, submitted)} />
  );
  const missing = [...drafts].filter(([id]) => !view.toCheck.some((row) => row.id === id) && !view.inUse.some((row) => row.id === id));
  return (
    <aside className="chat-changes" aria-label="Your changes">
      <h2>
        Your changes {view.toCheck.length > 0 ? <span className="count">{view.toCheck.length}</span> : null}
      </h2>
      {view.toCheck.length > 0 ? (
        <>
          <h3>To check</h3>
          <ul>{view.toCheck.map(change)}</ul>
        </>
      ) : null}
      {missing.map(([id, text]) => (
        <div key={id} className="chat-change">
          <label>
            This instruction is gone. Copy your draft before closing it.
            <textarea value={text} readOnly />
          </label>
          <button className="quiet" onClick={() => edit(id, null)}>Close draft</button>
        </div>
      ))}
      {view.inUse.length > 0 ? (
        // Folded while there's something to check, as that's what wants you.
        <details open={view.toCheck.length === 0 || view.inUse.some((row) => drafts.has(row.id))}>
          <summary>
            <h3>
              In use <span className="count">{view.inUse.length}</span>
            </h3>
          </summary>
          <ul>{view.inUse.map(change)}</ul>
        </details>
      ) : (
        <p className="empty">No changes in use. What you apply from the chat is listed here, and taken back here too.</p>
      )}
    </aside>
  );
}

interface Undoing {
  said: string;
  undo: Action;
}

/** A file chosen for the message (D-191), by a key of its own: [put] once it's in Files, null while it's uploading. */
interface Chosen {
  key: string;
  name: string;
  put: ChatFile | null;
}

/** The box you write in, with what it replies to over it. What's unsent stays through a move to another page. */
/**
 * What a message is about, from the page's address (6.6.0: *Ask Felix about it* on the Day's sheets): a task, an event or a day,
 * only the fields an `About` has, each a string or an event's start; null where there's none, or it isn't one.
 */
export function aboutFrom(search: string): About | null {
  const raw = new URLSearchParams(search).get("about");
  if (!raw) return null;
  try {
    const parsed: unknown = JSON.parse(raw);
    if (typeof parsed !== "object" || parsed === null) return null;
    const given = parsed as Record<string, unknown>;
    const about: About = {};
    for (const field of ["taskId", "taskTitle", "eventKey", "eventTitle", "day"] as const) {
      if (typeof given[field] === "string") about[field] = given[field];
    }
    if (typeof given.eventStart === "number") about.eventStart = given.eventStart;
    return about.taskId || about.eventKey || about.day ? about : null;
  } catch {
    return null;
  }
}

/**
 * The message the box sends: [text] as [id], replying to what's [replying] (chosen, or offered), else to his nudge the box answers
 * by itself ([quiet]); with what it's [about], where *Ask Felix about it* gave a subject, and then to nothing it didn't choose, so
 * the words go as a turn about that subject, not as the answer to a question about something else (6.6.0). Its [photos] and its
 * [files], already in Files (D-191), each only where there are some.
 */
export function messageOf(text: string, id: string, replying: ChatQuote | null, quiet: string | null, about: About | null, photos: { hash: string; kept: boolean }[] = [], files: ChatFile[] = []) {
  const replyTo = replying?.id ?? (about ? null : quiet);
  return { type: "SendMessage" as const, text, id, replyTo, takeItsSubject: replying !== null, ...(about ? { about } : {}), ...(photos.length > 0 ? { photos } : {}), ...(files.length > 0 ? { files } : {}) };
}

/** What [about] is, in a few words, as the phone's chip over its box says it. */
export function aboutLine(about: About): string {
  return `About ${about.taskTitle ?? about.eventTitle ?? about.day ?? "it"}`;
}

function Preview({ jpeg }: { jpeg: Blob }) {
  const image = useRef<HTMLImageElement>(null);
  useEffect(() => {
    const url = URL.createObjectURL(jpeg);
    if (image.current) image.current.src = url;
    return () => URL.revokeObjectURL(url);
  }, [jpeg]);
  return <img ref={image} alt="A photo to send" />;
}

function Box({ view, replying, chosen, sent, letGo, about, dropAbout }: { view: ChatView; replying: ChatQuote | null; chosen: boolean; sent: () => void; letGo: () => void; about: About | null; dropAbout: () => void }) {
  const [draft, setDraft] = useState(() => sessionStorage.getItem(DRAFT) ?? "");
  const [said, setSaid] = useState<string | null>(null);
  // The photos chosen for it (6.8.0), shrunk as they're chosen as a check's pages are, each with its name, [view.maxPhotos] at most;
  // and the tick box, ticked each time they're shown.
  const [photos, setPhotos] = useState<{ key: string; picture: Picture | null }[]>([]);
  const preparing = photos.some((photo) => !photo.picture);
  const [deleting, setDeleting] = useState(true);
  const picker = useRef<HTMLInputElement>(null);
  // The files chosen for it (D-191), each put in Files as it's chosen, so the message only names them; [MAX_FILES] at most.
  const [files, setFiles] = useState<Chosen[]>([]);
  const filePicker = useRef<HTMLInputElement>(null);
  const uploading = files.some((file) => file.put === null);
  const change = (text: string) => {
    setDraft(text);
    sessionStorage.setItem(DRAFT, text);
  };
  const chose = (files: FileList | null) => {
    if (!files || files.length === 0) return;
    const room = view.maxPhotos - photos.length;
    if (files.length > room) setSaid(`Only ${view.maxPhotos} photos go with a message.`);
    if (photos.length === 0) setDeleting(true);
    const taken = Array.from(files).slice(0, room).map((file) => ({ file, key: crypto.randomUUID() }));
    if (picker.current) picker.current.value = "";
    // Reserve each place at once. A result can fill only its own place, if it's still there.
    setPhotos((was) => [...was, ...taken.map(({ key }) => ({ key, picture: null }))].slice(0, view.maxPhotos));
    void (async () => {
      // One at a time: several pictures decoded at once can be more than a phone's browser holds.
      for (const { file, key } of taken) {
        try {
          const jpeg = await shrunk(file, view.photoSide);
          const picture = { hash: await photoHash(jpeg), jpeg };
          setPhotos((was) => was.some((other) => other.picture?.hash === picture.hash)
            ? was.filter((slot) => slot.key !== key)
            : was.map((slot) => slot.key === key ? { key, picture } : slot));
        } catch {
          setPhotos((was) => was.filter((slot) => slot.key !== key));
          setSaid("That picture couldn't be read.");
        }
      }
    })();
  };
  const attach = (list: FileList | null) => {
    if (!list || list.length === 0) return;
    const room = MAX_FILES - files.length;
    if (list.length > room) setSaid(`Only ${MAX_FILES} files go with a message.`);
    const taken = Array.from(list).slice(0, room).map((file) => ({ file, key: crypto.randomUUID() }));
    if (filePicker.current) filePicker.current.value = "";
    setFiles((was) => [...was, ...taken.map(({ file, key }) => ({ key, name: file.name, put: null }))].slice(0, MAX_FILES));
    void (async () => {
      // One at a time, as each can be large. One that isn't kept says why, and its chip goes.
      for (const { file, key } of taken) {
        const put = await putFile(file);
        if ("why" in put) {
          setSaid(`${file.name}: ${put.why}`);
          setFiles((was) => was.filter((one) => one.key !== key));
        } else {
          setFiles((was) => was.map((one) => (one.key === key ? { ...one, put } : one)));
        }
      }
    })();
  };
  const go = () => {
    const text = draft.trim();
    if (!text && photos.length === 0 && files.length === 0) return;
    // The message names only what's in Files: one still uploading holds it back.
    if (uploading) {
      setSaid("A file's still uploading.");
      return;
    }
    if (preparing) return;
    const going = photos.flatMap((photo) => photo.picture ? [photo.picture] : []);
    const names = going.map((photo) => photo.hash);
    const put = files.flatMap((file) => (file.put ? [file.put] : []));
    const ids = put.map((file) => file.id);
    // One that may have got there unheard goes again as itself, so it's the one message.
    const lost = lostOne();
    const id = lost?.text === text && (lost.photos ?? []).join() === names.join() && (lost.files ?? []).join() === ids.join() ? lost.id : crypto.randomUUID();
    const message = messageOf(text, id, replying, view.quiet ?? null, about, names.map((hash) => ({ hash, kept: !deleting })), put);
    if (!submitMessage(message, going)) {
      setSaid("This tab couldn't keep a copy for retry. The message hasn't been sent.");
      return;
    }
    sessionStorage.removeItem(LOST);
    change("");
    setPhotos([]);
    setFiles([]);
    setSaid(null);
    sent();
    if (about) dropAbout();
  };
  const key = (event: KeyboardEvent<HTMLTextAreaElement>) => {
    // While an input method composes, Enter is its own: it confirms what's being written.
    if (event.key !== "Enter" || event.shiftKey || event.nativeEvent.isComposing) return;
    event.preventDefault();
    go();
  };
  return (
    <form
      className="chat-box"
      aria-label={`Write to ${view.name}`}
      onSubmit={(event) => {
        event.preventDefault();
        go();
      }}
    >
      {replying ? (
        <div className="replying">
          <span>
            <span className="who">{replying.who === "You" ? "Replying to you" : `Replying to ${replying.who}`}</span>
            <span className="line">{replying.line}</span>
          </span>
          <button type="button" className="quiet" aria-label={chosen ? "Not replying" : "Not replying to this"} onClick={letGo}>
            ×
          </button>
        </div>
      ) : null}
      {about ? (
        <div className="replying about-chip" data-testid="about">
          <span>
            <span className="line">{aboutLine(about)}</span>
          </span>
          <button type="button" className="quiet" aria-label="Not about it" onClick={dropAbout}>
            ×
          </button>
        </div>
      ) : null}
      {photos.length > 0 ? (
        <div className="chosen-photos" role="group" aria-label="Photos to send">
          {photos.map((photo) => (
            <span key={photo.key} className="chosen-photo">
              {photo.picture ? <Preview jpeg={photo.picture.jpeg} /> : <span className="preparing">Preparing…</span>}
              <button
                type="button"
                className="quiet"
                aria-label="Not this one"
                onClick={() => setPhotos((was) => was.filter((other) => other.key !== photo.key))}
              >
                ×
              </button>
            </span>
          ))}
          <label className="delete-after-use">
            <input type="checkbox" checked={deleting} onChange={(event) => setDeleting(event.target.checked)} /> Delete after use
          </label>
        </div>
      ) : null}
      {files.length > 0 ? (
        <div className="chosen-files" role="group" aria-label="Files to send">
          {files.map((file) => (
            <span key={file.key} className="chosen-file">
              <span className="name">{file.name}</span>
              {file.put ? null : <span className="uploading">uploading…</span>}
              <button type="button" className="quiet" aria-label={`Not ${file.name}`} onClick={() => setFiles((was) => was.filter((other) => other.key !== file.key))}>
                ×
              </button>
            </span>
          ))}
        </div>
      ) : null}
      <div className="writing">
        <textarea aria-label={`Tell ${view.name}…`} placeholder={`Tell ${view.name}…`} value={draft} onChange={(event) => change(event.target.value)} onKeyDown={key} maxLength={view.maxText} rows={2} />
        {/* A photo with it (6.8.0), as many as a message takes: any picture, shrunk here. */}
        <label className={photos.length >= view.maxPhotos ? "quiet photo-button disabled" : "quiet photo-button"}>
          Photo
          <input ref={picker} className="hidden" type="file" accept="image/*" multiple disabled={photos.length >= view.maxPhotos} onChange={(event) => chose(event.target.files)} data-testid="chat-photo-input" />
        </label>
        {/* A file with it (D-191), any kind, put in Files as it's chosen. */}
        <label className={files.length >= MAX_FILES ? "quiet photo-button disabled" : "quiet photo-button"}>
          File
          <input ref={filePicker} className="hidden" type="file" multiple disabled={files.length >= MAX_FILES} onChange={(event) => attach(event.target.files)} data-testid="chat-file-input" />
        </label>
        {/* A photo or a file alone is a message: each counts as words. */}
        <button className="button" disabled={(!draft.trim() && photos.length === 0 && files.length === 0) || uploading || preparing}>
          Send
        </button>
      </div>
      <Said said={said} />
    </form>
  );
}

function Foot({ children }: { children: ReactNode }) {
  return <div className="chat-foot">{children}</div>;
}

/** The chat, the website's home (D-121): the phone's, a message at a time, and what's still to come read as it's looked at (Q120). */
export function ChatPage({ go }: { go: Go }) {
  const [earlier, setEarlier] = useState(0);
  // What it's about, from the address *Ask Felix about it* came by (6.6.0); let go of with the address's mention of it.
  const [about, setAbout] = useState<About | null>(() => aboutFrom(location.search));
  const dropAbout = useCallback(() => {
    setAbout(null);
    const url = new URL(location.href);
    if (url.searchParams.has("about")) {
      url.searchParams.delete("about");
      history.replaceState(null, "", url.pathname + url.search + url.hash);
    }
  }, []);
  const [reach, setReach] = useState<string | null>(null);
  // Asked again once a wait's gone on: that a call's running changes no store, so nothing else says it has.
  const [looked, setLooked] = useState(0);
  const load = useCallback(() => api.chat(earlier, reach), [earlier, reach, looked]);
  const { value: view, failed } = useLive(load);

  // The line over what was new, kept for this visit: the chat's own moves as it's read.
  const [line, setLine] = useState<string | null | undefined>(undefined);
  const leftFrom = useRef<ChatView | null>(null);
  if (view && line === undefined && view !== leftFrom.current) setLine(view.firstUnread ?? null);

  const [chosen, setChosen] = useState<ChatRow | null>(null);
  const [declined, setDeclined] = useState<string | null>(null);
  const [undoing, setUndoing] = useState<Undoing | null>(null);
  const [asking, setAsking] = useState<ChatButton | null>(null);
  const [said, setSaid] = useState<string | null>(null);

  const list = useRef<HTMLDivElement>(null);
  const atFoot = useRef(true);
  const placed = useRef(false);
  const height = useRef(0);
  const loading = useRef(false);
  const target = useRef<string | null>(null);
  const visit = useRef<Visit | null>(null);
  const shown = useRef(view);
  useEffect(() => {
    shown.current = view;
  });

  const afterMs = view?.readAfterMs ?? null;
  useEffect(() => {
    if (afterMs === null) return;
    const here = new Visit(afterMs);
    visit.current = here;
    const leave = () => {
      const seen = here.left();
      const was = shown.current;
      if (seen && was?.canChange && was.newestAt) readTo(was.newestAt);
      leftFrom.current = was ?? null;
      setLine(undefined);
    };
    const moved = () => {
      if (document.hidden) leave();
      else here.shown();
    };
    if (!document.hidden) here.shown();
    document.addEventListener("visibilitychange", moved);
    return () => {
      document.removeEventListener("visibilitychange", moved);
      leave();
    };
  }, [afterMs]);

  const rows = view?.rows;
  const typing = view?.typing;
  const cancelAfterMs = view?.cancelAfterMs;
  useEffect(() => {
    if (!typing || cancelAfterMs === undefined) return;
    const timer = setTimeout(() => setLooked((times) => times + 1), cancelAfterMs);
    return () => clearTimeout(timer);
  }, [typing, cancelAfterMs]);
  useLayoutEffect(() => {
    const box = list.current;
    if (!box || !rows) return;
    const row = (id: string | null | undefined) => (id ? document.getElementById(`message-${id}`) : null);
    if (!placed.current) {
      placed.current = true;
      const first = row(line);
      if (first) first.scrollIntoView({ block: "start" });
      else box.scrollTop = box.scrollHeight;
    } else if (loading.current) {
      loading.current = false;
      box.scrollTop += box.scrollHeight - height.current;
    } else if (atFoot.current) {
      box.scrollTop = box.scrollHeight;
    }
    const wanted = row(target.current);
    if (wanted) {
      wanted.scrollIntoView({ block: "center" });
      target.current = null;
    }
    height.current = box.scrollHeight;
  }, [rows, typing, line]);

  if (!view) return failed ? <p className="problem">The chat couldn't be read. It tries again with the next change.</p> : null;

  const offered = view.offer && view.offer.id !== declined ? view.offer : null;
  const picked = chosen && view.rows.some((row) => row.id === chosen.id) ? chosen : null;
  // A subject given takes the place of the reply the box offers by itself: the words are about it (6.6.0).
  const replying: ChatQuote | null = picked ? { id: picked.id, who: picked.yours ? "You" : view.name, line: (picked.texts.at(-1) ?? "").trim().split("\n")[0] ?? "" } : about ? null : offered;
  const own = view.rows.find((row) => row.id === picked?.id)?.chips ?? [];
  const chips: ChatChip[] = own.length > 0 ? own : view.chips;

  const scrolled = () => {
    const box = list.current;
    if (!box) return;
    atFoot.current = box.scrollHeight - box.scrollTop - box.clientHeight < NEAR_FOOT;
    if (box.scrollTop < NEAR_TOP && view.more && !loading.current) earlierPage();
  };
  const earlierPage = () => {
    if (list.current) height.current = list.current.scrollHeight;
    loading.current = true;
    setEarlier(view.earlier + view.page);
  };
  const quoted = (id: string) => {
    target.current = id;
    const there = document.getElementById(`message-${id}`);
    if (there) {
      there.scrollIntoView({ block: "center" });
      target.current = null;
    } else {
      setReach(id);
    }
  };
  const mark = (action: Action) => {
    void send(action)
      .then((outcome) => {
        if (outcome.state !== "applied") setSaid(outcome.why ?? "That couldn't be done.");
        const undo = outcome.undo;
        if (!undo) return;
        const marked = undo.marked as { ids: string[] };
        setUndoing({ said: marked.ids.length === 1 ? "Marked answered" : `${marked.ids.length} marked answered`, undo });
        setTimeout(() => setUndoing((now) => (now?.undo === undo ? null : now)), outcome.undoForMs ?? view.undoMs);
      })
      .catch(() => setSaid("That didn't reach the server. Try again."));
  };
  const answered = (chip: ChatChip) => {
    if (picked) setChosen(null);
    visit.current?.sent();
    void saying(chip.send).then(setSaid);
  };
  const clear = () => {
    const action = asking?.action;
    setAsking(null);
    if (action) void saying(action).then(setSaid);
  };
  const doing: Doing = { reply: setChosen, mark, quoted };

  return (
    <main className="chat-page">
      <section className="chat" aria-label={view.name}>
        <header>
          <h1>{view.name}</h1>
          <div className="chat-buttons">
            {view.markAll ? (
              <button className="quiet" onClick={() => view.markAll && mark(view.markAll)}>
                Mark all answered
              </button>
            ) : null}
            <Link to="/settings" go={go}>
              What {view.name} remembers
            </Link>
            {view.clear ? (
              <button className="quiet" onClick={() => setAsking(view.clear ?? null)}>
                {view.clear.label}
              </button>
            ) : null}
          </div>
        </header>
        {asking ? (
          <div className="asking" role="alertdialog" aria-label={asking.confirm ?? asking.label}>
            <p className="title">{asking.confirm}</p>
            {asking.detail ? <p>{asking.detail}</p> : null}
            <div className="buttons">
              <button className="button" onClick={clear}>
                Clear
              </button>
              <button className="quiet" onClick={() => setAsking(null)}>
                Cancel
              </button>
            </div>
          </div>
        ) : null}
        <div className="chat-list" ref={list} onScroll={scrolled} data-testid="chat-list">
          {view.claudeOff ? <p className="problem">{view.claudeOff}</p> : null}
          {view.intro ? (
            <div className="chat-intro">
              <p>{view.intro}</p>
              <ul>
                {view.examples.map((example) => (
                  <li key={example}>“{example}”</li>
                ))}
              </ul>
            </div>
          ) : null}
          {view.more ? (
            <button className="quiet earlier" onClick={earlierPage}>
              Earlier messages
            </button>
          ) : null}
          {view.rows.map((row) => (
            <div key={row.id}>
              {row.day ? <p className="chat-day">{row.day}</p> : null}
              {row.id === line ? (
                <p className="chat-new">
                  <span>New messages</span>
                </p>
              ) : null}
              <Message row={row} view={view} doing={doing} go={go} />
            </div>
          ))}
          {view.typing ? <Typing view={view} /> : null}
        </div>
        {undoing ? (
          <Foot>
            <span role="status">{undoing.said}</span>
            <button
              className="quiet"
              onClick={() => {
                void saying(undoing.undo).then(setSaid);
                setUndoing(null);
              }}
            >
              Undo
            </button>
          </Foot>
        ) : null}
        <Said said={said} />
        {chips.length > 0 ? (
          <div className="chat-chips" role="group" aria-label="His replies">
            {chips.map((chip) => (
              <button key={chip.words} className="chip" onClick={() => answered(chip)}>
                {chip.words}
              </button>
            ))}
          </div>
        ) : null}
        {view.canChange ? <PendingMessages side={view.photoSide} /> : null}
        {view.canChange ? (
          <Box
            view={view}
            replying={replying}
            chosen={picked !== null}
            sent={() => {
              visit.current?.sent();
              setChosen(null);
              atFoot.current = true;
            }}
            letGo={() => {
              if (picked) setChosen(null);
              else setDeclined(view.offer?.id ?? null);
            }}
            about={about}
            dropAbout={dropAbout}
          />
        ) : (
          <p className="chat-read-only">To write to {view.name}, use the phone for now.</p>
        )}
      </section>
      <Changes view={view} />
    </main>
  );
}
