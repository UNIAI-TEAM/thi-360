import { describe, expect, it } from "vitest";
import type { AttemptHistoryItem } from "./api";
import { scoreSeries } from "./score-trend";

describe("scoreSeries", () => {
  it("keeps genuine zero, compares chronological results only within one exam, version and score scale", () => {
    const item: AttemptHistoryItem = {
      examId: "exam-a",
      examName: "Toán",
      examVersionNo: 1,
      startedAt: "2026-11-30T08:00:00Z",
      attemptId: "last",
      state: "SCORED",
      rawScore: 8,
      maxScore: 10,
    };
    const groups = scoreSeries([
      item,
      { ...item, attemptId: "first", startedAt: "2026-11-29T08:00:00Z", rawScore: 0 },
      { ...item, attemptId: "scaled", displayScore: 80, scaleMax: 100 },
      { ...item, attemptId: "other", examId: "exam-b" },
      { ...item, attemptId: "revised", examVersionNo: 2 },
      { ...item, attemptId: "open", state: "IN_PROGRESS" },
      { ...item, attemptId: "unsettled", regrading: true },
    ]);
    expect(groups).toHaveLength(4);
    expect(groups[0]![1].points.map((p) => p.value)).toEqual([0, 8]);
    expect(groups.flatMap(([, g]) => g.points).map((p) => p.id)).not.toContain("unsettled");
  });
});
