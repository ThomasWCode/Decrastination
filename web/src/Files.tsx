import { useCallback, useState, type ChangeEvent } from "react";
import { api, ApiError, putFile } from "./api";
import { Asking } from "./AskFirst";
import { useLive } from "./live";
import type { FileRow } from "./types";

/**
 * [file] downloaded and then deleted from Files (D-191): fetched whole here first, so it's deleted only once its copy is whole, then
 * handed to the browser to save. Why not, where it wasn't; null where it went.
 */
async function downloadThenDelete(file: FileRow): Promise<string | null> {
  let blob: Blob;
  try {
    const answer = await fetch(file.url, { credentials: "same-origin" });
    if (!answer.ok) return answer.status === 404 ? "It isn't in Files any more" : "It couldn't be downloaded, so it's kept";
    blob = await answer.blob();
  } catch {
    return "It couldn't be downloaded, so it's kept";
  }
  if (blob.size !== file.bytes) return "It didn't all come down, so it's kept";
  const url = URL.createObjectURL(blob);
  const link = document.createElement("a");
  link.href = url;
  link.download = file.name;
  document.body.append(link);
  link.click();
  link.remove();
  setTimeout(() => URL.revokeObjectURL(url), 60_000);
  try {
    await api.deleteFile(file.id);
    return null;
  } catch (failed) {
    return failed instanceof ApiError && failed.status === 404 ? null : "It downloaded, but it couldn't be deleted from Files";
  }
}

/** One file: what it is and where it's from, to download, deleted after where that's ticked, or deleted at once, asking first. */
function FileLine({ file, deleted, downloaded }: { file: FileRow; deleted: (id: string) => void; downloaded: () => void }) {
  // Unticked each time the page is opened: a download deletes only where it's asked to.
  const [then, setThen] = useState(false);
  const [going, setGoing] = useState(false);
  const [why, setWhy] = useState<string | null>(null);
  return (
    <li data-testid="file">
      <span className="title">{file.name}</span>
      <span className="line">
        {file.size} · from {file.from}, {file.came} · {file.goes}
      </span>
      <div className="doing">
        <a
          className="button"
          href={file.url}
          download
          aria-label={`Download ${file.name}`}
          onClick={(event) => {
            if (!then) return;
            event.preventDefault();
            if (going) return;
            setGoing(true);
            setWhy(null);
            void downloadThenDelete(file).then((problem) => {
              setGoing(false);
              setWhy(problem);
              downloaded();
            });
          }}
        >
          Download
        </a>
        <label className="then-delete">
          <input type="checkbox" checked={then} onChange={(event) => setThen(event.target.checked)} /> Delete after downloading
        </label>
        <Asking label="Delete" title={`Delete ${file.name}?`} detail="It goes from the box at once. A message that sent it keeps only its name." yes="Delete" no="Keep it" go={() => deleted(file.id)} />
        {going ? <span className="going">Downloading, then deleting it from Files…</span> : null}
        {why ? <span className="going">{why}</span> : null}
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
  const deleted = (id: string) => {
    setSaid([]);
    api
      .deleteFile(id)
      .catch((failure) => setSaid([failure instanceof ApiError && failure.status === 404 ? "That file was already gone." : "That couldn't be deleted. Try again."]))
      .finally(again);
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
            <FileLine key={file.id} file={file} deleted={deleted} downloaded={again} />
          ))}
        </ul>
      ) : (
        <p className="used">Nothing is kept here now.</p>
      )}
    </main>
  );
}
