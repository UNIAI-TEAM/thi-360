import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it, vi } from "vitest";
import en from "@/messages/en.json";
import { renderWithProviders } from "@/test/render";
import { questionTabFromPathname } from "../components/question-detail-layout";
import { QuestionPreviewView } from "../preview/question-preview-view";
import type { QuestionDetail } from "../types";
import { withQuestionsServer } from "./api-fixtures";

vi.mock("next/navigation", () => ({
  usePathname: () => "/questions/q-0001/preview",
  useRouter: () => ({ push: vi.fn(), replace: vi.fn(), back: vi.fn(), refresh: vi.fn(), prefetch: vi.fn() }),
}));

const fakeQuestions = withQuestionsServer();

beforeEach(() => window.history.replaceState(null, "", "/"));

const grade = () => screen.getByRole("button", { name: "Chấm thử" });

describe("xem trước câu hỏi", () => {
  it("tab Xem trước có đường dẫn riêng", () => {
    expect(questionTabFromPathname("/questions/q-1/preview")).toBe("preview");
  });

  it("chọn sai rồi đúng: chấm thử cho điểm cả câu và chỉ lộ đáp án sau khi chấm", async () => {
    renderWithProviders(<QuestionPreviewView questionId="q-0001" />);
    expect(await screen.findByRole("group", { name: "Xem trước trên trình duyệt máy tính" })).toBeInTheDocument();
    expect(screen.getByText(/Chọn, đổi hoặc bỏ trống đáp án/)).toBeInTheDocument();
    expect(screen.queryByText("Đáp án đúng")).not.toBeInTheDocument();

    await userEvent.click(screen.getByRole("radio", { name: /^A\.\s*1$/ }));
    await userEvent.click(grade());
    expect(screen.getByText("Sai", { selector: "span" })).toBeInTheDocument();
    expect(screen.getByText("Đáp án đúng")).toBeInTheDocument();
    expect(screen.getByText("Bạn chọn sai")).toBeInTheDocument();
    expect(screen.getByText(/^0\s*\/\s*1/)).toBeInTheDocument();

    // Đổi đáp án thì kết quả cũ biến mất tới lần chấm sau.
    await userEvent.click(screen.getByRole("radio", { name: /^B\.\s*2/ }));
    expect(screen.queryByText("Đáp án đúng")).not.toBeInTheDocument();
    await userEvent.click(grade());
    expect(screen.getByText("Đúng hết")).toBeInTheDocument();
    expect(screen.getByText(/^1\s*\/\s*1/)).toBeInTheDocument();
  });

  it("bỏ trống: chấm thử báo Bỏ trống, 0 điểm", async () => {
    renderWithProviders(<QuestionPreviewView questionId="q-0001" />);
    await screen.findByRole("group", { name: "Xem trước trên trình duyệt máy tính" });
    await userEvent.click(grade());
    expect(screen.getAllByText("Bỏ trống").length).toBeGreaterThan(0);
    expect(screen.getByText(/^0\s*\/\s*1/)).toBeInTheDocument();
  });

  it("đổi giữa khung web và khung điện thoại", async () => {
    renderWithProviders(<QuestionPreviewView questionId="q-0001" />);
    const web = await screen.findByRole("group", { name: "Xem trước trên trình duyệt máy tính" });
    expect(web).toHaveAttribute("data-device", "web");
    await userEvent.click(screen.getByRole("tab", { name: "Điện thoại" }));
    const phone = await screen.findByRole("group", { name: "Xem trước trên màn hình điện thoại" });
    expect(phone).toHaveAttribute("data-device", "phone");
    expect(within(phone).getByText("Tính giới hạn lim (2n + 1)/(n + 3).")).toBeInTheDocument();
  });

  it("Đúng/Sai theo bảng: một ý đúng, một ý sai, một ý bỏ trống cho điểm theo số ý đúng", async () => {
    renderWithProviders(<QuestionPreviewView questionId="q-0005" />);
    await screen.findByRole("group", { name: "Xem trước trên trình duyệt máy tính" });
    const a = screen.getByRole("group", { name: "Ý a" });
    const b = screen.getByRole("group", { name: "Ý b" });
    await userEvent.click(within(a).getByRole("radio", { name: "Đúng" }));
    await userEvent.click(within(b).getByRole("radio", { name: "Đúng" }));
    await userEvent.click(grade());

    const panel = screen.getByRole("heading", { name: "Kết quả chấm thử" }).closest("div")!;
    expect(within(panel).getByText("Đúng một phần")).toBeInTheDocument();
    expect(within(panel).getByText(/^0,33\s*\/\s*1/)).toBeInTheDocument();
    const rows = within(panel).getAllByRole("listitem").map((item) => item.textContent);
    expect(rows[0]).toContain("Ý a");
    expect(rows[0]).toContain("Đúng");
    expect(rows[1]).toContain("Sai");
    expect(rows[2]).toContain("Bỏ trống");
  });

  it("Ghép đôi: điểm theo từng cặp đúng, lựa chọn đã dùng không chọn lại được khi mỗi lựa chọn dùng một lần", async () => {
    renderWithProviders(<QuestionPreviewView questionId="q-0009" />);
    await screen.findByRole("group", { name: "Xem trước trên trình duyệt máy tính" });
    const card = (text: string) => screen.queryByRole("button", { name: new RegExp(`^Lựa chọn.*${text}`) });
    const slot = (number: number) => screen.getByRole("button", { name: new RegExp(`^Mục ${number},`) });
    expect(await screen.findByRole("region", { name: "Khay lựa chọn" })).toBeInTheDocument();
    expect(screen.getByText(/mỗi lựa chọn chỉ dùng một lần/i)).toBeInTheDocument();

    await userEvent.click(card("sin x")!);
    await userEvent.click(slot(1));
    expect(card("sin x")).toBeNull();
    await userEvent.click(card("ln")!);
    await userEvent.click(slot(2));
    await userEvent.click(grade());

    expect(await screen.findByText(/^0,67\s*\/\s*2/)).toBeInTheDocument();
    // Nhãn và nội dung lựa chọn là hai phần tử (nội dung dựng qua RichTextView để hiện công thức, UNI-2920).
    const keys = screen.getAllByText("Ghép đúng với:").map((label) => label.parentElement?.textContent);
    expect(keys).toContain("Ghép đúng với:eˣ + C");
  });

  it("Điền khuyết: chấm từng ô theo đáp án của chính ô", async () => {
    const base = fakeQuestions.require("q-0004");
    const cloze: QuestionDetail = {
      ...base,
      id: "q-cloze",
      type: "CLOZE",
      points: 1.5,
      content: "",
      body: {
        type: "CLOZE",
        passage: "Thủ đô là [[b1]] của nước [[b2]].",
        blanks: [
          { id: "b1", answers: ["Hà Nội"], points: 1 },
          { id: "b2", answers: ["Việt Nam", "VN"], points: 0.5 },
        ],
      },
    };
    fakeQuestions.insert(cloze);
    renderWithProviders(<QuestionPreviewView questionId="q-cloze" />);
    await screen.findByRole("group", { name: "Xem trước trên trình duyệt máy tính" });

    await userEvent.type(await screen.findByRole("textbox", { name: "Ô 1" }), "  hà   nội ");
    await userEvent.type(screen.getByRole("textbox", { name: "Ô 2" }), "Lào");
    await userEvent.click(grade());

    const panel = screen.getByRole("heading", { name: "Kết quả chấm thử" }).closest("div")!;
    expect(within(panel).getByText("Đúng một phần")).toBeInTheDocument();
    expect(within(panel).getByText(/^1\s*\/\s*1,5/)).toBeInTheDocument();
    expect(screen.getByText("Đáp án chuẩn: Việt Nam / VN")).toBeInTheDocument();
  });

  function insertCloze(passage: string, points: number): QuestionDetail {
    const cloze: QuestionDetail = {
      ...fakeQuestions.require("q-0004"),
      id: "q-cloze-pad",
      type: "CLOZE",
      points,
      content: "",
      body: { type: "CLOZE", passage, blanks: [{ id: "b1", answers: ["Hà Nội"], points }] },
    };
    fakeQuestions.insert(cloze);
    return cloze;
  }

  it("Điền khuyết nhập từ tệp có mã ô viết `[[ b1 ]]`: ô vẫn nhập và chấm được như `[[b1]]`", async () => {
    insertCloze("Thủ đô là [[ b1 ]].", 1);
    renderWithProviders(<QuestionPreviewView questionId="q-cloze-pad" />);
    await screen.findByRole("group", { name: "Xem trước trên trình duyệt máy tính" });

    const input = await screen.findByRole("textbox", { name: "Ô 1" });
    expect(input).toBeEnabled();
    await userEvent.type(input, "Hà Nội");
    await userEvent.click(grade());
    const panel = screen.getByRole("heading", { name: "Kết quả chấm thử" }).closest("div")!;
    expect(within(panel).getByText("Đúng hết")).toBeInTheDocument();
  });

  it("nội dung HTML hiển thị có định dạng, không lộ thẻ; chỗ trống nằm giữa dòng chữ có định dạng", async () => {
    insertCloze("<p>Thủ đô là <strong>[[b1]]</strong> của <em>Việt Nam</em>.</p>", 1);
    const { container } = renderWithProviders(<QuestionPreviewView questionId="q-cloze-pad" />);
    const input = await screen.findByRole("textbox", { name: "Ô 1" });

    expect(container.textContent).not.toContain("<p>");
    expect(container.querySelector("em")).toHaveTextContent("Việt Nam");
    expect(container.querySelector("strong")).toContainElement(input);
    await userEvent.type(input, "Hà Nội");
    await userEvent.click(grade());
    expect(within(screen.getByRole("heading", { name: "Kết quả chấm thử" }).closest("div")!).getByText("Đúng hết")).toBeInTheDocument();
  });

  it("điểm làm tròn nửa lên 2 chữ số: 1,125 hiện 1,13 (vi) và 1.13 (en)", async () => {
    insertCloze("Thủ đô là [[b1]].", 1.125);
    const viewVi = renderWithProviders(<QuestionPreviewView questionId="q-cloze-pad" />);
    await screen.findByRole("group", { name: "Xem trước trên trình duyệt máy tính" });
    await userEvent.click(screen.getByRole("button", { name: "Điền đáp án đúng" }));
    await userEvent.click(grade());
    expect(screen.getByText("1,13 / 1,13 điểm")).toBeInTheDocument();
    viewVi.unmount();

    renderWithProviders(<QuestionPreviewView questionId="q-cloze-pad" />, { locale: "en", messages: en });
    await screen.findByRole("group", { name: "Preview in a desktop browser" });
    await userEvent.click(screen.getByRole("button", { name: "Fill in correct answers" }));
    await userEvent.click(screen.getByRole("button", { name: "Try grading" }));
    expect(screen.getByText("1.13 / 1.13 points")).toBeInTheDocument();
  });

  it("câu con của Bộ câu hỏi và tiêu chí chấm: điểm 0,125 hiện 0,13 (vi) và 0.13 (en)", async () => {
    const essayBase = fakeQuestions.require("q-8001");
    if (essayBase.body.type !== "ESSAY") throw new Error("fixture body type changed");
    const essay: QuestionDetail = {
      ...essayBase,
      id: "q-tiny-essay",
      points: 0.125,
      body: { ...essayBase.body, rubric: [{ id: "r1", description: "Mở bài", points: 0.125 }] },
    };
    fakeQuestions.insert(essay);
    const set: QuestionDetail = {
      ...fakeQuestions.require("q-0027"),
      id: "q-tiny-set",
      points: 0.125,
      body: { type: "QUESTION_SET", passage: "Đọc.", blankNumberStart: 1, childIds: [essay.id] },
      children: [essay],
    };
    fakeQuestions.insert(set);

    const viewVi = renderWithProviders(<QuestionPreviewView questionId="q-tiny-set" />);
    await screen.findByRole("group", { name: "Xem trước trên trình duyệt máy tính" });
    expect(screen.getAllByText("0,13 điểm").length).toBeGreaterThan(0);
    expect(screen.queryByText(/0,125/)).not.toBeInTheDocument();
    await userEvent.type(screen.getByRole("textbox", { name: "Bài làm" }), "Mở bài ngắn");
    await userEvent.click(grade());
    const compare = await screen.findByRole("region", { name: "Đối chiếu với hướng dẫn chấm" });
    expect(within(compare).getByText("0,13 điểm")).toBeInTheDocument();
    viewVi.unmount();

    renderWithProviders(<QuestionPreviewView questionId="q-tiny-set" />, { locale: "en", messages: en });
    await screen.findByRole("group", { name: "Preview in a desktop browser" });
    expect(screen.getAllByText("0.13 points").length).toBeGreaterThan(0);
    await userEvent.type(screen.getByRole("textbox", { name: "Your answer" }), "Short opening");
    await userEvent.click(screen.getByRole("button", { name: "Try grading" }));
    const enCompare = await screen.findByRole("region", { name: "Compare with the grading guide" });
    expect(within(enCompare).getByText("0.13 points")).toBeInTheDocument();
  });

  it("Tự luận: không có điểm tự động, hiện Chờ chấm và bảng đối chiếu với hướng dẫn chấm và bài mẫu", async () => {
    renderWithProviders(<QuestionPreviewView questionId="q-8001" />);
    await screen.findByRole("group", { name: "Xem trước trên trình duyệt máy tính" });
    await userEvent.type(screen.getByRole("textbox", { name: "Bài làm" }), "Lòng biết ơn là gốc rễ");
    expect(screen.getByText(/^6 chữ/)).toBeInTheDocument();
    await userEvent.click(grade());

    const panel = screen.getByRole("heading", { name: "Kết quả chấm thử" }).closest("div")!;
    expect(within(panel).getByText("Chờ chấm", { selector: "span" })).toBeInTheDocument();
    expect(within(panel).getByText(/phần Tự luận do người chấm cho điểm/)).toBeInTheDocument();
    const compare = screen.getByRole("region", { name: "Đối chiếu với hướng dẫn chấm" });
    expect(within(compare).getByText("Lòng biết ơn là gốc rễ")).toBeInTheDocument();
    expect(within(compare).getByText(/Chấm theo các tiêu chí/)).toBeInTheDocument();
  });

  it("Bộ câu hỏi: điền đáp án đúng rồi chấm thử cho đúng hết, kèm kết quả từng câu con", async () => {
    renderWithProviders(<QuestionPreviewView questionId="q-0027" />);
    await screen.findByRole("group", { name: "Xem trước trên trình duyệt máy tính" });
    await userEvent.click(screen.getByRole("button", { name: "Điền đáp án đúng" }));
    await userEvent.click(grade());

    const panel = screen.getByRole("heading", { name: "Kết quả chấm thử" }).closest("div")!;
    expect(within(panel).getAllByText("Đúng hết")).toHaveLength(4);
    expect(within(panel).getByText(/^3\s*\/\s*3/)).toBeInTheDocument();
    expect(within(panel).getByText("Câu 3")).toBeInTheDocument();
  });

  it("Bộ câu hỏi chỉ có câu Tự luận đã điền: chấm thử báo Chờ chấm, không báo Sai", async () => {
    const essay = fakeQuestions.require("q-8001");
    const set: QuestionDetail = {
      ...fakeQuestions.require("q-0027"),
      id: "q-essay-set",
      points: essay.points,
      body: { type: "QUESTION_SET", passage: "Đọc đoạn trích.", blankNumberStart: 1, childIds: [essay.id] },
      children: [essay],
    };
    fakeQuestions.insert(set);
    renderWithProviders(<QuestionPreviewView questionId="q-essay-set" />);
    await screen.findByRole("group", { name: "Xem trước trên trình duyệt máy tính" });
    await userEvent.type(screen.getByRole("textbox", { name: "Bài làm" }), "Lòng biết ơn");
    await userEvent.click(grade());

    const panel = screen.getByRole("heading", { name: "Kết quả chấm thử" }).closest("div")!;
    expect(within(panel).getAllByText("Chờ chấm", { selector: "span" }).length).toBeGreaterThan(0);
    expect(within(panel).queryByText("Sai")).not.toBeInTheDocument();
  });

  it("tiếng Anh: không còn chữ tiếng Việt trong khung xem trước", async () => {
    renderWithProviders(<QuestionPreviewView questionId="q-0001" />, { locale: "en", messages: en });
    expect(await screen.findByRole("group", { name: "Preview in a desktop browser" })).toBeInTheDocument();
    await userEvent.click(screen.getByRole("radio", { name: /^A\.\s*1$/ }));
    await userEvent.click(screen.getByRole("button", { name: "Try grading" }));
    await waitFor(() => expect(screen.getByText("Wrong choice")).toBeInTheDocument());
    // Số ít khi điểm tối đa là 1 (ICU plural), không "1 points".
    expect(screen.getByText("0 / 1 point")).toBeInTheDocument();
    expect(screen.getByText("Trial grading result")).toBeInTheDocument();
    expect(screen.queryByText("Chấm thử")).not.toBeInTheDocument();
  });
});
