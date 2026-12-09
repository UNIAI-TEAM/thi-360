import { screen } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import en from "@/messages/en.json";
import { renderWithProviders } from "@/test/render";
import { ExamStructureView } from "../components/exam-structure-view";
import { EXAM_ID } from "./fake-exams-server";
import { boot, openStructure, wireBlock, wirePart, wireSection, type Wire } from "./subject-form-harness";

vi.mock(import("@/features/content/api"), async (importOriginal) => {
  const actual = await importOriginal();
  const { getContentReferenceFixture: getContentReference } = await import("@/test/fixtures/content-reference");
  return { ...actual, getContentReference, defaultContentApiDeps: { getContentReference } };
});

const routerMock = vi.hoisted(() => ({ push: vi.fn() }));
vi.mock("next/navigation", () => ({ useRouter: () => routerMock }));

afterEach(() => routerMock.push.mockReset());

function sectionWire(subjectCode: string, extraBlock: Wire = {}): Wire {
  return wireSection(
    "sec-1",
    subjectCode,
    [
      wireBlock("b-1", { name: "Trắc nghiệm độc lập", questionType: "SINGLE_CHOICE", questionCount: 14, ...extraBlock }),
      wireBlock("b-2", { name: "Câu chùm", questionType: "QUESTION_SET", setCount: 1, setSize: 3, questionCount: 3 }),
    ],
    { questionCount: 17 },
  );
}

/**
 * UNI-3109: Kiểm đồng nhất khung thẻ + đánh số theo thứ tự hiển thị, bỏ dòng Tóm tắt theo định dạng
 * và bỏ nhánh Mạch kiến thức / Đã phân bổ MAPID riêng của Sử/Địa trên cả 10 dạng đề + bài ôn + MD.
 */
describe("UNI-3109: đồng nhất bước 2 Cấu trúc đề trên cả 10 dạng đề", () => {
  const TEN_EXAM_CASES = [
    ["HSA", "TOAN", "MATRIX", true],
    ["HSA", "DIA", "MATRIX", false],
    ["HSA", "SU", "MATRIX", false],
    ["HSA", "VAN", "ROWS", false],
    ["QDA", "TOAN", "MATRIX", true],
    ["QDA", "DIA", "MATRIX", false],
    ["QDA", "ANH", "ROWS", false],
    ["BCA", "TOAN", "MATRIX", true],
    ["BCA", "SU", "MATRIX", false],
    ["BCA", "ANH", "MATRIX", false],
    ["BCA", "VAN", "ROWS", false],
    ["VACT", "TOAN", "MATRIX", true],
    ["VACT", "ANH", "MATRIX", false],
    ["VACT", "VIETNAMESE", "MATRIX", false],
    ["SP2E", "TOAN", "MATRIX", true],
    ["SP2E", "DIA", "MATRIX", false],
    ["SP2E", "VAN", "ROWS", false],
    ["SPT", "LY", "MATRIX", true],
    ["SPT", "SU", "MATRIX", false],
    ["SPT", "ANH", "ROWS", false],
    ["THPTQG", "TOAN", "MATRIX", true],
    ["THPTQG", "ECON_LAW", "MATRIX", false],
    ["THPTQG", "VAN", "ROWS", false],
    ["HSCA", "TOAN", "MATRIX", true],
    ["HSCA", "ANH", "ROWS", false],
    ["VSAT", "TOAN", "ROWS", false],
    ["VSAT", "DIA", "ROWS", false],
    ["TSA", "TOAN", "MATRIX", true],
    ["TSA", "VAN", "MATRIX", false],
  ] as const;

  it.each(TEN_EXAM_CASES)(
    "%s:%s (%s) dùng tiêu đề trong khung đánh số 1-2-3 nhất quán, không còn Tóm tắt theo định dạng hay nhánh Mạch kiến thức riêng",
    async (kind, subject, form, showsGrade) => {
      boot({ kind, parts: [wirePart([sectionWire(subject)])] });
      const view = openStructure("?section=sec-1");
      try {
        if (form === "MATRIX") {
          const h1 = await screen.findByRole("heading", { level: 3, name: "Cấu trúc thành phần câu hỏi" });
          const h2 = screen.getByRole("heading", { level: 3, name: "Phạm vi kiến thức" });
          const h3 = screen.getByRole("heading", { level: 3, name: showsGrade ? "Khối lớp và độ khó" : "Độ khó" });

          const card1 = h1.closest("section")!;
          const card2 = h2.closest("section")!;
          const card3 = h3.closest("section")!;
          expect(card1.className).toContain("rounded-lg border border-border bg-surface");
          expect(card2.className).toContain("rounded-lg border border-border bg-surface");
          expect(card3.className).toContain("rounded-lg border border-border bg-surface");

          // Huy hiệu số thứ tự nằm cùng hàng tiêu đề bên trong khung.
          expect(h1.previousElementSibling?.textContent).toBe("1");
          expect(h2.previousElementSibling?.textContent).toBe("2");
          expect(h3.previousElementSibling?.textContent).toBe("3");

          if (showsGrade) {
            const h3a = screen.getByRole("heading", { level: 4, name: "Khối lớp" });
            const h3b = screen.getByRole("heading", { level: 4, name: "Độ khó" });
            expect(h3a.previousElementSibling?.textContent).toBe("3A");
            expect(h3b.previousElementSibling?.textContent).toBe("3B");
          } else {
            expect(screen.queryByRole("heading", { level: 4, name: "Khối lớp" })).not.toBeInTheDocument();
            expect(screen.queryByRole("heading", { level: 4, name: "Độ khó" })).not.toBeInTheDocument();
          }

          expect(screen.queryByText(/Tóm tắt theo định dạng/)).not.toBeInTheDocument();
          expect(screen.queryByTestId("hsa-strand-section")).not.toBeInTheDocument();
          expect(screen.queryByTestId("hsa-mapid-allocation")).not.toBeInTheDocument();
        } else {
          const h1 = await screen.findByRole("heading", { level: 3, name: "Các dòng lấy câu" });
          const h2 = screen.getByRole("heading", { level: 3, name: "Phạm vi kiến thức" });
          const refDetails = document.querySelector<HTMLElement>("[data-reference-block]")!;
          const refSummary = refDetails.querySelector("summary")!;

          expect(h1.closest("section")!.className).toContain("rounded-lg border border-border bg-surface");
          expect(h2.closest("section")!.className).toContain("rounded-lg border border-border bg-surface");
          expect(refDetails.className).toContain("rounded-lg border border-border bg-surface");

          expect(h1.previousElementSibling?.textContent).toBe("1");
          expect(h2.previousElementSibling?.textContent).toBe("2");
          expect(refSummary.querySelector('[aria-hidden="true"]')?.textContent).toBe("3");
        }
      } finally {
        view.unmount();
      }
    },
  );

  it("thiết lập đầy đủ (MD) cũng đặt tiêu đề trong khung có số 1-2", async () => {
    boot({ kind: "HSA", parts: [wirePart([sectionWire("TOAN", { tagCodes: ["MD_ONLY"] })])] });
    openStructure("?section=sec-1");
    const h1 = await screen.findByRole("heading", { level: 3, name: "Chỉ tiêu cấp môn" });
    const h2 = screen.getByRole("heading", { level: 3, name: "Nhóm lấy câu" });
    expect(h1.closest("section")!.className).toContain("rounded-lg border border-border bg-surface");
    expect(h2.closest("section")!.className).toContain("rounded-lg border border-border bg-surface");
    expect(h1.previousElementSibling?.textContent).toBe("1");
    expect(h2.previousElementSibling?.textContent).toBe("2");
  });

  it("bản tiếng Anh của DS và MT không lọt chữ Việt ở tiêu đề khung 1-2-3", async () => {
    const vnRe = /[àáảãạăắằẳẵặâấầẩẫậđèéẻẽẹêếềểễệìíỉĩịòóỏõọôốồổỗộơớờởỡợùúủũụưứừửữựỳýỷỹỵ]/i;
    boot({ kind: "VSAT", parts: [wirePart([sectionWire("TOAN")])] });
    window.history.replaceState(null, "", `/exams/${EXAM_ID}/structure?section=sec-1`);
    renderWithProviders(<ExamStructureView examId={EXAM_ID} />, { locale: "en", messages: en });
    const h1 = await screen.findByRole("heading", { level: 3, name: "Question rows" });
    const h2 = screen.getByRole("heading", { level: 3, name: "Knowledge scope" });
    const refSummary = document.querySelector<HTMLElement>("[data-reference-block] summary")!;
    expect(h1.textContent).not.toMatch(vnRe);
    expect(h2.textContent).not.toMatch(vnRe);
    expect(refSummary.textContent).not.toMatch(vnRe);
  });
});
