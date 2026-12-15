import { expect, test, type Page } from "@playwright/test";
import { createPlatformApiContext } from "./helpers/platform";

const ADMIN_URL = (process.env.THI360_ADMIN_URL ?? "http://localhost:3001").replace(/\/+$/, "");
const WEB_URL = (process.env.THI360_WEB_URL ?? "http://localhost:3000").replace(/\/+$/, "");
const PLATFORM_PASSWORD = process.env.THI360_DEV_PLATFORM_PASSWORD ?? "platform-dev-only";
const STUDENT_PASSWORD = process.env.THI360_DEV_PASSWORD ?? "Thi360@dev";

const NH_CODE_RE = /\bNH-[0-9A-F]{6}\b/i;

async function loginAdminAsPlatform(page: Page) {
  const loginRes = await page.request.post(`${ADMIN_URL}/api/v1/auth/login`, {
    headers: { origin: ADMIN_URL },
    data: { identifier: "platform", password: PLATFORM_PASSWORD },
  });
  expect(loginRes.status()).toBe(200);
}

async function assertNoGroupLeak(page: Page, groupIds: string[], contextLabel: string) {
  const bodyText = await page.locator("body").innerText();
  expect(bodyText, `${contextLabel} must not show NH- queue codes`).not.toMatch(NH_CODE_RE);
  for (const id of groupIds) {
    expect(bodyText, `${contextLabel} must not show support group UUID ${id}`).not.toContain(id);
  }
}

test("AC-4 & AC-6: team names replace NH-/UUID across support, incidents, groups, reports, history, audit and transfer search works in vi/en", async ({
  browser,
}) => {
  const { api, xsrf } = await createPlatformApiContext();
  const suffix = Date.now().toString(36).slice(-4);
  const payNameVi = `Hỗ trợ thanh toán ${suffix}`;
  const payNameEn = `Payment support ${suffix}`;
  const techNameVi = `Hỗ trợ kỹ thuật ${suffix}`;
  const techNameEn = `Technical support ${suffix}`;

  try {
    // 1. Ensure two extra active support groups exist alongside the intake team
    const createPay = await api.post("/api/v1/admin/support/groups", {
      headers: { "X-XSRF-TOKEN": xsrf },
      data: { nameVi: payNameVi, nameEn: payNameEn },
    });
    expect(createPay.status()).toBe(201);
    const payGroup = (await createPay.json()) as { id: string; nameVi: string; nameEn: string };

    const createTech = await api.post("/api/v1/admin/support/groups", {
      headers: { "X-XSRF-TOKEN": xsrf },
      data: { nameVi: techNameVi, nameEn: techNameEn },
    });
    expect(createTech.status()).toBe(201);
    const techGroup = (await createTech.json()) as { id: string; nameVi: string; nameEn: string };
    expect(techGroup.id).toBeTruthy();

    const listGroups = await api.get("/api/v1/admin/support/groups");
    expect(listGroups.status()).toBe(200);
    const allGroups = (await listGroups.json()) as Array<{ id: string; intake: boolean }>;
    const groupIds = allGroups.map((g) => g.id);
    expect(groupIds.length).toBeGreaterThanOrEqual(2);

    // 2. Create a student ticket in the intake group via learner API (with fallback to dev student01)
    const studentContext = await browser.newContext({ baseURL: WEB_URL });
    let ticketId = "";
    try {
      const studentLogin = await studentContext.request.post(`${WEB_URL}/api/v1/auth/login`, {
        headers: { origin: WEB_URL },
        data: { identifier: "student01", password: STUDENT_PASSWORD },
      });
      expect(studentLogin.status()).toBe(200);
      const studentState = await studentContext.storageState();
      const studentXsrf =
        studentState.cookies.find((c) => c.name === "thi360_xsrf")?.value ?? "";
      const ticketRes = await studentContext.request.post(`${WEB_URL}/api/v1/me/support/tickets`, {
        headers: { origin: WEB_URL, "X-XSRF-TOKEN": studentXsrf },
        data: {
          requestKey: `e2e-o5-${suffix}`,
          category: "ORDER",
          channel: "WEB",
          text: `Yêu cầu kiểm tra tên nhóm hỗ trợ ${suffix}`,
        },
      });
      expect([200, 201]).toContain(ticketRes.status());
      const createdTicket = (await ticketRes.json()) as { ticketId?: string; id?: string };
      ticketId = createdTicket.ticketId ?? createdTicket.id ?? "";
    } finally {
      await studentContext.close();
    }
    expect(ticketId).toBeTruthy();

    // 3. Create an incident in Payment support group
    const createIncident = await api.post("/api/v1/admin/support/incidents", {
      headers: { "X-XSRF-TOKEN": xsrf },
      data: {
        queueId: payGroup.id,
        title: `Sự cố thanh toán E2E ${suffix}`,
      },
    });
    expect(createIncident.status()).toBe(201);

    // 4. Find ops.admin user to verify profile OpsScope + History + Audit
    const usersRes = await api.get("/api/v1/admin/users?search=ops.admin&size=10");
    expect(usersRes.status()).toBe(200);
    const usersPage = (await usersRes.json()) as { items?: Array<{ id: string; username: string }> };
    const targetUser = (usersPage.items ?? []).find((u) => u.username === "ops.admin");
    expect(targetUser?.id).toBeTruthy();
    const targetUserId = targetUser!.id;

    // Grant & revoke ops scope via API to ensure History + Audit have real entries
    const grantRes = await api.post(`/api/v1/admin/users/${targetUserId}/ops-scope/grants`, {
      headers: { "X-XSRF-TOKEN": xsrf },
      data: {
        kind: "QUEUE",
        groupId: payGroup.id,
        reason: `Nhận ca thanh toán E2E ${suffix}`,
      },
    });
    expect(grantRes.status()).toBe(200);

    const context = await browser.newContext({
      baseURL: ADMIN_URL,
      viewport: { width: 1280, height: 800 },
    });
    const page = await context.newPage();
    try {
      await loginAdminAsPlatform(page);

      // A. /support queue list
      await page.goto("/support");
      await expect(page.locator(`#ticket-${ticketId}`)).toBeVisible();
      await assertNoGroupLeak(page, groupIds, "/support");

      // B. /support/<ticketId> + transfer search typing "thanh" -> only payNameVi
      await page.goto(`/support/${ticketId}`);
      await expect(page.getByText("Tiếp nhận chung")).toBeVisible();
      await assertNoGroupLeak(page, groupIds, "/support/[id] before transfer");

      await page.getByRole("button", { name: "Thêm", exact: true }).click();
      await page.getByRole("menuitem", { name: "Chuyển nhóm", exact: true }).click();
      const transferDialog = page.getByRole("dialog");
      await transferDialog.getByRole("combobox", { name: "Chọn nhóm tiếp nhận" }).click();
      const filterInput = page.getByRole("combobox", { name: "Lọc danh sách" });
      await filterInput.fill(`thanh toán ${suffix}`);

      const matchingOptions = page.getByRole("option");
      await expect(matchingOptions).toHaveCount(1);
      await expect(matchingOptions.first()).toHaveText(payNameVi);
      await matchingOptions.first().click();

      await transferDialog.getByLabel("Lý do").fill(`Chuyển nhóm E2E ${suffix}`);
      const transferDone = page.waitForResponse(
        (res) =>
          res.url().includes(`/api/v1/admin/support/tickets/${ticketId}/transfers`) &&
          res.request().method() === "POST",
      );
      await transferDialog.getByRole("button", { name: "Xác nhận" }).click();
      expect((await transferDone).status()).toBe(200);

      await expect(page.getByText(payNameVi).first()).toBeVisible();
      await assertNoGroupLeak(page, groupIds, "/support/[id] after transfer (vi)");

      // Switch locale to English via cookie and verify English team name
      await context.addCookies([{ name: "NEXT_LOCALE", value: "en", url: ADMIN_URL }]);
      await page.reload();
      await expect(page.getByText(payNameEn).first()).toBeVisible();
      await assertNoGroupLeak(page, groupIds, "/support/[id] after transfer (en)");

      // Switch back to Vietnamese
      await context.addCookies([{ name: "NEXT_LOCALE", value: "vi", url: ADMIN_URL }]);

      // C. /support/incidents + searchable queue selector in create incident dialog
      await page.goto("/support/incidents");
      await expect(page.getByText(payNameVi).first()).toBeVisible();
      await assertNoGroupLeak(page, groupIds, "/support/incidents");

      await page.getByRole("button", { name: "Tạo sự cố" }).click();
      const incDialog = page.getByRole("dialog");
      await incDialog.getByRole("combobox", { name: /Nhóm hỗ trợ/ }).click();
      const incFilter = page.getByRole("combobox", { name: "Lọc danh sách" });
      await incFilter.fill(`thanh toán ${suffix}`);
      await expect(page.getByRole("option")).toHaveCount(1);
      await expect(page.getByRole("option").first()).toHaveText(payNameVi);
      await page.keyboard.press("Escape");
      await page.keyboard.press("Escape");

      // D. /support/groups
      await page.goto("/support/groups");
      await expect(page.getByText(payNameVi).first()).toBeVisible();
      await assertNoGroupLeak(page, groupIds, "/support/groups");

      // E. /reports (Support metric group filter shows team names, no NH-/UUID)
      await page.goto("/reports?group=SUPPORT");
      await expect(page.getByRole("heading", { level: 1 })).toBeVisible();
      await assertNoGroupLeak(page, groupIds, "/reports");

      // F. /users/<id> Roles & permissions (OpsScopeSection) + History tab
      await page.goto(`/users/${targetUserId}?tab=roles`);
      await expect(page.getByRole("heading", { name: "Phạm vi vận hành" })).toBeVisible();
      await expect(page.getByText(payNameVi).first()).toBeVisible();
      await assertNoGroupLeak(page, groupIds, "/users/[id]?tab=roles");

      await page.goto(`/users/${targetUserId}?tab=history`);
      await expect(page.getByText("Thêm vào nhóm hỗ trợ").first()).toBeVisible();
      await expect(page.getByText(payNameVi).first()).toBeVisible();
      await assertNoGroupLeak(page, groupIds, "/users/[id]?tab=history");

      // G. /audit filtered by target user & OPS_SCOPE_GRANT
      await page.goto(`/audit?targetType=USER&targetId=${targetUserId}&action=OPS_SCOPE_GRANT`);
      await expect(page.getByRole("link", { name: "Thêm vào nhóm hỗ trợ" }).first()).toBeVisible();
      await expect(page.getByText(payNameVi).first()).toBeVisible();
      await assertNoGroupLeak(page, groupIds, "/audit");
    } finally {
      await context.close();
    }
  } finally {
    await api.dispose();
  }
});
