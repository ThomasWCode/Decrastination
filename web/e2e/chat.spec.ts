import { expect, test, type Locator, type Page } from "@playwright/test";

// The chat, against a server in commands mode, with a stand-in for Claude (claude-stand-in.mjs) and a made-up chat (global-setup.ts). The
// tests share it and run in order: the first two read the same new message, and the last clears it all.

// The first with the words: a reply that quotes them comes after.
const message = (page: Page, words: string): Locator => page.getByTestId("message").filter({ hasText: words }).first();

/** [words] sent as a turn of the chat, not a reply to what the box is offered. */
async function say(page: Page, words: string) {
  const box = page.getByRole("textbox", { name: /^Tell / });
  await expect(box).toBeVisible();
  const offered = page.getByRole("button", { name: "Not replying to this" });
  if (await offered.isVisible()) await offered.click();
  await box.fill(words);
  await page.getByRole("button", { name: "Send", exact: true }).click();
  await expect(message(page, words)).toBeVisible();
}

test("what's new is marked, and passing through leaves it new", async ({ page }) => {
  await page.goto("/");
  await expect(page.getByText("New messages")).toBeVisible();
  await expect(page.getByTestId("message").filter({ hasText: "A new word for you" })).toBeInViewport();
  await page.getByRole("navigation", { name: "Pages" }).getByRole("link", { name: "Work" }).click();
  await expect(page).toHaveTitle("(1) Decrastination");
  await expect(page.getByRole("img", { name: "1 unread" })).toBeVisible();
  await page.getByRole("navigation", { name: "Pages" }).getByRole("link", { name: "Chat" }).click();
  await expect(page.getByText("New messages")).toBeVisible();
  await expect(page).toHaveTitle("Decrastination");
});

test("a look that's lasted reads it, and the mark's gone at the next visit", async ({ page }) => {
  await page.goto("/");
  await expect(page.getByText("New messages")).toBeVisible();
  await page.waitForTimeout(3_400);
  // Still there this visit: it's over what was new when it opened.
  await expect(page.getByText("New messages")).toBeVisible();
  await page.getByRole("navigation", { name: "Pages" }).getByRole("link", { name: "Work" }).click();
  await expect(page.getByRole("img", { name: "Nothing unread" })).toBeVisible();
  await page.getByRole("navigation", { name: "Pages" }).getByRole("link", { name: "Chat" }).click();
  await expect(page.getByTestId("chat-list")).toBeVisible();
  await expect(page.getByText("New messages")).toBeHidden();
});

test("a rewrite shows its own limit and retains every character after a refusal", async ({ page }) => {
  await page.route("**/api/views/chat*", async (route) => {
    const response = await route.fetch();
    const view = await response.json();
    view.toCheck = [{ id: "unclear", about: "A task", words: "Earlier words", rewrite: true, buttons: [], lines: [] }];
    await route.fulfill({ response, json: view });
  });
  const sent: string[] = [];
  await page.route("**/api/commands", async (route) => {
    const { id, action } = route.request().postDataJSON().commands[0];
    if (action.type !== "RereadInstruction") return route.fallback();
    sent.push(action.text);
    await route.fulfill({ json: [{ id, state: sent.length === 1 ? "refused" : "applied", why: "Can't rewrite this now" }] });
  });
  await page.goto("/");
  const row = page.getByTestId("your-change").filter({ hasText: "Earlier words" });
  await row.getByRole("button", { name: "Write again" }).click();
  const field = row.getByLabel("In your words");
  const send = row.getByRole("button", { name: "Send to Claude" });
  await field.fill("x".repeat(1001));
  await expect(send).toBeDisabled();
  await expect(row.getByRole("alert")).toContainText("1000");
  await expect(field).toHaveValue("x".repeat(1001));
  const draft = `  ${"y".repeat(999)}  `;
  await field.fill(draft);
  await send.click();
  await expect(row.getByRole("status")).toHaveText("Can't rewrite this now");
  await expect(field).toHaveValue(draft);
  await field.fill("z".repeat(1000));
  await send.click();
  await expect(field).toBeHidden();
  expect(sent.map((text) => text.trim().length)).toEqual([999, 1000]);
});

test("a rewrite is still available to copy if another client removes the instruction", async ({ page }) => {
  let gone = false;
  await page.route("**/api/views/chat*", async (route) => {
    const response = await route.fetch();
    const view = await response.json();
    view.toCheck = gone ? [] : [{ id: "gone", about: "A task", words: "Edit these words", rewrite: true, buttons: [], lines: [] }];
    await route.fulfill({ response, json: view });
  });
  await page.goto("/");
  const row = page.getByTestId("your-change").filter({ hasText: "Edit these words" });
  await row.getByRole("button", { name: "Write again" }).click();
  const text = "  New words\nwith a second line  ";
  await row.getByLabel("In your words").fill(text);
  gone = true;
  await page.evaluate(() => document.dispatchEvent(new Event("visibilitychange")));
  const copy = page.getByLabel(/Copy your draft/);
  await expect(copy).toHaveValue(text);
  await page.getByRole("button", { name: "Close draft" }).click();
  await expect(copy).toBeHidden();
});

test("Enter that confirms what an input method's composing sends nothing", async ({ page }) => {
  await page.goto("/");
  const box = page.getByRole("textbox", { name: /^Tell / });
  await box.fill("Still being composed");
  await box.dispatchEvent("keydown", { key: "Enter", isComposing: true, bubbles: true });
  await expect(box).toHaveValue("Still being composed");
  await box.fill("");
});

test("his question's offered to the box, and turned down it stays so, its chips still there", async ({ page }) => {
  await page.goto("/");
  await expect(page.getByText("Replying to Fe")).toBeVisible();
  await expect(page.getByRole("form", { name: "Write to Fe" }).getByText("How did the second made-up worksheet go?")).toBeVisible();
  await page.getByRole("button", { name: "Not replying to this" }).click();
  await expect(page.getByText("Replying to Fe")).toBeHidden();
  await expect(page.getByRole("group", { name: "His replies" }).getByRole("button", { name: "easier" })).toBeVisible();
});

test("a message is answered, and the box is ready for the next", async ({ page }) => {
  await page.goto("/");
  await say(page, "How does tomorrow look?");
  await expect(message(page, "I hear you.")).toBeVisible();
  await expect(page.getByRole("textbox", { name: /^Tell / })).toHaveValue("");
});

/** Two pictures of a pixel, each shrunk to a photo of its own name. */
const PHOTO = Buffer.from("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==", "base64");
const OTHER = Buffer.from("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAIAAACQd1PeAAAADElEQVR4nGM4IScHAAK2AQU0pnWqAAAAAElFTkSuQmCC", "base64");

for (const stage of ["decoding", "hashing"] as const) {
  test(`a photo still ${stage} reserves its slot and blocks Enter and Send`, async ({ page }) => {
    await page.goto("/");
    const box = page.getByRole("textbox", { name: /^Tell / });
    await box.fill("With the picture");
    await page.evaluate((stage) => {
      const wait = new Promise<void>((resolve) => Object.assign(window, { finishPhoto: resolve }));
      const make = window.createImageBitmap.bind(window);
      const digest = crypto.subtle.digest.bind(crypto.subtle);
      const hold = async () => {
        Object.assign(window, { preparingPhoto: true });
        await wait;
      };
      if (stage === "decoding") Object.assign(window, { createImageBitmap: async (file: File) => { await hold(); return make(file); } });
      else Object.assign(crypto.subtle, { digest: async (name: string, bytes: ArrayBuffer) => {
        await hold();
        const answer = await digest(name, bytes);
        Object.assign(window, { digestFinished: true });
        return answer;
      } });
    }, stage);
    const input = page.getByTestId("chat-photo-input");
    const photo = { name: "small.png", mimeType: "image/png", buffer: PHOTO };
    await input.setInputFiles([photo, photo, photo, photo]);
    await expect.poll(() => page.evaluate(() => "preparingPhoto" in window)).toBe(true);
    await box.press("Enter");
    await expect(box).toHaveValue("With the picture");
    await expect(input).toBeDisabled();
    await expect(page.getByRole("button", { name: "Send", exact: true })).toBeDisabled();
    const chosen = page.getByRole("group", { name: "Photos to send" });
    if (stage === "hashing") {
      for (let n = 0; n < 4; n++) await chosen.getByRole("button", { name: "Not this one" }).first().click();
      await box.fill("After removal");
    }
    await page.evaluate(() => (window as Window & { finishPhoto?: () => void }).finishPhoto?.());
    await expect(page.getByRole("button", { name: "Send", exact: true })).toBeEnabled();
    if (stage === "decoding") await expect(chosen.getByRole("img")).toHaveCount(1);
    else {
      await expect.poll(() => page.evaluate(() => "digestFinished" in window)).toBe(true);
      await expect(box).toHaveValue("After removal");
      await expect(chosen).toHaveCount(0);
    }
  });
}

test("a photo alone is a message, shown till he's answered it and his line of it after; one kept stays", async ({ page }) => {
  await page.goto("/");
  const offered = page.getByRole("button", { name: "Not replying to this" });
  if (await offered.isVisible()) await offered.click();
  await page.getByTestId("chat-photo-input").setInputFiles({ name: "page.png", mimeType: "image/png", buffer: PHOTO });
  const chosen = page.getByRole("group", { name: "Photos to send" });
  await expect(chosen.getByRole("img")).toHaveCount(1);
  await expect(chosen.getByLabel("Delete after use")).toBeChecked();
  await page.getByRole("button", { name: "Send", exact: true }).click();
  await expect(message(page, "I see the photo.")).toBeVisible();
  // Answered, it's let go: his line of it in its place.
  await expect(page.getByText("[photo: a page of questions]")).toBeVisible();
  // Kept, it stays after he's answered, his line its words.
  await page.getByTestId("chat-photo-input").setInputFiles({ name: "kept.png", mimeType: "image/png", buffer: OTHER });
  await chosen.getByLabel("Delete after use").uncheck();
  await page.getByRole("textbox", { name: /^Tell / }).fill("This one's kept");
  await page.getByRole("button", { name: "Send", exact: true }).click();
  await expect(message(page, "This one's kept").getByRole("img", { name: "a page of questions" })).toBeVisible();
});

test("a file alone is a message, put in Files first, its card under it to download till it's gone from there", async ({ page }) => {
  await page.goto("/");
  const offered = page.getByRole("button", { name: "Not replying to this" });
  if (await offered.isVisible()) await offered.click();
  await page.getByTestId("chat-file-input").setInputFiles({ name: "made-up essay.txt", mimeType: "text/plain", buffer: Buffer.from("A made-up essay") });
  const chosen = page.getByRole("group", { name: "Files to send" });
  await expect(chosen).toContainText("made-up essay.txt");
  await expect(chosen.getByText("uploading…")).toBeHidden();
  await page.getByRole("button", { name: "Send", exact: true }).click();
  await expect(chosen).toBeHidden();
  const sent = page.getByTestId("message").filter({ hasText: "made-up essay.txt" });
  await expect(sent.getByRole("link", { name: "Download made-up essay.txt" })).toBeVisible();
  // Deleted in Files, the message keeps its name alone.
  await page.getByRole("navigation", { name: "Pages" }).getByRole("link", { name: "Files" }).click();
  const row = page.getByTestId("file").filter({ hasText: "made-up essay.txt" });
  await expect(row).toContainText("from you");
  await row.getByRole("button", { name: "Delete", exact: true }).click();
  await page.getByRole("alertdialog", { name: "Delete made-up essay.txt?" }).getByRole("button", { name: "Delete" }).click();
  await expect(row).toHaveCount(0);
  await page.getByRole("navigation", { name: "Pages" }).getByRole("link", { name: "Chat" }).click();
  await expect(sent.getByText("(gone from Files)")).toBeVisible();
  await expect(sent.getByRole("link", { name: "Download made-up essay.txt" })).toHaveCount(0);
});

test("a file not kept says why, and the message waits for one still uploading", async ({ page }) => {
  let letGo: () => void = () => undefined;
  const held = new Promise<void>((resolve) => (letGo = resolve));
  await page.route("**/api/files?*", async (route) => {
    if (route.request().url().includes("refused")) return route.fulfill({ status: 413, json: { error: "made up" } });
    await held;
    await route.fulfill({ json: { id: "0a1b2c3d4e5f6a7b8c9d", name: "made-up slow.txt", size: 4, type: "text/plain" } });
  });
  await page.goto("/");
  const input = page.getByTestId("chat-file-input");
  await input.setInputFiles({ name: "made-up refused.bin", mimeType: "application/octet-stream", buffer: Buffer.from("made") });
  await expect(page.getByRole("form", { name: /^Write to/ }).getByRole("status")).toHaveText("made-up refused.bin: A file is 200 MB at most");
  await expect(page.getByRole("group", { name: "Files to send" })).toBeHidden();
  await input.setInputFiles({ name: "made-up slow.txt", mimeType: "text/plain", buffer: Buffer.from("slow") });
  const chosen = page.getByRole("group", { name: "Files to send" });
  await expect(chosen.getByText("uploading…")).toBeVisible();
  await expect(page.getByRole("button", { name: "Send", exact: true })).toBeDisabled();
  letGo();
  await expect(chosen.getByText("uploading…")).toBeHidden();
  await expect(page.getByRole("button", { name: "Send", exact: true })).toBeEnabled();
  await chosen.getByRole("button", { name: "Not made-up slow.txt" }).click();
  await expect(chosen).toBeHidden();
});

test("what a job on your PC asks is shown in full, with Allow and Deny while it waits, and what it did is folded", async ({ page }) => {
  const until = Date.now() + 5 * 60_000;
  const allow = { type: "AnswerPcAsk", id: "made-up-ask", allow: true };
  const deny = { type: "AnswerPcAsk", id: "made-up-ask", allow: false };
  // The real view, with made-up messages of his from a job on the PC put at its end.
  await page.route("**/api/views/chat*", async (route) => {
    const response = await route.fetch();
    const view = await response.json();
    const his = view.rows.findLast((row: { yours: boolean }) => !row.yours);
    const row = (id: string, words: string, more: object) => ({ ...his, id, texts: [words], day: null, quote: null, about: null, waiting: false, mark: null, note: null, said: null, chips: [], unsent: [], folds: false, did: "", wrong: "", searched: null, sources: [], shown: [], cards: [], lines: [], photos: [], files: [], ask: null, steps: [], ...more });
    view.rows.push(
      row("made-up-ask", "Your PC wants to look at something.", { ask: { heading: "Your PC: this would read your keys", what: "cat ~/made-up/keys/a-made-up-key-with-a-very-long-name-that-goes-on-and-on-past-the-edge-of-its-card.txt", keys: true, waiting: true, state: null, allow, deny, until, yes: "Allow", no: "Deny" } }),
      row("made-up-asked", "Your PC wanted to delete something.", { ask: { heading: "Your PC wants to", what: "rm made-up-file.txt", keys: false, waiting: false, state: "Denied", allow: null, deny: null, until, yes: "Allow", no: "Deny" } }),
      row("made-up-done", "Made the made-up list.", { folds: true, did: "Steps: 2", steps: ["Bash: ls made-up-folder", "You denied: Bash: rm made-up-file.txt"], files: [{ id: "0a1b2c3d4e5f6a7b8c9e", name: "made-up list.txt", size: "1 KB", url: null }] }),
    );
    await route.fulfill({ response, json: view });
  });
  const sent: unknown[] = [];
  await page.route("**/api/commands", async (route) => {
    const action = route.request().postDataJSON().commands[0].action;
    if (action.type !== "AnswerPcAsk") return route.fallback();
    sent.push(action);
    await route.fulfill({ json: [{ id: "x", state: sent.length === 1 ? "applied" : "dropped", why: sent.length === 1 ? null : "A made-up reason", revision: 1 }] });
  });
  await page.goto("/");
  const asking = message(page, "Your PC wants to look at something.").getByTestId("pc-ask");
  await expect(asking.getByText("Your PC: this would read your keys")).toBeVisible();
  await expect(asking.getByText("a-made-up-key-with-a-very-long-name", { exact: false })).toBeVisible();
  await expect(asking.getByText("This would read your keys", { exact: true })).toBeVisible();
  await asking.getByRole("button", { name: "Allow" }).click();
  await expect.poll(() => sent).toEqual([allow]);
  await expect(asking.getByRole("status")).toHaveCount(0);
  await asking.getByRole("button", { name: "Deny" }).click();
  await expect(asking.getByRole("status")).toHaveText("A made-up reason");
  expect(sent).toEqual([allow, deny]);
  // Answered, it says how, with nothing to press.
  const asked = message(page, "Your PC wanted to delete something.").getByTestId("pc-ask");
  await expect(asked.getByText("Denied")).toBeVisible();
  await expect(asked.getByRole("button")).toHaveCount(0);
  await expect(asked.getByText("This would read your keys", { exact: true })).toHaveCount(0);
  // What it did, folded; its file gone from Files, its name alone.
  const done = message(page, "Made the made-up list.");
  await expect(done.getByText("made-up list.txt")).toBeVisible();
  await expect(done.getByText("(gone from Files)")).toBeVisible();
  await expect(done.getByText("Bash: ls made-up-folder")).toBeHidden();
  await done.getByRole("button", { name: /Show what he did/ }).click();
  await expect(done.getByRole("list", { name: "What it did on your PC" }).getByRole("listitem")).toHaveText(["Bash: ls made-up-folder", "You denied: Bash: rm made-up-file.txt"]);
});

test("Enter sends, and what's unsent stays through a move to another page", async ({ page }) => {
  await page.goto("/");
  const box = page.getByRole("textbox", { name: /^Tell / });
  await expect(box).toBeVisible();
  await box.fill("Half a thought");
  await page.getByRole("navigation", { name: "Pages" }).getByRole("link", { name: "Work" }).click();
  await page.getByRole("navigation", { name: "Pages" }).getByRole("link", { name: "Chat" }).click();
  await expect(box).toHaveValue("Half a thought");
  await box.press("Enter");
  await expect(message(page, "Half a thought")).toBeVisible();
  await expect(box).toHaveValue("");
});

test("once you've talked to him, a question from before says it waits, with nothing offered", async ({ page }) => {
  await page.goto("/");
  await expect(page.getByRole("textbox", { name: /^Tell / })).toBeVisible();
  await expect(page.getByText("Replying to Fe")).toBeHidden();
  await expect(message(page, "How did the second made-up worksheet go?").getByText("waiting for your answer")).toBeVisible();
});

test("Mark answered takes it off, and its Undo puts it back", async ({ page }) => {
  await page.goto("/");
  const question = message(page, "How did the first made-up worksheet go?");
  await question.hover();
  await question.getByRole("button", { name: "Mark answered" }).click();
  await expect(page.getByRole("status").filter({ hasText: "Marked answered" })).toBeVisible();
  await expect(question.getByText("waiting for your answer")).toBeHidden();
  await page.getByRole("button", { name: "Undo", exact: true }).click();
  await expect(question.getByText("waiting for your answer")).toBeVisible();
});

test("a Mark answered that doesn't go through says why", async ({ page }) => {
  await page.goto("/");
  const question = message(page, "How did the first made-up worksheet go?");
  await page.route("**/api/commands", (route) => route.fulfill({ json: [{ id: "x", state: "dropped", why: "That couldn't go through", revision: 0 }] }));
  await question.hover();
  await question.getByRole("button", { name: "Mark answered" }).click();
  await expect(page.getByText("That couldn't go through")).toBeVisible();
});

test("one of his chosen shows its own replies, and a chip pressed answers it, with no call", async ({ page }) => {
  await page.goto("/");
  const question = message(page, "How did the second made-up worksheet go?");
  await question.hover();
  await question.getByRole("button", { name: "Reply" }).click();
  await expect(page.getByText("Replying to Fe")).toBeVisible();
  await page.getByRole("group", { name: "His replies" }).getByRole("button", { name: "easier" }).click();
  await expect(question.getByText("waiting for your answer")).toBeHidden();
  await expect(page.getByTestId("message").filter({ has: page.locator(".words", { hasText: /^easier$/ }) })).toHaveCount(1);
  await expect(page.getByText("Replying to Fe")).toBeHidden();
  await expect(page.getByRole("button", { name: "easier" })).toBeHidden();
});

test("a rating's kept, with the text he didn't send you'd rather have had, and comes off", async ({ page }) => {
  await page.goto("/");
  const his = message(page, "Busy, but it fits.");
  await his.hover();
  await his.getByRole("button", { name: "Thumbs up" }).click();
  const box = his.getByRole("form", { name: "Thumbs up" });
  await box.getByRole("button", { name: "Full, but fine." }).click();
  await box.getByLabel("What was good?").fill("Straight to it");
  await box.getByRole("button", { name: "Save" }).click();
  await expect(box).toBeHidden();
  await his.getByRole("button", { name: "Rated thumbs up: change" }).click();
  await expect(box.getByLabel("What was good?")).toHaveValue("Straight to it");
  await expect(box.getByRole("button", { name: "Full, but fine." })).toHaveAttribute("aria-pressed", "true");
  await box.getByRole("button", { name: "Remove" }).click();
  await expect(his.getByRole("button", { name: "Rated thumbs up: change" })).toBeHidden();
});

test("what he looked up is folded under his words, each page a link, and one a browser shouldn't follow isn't", async ({ page }) => {
  await page.goto("/");
  const his = message(page, "Busy, but it fits.");
  await his.getByRole("button", { name: /Show what he did/ }).click();
  await expect(his.getByText("Searched the web for “made-up words”")).toBeVisible();
  await expect(his.getByRole("link", { name: "A made-up page" })).toHaveAttribute("href", "https://example.com/made-up");
  await expect(his.getByText("Not a page to follow")).toBeVisible();
  await expect(his.getByRole("link", { name: "Not a page to follow" })).toHaveCount(0);
});

test("an answer that couldn't be read says so, and Try again asks again", async ({ page }) => {
  await page.goto("/");
  await say(page, "please be unreadable");
  const yours = message(page, "please be unreadable");
  await expect(yours.getByText("Claude's answer couldn't be read: Try again")).toBeVisible();
  await yours.getByRole("button", { name: "Try again" }).click();
  await expect(message(page, "Read you this time.")).toBeVisible();
  await expect(yours.getByRole("button", { name: "Try again" })).toBeHidden();
});

test("Take back takes that one back", async ({ page }) => {
  await page.goto("/");
  await say(page, "please always fail");
  const yours = message(page, "please always fail");
  await expect(yours.getByText("Claude's answer couldn't be read: Try again")).toBeVisible();
  await yours.getByRole("button", { name: "Take back" }).click();
  await expect(page.getByTestId("message").filter({ hasText: "please always fail" })).toHaveCount(0);
});

test("he's shown typing, and a long wait can be stopped", async ({ page }) => {
  test.setTimeout(45_000);
  await page.goto("/");
  await say(page, "please take a while");
  await expect(page.getByRole("status", { name: "Fe is typing" })).toBeVisible();
  await page.getByRole("button", { name: "Cancel", exact: true }).click({ timeout: 15_000 });
  await expect(page.getByRole("status", { name: "Fe is typing" })).toBeHidden();
  const yours = message(page, "please take a while");
  await expect(yours.getByRole("button", { name: "Take back" })).toBeVisible();
  await yours.getByRole("button", { name: "Take back" }).click();
  await expect(page.getByTestId("message").filter({ hasText: "please take a while" })).toHaveCount(0);
});

test("a card he made can be undone, made again, and changed from the form", async ({ page }) => {
  await page.goto("/");
  await say(page, "please add the worksheet");
  const his = message(page, "Added it.");
  await his.getByRole("button", { name: /Show what he did/ }).click();
  const card = his.getByRole("region", { name: "A worksheet to add" });
  await expect(card.getByText("Added")).toBeVisible();
  await card.getByRole("button", { name: "Undo" }).click();
  await expect(card.getByText("Undone")).toBeVisible();
  await card.getByRole("button", { name: "Change first" }).click();
  const form = page.getByRole("form", { name: "New task" });
  await form.getByLabel("What").fill("A worksheet, changed");
  await form.getByRole("button", { name: "Add", exact: true }).click();
  const changed = his.getByRole("region", { name: "A worksheet, changed" });
  await expect(changed.getByText("Added")).toBeVisible();
  await page.goto("/work");
  await expect(page.getByRole("button", { name: "A worksheet, changed", exact: true })).toBeVisible();
});

test("your words are shown as you wrote them, not read as Markdown as his are", async ({ page }) => {
  await page.goto("/");
  // Found by its stars: drawn as Markdown they'd be gone.
  await say(page, "my **own** words, 1. as typed");
  await expect(message(page, "my **own** words, 1. as typed").locator("strong")).toHaveCount(0);
});

test("your changes are beside the chat, and one can be taken back", async ({ page }) => {
  await page.goto("/");
  const changes = page.getByRole("complementary", { name: "Your changes" });
  await expect(changes.getByRole("heading", { name: "In use" })).toBeVisible();
  // Folded while there's one to check, as that's what wants you.
  await expect(changes.getByRole("heading", { name: "To check" })).toBeVisible();
  const inUse = changes.locator("details");
  await expect(inUse).not.toHaveAttribute("open");
  await inUse.locator("summary").click();
  const takeBack = changes.getByRole("button", { name: "Take back" });
  const before = await takeBack.count();
  expect(before).toBeGreaterThan(0);
  await takeBack.first().click();
  await expect(takeBack).toHaveCount(before - 1);
});

test("a task he shows you opens its sheet", async ({ page }) => {
  await page.goto("/");
  const his = message(page, "Here's the one to look at.");
  await his.getByRole("button", { name: "Open" }).click();
  await expect(page).toHaveURL(/\/work\?task=/);
  await expect(page.getByTestId("task-sheet").getByRole("heading", { name: "A task he shows you" })).toBeVisible();
  const first = page.url();
  const sheet = page.getByTestId("task-sheet");
  await sheet.getByRole("button", { name: "Close", exact: true }).click();
  await expect(page).toHaveURL(/\/work$/);
  const another = page.getByTestId("task").filter({ hasNotText: "A task he shows you" }).first().getByRole("button").first();
  const title = await another.innerText();
  await another.click();
  const second = page.url();
  expect(second).not.toBe(first);
  expect(new URL(second).searchParams.get("task")).toBeTruthy();
  await page.reload();
  await expect(sheet.getByRole("heading", { name: title, exact: true })).toBeVisible();
  await page.goBack();
  await expect(sheet).toHaveCount(0);
  await page.goBack();
  await expect(page).toHaveURL(first);
  await expect(sheet.getByRole("heading", { name: "A task he shows you" })).toBeVisible();
  await page.goForward();
  await expect(sheet).toHaveCount(0);
  await page.goForward();
  await expect(page).toHaveURL(second);
  await expect(sheet.getByRole("heading", { name: title, exact: true })).toBeVisible();
});

for (const scheme of ["light", "dark"] as const) {
  test(`attachment labels show keyboard focus in ${scheme} mode`, async ({ page }) => {
    await page.emulateMedia({ colorScheme: scheme });
    await page.goto("/");
    const text = page.getByRole("textbox", { name: /^Tell / });
    await text.fill("Draft");
    const photo = page.getByTestId("chat-photo-input");
    const file = page.getByTestId("chat-file-input");
    for (const [key, control] of [["Tab", photo], ["Tab", file], ["Tab", null], ["Shift+Tab", file], ["Shift+Tab", photo]] as const) {
      await page.keyboard.press(key);
      if (!control) continue;
      await expect(control).toBeFocused();
      await expect(control.locator("..")).toHaveCSS("outline-style", "solid");
    }
  });
}

test("the earlier chat response keeps a row warning and its line Undo", async ({ page }) => {
  const undo = { type: "UndoAct", messageId: "sample", index: 0 };
  await page.route("**/api/views/chat*", async (route) => {
    const response = await route.fetch();
    const view = await response.json();
    const row = view.rows.findLast((entry: { yours: boolean }) => !entry.yours);
    Object.assign(row, { folds: true, problem: true, wrong: "One change failed", lines: [{ line: "A change to undo", undone: false, undo, problem: false }] });
    await route.fulfill({ response, json: view });
  });
  await page.route("**/api/commands", async (route) => {
    const { id, action } = route.request().postDataJSON().commands[0];
    if (action.type !== "UndoAct") return route.fallback();
    await route.fulfill({ json: [{ id, state: "refused", why: "The task has changed" }] });
  });
  await page.goto("/");
  const row = page.getByTestId("message").filter({ hasText: "One change failed" });
  const fold = row.getByRole("button", { name: /One change failed/ });
  await expect(fold).toHaveClass(/problem/);
  await fold.click();
  const line = row.locator(".chat-did").filter({ hasText: "A change to undo" });
  await line.getByRole("button", { name: "Undo" }).click();
  await expect(row.getByText("The task has changed")).toBeVisible();
});

test("a focus session he offers starts at its card's Start, and not before", async ({ page }) => {
  await page.goto("/");
  const his = message(page, "Just the first ten minutes of it.");
  await expect(his).toContainText("A task he shows you");
  await his.getByRole("button", { name: "Start", exact: true }).click();
  await page.goto("/work?task=own:seed");
  const sheet = page.getByTestId("task-sheet");
  await sheet.getByRole("button", { name: /^Stop \(/ }).click();
  await expect(sheet.getByRole("button", { name: "Start", exact: true })).toBeVisible();
});

test("Help me start asks him in the chat", async ({ page }) => {
  await page.goto("/work?task=own:seed");
  await page.getByTestId("task-sheet").getByRole("button", { name: "Help me start" }).click();
  await expect(page).toHaveURL(/:\d+\/$/);
  await expect(page.getByTestId("message").filter({ hasText: "Help me start" }).first()).toBeVisible();
});

test("scrolling back reads the archive, and it's there to read but not to act on", async ({ page }) => {
  await page.goto("/");
  // Scrolling the button into view can itself load the archive and remove the button before a click.
  const list = page.getByTestId("chat-list");
  await expect.poll(() => list.evaluate((box) => box.scrollTop)).toBeGreaterThan(0);
  await list.evaluate((box) => { box.scrollTop = 0; });
  const old = message(page, "An old word of his");
  await expect(old).toBeVisible();
  await old.hover();
  await expect(old.getByRole("button", { name: "Mark answered" })).toHaveCount(0);
  await expect(page.getByRole("button", { name: "Earlier messages" })).toBeHidden();
});

test("a quote goes to what it quotes, in the archive too", async ({ page }) => {
  await page.goto("/");
  await expect(page.getByTestId("message").filter({ hasText: "An old question of his" }).first()).toBeVisible();
  await page.getByRole("button", { name: /An old question of his/ }).click();
  await expect(page.locator("#message-seed-old-asked")).toBeVisible();
  await expect(page.locator("#message-seed-old-asked")).toBeInViewport();
});

for (const when of ["before", "after"] as const) {
  test(`a send lost ${when} acceptance retries unchanged beside a new draft`, async ({ page }) => {
    const about = { taskId: "own:seed", taskTitle: "A task he shows you" };
    await page.goto("/?about=" + encodeURIComponent(JSON.stringify(about)));
    const commands: unknown[] = [];
    let release = (): void => undefined;
    const wait = new Promise<void>((resolve) => { release = resolve; });
    await page.route("**/api/commands", async (route) => {
      const command = route.request().postDataJSON().commands[0];
      if (command.action.type !== "SendMessage") return route.continue();
      commands.push(command);
      if (commands.length > 1) return route.continue();
      if (when === "after") await route.fetch();
      await wait;
      await route.abort();
    });
    const box = page.getByRole("textbox", { name: /^Tell / });
    const his = message(page, "Busy, but it fits.");
    await his.hover();
    await his.getByRole("button", { name: "Reply", exact: true }).click();
    await page.getByTestId("chat-photo-input").setInputFiles({ name: "sheet.png", mimeType: "image/png", buffer: PHOTO });
    await page.getByLabel("Delete after use").uncheck();
    const name = `retry-${when}.txt`;
    await page.getByTestId("chat-file-input").setInputFiles({ name, mimeType: "text/plain", buffer: Buffer.from("Some notes") });
    const words = `A message lost ${when}`.padEnd(2_000, ".");
    await box.fill(words);
    await page.getByRole("button", { name: "Send", exact: true }).click();
    await expect.poll(() => commands.length).toBe(1);
    const next = `New draft ${when} acceptance`;
    await box.fill(next);
    release();
    await expect(page.getByText("That didn't reach the server. Try again.")).toBeVisible();
    await expect(box).toHaveValue(next);
    const waiting = page.getByRole("region", { name: "Messages to retry" });
    await expect(waiting).toContainText(words);
    await expect(waiting).toContainText(name);
    await page.getByRole("navigation", { name: "Pages" }).getByRole("link", { name: "Work" }).click();
    await page.getByRole("navigation", { name: "Pages" }).getByRole("link", { name: "Chat" }).click();
    await expect(box).toHaveValue(next);
    await waiting.getByRole("button", { name: "Retry", exact: true }).click();
    await expect(waiting).toHaveCount(0);
    await expect(box).toHaveValue(next);
    expect(commands[0]).toMatchObject({ action: { text: words, about, replyTo: "seed-his", photos: [{ kept: true }], files: [{ name }] } });
    expect(commands[1]).toEqual(commands[0]);
    await box.press("Enter");
    await expect.poll(() => commands.length).toBe(3);
    expect(commands[2]).toMatchObject({ action: { text: next } });
    expect(commands[2]).not.toHaveProperty("action.files");
    expect(commands[2]).not.toHaveProperty("action.photos");
    expect(commands[2]).not.toHaveProperty("action.about");
    await expect(page.getByTestId("message").filter({ hasText: next })).toHaveCount(1);
    await expect(page.getByTestId("message").filter({ hasText: words })).toHaveCount(1);
  });
}

test("a photo upload interrupted by a reload needs the original picture to retry", async ({ page }) => {
  await page.route("**/api/chat-photos/*", (route) => route.request().method() === "POST" ? route.abort() : route.continue());
  await page.goto("/");
  const picked = { name: "sheet.png", mimeType: "image/png", buffer: PHOTO };
  await page.getByTestId("chat-photo-input").setInputFiles(picked);
  await page.getByRole("button", { name: "Send", exact: true }).click();
  const waiting = page.getByRole("region", { name: "Messages to retry" });
  await expect(waiting).toContainText("The photos didn't reach the server.");
  await page.unroute("**/api/chat-photos/*");
  await page.reload();
  const again = waiting.locator('input[type="file"]');
  await again.setInputFiles({ ...picked, buffer: OTHER });
  await expect(waiting.getByRole("status")).toContainText("Choose the same photos");
  const sent = page.waitForRequest((request) => request.url().endsWith("/api/commands") && request.postDataJSON().commands[0].action.type === "SendMessage");
  await again.setInputFiles(picked);
  expect((await sent).postDataJSON().commands[0].action.photos).toHaveLength(1);
  await expect(waiting).toHaveCount(0);
});

test("two failed messages remain separate, and logout discards both", async ({ page }) => {
  await page.route("**/api/commands", (route) => route.abort());
  await page.route("**/api/auth/logout", (route) => route.fulfill({ json: { signedIn: false } }));
  await page.goto("/");
  const box = page.getByRole("textbox", { name: /^Tell / });
  const waiting = page.getByRole("region", { name: "Messages to retry" });
  for (const words of ["First unsent", "Second unsent"]) {
    await box.fill(words);
    await box.press("Enter");
    await expect(waiting).toContainText(words);
  }
  await expect(waiting.getByRole("button", { name: "Retry" })).toHaveCount(2);
  await box.fill("A third draft");
  await page.getByRole("button", { name: "Sign out" }).click();
  await expect(page.getByRole("link", { name: "Sign in with GitHub" })).toBeVisible();
  expect(await page.evaluate(() => sessionStorage.length)).toBe(0);
});

test("leaving reads what the page showed, not what's been written since", async ({ page }) => {
  await page.goto("/");
  await expect(page.getByRole("textbox", { name: /^Tell / })).toBeVisible();
  await page.waitForTimeout(3_400);
  // The page hears no more of the chat, and a message comes meanwhile.
  await page.route("**/api/views/chat**", (route) => route.abort());
  const unread = async () => (await (await page.request.get("/api/views/notices")).json()).unread as number;
  const before = await unread();
  const sent = await page.request.post("/api/commands", {
    headers: { "X-Requested-With": "test" },
    data: { commands: [{ id: crypto.randomUUID(), at: Date.now(), action: { type: "SendMessage", text: "Not shown on that page", id: crypto.randomUUID() } }] },
  });
  expect(sent.ok()).toBeTruthy();
  await expect.poll(unread).toBeGreaterThan(before);
  await page.getByRole("navigation", { name: "Pages" }).getByRole("link", { name: "Work" }).click();
  await expect(page.getByRole("img", { name: "1 unread" })).toBeVisible();
  await page.unroute("**/api/views/chat**");
  await page.waitForTimeout(500);
  await page.getByRole("navigation", { name: "Pages" }).getByRole("link", { name: "Chat" }).click();
  await expect(page.getByText("New messages")).toBeVisible();
  await page.waitForTimeout(3_400);
  await page.getByRole("navigation", { name: "Pages" }).getByRole("link", { name: "Work" }).click();
  await expect(page.getByRole("img", { name: "Nothing unread" })).toBeVisible();
});

test("signing out takes both tabs' messages and drafts with it", async ({ browser, baseURL }) => {
  // A session of its own, as this one ends it.
  const context = await browser.newContext({ baseURL, storageState: { cookies: [], origins: [] } });
  expect((await context.request.post("/api/test/signin")).ok()).toBeTruthy();
  const page = await context.newPage();
  await page.goto("/");
  await page.getByRole("textbox", { name: /^Tell / }).fill("Not for whoever's next");
  const other = await context.newPage();
  await other.goto("/");
  await other.getByRole("textbox", { name: /^Tell / }).fill("In the other tab");
  await other.evaluate(() => {
    Object.defineProperty(document, "hidden", { value: true });
    document.dispatchEvent(new Event("visibilitychange"));
  });
  await page.getByRole("button", { name: "Sign out" }).click();
  for (const tab of [page, other]) {
    await expect(tab.getByRole("link", { name: "Sign in with GitHub" })).toBeVisible();
    expect(await tab.evaluate(() => sessionStorage.length)).toBe(0);
    await expect(tab.getByTestId("message")).toHaveCount(0);
  }
  await context.close();
});

test("a refused send clears private content and cannot put the old draft back", async ({ page }) => {
  await page.goto("/");
  await page.getByRole("textbox", { name: /^Tell / }).fill("A private draft");
  await page.route("**/api/commands", (route) => route.fulfill({ status: 401 }));
  await page.getByRole("button", { name: "Send", exact: true }).click();
  await expect(page.getByRole("link", { name: "Sign in with GitHub" })).toBeVisible();
  await expect(page.getByTestId("message")).toHaveCount(0);
  expect(await page.evaluate(() => sessionStorage.length)).toBe(0);
});

test("the returning tab checks an expired session even if its views still answer", async ({ page }) => {
  await page.goto("/");
  await page.getByRole("textbox", { name: /^Tell / }).fill("Left while away");
  await page.route("**/api/me", (route) => route.fulfill({ json: { signedIn: false } }));
  await page.evaluate(() => document.dispatchEvent(new Event("visibilitychange")));
  await expect(page.getByRole("link", { name: "Sign in with GitHub" })).toBeVisible();
  await expect(page.getByTestId("message")).toHaveCount(0);
  expect(await page.evaluate(() => sessionStorage.length)).toBe(0);
});

test("how the chat looks, to be seen", async ({ page }) => {
  // Run alone, with LOOK=<a folder>, as look.spec.ts is: this one can be pressed.
  const folder = process.env.LOOK;
  test.skip(!folder, "Only when asked: LOOK=<a folder>");
  for (const scheme of ["light", "dark"] as const) {
    await page.emulateMedia({ colorScheme: scheme });
    await page.goto("/");
    const his = message(page, "Busy, but it fits.");
    await his.getByRole("button", { name: /Show what he did/ }).click();
    await his.hover();
    await his.getByRole("button", { name: "Thumbs down" }).click();
    await page.getByRole("textbox", { name: /^Tell / }).fill("Half a thought");
    await page.screenshot({ path: `${folder}/chat-writing-${scheme}.png` });
  }
});

test("clearing the chat asks first, and takes all of it", async ({ page }) => {
  await page.goto("/");
  await page.getByRole("button", { name: "Clear the chat" }).click();
  const asking = page.getByRole("alertdialog", { name: "Clear the chat?" });
  await asking.getByRole("button", { name: "Cancel" }).click();
  await expect(page.getByTestId("message").first()).toBeVisible();
  await page.getByRole("button", { name: "Clear the chat" }).click();
  await asking.getByRole("button", { name: "Clear" }).click();
  await expect(page.getByTestId("message")).toHaveCount(0);
  await expect(page.getByText("Tell Fe about your work")).toBeVisible();
  await expect(page.getByRole("button", { name: "Earlier messages" })).toBeHidden();
  await expect(page.getByRole("button", { name: "Clear the chat" })).toBeHidden();
});
