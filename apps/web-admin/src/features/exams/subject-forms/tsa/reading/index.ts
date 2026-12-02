import type { SubjectPanels } from "../../kind-panel-types";
import { readingRule } from "./model";
import { ReadingRowPanel } from "./reading-row-panel";
import { ReadingRowBadges, ReadingTotalsPanel } from "./reading-totals";

export const readingPanels: Pick<SubjectPanels, "SectionHeaderPanel" | "RowPanel" | "RowBadges" | "rowRules" | "ownsSetEditor"> = {
  SectionHeaderPanel: ReadingTotalsPanel,
  RowPanel: ReadingRowPanel,
  RowBadges: ReadingRowBadges,
  rowRules: [readingRule],
  ownsSetEditor: true,
};
