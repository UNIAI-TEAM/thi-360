import { render, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { UiStringsProvider } from "../../components/ui-strings";
import { UI_STRINGS_BY_LOCALE, UI_STRINGS_VI, type UiLocale } from "../../messages/ui-strings";
import type { QuestionScoringPresentation } from "../question-frame";
import type { KitQuestion } from "../types";
import { Live, questionSet, setChildA, trueFalse } from "./fixtures";

const TSA_SCORING: QuestionScoringPresentation = {
  wholeItem: ["TRUE_FALSE", "MATCHING"],
  matchingLabel: "DRAG_DROP",
};

const childTrueFalse: KitQuestion = { ...trueFalse, id: "q-set-tf", displayNo: 10 };
const setWithTrueFalse: KitQuestion = {
  ...questionSet,
  id: "q-set-tsa-tf",
  body: {
    type: "QUESTION_SET",
    passage: "<p>Ngữ liệu chung cho câu chùm Đúng/Sai.</p>",
    childIds: [setChildA.id, childTrueFalse.id],
  },
};

const t = UI_STRINGS_VI.question;

describe("Câu Đúng/Sai (AC-11)", () => {
  it("từng ý chọn Đúng, Sai, bỏ chọn về null; các ý khác không đổi", async () => {
    const user = userEvent.setup();
    const onValue = vi.fn();
    render(<Live question={trueFalse} onValue={onValue} />);
    const groups = screen.getAllByRole("radiogroup");
    expect(groups).toHaveLength(2);
    const [first, second] = groups;
    const pick = (group: HTMLElement, label: string) => {
      const radios = [...group.querySelectorAll("label")].find((l) => l.textContent === label)!;
      return radios.querySelector("input")!;
    };
    await user.click(pick(first!, t.trueOption));
    expect(onValue).toHaveBeenLastCalledWith({ statements: { s1: true } });
    await user.click(pick(second!, t.falseOption));
    expect(onValue).toHaveBeenLastCalledWith({ statements: { s1: true, s2: false } });
    await user.click(pick(first!, t.falseOption));
    expect(onValue).toHaveBeenLastCalledWith({ statements: { s1: false, s2: false } });
    await user.click(pick(first!, t.falseOption));
    expect(onValue).toHaveBeenLastCalledWith({ statements: { s1: null, s2: false } });
  });

  it.each(["vi", "en"] as UiLocale[])(
    "%s: ghi chú trọn câu hiện khi có scoring TSA (làm bài, xem lại và câu con), không có khi thiếu scoring",
    (locale) => {
      const strings = UI_STRINGS_BY_LOCALE[locale].question;

      const tsaAnswer = render(
        <UiStringsProvider locale={locale}>
          <Live question={trueFalse} scoring={TSA_SCORING} />
        </UiStringsProvider>,
      );
      expect(screen.getByText(strings.wholeItem.note)).toBeInTheDocument();
      tsaAnswer.unmount();

      const normalAnswer = render(
        <UiStringsProvider locale={locale}>
          <Live question={trueFalse} />
        </UiStringsProvider>,
      );
      expect(screen.queryByText(strings.wholeItem.note)).not.toBeInTheDocument();
      normalAnswer.unmount();

      const tsaReview = render(
        <UiStringsProvider locale={locale}>
          <Live
            question={trueFalse}
            mode="review"
            scoring={TSA_SCORING}
            initial={{ statements: { s1: true, s2: true } }}
            review={{
              outcome: "WRONG",
              earned: 0,
              max: 1,
              gradingDetail: {
                s1: { key: "s1", outcome: "CORRECT", earned: null, max: null },
                s2: { key: "s2", outcome: "WRONG", earned: null, max: null },
              },
            }}
          />
        </UiStringsProvider>,
      );
      expect(screen.getByText(strings.wholeItem.note)).toBeInTheDocument();
      expect(screen.queryByRole("columnheader", { name: strings.pointsCol })).not.toBeInTheDocument();
      expect(screen.queryByText(strings.countTableSummary(1, 2, "0"))).not.toBeInTheDocument();
      const reviewRows = [...tsaReview.container.querySelectorAll("tbody tr")];
      expect(reviewRows).toHaveLength(2);
      expect(reviewRows[0]!.querySelectorAll("td")).toHaveLength(3);
      tsaReview.unmount();

      const normalReview = render(
        <UiStringsProvider locale={locale}>
          <Live
            question={trueFalse}
            mode="review"
            initial={{ statements: { s1: true, s2: true } }}
            review={{
              outcome: "PARTIAL",
              earned: 0.25,
              max: 0.5,
              gradingDetail: {
                s1: { key: "s1", outcome: "CORRECT", earned: 0.25, max: 0.25 },
                s2: { key: "s2", outcome: "WRONG", earned: 0, max: 0.25 },
              },
            }}
          />
        </UiStringsProvider>,
      );
      expect(screen.queryByText(strings.wholeItem.note)).not.toBeInTheDocument();
      expect(screen.getByRole("columnheader", { name: strings.pointsCol })).toBeInTheDocument();
      normalReview.unmount();

      const tsaChild = render(
        <UiStringsProvider locale={locale}>
          <Live question={setWithTrueFalse} children={[setChildA, childTrueFalse]} scoring={TSA_SCORING} />
        </UiStringsProvider>,
      );
      const tfChildSection = screen.getByRole("heading", { name: strings.questionLabel(10) }).closest("section")!;
      expect(within(tfChildSection).getByText(strings.wholeItem.note)).toBeInTheDocument();
      const singleChildSection = screen
        .getByRole("heading", { name: strings.questionLabel(9) })
        .closest("section")!;
      expect(within(singleChildSection).queryByText(strings.wholeItem.note)).not.toBeInTheDocument();
      tsaChild.unmount();

      const normalChild = render(
        <UiStringsProvider locale={locale}>
          <Live question={setWithTrueFalse} children={[setChildA, childTrueFalse]} />
        </UiStringsProvider>,
      );
      expect(screen.queryByText(strings.wholeItem.note)).not.toBeInTheDocument();
      normalChild.unmount();
    },
  );
});
