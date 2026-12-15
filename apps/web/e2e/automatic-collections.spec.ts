import { expect, test } from "@playwright/test";

test("automatic collections open documents without pinning a search", async ({page}, testInfo) => {
  const username = process.env.KAIROS_E2E_USERNAME;
  const password = process.env.KAIROS_E2E_PASSWORD;
  test.skip(!username || !password, "Requires a demo archive");
  await page.goto("/");
  await page.getByLabel("Username").fill(username!);
  await page.getByLabel("Password").fill(password!);
  await page.getByRole("button", { name: "Sign in" }).click();
  await page.getByRole("heading", { name: /Everything in its place/ }).waitFor();
  const menu = page.getByRole("button", { name: "Toggle menu" });
  if (await menu.isVisible()) await menu.click();
  await page.getByRole("button", { name: "Overview", exact: true }).click();
  const region = page.getByRole("region", {name: "Automatic collections"});
  await expect(region.locator("button[aria-pressed]")).toHaveCount(6);
  const api = await (await page.request.get("/api/overview?collection=bills")).json();
  await expect(region.locator(".automatic-row")).toHaveCount(api.items.length);
  if (process.env.KAIROS_E2E_ENEL) {
    await expect(region).toContainText("225 kWh");
    await expect(region).toContainText("87.50");
    await page.screenshot({path:testInfo.outputPath("automatic.png"), animations:"disabled"});
    await region.getByRole("button",{name:/Deadlines/}).click();
    const bill = region.locator(".automatic-row").filter({hasText:"Enel Energia"});
    await expect(bill).toContainText("225 kWh");
    await bill.click();
    await expect(page.getByRole("dialog")).toContainText("Enel Energia");
  }
});
