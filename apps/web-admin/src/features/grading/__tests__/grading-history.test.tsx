import { screen } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import { GradingHistoryCard } from "../components/grading-essay-panels";
import { makeEssayGrade, renderGradingUi } from "./grading-fixtures";

describe("AC-10 & AC-11: GradingHistoryCard hiện từng tiêu chí từ history[].criteria[].max đủ 4 chữ số", () => {
  it("AC-10: hiển thị từng tiêu chí dạng '5 / 5' lấy trần từ history[].criteria[].max", () => {
    renderGradingUi(
      <GradingHistoryCard
        pointsMax={10}
        rubric={[
          { id: "c1", description: "Luận điểm", points: 1, max: 2.5 },
          { id: "c2", description: "Phân tích", points: 2, max: 5 },
        ]}
        history={[
          makeEssayGrade({
            id: "h-1",
            state: "FINAL",
            graderName: "Giám khảo A",
            points: 7.5,
            criteria: [
              { id: "c1", points: 2.5, max: 2.5 },
              { id: "c2", points: 5, max: 5 },
            ],
            finalizedAt: "2026-11-20T04:00:00Z",
          }),
        ]}
      />,
    );

    expect(screen.getByText("2,5 / 2,5")).toBeInTheDocument();
    expect(screen.getByText("5 / 5")).toBeInTheDocument();
  });

  it("AC-11: câu đơn vị 0,0001 hiện đủ '0,0417 / 0,0417' và '0,0833 / 0,0833', không cắt thành 0,04", () => {
    renderGradingUi(
      <GradingHistoryCard
        pointsMax={0.125}
        rubric={[
          { id: "c1", description: "Ý 1", points: 1, max: 0.0417 },
          { id: "c2", description: "Ý 2", points: 2, max: 0.0833 },
        ]}
        history={[
          makeEssayGrade({
            id: "h-2",
            state: "FINAL",
            graderName: "Giám khảo B",
            points: 0.125,
            criteria: [
              { id: "c1", points: 0.0417, max: 0.0417 },
              { id: "c2", points: 0.0833, max: 0.0833 },
            ],
          }),
        ]}
      />,
    );

    expect(screen.getByText("0,0417 / 0,0417")).toBeInTheDocument();
    expect(screen.getByText("0,0833 / 0,0833")).toBeInTheDocument();
    expect(screen.getByText("0,125 / 0,125")).toBeInTheDocument();
  });
});
