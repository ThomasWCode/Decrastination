import { join } from "node:path";
import { expect, test } from "@playwright/test";
import { checkVersions, newestShape, seedStores } from "./global-setup";

test("the day comes first, then the version as numbers", () => {
  expect(newestShape(["2026-12-13-7.10.1", "2026-12-13-7.9.0", "2026-12-13", "2026-12-12-8.0.0"])).toBe("2026-12-13-7.10.1");
  expect(newestShape(["2026-12-14", "2026-12-13-7.10.1"])).toBe("2026-12-14");
  expect(() => newestShape(["2026-12-14", "2026-12-20-7.11.0-rc"])).toThrow(/7.11.0-rc/);
});

test("the 7.10.1 seed carries Needs v3 and archive v20 before migration", () => {
  const root = join("..", "fixtures", "stores");
  const stores = seedStores(join(root, "2026-12-13-7.10.1"));
  const versions = { "needs.json": 3, "chat-archive.json": 20 };
  const pair = stores.filter(({ name }) => name === "needs.json" || name.startsWith("chat-archive-"));
  expect(pair.map(({ version }) => version)).toEqual([3, 20]);
  checkVersions(pair, versions);
  // Needs v2 is a migration case for StoresDecodeTest, never a normal browser seed.
  const old = seedStores(join(root, "2026-12-13-7.9.0")).filter(({ name }) => name === "needs.json");
  expect(() => checkVersions(old, versions)).toThrow(/needs.json: sent 2, server expects 3/);
});
