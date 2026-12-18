import { expect, test } from "@playwright/test";
import type { ChatView } from "../src/types";

test("the chat's the home, and while the phone writes it's there to read, with nothing to press", async ({ page }) => {
  await page.goto("/");
  await expect(page.getByTestId("message").filter({ hasText: "A new word for you" })).toBeVisible();
  await expect(page.getByText("To write to Fe, use the phone for now.")).toBeVisible();
  await expect(page.getByRole("form", { name: /^Write to/ })).toHaveCount(0);
  await expect(page.getByRole("button", { name: "Clear the chat" })).toHaveCount(0);
  await expect(page.getByRole("button", { name: "Mark all answered" })).toHaveCount(0);
  await expect(page.getByRole("group", { name: "His replies" })).toHaveCount(0);
  const his = page.getByTestId("message").filter({ hasText: "Busy, but it fits." });
  await expect(his.getByRole("button", { name: "Thumbs up" })).toHaveCount(0);
  await expect(page.getByRole("complementary", { name: "Your changes" }).getByRole("button", { name: "Take back" })).toHaveCount(0);
});

test("a rating in a mirror is read-only and a switch to mirror closes the editor", async ({ page }) => {
  let writable = false;
  await page.route("**/api/views/chat?*", async (route) => {
    const response = await route.fetch();
    const chat: ChatView = await response.json();
    chat.canChange = writable;
    for (const row of chat.rows) {
      if (row.id === "seed-his") row.rating = "Up";
      if (!row.yours) row.ratable = writable;
    }
    await route.fulfill({ response, json: chat });
  });
  await page.goto("/");
  const his = page.getByTestId("message").filter({ hasText: "Busy, but it fits." });
  await expect(his).toContainText("Rated thumbs up");
  const change = his.getByRole("button", { name: /Rated thumbs up/ });
  await expect(change).toHaveCount(0);
  await expect(page.getByRole("button", { name: "Thumbs up" })).toHaveCount(0);
  const refresh = () => page.evaluate(() => document.dispatchEvent(new Event("visibilitychange")));
  writable = true;
  await refresh();
  await change.click();
  const form = his.getByRole("form", { name: "Thumbs up" });
  await expect(form).toBeVisible();
  writable = false;
  await refresh();
  await expect(change).toHaveCount(0);
  await expect(form).toHaveCount(0);
  writable = true;
  await refresh();
  await expect(change).toBeVisible();
  await expect(form).toHaveCount(0);
});

test("the Stats bars count completed tasks and give no credit for a timer alone", async ({ page }) => {
  await page.goto("/stats");
  const section = page.getByRole("region", { name: /^Day by day/ });
  const days = section.getByRole("listitem");
  await expect(days).toHaveCount(7);
  const done = (await days.allTextContents()).findIndex((line) => line.endsWith("1 done"));
  expect(done).toBeGreaterThanOrEqual(0);
  await expect(days.nth(done).locator(".stat-bar i")).toHaveAttribute("style", /width: 100%/);
  await expect(days.nth(done + 1)).toContainText("0 done");
  await expect(days.nth(done + 1).locator(".stat-bar i")).toHaveAttribute("style", /width: 0%/);
  await expect(page.getByRole("region", { name: "Focus sessions" })).toContainText("A timed task");
  await expect(section).toHaveAccessibleName("Day by day Bars show tasks completed");
});

test("Stats shows the record, by period, with nothing to press while the phone writes", async ({ page }) => {
  await page.goto("/stats");
  await expect(page.getByRole("heading", { name: "The last 14 days" })).toBeVisible();
  await expect(page.getByTestId("stat-tile")).toHaveCount(2);
  const days = page.getByRole("region", { name: /^Day by day/ }).getByRole("listitem");
  await expect(days).toHaveCount(7);
  await page.getByRole("button", { name: "Show all 14 days" }).click();
  await expect(days).toHaveCount(14);
  await page.getByRole("button", { name: "Show the last week only" }).click();
  await expect(days).toHaveCount(7);
  const period = page.getByRole("group", { name: "Period" });
  await expect(period.getByRole("button", { name: "2 weeks" })).toHaveAttribute("aria-pressed", "true");
  await period.getByRole("button", { name: "6 weeks" }).click();
  await expect(page.getByRole("heading", { name: "The last 42 days" })).toBeVisible();
  await expect(period.getByRole("button", { name: "6 weeks" })).toHaveAttribute("aria-pressed", "true");
  await expect(page.getByRole("button", { name: "Forget" })).toHaveCount(0);
});

test("This week says the check-in's the phone's while it writes, and shows the latest review", async ({ page }) => {
  await page.goto("/week");
  await expect(page.getByRole("heading", { name: "This week" })).toBeVisible();
  await expect(page.getByRole("form", { name: "This week's check-in" })).toHaveCount(0);
  await expect(page.getByRole("region", { name: /^The week's record, / })).toBeVisible();
});

test("the reviews are there to read, with no Undo while the phone writes", async ({ page }) => {
  await page.goto("/reviews");
  const review = page.getByTestId("review").first();
  await expect(review.getByRole("heading", { name: /^Week of / })).toBeVisible();
  await expect(page.getByRole("button", { name: "Undo" })).toHaveCount(0);
});

test("a backup can be had while the phone writes, with nothing else to press", async ({ page }) => {
  await page.goto("/backup");
  await expect(page.getByRole("heading", { name: "Back up" })).toBeVisible();
  await expect(page.getByText("Restoring and resetting are on the phone for now.")).toBeVisible();
  await expect(page.getByLabel("Import a backup")).toHaveCount(0);
  await expect(page.getByRole("button", { name: "Reset" })).toHaveCount(0);
  const download = page.waitForEvent("download");
  await page.getByRole("link", { name: "Download a backup" }).click();
  expect((await download).suggestedFilename()).toMatch(/^decrastination-\d{4}-\d{2}-\d{2}\.json$/);
});

test("Setup says how each source reads, and Claude", async ({ page }) => {
  await page.goto("/setup");
  const sources = page.getByRole("region", { name: "Sources" }).getByRole("listitem");
  // The four sources, the timetable's row (the made-up stores hold an empty one held back, kept at your word), and WhatsApp.
  await expect(sources).toHaveCount(6);
  await expect(sources.first()).toContainText("Teams Assignments widget");
  const timetable = sources.filter({ hasText: "Power Planner's timetable" });
  await expect(timetable).toContainText("Kept as it was before");
  // This server mirrors, and applies nothing sent: the row says it, with nothing to press (writes.spec.ts has the button).
  await expect(timetable.getByRole("button")).toHaveCount(0);
  await expect(sources.last()).toContainText("Nothing yet: the phone reads it");
  await expect(page.getByRole("region", { name: "Claude" }).getByRole("listitem")).toHaveCount(1);
});

test("Setup asks about an empty timetable held back, and sends the answer pressed", async ({ page }) => {
  const reads = (title: string) => ({ title, done: true, detail: "Reading it works." });
  const answer = (label: string, keep: boolean) => ({ label, action: { type: "AnswerTimetable", keep } });
  const asked = { title: "Power Planner's timetable", done: false, detail: "A made-up line: keep it, or use the empty one?", answers: [answer("Keep the last one", true), answer("Use the empty one", false)] };
  await page.route("**/api/views/setup", (route) => route.fulfill({ json: { saved: [], sources: [reads("Power Planner login"), asked, reads("AnkiDroid access")], claude: reads("Claude") } }));
  const sent: unknown[] = [];
  let outcome: Record<string, unknown> = { id: "x", state: "applied", revision: 1 };
  await page.route("**/api/commands", async (route) => {
    sent.push(route.request().postDataJSON().commands[0].action);
    await route.fulfill({ json: [outcome] });
  });
  await page.goto("/setup");
  const row = page.getByRole("region", { name: "Sources" }).getByRole("listitem").filter({ hasText: "Power Planner's timetable" });
  await expect(row).toContainText("Needs you");
  // A row that asks nothing has no button.
  await expect(page.getByRole("region", { name: "Sources" }).getByRole("button")).toHaveCount(2);
  await row.getByRole("button", { name: "Use the empty one" }).click();
  await expect.poll(() => sent).toEqual([{ type: "AnswerTimetable", keep: false }]);
  await expect(row.getByRole("status")).toHaveCount(0);
  // One that couldn't be applied is said under the buttons.
  outcome = { id: "x", state: "dropped", why: "A made-up reason", revision: 1 };
  await row.getByRole("button", { name: "Keep the last one" }).click();
  await expect(row.getByRole("status")).toHaveText("A made-up reason");
  expect(sent).toEqual([{ type: "AnswerTimetable", keep: false }, { type: "AnswerTimetable", keep: true }]);
});

test("Setup's marked in the bar while it needs you", async ({ page }) => {
  await page.route("**/api/views/notices", (route) => route.fulfill({ json: { unread: 0, setup: true } }));
  await page.goto("/work");
  await expect(page.getByRole("link", { name: "Setup" }).getByRole("img", { name: "needs you" })).toBeVisible();
});

test("Setup's not marked when it doesn't", async ({ page }) => {
  await page.route("**/api/views/notices", (route) => route.fulfill({ json: { unread: 0, setup: false } }));
  await page.goto("/work");
  await expect(page.getByRole("link", { name: "Setup" })).toBeVisible();
  await expect(page.getByRole("img", { name: "needs you" })).toHaveCount(0);
});

test("Settings says what's the phone's alone, and Claude's page how it's worked", async ({ page }) => {
  await page.goto("/settings");
  await expect(page.getByText("On the phone only: Blocking, Calendar, This phone's pairing, The last crash.")).toBeVisible();
  await page.getByRole("button", { name: /^Claude/ }).click();
  await expect(page.getByRole("heading", { name: "How hard it thinks" })).toBeVisible();
  await expect(page.getByRole("heading", { name: "Recent calls" })).toBeVisible();
});

test("a browser's offered nothing while the phone writes", async ({ page }) => {
  await page.goto("/settings");
  await page.getByRole("button", { name: /^Notifications/ }).click();
  await expect(page.getByRole("heading", { name: "Notifications" })).toBeVisible();
  await expect(page.getByRole("region", { name: "This browser" })).toHaveCount(0);
});

test("a phone's revoked only once it's been asked", async ({ page, request }) => {
  const { code } = await (await request.post("/api/devices/pair", { headers: { "X-Requested-With": "test" } })).json();
  await request.post("/api/devices/claim", { data: { code, name: "A made-up phone" } });
  await page.goto("/phone");
  const row = page.getByRole("listitem").filter({ hasText: "A made-up phone" });
  await row.getByRole("button", { name: "Revoke" }).click();
  const asking = page.getByRole("alertdialog", { name: "Revoke A made-up phone?" });
  await asking.getByRole("button", { name: "Keep it" }).click();
  await expect(asking).toBeHidden();
  await expect(row).toBeVisible();
  await row.getByRole("button", { name: "Revoke" }).click();
  await asking.getByRole("button", { name: "Revoke" }).click();
  await expect(row).toHaveCount(0);
});

test("Work shows the tasks by when they're due, and by subject", async ({ page }) => {
  await page.goto("/work");
  await expect(page.getByRole("heading", { name: "Work" })).toBeVisible();
  const columns = page.getByTestId("work-column");
  await expect(columns.first()).toBeVisible();
  await page.getByRole("button", { name: "By subject" }).click();
  await expect(columns.first()).toBeVisible();
});

test("Work filters by source", async ({ page }) => {
  await page.goto("/work");
  await page.getByRole("button", { name: "Teams" }).click();
  await expect(page.getByTestId("task").first()).toBeVisible();
  for (const line of await page.getByTestId("task-line").allTextContents()) expect(line).toContain("Teams");
});

test("mirroring the phone, a task's sheet is there to read, with nothing to press", async ({ page }) => {
  await page.goto("/work");
  await expect(page.getByTestId("work-column").first()).toBeVisible();
  await expect(page.getByRole("button", { name: "New task" })).toBeHidden();
  await page.getByTestId("task").first().getByRole("button").first().click();
  const sheet = page.getByTestId("task-sheet");
  await expect(sheet.getByRole("heading").first()).toBeVisible();
  await expect(sheet.locator(".field").first()).toBeVisible();
  await expect(sheet.getByRole("button", { name: "Done", exact: true })).toBeHidden();
  await expect(sheet.getByRole("button", { name: /^Change/ })).toHaveCount(0);
  await expect(sheet.getByLabel("A note on it")).toBeHidden();
});

test("mirroring the phone, the server's own sign-ins can be set already, for the switch", async ({ page }) => {
  await page.goto("/settings");
  await expect(page.getByText("Read only for now: change these on the phone.")).toBeVisible();
  await page.getByRole("navigation", { name: "Settings" }).getByRole("button", { name: /^Sources/ }).click();
  const form = page.getByRole("form", { name: "Sign-ins" });
  await expect(form.getByText(/the server's own, kept for when it reads Power Planner and Gmail itself/)).toBeVisible();
  const username = form.getByLabel("Username");
  await username.fill("a made-up name");
  await form.getByRole("button", { name: "Save sign-ins" }).click();
  await expect(username).toHaveValue("");
  await expect(username).toHaveAttribute("placeholder", "Held");
  await expect(page.getByText("a made-up name")).toBeHidden();
});

test("the Phone page gives a code and lists what's paired", async ({ page }) => {
  await page.goto("/phone");
  await expect(page.getByText("Test phone")).toBeVisible();
  await page.getByRole("button", { name: "Show a code" }).click();
  await expect(page.getByTestId("pairing-code")).toHaveText(/^\d{6}$/);
});

test("the Phone page gives the PC's worker a code of its own", async ({ page }) => {
  await page.goto("/phone");
  await expect(page.getByText(/read, search and draft replies/)).toBeVisible();
  await expect(page.locator("code", { hasText: "--chrome-device" })).toBeVisible();
  await expect(page.locator("code", { hasText: "--clear-chrome-device" })).toBeVisible();
  await expect(page.locator("code", { hasText: "worker.py status" })).toBeVisible();
  await page.getByRole("button", { name: "Show a PC code" }).click();
  await expect(page.getByTestId("pc-pairing-code")).toHaveText(/^\d{6}$/);
  await expect(page.getByTestId("pairing-code")).toBeHidden();
  // Only the newest code works, so a phone's code takes the PC's off the page, and the PC's the phone's.
  await page.getByRole("button", { name: "Show a code" }).click();
  await expect(page.getByTestId("pairing-code")).toHaveText(/^\d{6}$/);
  await expect(page.getByTestId("pc-pairing-code")).toBeHidden();
  await page.getByRole("button", { name: "Show a PC code" }).click();
  await expect(page.getByTestId("pc-pairing-code")).toHaveText(/^\d{6}$/);
  await expect(page.getByTestId("pairing-code")).toBeHidden();
});

for (const kind of ["phone", "worker"] as const) {
  test(`the ${kind} pairing code disappears at the server's deadline`, async ({ page }) => {
    const now = Date.now() + 30_000;
    await page.clock.install({ time: now - 30_000 });
    await page.clock.pauseAt(now + 1_000);
    await page.route("**/api/devices/pair?kind=*", (route) => route.fulfill({ json: { code: "000000", expiresAt: now + 11_000 } }));
    await page.goto("/phone");
    await page.getByRole("button", { name: kind === "phone" ? "Show a code" : "Show a PC code" }).click();
    const code = page.getByTestId(kind === "phone" ? "pairing-code" : "pc-pairing-code");
    await expect(code).toHaveText("000000");
    await page.clock.fastForward(9_999);
    await expect(code).toBeVisible();
    if (kind === "phone") await page.clock.fastForward(1);
    else {
      // A hidden tab's timers may have been suspended.
      await page.clock.setSystemTime(now + 15_000);
      await page.evaluate(() => document.dispatchEvent(new Event("visibilitychange")));
    }
    await expect(code).toHaveCount(0);
  });
}

test("Work says what's waiting on you in your mail, with nothing to press while the phone writes", async ({ page }) => {
  await page.goto("/work");
  await expect(page.getByRole("heading", { name: /^Needs you/ })).toBeVisible();
  const need = page.getByTestId("need").first();
  await expect(need).toContainText("Confirm you can come on Saturday");
  await expect(need).toContainText("Draft saved in Gmail");
  await need.getByRole("button", { name: "Read the draft" }).click();
  await expect(need).toContainText("Yes, I can come on Saturday.");
  await expect(page.getByRole("button", { name: "Not waiting on me" })).toBeHidden();
  await expect(page.getByRole("button", { name: "Read school mail now" })).toBeHidden();
  await expect(page.getByTestId("needs-status")).toContainText("School mail");
});

test("a chat that needs you says what's worth knowing, and where it is", async ({ page }) => {
  await page.goto("/work");
  const need = page.getByTestId("need").filter({ hasText: "Bring the bibs on Saturday" });
  await expect(need).toContainText("You have a match Sat 19 Dec, 10:00 to 11:00");
  await expect(need).toContainText("WhatsApp");
});

test("a day Claude's spend looks wrong is said over every page, and leads to Settings", async ({ page }) => {
  await page.goto("/stats");
  await page.getByRole("link", { name: "Claude has cost a made-up lot today." }).click();
  await expect(page).toHaveURL(/\/settings/);
});

test("a task's sheet takes the keyboard as it opens, and gives it back to the task as Escape shuts it", async ({ page }) => {
  await page.goto("/work");
  const title = page.getByTestId("task").first().getByRole("button").first();
  await title.focus();
  await page.keyboard.press("Enter");
  const sheet = page.getByTestId("task-sheet");
  await expect(sheet.getByRole("heading").first()).toBeVisible();
  await expect(sheet).toBeFocused();
  await page.keyboard.press("Escape");
  await expect(sheet).toHaveCount(0);
  await expect(title).toBeFocused();
});

// Keep the list independent of App.tsx so both an untested page and a missing link show up.
const paths = ["/", "/work", "/files", "/stats", "/week", "/reviews", "/settings", "/backup", "/setup", "/phone"];

test("the layout checks cover every page in the bar", async ({ page }) => {
  await page.goto("/");
  const links = page.getByRole("navigation", { name: "Pages" }).getByRole("link");
  await expect(links).toHaveCount(paths.length);
  expect(await links.evaluateAll((items) => items.map((link) => link.getAttribute("href")))).toEqual(paths);
});

// The window scrolls neither sideways nor past its end: each page scrolls inside itself, under the bar.
for (const width of [1024, 1366]) {
  test(`no page is wider or taller than a ${width}-pixel window`, async ({ page }) => {
    await page.setViewportSize({ width, height: 720 });
    for (const path of paths) {
      await page.goto(path);
      await expect(page.locator("main")).toBeVisible();
      await page.waitForLoadState("networkidle");
      if (path === "/work") await page.getByRole("button", { name: "By subject" }).click();
      const size = await page.evaluate(() => ({
        wide: document.documentElement.scrollWidth,
        tall: document.documentElement.scrollHeight,
        // Nor does anything inside it: a scroll bar of its own along the bottom is one all the same.
        sideways: Array.from(document.querySelectorAll("main *")).filter((el) => {
          const across = getComputedStyle(el).overflowX;
          return (across === "auto" || across === "scroll") && el.scrollWidth > el.clientWidth;
        }).length,
      }));
      expect(size, path).toEqual({ wide: width, tall: 720, sideways: 0 });
    }
  });
}

test("signed out, the site asks you to sign in", async ({ browser }) => {
  const context = await browser.newContext({ storageState: { cookies: [], origins: [] } });
  const page = await context.newPage();
  await page.goto("/work");
  await expect(page.getByRole("link", { name: "Sign in with GitHub" })).toBeVisible();
  await context.close();
});
