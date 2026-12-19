import type { Action, Asked, BackupView, ChatFile, ChatView, DeviceLine, FilesView, ImportResult, NoticesView, Outcome, PairingCode, PhotoRead, ReviewsView, RevokedStop, SettingsView, SetupView, StatsView, SwitchesChange, SwitchesView, TaskAsk, TaskView, WeekView, WorkView } from "./types";

/** A request the server answered with a refusal. */
export class ApiError extends Error {
  constructor(readonly status: number) {
    super(`The server answered ${status}`);
  }
}

// A cross-site form can't send this header: the server needs it on whatever changes something.
const CHANGING = { "X-Requested-With": "decrastination" };

const UNREACHED = "That didn't reach the server. Try again.";

/** The event the site hears the box is asleep by (Q211): every page but the switches is refused while it is. */
export const ASLEEP = "decrastination-asleep";

/** This page never signs in again. Following the sign-in link loads a new page. */
export const SIGNED_OUT = "decrastination-signed-out";
let ended = false;

export function sessionEnded() {
  return ended;
}

export function endSession(tellOthers = true) {
  if (ended) return;
  ended = true;
  sessionStorage.clear();
  document.title = "Decrastination";
  window.dispatchEvent(new Event(SIGNED_OUT));
  // The storage event reaches the other tabs. No part of the session or draft leaves the tab.
  if (tellOthers) {
    try {
      localStorage.setItem(SIGNED_OUT, crypto.randomUUID());
    } catch {
      // Storage may be full or blocked. Each tab also checks the session on return.
    }
  }
}

/** A refusal ends the session for file and photo transfers too. */
export async function sessionFetch(path: string, init?: RequestInit): Promise<Response> {
  if (ended) throw new ApiError(401);
  const response = await fetch(path, { credentials: "same-origin", ...init });
  if (response.status === 401) endSession();
  if (ended) throw new ApiError(401);
  return response;
}

async function read<T>(path: string, init?: RequestInit): Promise<T> {
  const response = await sessionFetch(path, init);
  if (response.status === 503) window.dispatchEvent(new Event(ASLEEP));
  if (!response.ok) throw new ApiError(response.status);
  return (response.status === 204 ? undefined : await response.json()) as T;
}

function posting(body: unknown): RequestInit {
  return { method: "POST", headers: { ...CHANGING, "Content-Type": "application/json" }, body: JSON.stringify(body) };
}

export const api = {
  me: () => read<{ signedIn: boolean }>("/api/me"),
  work: () => read<WorkView>("/api/views/work"),
  chat: (earlier: number, reach: string | null) => read<ChatView>(`/api/views/chat?earlier=${earlier}${reach ? `&reach=${encodeURIComponent(reach)}` : ""}`),
  notices: () => read<NoticesView>("/api/views/notices"),
  stats: (period: string | null) => read<StatsView>(`/api/views/stats${period ? `?period=${encodeURIComponent(period)}` : ""}`),
  week: () => read<WeekView>("/api/views/week"),
  reviews: () => read<ReviewsView>("/api/views/reviews"),
  backup: () => read<BackupView>("/api/views/backup"),
  setup: () => read<SetupView>("/api/views/setup"),
  task: (id: string) => read<TaskView>(`/api/views/task/${encodeURIComponent(id)}`),
  settings: () => read<SettingsView>("/api/views/settings"),
  switches: () => read<SwitchesView>("/api/switches"),
  switch: (change: SwitchesChange) => read<SwitchesView>("/api/switches", posting(change)),
  setCredentials: (given: Record<string, string>) => read<{ held: string[] }>("/api/credentials", posting(given)),
  devices: () => read<DeviceLine[]>("/api/devices"),
  revokedStops: () => read<RevokedStop[]>("/api/devices/stops"),
  confirmStop: ({ job, worker, since }: RevokedStop) => read<undefined>(`/api/devices/stops/${encodeURIComponent(job)}`, posting({ worker, since, stoppedAndChecked: true })),
  pair: (kind: "phone" | "worker" = "phone") => read<PairingCode>(`/api/devices/pair?kind=${kind}`, { method: "POST", headers: CHANGING }),
  revoke: (id: string) => read<undefined>(`/api/devices/${encodeURIComponent(id)}`, { method: "DELETE", headers: CHANGING }),
  signOut: () => read<{ signedIn: boolean }>("/api/auth/logout", { method: "POST", headers: CHANGING }),
  pushKeep: (asked: { endpoint: string; p256dh: string; auth: string; channels: string[] }) => read<undefined>("/api/push/subscription", posting(asked)),
  pushChannels: (endpoint: string) => read<{ channels: string[] }>("/api/push/channels", posting({ endpoint })),
  pushForget: (endpoint: string) => read<undefined>("/api/push/forget", posting({ endpoint })),
  files: () => read<FilesView>("/api/files"),
  deleteFile: (id: string) => read<undefined>(`/api/files/${encodeURIComponent(id)}`, { method: "DELETE", headers: CHANGING }),
};

/** The most a file in Files can be (D-191), and what's said of one past it: the server's own (`FileStore.MAX_FILE`). */
export const MAX_FILE_BYTES = 200 * 1024 * 1024;
export const FILE_TOO_BIG = "A file is 200 MB at most";

/**
 * [file] put in Files as it is (D-191), under its own name and type: what a message names it by, or why it wasn't kept, in words to
 * show. One past [MAX_FILE_BYTES] isn't sent at all, as the server would only refuse it once it's all been sent.
 */
export async function putFile(file: File): Promise<ChatFile | { why: string }> {
  if (file.size > MAX_FILE_BYTES) return { why: FILE_TOO_BIG };
  try {
    const answer = await sessionFetch(`/api/files?name=${encodeURIComponent(file.name)}`, {
      method: "POST",
      headers: { ...CHANGING, "Content-Type": file.type || "application/octet-stream" },
      body: file,
    });
    if (answer.status === 503) window.dispatchEvent(new Event(ASLEEP));
    if (answer.ok) return (await answer.json()) as ChatFile;
    if (answer.status === 413) return { why: FILE_TOO_BIG };
    // The server's words where it gave some (`{ error }`), as for a file that wasn't the length it said.
    const problem = (await answer.json().catch(() => null)) as { error?: string } | null;
    return { why: problem?.error || UNREACHED };
  } catch {
    return { why: UNREACHED };
  }
}

/** [jpeg], a photo of homework, read into tasks to check: a call to Claude, so only at your asking. */
export function readPhoto(jpeg: Blob): Promise<PhotoRead> {
  return read<PhotoRead>("/api/photos/tasks", { method: "POST", headers: { ...CHANGING, "Content-Type": "image/jpeg" }, body: jpeg });
}

/** A chat photo to the server by its name (6.8.0), ahead of the message that names it, as the phone's goes ahead of its commands. */
export async function sendChatPhoto(hash: string, jpeg: Blob): Promise<void> {
  const answer = await sessionFetch(`/api/chat-photos/${hash}`, { method: "POST", headers: { "X-Requested-With": "decrastination", "Content-Type": "image/jpeg" }, body: jpeg });
  if (!answer.ok) throw new ApiError(answer.status);
}

/** [action] as a command, made here: the server applies it through its owner, and says what came of it (D-140). */
export async function send(action: Action, original?: { id: string; at: number }): Promise<Outcome> {
  const commands = [{ id: original?.id ?? crypto.randomUUID(), at: original?.at ?? Date.now(), action }];
  const outcomes = await read<Outcome[]>("/api/commands", posting({ commands }));
  const outcome = outcomes[0];
  if (!outcome || (original && outcome.id !== original.id)) throw new Error("No answer for the command");
  return outcome;
}

/** What came of [action], for the line under the buttons: nothing, if it went through. */
export async function saying(action: Action, original?: { id: string; at: number }): Promise<string | null> {
  try {
    const outcome = await send(action, original);
    return outcome.state === "applied" ? null : (outcome.why ?? "That couldn't be done.");
  } catch {
    return UNREACHED;
  }
}

/** What came of [action], where its owner has something to say of it either way, for the line over the page. */
export async function telling(action: Action): Promise<string | null> {
  try {
    const outcome = await send(action);
    return outcome.why ?? outcome.said ?? null;
  } catch {
    return UNREACHED;
  }
}

/** The backup [file] taken in, in what the server says of it: [tooBig] for one past what it reads, as nothing that size is sent back to say so. */
export async function importing(file: Blob, tooBig: string): Promise<ImportResult> {
  try {
    return await read<ImportResult>("/api/backup/import/keep-controls", { method: "POST", headers: { ...CHANGING, "Content-Type": "application/octet-stream" }, body: file });
  } catch (failure) {
    return { said: failure instanceof ApiError && failure.status === 413 ? tooBig : UNREACHED };
  }
}

/** The reset's copy [name] taken in, in what the server says of it. */
export async function restoring(name: string): Promise<ImportResult> {
  try {
    return await read<ImportResult>("/api/backup/copy/keep-controls", posting({ name }));
  } catch {
    return { said: UNREACHED };
  }
}

/** The week's check-in as the form has it: the server makes it the one the phone's does, and sets off the review. */
export async function checkIn(ask: { week: string; feel: number } & Record<string, string | number>): Promise<Asked> {
  try {
    return await read<Asked>("/api/week/check-in", posting(ask));
  } catch {
    return { done: false, said: UNREACHED };
  }
}

/**
 * The chat read up to [at], the newest message the page showed, on leaving it: kept alive, as the page may be going, and left
 * unsaid if it doesn't get there, as the next visit's read will take it further.
 */
export function readTo(at: number) {
  const commands = [{ id: crypto.randomUUID(), at: Date.now(), action: { type: "ReadChat", now: at } }];
  void sessionFetch("/api/commands", { keepalive: true, ...posting({ commands }) }).catch(() => undefined);
}

/** Your message that waits, asked for again: why not, if it couldn't be. */
export async function tryAgain(): Promise<string | null> {
  try {
    await read<undefined>("/api/chat/try-again", { method: "POST", headers: CHANGING });
    return null;
  } catch {
    return UNREACHED;
  }
}


/** What came of asking [ask] of task [id], the server making it the commands the phone's sheet would. */
export async function asking(id: string, ask: TaskAsk): Promise<Asked> {
  try {
    return await read<Asked>(`/api/tasks/${encodeURIComponent(id)}/ask`, posting(ask));
  } catch {
    return { done: false, said: UNREACHED };
  }
}
