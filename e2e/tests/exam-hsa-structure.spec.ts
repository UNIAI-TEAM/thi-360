import { expect, test, type APIRequestContext } from "@playwright/test";
import { ADMIN_URL, adminApi, loginAdmin, RUN_ID } from "./helpers/editor-qa";
import { createExamInUi, examCode, SCENARIO_TIMEOUT_MS } from "./helpers/wave-2b";

test.setTimeout(SCENARIO_TIMEOUT_MS);

/**
 * UNI-2752, UNI-2753 (lane HSA-B): bước 2 của HSA. Bài "Tự thiết lập" chỉ cần ba giá trị của bước 1 để đi tiếp; bài dùng cấu trúc
 * môn có số câu của phần và mục chỉ đọc, số câu của nhóm vẫn sửa được.
 */
async function createExam(
  admin: { api: APIRequestContext; headers: Record<string, string> },
  data: Record<string, unknown>,
): Promise<string> {
  const created = await admin.api.post(`${ADMIN_URL}/api/v1/admin/exams`, {
    headers: { ...admin.headers, "idempotency-key": crypto.randomUUID() },
    data,
  });
  expect(created.status(), await created.text()).toBe(201);
  const { id } = (await created.json()) as { id: string };
  return id;
}

test("HSA Tự thiết lập (uniworkos 1771): bước 2 đặt số câu, thời lượng, thang điểm và dòng như Toán HSA rồi 'Tiếp tục'", async ({ context, page }) => {
  // Cần cả thay đổi của máy chủ (UNI-2752, `GROUP_ANSWER_TYPE_MISSING` không chặn bài ôn): chỉ xanh khi worker_be đã vào nhánh.
  await loginAdmin(context, "vi");
  const id = await createExamInUi(page, {
    kind: "HSA",
    scope: "SUBJECT",
    subject: "TOAN",
    review: true,
    code: examCode("HSA-TTL"),
    name: "HSA tự thiết lập chỉ ba giá trị",
  });

  await expect(page.locator('[data-form-kind="MATRIX"]')).toBeVisible();
  const settings = page.getByTestId("review-settings");
  await settings.getByTestId("subject-target-input").fill("10");
  await settings.getByRole("textbox", { name: "Thời lượng (phút)" }).fill("15");
  await settings.getByRole("textbox", { name: "Thang điểm" }).fill("10");
  await page.getByRole("textbox", { name: /^Số câu của / }).first().fill("10");

  await page.getByRole("button", { name: "Tiếp tục: Thiết lập điểm", exact: true }).click();
  await page.waitForURL(/\/exams\/[^/]+\/scoring/, { timeout: 60_000 });
  const admin = await adminApi();
  const exam = (await (await admin.api.get(`${ADMIN_URL}/api/v1/admin/exams/${id}`, { headers: admin.headers })).json()) as { maxScore: number };
  expect(exam.maxScore).toBe(10);
  const structure = (await (await admin.api.get(`${ADMIN_URL}/api/v1/admin/exams/${id}/structure`, { headers: admin.headers })).json()) as {
    parts: Array<{ durationMinutes: number; questionCount: number }>;
  };
  // HSA bài ôn tính giờ theo phần: thời lượng nằm ở phần.
  expect([structure.parts[0]!.durationMinutes, structure.parts[0]!.questionCount]).toEqual([15, 10]);
});

test("HSA dùng cấu trúc môn: màn môn không còn ô Số câu của mục; số câu của phần chỉ đọc; số câu của nhóm sửa được", async ({ context, page }) => {
  await loginAdmin(context, "vi");
  const admin = await adminApi();
  const id = await createExam(admin, {
    code: `HSA-S-E2E-${RUN_ID}`.toUpperCase(),
    name: `HSA cấu trúc môn ${RUN_ID}`,
    kind: "HSA",
    scope: "SUBJECT",
    subjectCode: "TOAN",
  });

  await page.goto(`${ADMIN_URL}/exams/${id}/structure`);
  const list = page.getByRole("navigation", { name: "Cấu trúc" });
  await expect(list).toBeVisible();

  // Màn môn: không còn ô Số câu của mục (UNI-2753); thanh tab dẫn thẳng về Thông tin chung (/exams/[id]), không còn link lặp dưới Tổng hợp cấu trúc (R-10).
  await expect(page.getByRole("heading", { name: /^Môn / })).toBeVisible();
  await expect(page.getByRole("textbox", { name: "Số câu của mục" })).toHaveCount(0);
  await expect(page.getByRole("navigation", { name: "Các phần của bài thi" }).getByRole("link", { name: "Thông tin chung" })).toHaveAttribute(
    "href",
    `/exams/${id}`,
  );
  await expect(page.getByLabel("Tổng hợp cấu trúc").locator("..").getByRole("link", { name: "Sửa thông tin tổng quan" })).toHaveCount(0);

  // Màn phần: số câu phải làm và trên đề chỉ đọc. Mục đầu danh sách là "Tổng quan bài" (FE-3b), không phải phần.
  await list.locator(":scope > ol > li:not(:first-child) > button[data-list-item]").first().click();
  for (const name of [/^Số câu phải làm/, /^Số câu trên đề/]) {
    await expect(page.getByRole("textbox", { name })).toHaveAttribute("readonly", "");
  }

  // CR-2H / UNI-2776: `HSA SUBJECT TOAN` mở `MatrixFormHsa` (`Cấu trúc thành phần câu hỏi`); các dòng đơn/điền/chùm sửa trực tiếp, ô `Số câu của Chùm cuối` (Cố định cỡ) tự tính chỉ đọc.
  await page.getByRole("button", { name: /^Soạn môn/ }).first().click();
  await expect(page.getByRole("heading", { level: 3, name: "Cấu trúc thành phần câu hỏi" })).toBeVisible();
  for (const name of ["Số câu của Trắc nghiệm độc lập", "Số câu của Trả lời ngắn", "Số chùm của Chùm cuối", "Số câu mỗi chùm của Chùm cuối"] as const) {
    await expect(page.getByRole("textbox", { name, exact: true })).not.toHaveAttribute("readonly", "");
  }
  await expect(page.getByRole("textbox", { name: "Số câu của Chùm cuối", exact: true })).toHaveAttribute("readonly", "");
});

test("HSA Văn: nhóm lấy câu mở và sửa qua danh sách dòng", async ({ context, page }) => {
  await loginAdmin(context, "vi");
  const admin = await adminApi();
  const id = await createExam(admin, {
    code: `HSA-VAN-ROW-${RUN_ID}`.toUpperCase(),
    name: `HSA Văn dòng ${RUN_ID}`,
    kind: "HSA",
    scope: "SUBJECT",
    subjectCode: "VAN",
  });

  await page.goto(`${ADMIN_URL}/exams/${id}/structure`);
  const rows = page.locator("[data-form-row]");
  await expect(rows).toHaveCount(5);
  // UNI-1759: dòng mẫu không gắn sẵn điều kiện (không sinh khung slot mặc định).
  await expect(page.locator("[data-form-slots]")).toHaveCount(0);
  await expect(rows.last()).toContainText("Không có");
  await rows.last().getByRole("button", { name: /^Sửa dòng/ }).click();
  await expect(page.locator("[data-form-row-editor]")).toBeVisible();
  await expect(page.getByRole("radio", { name: "Câu chùm" })).toBeChecked();
  await expect(page.getByRole("switch", { name: "Đảo thứ tự các chùm" })).toBeVisible();
});
