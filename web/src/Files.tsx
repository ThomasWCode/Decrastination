import { useCallback, useState, type ChangeEvent } from "react";
import { api, ApiError, putFile } from "./api";
import { Asking } from "./AskFirst";
import { useLive } from "./live";
import type { FileRow } from "./types";

/** How long after a download that deletes its file the list is read again: the server lets it go once it's all been sent. */
const AFTER_DOWNLOAD_MS = 3_000;

/** One file: what it is and where it's from, to download, deleted after where that's ticked, or deleted at once, asking first. */
function FileLine({ file, deleted, downloaded }: { file: FileRow; deleted: (id: string) => void; downloaded: () => void }) {
  // Unticked each time the page is opened: a download deletes only where it's asked to.
  const [then, setThen] = useState(false);
  const [going, setGoing] = useState(false);
  return (
    <li data-testid="file">
      <span className="title">{file.name}</span>
      <span className="line">
        {file.size} · from {file.from}, {file.came} · {file.goes}
      </span>
      <div className="doing">
        <a
          className="button"
          href={then ? `${file.url}?then=delete` : file.url}
          download
          aria-label={`Download ${file.name}`}
          onClick={() => {
            if (!then) return;
            setGoing(true);
            downloaded();
          }}
        >
          Download
        </a>
        <label className="then-delete">
          <input type="checkbox" checked={then} onChange={(event) => setThen(event.target.checked)} /> Delete after downloading
        </label>
        <Asking label="Delete" title={`Delete ${file.name}?`} detail="It goes from the box at once. A message that sent it keeps only its name." yes="Delete" no="Keep it" go={() => deleted(file.id)} />
        {going ? <span className="going">It goes once it's all downloaded.</span> : null}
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
            <FileLine key={file.id} file={file} deleted={deleted} downloaded={() => setTimeout(again, AFTER_DOWNLOAD_MS)} />
          ))}
        </ul>
      ) : (
        <p className="used">Nothing is kept here now.</p>
      )}
    </main>
  );
}
