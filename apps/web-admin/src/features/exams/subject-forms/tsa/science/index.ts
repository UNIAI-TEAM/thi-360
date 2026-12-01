import type { SubjectPanels } from "../../kind-panel-types";

export const sciencePanels: Pick<SubjectPanels, "SectionHeaderPanel" | "RowPanel" | "rowRules"> = {
  SectionHeaderPanel: () => null,
  RowPanel: () => null,
  rowRules: [],
};
