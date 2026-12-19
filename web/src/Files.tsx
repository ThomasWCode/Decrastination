import { useCallback, useState, type ChangeEvent } from "react";
import { api, ApiError, putFile, sessionFetch } from "./api";
import { Asking } from "./AskFirst";
import { useLive } from "./live";
import type { FileRow } from "./types";

/** Compare a saved file with what came down a piece at a time, as a file can be 200 MB. */
async function sameContents(expected: Blob, saved: File): Promise<boolean> {
  if (saved.size !== expected.size) return false;
  const piece = 1024 * 1024;
  for (let start = 0; start < expected.size; start += piece) {
    const a = new Uint8Array(await expected.slice(start, start + piece).arrayBuffer());
    const b = new Uint8Array(await saved.slice(start, start + piece).arrayBuffer());
    if (a.length !== b.length) return false;
    for (let i = 0; i < a.length; i++) if (a[i] !== b[i]) return false;
  }
  return true;
}

/** Save [file] before deleting it (D-191). Only the owner can confirm a download handed to the browser. */
async function save(file: FileRow): Promise<"saved" | "confirm" | { why: string }> {
  // A save picker needs the click itself, before the first network wait.
  const browser = window as Window & { showSaveFilePicker?: (options: { suggestedName: string }) => Promise<FileSystemFileHandle> };
  let destination: FileSystemFileHandle | undefined;
  try {
    destination = await browser.showSaveFilePicker?.({ suggestedName: file.name });
  } catch (failed) {
    return { why: failed instanceof DOMException && failed.name === "AbortError" ? "Save cancelled. The file is kept." : "The file couldn't be saved, so it's kept." };
  }
  let blob: Blob;
  try {
    const answer = await sessionFetch(file.url, { redirect: "error" });
    if (!answer.ok) return { why: answer.status === 404 ? "It isn't in Files any more" : "It couldn't be downloaded, so it's kept" };
    blob = await answer.blob();
  } catch {
    return { why: "It couldn't be downloaded, so it's kept" };
  }
  if (blob.size !== file.bytes) return { why: "It didn't all come down, so it's kept" };
  if (destination) {
    let stream: FileSystemWritableFileStream | undefined;
    try {
      stream = await destination.createWritable();
      await stream.write(blob);
      await stream.close();
    } catch {
      await stream?.abort().catch(() => undefined);
      return { why: "The file couldn't be saved, so it's kept." };
    }
    if (await sameContents(blob, await destination.getFile())) return "saved";
    return { why: "The saved copy doesn't match, so the file is kept." };
  }
  const url = URL.createObjectURL(blob);
  const link = document.createElement("a");
  link.href = url;
  link.download = file.name;
  document.body.append(link);
  try {
    link.click();
  } finally {
    link.remove();
    setTimeout(() => URL.revokeObjectURL(url), 60_000);
  }
  return "confirm";
}

/** One file: what it is and where it's from, to download, deleted after where that's ticked, or deleted at once, asking first. */
function FileLine({ file, deleted }: { file: FileRow; deleted: (id: string) => Promise<boolean> }) {
  // Unticked each time the page is opened: a download deletes only where it's asked to.
  const [then, setThen] = useState(false);
  const [stage, setStage] = useState<"idle" | "saving" | "confirm" | "deleting" | "deleted">("idle");
  const [why, setWhy] = useState<string | null>(null);
  const remove = async () => {
    setStage("deleting");
    setStage((await deleted(file.id)) ? "deleted" : "idle");
  };
  const download = async () => {
    setStage("saving");
    setWhy(null);
    const result = await save(file).catch(() => ({ why: "The saved copy couldn't be checked, so the file is kept." }));
    if (result === "saved") return remove();
    if (result === "confirm") return setStage("confirm");
    setWhy(result.why);
    setStage("idle");
  };
  if (stage === "deleted") return null;
  return (
    <li data-testid="file">
      <span className="title">{file.name}</span>
      <span className="line">
        {file.size} · from {file.from}, {file.came} · {file.goes}
      </span>
      <div className="doing">
        <a
          className="button"
          href={stage === "idle" ? file.url : undefined}
          download
          aria-label={`Download ${file.name}`}
          onClick={(event) => {
            if (!then) return;
            event.preventDefault();
            if (stage === "idle") void download();
          }}
        >
          Download
        </a>
        <label className="then-delete">
          <input type="checkbox" checked={then} disabled={stage !== "idle"} onChange={(event) => setThen(event.target.checked)} /> Delete after downloading
        </label>
        {stage === "idle" ? <Asking label="Delete" title={`Delete ${file.name}?`} detail="It goes from the box at once. A message that sent it keeps its name, size, type and ID." yes="Delete" no="Keep it" go={remove} /> : null}
        {stage === "saving" ? <span className="going" role="status">Saving and checking the copy…</span> : null}
        {stage === "deleting" ? <span className="going" role="status">Deleting from Files…</span> : null}
        {stage === "confirm" ? (
          <div className="asking" role="alertdialog" aria-label={`Did you save ${file.name}?`}>
            <p className="title">Did you save {file.name}?</p>
            <p>Open the saved file and check it's complete before deleting it from Files.</p>
            <div className="buttons">
              <button className="quiet" onClick={() => setStage("idle")}>Keep it</button>
              <button className="button" onClick={remove}>I saved it. Delete from Files</button>
            </div>
          </div>
        ) : null}
        {why ? <span className="going" role="status">{why}</span> : null}
      </div>
    </li>
  );
}

/** Files (D-191): what's kept on the box from your PC, your emails and you, each to download or delete; and a file of yours put there. */
export function FilesPage() {
  // Asked again after a change here: a file put or deleted changes no store, so the revision doesn't move with it.
  const [asked, setAsked] = useState(0);
  const load = useCallback(() => api.files(), [asked]);
  const { value: view, failed } = useLive(load);
  const [busy, setBusy] = useState(false);
  const [said, setSaid] = useState<string[]>([]);
  const again = () => setAsked((times) => times + 1);
  const chosen = (event: ChangeEvent<HTMLInputElement>) => {
    const files = Array.from(event.target.files ?? []);
    // So the same file can be chosen again.
    event.target.value = "";
    if (files.length === 0) return;
    setBusy(true);
    setSaid([]);
    void (async () => {
      // One at a time, as each can be large: what wasn't kept is said, a line each.
      const notKept: string[] = [];
      for (const file of files) {
        const put = await putFile(file);
        if ("why" in put) notKept.push(`${file.name}: ${put.why}`);
      }
      return notKept;
    })().then((notKept) => {
      setBusy(false);
      setSaid(notKept);
      again();
    });
  };
  const deleted = async (id: string) => {
    setSaid([]);
    try {
      await api.deleteFile(id);
      return true;
    } catch (failure) {
      const gone = failure instanceof ApiError && failure.status === 404;
      setSaid([gone ? "That file was already gone." : "That couldn't be deleted. Try again."]);
      return gone;
    } finally {
      again();
    }
  };
  if (!view) return failed ? <p className="problem">Files couldn't be read. It tries again with the next change.</p> : null;
  return (
    <main className="files-page">
      <h1>Files</h1>
      <p>{view.about}</p>
      <p className="used">{view.used}</p>
      <label className="button">
        {busy ? "Uploading…" : "Upload files"}
        <input className="visually-hidden" type="file" multiple disabled={busy} onChange={chosen} data-testid="files-input" />
      </label>
      {said.map((line, index) => (
        <p key={index} className="problem" role="status">
          {line}
        </p>
      ))}
      {view.files.length > 0 ? (
        <ul className="files">
          {view.files.map((file) => (
            <FileLine key={file.id} file={file} deleted={deleted} />
          ))}
        </ul>
      ) : (
        <p className="used">Nothing is kept here now.</p>
      )}
    </main>
  );
}
