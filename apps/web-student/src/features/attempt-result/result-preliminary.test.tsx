import { screen, within } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import enMessages from "@/messages/en.json";
import { installContainerWidth } from "@/test/container-width";
import { renderWithProviders } from "@/test/render";
import { STUDENT_SESSION } from "@/test/storefront-fixtures";
import type { AttemptResultResponse, CatalogOptionResponse } from "./api";
import { AttemptResultView } from "./result-view";

vi.mock("next/navigation", () => ({
  usePathname: () => "/attempts/11111111-1111-4111-8111-111111111111/result",
  useRouter: () => ({ push: vi.fn(), replace: vi.fn(), refresh: vi.fn() }),
}));

const EXAM_KINDS: CatalogOptionResponse[] = [
  { id: "ek-1", code: "SPT", nameVi: "Đánh giá năng lực SPT", nameEn: "SPT Aptitude", displayOrder: 1, value: 1 },
];
const SUBJECTS: CatalogOptionResponse[] = [
  { id: "sub-1", code: "VAN", nameVi: "Ngữ văn", nameEn: "Literature", displayOrder: 1, value: 1 },
];

function makeBaseResult(overrides: Partial<AttemptResultResponse> = {}): AttemptResultResponse {
  return {
    attemptId: "11111111-1111-4111-8111-111111111101",
    examId: "22222222-2222-4222-8222-222222222201",
    examVersionNo: 1,
    examName: "Đề tự luận tổng hợp số 1",
    examKindCode: "SPT",
    scope: "FULL",
    attemptNo: 1,
    state: "PENDING_REVIEW",
    regrading: false,
    rawMaxScore: 50,
    scaleMax: 50,
    reviewAvailable: true,
    essayAiPending: false,
    statistics: {
      correctCount: 30,
      partialCount: 0,
      wrongCount: 0,
      blankCount: 0,
      pendingReviewCount: 2,
      totalCount: 32,
    },
    ...overrides,
  };
}

describe("AttemptResultView · điểm sơ bộ (AC-1, AC-2, AC-8, AC-9)", () => {
  afterEach(() => {
    vi.restoreAllMocks();
    vi.unstubAllGlobals();
  });
  it("ĐT 13: hai câu tự luận HIGH và MEDIUM hiện 7/10, 6/10, lý do tiêu chí, nhận xét chung và Tổng sơ bộ: 43/50 kèm nhãn AI", async () => {
    const attemptId = "11111111-1111-4111-8111-111111111113";
    renderWithProviders(
      <AttemptResultView
        attemptId={attemptId}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadExamKinds={async () => EXAM_KINDS}
        loadSubjects={async () => SUBJECTS}
        loadResult={async () =>
          makeBaseResult({
            attemptId,
            preliminary: {
              items: [
                {
                  itemId: "aaaa1111-1111-4111-8111-111111111101",
                  number: 31,
                  points: 7,
                  max: 10,
                  summary: "Bài làm nắm vững trọng tâm",
                  criteria: [
                    { id: "c1", name: "Bố cục", points: 3, max: 4, reason: "Bố cục rõ ràng" },
                    { id: "c2", name: "Lập luận", points: 4, max: 6, reason: "Phân tích sâu sắc" },
                  ],
                },
                {
                  itemId: "aaaa1111-1111-4111-8111-111111111102",
                  number: 32,
                  points: 6,
                  max: 10,
                  summary: "Ý chính đầy đủ nhưng cần dẫn chứng",
                  criteria: [
                    { id: "c1", name: "Mở bài", points: 2, max: 4, reason: "Mở bài gọn" },
                    { id: "c2", name: "Dẫn chứng", points: 4, max: 6, reason: "Lập luận khá ổn" },
                  ],
                },
              ],
              total: {
                rawScore: 43,
                displayScore: 43,
                scaleMax: 50,
              },
            },
          })
        }
      />,
    );

    expect(await screen.findByText("Tổng sơ bộ: 43/50")).toBeInTheDocument();
    expect(screen.getAllByText("AI chấm sơ bộ").length).toBeGreaterThanOrEqual(3);
    expect(
      screen.getAllByText("Điểm chính thức sẽ có sau khi giáo viên chấm").length,
    ).toBeGreaterThanOrEqual(2);

    const prelimSection = screen.getByRole("region", { name: "Điểm sơ bộ câu tự luận" });
    expect(within(prelimSection).getByRole("table", { name: "Câu 31" })).toBeInTheDocument();
    expect(within(prelimSection).getByText("Câu 31")).toBeInTheDocument();
    expect(within(prelimSection).getByText("7/10 điểm")).toBeInTheDocument();
    expect(within(prelimSection).getByText("3 / 4")).toBeInTheDocument();
    expect(within(prelimSection).getByText("Bố cục rõ ràng")).toBeInTheDocument();
    expect(within(prelimSection).getByText("Bài làm nắm vững trọng tâm")).toBeInTheDocument();

    expect(within(prelimSection).getByText("Câu 32")).toBeInTheDocument();
    expect(within(prelimSection).getByText("6/10 điểm")).toBeInTheDocument();
    expect(within(prelimSection).getByText("Ý chính đầy đủ nhưng cần dẫn chứng")).toBeInTheDocument();

    // Không hiện UUID trên giao diện
    expect(screen.queryByText(/aaaa1111/)).not.toBeInTheDocument();
  });

  it("ĐT 14: câu thứ hai LOW (máy chủ không trả trong preliminary, total null) -> hiện Chờ chấm, không có Tổng sơ bộ, câu 1 vẫn hiện 7/10", async () => {
    const attemptId = "11111111-1111-4111-8111-111111111114";
    renderWithProviders(
      <AttemptResultView
        attemptId={attemptId}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadExamKinds={async () => EXAM_KINDS}
        loadSubjects={async () => SUBJECTS}
        loadResult={async () =>
          makeBaseResult({
            attemptId,
            preliminary: {
              items: [
                {
                  itemId: "aaaa1111-1111-4111-8111-111111111101",
                  number: 31,
                  points: 7,
                  max: 10,
                  summary: "Nhận xét câu 1",
                  criteria: [{ id: "c1", name: "Bố cục", points: 3, max: 4, reason: "Lý do câu 1" }],
                },
              ],
            },
          })
        }
      />,
    );

    const totalSection = await screen.findByRole("region", { name: "Tổng điểm" });
    expect(within(totalSection).getAllByText("Chờ chấm").length).toBeGreaterThanOrEqual(1);
    expect(screen.queryByText(/Tổng sơ bộ/)).not.toBeInTheDocument();

    const prelimSection = screen.getByRole("region", { name: "Điểm sơ bộ câu tự luận" });
    expect(within(prelimSection).getByText("7/10 điểm")).toBeInTheDocument();
    expect(within(prelimSection).getAllByText("AI chấm sơ bộ").length).toBeGreaterThanOrEqual(1);
  });

  it("ĐT 15: chốt câu 1 (8 điểm) -> Tổng sơ bộ: 44/50 và chỉ còn câu 2 là sơ bộ; chốt hết -> SCORED 44/50 và không còn chữ sơ bộ", async () => {
    const attemptId = "11111111-1111-4111-8111-111111111115";
    const partialView = renderWithProviders(
      <AttemptResultView
        attemptId={attemptId}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadExamKinds={async () => EXAM_KINDS}
        loadSubjects={async () => SUBJECTS}
        loadResult={async () =>
          makeBaseResult({
            attemptId,
            statistics: {
              correctCount: 31,
              partialCount: 0,
              wrongCount: 0,
              blankCount: 0,
              pendingReviewCount: 1,
              totalCount: 32,
            },
            preliminary: {
              items: [
                {
                  itemId: "aaaa1111-1111-4111-8111-111111111102",
                  number: 32,
                  points: 6,
                  max: 10,
                  summary: "AI câu 2",
                  criteria: [],
                },
              ],
              total: { rawScore: 44, displayScore: 44, scaleMax: 50 },
            },
          })
        }
      />,
    );

    expect(await screen.findByText("Tổng sơ bộ: 44/50")).toBeInTheDocument();
    expect(screen.getByText("6/10 điểm")).toBeInTheDocument();
    partialView.unmount();

    renderWithProviders(
      <AttemptResultView
        attemptId="11111111-1111-4111-8111-111111111116"
        loadCurrentSession={async () => STUDENT_SESSION}
        loadExamKinds={async () => EXAM_KINDS}
        loadSubjects={async () => SUBJECTS}
        loadResult={async () =>
          makeBaseResult({
            attemptId: "11111111-1111-4111-8111-111111111116",
            state: "SCORED",
            rawScore: 44,
            displayScore: 44,
            rawMaxScore: 50,
            scaleMax: 50,
            preliminary: undefined,
          })
        }
      />,
    );

    expect(await screen.findByText("44")).toBeInTheDocument();
    expect(screen.getByText("/50")).toBeInTheDocument();
    expect(screen.queryByText(/sơ bộ/i)).not.toBeInTheDocument();
  });

  it("ĐT 17: lượt đang chấm lại (regrading = true) -> hiện điểm chính thức cũ kèm Đang chấm lại, không hiện điểm sơ bộ", async () => {
    const attemptId = "11111111-1111-4111-8111-111111111117";
    renderWithProviders(
      <AttemptResultView
        attemptId={attemptId}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadExamKinds={async () => EXAM_KINDS}
        loadSubjects={async () => SUBJECTS}
        loadResult={async () =>
          makeBaseResult({
            attemptId,
            state: "PENDING_REVIEW",
            regrading: true,
            rawScore: 45,
            displayScore: 45,
            scaleMax: 50,
            preliminary: {
              items: [{ itemId: "ignored-id", number: 31, points: 7, max: 10, summary: "Không được hiện" }],
              total: { rawScore: 43, displayScore: 43, scaleMax: 50 },
            },
          })
        }
      />,
    );

    expect(await screen.findByText("45")).toBeInTheDocument();
    expect(screen.getAllByText("Đang chấm lại").length).toBeGreaterThanOrEqual(1);
    expect(screen.queryByText(/Tổng sơ bộ/)).not.toBeInTheDocument();
    expect(screen.queryByText("Không được hiện")).not.toBeInTheDocument();
  });

  it("linear (AC-2, ĐT 16): phản hồi LINEAR hiện đúng displayScore/scaleMax sơ bộ máy chủ trả, không tự tính", async () => {
    const attemptId = "11111111-1111-4111-8111-111111111118";
    renderWithProviders(
      <AttemptResultView
        attemptId={attemptId}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadExamKinds={async () => EXAM_KINDS}
        loadSubjects={async () => SUBJECTS}
        loadResult={async () =>
          makeBaseResult({
            attemptId,
            rawMaxScore: 50,
            scaleMax: 150,
            preliminary: {
              items: [{ itemId: "lin-1", number: 1, points: 7, max: 10, summary: "Tốt" }],
              total: {
                rawScore: 43,
                displayScore: 129.5,
                scaleMax: 150,
              },
            },
          })
        }
      />,
    );

    expect(await screen.findByText("Tổng sơ bộ: 129,5/150")).toBeInTheDocument();
    expect(screen.queryByText("Tổng sơ bộ: 43/50")).not.toBeInTheDocument();
  });

  it("AC-8 & AC-9 (ĐT 31, 89): tiêu chí sơ bộ hiện điểm / max chuẩn 4 chữ số thập phân (0,0417 / 0,0417), không cắt", async () => {
    const attemptId = "11111111-1111-4111-8111-111111111189";
    renderWithProviders(
      <AttemptResultView
        attemptId={attemptId}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadExamKinds={async () => EXAM_KINDS}
        loadSubjects={async () => SUBJECTS}
        loadResult={async () =>
          makeBaseResult({
            attemptId,
            rawMaxScore: 0.125,
            scaleMax: 0.125,
            preliminary: {
              items: [
                {
                  itemId: "u4-1",
                  number: 1,
                  points: 0.125,
                  max: 0.125,
                  summary: "Đạt tối đa",
                  criteria: [
                    { id: "c1", name: "Ý 1", points: 0.0417, max: 0.0417, reason: "Chính xác" },
                    { id: "c2", name: "Ý 2", points: 0.0833, max: 0.0833, reason: "Đầy đủ" },
                  ],
                },
              ],
              total: { rawScore: 0.125, displayScore: 0.125, scaleMax: 0.125 },
            },
          })
        }
      />,
    );

    expect(await screen.findByText("Tổng sơ bộ: 0,125/0,125")).toBeInTheDocument();
    expect(screen.getByText("0,0417 / 0,0417")).toBeInTheDocument();
    expect(screen.getByText("0,0833 / 0,0833")).toBeInTheDocument();
  });

  it("hiển thị tiếng Anh đồng nhất không trộn tiếng Việt", async () => {
    const attemptId = "11111111-1111-4111-8111-111111111190";
    renderWithProviders(
      <AttemptResultView
        attemptId={attemptId}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadExamKinds={async () => EXAM_KINDS}
        loadSubjects={async () => SUBJECTS}
        loadResult={async () =>
          makeBaseResult({
            attemptId,
            preliminary: {
              items: [
                {
                  itemId: "en-1",
                  number: 1,
                  points: 7,
                  max: 10,
                  summary: "Clear structure",
                  criteria: [{ id: "c1", name: "Structure", points: 2.5, max: 2.5, reason: "Well organized" }],
                },
              ],
              total: { rawScore: 43, displayScore: 43, scaleMax: 50 },
            },
          })
        }
      />,
      { locale: "en", messages: enMessages },
    );

    expect(await screen.findByText("Preliminary total: 43/50")).toBeInTheDocument();
    expect(screen.getAllByText("AI preliminary").length).toBeGreaterThanOrEqual(2);
    expect(screen.getByText("2.5 / 2.5")).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Review attempt" })).toBeInTheDocument();
    expect(
      screen.getByText(
        "Essay questions are awaiting teacher grading; you can view AI preliminary scores now, and official scores will appear once grading completes.",
      ),
    ).toBeInTheDocument();
    expect(screen.queryByRole("link", { name: "Review auto-graded questions" })).not.toBeInTheDocument();
  });

  it("FIX-QA-WS Lỗi 1: khung hẹp 390px (container 282px) hiển thị danh sách xếp chồng có đủ tên/điểm/lý do và chuyển về bảng khi mở rộng", async () => {
    const setWidth = installContainerWidth(282);
    const attemptId = "11111111-1111-4111-8111-111111111191";
    renderWithProviders(
      <AttemptResultView
        attemptId={attemptId}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadExamKinds={async () => EXAM_KINDS}
        loadSubjects={async () => SUBJECTS}
        loadResult={async () =>
          makeBaseResult({
            attemptId,
            preliminary: {
              items: [
                {
                  itemId: "narrow-1",
                  number: 31,
                  points: 7,
                  max: 10,
                  summary: "Bài làm rõ ý",
                  criteria: [
                    { id: "c1", name: "Bố cục mạch lạc", points: 3, max: 4, reason: "Trình bày đầy đủ ba phần" },
                    { id: "c2", name: "Lập luận", points: 4, max: 6, reason: "Dẫn chứng sát đề bài" },
                  ],
                },
              ],
              total: { rawScore: 43, displayScore: 43, scaleMax: 50 },
            },
          })
        }
      />,
    );

    const prelimSection = await screen.findByRole("region", { name: "Điểm sơ bộ câu tự luận" });
    expect(within(prelimSection).queryByRole("table")).not.toBeInTheDocument();

    const list = within(prelimSection).getByRole("list", { name: "Câu 31" });
    const items = within(list).getAllByRole("listitem");
    expect(items).toHaveLength(2);
    expect(within(items[0]!).getByText("Bố cục mạch lạc")).toHaveAttribute("data-exam-content");
    expect(within(items[0]!).getByText("3 / 4")).toBeInTheDocument();
    expect(within(items[0]!).getByText("Trình bày đầy đủ ba phần")).toHaveAttribute("data-exam-content");
    expect(within(items[1]!).getByText("Lập luận")).toHaveAttribute("data-exam-content");
    expect(within(items[1]!).getByText("4 / 6")).toBeInTheDocument();
    expect(within(items[1]!).getByText("Dẫn chứng sát đề bài")).toHaveAttribute("data-exam-content");

    setWidth(508);
    expect(within(prelimSection).queryByRole("list", { name: "Câu 31" })).not.toBeInTheDocument();
    expect(within(prelimSection).getByRole("table", { name: "Câu 31" })).toBeInTheDocument();
  });

  it("FIX-QA-WS Lỗi 2: nút xem lại và ghi chú đúng theo có/không điểm sơ bộ và regrading (vi và en)", async () => {
    const withPrelimView = renderWithProviders(
      <AttemptResultView
        attemptId="11111111-1111-4111-8111-111111111192"
        loadCurrentSession={async () => STUDENT_SESSION}
        loadExamKinds={async () => EXAM_KINDS}
        loadSubjects={async () => SUBJECTS}
        loadResult={async () =>
          makeBaseResult({
            attemptId: "11111111-1111-4111-8111-111111111192",
            preliminary: {
              items: [{ itemId: "p-1", number: 1, points: 7, max: 10, summary: "Tốt" }],
            },
          })
        }
      />,
    );
    expect(await screen.findByRole("link", { name: "Xem lại bài" })).toBeInTheDocument();
    expect(
      screen.getByText(
        "Câu tự luận đang chờ giáo viên chấm; bạn xem được điểm sơ bộ AI, điểm chính thức có sau khi chấm xong.",
      ),
    ).toBeInTheDocument();
    expect(screen.queryByRole("link", { name: "Xem lại câu đã chấm tự động" })).not.toBeInTheDocument();
    expect(screen.queryByText("Câu tự luận xem lại được sau khi chấm xong.")).not.toBeInTheDocument();
    withPrelimView.unmount();

    const withoutPrelimEnView = renderWithProviders(
      <AttemptResultView
        attemptId="11111111-1111-4111-8111-111111111193"
        loadCurrentSession={async () => STUDENT_SESSION}
        loadExamKinds={async () => EXAM_KINDS}
        loadSubjects={async () => SUBJECTS}
        loadResult={async () =>
          makeBaseResult({
            attemptId: "11111111-1111-4111-8111-111111111193",
            preliminary: undefined,
          })
        }
      />,
      { locale: "en", messages: enMessages },
    );
    expect(await screen.findByRole("link", { name: "Review auto-graded questions" })).toBeInTheDocument();
    expect(screen.getByText("Essay questions can be reviewed once grading completes.")).toBeInTheDocument();
    withoutPrelimEnView.unmount();

    const regradingView = renderWithProviders(
      <AttemptResultView
        attemptId="11111111-1111-4111-8111-111111111194"
        loadCurrentSession={async () => STUDENT_SESSION}
        loadExamKinds={async () => EXAM_KINDS}
        loadSubjects={async () => SUBJECTS}
        loadResult={async () =>
          makeBaseResult({
            attemptId: "11111111-1111-4111-8111-111111111194",
            regrading: true,
            rawScore: 45,
            displayScore: 45,
            preliminary: {
              items: [{ itemId: "ignored-1", number: 1, points: 7, max: 10, summary: "Bỏ qua" }],
            },
          })
        }
      />,
    );
    expect(await screen.findByRole("link", { name: "Xem lại câu đã chấm tự động" })).toBeInTheDocument();
    expect(screen.getByText("Câu tự luận xem lại được sau khi chấm xong.")).toBeInTheDocument();
    regradingView.unmount();
  });
});
