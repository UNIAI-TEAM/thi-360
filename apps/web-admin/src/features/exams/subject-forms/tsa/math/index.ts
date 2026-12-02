import type { SubjectPanels } from "../../kind-panel-types";
import { MathRowBadges } from "./row-badges";
import { MathRowPanel } from "./row-panel";
import { mathRowRules } from "./rules";
import { MathSectionHeader } from "./section-header";

export const mathPanels: Pick<SubjectPanels, "SectionHeaderPanel" | "RowPanel" | "RowBadges" | "rowRules"> = {
  SectionHeaderPanel: MathSectionHeader,
  RowPanel: MathRowPanel,
  RowBadges: MathRowBadges,
  rowRules: mathRowRules,
};
