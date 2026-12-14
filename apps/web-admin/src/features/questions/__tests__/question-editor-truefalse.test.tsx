import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { FormProvider, useForm } from "react-hook-form";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { emptyEditorValues, type QuestionEditorValues } from "../editor-form";
import { useEditorError } from "../components/question-editor-shared";
import { QuestionEditorView } from "../components/question-editor-view";
import { renderEn, seedQuestion, storedQuestion } from "./editor-test-kit";

const navigation = vi.hoisted(() => ({ push: vi.fn() }));
vi.mock("next/navigation", () => ({
  usePathname: () => "/questions/new",
  useRouter: () => ({ push: navigation.push, replace: vi.fn(), back: vi.fn(), refresh: vi.fn(), prefetch: vi.fn() }),
}));

beforeEach(() => {
  navigation.push.mockReset();
});

/** Câu 4 ý. Câu không mang điểm (UNI-3061) và không mang cách chấm (UNI-3077). */
function seedTrueFalse() {
  return seedQuestion("TRUE_FALSE", (values) => {
    values.body.statements = ["a", "b", "c", "d"].map((letter, index) => ({
      id: `s${index + 1}`,
      content: `Mệnh đề ${letter}`,
      answer: index % 2 === 0 ? "TRUE" : "FALSE",
    }));
  });
}

/** Thân câu Đúng/Sai đã lưu không còn cách chấm, điểm ý hay bảng điểm. */
function expectNoScoring(body: unknown) {
  expect(body).not.toHaveProperty("scoringMethod");
  expect(body).not.toHaveProperty("scoreTable");
  const statements = (body as { statements: object[] }).statements;
  expect(statements.every((statement) => !("points" in statement))).toBe(true);
}

describe("trinh soan Dung/Sai khong co cach cham hay diem (UNI-3061, UNI-3077)", () => {
  it("khong hien cach cham, bang diem hay o diem tung y; luu chi gui cac y", async () => {
    const user = userEvent.setup();
    const id = await seedTrueFalse();
    renderEn(<QuestionEditorView mode="edit" questionId={id} />);
    expect(await screen.findByRole("button", { name: "Add statement" })).toBeInTheDocument();
    expect(screen.queryByRole("radio", { name: "By number of correct statements" })).not.toBeInTheDocument();
    expect(screen.queryByRole("radio", { name: "Points per statement" })).not.toBeInTheDocument();
    expect(screen.queryByRole("textbox", { name: /points/ })).not.toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: "Save question" }));
    await waitFor(() => expect(navigation.push).toHaveBeenCalledWith(`/questions/${id}`));
    expectNoScoring(storedQuestion(id).body);
  });

  it("them y: luu du 5 y, khong mang diem", async () => {
    const user = userEvent.setup();
    const id = await seedTrueFalse();
    renderEn(<QuestionEditorView mode="edit" questionId={id} />);
    await user.click(await screen.findByRole("button", { name: "Add statement" }));
    const fifth = screen.getByRole("textbox", { name: "Statement e text" });
    expect(fifth).toHaveFocus();
    await user.type(fifth, "Mệnh đề e");
    await user.click(within(screen.getByRole("group", { name: "Answer for statement e" })).getByRole("radio", { name: "True" }));

    await user.click(screen.getByRole("button", { name: "Save question" }));
    await waitFor(() => expect(navigation.push).toHaveBeenCalledWith(`/questions/${id}`));
    expect((storedQuestion(id).body as { statements: object[] }).statements).toHaveLength(5);
    expectNoScoring(storedQuestion(id).body);
  });

  it("y chua chon Dung/Sai thi chan luu", async () => {
    const user = userEvent.setup();
    const id = await seedTrueFalse();
    renderEn(<QuestionEditorView mode="edit" questionId={id} />);
    await user.click(await screen.findByRole("button", { name: "Add statement" }));
    await user.type(screen.getByRole("textbox", { name: "Statement e text" }), "Mệnh đề e");
    await user.click(screen.getByRole("button", { name: "Save question" }));
    expect(await screen.findByText("Choose True or False for this statement.")).toBeInTheDocument();
    expect(navigation.push).not.toHaveBeenCalled();
  });

  it("useEditorError dùng câu dự phòng khi khóa lỗi không tồn tại trong file dịch", async () => {
    function Harness() {
      const form = useForm<QuestionEditorValues>({
        defaultValues: emptyEditorValues("TRUE_FALSE"),
        errors: {
          body: {
            statements: [
              {
                answer: {
                  type: "invalid_value",
                  message: 'Invalid option: expected one of ""|"TRUE"|"FALSE"',
                },
              },
            ],
          },
        } as never,
      });
      return (
        <FormProvider {...form}>
          <ErrorProbe />
        </FormProvider>
      );
    }
    function ErrorProbe() {
      const message = useEditorError("body.statements.0.answer");
      return <p data-testid="probe">{message}</p>;
    }
    renderEn(<Harness />);
    const probe = await screen.findByTestId("probe");
    expect(probe.textContent).not.toContain("Invalid option");
    expect(probe.textContent).not.toContain("questions.editor.errors");
    expect(probe.textContent?.trim().length).toBeGreaterThan(0);
  });
});
