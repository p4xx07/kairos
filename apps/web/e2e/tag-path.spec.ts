import { expect, test, type Page } from "@playwright/test";

const username = process.env.RIPIANO_E2E_USERNAME;
const password = process.env.RIPIANO_E2E_PASSWORD;

async function navigate(page: Page, name: string) {
  const menu = page.getByRole("button", { name: "Toggle menu" });
  if (await menu.isVisible()) await menu.click();
  await page.getByRole("button", { name, exact: true }).click();
}

test("nested tags can be created from one path without duplicating groups", async ({ page }, testInfo) => {
  test.skip(!username || !password, "Set RIPIANO_E2E_USERNAME and RIPIANO_E2E_PASSWORD");
  await page.goto("/");
  await page.getByLabel("Username").fill(username!);
  await page.getByLabel("Password").fill(password!);
  await page.getByRole("button", { name: "Sign in" }).click();
  await expect(page.getByRole("heading", { name: /Everything in its place/ })).toBeVisible();
  await navigate(page, "Tags & filing");

  const stamp = `${Date.now()} ${testInfo.project.name}`;
  const root = `Home ${stamp}`;
  const group = `Utilities ${stamp}`;
  const form = page.locator(".tag-create-card");
  const name = form.getByPlaceholder("e.g. Bills");
  await expect(form.getByRole("combobox", { name: "Parent tag" })).toBeHidden();
  const firstPath = `${root} / ${group} / Bills ${stamp}`;
  await name.fill(firstPath);
  await form.getByRole("button", { name: "Create tag" }).click();
  await expect(page.getByRole("status").filter({ hasText: `Tag ready: ${firstPath}` })).toBeVisible();
  await expect(page.locator(".tag-path").getByText(firstPath, { exact: true })).toBeVisible();

  const secondPath = `${root} / ${group} / Water ${stamp}`;
  await name.fill(secondPath);
  await form.getByRole("button", { name: "Create tag" }).click();
  await expect(page.getByRole("status").filter({ hasText: `Tag ready: ${secondPath}` })).toBeVisible();
  await expect(page.locator(".tag-path").getByText(secondPath, { exact: true })).toBeVisible();
  await expect(page.locator(".tag-card").filter({ has: page.getByRole("heading", { name: group, exact: true }) })).toHaveCount(1);
  await form.getByText("More tag options", { exact: true }).click();
  await expect(form.getByRole("combobox", { name: "Parent tag" })).toBeVisible();
  const picked = `From picker ${stamp}`;
  await form.getByRole("combobox", { name: "Parent tag" }).selectOption({ label: `${root} / ${group}` });
  await name.fill(picked);
  await form.getByRole("button", { name: "Create tag" }).click();
  await expect(page.locator(".tag-path").getByText(`${root} / ${group} / ${picked}`, { exact: true })).toBeVisible();
  await form.getByText("More tag options", { exact: true }).click();
  await page.screenshot({ path: testInfo.outputPath("tag-path.png"), animations: "disabled" });
});
