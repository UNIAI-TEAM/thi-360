import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { fail, fakeApi, ok, withRealApi } from "@/test/fake-api";
import { GradingItemSkeleton, GradingItemView } from "../components/grading-item-view";
import { rememberListUrl } from "@/lib/list-return";
import {
  EXAM_KIND_CATALOG_FIXTURES,
  GRADER_1_ID,
  ITEM_1_ID,
  makeDetail,
  makeEssayGrade,
  renderGradingUi,
} from "./grading-fixtures";

vi.mock("next/navigation", () => ({
  useRouter: () => ({ push: vi.fn(), replace: vi.fn() }),
  usePathname: () => `/grading/${ITEM_1_ID}`,
  useSearchParams: () => new URLSearchParams(window.location.search),
}));
vi.mock("@/lib/api/client", async () => {
  const fake = await import("@/test/fake-api");
  return { createBrowserApiClient: fake.fakeBrowserApiClient };
});

withRealApi();

describe("GradingItemView word count & content isolation", () => {
  it("số chữ", async () => {
    // Nội dung bài làm có thẻ HTML, khoảng trắng không ngắt, chữ NFD (a\u0300 -> NFC), công thức toán và ký hiệu đứng riêng.
    // Chỉ các cụm chữ/số thật ("Bai", "viet", "ngan") mới được tính -> 3 chữ < wordLimit (500).
    const essayHtml =
      '<p>Ba\u0300i&nbsp;vi\u00ea\u0301t</p><p><span class="math-inline" data-latex="x^2">x^2</span> + — ng\u0103\u0301n</p>';

    let finalizedDone = false;
    const finalizedGrade = makeEssayGrade({
      state: "FINAL",
      points: 7,
      version: 3,
      criteria: [
        { id: "c1", points: 3 },
        { id: "c2", points: 4 },
      ],
    });
    fakeApi.get("/api/v1/catalog/options", ok(EXAM_KIND_CATALOG_FIXTURES));
    fakeApi.get("/api/v1/admin/grading/items/{itemId}", () =>
      ok(
        makeDetail({
          state: finalizedDone ? "DONE" : "IN_PROGRESS",
          answerHtml: essayHtml,
          wordLimit: 500,
          wordCount: 999,
          activeGrade: finalizedDone
            ? finalizedGrade
            : makeEssayGrade({ graderId: GRADER_1_ID, version: 1 }),
        }),
      ),
    );
    fakeApi.put(
      "/api/v1/admin/grading/items/{itemId}",
      ok(
        makeEssayGrade({
          graderId: GRADER_1_ID,
          version: 2,
          points: 7,
          criteria: [
            { id: "c1", points: 3 },
            { id: "c2", points: 4 },
          ],
        }),
      ),
    );
    fakeApi.post("/api/v1/admin/grading/items/{itemId}/finalize", () => {
      finalizedDone = true;
      return ok({
        attemptId: "att-1",
        attemptState: "SCORED",
        grade: finalizedGrade,
      });
    });

    renderGradingUi(<GradingItemView itemId={ITEM_1_ID} />);

    // Tính số chữ bằng countWords của @thi360/ui/question (bỏ HTML, công thức, ký hiệu), hiện cạnh wordLimit.
    const wordCount = await screen.findByTestId("essay-word-count");
    expect(wordCount).toHaveTextContent("3 / tối thiểu 500 chữ");
    expect(screen.getByText("Chưa đủ số chữ tối thiểu")).toBeInTheDocument();

    // Bài viết dưới số chữ tối thiểu vẫn lưu nháp và chốt điểm được bình thường (AC-33).
    await userEvent.type(screen.getByLabelText(/Tiêu chí 1\./), "3");
    await userEvent.type(screen.getByLabelText(/Tiêu chí 2\./), "4");
    await userEvent.click(screen.getByRole("button", { name: "Lưu nháp" }));
    expect(fakeApi.calls.some((c) => c.method === "PUT")).toBe(true);

    await userEvent.click(screen.getByRole("button", { name: "Hoàn tất chấm" }));
    const confirmRegion = await screen.findByRole("region", { name: "Hoàn tất chấm câu tự luận?" });
    await userEvent.click(within(confirmRegion).getByRole("button", { name: "Xác nhận hoàn tất" }));
    expect(await screen.findByRole("heading", { level: 2, name: "Đã chốt điểm" })).toBeInTheDocument();
  });

  it("bọc data-exam-content đúng trên nội dung đề/bài làm và dùng pickName cho kỳ thi ở locale en", async () => {
    fakeApi.get("/api/v1/catalog/options", ok(EXAM_KIND_CATALOG_FIXTURES));
    fakeApi.get(
      "/api/v1/admin/grading/items/{itemId}",
      ok(
        makeDetail({
          state: "IN_PROGRESS",
          examName: "Đề thi Văn mẫu",
          partName: "Phần Tự luận",
          examKindCode: "BCA",
          passage: "<p>Đoạn ngữ liệu văn học</p>",
          content: "<p>Phân tích nhân vật</p>",
          answerHtml: "<p>Bài làm học viên</p>",
          gradingGuide: "<p>Hướng dẫn chấm chi tiết</p>",
          sampleAnswer: "<p>Đáp án mẫu tham khảo</p>",
          rubric: [{ id: "c1", description: "Luận điểm chính xác", points: 10 }],
          activeGrade: makeEssayGrade({ graderId: GRADER_1_ID, version: 1 }),
          history: [
            makeEssayGrade({
              id: "h-1",
              state: "FINAL",
              graderName: "Giám khảo cũ",
              points: 6,
              finalizedAt: "2026-11-19T10:00:00Z",
              reopenedReason: "Cần chấm lại",
            }),
          ],
        }),
      ),
    );

    renderGradingUi(<GradingItemView itemId={ITEM_1_ID} />, { locale: "en" });

    // Catalog name (examKindCode) dùng pickName và KHÔNG bọc data-exam-content.
    const kindText = await screen.findByText("Public Security Admission (BCA)");
    expect(kindText.closest("[data-exam-content]")).toBeNull();

    // Toàn bộ nội dung đề/bài làm/hướng dẫn/tiêu chí/đáp án mẫu phải nằm trong [data-exam-content].
    for (const contentText of [
      "Đề thi Văn mẫu",
      "Phần Tự luận",
      "Đoạn ngữ liệu văn học",
      "Phân tích nhân vật",
      "Bài làm học viên",
      "Hướng dẫn chấm chi tiết",
      "Đáp án mẫu tham khảo",
      "Luận điểm chính xác",
    ]) {
      expect(screen.getByText(contentText).closest("[data-exam-content]")).not.toBeNull();
    }

    // Nhãn UI không bọc data-exam-content.
    expect(screen.getByText("Prompt").closest("[data-exam-content]")).toBeNull();
    expect(screen.getByText("Grading guide").closest("[data-exam-content]")).toBeNull();
    expect(screen.getByText("Grading history")).toBeInTheDocument();
    const reopenedReasonEl = screen.getByText("Cần chấm lại");
    expect(reopenedReasonEl.closest("[data-exam-content]")).not.toBeNull();
    expect(reopenedReasonEl.closest("p")).toHaveTextContent("Reopen reason: Cần chấm lại");
  });

  it("UNI-2825: đầu trang chi tiết nằm trên nền trang, lối quay lại Danh sách chấm tự luận ở trên tiêu đề, chip cạnh tiêu đề, dải thông tin trong đầu trang", async () => {
    fakeApi.get("/api/v1/catalog/options", ok(EXAM_KIND_CATALOG_FIXTURES));
    fakeApi.get(
      "/api/v1/admin/grading/items/{itemId}",
      ok(makeDetail({ state: "IN_PROGRESS", regrading: true, activeGrade: makeEssayGrade({ graderId: GRADER_1_ID }) })),
    );

    renderGradingUi(<GradingItemView itemId={ITEM_1_ID} />);

    const heading = await screen.findByRole("heading", { level: 1, name: /^Chấm câu #/ });
    const header = heading.closest('[data-slot="detail-header"]') as HTMLElement;
    expect(header).not.toBeNull();
    // Không còn bọc trong thẻ (Card có bóng `shadow-xs`).
    expect(header.parentElement!.closest(".shadow-xs")).toBeNull();

    const backLink = within(header).getByRole("link", { name: "Danh sách chấm tự luận" });
    expect(backLink).toHaveAttribute("href", "/grading");
    expect(backLink.compareDocumentPosition(heading) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    expect(screen.queryByRole("link", { name: "Quay lại danh sách chấm" })).toBeNull();

    const titleRow = heading.parentElement!;
    expect(within(titleRow).getByText("Đang chấm")).toBeInTheDocument();
    expect(within(titleRow).getByText("Đang chấm lại")).toBeInTheDocument();
    expect(header).toHaveTextContent("BCA Literature Mock 01 · Writing Section");
    expect(header.querySelector("dl")).not.toBeNull();
  });

  it("hiển thị tối đa 4 chữ số thập phân và GradingItemSkeleton có aria-busy (R1-23, R1-40)", async () => {
    fakeApi.get("/api/v1/catalog/options", ok(EXAM_KIND_CATALOG_FIXTURES));
    fakeApi.get(
      "/api/v1/admin/grading/items/{itemId}",
      ok(
        makeDetail({
          state: "DONE",
          pointsMax: 10,
          rubric: [{ id: "c1", description: "Tiêu chí 1", points: 5 }],
          activeGrade: makeEssayGrade({
            state: "FINAL",
            points: 3.1234,
            criteria: [{ id: "c1", points: 3.1234 }],
            version: 2,
          }),
        }),
      ),
    );

    renderGradingUi(<GradingItemView itemId={ITEM_1_ID} />, { locale: "en" });
    expect(await screen.findByText("3.1234 / 10")).toBeInTheDocument();
    expect(screen.getByText("3.1234 / 5")).toBeInTheDocument();

    const { container } = renderGradingUi(<GradingItemSkeleton label="Loading item" />, {
      locale: "en",
    });
    expect(container.querySelector(".\\@container")).not.toBeNull();
    expect(container.querySelector('[aria-busy="true"][aria-label="Loading item"]')).not.toBeNull();

    fakeApi.pending("/api/v1/admin/grading/items/{itemId}");
    const pendingView = renderGradingUi(<GradingItemView itemId={ITEM_1_ID} />, { locale: "en" });
    expect(pendingView.container.querySelector(".\\@container")).not.toBeNull();
    expect(pendingView.container.querySelector('[aria-busy="true"][aria-label="Loading essay item"]')).not.toBeNull();
  });

  it("lối quay lại Danh sách chấm tự luận dùng URL đã ghi nhớ khi không đi từ chi tiết lượt thi", async () => {
    rememberListUrl("/grading", "/grading?state=WAITING&kind=BCA");
    fakeApi.get("/api/v1/catalog/options", ok(EXAM_KIND_CATALOG_FIXTURES));
    fakeApi.get("/api/v1/admin/grading/items/{itemId}", ok(makeDetail({ state: "WAITING" })));

    renderGradingUi(<GradingItemView itemId={ITEM_1_ID} />);
    const back = await screen.findByRole("link", { name: "Danh sách chấm tự luận" });
    expect(back).toHaveAttribute("href", "/grading?state=WAITING&kind=BCA");
  });

  it("AC-9: màn chấm hiện trần '/ 2,5', '/ 2,5', '/ 5' từ rubric[].max (không hiện tỷ trọng gốc) và tự cộng điểm câu", async () => {
    fakeApi.get("/api/v1/catalog/options", ok(EXAM_KIND_CATALOG_FIXTURES));
    fakeApi.get(
      "/api/v1/admin/grading/items/{itemId}",
      ok(
        makeDetail({
          state: "IN_PROGRESS",
          pointsMax: 10,
          rubric: [
            { id: "c1", description: "Mở bài", points: 1, max: 2.5 },
            { id: "c2", description: "Thân bài", points: 1, max: 2.5 },
            { id: "c3", description: "Kết bài", points: 2, max: 5 },
          ],
          activeGrade: makeEssayGrade({ graderId: GRADER_1_ID, version: 1 }),
        }),
      ),
    );

    const user = userEvent.setup();
    renderGradingUi(<GradingItemView itemId={ITEM_1_ID} />);

    expect(await screen.findAllByText("/ 2,5")).toHaveLength(2);
    expect(screen.getByText("/ 5")).toBeInTheDocument();
    expect(screen.queryByText("/ 1")).not.toBeInTheDocument();
    expect(screen.queryByText("/ 2")).not.toBeInTheDocument();

    await user.type(screen.getByLabelText(/Tiêu chí 1\./), "2,5");
    await user.type(screen.getByLabelText(/Tiêu chí 2\./), "2,5");
    await user.type(screen.getByLabelText(/Tiêu chí 3\./), "5");
    expect(screen.getByLabelText("Tổng điểm câu")).toHaveValue("10");
  });

  it("AC-10: nháp điền sẵn 6 với max 5 báo vượt trần tại chỗ, nút Lưu vẫn bấm được, 0,1234 báo sai bước và lỗi 422 thân thiện", async () => {
    fakeApi.get("/api/v1/catalog/options", ok(EXAM_KIND_CATALOG_FIXTURES));
    fakeApi.get(
      "/api/v1/admin/grading/items/{itemId}",
      ok(
        makeDetail({
          state: "IN_PROGRESS",
          pointsMax: 10,
          rubric: [
            { id: "c1", description: "Tiêu chí 1", points: 1, max: 5 },
            { id: "c2", description: "Tiêu chí 2", points: 1, max: 5 },
          ],
          activeGrade: makeEssayGrade({
            graderId: GRADER_1_ID,
            version: 1,
            points: 8,
            criteria: [
              { id: "c1", points: 6 },
              { id: "c2", points: 2 },
            ],
          }),
        }),
      ),
    );
    const putBodies: Array<Record<string, unknown>> = [];
    fakeApi.put("/api/v1/admin/grading/items/{itemId}", (call) => {
      putBodies.push((call.options?.body ?? {}) as Record<string, unknown>);
      return ok(
        makeEssayGrade({
          graderId: GRADER_1_ID,
          version: 2,
          points: 8,
          criteria: [
            { id: "c1", points: 6 },
            { id: "c2", points: 2 },
          ],
        }),
      );
    });
    fakeApi.post(
      "/api/v1/admin/grading/items/{itemId}/finalize",
      fail(422, { code: "ESSAY_CRITERIA_INVALID", message: "Invalid criteria" }),
    );

    const user = userEvent.setup();
    renderGradingUi(<GradingItemView itemId={ITEM_1_ID} />);

    // 1. Nháp điền sẵn 6 (vượt max 5) -> báo vượt trần tại chỗ ngay khi mở, nút Lưu vẫn bấm được
    expect(await screen.findByText("Điểm không được vượt quá 5.")).toBeInTheDocument();
    const saveBtn = screen.getByRole("button", { name: "Lưu nháp" });
    expect(saveBtn).toBeEnabled();
    await user.click(saveBtn);
    expect(putBodies).toHaveLength(1);
    expect(putBodies[0]).toMatchObject({
      points: 8,
      criteria: [
        { id: "c1", points: 6 },
        { id: "c2", points: 2 },
      ],
    });

    // 2. Nhập 0,1234 ở câu có đơn vị u = 0,01 -> báo sai bước điểm tại chỗ
    const c1 = screen.getByLabelText(/Tiêu chí 1\./);
    await user.clear(c1);
    await user.type(c1, "0,1234");
    expect(await screen.findByText("Điểm tiêu chí phải là bội của 0,01.")).toBeInTheDocument();

    // 3. Sửa về hợp lệ client và chốt bị máy chủ trả 422 ESSAY_CRITERIA_INVALID -> hiện thông báo thân thiện, không lộ mã
    await user.clear(c1);
    await user.type(c1, "5");
    await user.click(screen.getByRole("button", { name: "Hoàn tất chấm" }));
    const confirmRegion = await screen.findByRole("region", { name: "Hoàn tất chấm câu tự luận?" });
    await user.click(within(confirmRegion).getByRole("button", { name: "Xác nhận hoàn tất" }));

    const alert = await screen.findByRole("alert");
    expect(alert).toHaveTextContent("Điểm theo tiêu chí không hợp lệ hoặc không khớp hướng dẫn chấm.");
    expect(alert).not.toHaveTextContent("ESSAY_CRITERIA_INVALID");
  });

  it("AC-11: câu đơn vị 0,0001 nhận 0,0417 và khối AI, ô nhập, lịch sử hiện đủ '0,0417 / 0,0417'", async () => {
    fakeApi.get("/api/v1/catalog/options", ok(EXAM_KIND_CATALOG_FIXTURES));
    fakeApi.get(
      "/api/v1/admin/grading/items/{itemId}",
      ok(
        makeDetail({
          state: "IN_PROGRESS",
          pointsMax: 0.125,
          rubric: [
            { id: "c1", description: "Tiêu chí 1", points: 1, max: 0.0417 },
            { id: "c2", description: "Tiêu chí 2", points: 2, max: 0.0833 },
          ],
          activeGrade: makeEssayGrade({ graderId: GRADER_1_ID, version: 1 }),
          aiDraft: {
            state: "READY",
            decision: "REQUESTED",
            points: 0.125,
            confidence: "HIGH",
            summary: "Đạt yêu cầu.",
            criteria: [
              { id: "c1", description: "Tiêu chí 1", points: 0.0417, max: 0.0417, reason: "Đủ ý" },
              { id: "c2", description: "Tiêu chí 2", points: 0.0833, max: 0.0833, reason: "Đủ dẫn chứng" },
            ],
          },
          history: [
            makeEssayGrade({
              id: "hist-1",
              state: "FINAL",
              graderName: "Giám khảo cũ",
              points: 0.125,
              criteria: [
                { id: "c1", points: 0.0417, max: 0.0417 },
                { id: "c2", points: 0.0833, max: 0.0833 },
              ],
            }),
          ],
        }),
      ),
    );

    const user = userEvent.setup();
    renderGradingUi(<GradingItemView itemId={ITEM_1_ID} />);

    // Khối AI và lịch sử đều hiện đủ 4 chữ số "0,0417 / 0,0417" (không cắt thành 0,04)
    expect(await screen.findAllByText("0,0417 / 0,0417")).toHaveLength(2);
    expect(screen.getAllByText("0,0833 / 0,0833")).toHaveLength(2);
    expect(screen.getByText("/ 0,0417")).toBeInTheDocument();
    expect(screen.getByText("/ 0,0833")).toBeInTheDocument();

    // Ô nhập nhận 0,0417 và 0,0833 không báo lỗi bước điểm
    await user.type(screen.getByLabelText(/Tiêu chí 1\./), "0,0417");
    await user.type(screen.getByLabelText(/Tiêu chí 2\./), "0,0833");
    expect(screen.queryByText(/phải là bội của/)).not.toBeInTheDocument();
    expect(screen.getByLabelText("Tổng điểm câu")).toHaveValue("0,125");
  });
});
