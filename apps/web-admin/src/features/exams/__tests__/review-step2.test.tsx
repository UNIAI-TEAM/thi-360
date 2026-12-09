import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it, vi } from "vitest";
import type * as ContentApi from "@/features/content/api";
import { getContentReferenceFixture as getContentReference } from "@/test/fixtures/content-reference";
import { renderWithProviders } from "@/test/render";
import { ExamStructureView } from "../components/exam-structure-view";
import { EXAM_ID, EXAM_PATH, examDetailWire, FakeServer, FIXED_PART } from "./fake-exams-server";

/**
 * uniworkos 1771: bài ôn theo môn không khai số câu, thời lượng, thang ở bước 1. Bước 2 mở màn ma trận như môn Toán của HSA,
 * đầu màn có ô số câu, thời lượng và thang điểm. Thời lượng (bài SHARED) và thang lưu bằng PATCH trước, cấu trúc bằng PUT sau.
 */

vi.mock("@/features/content/api", async (importOriginal) => ({
  ...(await importOriginal<typeof ContentApi>()),
  getContentReference,
  defaultContentApiDeps: { getContentReference },
}));
const router = vi.hoisted(() => ({ push: vi.fn(), replace: vi.fn() }));
vi.mock("next/navigation", () => ({ useRouter: () => router }));

const STRUCTURE = `${EXAM_PATH}/structure`;

const reviewTemplate = (timing: "PER_PART" | "SHARED") => ({
  code: "T_REVIEW",
  kindCode: "HSA",
  scope: "SUBJECT",
  timing,
  label: "Bài ôn",
  active: true,
  isDefault: true,
  buildMode: "REVIEW",
  structure: { parts: [] },
  parts: [],
});

type Sent = { parts: { durationMinutes: number | null; sections: { questionCount: number | null }[] }[] };

/** Bài ôn đúng dạng máy chủ trả sau bước 1: chưa có số câu, thời lượng, thang; một môn, một nhóm trống. */
function boot(timing: "PER_PART" | "SHARED") {
  const base = FIXED_PART.sections![0] as object;
  const part = {
    ...FIXED_PART,
    durationMinutes: null,
    questionCount: null,
    sections: [{ ...base, questionCount: null, blocks: [{ id: "blk-1", questionType: null, questionCount: null }] }],
  };
  const exam = { scope: "SUBJECT", timing, questionCount: 0, maxScore: undefined, durationMinutes: undefined, templateCode: "T_REVIEW", buildMode: "REVIEW" } as const;
  return new FakeServer()
    .on("GET", EXAM_PATH, { status: 200, body: examDetailWire({ ...exam, parts: [{ ...FIXED_PART, durationMinutes: null }] as never }) })
    .on("PATCH", EXAM_PATH, { status: 200, body: examDetailWire({ ...exam, revision: 8, durationMinutes: 30, maxScore: 10 }) })
    .on("GET", "/api/v1/admin/exam-templates", { status: 200, body: [reviewTemplate(timing)] })
    .on("GET", STRUCTURE, { status: 200, body: { examId: EXAM_ID, revision: 7, parts: [part] } })
    .on("PUT", STRUCTURE, { status: 200, body: examDetailWire({ revision: 9 }) })
    .install();
}

function open(search: string) {
  window.history.replaceState(null, "", `/exams/${EXAM_ID}/structure${search}`);
  return renderWithProviders(<ExamStructureView examId={EXAM_ID} />);
}

beforeEach(() => {
  router.push.mockReset();
  window.history.replaceState(null, "", "/");
});

describe("Bài ôn theo môn ở bước 2 (uniworkos 1771)", () => {
  it("?block= của khối duy nhất mở màn ma trận của môn, đầu màn có ô số câu, thời lượng, thang điểm để sửa", async () => {
    boot("PER_PART");
    open("?block=blk-1");
    const settings = await screen.findByTestId("review-settings");
    expect(within(settings).getByTestId("subject-target-input")).not.toHaveAttribute("readonly");
    expect(within(settings).getByRole("textbox", { name: "Thời lượng (phút)" })).toHaveValue("");
    expect(within(settings).getByRole("textbox", { name: "Thang điểm" })).toHaveValue("");
    expect(screen.queryByRole("textbox", { name: /^Tên nhóm/ })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /Thêm nhóm/ })).not.toBeInTheDocument();
  });

  it("bài SHARED: thời lượng và thang gửi PATCH trước, rồi PUT cấu trúc theo revision mới với số câu của môn", async () => {
    const server = boot("SHARED");
    const user = userEvent.setup();
    open("?section=sec-1");
    const settings = await screen.findByTestId("review-settings");
    await user.type(within(settings).getByTestId("subject-target-input"), "10");
    await user.type(within(settings).getByRole("textbox", { name: "Thời lượng (phút)" }), "30");
    await user.type(within(settings).getByRole("textbox", { name: "Thang điểm" }), "10");

    await user.click(screen.getByRole("button", { name: "Tiếp tục: Thiết lập điểm" }));
    await waitFor(() => expect(server.calls("PUT", STRUCTURE)).toHaveLength(1));
    expect(server.calls("PATCH", EXAM_PATH)).toHaveLength(1);
    expect(server.calls("PATCH", EXAM_PATH)[0]!.body).toEqual({ durationMinutes: 30, maxScore: 10, expectedRevision: 7 });
    const sent = server.calls("PUT", STRUCTURE)[0]!.body as Sent & { expectedRevision: number };
    expect(sent.expectedRevision).toBe(8);
    expect(sent.parts[0]!.sections[0]!.questionCount).toBe(10);
  });

  it("bài PER_PART: thời lượng nằm trên phần, chỉ thang đi PATCH", async () => {
    const server = boot("PER_PART");
    const user = userEvent.setup();
    open("?section=sec-1");
    const settings = await screen.findByTestId("review-settings");
    await user.type(within(settings).getByTestId("subject-target-input"), "10");
    await user.type(within(settings).getByRole("textbox", { name: "Thời lượng (phút)" }), "45");
    await user.type(within(settings).getByRole("textbox", { name: "Thang điểm" }), "10");

    await user.click(screen.getByRole("button", { name: "Tiếp tục: Thiết lập điểm" }));
    await waitFor(() => expect(server.calls("PUT", STRUCTURE)).toHaveLength(1));
    expect(server.calls("PATCH", EXAM_PATH)[0]!.body).toEqual({ maxScore: 10, expectedRevision: 7 });
    expect((server.calls("PUT", STRUCTURE)[0]!.body as Sent).parts[0]!.durationMinutes).toBe(45);
  });

  it("thời lượng sai thì báo lỗi tại ô và không lưu gì", async () => {
    const server = boot("SHARED");
    const user = userEvent.setup();
    open("?section=sec-1");
    const settings = await screen.findByTestId("review-settings");
    await user.type(within(settings).getByTestId("subject-target-input"), "10");
    await user.type(within(settings).getByRole("textbox", { name: "Thời lượng (phút)" }), "0");
    expect(await within(settings).findByText("Nhập số phút nguyên từ 1 trở lên")).toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: "Tiếp tục: Thiết lập điểm" }));
    expect(await screen.findByText(/Thời lượng hoặc thang điểm của bài ôn chưa hợp lệ/)).toBeInTheDocument();
    expect(server.calls("PATCH", EXAM_PATH)).toHaveLength(0);
    expect(server.calls("PUT", STRUCTURE)).toHaveLength(0);
  });
});
