import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { QuestionDetailContent } from "../components/question-detail-content";
import { QuestionDetailLayout } from "../components/question-detail-layout";
import { QuestionEditorView } from "../components/question-editor-view";
import { renderEn, rich } from "./editor-test-kit";

const navigation = vi.hoisted(() => ({ pathname: "/questions/new", push: vi.fn() }));
vi.mock("next/navigation", () => ({
  usePathname: () => navigation.pathname,
  useRouter: () => ({ push: navigation.push, replace: vi.fn(), back: vi.fn(), refresh: vi.fn(), prefetch: vi.fn() }),
}));

beforeEach(() => {
  window.history.replaceState(null, "", "/");
  navigation.push.mockReset();
});

describe("soan cau Tu luan", () => {
  it("tieu chi tuy chon, chi hien tong diem tieu chi, khong so voi diem cau (UNI-3061); huong dan cham bat buoc", async () => {
    const user = userEvent.setup();
    renderEn(<QuestionEditorView mode="create" type="ESSAY" />);
    const section = (await screen.findByRole("heading", { name: "Grading guide" })).closest("section");
    if (!section) throw new Error("no grading section");
    expect(within(section).getByText("Graded by hand")).toBeInTheDocument();
    // Tiêu chí chấm là tùy chọn (D20): biểu mẫu mới chưa có tiêu chí, hướng dẫn chấm là bắt buộc.
    expect(within(section).queryByText(/Total weight/)).not.toBeInTheDocument();

    await user.click(within(section).getByRole("button", { name: "Add criterion" }));
    const first = within(section).getByRole("textbox", { name: "Criterion 1 description" });
    expect(first).toHaveFocus();
    rich(first).set("<p>Lap luan</p>");
    await user.type(within(section).getByRole("textbox", { name: "Criterion 1 weight" }), "0,5");
    expect(within(section).getByText("Total weight 0.5")).toBeInTheDocument();
    expect(screen.queryByRole("textbox", { name: /^Points/ })).not.toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: "Save draft" }));
    expect(await screen.findByText("Enter the grading guide.")).toBeInTheDocument();
    expect(screen.queryByText(/must add up/)).not.toBeInTheDocument();
    expect(navigation.push).not.toHaveBeenCalled();
  });

  it("xoa tieu chi va doi thu tu bang nut", async () => {
    const user = userEvent.setup();
    renderEn(<QuestionEditorView mode="edit" questionId="q-8001" />);
    const first = await screen.findByRole("textbox", { name: "Criterion 1 description" });
    expect(rich(first).text).toBe("Đảm bảo hình thức đoạn văn khoảng 200 chữ");
    await user.click(screen.getByRole("button", { name: "Move criterion 1 down" }));
    expect(rich(screen.getByRole("textbox", { name: "Criterion 2 description" })).text).toBe(
      "Đảm bảo hình thức đoạn văn khoảng 200 chữ",
    );
    await user.click(screen.getByRole("button", { name: "Delete criterion 4" }));
    expect(screen.queryByRole("textbox", { name: "Criterion 4 description" })).not.toBeInTheDocument();
    expect(screen.getByText(/^Total weight \d/)).toBeInTheDocument();
  });
});

describe("cau hoi khong con cach cham (UNI-3061, UNI-3077)", () => {
  it("Dung/Sai khong co cach cham, bang diem hay o Diem", async () => {
    renderEn(<QuestionEditorView mode="create" type="TRUE_FALSE" />);
    expect(await screen.findByRole("button", { name: "Add statement" })).toBeInTheDocument();
    expect(screen.queryByRole("radio", { name: /By number of correct statements/ })).not.toBeInTheDocument();
    expect(screen.queryByRole("group", { name: "Score by number of correct statements" })).not.toBeInTheDocument();
    expect(screen.queryByRole("textbox", { name: /^Points/ })).not.toBeInTheDocument();
  });

  it("cau nhieu dap an khong con chon cach cham", async () => {
    renderEn(<QuestionEditorView mode="create" type="MULTIPLE_CHOICE" />);
    expect(await screen.findByRole("combobox", { name: "Competency" })).toBeInTheDocument();
    expect(screen.queryByRole("group", { name: "Scoring" })).not.toBeInTheDocument();
    expect(screen.queryByRole("radio", { name: "Partial credit" })).not.toBeInTheDocument();
  });

  it("phan loai co o nang luc", async () => {
    renderEn(<QuestionEditorView mode="create" type="SINGLE_CHOICE" />);
    expect(await screen.findByRole("combobox", { name: "Competency" })).toHaveTextContent("None");
  });
});

describe("chi tiet cau Tu luan va Dung/Sai", () => {
  it("hien nhan Cham tay, tieu chi cham va bai lam mau", async () => {
    navigation.pathname = "/questions/q-8001";
    renderEn(
      <QuestionDetailLayout questionId="q-8001">
        <QuestionDetailContent questionId="q-8001" />
      </QuestionDetailLayout>,
    );
    expect(await screen.findByRole("heading", { level: 1, name: "Question CH-008001" })).toBeInTheDocument();
    expect((await screen.findAllByText("Graded by hand")).length).toBeGreaterThanOrEqual(2);
    expect(screen.getByText("Rubric")).toBeInTheDocument();
    expect(screen.getByText("Triển khai vấn đề: lí lẽ rõ ràng, dẫn chứng phù hợp")).toBeInTheDocument();
    expect(screen.getByText("Sample answer")).toBeInTheDocument();
    expect(screen.getByText("about 200 words")).toBeInTheDocument();
    expect(screen.queryByText(/Maximum \d+ points/)).not.toBeInTheDocument();
  });

  it("Dung/Sai khong hien bang diem (UNI-3061)", async () => {
    navigation.pathname = "/questions/q-8004";
    renderEn(<QuestionDetailContent questionId="q-8004" />);
    expect((await screen.findAllByText("True")).length).toBeGreaterThan(0);
    expect(screen.queryByText("Score by number of correct statements")).not.toBeInTheDocument();
    expect(screen.queryByText("4 correct")).not.toBeInTheDocument();
  });

  it("hien nang luc o thong tin", async () => {
    navigation.pathname = "/questions/q-8008";
    renderEn(<QuestionDetailContent questionId="q-8008" />);
    expect(await screen.findByText("Competency")).toBeInTheDocument();
    expect(await screen.findByText("Mathematical competence")).toBeInTheDocument();
  });
});
