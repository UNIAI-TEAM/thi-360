import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { useEffect, useState } from "react";
import { describe, expect, it } from "vitest";
import en from "@/messages/en.json";
import { renderWithProviders } from "@/test/render";
import { emptyAnswer, gradePreview, type PreviewAnswer } from "../preview/grading";
import { QuestionPlayer } from "../preview/question-player";
import type { QuestionDetail } from "../types";
import { withQuestionsServer } from "./api-fixtures";

const fakeQuestions = withQuestionsServer();

function matching(id: string, reuseRight: boolean): QuestionDetail {
  const base = fakeQuestions.require("q-0009");
  if (base.body.type !== "MATCHING") throw new Error("q-0009 phải là câu Ghép đôi");
  return {
    ...base,
    id,
    points: 2,
    content: `<p>Stem ${id}</p>`,
    body: {
      ...base.body,
      left: [1, 2].map((n) => ({ id: `${id}-l${n}`, content: `<p>Left ${n}</p>` })),
      right: [1, 2, 3].map((n) => ({ id: `${id}-r${n}`, content: `<p>Right ${n}</p>` })),
      pairs: [1, 2].map((n) => ({ leftId: `${id}-l${n}`, rightId: `${id}-r${reuseRight ? 1 : n}`, points: 1 })),
      reuseRight,
    },
  };
}

let latest: PreviewAnswer;

function Player({ question }: { question: QuestionDetail }) {
  const [answer, setAnswer] = useState(() => emptyAnswer(question));
  const [graded, setGraded] = useState(false);
  useEffect(() => {
    latest = answer;
  }, [answer]);
  return (
    <>
      <QuestionPlayer
        question={question}
        answer={answer}
        onChange={(next) => {
          setAnswer(next);
          setGraded(false);
        }}
        result={graded ? gradePreview(question, answer) : null}
      />
      <button type="button" onClick={() => setGraded(true)}>
        GRADE
      </button>
    </>
  );
}

const card = (id: string) => document.querySelector<HTMLElement>(`[data-matching-card="${id}"]`)!;
const slot = (id: string) => document.querySelector<HTMLElement>(`[data-matching-slot-button="${id}"]`)!;
const ready = () => screen.findAllByRole("region", { name: /^(Khay lựa chọn|Choice tray)$/ });

async function pair(rightId: string, leftId: string) {
  await userEvent.click(card(rightId));
  await userEvent.click(slot(leftId));
}

describe("QuestionPlayer: câu Ghép đôi dùng bảng kéo thả chung (T10 AC-2)", () => {
  it("ghép, thay, đổi chỗ, bỏ ghép giữ nguyên hình dạng picks; chấm đúng hết và một phần", async () => {
    const question = matching("m", false);
    renderWithProviders(<Player question={question} />);
    await ready();
    expect(screen.queryByRole("combobox")).toBeNull();

    await pair("m-r3", "m-l1");
    expect(latest).toEqual({ type: "MATCHING", picks: { "m-l1": "m-r3", "m-l2": null } });
    await pair("m-r1", "m-l1");
    expect(latest).toEqual({ type: "MATCHING", picks: { "m-l1": "m-r1", "m-l2": null } });
    await userEvent.click(screen.getByText("GRADE"));
    expect(gradePreview(question, latest)).toMatchObject({ earned: 1, state: "partial" });
    expect(screen.getByText("Mục 1").closest("li")).toHaveTextContent("Đúng");
    expect(screen.getByText("Mục 1").closest("li")).not.toHaveTextContent("Ghép đúng với:");
    expect(screen.getByText("Mục 2").closest("li")).toHaveTextContent(/Bỏ trống.*Ghép đúng với:.*Right 2/);

    await pair("m-r2", "m-l2");
    expect(screen.queryByText("Mục 1")).toBeNull();
    expect(gradePreview(question, latest)).toMatchObject({ earned: 2, state: "correct" });

    await userEvent.click(slot("m-l1"));
    await userEvent.click(slot("m-l2"));
    expect(latest).toEqual({ type: "MATCHING", picks: { "m-l1": "m-r2", "m-l2": "m-r1" } });
    expect(gradePreview(question, latest)).toMatchObject({ earned: 0, state: "wrong" });

    slot("m-l1").focus();
    await userEvent.keyboard("{Delete}");
    expect(latest).toEqual({ type: "MATCHING", picks: { "m-l1": null, "m-l2": "m-r1" } });
  });

  it("dùng lại lựa chọn: một thẻ ghép hai mục, thẻ vẫn ở khay", async () => {
    const question = matching("m", true);
    renderWithProviders(<Player question={question} />);
    await ready();
    await pair("m-r1", "m-l1");
    await pair("m-r1", "m-l2");
    expect(card("m-r1")).not.toBeNull();
    expect(gradePreview(question, latest)).toMatchObject({ earned: 2, state: "correct" });
  });

  it("câu con của chùm: ghép riêng từng câu, đúng tên vùng, không lặp tiêu đề và đề bài", async () => {
    const set: QuestionDetail = {
      ...fakeQuestions.require("q-0009"),
      id: "set",
      content: "<p>Passage</p>",
      type: "QUESTION_SET",
      body: { type: "QUESTION_SET", passage: "<p>Passage</p>" } as QuestionDetail["body"],
      children: [matching("c1", false), matching("c2", false)],
    };
    renderWithProviders(<Player question={set} />);
    await ready();
    await pair("c2-r2", "c2-l2");
    expect(latest).toMatchObject({
      type: "QUESTION_SET",
      children: {
        c1: { picks: { "c1-l1": null, "c1-l2": null } },
        c2: { picks: { "c2-l1": null, "c2-l2": "c2-r2" } },
      },
    });
    expect(screen.getAllByText("Stem c2")).toHaveLength(1);
    expect(screen.getByRole("region", { name: "Câu 2" })).toContainElement(slot("c2-l1"));
    const frameHeading = document.getElementById("c2-title")!;
    expect(frameHeading.closest("section")).toHaveClass("[&>div:first-child]:hidden");
    expect(frameHeading.closest("section")!.firstElementChild).toContainElement(frameHeading);
  });

  it("bản en không lẫn tiếng Việt", async () => {
    const { container } = renderWithProviders(<Player question={matching("m", false)} />, {
      locale: "en",
      messages: en,
    });
    await ready();
    await pair("m-r1", "m-l1");
    await userEvent.click(screen.getByText("GRADE"));
    expect(within(container).getByText("Item 2")).toBeInTheDocument();
    expect(container.textContent).not.toMatch(/[À-ỹ]/);
  });
});
