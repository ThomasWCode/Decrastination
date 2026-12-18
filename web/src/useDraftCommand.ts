import { useRef, useState } from "react";
import { send } from "./api";
import type { Action } from "./types";

/** A lost reply might come after a successful save. Retry the same words with the same command ID. */
export function useDraftCommand(value: string, max: number | undefined) {
  const retry = useRef<{ key: string; id: string; at: number } | null>(null);
  const [saving, setSaving] = useState(false);
  const length = value.trim().length;
  const tooLong = max !== undefined && length > max;
  const limit = max === undefined ? null : tooLong ? `Use at most ${max} characters. You have ${length}.` : `${length} of ${max} characters`;
  const ready = length > 0 && !saving && !tooLong;
  const save = async (action: Action): Promise<string | null> => {
    const key = JSON.stringify(action);
    if (retry.current?.key !== key) retry.current = { key, id: crypto.randomUUID(), at: Date.now() };
    setSaving(true);
    try {
      const outcome = await send(action, retry.current);
      retry.current = null;
      return outcome.state === "applied" ? null : (outcome.why ?? "That couldn't be saved.");
    } catch {
      return "No reply from the server. Try again.";
    } finally {
      setSaving(false);
    }
  };
  return { save, ready, tooLong, limit };
}
