import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { renderWithProviders } from "@/test/render";
import { QuestionBodyView } from "../components/question-detail-body";
import { QuestionEditorView } from "../components/question-editor-view";
import { renderEn, rich, seedQuestion, storedQuestion } from "./editor-test-kit";

const navigation = vi.hoisted(() => ({ push: vi.fn() }));
vi.mock("next/navigation", () => ({
  usePathname: () => "/questions/new",
  useRouter: () => ({ push: navigation.push, replace: vi.fn(), back: vi.fn(), refresh: vi.fn(), prefetch: vi.fn() }),
}));

beforeEach(() => {
  navigation.push.mockReset();
});

function seedEssay(gradingGuide: string) {
  return seedQuestion("ESSAY", (values) => {
    values.body.gradingGuide = gradingGuide;
  });
}

describe("trinh soan Tu luan: ty trong tieu chi (R-6, E-17) va khong con diem cau (UNI-3061)", () => {
  it("hien nhan Weight va goi y ty trong o tieng Anh; khong hien diem toi da hay o Points", async () => {
    const user = userEvent.setup();
    const id = await seedEssay("Guide");
    renderEn(<QuestionEditorView mode="edit" questionId={id} />);
    expect(await screen.findByText("Graded by hand")).toBeInTheDocument();
    expect(screen.queryByText(/^Maximum/)).not.toBeInTheDocument();
    expect(screen.queryByRole("textbox", { name: /^Points/ })).not.toBeInTheDocument();
    expect(
      screen.getByText(
        "Weight sets each criterion's share of the question score. In an exam, a criterion's maximum score = question points × weight ÷ total weight.",
      ),
    ).toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: "Add criterion" }));
    expect(screen.getByText("Weight")).toBeInTheDocument();
    const weightInput = screen.getByRole("textbox", { name: "Criterion 1 weight" });
    await user.type(weightInput, "1.5");
    expect(screen.getByText("Total weight 1.5")).toBeInTheDocument();
  });

  it("hien nhan Ty trong va dung nguyen van goi y R-6 o tieng Viet", async () => {
    const user = userEvent.setup();
    const id = await seedEssay("Huong dan");
    renderWithProviders(<QuestionEditorView mode="edit" questionId={id} />);
    expect(await screen.findByText("Chấm tay")).toBeInTheDocument();
    expect(
      screen.getByText(
        "Tỷ trọng quyết định phần điểm của mỗi tiêu chí. Khi câu vào bài, điểm tối đa của tiêu chí = điểm câu trong bài × tỷ trọng ÷ tổng tỷ trọng.",
      ),
    ).toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: "Thêm tiêu chí" }));
    expect(screen.getByText("Tỷ trọng")).toBeInTheDocument();
    const weightInput = screen.getByRole("textbox", { name: "Tỷ trọng tiêu chí 1" });
    await user.type(weightInput, "2");
    expect(screen.getByText("Tổng tỷ trọng 2")).toBeInTheDocument();
  });

  it("chi tiet cau tu luan ghi ty trong, khong ghi diem o ca vi va en", async () => {
    const id = await seedQuestion("ESSAY", (values) => {
      values.body.gradingGuide = "<p>Huong dan</p>";
      values.body.rubric = [
        { id: "r1", description: "<p>Mo bai</p>", points: "1" },
        { id: "r2", description: "<p>Than bai</p>", points: "2,5" },
      ];
    });
    const question = storedQuestion(id);

    const viewVi = renderWithProviders(<QuestionBodyView question={question} />);
    const rubricVi = screen.getByRole("list");
    expect(within(rubricVi).getByText("Tỷ trọng 1")).toBeInTheDocument();
    expect(within(rubricVi).getByText("Tỷ trọng 2,5")).toBeInTheDocument();
    expect(within(rubricVi).queryByText(/điểm/i)).not.toBeInTheDocument();
    viewVi.unmount();

    renderEn(<QuestionBodyView question={question} />);
    const rubricEn = screen.getByRole("list");
    expect(within(rubricEn).getByText("Weight 1")).toBeInTheDocument();
    expect(within(rubricEn).getByText("Weight 2.5")).toBeInTheDocument();
    expect(within(rubricEn).queryByText(/points?/i)).not.toBeInTheDocument();
  });
});

describe("trinh soan Tu luan: huong dan cham bat buoc", () => {
  it("de trong hoac chi co khoang trang thi chan luu va danh dau o; nhap xong luu duoc khong can tieu chi", async () => {
    const user = userEvent.setup();
    const id = await seedEssay("Cho diem theo y");
    renderEn(<QuestionEditorView mode="edit" questionId={id} />);
    const guide = await screen.findByRole("textbox", { name: /^Grading guide/ });
    expect(rich(guide).text).toBe("Cho diem theo y");
    expect(guide).toHaveAttribute("aria-required", "true");

    rich(guide).set("<p>   </p>");
    await user.click(screen.getByRole("button", { name: "Save question" }));
    expect(await screen.findByText("Enter the grading guide.")).toBeInTheDocument();
    expect(guide).toHaveAttribute("aria-invalid", "true");
    await waitFor(() => expect(guide).toHaveFocus());
    expect(navigation.push).not.toHaveBeenCalled();
    expect(storedQuestion(id).body).toMatchObject({ gradingGuide: "Cho diem theo y" });

    rich(guide).set("<p>Diem noi dung 1, trinh bay 1</p>");
    await user.click(screen.getByRole("button", { name: "Save question" }));
    await waitFor(() => expect(navigation.push).toHaveBeenCalledWith(`/questions/${id}`));
    // Tiêu chí chấm là tùy chọn (D20): không có tiêu chí vẫn lưu được; câu không mang điểm (UNI-3061).
    expect(storedQuestion(id)).not.toHaveProperty("points");
    expect(storedQuestion(id)).toMatchObject({
      body: { type: "ESSAY", gradingGuide: "<p>Diem noi dung 1, trinh bay 1</p>", rubric: [], wordLimit: null },
    });
  });

  it("cau tu luan moi: luu nhap khi chua co huong dan cham bao loi ngay tai o", async () => {
    const user = userEvent.setup();
    renderEn(<QuestionEditorView mode="create" type="ESSAY" />);
    expect(await screen.findByText("Graded by hand")).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Save draft" }));
    expect(await screen.findByText("Enter the grading guide.")).toBeInTheDocument();
    expect(screen.getByRole("textbox", { name: /^Grading guide/ })).toHaveAttribute("aria-invalid", "true");
    expect(navigation.push).not.toHaveBeenCalled();
  });

  it("so chu goi y khong phai so nguyen duong thi bao loi, de trong thi khong gioi han", async () => {
    const user = userEvent.setup();
    const id = await seedEssay("Cho diem theo y");
    renderEn(<QuestionEditorView mode="edit" questionId={id} />);
    const limit = await screen.findByRole("textbox", { name: /^Suggested length/ });
    await user.type(limit, "abc");
    await user.click(screen.getByRole("button", { name: "Save question" }));
    expect(await screen.findByText("The length must be a whole number greater than 0.")).toBeInTheDocument();
    expect(navigation.push).not.toHaveBeenCalled();

    await user.clear(limit);
    await user.type(limit, "500");
    await user.click(screen.getByRole("button", { name: "Save question" }));
    await waitFor(() => expect(navigation.push).toHaveBeenCalled());
    expect(storedQuestion(id).body).toMatchObject({ wordLimit: 500 });
  });
});
