import type { components } from "@thi360/api-client";
import { vi } from "vitest";
import type { ExamKindStructureRules } from "../types";

/**
 * Máy chủ giả cho test nhánh API thật của Bài thi: thay `fetch` toàn cục, ghi lại từng yêu cầu và trả
 * phản hồi xếp sẵn theo `METHOD đường-dẫn`. Đi qua đúng `createApiClient` và các hàm chuyển đổi của sản phẩm, không dùng
 * kho dữ liệu mẫu. Không thêm thư viện (không dùng msw).
 */

export interface Reply {
  status: number;
  body?: unknown;
}

export interface Recorded {
  method: string;
  url: URL;
  headers: Headers;
  body: unknown;
}

export type Handler = Reply | ((request: Recorded) => Reply | Promise<Reply>);

interface Route {
  method: string;
  pattern: RegExp;
  handlers: Handler[];
}

export class FakeServer {
  readonly requests: Recorded[] = [];
  private readonly routes: Route[] = [];

  /**
   * Phản hồi cho `method path` (`:ten` khớp một đoạn đường dẫn). Nhiều phản hồi được trả lần lượt; phản hồi cuối giữ nguyên
   * cho các lần gọi sau. Đăng ký đường cụ thể trước đường chung.
   */
  on(method: string, path: string, ...handlers: Handler[]): this {
    const pattern = new RegExp(`^${path.replace(/:[A-Za-z]+/g, "[^/]+")}$`);
    this.routes.push({ method, pattern, handlers: [...handlers] });
    return this;
  }

  /** Các yêu cầu đã nhận cho `method path` (đường dẫn đầy đủ, không có query). */
  calls(method: string, path: string): Recorded[] {
    return this.requests.filter((request) => request.method === method && request.url.pathname === path);
  }
  private readonly held = new Map<string, { promise: Promise<void>; release: () => void }>();

  /**
   * Giữ các yêu cầu `method path` ở lại (đã ghi nhận) cho tới khi `release()` được gọi; dùng để bắt thao tác
   * thứ hai trong lúc yêu cầu đầu còn treo (ví dụ double click nút Kiểm tra khi PUT chưa xong).
   */
  hold(method: string, path: string): this {
    const { promise, resolve } = Promise.withResolvers<void>();
    this.held.set(`${method} ${path}`, { promise, release: resolve });
    return this;
  }

  /** Trả các yêu cầu đang giữ của `method path` (không `hold` thì không làm gì). */
  release(method: string, path: string): void {
    const key = `${method} ${path}`;
    this.held.get(key)?.release();
    this.held.delete(key);
  }

  install(): this {
    vi.stubGlobal(
      "fetch",
      vi.fn(async (input: Request) => {
        const text = await input.clone().text();
        const recorded: Recorded = {
          method: input.method,
          url: new URL(input.url),
          headers: input.headers,
          // JSON thành đối tượng; tải tệp (multipart, ví dụ ảnh bìa) giữ nguyên chữ để test đọc tên tệp và nội dung.
          body: text ? (input.headers.get("content-type")?.includes("multipart/form-data") ? text : (JSON.parse(text) as unknown)) : undefined,
        };
        this.requests.push(recorded);
        await this.held.get(`${recorded.method} ${recorded.url.pathname}`)?.promise;
        const route = this.routes.find(
          (candidate) => candidate.method === recorded.method && candidate.pattern.test(recorded.url.pathname),
        );
        const handler = route && (route.handlers.length > 1 ? route.handlers.shift()! : route.handlers[0]);
        const reply: Reply = !handler
          ? { status: 404, body: { code: "FAKE_SERVER_UNMATCHED", message: `${recorded.method} ${recorded.url.pathname}` } }
          : typeof handler === "function"
            ? await handler(recorded)
            : handler;
        return new Response(reply.body === undefined ? null : JSON.stringify(reply.body), {
          status: reply.status,
          headers: { "Content-Type": "application/json" },
        });
      }),
    );
    return this;
  }
}

export const EXAM_ID = "11111111-1111-1111-1111-111111111111";
export const RUN_ID = "22222222-2222-2222-2222-222222222222";
export const EXAM_PATH = `/api/v1/admin/exams/${EXAM_ID}`;
export const EXAM_KINDS_PATH = "/api/v1/admin/exam-kinds";

type ExamDetailWire = components["schemas"]["ExamDetailResponse"];
type ExamKindWire = components["schemas"]["ExamKindOption"];

export const TSA_STRUCTURE_RULES: ExamKindStructureRules = {
  maxBlocksPerPart: 60,
  topicMatrixMaxRows: 20,
  pointsPerQuestion: 1,
  answerTypes: ["SINGLE_CHOICE", "TRUE_FALSE", "SHORT_ANSWER", "MATCHING"],
  unitShapes: {
    SINGLE_CHOICE: { options: [4] },
    TRUE_FALSE: { statements: [3, 4] },
  },
  childDifficultyFullCoverage: true,
  rowDifficultyGateOnSave: true,
  positionRowSubjects: ["TOAN"],
  rowPercentSubjects: ["TOAN"],
  mapidUnresolvedAllowed: true,
  sections: {
    LY: { sets: [2, 3], setSize: [3, 5], numericAnswerMin: 1, lockedCount: { FULL: 14, PART: 14 } },
    HOA: { sets: [2, 3], setSize: [3, 5], numericAnswerMin: 1, lockedCount: { FULL: 13, PART: 13 } },
    SINH: { sets: [2, 3], setSize: [3, 5], numericAnswerMin: 1, lockedCount: { FULL: 13, PART: 13 } },
  },
};

const BASE_EXAM_KINDS: ReadonlyArray<{
  itemId: string;
  code: string;
  nameVi: string;
  nameEn: string;
  scopes: string[];
  templateBy: "KIND" | "SUBJECT";
  timing: "PER_PART" | "SHARED";
  maxScore?: number;
  referenceMax?: number;
  practiceScoring: "RAW" | "LINEAR";
}> = [
  { itemId: "00000000-0000-7000-8200-000000000101", code: "HSA", nameVi: "Đánh giá năng lực ĐHQG Hà Nội (HSA)", nameEn: "VNU Hanoi Competency Assessment (HSA)", scopes: ["FULL", "PART", "SUBJECT"], templateBy: "KIND", timing: "PER_PART", maxScore: 150, practiceScoring: "RAW" },
  { itemId: "00000000-0000-7000-8200-000000000102", code: "QDA", nameVi: "Đánh giá năng lực Bộ Quốc phòng (QDA)", nameEn: "Ministry of Defence Competency Assessment (QDA)", scopes: ["FULL", "PART", "SUBJECT"], templateBy: "KIND", timing: "PER_PART", maxScore: 150, practiceScoring: "RAW" },
  { itemId: "00000000-0000-7000-8400-000000000103", code: "BCA", nameVi: "Đánh giá tuyển sinh Công an nhân dân (BCA)", nameEn: "People's Public Security Admission Assessment (BCA)", scopes: ["FULL", "PART", "SUBJECT"], templateBy: "KIND", timing: "SHARED", maxScore: 100, practiceScoring: "RAW" },
  { itemId: "00000000-0000-7000-8400-000000000104", code: "VACT", nameVi: "Đánh giá năng lực ĐHQG TP.HCM (V-ACT)", nameEn: "VNU-HCM Competency Assessment (V-ACT)", scopes: ["FULL"], templateBy: "KIND", timing: "SHARED", maxScore: 1200, referenceMax: 1200, practiceScoring: "LINEAR" },
  { itemId: "00000000-0000-7000-8400-000000000105", code: "SPT", nameVi: "Đánh giá năng lực ĐH Sư phạm Hà Nội (SPT)", nameEn: "HNUE competency assessment (SPT)", scopes: ["SUBJECT", "PART"], templateBy: "SUBJECT", timing: "PER_PART", maxScore: 10, practiceScoring: "RAW" },
  { itemId: "00000000-0000-7000-8400-000000000106", code: "SP2E", nameVi: "Đánh giá năng lực ĐH Sư phạm Hà Nội 2 (SP2E)", nameEn: "HNUE2 competency assessment (SP2E)", scopes: ["SUBJECT", "PART"], templateBy: "SUBJECT", timing: "PER_PART", maxScore: 10, practiceScoring: "RAW" },
  { itemId: "00000000-0000-7000-8400-000000000107", code: "THPTQG", nameVi: "Tốt nghiệp THPT (THPTQG)", nameEn: "National high school graduation exam (THPTQG)", scopes: ["SUBJECT"], templateBy: "SUBJECT", timing: "SHARED", maxScore: 10, practiceScoring: "RAW" },
  { itemId: "00000000-0000-7000-8400-000000000108", code: "HSCA", nameVi: "Đánh giá năng lực H-SCA", nameEn: "H-SCA assessment", scopes: ["SUBJECT", "PART"], templateBy: "SUBJECT", timing: "SHARED", maxScore: 10, practiceScoring: "RAW" },
  { itemId: "00000000-0000-7000-8400-000000000109", code: "VSAT", nameVi: "Đánh giá năng lực V-SAT", nameEn: "V-SAT assessment", scopes: ["SUBJECT", "PART"], templateBy: "SUBJECT", timing: "SHARED", maxScore: 150, practiceScoring: "RAW" },
  { itemId: "00000000-0000-7000-8400-000000000110", code: "TSA", nameVi: "Đánh giá tư duy ĐH Bách khoa Hà Nội (TSA)", nameEn: "HUST Thinking Skills Assessment (TSA)", scopes: ["FULL", "PART", "SUBJECT"], templateBy: "KIND", timing: "PER_PART", maxScore: 100, practiceScoring: "RAW" },
];

export function examKindsWire(locale: "vi" | "en" = "vi"): ExamKindWire[] {
  return BASE_EXAM_KINDS.map((kind) => ({
    itemId: kind.itemId,
    code: kind.code,
    name: locale === "en" ? kind.nameEn : kind.nameVi,
    scopes: [...kind.scopes],
    templateBy: kind.templateBy,
    timing: kind.timing,
    ...(kind.maxScore !== undefined ? { maxScore: kind.maxScore } : {}),
    ...(kind.referenceMax !== undefined ? { referenceMax: kind.referenceMax } : {}),
    practiceScoring: kind.practiceScoring,
    profileSet: true,
    ...(kind.code === "TSA" ? { structureRules: structuredClone(TSA_STRUCTURE_RULES) } : {}),
  }));
}

/** Phần cố định một môn, một khối: đủ để màn Cấu trúc dựng được và sửa được thời lượng. */
export const FIXED_PART = {
  id: "part-1",
  order: 1,
  name: "Part 1",
  durationMinutes: 60,
  questionCount: 10,
  participation: { mode: "ALL" },
  sections: [
    {
      id: "sec-1",
      subjectCode: "MATH",
      questionCount: 10,
      blocks: [
        { id: "blk-1", name: "Choice", questionType: "SINGLE_CHOICE", questionCount: 10, requiredPointsPerQuestion: 1 },
      ],
    },
  ],
} as unknown as ExamDetailWire["parts"][number];

/** Bài HSA toàn phần, Nháp, `revision` 7, như `ExamDetailResponse` của máy chủ. */
export function examDetailWire(overrides: Partial<ExamDetailWire> = {}): ExamDetailWire {
  return {
    id: EXAM_ID,
    code: "HSA-F-001",
    name: "HSA exam 1",
    kind: "HSA",
    scope: "FULL",
    status: "DRAFT",
    revision: 7,
    hasUnpublishedChanges: true,
    questionCount: 10,
    maxScore: 150,
    hasEnglishOption: false,
    combinationCount: 0,
    timing: "PER_PART",
    practiceScoring: "RAW",
    hasEssay: false,
    attemptCount: 0,
    check: { status: "UNCHECKED", issueCount: 0 },
    updatedAt: "2026-11-17T01:00:00Z",
    yearsConfirmed: true,
    parts: [FIXED_PART],
    versions: [],
    ...overrides,
  };
}

/** Kết quả kiểm tra một đường (`ExamCheckResult`): `UNCONFIRMED` hiện nút Kiểm tra kỹ. */
export function checkResultWire(result: "VALID" | "INVALID" | "UNCONFIRMED" = "VALID") {
  return {
    examId: EXAM_ID,
    status: result === "VALID" ? "VALID" : "INVALID",
    stale: false,
    checkedAt: "2026-11-17T01:00:00Z",
    durationSeconds: 3,
    timeLimitSeconds: 30,
    issueCount: 0,
    paths: [{ pathId: "default", result, issues: [] }],
  };
}
