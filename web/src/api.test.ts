import { afterEach, describe, expect, it, vi } from "vitest";
import { FILE_TOO_BIG, MAX_FILE_BYTES, putFile } from "./api";

afterEach(() => {
  vi.unstubAllGlobals();
});

/** A made-up file, of [size] bytes as it says, without holding them. */
const fileOf = (size: number, type = "application/pdf") => {
  const file = new File(["made-up"], "made-up notes #1.pdf", { type });
  Object.defineProperty(file, "size", { value: size });
  return file;
};

describe("a file put in Files", () => {
  it("goes as it is, under its name and type, with the header a cross-site form can't send, and comes back as Files names it", async () => {
    const kept = { id: "0123456789abcdef0123", name: "made-up notes #1.pdf", size: 7, type: "application/pdf" };
    const fetching = vi.fn().mockResolvedValue(new Response(JSON.stringify(kept), { status: 200 }));
    vi.stubGlobal("fetch", fetching);
    expect(await putFile(fileOf(7))).toEqual(kept);
    const [url, init] = fetching.mock.calls[0] as [string, RequestInit];
    expect(url).toBe("/api/files?name=made-up%20notes%20%231.pdf");
    expect(init.method).toBe("POST");
    expect(init.headers).toMatchObject({ "X-Requested-With": "decrastination", "Content-Type": "application/pdf" });
  });

  it("of no type the browser knows goes as bytes alone", async () => {
    const fetching = vi.fn().mockResolvedValue(new Response("{}", { status: 200 }));
    vi.stubGlobal("fetch", fetching);
    await putFile(fileOf(7, ""));
    expect((fetching.mock.calls[0] as [string, RequestInit])[1].headers).toMatchObject({ "Content-Type": "application/octet-stream" });
  });

  it("past 200 MB isn't sent at all, and says so", async () => {
    const fetching = vi.fn();
    vi.stubGlobal("fetch", fetching);
    expect(await putFile(fileOf(MAX_FILE_BYTES + 1))).toEqual({ why: FILE_TOO_BIG });
    expect(fetching).not.toHaveBeenCalled();
  });

  it("refused says why, in the server's words where it gave some", async () => {
    vi.stubGlobal("fetch", vi.fn().mockResolvedValue(new Response(JSON.stringify({ error: "made up" }), { status: 413 })));
    expect(await putFile(fileOf(7))).toEqual({ why: FILE_TOO_BIG });
    vi.stubGlobal("fetch", vi.fn().mockResolvedValue(new Response(JSON.stringify({ error: "It's shorter than it said" }), { status: 400 })));
    expect(await putFile(fileOf(7))).toEqual({ why: "It's shorter than it said" });
    vi.stubGlobal("fetch", vi.fn().mockRejectedValue(new TypeError("made up")));
    expect(await putFile(fileOf(7))).toEqual({ why: "That didn't reach the server. Try again." });
  });
});
