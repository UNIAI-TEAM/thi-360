import { render, screen, within } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import { UiStringsProvider } from "../../components/ui-strings";
import { UI_STRINGS_BY_LOCALE, type UiLocale } from "../../messages/ui-strings";
import { formatScore } from "../helpers";
import type { QuestionScoringPresentation } from "../question-frame";
import type { KitQuestion } from "../types";
import { Live, matching, questionSet, setChildA } from "./fixtures";

const TSA_SCORING: QuestionScoringPresentation = {
  wholeItem: ["TRUE_FALSE", "MATCHING"],
  matchingLabel: "DRAG_DROP",
};

const childMatching: KitQuestion = { ...matching, id: "q-set-match", displayNo: 10 };
const setWithMatching: KitQuestion = {
  ...questionSet,
  id: "q-set-tsa-match",
  body: {
    type: "QUESTION_SET",
    passage: "<p>Ngữ liệu chung cho câu chùm.</p>",
    childIds: [setChildA.id, childMatching.id],
  },
};

describe("Nhãn Kéo thả và ghi chú trọn câu cho Ghép đôi (AC-3)", () => {
  it.each(["vi", "en"] as UiLocale[])(
    "%s: câu Ghép đôi có scoring TSA mang nhãn Kéo thả và ghi chú trọn câu ở làm bài & xem lại; không có scoring giữ Ghép đôi",
    async (locale) => {
      const t = UI_STRINGS_BY_LOCALE[locale].question;

      const tsaAnswer = render(
        <UiStringsProvider locale={locale}>
          <Live question={matching} matchUi="drag" scoring={TSA_SCORING} />
        </UiStringsProvider>,
      );
      await screen.findByRole("region", { name: t.drag.trayLabel });
      expect(screen.getByText(t.drag.typeLabel)).toBeInTheDocument();
      expect(screen.queryByText(t.typeLabels.MATCHING)).not.toBeInTheDocument();
      expect(screen.getByText(t.wholeItem.note)).toBeInTheDocument();
      tsaAnswer.unmount();

      const vsatAnswer = render(
        <UiStringsProvider locale={locale}>
          <Live question={matching} matchUi="drag" />
        </UiStringsProvider>,
      );
      await screen.findByRole("region", { name: t.drag.trayLabel });
      expect(screen.getByText(t.typeLabels.MATCHING)).toBeInTheDocument();
      expect(screen.queryByText(t.drag.typeLabel)).not.toBeInTheDocument();
      expect(screen.queryByText(t.wholeItem.note)).not.toBeInTheDocument();
      vsatAnswer.unmount();

      const tsaReview = render(
        <UiStringsProvider locale={locale}>
          <Live
            question={matching}
            mode="review"
            scoring={TSA_SCORING}
            initial={{ pairs: { l1: "r1", l2: "r3" } }}
            review={{
              outcome: "WRONG",
              earned: 0,
              max: 1,
              gradingDetail: {
                l1: { key: "l1", outcome: "CORRECT", earned: null, max: null },
                l2: { key: "l2", outcome: "WRONG", earned: null, max: null },
              },
            }}
          />
        </UiStringsProvider>,
      );
      expect(screen.getByText(t.drag.typeLabel)).toBeInTheDocument();
      expect(screen.getByText(t.wholeItem.note)).toBeInTheDocument();
      expect(screen.queryByRole("columnheader", { name: t.pointsCol })).not.toBeInTheDocument();
      expect(screen.getByText(t.outcomes.CORRECT)).toBeInTheDocument();
      expect(screen.getAllByText(t.outcomes.WRONG).length).toBeGreaterThanOrEqual(2);
      const tsaRows = [...tsaReview.container.querySelectorAll("tbody tr")];
      expect(tsaRows).toHaveLength(2);
      expect(tsaRows[0]!.querySelectorAll("td")).toHaveLength(3);
      tsaReview.unmount();

      const vsatReview = render(
        <UiStringsProvider locale={locale}>
          <Live
            question={matching}
            mode="review"
            initial={{ pairs: { l1: "r1", l2: "r3" } }}
            review={{
              outcome: "PARTIAL",
              earned: 0.5,
              max: 1,
              gradingDetail: {
                l1: { key: "l1", outcome: "CORRECT", earned: 0.5, max: 0.5 },
                l2: { key: "l2", outcome: "WRONG", earned: 0, max: 0.5 },
              },
            }}
          />
        </UiStringsProvider>,
      );
      expect(screen.getByText(t.typeLabels.MATCHING)).toBeInTheDocument();
      expect(screen.queryByText(t.wholeItem.note)).not.toBeInTheDocument();
      expect(screen.getByRole("columnheader", { name: t.pointsCol })).toBeInTheDocument();
      expect(screen.getByText(t.points(formatScore(0.5, locale), formatScore(0.5, locale)))).toBeInTheDocument();
      vsatReview.unmount();
    },
  );

  it.each(["vi", "en"] as UiLocale[])(
    "%s: câu con Ghép đôi trong chùm kế thừa nhãn Kéo thả, ghi chú và ẩn điểm cặp khi có scoring TSA",
    async (locale) => {
      const t = UI_STRINGS_BY_LOCALE[locale].question;

      const tsaSet = render(
        <UiStringsProvider locale={locale}>
          <Live
            question={setWithMatching}
            children={[setChildA, childMatching]}
            matchUi="drag"
            scoring={TSA_SCORING}
          />
        </UiStringsProvider>,
      );
      await screen.findByRole("region", { name: t.drag.trayLabel });
      const childSection = screen.getByRole("heading", { name: t.questionLabel(10) }).closest("section")!;
      expect(within(childSection).getByText(t.drag.typeLabel)).toBeInTheDocument();
      expect(within(childSection).getByText(t.wholeItem.note)).toBeInTheDocument();
      const singleChildSection = screen.getByRole("heading", { name: t.questionLabel(9) }).closest("section")!;
      expect(within(singleChildSection).queryByText(t.wholeItem.note)).not.toBeInTheDocument();
      tsaSet.unmount();

      const tsaSetReview = render(
        <UiStringsProvider locale={locale}>
          <Live
            question={setWithMatching}
            children={[setChildA, childMatching]}
            mode="review"
            scoring={TSA_SCORING}
            initial={{
              children: {
                [setChildA.id]: { optionId: "o1" },
                [childMatching.id]: { pairs: { l1: "r1", l2: "r3" } },
              },
            }}
            review={{
              outcome: "PARTIAL",
              earned: 1,
              max: 2,
              children: {
                [setChildA.id]: { outcome: "CORRECT", earned: 1, max: 1 },
                [childMatching.id]: {
                  outcome: "WRONG",
                  earned: 0,
                  max: 1,
                  gradingDetail: {
                    l1: { key: "l1", outcome: "CORRECT", earned: null, max: null },
                    l2: { key: "l2", outcome: "WRONG", earned: null, max: null },
                  },
                },
              },
            }}
          />
        </UiStringsProvider>,
      );
      const childReviewSection = screen
        .getByRole("heading", { name: t.questionLabel(10) })
        .closest("section")!;
      expect(within(childReviewSection).getByText(t.drag.typeLabel)).toBeInTheDocument();
      expect(within(childReviewSection).getByText(t.wholeItem.note)).toBeInTheDocument();
      expect(within(childReviewSection).queryByRole("columnheader", { name: t.pointsCol })).not.toBeInTheDocument();
      tsaSetReview.unmount();

      const normalSet = render(
        <UiStringsProvider locale={locale}>
          <Live question={setWithMatching} children={[setChildA, childMatching]} matchUi="drag" />
        </UiStringsProvider>,
      );
      await screen.findByRole("region", { name: t.drag.trayLabel });
      const normalChild = screen.getByRole("heading", { name: t.questionLabel(10) }).closest("section")!;
      expect(within(normalChild).getByText(t.typeLabels.MATCHING)).toBeInTheDocument();
      expect(within(normalChild).queryByText(t.wholeItem.note)).not.toBeInTheDocument();
      normalSet.unmount();
    },
  );
});
