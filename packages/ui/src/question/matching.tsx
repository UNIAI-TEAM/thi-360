"use client";

import { X } from "lucide-react";
import { Suspense, lazy } from "react";
import { useUiLocale, useUiStrings } from "../components/ui-strings";
import { cn } from "../lib/cn";
import { focusRing } from "../lib/styles";
import { RichTextView } from "../rich-text";
import { formatScore, matchLetter, orderById } from "./helpers";
import { MatchOptionContent, MatchSelect } from "./match-select";
import {
  isWholeItemQuestion,
  PartOutcome,
  QuestionFrame,
  type QuestionScoringPresentation,
  ReviewPoints,
} from "./question-frame";
import { ReviewBody, ReviewCell, ReviewHead, ReviewRow, ReviewTable, ReviewTh } from "./review-table";
import type { KitQuestionProps } from "./shared";
import { answersVisible, resolveReview, reviewSolution } from "./shared";
import type {
  KitQuestion,
  KitQuestionOf,
  MatchingAnswer,
  MatchingItem,
  MatchUiMode,
  QuestionReview,
} from "./types";

const MatchingDragBoard = lazy(() =>
  import("./matching-drag").then((mod) => ({ default: mod.MatchingDragBoard })),
);

type MatchingBody = Extract<KitQuestion["body"], { type: "MATCHING" }>;

/**
 * Câu Ghép đôi: mỗi mục trái chọn một mục phải (LT 8, canvas `ThiGhepDoi`, `ThiMobileGhepDoi`).
 * `matchUi = "select"`: ô chọn ở mỗi hàng trái (mặc định); `"drag"`: kéo thả, bấm hai lượt và
 * bàn phím (nạp trễ `@dnd-kit/core`). `reuseRight = true`: một mục phải dùng nhiều lần.
 * Review: bảng — mục trái, bạn chọn (kèm icon và chữ), cặp đúng, điểm từng cặp.
 */
export function MatchingQuestion({
  question,
  mode,
  value,
  onChange,
  flagged,
  onToggleFlag,
  review,
  headingLevel,
  renderAfterSolution,
  className,
  matchUi = "select",
  locked = false,
  scoring,
}: KitQuestionProps<KitQuestionOf<MatchingBody>, MatchingAnswer> & {
  /** Cách chọn ở chế độ làm bài: ô chọn ("select", mặc định) hay kéo thả ("drag"). */
  matchUi?: MatchUiMode;
  /** Khóa thao tác ở chế độ kéo thả khi phần thi đã đóng, hết giờ hoặc chỉ đọc. */
  locked?: boolean;
  scoring?: QuestionScoringPresentation | null;
}) {
  const strings = useUiStrings().question;
  const resolved = resolveReview(review);
  const body = question.body;
  const pairs = value?.pairs ?? {};
  const left = body.left;
  const right = orderById(body.right, question.optionOrder);
  const reuse = body.reuseRight === true;
  const wholeItem = isWholeItemQuestion("MATCHING", scoring);
  const done = left.filter((item) => pairs[item.id] != null).length;
  const rightUsedBy = new Map<string, string[]>();
  for (const item of left) {
    const picked = pairs[item.id];
    if (picked == null) continue;
    const list = rightUsedBy.get(picked) ?? [];
    list.push(item.id);
    rightUsedBy.set(picked, list);
  }
  return (
    <QuestionFrame
      question={question}
      headingLevel={headingLevel}
      flagged={mode === "answer" ? flagged : undefined}
      onToggleFlag={mode === "answer" ? onToggleFlag : undefined}
      reviewOutcome={mode === "review" ? (resolved?.outcome ?? null) : undefined}
      reviewPoints={
        mode === "review" ? (
          <ReviewPoints earned={resolved?.earned} max={resolved?.max ?? question.points ?? 1} />
        ) : undefined
      }
      reviewSolutionHtml={reviewSolution(mode, resolved)}
      afterSolution={mode === "review" ? renderAfterSolution?.(question.id) : undefined}
      scoring={scoring}
      className={className}
    >
      {mode === "answer" && (
        <div className="flex flex-col gap-3">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <p className="text-caption text-text-secondary">
              {matchUi === "drag"
                ? reuse
                  ? strings.drag.helpReusable
                  : strings.drag.helpExclusive
                : reuse
                  ? strings.matchReusable
                  : strings.matchExclusive}
            </p>
            <p
              role={matchUi === "select" ? "status" : undefined}
              className="text-caption font-medium text-text-secondary tabular-nums"
            >
              {strings.matchDone(done, left.length)}
            </p>
          </div>
          {matchUi === "select" ? (
            <ul className="flex flex-col gap-2.5">
              {left.map((item, index) => {
                const picked = pairs[item.id];
                return (
                  <li
                    key={item.id}
                    className="flex flex-wrap items-center gap-3 rounded-lg border border-border bg-surface px-3 py-2.5"
                  >
                    <span className="grid size-7 shrink-0 place-items-center rounded-full bg-primary-50 text-label font-bold text-primary-text">
                      {index + 1}
                    </span>
                    <span data-exam-content className="min-w-0 flex-1 wrap-break-word text-title text-text">
                      <RichTextView html={item.content} />
                    </span>
                    <span className="text-caption font-medium whitespace-nowrap text-text-secondary">
                      {strings.matchWith}
                    </span>
                    <MatchSelect
                      aria-label={strings.matchPickLeft(index + 1)}
                      value={picked ?? ""}
                      placeholder={strings.matchPlaceholder}
                      options={right.map((option, optionIndex) => ({
                        value: option.id,
                        letter: matchLetter(optionIndex),
                        html: option.content,
                        disabled: !reuse && picked !== option.id && (rightUsedBy.get(option.id)?.length ?? 0) > 0,
                      }))}
                      onValueChange={(next) => onChange?.({ pairs: { ...pairs, [item.id]: next || null } })}
                      className="w-56 shrink-0"
                    />
                    {picked != null && (
                      <button
                        type="button"
                        aria-label={strings.matchClear(index + 1)}
                        onClick={() => onChange?.({ pairs: { ...pairs, [item.id]: null } })}
                        className={cn(
                          "grid size-8 shrink-0 place-items-center rounded-lg text-text-secondary hover:bg-subtle pointer-coarse:size-11",
                          focusRing,
                        )}
                      >
                        <X aria-hidden className="size-4" />
                      </button>
                    )}
                  </li>
                );
              })}
            </ul>
          ) : (
            <Suspense fallback={<div aria-busy="true" className="min-h-40 rounded-xl border border-border bg-subtle" />}>
              <MatchingDragBoard
                key={question.id}
                left={left}
                right={right}
                pairs={pairs}
                reuse={reuse}
                locked={locked}
                onChange={onChange}
              />
            </Suspense>
          )}
        </div>
      )}
      {mode === "review" && (
        <MatchingReviewTable
          question={question}
          left={left}
          right={right}
          value={value}
          review={resolved}
          wholeItem={wholeItem}
        />
      )}
    </QuestionFrame>
  );
}

function MatchingReviewTable({
  question,
  left,
  right,
  value,
  review,
  wholeItem,
}: {
  question: KitQuestionOf<MatchingBody>;
  left: MatchingItem[];
  right: MatchingItem[];
  value: MatchingAnswer | null | undefined;
  review: QuestionReview | null;
  wholeItem: boolean;
}) {
  const strings = useUiStrings().question;
  const locale = useUiLocale();
  const pairs = value?.pairs ?? {};
  const showAnswers = answersVisible(review);
  const correct = new Map((question.body.pairs ?? []).map((pair) => [pair.leftId, pair.rightId]));
  const pairPoints = new Map((question.body.pairs ?? []).map((pair) => [pair.leftId, pair.points]));
  const rightById = new Map(right.map((item, index) => [item.id, { item, letter: matchLetter(index) }]));
  return (
    <ReviewTable>
      <ReviewHead>
        <ReviewTh>{strings.itemCol}</ReviewTh>
        <ReviewTh last={wholeItem && !showAnswers}>{strings.youChoseCol}</ReviewTh>
        {showAnswers && <ReviewTh last={wholeItem}>{strings.answerCol}</ReviewTh>}
        {!wholeItem && <ReviewTh last>{strings.pointsCol}</ReviewTh>}
      </ReviewHead>
      <ReviewBody>
        {left.map((item, index) => {
          const part = review?.gradingDetail?.[item.id];
          const pickedId = pairs[item.id];
          const picked = pickedId != null ? rightById.get(pickedId) : undefined;
          const correctId = correct.get(item.id);
          const correctRight = correctId != null ? rightById.get(correctId) : undefined;
          return (
            <ReviewRow key={item.id}>
              <ReviewCell>
                <span className="flex items-baseline gap-2">
                  <strong className="shrink-0 font-semibold tabular-nums">{index + 1}.</strong>
                  <span data-exam-content className="wrap-break-word">
                    <RichTextView html={item.content} />
                  </span>
                </span>
              </ReviewCell>
              <ReviewCell label={strings.youChoseCol} last={wholeItem && !showAnswers}>
                <span className="inline-flex items-center gap-2">
                  {part && <PartOutcome outcome={part.outcome} />}
                  {picked ? (
                    <MatchOptionContent letter={picked.letter} html={picked.item.content} wrap />
                  ) : (
                    <span className="text-text-muted">{strings.notMatched}</span>
                  )}
                </span>
              </ReviewCell>
              {showAnswers && (
                <ReviewCell label={strings.answerCol} last={wholeItem}>
                  {correctRight ? (
                    <MatchOptionContent letter={correctRight.letter} html={correctRight.item.content} wrap />
                  ) : (
                    "—"
                  )}
                </ReviewCell>
              )}
              {!wholeItem && (
                <ReviewCell label={strings.pointsCol} last className="whitespace-nowrap tabular-nums">
                  {part?.earned != null
                    ? strings.points(
                        formatScore(part.earned, locale),
                        formatScore(part.max ?? pairPoints.get(item.id) ?? 1, locale),
                      )
                    : "—"}
                </ReviewCell>
              )}
            </ReviewRow>
          );
        })}
      </ReviewBody>
    </ReviewTable>
  );
}
