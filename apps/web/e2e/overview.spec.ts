import { expect, test } from "@playwright/test";

const username = process.env.KAIROS_E2E_USERNAME;
const password = process.env.KAIROS_E2E_PASSWORD;

test("the overview shows archive totals, a monthly chart, and what needs attention", async ({ page }, testInfo) => {
  test.skip(!username || !password, "Set KAIROS_E2E_USERNAME and KAIROS_E2E_PASSWORD");
  await page.goto("/");
  await page.getByLabel("Username").fill(username!);
  await page.getByLabel("Password").fill(password!);
  await page.getByRole("button", { name: "Sign in" }).click();
  await expect(page.getByRole("heading", { name: /Everything in its place/ })).toBeVisible();
  const menu = page.getByRole("button", { name: "Toggle menu" });
  if (await menu.isVisible()) await menu.click();
  await page.getByRole("button", { name: "Overview", exact: true }).click();
  await expect(page.getByRole("heading", { name: "Overview." })).toBeVisible();
  const api = await (await page.request.get("/api/overview")).json();
  const total = await page.evaluate((value) => value.toLocaleString(), api.documents.total as number);
  await expect(page.locator(".overview-tile").first()).toContainText(total);
  await expect(page.getByRole("img", { name: /Documents added per month/ })).toBeVisible();
  await expect(page.getByRole("table", { name: "Documents added per month" })).toHaveCount(1);
  await expect(page.getByRole("heading", { name: "Document types" })).toBeVisible();
  const finder = page.getByRole("searchbox", { name: "Search the archive" });
  await expect(finder).toBeVisible();
  await expect(page.locator(".recent-document")).toHaveCount(api.recent.length);
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);
  await page.screenshot({ path: testInfo.outputPath("overview.png"), fullPage: true, animations: "disabled" });
  await finder.fill("is:untagged");
  await finder.press("Enter");
  await expect(page.getByRole("heading", { name: /Everything in its place/ })).toBeVisible();
  await expect(page.locator('input[value="is:untagged"]')).toBeVisible();
});

test("plain search distinguishes senders, titles and passing mentions", async ({ page }) => {
  test.skip(!username || !password || !process.env.KAIROS_E2E_SEARCH_FIXTURE, "Requires the synthetic Italian archive");
  await page.goto("/");
  await page.getByLabel("Username").fill(username!);
  await page.getByLabel("Password").fill(password!);
  await page.getByRole("button", { name: "Sign in" }).click();
  const search = page.getByRole("textbox", { name: /Search documents/ });
  for (const [q, title] of [["enel", "Bolletta luce"], ["mav", "Bollettino MAV"], ["enel 2025", "Bolletta luce"]]) {
    const reply = page.waitForResponse(r => new URL(r.url()).pathname === "/api/documents" && new URL(r.url()).searchParams.get("q") === q);
    await search.fill(q);
    await reply;
    await expect(page.locator(".document-title-text").first()).toHaveText(title);
    await expect(page.locator(".document-info").first().locator("mark").first()).toBeVisible();
  }
});
