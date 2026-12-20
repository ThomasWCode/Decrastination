import { expect, test } from "@playwright/test";

for (const width of [320, 375, 768]) {
  test(`the bar fits with both warnings on every page at ${width} pixels`, async ({ page }) => {
    await page.setViewportSize({ width, height: 720 });
    await page.route("**/api/views/notices", (route) => route.fulfill({ json: {
      unread: 5, setup: true, storage: "Storage is almost full.", spend: "Claude has cost a made-up lot today.",
    } }));
    await page.goto("/");
    const bar = page.locator(".bar");
    const links = bar.getByRole("navigation", { name: "Pages" }).getByRole("link");
    await expect(links).toHaveCount(8);
    await expect(bar.getByRole("link", { name: /^(This week|Reviews)$/ })).toHaveCount(0);
    await expect(bar.locator(".storage-notice")).toHaveCount(2);
    await page.evaluate(() => document.fonts.ready);
    const controls = bar.locator("a, button");
    for (const control of await controls.all()) {
      await page.keyboard.press("Tab");
      await expect(control).toBeFocused();
      await expect(control).toBeInViewport({ ratio: 1 });
    }
    for (const link of await links.all()) {
      await link.click();
      await expect(link).toHaveAttribute("aria-current", "page");
      await expect(page.locator("main")).toBeVisible();
      await expect(bar.getByRole("button", { name: "Sign out" })).toBeInViewport({ ratio: 1 });
      expect(await page.evaluate(() => [document.documentElement.scrollWidth, document.documentElement.scrollHeight])).toEqual([width, 720]);
    }
  });
}
