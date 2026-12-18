import { readdirSync, readFileSync, writeFileSync } from "node:fs";
import { join } from "node:path";
import { request } from "@playwright/test";

const STORES = ["tasks.json", "settings.json", "session.json", "log.json", "instructions.json", "school.json", "model.json", "learning.json", "needs.json"];

const HOUR = 3_600_000;

/** The zone the servers are seeded with, as the phone says it: their day is the owner's, whatever the machine's zone. */
export const ZONE = "Europe/London";

/**
 * A made-up chat, about now: what's new, what waits, what he looked up and his cards, over the month the archive holds. All of it's
 * made up here, as the fixtures' times would be weeks old.
 */
function chatFrom(shape: string, now: number) {
  const his = (id: string, hoursAgo: number, text: string, more: object = {}) => ({ id, from: "Claude", text, at: now - hoursAgo * HOUR, ...more });
  const yours = (id: string, hoursAgo: number, text: string, more: object = {}) => ({ id, from: "You", text, at: now - hoursAgo * HOUR, answeredAt: now - hoursAgo * HOUR, ...more });
  const question = (id: string, hoursAgo: number, which: string) =>
    his(id, hoursAgo, `How did the ${which} made-up worksheet go?`, {
      kind: "Completions",
      byApp: true,
      asks: [{ taskId: `own:made-up-${which}`, title: `The ${which} made-up worksheet`, doneAt: now - (hoursAgo + 1) * HOUR }],
      suggestedReplies: ["harder", "about right", "easier"],
    });
  const chat = {
    ...JSON.parse(readFileSync(join(shape, "chat.json"), "utf-8")),
    readAt: now - 3 * HOUR,
    messages: [
      yours("seed-reply", 40, "An answer to something long ago", { replyTo: "seed-old-asked" }),
      yours("seed-week", 39, "How's the week looking?"),
      his("seed-his", 38, "Busy, but it fits.", {
        unsent: ["Full, but fine."],
        searched: ["made-up words"],
        sources: [
          { title: "A made-up page", url: "https://example.com/made-up" },
          { title: "Not a page to follow", url: "javascript:void(0)" },
        ],
      }),
      his("seed-shows", 37, "Here's the one to look at.", { proposals: [{ id: "seed-card", open: "own:seed" }] }),
      his("seed-start", 36, "Just the first ten minutes of it.", { kind: "Start", proposals: [{ id: "seed-session", open: "own:seed", session: { stepId: "", stepTitle: "" } }] }),
      question("seed-first", 30, "first"),
      question("seed-second", 29, "second"),
      his("seed-new", 2, "A new word for you"),
    ],
  };
  const at = now - 960 * HOUR;
  const month = new Date(at).toISOString().slice(0, 7);
  const archive = {
    ...JSON.parse(readFileSync(join(shape, "chat-archive.json"), "utf-8")),
    messages: [
      { id: "seed-old-word", from: "Claude", text: "An old word of his", at: at, kind: "Morning", suggestedReplies: ["Yes"] },
      { id: "seed-old-asked", from: "Claude", text: "An old question of his", at: at + HOUR },
    ],
  };
  return [
    { name: "chat.json", version: chat.version, text: JSON.stringify(chat) },
    { name: `chat-archive-${month}.json`, version: archive.version, text: JSON.stringify(archive) },
  ];
}

/** By day, then by the version's numbers, as in Fixtures.storeShapes. */
export function newestShape(directories: string[]) {
  const order = new Intl.Collator("en", { numeric: true });
  const unexpected = directories.filter((name) => !/^\d{4}-\d{2}-\d{2}(-\d+(\.\d+)*)?$/.test(name));
  if (unexpected.length) throw new Error(`Unexpected fixtures/stores/ folders: ${unexpected.join(", ")}`);
  const newest = [...directories].sort(order.compare).at(-1);
  if (!newest) throw new Error("No fixtures/stores/<date>/");
  return newest;
}

export function seedStores(shape: string) {
  const given = STORES.map((name) => {
    const text = readFileSync(join(shape, name), "utf-8");
    return { name, version: JSON.parse(text).version ?? 1, text };
  });
  // A task of your own for his card to show, with the fixture's as they are.
  const tasks = given.find((store) => store.name === "tasks.json");
  if (!tasks) throw new Error("No tasks.json");
  const held = JSON.parse(tasks.text);
  const now = Date.now();
  held.tasks = [...held.tasks, { id: "own:seed", source: "Own", sourceId: "seed", title: "A task he shows you", kind: "Homework", firstSeenAt: now, lastSeenAt: now, status: "Open" }];
  // The school's mail with no read waiting, so one can be asked for, and no PC there: none is paired here.
  const needs = given.find((store) => store.name === "needs.json");
  if (!needs) throw new Error("No needs.json");
  const waiting = JSON.parse(needs.text);
  waiting.school.askedAt = null;
  waiting.pc = { there: false, since: waiting.pc.since };
  // Claude's spend looking wrong today, as a day's alert is only said on its day.
  const model = given.find((store) => store.name === "model.json");
  if (!model) throw new Error("No model.json");
  const spent = JSON.parse(model.text);
  spent.unusual = { day: new Intl.DateTimeFormat("en-CA", { timeZone: ZONE }).format(new Date(now)), says: "Claude has cost a made-up lot today." };
  return [
    ...given.filter((store) => store !== tasks && store !== needs && store !== model),
    { ...model, text: JSON.stringify(spent) },
    { ...tasks, text: JSON.stringify(held) },
    { ...needs, text: JSON.stringify(waiting) },
    ...chatFrom(shape, now),
  ];
}

/** Check what the phone sends before the server can migrate it. Every archive month has the archive's shape. */
export function checkVersions(stores: ReturnType<typeof seedStores>, versions: Record<string, number>) {
  for (const store of stores) {
    const name = store.name.startsWith("chat-archive-") ? "chat-archive.json" : store.name;
    const expected = versions[name];
    if (expected == null || store.version !== expected || (JSON.parse(store.text).version ?? 1) !== expected) {
      throw new Error(`Wrong fixture version for ${store.name}: sent ${store.version}, server expects ${expected}`);
    }
  }
}

/** Signs in, pairs a phone and sends the newest made-up stores, as the phone would, so the pages have something to show. */
async function seeded(server: string, sessionFile: string, commands: boolean) {
  const api = await request.newContext({ baseURL: server });
  const root = join("..", "fixtures", "stores");
  const newest = newestShape(readdirSync(root, { withFileTypes: true }).filter((entry) => entry.isDirectory()).map((entry) => entry.name));
  const stores = seedStores(join(root, newest));
  if (!commands) {
    // Two different days in the mirror's first week. Only the completion draws a bar, even with a long timer on the other day.
    const log = stores.find((store) => store.name === "log.json");
    if (!log) throw new Error("No log.json");
    const record = JSON.parse(log.text);
    const doneAt = new Date().setUTCHours(12, 0, 0, 0) - 24 * HOUR;
    record.completions = [{ ...record.completions[0], doneAt, workedMin: 0 }];
    record.sessions = [{ ...record.sessions[0], className: "A timed task", startedAt: doneAt - 24 * HOUR, minutes: 90 }];
    log.text = JSON.stringify(record);
  }
  const version = await api.get("/api/version");
  if (!version.ok()) throw new Error(`Reading store versions failed: ${version.status()}`);
  checkVersions(stores, (await version.json()).stores);
  const signedIn = await api.post("/api/test/signin");
  if (!signedIn.ok()) throw new Error(`Test sign-in failed: ${signedIn.status()}`);
  const headers = { "X-Requested-With": "test" };
  const { code } = await (await api.post("/api/devices/pair", { headers })).json();
  const { token } = await (await api.post("/api/devices/claim", { data: { code, name: "Test phone" } })).json();
  const seeded = await api.post("/api/stores/seed", {
    headers: { Authorization: `Bearer ${token}`, "X-Protocol": "1" },
    data: { zone: ZONE, build: "e2e", stores },
  });
  if (!seeded.ok()) throw new Error(`Seeding failed: ${seeded.status()}`);
  const answer = await seeded.json();
  if (answer.refused.length > 0) throw new Error(`Stores refused: ${answer.refused}`);
  if (commands) {
    const over = await api.post("/api/test/commands");
    if (!over.ok()) throw new Error(`Going over to commands failed: ${over.status()}`);
  }
  // The session for the browser: the same cookie on the website's own origin.
  const state = await api.storageState();
  const cookies = state.cookies.map((c) => ({ ...c, domain: "127.0.0.1" }));
  writeFileSync(sessionFile, JSON.stringify({ cookies, origins: [] }));
  await api.dispose();
}

/** Each server's its own: one mirroring, as the site is till the switch, and one applying commands. */
export default async function globalSetup() {
  await seeded("http://127.0.0.1:8090", "e2e/.state.json", false);
  await seeded("http://127.0.0.1:8091", "e2e/.state-writes.json", true);
}
