import { useCallback, useEffect, useState } from "react";
import { api } from "./api";
import { Asking } from "./AskFirst";
import { ago, useLive } from "./live";
import type { PairingCode, RevokedStop } from "./types";

/**
 * Pairing a phone or the PC's worker: a code to type in, good for five minutes; and what's paired, each able to be revoked.
 * Only the newest code works, whichever it's for, so showing one takes the other off the page.
 */
export function PhonePage() {
  const [revoked, setRevoked] = useState<string[]>([]);
  const [refresh, setRefresh] = useState(0);
  const load = useCallback(async () => {
    const [devices, stops] = await Promise.all([api.devices(), api.revokedStops().catch(() => null)]);
    return { devices, stops };
  }, [revoked, refresh]);
  const { value, failed } = useLive(load);
  const devices = value?.devices.filter((device) => !revoked.includes(device.id));
  const [checking, setChecking] = useState<string | null>(null);
  const [stopMessage, setStopMessage] = useState("");
  const [code, setCode] = useState<(PairingCode & { kind: "phone" | "worker" }) | null>(null);
  const [pairing, setPairing] = useState(false);
  const [problem, setProblem] = useState<string | null>(null);
  useEffect(() => {
    if (!code) return;
    const expire = () => setCode((shown) => shown === code ? null : shown);
    const check = () => {
      if (Date.now() >= code.expiresAt) expire();
    };
    const timer = setTimeout(expire, Math.max(0, code.expiresAt - Date.now()));
    document.addEventListener("visibilitychange", check);
    window.addEventListener("pageshow", check);
    return () => {
      clearTimeout(timer);
      document.removeEventListener("visibilitychange", check);
      window.removeEventListener("pageshow", check);
    };
  }, [code]);
  const pair = (kind: "phone" | "worker") => {
    setPairing(true);
    setCode(null);
    setProblem(null);
    api
      .pair(kind)
      .then((made) => {
        if (made.expiresAt > Date.now()) setCode({ ...made, kind });
        else setProblem("That code has expired. Ask for another.");
      })
      .catch(() => setProblem("A code couldn't be made. Sign in again if this goes on."))
      .finally(() => setPairing(false));
  };
  const revoke = (id: string) => {
    setProblem(null);
    api
      .revoke(id)
      .then(() => setRevoked((was) => [...was, id]))
      .catch(() => setProblem("That couldn't be revoked. Try again."));
  };
  const confirm = (stop: RevokedStop) => {
    setChecking(stop.job);
    setStopMessage("");
    api
      .confirmStop(stop)
      .then(() => setStopMessage(stop.retry ? "Stop confirmed. The job can run again." : "Stop confirmed. This PC task won't run again."))
      .catch(() => setStopMessage("The stop couldn't be confirmed. Check the current job and its effects before trying again."))
      .finally(() => {
        setChecking(null);
        setRefresh((n) => n + 1);
      });
  };
  return (
    <main className="phone-page">
      <h1>Phone</h1>
      <section>
        <h2>Pair a phone</h2>
        <p>On the phone, open Settings, then The website, tap Pair and type this code. It works once, for five minutes.</p>
        {code?.kind === "phone" ? (
          <p className="code" data-testid="pairing-code">
            {code.code}
          </p>
        ) : null}
        <button className="button" disabled={pairing} onClick={() => pair("phone")}>
          {code?.kind === "phone" ? "Show another code" : "Show a code"}
        </button>
        {problem ? <p className="problem">{problem}</p> : null}
      </section>
      <section>
        <h2>Pair the PC</h2>
        <p>
          The worker runs heavy jobs while the PC is on. If it's already running, stop it after its current job. Run <code>python worker/worker.py pair</code> on the PC and type the code when asked. It works once, for five minutes.
        </p>
        <p>
          To read, search and draft replies in school mail, add <code>--chrome-device ID</code> to the command. Replace ID with this PC's Claude in Chrome browser ID. Keep Chrome open and signed in to Outlook.
        </p>
        <p>
          Without that option a new worker has no browser. Pairing again keeps the previous choice. Check it with <code>python worker/worker.py status</code>. To remove it, pair with <code>--clear-chrome-device</code> instead. Restart the worker after pairing.
        </p>
        {code?.kind === "worker" ? (
          <p className="code" data-testid="pc-pairing-code">
            {code.code}
          </p>
        ) : null}
        <button className="button" disabled={pairing} onClick={() => pair("worker")}>
          {code?.kind === "worker" ? "Show another PC code" : "Show a PC code"}
        </button>
      </section>
      <section>
        <h2>Paired</h2>
        {failed ? <p className="problem">The list couldn't be read.</p> : null}
        <ul className="devices">
          {devices?.map((device) => (
            <li key={device.id}>
              <span className="title">
                {device.name}
                {device.kind === "worker" ? " (the PC's worker)" : ""}
              </span>
              <span className="line">{device.lastSeenAt ? `Last heard from ${ago(device.lastSeenAt)}` : "Not heard from yet"}</span>
              <Asking
                label="Revoke"
                title={`Revoke ${device.name}?`}
                detail={device.kind === "worker" ? "It loses access at once. Any running processes on the PC may continue. Check the PC before confirming a pending stop." : "It stops reaching the server at once, and has to be paired again."}
                yes="Revoke"
                no="Keep it"
                go={() => revoke(device.id)}
              />
            </li>
          ))}
        </ul>
        {devices?.length === 0 ? <p>Nothing is paired yet.</p> : null}
      </section>
      {value?.stops === null ? <p className="problem">Pending stops couldn't be checked.</p> : null}
      {value?.stops?.map((stop) => (
        <section className="revoked-stop" key={`${stop.worker}:${stop.job}:${stop.since}`}>
          <h2>Check the stop on {stop.name}</h2>
          <p>Job <code>{stop.job}</code> started {new Date(stop.since).toLocaleString()}.</p>
          <p>This worker was revoked and can no longer confirm a stop. On the PC, verify that the job and all its child processes have ended. Check what they changed.</p>
          {checking ? (
            checking === stop.job ? <p role="status">Confirming…</p> : null
          ) : (
            <Asking
              label="Confirm stop"
              title={`Have you checked job ${stop.job} on ${stop.name}?`}
              detail={stop.retry ? "This job can run again after confirmation." : "This PC task won't run again. Any changes it made will remain."}
              yes="I verified all processes stopped and checked their effects"
              no="Cancel"
              go={() => confirm(stop)}
            />
          )}
        </section>
      ))}
      {stopMessage ? <p role="status">{stopMessage}</p> : null}
    </main>
  );
}
