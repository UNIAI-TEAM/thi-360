import type { SubjectPanels } from "../../kind-panel-types";
import { percentDecimalsRule } from "../math/rules";
import { ScienceSectionHeader } from "./science-header";
import { scienceRule } from "./science-limits";
import { ScienceRowPanel } from "./science-row-panel";
import { TopicMatrixTable } from "./topic-matrix-table";

export const sciencePanels: Pick<SubjectPanels, "SectionHeaderPanel" | "RowPanel" | "rowRules" | "ownsSetEditor" | "TopicMatrix"> = {
  SectionHeaderPanel: ScienceSectionHeader,
  RowPanel: ScienceRowPanel,
  rowRules: [scienceRule, percentDecimalsRule],
  ownsSetEditor: true,
  TopicMatrix: TopicMatrixTable,
};
