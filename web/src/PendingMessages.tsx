import { useSyncExternalStore } from "react";
import { saying, sendChatPhoto, sessionEnded, SIGNED_OUT } from "./api";
import { Asking } from "./AskFirst";
import type { messageOf } from "./Chat";
import { shrunk } from "./PhotoTasks";
import { photoHash } from "./photos";

type Message = ReturnType<typeof messageOf>;
export interface Picture {
  hash: string;
  jpeg: Blob;
}

/** One immutable message, with its own command receipt. No photo bytes go in browser storage. */
interface Submission {
  action: Message;
  at: number;
  uploaded: boolean;
}

interface Waiting {
  submission: Submission;
  pictures: Picture[];
  why: string | null;
}

const PREFIX = "chat-pending-";
const interrupted = "No answer came back. This message may already be in the chat.";

/** A navigation within the site keeps the pictures in memory. A reload can interrupt an upload or lose its answer. */
function restore(): Waiting[] {
  const saved: Waiting[] = [];
  let keys: string[];
  try {
    keys = Object.keys(sessionStorage);
  } catch {
    return saved;
  }
  for (const key of keys) {
    if (!key.startsWith(PREFIX)) continue;
    try {
      const submission: Submission = JSON.parse(sessionStorage.getItem(key) ?? "null");
      if (submission.action.type === "SendMessage" && key === PREFIX + submission.action.id) {
        saved.push({ submission, pictures: [], why: interrupted });
      }
    } catch {
      // Leave an unreadable entry alone. It mustn't prevent the chat opening.
    }
  }
  return saved.sort((a, b) => a.submission.at - b.submission.at);
}

// The answer can come after leaving Chat. Keep each retry separate even if the answers arrive out of order.
let waiting = restore();
const listeners = new Set<() => void>();
const subscribe = (listener: () => void) => {
  listeners.add(listener);
  return () => listeners.delete(listener);
};

function show(next: Waiting[]) {
  waiting = next;
  listeners.forEach((listener) => listener());
}

window.addEventListener(SIGNED_OUT, () => show([]));

function forget(one: Waiting) {
  sessionStorage.removeItem(PREFIX + one.submission.action.id);
  show(waiting.filter((item) => item !== one));
}

function remember(submission: Submission) {
  sessionStorage.setItem(PREFIX + submission.action.id, JSON.stringify(submission));
}

/** Retry exactly the message that failed. A photo already sent may have been read and deleted since. */
async function attempt(one: Waiting, selected?: { files: File[]; side: number }) {
  if (!waiting.includes(one) || sessionEnded()) return;
  let { submission, pictures } = one;
  const { action, at } = submission;
  const sending = { ...one, why: null };
  show(waiting.map((item) => item === one ? sending : item));
  const fail = (why: string) => show(waiting.map((item) => item === sending ? { submission, pictures, why } : item));
  if (!submission.uploaded) {
    try {
      if (selected) {
        const wanted = action.photos ?? [];
        if (selected.files.length !== wanted.length) return fail("Choose the same photos to retry this message.");
        const chosen: Picture[] = [];
        for (const file of selected.files) {
          const jpeg = await shrunk(file, selected.side);
          chosen.push({ hash: await photoHash(jpeg), jpeg });
        }
        if (!wanted.every(({ hash }) => chosen.some((photo) => photo.hash === hash))) {
          return fail("Choose the same photos to retry this message.");
        }
        pictures = chosen;
      }
      if (!pictures.length) return fail("Choose the same photos to retry this message.");
      for (const photo of pictures) await sendChatPhoto(photo.hash, photo.jpeg);
      if (sessionEnded()) return;
      const sent = { ...submission, uploaded: true };
      remember(sent);
      submission = sent;
      pictures = [];
    } catch {
      return fail("The photos didn't reach the server. Try again.");
    }
  }
  const why = await saying(action, { id: action.id, at });
  if (sessionEnded()) return;
  if (why === null) forget(sending);
  else fail(why);
}

/** Keep the exact command before clearing the box, so even a reload can retry it with the same ID. */
export function submitMessage(action: Message, pictures: Picture[]): boolean {
  if (sessionEnded()) return false;
  const submission = { action, at: Date.now(), uploaded: pictures.length === 0 };
  try {
    remember(submission);
  } catch {
    return false;
  }
  const one = { submission, pictures, why: null };
  show([...waiting, one]);
  void attempt(one);
  return true;
}

export function PendingMessages({ side }: { side: number }) {
  const messages = useSyncExternalStore(subscribe, () => waiting);
  if (messages.length === 0) return null;
  return (
    <section className="chat-pending" aria-label="Messages to retry">
      {messages.map((one) => {
        const { action, uploaded } = one.submission;
        const photos = action.photos?.length ?? 0;
        return (
          <div key={action.id}>
            <p role="status">{one.why ?? "Sending…"}</p>
            {action.about ? <p>About {action.about.taskTitle ?? action.about.eventTitle ?? action.about.day ?? "it"}</p> : null}
            <p>{action.text}</p>
            {action.files?.map((file) => <p key={file.id}>{file.name}</p>)}
            {photos ? <p>{photos} {photos === 1 ? "photo" : "photos"}</p> : null}
            {one.why ? (
              <div className="chat-buttons">
                {uploaded || one.pictures.length ? (
                  <button className="button" onClick={() => void attempt(one)}>Retry</button>
                ) : (
                  <label className="button">
                    Choose the same photos to retry
                    <input className="hidden" type="file" accept="image/*" multiple onChange={(event) => {
                      const files = Array.from(event.target.files ?? []);
                      if (files.length) void attempt(one, { files, side });
                    }} />
                  </label>
                )}
                <Asking label="Dismiss" title="Dismiss this retry?" detail="This won't remove a message that reached the chat." yes="Dismiss" no="Keep it" go={() => forget(one)} />
              </div>
            ) : null}
          </div>
        );
      })}
    </section>
  );
}
