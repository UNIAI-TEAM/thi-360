"use client";

import type { KindPanel } from "../../kind-panel-types";
import { MatrixUnitEditor } from "./matrix-unit-editor";

/** Điểm cắm `MatrixUnit` của năm cặp TSA (B9 W12): đường đổi đơn vị duy nhất của ma trận môn. */
export const MatrixUnit: KindPanel = (props) => <MatrixUnitEditor {...props} target={{ kind: "SUBJECT" }} />;
