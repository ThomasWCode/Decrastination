import { cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { afterEach, expect, it, vi } from "vitest";
import { PhonePage } from "./Phone";

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

it("revoking a worker leaves the exact run waiting for a separate check and a stale confirmation won't release a retry", async () => {
  const device = { id: "old", name: "Desktop", kind: "worker" };
  let stop = { job: "job-1", worker: device.id, name: device.name, since: 1000, retry: true };
  let revoked = false;
  let complete = false;
  const checks: unknown[] = [];
  vi.stubGlobal("EventSource", class {
    addEventListener = vi.fn();
    close = vi.fn();
  });
  vi.stubGlobal("fetch", async (path: string, init: RequestInit) => {
    if (path === "/api/devices") return Response.json(revoked ? [] : [device]);
    if (path === "/api/devices/stops") return Response.json(revoked && !complete ? [stop] : []);
    if (path === "/api/devices/old" && init.method === "DELETE") revoked = true;
    else if (path === "/api/devices/stops/job-1" && init.method === "POST" && new Headers(init.headers).has("X-Requested-With")) {
      checks.push(JSON.parse(String(init.body)));
      if (checks.length === 1) {
        stop = { ...stop, worker: "new", since: 2000 };
        return new Response(null, { status: 409 });
      }
      complete = true;
    } else throw new Error("Unexpected request");
    return new Response(null, { status: 204 });
  });
  render(<PhonePage />);
  fireEvent.click(await screen.findByRole("button", { name: "Revoke" }));
  fireEvent.click(within(screen.getByRole("alertdialog")).getByRole("button", { name: "Revoke" }));
  const open = () => fireEvent.click(screen.getByRole("button", { name: "Confirm stop" }));
  const confirm = () => fireEvent.click(screen.getByRole("button", { name: "I verified all processes stopped and checked their effects" }));
  await screen.findByText("job-1");
  open();
  expect(screen.getByRole("alertdialog").textContent).toContain("This job can run again");
  fireEvent.click(screen.getByRole("button", { name: "Cancel" }));
  expect(checks).toEqual([]);
  open();
  confirm();
  await screen.findByText(/stop couldn't be confirmed/);
  await waitFor(() => expect(screen.getByText("job-1").parentElement?.textContent).toContain(new Date(2000).toLocaleString()));
  expect(checks).toEqual([{ worker: "old", since: 1000, stoppedAndChecked: true }]);
  open();
  confirm();
  await screen.findByText(/Stop confirmed/);
  expect(checks[1]).toEqual({ worker: "new", since: 2000, stoppedAndChecked: true });
  await waitFor(() => expect(screen.queryByText("job-1")).toBeNull());
});
