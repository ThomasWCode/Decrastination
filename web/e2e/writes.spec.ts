import { readFileSync } from "node:fs";
import { expect, test, type Browser, type Locator, type Page } from "@playwright/test";

// What the website changes, against a server in commands mode with a database of its own (playwright.config.ts): the tests share
// it, so each makes what it needs, under a name of its own.

async function newTask(page: Page, title: string, minutes = "45") {
  await page.goto("/work");
  await page.getByRole("button", { name: "New task" }).click();
  const form = page.getByRole("form", { name: "New task" });
  await form.getByLabel("What").fill(title);
  await form.getByLabel("Minutes").fill(minutes);
  await form.getByRole("button", { name: "Add", exact: true }).click();
  await expect(form).toBeHidden();
  await expect(page.getByRole("button", { name: title, exact: true })).toBeVisible();
}

async function sheetOf(page: Page, title: string): Promise<Locator> {
  await page.getByRole("button", { name: title, exact: true }).first().click();
  const sheet = page.getByTestId("task-sheet");
  await expect(sheet.getByRole("heading", { name: title })).toBeVisible();
  return sheet;
}

const daysAhead = (days: number) => {
  const day = new Date();
  day.setDate(day.getDate() + days);
  return day;
};

const tomorrow = () => daysAhead(1);

/** [day] as a date field writes it. */
const dated = (day: Date) => `${day.getFullYear()}-${String(day.getMonth() + 1).padStart(2, "0")}-${String(day.getDate()).padStart(2, "0")}`;

test("a new task goes on the list", async ({ page }) => {
  await newTask(page, "Read the chapter");
});

test("a stale task edit keeps the draft and cannot put back old step positions", async ({ page, request }) => {
  const sourceId = crypto.randomUUID();
  const title = "Shared exercise";
  const save = async (task: object, base: string | null) => {
    const action = { type: "SaveOwnTask", sourceId, task, base, fromForm: true };
    const result = await request.post("/api/commands", {
      headers: { "X-Requested-With": "test" },
      data: { commands: [{ id: crypto.randomUUID(), at: Date.now(), action }] },
    });
    expect((await result.json())[0].state).toBe("applied");
  };
  await save({ title, steps: [{ title: "Review", minutes: 15 }, { title: "Review", minutes: 20 }, { title: "Removed", minutes: 5 }] }, null);
  const url = `/api/views/task/${encodeURIComponent("own:" + sourceId)}`;
  const { edit } = await (await request.get(url)).json();
  await page.goto("/work");
  const sheet = await sheetOf(page, title);
  await sheet.getByRole("button", { name: "Edit", exact: true }).click();
  const form = sheet.getByRole("form", { name: "Edit task" });
  await form.getByLabel("What").fill("Keep this title");
  const steps = [edit.task.steps[1], { title: "Inserted", minutes: 5 }, edit.task.steps[0]];
  await save({ ...edit.task, steps }, edit.base);
  await form.getByRole("button", { name: "Save" }).click();
  await expect(form.getByRole("status")).toContainText("task changed");
  await expect(form.getByLabel("What")).toHaveValue("Keep this title");
  const current = await (await request.get(url)).json();
  expect(current.edit.task.title).toBe(title);
  expect(current.edit.task.steps).toMatchObject(steps);
});

test("the form says what the server won't take", async ({ page }) => {
  await page.goto("/work");
  await page.getByRole("button", { name: "New task" }).click();
  const form = page.getByRole("form", { name: "New task" });
  await form.getByLabel("What").fill("Too long");
  await form.getByLabel("Minutes").fill("100000");
  await form.getByRole("button", { name: "Add", exact: true }).click();
  await expect(form.getByRole("status")).toContainText("Its minutes must be");
  await expect(form).toBeVisible();
});

test("an event needs its time, and takes no steps", async ({ page }) => {
  await page.goto("/work");
  await page.getByRole("button", { name: "New task" }).click();
  const form = page.getByRole("form", { name: "New task" });
  await form.getByLabel("What").fill("A concert");
  await form.getByLabel("Kind").selectOption({ label: "Event" });
  await expect(form.getByRole("button", { name: "Add a step" })).toBeHidden();
  await form.getByRole("button", { name: "Add", exact: true }).click();
  await expect(form.getByRole("status")).toContainText("An event needs its date and time");
});

for (const timezoneId of ["Europe/London", "America/New_York"]) {
  test.describe(timezoneId, () => {
    test.use({ timezoneId });
    test("a rename keeps the exact start instant until the time is edited", async ({ page, request }) => {
      const sourceId = crypto.randomUUID();
      const title = `Start in ${timezoneId}`;
      const when = tomorrow();
      when.setUTCHours(15, 30, 37, 123);
      const startFrom = when.getTime();
      const dueAt = startFrom + 86_400_000;
      const action = { type: "SaveOwnTask", sourceId, fromForm: true, task: { title, kind: "Homework", startFrom, dueAt, minutes: 45 } };
      const response = await request.post("/api/commands", {
        headers: { "X-Requested-With": "test" },
        data: { commands: [{ id: crypto.randomUUID(), at: Date.now(), action }] },
      });
      expect((await response.json())[0].state).toBe("applied");
      await page.goto("/work");
      const sheet = await sheetOf(page, title);
      const edit = sheet.getByRole("button", { name: "Edit", exact: true });
      await edit.click();
      const form = sheet.getByRole("form", { name: "Edit task" });
      const save = form.getByRole("button", { name: "Save" });
      await form.getByLabel("What").fill(`${title} again`);
      const renamed = page.waitForRequest("**/api/commands");
      await save.click();
      expect((await renamed).postDataJSON().commands[0].action.task).toMatchObject({ startFrom, dueAt });
      await expect(sheet.getByRole("heading", { name: `${title} again` })).toBeVisible();
      await edit.click();
      const start = form.getByLabel("Can't start before");
      const changed = `${dated(tomorrow())}T16:15`;
      await start.fill(changed);
      const time = await page.evaluate((words) => new Date(words).getTime(), changed);
      const moved = page.waitForRequest("**/api/commands");
      await save.click();
      expect((await moved).postDataJSON().commands[0].action.task.startFrom).toBe(time);
      await expect(form).toBeHidden();
    });
  });
}

for (const estimate of [null, "78"]) {
  test(`a new event ignores ${estimate ? "a typed estimate" : "the initial estimate"} and hidden steps`, async ({ page }) => {
    await page.goto("/work");
    await page.getByRole("button", { name: "New task" }).click();
    const form = page.getByRole("form", { name: "New task" });
    await form.getByLabel("What").fill(`An event ${estimate ?? "without work"}`);
    if (estimate) {
      await form.getByLabel("Minutes").fill(estimate);
      await form.getByRole("button", { name: "Add a step" }).click();
    }
    await form.getByLabel("Kind").selectOption({ label: "Event" });
    await form.getByLabel("When").fill(`${dated(tomorrow())}T16:30`);
    const sent = page.waitForRequest("**/api/commands");
    await form.getByRole("button", { name: "Add", exact: true }).click();
    expect((await sent).postDataJSON().commands[0].action.task).toMatchObject({ minutes: 0, steps: [] });
    await expect(form).toBeHidden();
  });
}

test("an event has a separate duration to set, keep through a rename and clear", async ({ page }) => {
  await page.goto("/work");
  await page.getByRole("button", { name: "New task" }).click();
  const form = page.getByRole("form", { name: "New task" });
  const title = "Morning rehearsal";
  await form.getByLabel("What").fill(title);
  await form.getByLabel("Minutes").fill("25");
  const kind = form.getByLabel("Kind");
  await kind.selectOption({ label: "Event" });
  await form.getByLabel("When").fill(`${dated(tomorrow())}T09:00`);
  const duration = form.getByLabel("Duration");
  await expect(duration).toHaveValue("");
  await expect(duration).toHaveAttribute("placeholder", "60");
  await duration.fill("3601");
  await form.getByRole("button", { name: "Add", exact: true }).click();
  await expect(duration).toHaveValue("3601");
  await duration.fill("90");
  await kind.selectOption({ label: "Homework" });
  await expect(form.getByLabel("Minutes")).toHaveValue("25");
  await kind.selectOption({ label: "Event" });
  await expect(duration).toHaveValue("90");
  await form.getByRole("button", { name: "Add", exact: true }).click();
  await expect(form).toBeHidden();
  const sheet = await sheetOf(page, title);
  const edit = sheet.getByRole("button", { name: "Edit", exact: true });
  const editing = sheet.getByRole("form", { name: "Edit task" });
  await edit.click();
  await expect(editing.getByLabel("Duration")).toHaveValue("90");
  await editing.getByLabel("What").fill("Long rehearsal");
  await editing.getByRole("button", { name: "Save" }).click();
  await expect(sheet.getByRole("heading", { name: "Long rehearsal" })).toBeVisible();
  await edit.click();
  await expect(editing.getByLabel("Duration")).toHaveValue("90");
  await editing.getByLabel("Duration").clear();
  const cleared = page.waitForRequest("**/api/commands");
  await editing.getByRole("button", { name: "Save" }).click();
  expect((await cleared).postDataJSON().commands[0].action.task.minutes).toBe(0);
  await expect(editing).toBeHidden();
});

test("All of it done finishes your own, and Not done opens it again", async ({ page }) => {
  await newTask(page, "Practise scales", "20");
  const sheet = await sheetOf(page, "Practise scales");
  await sheet.getByRole("button", { name: "All of it done", exact: true }).click();
  await expect(sheet.getByRole("button", { name: "Not done", exact: true })).toBeVisible();
  await sheet.getByRole("button", { name: "Not done", exact: true }).click();
  await expect(sheet.getByRole("button", { name: "All of it done", exact: true })).toBeVisible();
});

test("steps made in the form are ticked off", async ({ page }) => {
  await page.goto("/work");
  await page.getByRole("button", { name: "New task" }).click();
  const form = page.getByRole("form", { name: "New task" });
  await form.getByLabel("What").fill("Lab report");
  await form.getByRole("button", { name: "Add a step" }).click();
  await form.getByRole("group", { name: "Step 1" }).getByLabel("Step").fill("Plot the graph");
  await form.getByRole("button", { name: "Add", exact: true }).click();
  await expect(form).toBeHidden();
  const sheet = await sheetOf(page, "Lab report");
  const steps = sheet.getByRole("listitem").filter({ hasText: "Plot the graph" }).filter({ has: page.getByRole("button") });
  await steps.getByRole("button", { name: "Done" }).click();
  await expect(sheet.getByRole("listitem").filter({ hasText: "Plot the graph" }).first()).toHaveClass("done");
});

test("a step's place stays as it was given, through an edit of something else", async ({ page, request }) => {
  await page.goto("/work");
  await page.getByRole("button", { name: "New task" }).click();
  const form = page.getByRole("form", { name: "New task" });
  await form.getByLabel("What").fill("Placed steps");
  await form.getByRole("button", { name: "Add a step" }).click();
  const step = form.getByRole("group", { name: "Step 1" });
  await step.getByLabel("Step").fill("Anywhere at all");
  await step.getByLabel("Home only").check();
  await step.getByLabel("Home only").uncheck();
  await form.getByRole("button", { name: "Add", exact: true }).click();
  await expect(form).toBeHidden();
  const sheet = await sheetOf(page, "Placed steps");
  await sheet.getByRole("button", { name: "Edit" }).click();
  const editing = sheet.getByRole("form", { name: "Edit task" });
  await editing.getByLabel("What").fill("Placed steps again");
  await editing.getByRole("button", { name: "Save" }).click();
  await expect(sheet.getByRole("heading", { name: "Placed steps again" })).toBeVisible();
  const work = await (await request.get("/api/views/work")).json();
  const tile = work.byDue.flatMap((group: { tasks: { id: string; title: string }[] }) => group.tasks).find((task: { title: string }) => task.title === "Placed steps again");
  const task = await (await request.get(`/api/views/task/${encodeURIComponent(tile.id)}`)).json();
  expect(task.edit.task.steps[0].where).toBe("anywhere");
});

test("a task of your own is edited, keeping what wasn't changed", async ({ page }) => {
  await newTask(page, "Essay plan");
  const sheet = await sheetOf(page, "Essay plan");
  await sheet.getByRole("button", { name: "Edit" }).click();
  const form = sheet.getByRole("form", { name: "Edit task" });
  await expect(form.getByLabel("Minutes")).toHaveValue("45");
  await form.getByLabel("What").fill("Essay outline");
  await form.getByRole("button", { name: "Save" }).click();
  await expect(sheet.getByRole("heading", { name: "Essay outline" })).toBeVisible();
});

test("a due date of your own is given, then cleared", async ({ page }) => {
  await newTask(page, "Hand in the form");
  const sheet = await sheetOf(page, "Hand in the form");
  await sheet.getByRole("button", { name: "Change Due" }).click();
  await sheet.getByLabel("Due", { exact: true }).fill(`${dated(tomorrow())}T09:00`);
  await sheet.getByRole("button", { name: "Set" }).click();
  await expect(sheet.locator(".field").first()).not.toContainText("No due date");
  await sheet.getByRole("button", { name: "Clear Due" }).click();
  await expect(sheet.locator(".field").first()).toContainText("No due date");
});

test("the earlier task response keeps Undo on the field that owns it", async ({ page }) => {
  await page.route("**/api/views/task/*", async (route) => {
    const response = await route.fetch();
    const view = await response.json();
    for (const action of view.actions) action.undo = null;
    for (const field of view.fields) if (field.undo) field.undo.undo = null;
    await route.fulfill({ response, json: view });
  });
  await newTask(page, "An editable deadline");
  const sheet = await sheetOf(page, "An editable deadline");
  await sheet.getByRole("button", { name: "Change Due" }).click();
  await sheet.getByLabel("Due", { exact: true }).fill(`${dated(tomorrow())}T09:00`);
  await sheet.getByRole("button", { name: "Set" }).click();
  const clear = sheet.getByRole("button", { name: "Clear Due" });
  await clear.click();
  await expect(clear).toBeHidden();
  await expect(sheet.locator(".field").first()).toContainText("No due date");
});

test("a source's task takes minutes of yours, and Undo gives them back", async ({ page }) => {
  await page.goto("/work");
  await page.getByRole("button", { name: "Teams" }).click();
  await page.getByTestId("task").first().getByRole("button").first().click();
  const sheet = page.getByTestId("task-sheet");
  await expect(sheet.getByRole("heading").first()).toBeVisible();
  const takes = sheet.locator(".field", { hasText: "Takes" });
  await sheet.getByRole("button", { name: "Change Takes" }).click();
  await sheet.getByLabel("Takes", { exact: true }).fill("77");
  await sheet.getByRole("button", { name: "Set" }).click();
  await expect(takes).toContainText("1 h 17");
  await sheet.getByRole("button", { name: "Undo Takes" }).click();
  await expect(takes).not.toContainText("1 h 17");
});

test("Not a task asks first, then it's hidden", async ({ page }) => {
  await newTask(page, "Maybe nothing");
  const sheet = await sheetOf(page, "Maybe nothing");
  await sheet.getByRole("button", { name: "Not a task" }).click();
  await sheet.getByRole("alertdialog").getByRole("button", { name: "Cancel" }).click();
  await expect(sheet.getByRole("alertdialog")).toBeHidden();
  await sheet.getByRole("button", { name: "Not a task" }).click();
  await sheet.getByRole("alertdialog").getByRole("button", { name: "Not a task" }).click();
  await expect(sheet.getByRole("button", { name: "Not a task" })).toBeHidden();
});

test("Delete asks first, and it's gone", async ({ page }) => {
  await newTask(page, "Throw this away");
  const sheet = await sheetOf(page, "Throw this away");
  await sheet.getByRole("button", { name: "Delete", exact: true }).click();
  await sheet.getByRole("alertdialog").getByRole("button", { name: "Delete" }).click();
  await expect(sheet.getByText("That task has gone")).toBeVisible();
});

test("a timer's started on a task and stopped, with its time said", async ({ page }) => {
  await newTask(page, "A task to time", "30");
  const sheet = await sheetOf(page, "A task to time");
  await sheet.getByRole("button", { name: "Start", exact: true }).click();
  const stop = sheet.getByRole("button", { name: /^Stop \(/ });
  await expect(stop).toBeVisible();
  await expect(stop).toContainText("left");
  await stop.click();
  await expect(stop).toBeHidden();
  await expect(sheet.getByRole("button", { name: "Start", exact: true })).toBeVisible();
});

for (const same of [false, true]) {
  test(`a delayed Stop leaves a new session on ${same ? "the same task" : "another task"} running`, async ({ page, browser, baseURL }) => {
    const title = same ? "Restarted work" : "First piece";
    const replacement = same ? title : "Second piece";
    if (!same) await newTask(page, replacement);
    await newTask(page, title);
    const first = await sheetOf(page, title);
    await first.getByRole("button", { name: "Start", exact: true }).click();
    const stop = first.getByRole("button", { name: /^Stop / });
    await expect(stop).toBeVisible();
    // A separate connection pool so two sheets' live streams cannot block the competing request.
    const other = await browser.newPage({ baseURL, storageState: await page.context().storageState() });
    let release = (): void => undefined;
    const wait = new Promise<void>((resolve) => { release = resolve; });
    await page.route("**/api/commands", async (route) => {
      await wait;
      await route.continue();
    }, { times: 1 });
    try {
      const sent = page.waitForRequest("**/api/commands");
      await stop.click();
      await sent;
      await other.goto("/work");
      const second = await sheetOf(other, replacement);
      const end = second.getByRole("button", { name: /^Stop / });
      if (same) await end.click();
      await second.getByRole("button", { name: "Start", exact: true }).click();
      await expect(end).toBeVisible();
      release();
      await expect(first.getByRole("status")).toContainText("has changed");
      await other.goto("/work");
      const stillRunning = await sheetOf(other, replacement);
      await stillRunning.getByRole("button", { name: /^Stop / }).click();
      await expect(stillRunning.getByRole("button", { name: "Start", exact: true })).toBeVisible();
    } finally {
      release();
      await other.close();
    }
  });
}

for (const scheme of ["light", "dark"] as const) {
  test(`Week and shared task controls fit a narrow ${scheme} screen`, async ({ page }) => {
    await page.emulateMedia({ colorScheme: scheme });
    await page.setViewportSize({ width: 375, height: 800 });
    await page.goto("/week");
    await expect(page.getByRole("heading", { name: "This week", exact: true })).toBeVisible();
    await page.evaluate(() => document.fonts.ready);
    expect(await page.locator(".week-page").evaluate((main) => main.scrollWidth <= main.clientWidth)).toBe(true);
    await page.goto("/work?task=own:seed");
    const sheet = page.getByTestId("task-sheet");
    await sheet.getByRole("button", { name: "Change Takes" }).click();
    const minutes = sheet.getByLabel("Takes", { exact: true });
    await expect(minutes).toBeVisible();
    await expect(minutes).toHaveCSS("border-radius", "6px");
    expect(await sheet.evaluate((node) => node.scrollWidth <= node.clientWidth)).toBe(true);
    await sheet.getByRole("button", { name: "Change Takes" }).click();
    await sheet.getByRole("button", { name: "Edit", exact: true }).click();
    await expect(sheet.getByRole("form", { name: "Edit task" }).getByLabel("Notes")).toHaveCSS("border-radius", "6px");
    expect(await sheet.evaluate((node) => node.scrollWidth <= node.clientWidth)).toBe(true);
  });
}

test("a step takes a timer of its own", async ({ page }) => {
  await page.goto("/work");
  await page.getByRole("button", { name: "New task" }).click();
  const form = page.getByRole("form", { name: "New task" });
  await form.getByLabel("What").fill("Timed by its steps");
  await form.getByRole("button", { name: "Add a step" }).click();
  await form.getByRole("group", { name: "Step 1" }).getByLabel("Step").fill("A step to time");
  await form.getByRole("button", { name: "Add", exact: true }).click();
  const sheet = await sheetOf(page, "Timed by its steps");
  await sheet.getByRole("listitem").filter({ hasText: "A step to time" }).getByRole("button", { name: "Start", exact: true }).click();
  const stop = sheet.getByRole("listitem").filter({ hasText: "A step to time" }).getByRole("button", { name: /^Stop \(/ });
  await expect(stop).toBeVisible();
  await stop.click();
  await expect(stop).toBeHidden();
});

test("a check-in that isn't kept says why, with what's typed still there", async ({ page }) => {
  await page.route("**/api/week/check-in", (route) => route.fulfill({ json: { done: false, said: "A made-up reason" } }));
  await page.goto("/week");
  const form = page.getByRole("form", { name: "This week's check-in" });
  await form.getByRole("group", { name: "How did the week feel?" }).getByRole("button", { name: "2" }).click();
  await form.getByLabel("What got in the way?").fill("Made-up things");
  await form.getByRole("button", { name: "Save" }).click();
  await expect(form.getByRole("status")).toHaveText("A made-up reason");
  await expect(form.getByLabel("What got in the way?")).toHaveValue("Made-up things");
  await expect(form.getByRole("button", { name: "Save" })).toBeEnabled();
});

test("what can't be forgotten says so", async ({ page }) => {
  await page.route("**/api/commands", (route) => route.fulfill({ json: [{ id: "made-up", state: "dropped", why: "A made-up reason", revision: 1 }] }));
  await page.goto("/stats");
  await page.getByRole("button", { name: "Forget" }).first().click();
  await page.getByRole("alertdialog", { name: "Forget this?" }).getByRole("button", { name: "Forget" }).click();
  await expect(page.getByRole("status")).toHaveText("A made-up reason");
});

// Before the check-in: its review learns afresh, which can take a class's figure with it.
test("what's learned can be forgotten, asking first", async ({ page }) => {
  await page.goto("/stats");
  const forget = page.getByRole("button", { name: "Forget" }).first();
  await expect(forget).toBeVisible();
  const before = await page.getByRole("button", { name: "Forget" }).count();
  await forget.click();
  const asking = page.getByRole("alertdialog", { name: "Forget this?" });
  await asking.getByRole("button", { name: "Keep" }).click();
  await expect(asking).toBeHidden();
  await expect(page.getByRole("button", { name: "Forget" })).toHaveCount(before);
  await forget.click();
  await asking.getByRole("button", { name: "Forget" }).click();
  await expect(page.getByRole("button", { name: "Forget" })).toHaveCount(before - 1);
});

test("the week's check-in is kept, and says so", async ({ page }) => {
  await page.goto("/week");
  const form = page.getByRole("form", { name: "This week's check-in" });
  await expect(form.getByRole("button", { name: "Save" })).toBeDisabled();
  await form.getByRole("group", { name: "How did the week feel?" }).getByRole("button", { name: "4" }).click();
  await form.getByLabel("What got in the way?").fill("Made-up things");
  const sent = page.waitForRequest("**/api/week/check-in");
  await form.getByRole("button", { name: "Save" }).click();
  expect((await sent).postDataJSON()).toMatchObject({ feel: 4, inTheWay: "Made-up things" });
  await expect(page.getByText("This week's check-in is done.")).toBeVisible();
  await expect(form).toBeHidden();
});

test("the record comes down as a file", async ({ page }) => {
  await page.goto("/stats");
  const download = page.waitForEvent("download");
  await page.getByRole("link", { name: "Export the record as CSV" }).click();
  expect((await download).suggestedFilename()).toBe("decrastination-record.zip");
});

test("a note stays intact beyond 300 characters and when there are ten already", async ({ page, request }) => {
  await newTask(page, "Task with several notes");
  const sheet = await sheetOf(page, "Task with several notes");
  const field = sheet.getByLabel("A note on it");
  const keep = sheet.getByRole("button", { name: "Keep", exact: true });
  const tooLong = `  ${"x".repeat(301)}  `;
  await field.fill(tooLong);
  await expect(keep).toBeDisabled();
  await expect(sheet.getByRole("alert")).toContainText("300");
  await expect(field).toHaveValue(tooLong);
  const sent = page.waitForRequest("**/api/commands");
  for (const length of [299, 300]) {
    await field.fill("x".repeat(length));
    await keep.click();
    await expect(field).toHaveValue("");
  }
  const { taskId } = (await sent).postDataJSON().commands[0].action;
  const commands = [tooLong, ...Array.from({ length: 8 }, (_, i) => `Another note ${i}`)].map((text) => ({
    id: crypto.randomUUID(), at: Date.now(), action: { type: "AddNote", taskId, text },
  }));
  const reply = await request.post("/api/commands", { headers: { "X-Requested-With": "test" }, data: { commands } });
  const outcomes = await reply.json();
  expect(outcomes[0]).toMatchObject({ state: "refused", why: "A note can have at most 300 characters" });
  expect(outcomes.slice(1).map((o: { state: string }) => o.state)).toEqual(Array(8).fill("applied"));
  const last = "  An eleventh note  ";
  await field.fill(last);
  await keep.click();
  await expect(sheet.getByRole("status")).toContainText("10 notes already");
  await expect(field).toHaveValue(last);
});

test("a note survives a lost response and its retry keeps a later draft", async ({ page }) => {
  await newTask(page, "Task with an interrupted note");
  const sheet = await sheetOf(page, "Task with an interrupted note");
  const field = sheet.getByLabel("A note on it");
  const keep = sheet.getByRole("button", { name: "Keep", exact: true });
  const words = "   Exact original note   ";
  let release = (): void => undefined;
  const wait = new Promise<void>((resolve) => { release = resolve; });
  const sent: string[] = [];
  await page.route("**/api/commands", async (route) => {
    const command = route.request().postDataJSON().commands[0];
    if (command.action.type !== "AddNote") return route.fallback();
    sent.push(command.id);
    const response = await route.fetch();
    if (sent.length === 1) return route.abort();
    await wait;
    await route.fulfill({ response });
  });
  await field.fill(words);
  await keep.click();
  await expect(sheet.getByRole("status")).toContainText("Try again");
  await expect(field).toHaveValue(words);
  await keep.click();
  await expect(keep).toBeDisabled();
  await field.fill("  A later draft  ");
  release();
  await expect(keep).toBeEnabled();
  await expect(field).toHaveValue("  A later draft  ");
  expect(sent).toEqual([sent[0], sent[0]]);
  await expect(sheet.getByRole("listitem").filter({ hasText: words.trim() })).toHaveCount(1);
  await page.route("**/api/views/task/*", (route) => route.fulfill({ status: 404 }));
  await page.evaluate(() => document.dispatchEvent(new Event("visibilitychange")));
  await expect(sheet.getByLabel(/Copy your draft/)).toHaveValue("  A later draft  ");
});

test("a note is kept on a task, and deleted", async ({ page }) => {
  await newTask(page, "Bring the book");
  const sheet = await sheetOf(page, "Bring the book");
  await sheet.getByLabel("A note on it").fill("The blue one");
  await sheet.getByRole("button", { name: "Keep" }).click();
  const note = sheet.getByRole("listitem").filter({ hasText: "The blue one" });
  await expect(note).toBeVisible();
  await note.getByRole("button", { name: "Delete" }).click();
  await expect(note).toBeHidden();
});

test("your own can be home only, and back", async ({ page }) => {
  await newTask(page, "Practise piano");
  const sheet = await sheetOf(page, "Practise piano");
  await sheet.getByRole("button", { name: "Home only" }).click();
  await expect(sheet.getByText("You need to be at home for this task.")).toBeVisible();
  await sheet.getByRole("button", { name: "Anywhere" }).click();
  await expect(sheet.getByText("You can do this task anywhere.")).toBeVisible();
});

// A pixel: the photo's what the browser does with it, and reading it takes Claude, whose answer's made up here.
const PHOTO = Buffer.from("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==", "base64");

test("a photo with no tasks still shows the question, omissions or an empty reading", async ({ page }) => {
  await page.route("**/api/views/work", async (route) => {
    const response = await route.fetch();
    await route.fulfill({ response, json: { ...(await response.json()), photoSide: 1568 } });
  });
  const answers = [
    { tasks: [], leftOut: [], question: "Which day is it due?" },
    { tasks: [], leftOut: ["An invalid estimate"], question: null },
    { tasks: [], leftOut: [], question: null },
  ];
  await page.route("**/api/photos/tasks", (route) => route.fulfill({ json: answers.shift() }));
  await page.goto("/work");
  for (const words of ["Which day is it due?", "Left out: An invalid estimate", "No tasks were found in the photo."]) {
    await page.locator('input[type="file"]').setInputFiles({ name: "sheet.png", mimeType: "image/png", buffer: PHOTO });
    await expect(page.getByText(words)).toBeVisible();
    await expect(page.getByRole("form", { name: "New task" })).toHaveCount(0);
  }
  expect(answers).toHaveLength(0);
});

test("tasks read from a photo are checked one at a time, and kept only if they're added", async ({ page }) => {
  await page.route("**/api/views/work", async (route) => {
    const response = await route.fetch();
    await route.fulfill({ response, json: { ...(await response.json()), photoSide: 1568 } });
  });
  let sent = "";
  await page.route("**/api/photos/tasks", (route) => {
    sent = route.request().headers()["content-type"] ?? "";
    const task = (title: string) => ({ title, notes: "", kind: "Homework", minutes: 30, steps: [], where: "anywhere" });
    return route.fulfill({ json: { tasks: [{ sourceId: "photo-a", task: task("A sheet to leave") }, { sourceId: "photo-b", task: task("A sheet to keep") }], leftOut: ["The last line"], question: null } });
  });
  await page.goto("/work");
  await page.locator('input[type="file"]').setInputFiles({ name: "work.png", mimeType: "image/png", buffer: PHOTO });
  const form = page.getByRole("form", { name: "New task" });
  await expect(form.getByLabel("What")).toHaveValue("A sheet to leave");
  await expect(page.getByText("Left out: The last line")).toBeVisible();
  await form.getByRole("button", { name: "Cancel" }).click();
  await expect(form.getByLabel("What")).toHaveValue("A sheet to keep");
  await form.getByRole("button", { name: "Add", exact: true }).click();
  await expect(page.getByRole("button", { name: "A sheet to keep", exact: true })).toBeVisible();
  await expect(page.getByRole("button", { name: "A sheet to leave", exact: true })).toBeHidden();
  expect(sent).toBe("image/jpeg");
});

/** Settings' page [name], from the side. */
async function settingsPage(page: Page, name: RegExp) {
  await page.goto("/settings");
  await page.getByRole("navigation", { name: "Settings" }).getByRole("button", { name }).click();
}

test("a setting's saved, and comes back as saved", async ({ page }) => {
  await settingsPage(page, /^Felix/);
  const box = page.getByLabel("He checks again after, if he doesn't say (minutes)");
  const next = String(Number(await box.inputValue()) + 5);
  await box.fill(next);
  await page.getByRole("button", { name: "Save", exact: true }).click();
  await expect(page.getByText("Saved.")).toBeVisible();
  await settingsPage(page, /^Felix/);
  await expect(page.getByLabel("He checks again after, if he doesn't say (minutes)")).toHaveValue(next);
});

test("a late settings save leaves newer edits on the same and another field dirty", async ({ page }) => {
  let release = (): void => undefined;
  const wait = new Promise<void>((resolve) => { release = resolve; });
  await page.route("**/api/commands", async (route) => {
    const response = await route.fetch();
    await wait;
    await route.fulfill({ response });
  }, { times: 1 });
  await settingsPage(page, /^About you/);
  const voice = page.getByLabel(/^How you write emails/);
  const profile = page.getByLabel(/^What you'd have Claude know/);
  const save = page.getByRole("button", { name: "Save", exact: true });
  await voice.fill("An earlier edit");
  const sent = page.waitForRequest("**/api/commands");
  await save.click();
  await sent;
  await voice.fill("A later edit");
  await profile.fill("A second field");
  release();
  await expect(page.getByText("Unsaved changes.")).toBeVisible();
  await expect(page.getByText("Saved.", { exact: true })).toHaveCount(0);
  await expect(voice).toHaveValue("A later edit");
  await expect(profile).toHaveValue("A second field");
  await expect(save).toBeEnabled();
  const next = page.waitForRequest("**/api/commands");
  await save.click();
  expect((await next).postDataJSON().commands[0].action.fields).toEqual({ mailVoice: "A later edit", profileLines: ["A second field"] });
  await expect(page.getByText("Saved.", { exact: true })).toBeVisible();
});

test("a late settings answer leaves an edit back to the old value ready to save", async ({ page }) => {
  let release = (): void => undefined;
  const wait = new Promise<void>((resolve) => { release = resolve; });
  await page.route("**/api/commands", async (route) => {
    await wait;
    const { id } = route.request().postDataJSON().commands[0];
    await route.fulfill({ json: [{ id, state: "applied", revision: 1 }] });
  });
  await settingsPage(page, /^About you/);
  const voice = page.getByLabel(/^How you write emails/);
  const prior = await voice.inputValue();
  const save = page.getByRole("button", { name: "Save", exact: true });
  await voice.fill("Save before the next live view");
  const sent = page.waitForRequest("**/api/commands");
  await save.click();
  await sent;
  await expect(save).toBeDisabled();
  await voice.fill(prior);
  release();
  await expect(page.getByText("Unsaved changes.")).toBeVisible();
  await expect(voice).toHaveValue(prior);
  await expect(save).toBeEnabled();
});

test("a late sign-in save clears only the fields it acknowledged", async ({ page }) => {
  let release = (): void => undefined;
  const wait = new Promise<void>((resolve) => { release = resolve; });
  let saves = 0;
  await page.route("**/api/credentials", async (route) => {
    await wait;
    const held = ++saves === 3 ? ["GmailAddress", "PowerPlannerUsername"] : ["GmailAddress"];
    await route.fulfill({ json: { held } });
  });
  await settingsPage(page, /^Sources/);
  const form = page.getByRole("form", { name: "Sign-ins" });
  const address = form.getByLabel("Address");
  const username = form.getByLabel("Username");
  const save = form.getByRole("button", { name: "Save sign-ins" });
  await address.fill("first@example.org");
  const sent = page.waitForRequest("**/api/credentials");
  await save.click();
  await sent;
  await address.fill("next@example.org");
  await username.fill("another-field");
  release();
  await expect(address).toHaveAttribute("placeholder", "Held");
  await expect(address).toHaveValue("next@example.org");
  await expect(username).toHaveValue("another-field");
  await expect(save).toBeEnabled();
  await save.click();
  await expect(address).toHaveValue("");
  await expect(username).toHaveValue("another-field");
  await expect(form.getByRole("status")).toContainText("Some sign-ins weren't saved.");
  await save.click();
  await expect(username).toHaveValue("");
});

for (const [section, label, count, length] of [
  [/^About you/, /^What you'd have Claude know/, 20, 200],
  [/^Felix/, /^Who he doesn't message you about unasked/, 40, 80],
] as const) {
  test(`a list setting reports its first line past ${count} lines or ${length} characters`, async ({ page }) => {
    await settingsPage(page, section);
    const box = page.getByLabel(label);
    const save = page.getByRole("button", { name: "Save", exact: true });
    const problem = page.getByRole("alert");
    const long = "x".repeat(length);
    await box.fill(`first\n\n${long}x`);
    await expect(problem).toHaveText(`Line 3 is too long. Use at most ${length} characters per line.`);
    await expect(box).toHaveValue(`first\n\n${long}x`);
    await expect(save).toBeDisabled();
    const lines = Array.from({ length: count }, (_, index) => `Line ${index}`).join("\n");
    await box.fill(`${lines}\n\nlast`);
    await expect(problem).toHaveText(`Line ${count + 2} exceeds the limit of ${count} non-empty lines.`);
    await expect(save).toBeDisabled();
    await box.fill(`${lines}\n  `);
    await expect(problem).toHaveCount(0);
    await expect(save).toBeEnabled();
    await box.fill(`  ${long}  `);
    await expect(problem).toHaveCount(0);
    await expect(save).toBeEnabled();
  });
}

test("how you write emails is saved, many lines as one text", async ({ page }) => {
  await settingsPage(page, /^About you/);
  const box = page.getByLabel(/^How you write emails/);
  const words = `Short and plain.\nTo a teacher: Dear and their name. ${Date.now()}`;
  await box.fill(words);
  await page.getByRole("button", { name: "Save", exact: true }).click();
  await expect(page.getByText("Saved.")).toBeVisible();
  await settingsPage(page, /^About you/);
  await expect(page.getByLabel(/^How you write emails/)).toHaveValue(words);
});

test("what's waiting on you is put away, and brought back", async ({ page }) => {
  await page.goto("/work");
  const need = page.getByTestId("need").filter({ hasText: "Confirm you can come on Saturday" });
  await need.getByRole("button", { name: "Not waiting on me" }).click();
  await expect(need).toBeHidden();
  await page.getByText(/^Put away lately/).click();
  await page.locator(".put-away li").filter({ hasText: "Confirm you can come on Saturday" }).getByRole("button", { name: "Bring back" }).click();
  await expect(need).toBeVisible();
});

test("a chat with something to do has no draft to ask for, and is done with by its own button", async ({ page }) => {
  await page.goto("/work");
  const need = page.getByTestId("need").filter({ hasText: "Bring the bibs on Saturday" });
  await expect(need.getByRole("button", { name: "Draft a reply" })).toHaveCount(0);
  await expect(need.getByRole("button", { name: "Not waiting on me" })).toHaveCount(0);
  await need.getByRole("button", { name: "Done with it" }).click();
  await expect(need).toBeHidden();
});

test("who Felix doesn't message you about is kept, a name a line", async ({ page }) => {
  await settingsPage(page, /^Felix/);
  const box = page.getByLabel(/^Who he doesn't message you about unasked/);
  await box.fill("A newsletter\nThe library");
  await page.getByRole("button", { name: "Save", exact: true }).click();
  await expect(page.getByText("Saved.")).toBeVisible();
  await settingsPage(page, /^Felix/);
  await expect(page.getByLabel(/^Who he doesn't message you about unasked/)).toHaveValue("A newsletter\nThe library");
});

test("the school's mail is asked for, and waits for the PC", async ({ page }) => {
  await page.goto("/work");
  await page.getByRole("button", { name: "Read school mail now" }).click();
  await expect(page.getByTestId("needs-status")).toContainText("it's read as soon as the PC is on");
});

test("Save has nothing to send till something's changed", async ({ page }) => {
  await settingsPage(page, /^Felix/);
  const save = page.getByRole("button", { name: "Save", exact: true });
  await expect(save).toBeDisabled();
  const name = page.getByLabel("His name");
  const was = await name.inputValue();
  await name.fill(`${was} the second`);
  await expect(save).toBeEnabled();
  await name.fill(was);
  await expect(save).toBeDisabled();
});

test("days off are added and taken away, at once", async ({ page }) => {
  await settingsPage(page, /^School/);
  const form = page.getByRole("form", { name: "Days off" });
  await form.getByLabel("First day off").fill("2030-02-18");
  await form.getByLabel("Last day off").fill("2030-02-22");
  await form.getByLabel("What it is").fill("a made-up week off");
  await form.getByRole("button", { name: "Add days off" }).click();
  const line = page.getByRole("listitem").filter({ hasText: "a made-up week off" });
  await expect(line).toBeVisible();
  await line.getByRole("button", { name: /^Delete/ }).click();
  await expect(line).toBeHidden();
});

test("a standing instruction for Felix is added, and deleted", async ({ page }) => {
  await settingsPage(page, /^Felix/);
  const form = page.getByRole("form", { name: "A standing instruction" });
  await form.getByLabel("A standing instruction for Felix").fill("No messages before eight");
  await form.getByRole("button", { name: "Add", exact: true }).click();
  const line = page.getByRole("listitem").filter({ hasText: "No messages before eight" });
  await expect(line).toBeVisible();
  await line.getByRole("button", { name: /^Delete/ }).click();
  await expect(line).toBeHidden();
});

test("a standing instruction stays in the form when the limit is reached", async ({ page, request }) => {
  const settings = await (await request.get("/api/views/settings")).json();
  const given = Array.from({ length: 21 - settings.rules.length }, (_, index) => ({ kind: "rule", text: `Made-up rule number ${index + 1}` }));
  const remember = async (items: object[]) => {
    const action = { type: "Remember", given: items };
    const answer = await request.post("/api/commands", {
      headers: { "X-Requested-With": "test" },
      data: { commands: [{ id: crypto.randomUUID(), at: Date.now(), action }] },
    });
    return (await answer.json())[0];
  };
  try {
    const mixed = await remember(given);
    expect(mixed.state).toBe("applied");
    expect(mixed.said).toContain(`Felix will: Made-up rule number ${given.length - 1}`);
    expect(mixed.said).toContain(`Too many standing instructions to add “Made-up rule number ${given.length}”`);
    await settingsPage(page, /^Felix/);
    const form = page.getByRole("form", { name: "A standing instruction" });
    const box = form.getByLabel("A standing instruction for Felix");
    const add = form.getByRole("button", { name: "Add", exact: true });
    await box.fill("x".repeat(301));
    await expect(box).toHaveValue("x".repeat(301));
    await expect(add).toBeDisabled();
    const draft = "  Give me a shorter summary  ";
    await box.fill(draft);
    await add.click();
    await expect(page.getByText(/Too many standing instructions/)).toBeVisible();
    await expect(box).toHaveValue(draft);
    expect((await (await request.get("/api/views/settings")).json()).rules).toHaveLength(20);
  } finally {
    await remember(given.map(({ text }) => ({ kind: "rule", topic: text, text: "" })));
  }
});

test("a standing instruction in progress survives a late success for another one", async ({ page }) => {
  await settingsPage(page, /^Felix/);
  let release = (): void => undefined;
  const wait = new Promise<void>((resolve) => { release = resolve; });
  await page.route("**/api/commands", async (route) => {
    const { id } = route.request().postDataJSON().commands[0];
    await wait;
    await route.fulfill({ json: [{ id, state: "applied" }] });
  });
  const form = page.getByRole("form", { name: "A standing instruction" });
  const box = form.getByLabel("A standing instruction for Felix");
  const add = form.getByRole("button", { name: "Add", exact: true });
  await box.fill("The first instruction");
  await add.click();
  await expect(add).toBeDisabled();
  const newer = "  Keep this one too  ";
  await box.fill(newer);
  release();
  await expect(add).toBeEnabled();
  await expect(box).toHaveValue(newer);
});

test("a sign-in is held, and what it is isn't shown", async ({ page }) => {
  await settingsPage(page, /^Sources/);
  const form = page.getByRole("form", { name: "Sign-ins" });
  const address = form.getByLabel("Address");
  await expect(address).toHaveAttribute("placeholder", "Not set");
  await address.fill("someone@example.org");
  await form.getByRole("button", { name: "Save sign-ins" }).click();
  await expect(address).toHaveValue("");
  await expect(address).toHaveAttribute("placeholder", "Held");
  // A field typed in and cleared isn't a sign-in taken away.
  await address.fill("made up");
  await address.fill("");
  await expect(form.getByRole("button", { name: "Save sign-ins" })).toBeDisabled();
  await settingsPage(page, /^Sources/);
  await expect(page.getByRole("form", { name: "Sign-ins" }).getByLabel("Address")).toHaveAttribute("placeholder", "Held");
  await expect(page.getByText("someone@example.org")).toBeHidden();
});

/** A browser that can be asked, with no push service behind it: Chromium's own needs one to be reached. */
async function pushable(page: Page, answer: NotificationPermission = "granted") {
  await page.addInitScript((given) => {
    const subscription = (key: ArrayBuffer) => ({
      endpoint: "https://fcm.googleapis.com/fcm/send/made-up",
      options: { applicationServerKey: key },
      toJSON: () => ({ keys: { p256dh: "A".repeat(87), auth: "A".repeat(22) } }),
      unsubscribe: () => {
        held = null;
        return Promise.resolve(true);
      },
    });
    let held: ReturnType<typeof subscription> | null = null;
    const registered = {
      pushManager: {
        getSubscription: () => Promise.resolve(held),
        subscribe: ({ applicationServerKey }: { applicationServerKey: Uint8Array<ArrayBuffer> }) => {
          held = subscription(applicationServerKey.buffer);
          return Promise.resolve(held);
        },
      },
    };
    Object.defineProperty(navigator, "serviceWorker", {
      value: { register: () => Promise.resolve(registered), getRegistration: () => Promise.resolve(registered), ready: Promise.resolve(registered) },
    });
    Object.assign(window, { PushManager: {}, Notification: { requestPermission: () => Promise.resolve(given) } });
  }, answer);
}

test("a browser asks to be told, and stops", async ({ page }) => {
  await pushable(page);
  await settingsPage(page, /^Notifications/);
  const here = page.getByRole("region", { name: "This browser" });
  const felix = here.getByRole("checkbox", { name: "Felix's messages" });
  await expect(felix).not.toBeChecked();
  let forgotten = 0;
  page.on("request", (request) => {
    if (request.url().endsWith("/api/push/forget")) forgotten += 1;
  });
  const asked = page.waitForRequest("**/api/push/subscription");
  await felix.click();
  expect((await asked).postDataJSON()).toEqual({ endpoint: "https://fcm.googleapis.com/fcm/send/made-up", p256dh: "A".repeat(87), auth: "A".repeat(22), channels: ["felix"] });
  await expect(felix).toBeChecked();
  const again = page.waitForRequest("**/api/push/subscription");
  await here.getByRole("checkbox", { name: "When a timer ends" }).click();
  expect((await again).postDataJSON()).toMatchObject({ channels: ["felix", "timer"] });
  await here.getByRole("checkbox", { name: "When a timer ends" }).click();
  await expect(here.getByRole("checkbox", { name: "When a timer ends" })).not.toBeChecked();
  expect(forgotten).toBe(0);
  const stopped = page.waitForRequest("**/api/push/forget");
  await felix.click();
  expect((await stopped).postDataJSON()).toEqual({ endpoint: "https://fcm.googleapis.com/fcm/send/made-up" });
  await expect(felix).not.toBeChecked();
  const left = await page.evaluate(async () => (await navigator.serviceWorker.ready).pushManager.getSubscription());
  expect(left).toBeNull();
});

test("signing out stops this browser being told", async ({ browser, baseURL }) => {
  // A session of its own, as this one ends it.
  const context = await browser.newContext({ baseURL, storageState: { cookies: [], origins: [] } });
  expect((await context.request.post("/api/test/signin")).ok()).toBeTruthy();
  const page = await context.newPage();
  await pushable(page);
  await settingsPage(page, /^Notifications/);
  const felix = page.getByRole("region", { name: "This browser" }).getByRole("checkbox", { name: "Felix's messages" });
  await felix.click();
  await expect(felix).toBeChecked();
  const stopped = page.waitForRequest("**/api/push/forget");
  await page.getByRole("button", { name: "Sign out" }).click();
  await stopped;
  await expect(page.getByRole("link", { name: "Sign in with GitHub" })).toBeVisible();
  const left = await page.evaluate(async () => (await navigator.serviceWorker.ready).pushManager.getSubscription());
  expect(left).toBeNull();
  await context.close();
});

test("signing out while asleep stops this browser and leaves the box asleep", async ({ browser, baseURL, request }) => {
  const context = await browser.newContext({ baseURL, storageState: { cookies: [], origins: [] } });
  const headers = { "X-Requested-With": "test" };
  try {
    expect((await context.request.post("/api/test/signin")).ok()).toBeTruthy();
    const page = await context.newPage();
    await pushable(page);
    await settingsPage(page, /^Notifications/);
    const felix = page.getByRole("region", { name: "This browser" }).getByRole("checkbox", { name: "Felix's messages" });
    await felix.click();
    await expect(felix).toBeChecked();
    await page.getByRole("navigation", { name: "Settings" }).getByRole("button", { name: /^Switches/ }).click();
    await page.getByLabel("The box awake").click();
    await expect(page.getByRole("heading", { name: "The box is asleep" })).toBeVisible();
    await expect(page.getByRole("button", { name: "Sign out" })).toBeVisible();
    await page.getByRole("button", { name: "Sign out" }).click();
    await expect(page.getByRole("link", { name: "Sign in with GitHub" })).toBeVisible();
    expect(await page.evaluate(stillHeld)).toBeNull();
    expect(await (await context.request.get("/api/me")).json()).toMatchObject({ signedIn: false });
    expect(await (await request.get("/api/switches")).json()).toMatchObject({ asleep: true });
  } finally {
    await request.post("/api/switches", { headers, data: { claude: true, asleep: false, r2: true } });
    await context.close();
  }
});

test("signing out goes ahead even if the browser can't be stopped", async ({ browser, baseURL }) => {
  const context = await browser.newContext({ baseURL, storageState: { cookies: [], origins: [] } });
  expect((await context.request.post("/api/test/signin")).ok()).toBeTruthy();
  const page = await context.newPage();
  await pushable(page);
  await settingsPage(page, /^Notifications/);
  const felix = page.getByRole("region", { name: "This browser" }).getByRole("checkbox", { name: "Felix's messages" });
  await felix.click();
  await expect(felix).toBeChecked();
  await page.route("**/api/push/forget", (route) => route.abort());
  await page.getByRole("button", { name: "Sign out" }).click();
  await expect(page.getByRole("link", { name: "Sign in with GitHub" })).toBeVisible();
  // Nothing can reach it now: the server hears of that from its push service, at the next send.
  const left = await page.evaluate(async () => (await navigator.serviceWorker.ready).pushManager.getSubscription());
  expect(left).toBeNull();
  await context.close();
});

/** A session of its own, as these end it, on Notifications, with a push service that doesn't answer till `letGo`, and what's been sent to be kept. */
async function askingSlowly(browser: Browser, baseURL: string | undefined) {
  const context = await browser.newContext({ baseURL, storageState: { cookies: [], origins: [] } });
  expect((await context.request.post("/api/test/signin")).ok()).toBeTruthy();
  const page = await context.newPage();
  await pushable(page);
  await page.addInitScript(() => {
    void navigator.serviceWorker.ready.then(({ pushManager }) => {
      const made = pushManager.subscribe.bind(pushManager);
      pushManager.subscribe = (options) =>
        new Promise((resolve) => {
          Object.assign(window, { letGo: () => resolve(made(options)) });
        });
    });
  });
  await settingsPage(page, /^Notifications/);
  const kept: string[] = [];
  page.on("request", (request) => {
    if (request.url().endsWith("/api/push/subscription")) kept.push(request.url());
  });
  await page.getByRole("region", { name: "This browser" }).getByRole("checkbox", { name: "Felix's messages" }).click();
  await expect.poll(() => page.evaluate(() => "letGo" in window)).toBe(true);
  return { context, page, kept };
}

const serviceAnswers = () => (window as unknown as { letGo: () => void }).letGo();
const stillHeld = async () => (await navigator.serviceWorker.ready).pushManager.getSubscription();

test("a browser's asking that's done as the session ends is let go, not kept", async ({ browser, baseURL }) => {
  const { context, page, kept } = await askingSlowly(browser, baseURL);
  let ending = (): void => undefined;
  const ended = new Promise<void>((resolve) => {
    ending = resolve;
  });
  await page.route("**/api/auth/logout", async (route) => {
    await ended;
    await route.continue();
  });
  const signingOut = page.waitForRequest("**/api/auth/logout");
  await page.getByRole("button", { name: "Sign out" }).click();
  await signingOut;
  await page.evaluate(serviceAnswers);
  await expect.poll(() => page.evaluate(stillHeld)).toBeNull();
  ending();
  await expect(page.getByRole("link", { name: "Sign in with GitHub" })).toBeVisible();
  expect(kept).toEqual([]);
  await context.close();
});

test("a browser's asking that's done after the session's ended is let go too", async ({ browser, baseURL }) => {
  const { context, page, kept } = await askingSlowly(browser, baseURL);
  await page.getByRole("button", { name: "Sign out" }).click();
  await expect(page.getByRole("link", { name: "Sign in with GitHub" })).toBeVisible();
  await page.evaluate(serviceAnswers);
  await expect.poll(() => page.evaluate(stillHeld)).toBeNull();
  expect(kept).toEqual([]);
  await context.close();
});

test("a sign-out that doesn't go through says so, shows the browser as it's left, and leaves it able to ask", async ({ page }) => {
  await pushable(page);
  await settingsPage(page, /^Notifications/);
  const felix = page.getByRole("region", { name: "This browser" }).getByRole("checkbox", { name: "Felix's messages" });
  await felix.click();
  await expect(felix).toBeChecked();
  const stillIn = page.getByRole("status").filter({ hasText: "still signed in" });
  await expect(stillIn).toBeHidden();
  await page.route("**/api/auth/logout", (route) => route.abort());
  await page.getByRole("button", { name: "Sign out" }).click();
  await expect(stillIn).toBeVisible();
  await expect(felix).not.toBeChecked();
  await felix.click();
  await expect(felix).toBeChecked();
});

test("a browser's changes go one at a time, as each sends the whole list", async ({ page }) => {
  await pushable(page);
  let letGo = (): void => undefined;
  const held = new Promise<void>((resolve) => {
    letGo = resolve;
  });
  await page.route("**/api/push/subscription", async (route) => {
    await held;
    await route.continue();
  });
  await settingsPage(page, /^Notifications/);
  const here = page.getByRole("region", { name: "This browser" });
  await here.getByRole("checkbox", { name: "Felix's messages" }).click();
  await expect(here.getByRole("checkbox", { name: "When a timer ends" })).toBeDisabled();
  letGo();
  await expect(here.getByRole("checkbox", { name: "When a timer ends" })).toBeEnabled();
  await here.getByRole("checkbox", { name: "Felix's messages" }).click();
  await expect(here.getByRole("checkbox", { name: "Felix's messages" })).not.toBeChecked();
});

test("a browser that won't show notifications says so, with nothing chosen", async ({ page }) => {
  await pushable(page, "denied");
  await settingsPage(page, /^Notifications/);
  const here = page.getByRole("region", { name: "This browser" });
  await here.getByRole("checkbox", { name: "Felix's messages" }).click();
  await expect(here.getByRole("status")).toContainText("won't show notifications");
  await expect(here.getByRole("checkbox", { name: "Felix's messages" })).not.toBeChecked();
});

test("a browser asked under the box's old keys asks again under its new ones", async ({ page }) => {
  await pushable(page);
  await page.addInitScript(() => {
    void navigator.serviceWorker.ready.then((registered) => registered.pushManager.subscribe({ applicationServerKey: new Uint8Array(65) }));
  });
  await page.route("**/api/push/channels", (route) => route.fulfill({ json: { channels: [] } }));
  await settingsPage(page, /^Notifications/);
  const felix = page.getByRole("region", { name: "This browser" }).getByRole("checkbox", { name: "Felix's messages" });
  const stopped = page.waitForRequest("**/api/push/forget");
  await felix.click();
  await stopped;
  await expect(felix).toBeChecked();
  const key = await page.evaluate(async () => {
    const held = await (await navigator.serviceWorker.ready).pushManager.getSubscription();
    return new Uint8Array(held?.options.applicationServerKey ?? new ArrayBuffer(0)).some((byte) => byte !== 0);
  });
  expect(key).toBe(true);
});

test("what a browser asked for that can't be read isn't taken for nothing", async ({ page }) => {
  await pushable(page);
  await page.addInitScript(() => {
    void navigator.serviceWorker.ready.then((registered) => registered.pushManager.subscribe({ applicationServerKey: new Uint8Array(65) }));
  });
  await page.route("**/api/push/channels", (route) => route.abort());
  await settingsPage(page, /^Notifications/);
  const here = page.getByRole("region", { name: "This browser" });
  await expect(here.getByText("couldn't be read")).toBeVisible();
  await expect(here.getByRole("checkbox")).toHaveCount(0);
  await page.unroute("**/api/push/channels");
  await page.route("**/api/push/channels", (route) => route.fulfill({ json: { channels: ["timer"] } }));
  await here.getByRole("button", { name: "Try again" }).click();
  await expect(here.getByRole("checkbox", { name: "When a timer ends" })).toBeChecked();
});

test("what a browser asked for is shown when it comes back", async ({ page }) => {
  await pushable(page);
  await page.route("**/api/push/channels", (route) => route.fulfill({ json: { channels: ["timer"] } }));
  await page.addInitScript(() => {
    void navigator.serviceWorker.ready.then((registered) => registered.pushManager.subscribe({ applicationServerKey: new Uint8Array(65) }));
  });
  await settingsPage(page, /^Notifications/);
  await expect(page.getByRole("region", { name: "This browser" }).getByRole("checkbox", { name: "When a timer ends" })).toBeChecked();
});

test("a backup comes down and goes back in, saying what came of it", async ({ page }) => {
  await page.goto("/backup");
  const download = page.waitForEvent("download");
  await page.getByRole("link", { name: "Download a backup" }).click();
  await page.getByLabel("Import a backup").setInputFiles(await (await download).path());
  await expect(page.getByRole("status")).toContainText("Restored the settings");
});

test("a backup keeps Claude controls until confirmed and asks about work before switching", async ({ page }) => {
  const controls = { current: { claude: true, capUsd: 3 }, saved: { claude: false, capUsd: null } };
  const switches: unknown[] = [];
  await page.route("**/api/backup/import/keep-controls", (route) => route.fulfill({ json: { done: true, said: "Restored", controls } }));
  await page.route("**/api/switches", (route) => {
    if (route.request().method() !== "POST") return route.continue();
    switches.push(route.request().postDataJSON());
    return route.fulfill({ json: { ask: switches.length === 1, running: [{ words: "Review in progress" }] } });
  });
  await page.goto("/backup");
  const file = { name: "made-up.json", mimeType: "application/json", buffer: Buffer.from("{}") };
  await page.getByLabel("Import a backup").setInputFiles(file);
  const preview = page.getByRole("alertdialog", { name: "Restore Claude settings too?" });
  await expect(preview).toContainText("Claude on, monthly cap USD 3");
  await expect(preview).toContainText("Claude off, no monthly cap");
  await preview.getByRole("button", { name: "Keep current" }).click();
  expect(switches).toEqual([]);
  await page.getByLabel("Import a backup").setInputFiles(file);
  await preview.getByRole("button", { name: "Restore both" }).click();
  const asking = page.getByRole("alertdialog", { name: "Claude's busy" });
  await expect(asking).toContainText("Review in progress");
  expect(switches).toEqual([{ restore: controls }]);
  await asking.getByRole("button", { name: "Let it finish" }).click();
  await expect(page.getByRole("status")).toHaveText("Restored the Claude switch and spending cap.");
  expect(switches).toEqual([{ restore: controls }, { restore: controls, running: "finish" }]);
});

test("a file that isn't a backup says so", async ({ page }) => {
  await page.goto("/backup");
  await page.getByLabel("Import a backup").setInputFiles({ name: "made-up.json", mimeType: "application/json", buffer: Buffer.from("not a backup") });
  await expect(page.getByRole("status")).toContainText("That isn't a Decrastination backup");
});

test("a file past what Import reads says so", async ({ page }) => {
  await page.route("**/api/backup/import/keep-controls", (route) => route.fulfill({ status: 413, json: { error: "made up" } }));
  await page.goto("/backup");
  await page.getByLabel("Import a backup").setInputFiles({ name: "made-up.json", mimeType: "application/json", buffer: Buffer.from("{}") });
  await expect(page.getByRole("status")).toHaveText("That file is too big to be a backup.");
});

test("a reset asks first, says what it did, and its copy brings it back", async ({ page }) => {
  await page.goto("/backup");
  const row = page.getByRole("listitem").filter({ hasText: "What Felix remembers" });
  await row.getByRole("button", { name: "Reset" }).click();
  const asking = page.getByRole("alertdialog", { name: "Reset what Felix remembers?" });
  await asking.getByRole("button", { name: "Keep it" }).click();
  await expect(asking).toBeHidden();
  await expect(page.getByRole("status")).toHaveCount(0);
  await row.getByRole("button", { name: "Reset" }).click();
  await asking.getByRole("button", { name: "Reset" }).click();
  await expect(page.getByRole("status")).toContainText("What Felix remembers: reset. A copy of everything from before is in the app's own files");
  await page.getByRole("listitem").filter({ hasText: /^reset-/ }).first().getByRole("button", { name: "Restore" }).click();
  await expect(page.getByRole("status")).toContainText("Restored the settings");
});

test("Setup offers the empty timetable held back, as this server applies what's sent", async ({ page }) => {
  // The made-up stores hold one, kept at your word: its row says so, with the way to take it after all. Not pressed here, as
  // the tests share these stores and the days' lessons come from the timetable (pages.spec.ts presses one on a made-up view).
  await page.goto("/setup");
  const row = page.getByRole("region", { name: "Sources" }).getByRole("listitem").filter({ hasText: "Power Planner's timetable" });
  await expect(row).toContainText("Kept as it was before");
  await expect(row.getByRole("button")).toHaveText(["Use the empty one"]);
});

test("switches follow a second client on return and every half minute, including in sleep", async ({ page, request }) => {
  const set = async (data: { claude?: boolean; r2?: boolean; asleep?: boolean }) => {
    const response = await request.post("/api/switches", { data, headers: { "X-Requested-With": "test" } });
    expect(response.ok()).toBe(true);
  };
  await page.clock.install();
  await settingsPage(page, /^Switches/);
  const claude = page.getByLabel("Claude", { exact: true });
  const r2 = page.getByLabel("Copies to R2", { exact: true });
  try {
    await expect(r2).toBeChecked();
    await set({ r2: false, claude: false });
    await page.evaluate(() => document.dispatchEvent(new Event("visibilitychange")));
    await expect(r2).not.toBeChecked();
    await expect(claude).not.toBeChecked();
    await set({ asleep: true });
    await page.clock.fastForward(30_000);
    await expect(page.getByRole("heading", { name: "The box is asleep" })).toBeVisible();
    await expect(r2).not.toBeChecked();
    await set({ r2: true });
    await page.clock.fastForward(30_000);
    await expect(r2).toBeChecked();
    await set({ asleep: false, claude: true });
    await page.evaluate(() => document.dispatchEvent(new Event("visibilitychange")));
    await expect(page.getByRole("navigation", { name: "Settings" })).toBeVisible();
  } finally {
    await set({ claude: true, r2: true, asleep: false });
  }
});

test("sleep blocks further calls even when the current job can finish while awake", async ({ page }) => {
  const state = { claude: true, r2: true, asleep: false, finishing: false, running: [{ words: "A chat answer", since: 1 }] };
  const changes: unknown[] = [];
  await page.route("**/api/switches", (route) => {
    if (route.request().method() === "POST") {
      const change = route.request().postDataJSON();
      changes.push(change);
      if (change.running) state.asleep = true;
      else return route.fulfill({ json: { ...state, ask: true } });
    }
    return route.fulfill({ json: { ...state, ask: false } });
  });
  await settingsPage(page, /^Switches/);
  const asking = page.getByRole("alertdialog", { name: "Claude's busy" });
  await page.getByLabel("Claude", { exact: true }).click();
  await expect(asking.getByRole("button", { name: "Let it finish" })).toBeVisible();
  await asking.getByRole("button", { name: "Don't switch" }).click();
  await page.getByLabel("The box awake").click();
  await expect(asking).toContainText("Sleep stops further calls on the box");
  await expect(asking.getByRole("button", { name: "Let it finish" })).toHaveCount(0);
  await asking.getByRole("button", { name: "Sleep now" }).click();
  await expect.poll(() => changes).toEqual([{ claude: false }, { asleep: true }, { asleep: true, running: "finish" }]);
});

test("a stale switch read cannot reverse a change or bring a finished job back", async ({ page }) => {
  await page.clock.install();
  let reads = 0;
  let release = (): void => undefined;
  const wait = new Promise<void>((resolve) => { release = resolve; });
  const state = { claude: true, r2: true, asleep: false, finishing: false, ask: false, running: [{ words: "A test job", since: 1 }] };
  await page.route("**/api/switches", async (route) => {
    if (route.request().method() === "POST") {
      state.r2 = false;
      return route.fulfill({ json: state });
    }
    if (++reads === 2) {
      const old = structuredClone(state);
      await wait;
      return route.fulfill({ json: old });
    }
    return route.fulfill({ json: state });
  });
  await settingsPage(page, /^Switches/);
  const r2 = page.getByLabel("Copies to R2", { exact: true });
  await expect(page.getByText("A test job")).toBeVisible();
  await page.clock.fastForward(30_000);
  await expect.poll(() => reads).toBe(2);
  state.running = [];
  await r2.click();
  await expect(r2).not.toBeChecked();
  const stale = page.waitForResponse("**/api/switches");
  release();
  await (await stale).finished();
  await expect(r2).not.toBeChecked();
  await expect(page.getByText("A test job")).toHaveCount(0);
  state.running = [{ words: "A later job", since: 2 }];
  await page.clock.fastForward(30_000);
  await expect(page.getByText("A later job")).toBeVisible();
  state.running = [];
  await page.clock.fastForward(30_000);
  await expect(page.getByText("A later job")).toHaveCount(0);
});

test("the switches turn Claude, R2 and the box off and on, and keep working while asleep (Q211)", async ({ page }) => {
  await page.goto("/settings");
  await page.getByRole("button", { name: /^Switches/ }).click();
  try {
    for (const name of ["Claude", "Copies to R2"]) {
      const one = page.getByLabel(name, { exact: true });
      await expect(one).toBeChecked();
      // Each is the server's: it's set as the server says.
      await one.click();
      await expect(one).not.toBeChecked();
      await one.click();
      await expect(one).toBeChecked();
    }
    await page.getByLabel("The box awake").click();
    await expect(page.getByRole("heading", { name: "The box is asleep" })).toBeVisible();
    // Asleep, the rest of the site is refused: a page asked for is the switches again.
    await page.goto("/work");
    await expect(page.getByRole("heading", { name: "The box is asleep" })).toBeVisible();
    await page.getByLabel("The box awake").click();
    await expect(page.getByRole("heading", { name: "The box is asleep" })).toBeHidden();
    await expect(page.getByRole("button", { name: "New task" })).toBeVisible();
  } finally {
    // Whatever came of it, the box is left awake for the tests after.
    await page.request.post("/api/switches", { data: { claude: true, asleep: false, r2: true }, headers: { "X-Requested-With": "test" } });
  }
});

/** [name] put in Files from the page, made up, and its row once it's listed. */
async function putInFiles(page: Page, name: string, words: string): Promise<Locator> {
  await page.goto("/files");
  await expect(page.getByRole("heading", { name: "Files" })).toBeVisible();
  await page.getByTestId("files-input").setInputFiles({ name, mimeType: "text/plain", buffer: Buffer.from(words) });
  const row = page.getByTestId("file").filter({ hasText: name });
  await expect(row).toContainText("from you");
  return row;
}

test("a file's put in Files, comes down whole under its own name, and is deleted, asking first", async ({ page }) => {
  const row = await putInFiles(page, "made-up notes, part 1.txt", "Some made-up notes");
  await expect(page.getByText(/ used$/)).toBeVisible();
  const download = page.waitForEvent("download");
  await row.getByRole("link", { name: "Download made-up notes, part 1.txt" }).click();
  expect((await download).suggestedFilename()).toBe("made-up notes, part 1.txt");
  expect(readFileSync(await (await download).path(), "utf-8")).toBe("Some made-up notes");
  // Downloaded with the box unticked, it stays.
  await page.reload();
  await expect(row).toBeVisible();
  await row.getByRole("button", { name: "Delete", exact: true }).click();
  const asking = page.getByRole("alertdialog", { name: "Delete made-up notes, part 1.txt?" });
  await asking.getByRole("button", { name: "Keep it" }).click();
  await expect(asking).toBeHidden();
  await expect(row).toBeVisible();
  await row.getByRole("button", { name: "Delete", exact: true }).click();
  await asking.getByRole("button", { name: "Delete" }).click();
  await expect(row).toHaveCount(0);
});

test("a browser without a save picker keeps the file until the saved copy is confirmed", async ({ page }) => {
  await page.addInitScript(() => {
    Object.defineProperty(window, "showSaveFilePicker", { value: undefined });
  });
  const row = await putInFiles(page, "made-up sheet.txt", "A made-up sheet");
  await expect(row.getByLabel("Delete after downloading")).not.toBeChecked();
  await row.getByLabel("Delete after downloading").check();
  const download = page.waitForEvent("download");
  await row.getByRole("link", { name: "Download made-up sheet.txt" }).click();
  expect(readFileSync(await (await download).path(), "utf-8")).toBe("A made-up sheet");
  const asking = row.getByRole("alertdialog", { name: "Did you save made-up sheet.txt?" });
  await asking.getByRole("button", { name: "Keep it" }).click();
  await page.reload();
  await expect(row).toBeVisible();
  await row.getByLabel("Delete after downloading").check();
  const again = page.waitForEvent("download");
  await row.getByRole("link", { name: "Download made-up sheet.txt" }).click();
  expect(readFileSync(await (await again).path(), "utf-8")).toBe("A made-up sheet");
  await asking.getByRole("button", { name: "I saved it. Delete from Files" }).click();
  await expect(row).toHaveCount(0);
  await page.reload();
  await expect(page.getByRole("heading", { name: "Files" })).toBeVisible();
  await expect(row).toHaveCount(0);
});

test("a browser that blocks the download leaves the file on the box", async ({ page }) => {
  const row = await putInFiles(page, "made-up blocked.txt", "Made-up words");
  await page.evaluate(() => {
    Object.defineProperty(window, "showSaveFilePicker", { value: undefined });
    document.addEventListener("click", (event) => {
      if (event.target instanceof HTMLAnchorElement && event.target.protocol === "blob:") event.preventDefault();
    });
  });
  await row.getByLabel("Delete after downloading").check();
  await row.getByRole("link", { name: /^Download / }).click();
  await expect(row.getByRole("alertdialog")).toBeVisible();
  await page.reload();
  await expect(row).toBeVisible();
});

// The browser's own private file system gives each test a real destination without a system dialog.
async function savePicker(page: Page, result: "cancel" | "write" | "close" | "unreadable" | "corrupt" | "save") {
  await page.evaluate(async (result) => {
    const folder = await navigator.storage.getDirectory();
    const file = await folder.getFileHandle("destination", { create: true });
    const prior = await file.createWritable();
    await prior.write("Previous contents");
    await prior.close();
    Object.defineProperty(window, "showSaveFilePicker", {
      value: async () => {
        if (result === "cancel") throw new DOMException("Cancelled", "AbortError");
        return {
          async createWritable() {
            const stream = await file.createWritable();
            return {
              async write(blob: Blob) {
                if (result === "write") throw new Error("Write failed");
                await stream.write(blob);
              },
              async close() {
                if (result === "close") throw new Error("Close failed");
                await stream.close();
              },
              abort: () => stream.abort(),
            };
          },
          async getFile() {
            if (result === "unreadable") throw new Error("Read failed");
            const saved = await file.getFile();
            return result === "corrupt" ? new File([saved.slice(0, -1), "?"], saved.name) : saved;
          },
        };
      },
    });
  }, result);
}

async function savedText(page: Page) {
  return page.evaluate(async () => {
    const folder = await navigator.storage.getDirectory();
    return (await (await folder.getFileHandle("destination")).getFile()).text();
  });
}

for (const result of ["cancel", "refused", "truncated", "write", "close", "unreadable", "corrupt", "save"] as const) {
  test(`Delete after downloading checks the local copy before deleting: ${result}`, async ({ page }) => {
    // Corrupt just the last byte of the second piece.
    const text = result === "corrupt" ? "x".repeat(1024 * 1024 + 1) : "A made-up list";
    const row = await putInFiles(page, `made-up ${result}.txt`, text);
    await savePicker(page, result === "refused" || result === "truncated" ? "save" : result);
    const link = row.getByRole("link", { name: /^Download / });
    const path = await link.getAttribute("href");
    if (!path) throw new Error("Missing file link");
    if (result === "refused" || result === "truncated") {
      await page.route(path, (route) => route.request().method() === "GET" ? route.fulfill({ status: result === "refused" ? 403 : 200, body: "short" }) : route.continue());
    }
    let deletes = 0;
    page.on("request", (request) => {
      if (request.method() === "DELETE") deletes++;
    });
    await row.getByLabel("Delete after downloading").check();
    await link.click();
    if (result === "save") {
      await expect(row).toHaveCount(0);
      expect(await savedText(page)).toBe(text);
      expect(deletes).toBe(1);
    } else {
      await expect(row.getByRole("status")).toContainText("kept");
      expect(await savedText(page)).toBe(result === "corrupt" || result === "unreadable" ? text : "Previous contents");
      await page.reload();
      await expect(row).toBeVisible();
      expect(deletes).toBe(0);
    }
  });
}

test("a file Files won't keep says why", async ({ page }) => {
  await page.route("**/api/files?*", (route) => route.fulfill({ status: 413, json: { error: "made up" } }));
  await page.goto("/files");
  await page.getByTestId("files-input").setInputFiles({ name: "made-up big.bin", mimeType: "application/octet-stream", buffer: Buffer.from("made") });
  await expect(page.getByRole("status")).toHaveText("made-up big.bin: A file is 200 MB at most");
  await expect(page.getByTestId("file").filter({ hasText: "made-up big.bin" })).toHaveCount(0);
});
