import { RealtimeProvider } from "@thi360/web-kit/realtime";
import { act, screen, waitFor, within } from "@testing-library/react";
import userEvent, { type UserEvent } from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { createControllableRealtimeHub } from "@/lib/api/realtime-test-helpers";
import { renderWithProviders } from "@/test/render";
import { getExam } from "../api";
import { ExamReviewCheck } from "../components/exam-review-check";
import { ExamsApiError } from "../errors";
import * as reviewApi from "../review-api";
import type { ExamCheckResult, ExamCheckRun } from "../review-types";
import { ExamsBackend } from "./fake-exams-backend";
import { HSA_001_CHECK } from "./review-fixtures";

// Danh mục là dữ liệu của lane Nội dung; ở nhánh thật chưa có client, dùng danh mục mẫu.
vi.mock(import("@/features/content/api"), async (importOriginal) => {
  const actual = await importOriginal();
  const { getContentReferenceFixture: getContentReference } = await import("@/test/fixtures/content-reference");
  return { ...actual, getContentReference, defaultContentApiDeps: { getContentReference } };
});

const HSA = "ex-hsa-f-001";
const POLL_MS = 2000;

beforeEach(() => {
  // Kết quả kiểm tra gần nhất của HSA-F-001 (có cách chọn môn chưa xác nhận được, cần Kiểm tra kỹ).
  new ExamsBackend().seedCheck(HSA, HSA_001_CHECK).install();
});

afterEach(() => {
  vi.restoreAllMocks();
  vi.useRealTimers();
});

/** Kết quả sau kiểm tra kỹ: cách chọn chưa xác nhận được đã có kết luận, giới hạn xử lý 120 giây. */
function confirmed(result: ExamCheckResult): ExamCheckResult {
  return {
    ...result,
    timeLimitSeconds: 120,
    durationSeconds: 77,
    paths: result.paths.map((path) => ({
      ...path,
      selections: path.selections.map((selection) =>
        selection.result === "UNCONFIRMED" ? { ...selection, result: "VALID" as const, issues: [] } : selection,
      ),
    })),
  };
}

const running: ExamCheckRun = { runId: "run-1", state: "RUNNING", result: null, errorCode: null };

async function setup({
  startFails = false,
  check,
}: { startFails?: boolean; check?: (result: ExamCheckResult) => ExamCheckResult } = {}) {
  const exam = await getExam(HSA);
  const stored = (await reviewApi.getExamCheck({ examId: HSA }))!;
  const initial = check ? check(stored) : stored;
  // `shouldAdvanceTime`: waitFor của Testing Library chạy trên đồng hồ thật; chu kỳ hỏi 2 giây do test tiến tay.
  vi.useFakeTimers({ shouldAdvanceTime: true });
  const user = userEvent.setup({ advanceTimers: vi.advanceTimersByTime });
  vi.spyOn(reviewApi, "getExamCheck").mockImplementation(async () => initial);
  const getCheckRun = vi
    .spyOn(reviewApi, "getCheckRun")
    .mockImplementation(async (_examId: string, runId: string): Promise<ExamCheckRun> => ({ ...running, runId }));
  let started = 0;
  const startDeepCheck = vi.spyOn(reviewApi, "startDeepCheck").mockImplementation(async () => {
    if (startFails) throw new ExamsApiError(503, "", "UNAVAILABLE");
    started += 1;
    return { runId: `run-${started}` };
  });
  const element = (active = true) => <ExamReviewCheck exam={exam} onPreview={() => {}} active={active} />;
  const view = renderWithProviders(element());
  return { user, getCheckRun, startDeepCheck, initial, view, element };
}

async function tick(ms = POLL_MS) {
  await act(async () => {
    await vi.advanceTimersByTimeAsync(ms);
  });
}

async function startFromTopCard(user: UserEvent) {
  await user.click(await screen.findByRole("button", { name: "Kiểm tra kỹ" }));
}

const liveText = () =>
  screen
    .getAllByRole("status")
    .map((node) => node.textContent ?? "")
    .join(" ");

describe("Kiểm tra kỹ", () => {
  it("chạy nền: hỏi mỗi 2 giây, kết quả cũ còn hiện tới khi xong, rồi thay kết quả và dừng hỏi", async () => {
    const { user, getCheckRun, startDeepCheck, initial } = await setup();
    // Hai lần hỏi đầu còn chạy, lần thứ ba xong.
    getCheckRun.mockImplementation(async (_examId, runId) =>
      getCheckRun.mock.calls.length < 3
        ? { ...running, runId }
        : { runId, state: "DONE", result: confirmed(initial), errorCode: null },
    );

    expect(await screen.findByText(/12 trường hợp: 1 hợp lệ, 8 không hợp lệ, 3 chưa xác nhận được\./)).toBeInTheDocument();
    expect(screen.queryByText(/giới hạn xử lý 30 giây/)).not.toBeInTheDocument();
    expect(screen.getByText(/Có kết quả chưa xác nhận được trong giới hạn xử lý/)).toBeInTheDocument();
    await startFromTopCard(user);

    expect(startDeepCheck).toHaveBeenCalledWith(HSA);
    expect(await screen.findByText("Đang kiểm tra kỹ")).toBeInTheDocument();
    expect(liveText()).toContain("Đang kiểm tra kỹ");
    // Kết quả lần trước vẫn hiện trong lúc chờ; không chạy song song một lần kiểm tra thường.
    expect(screen.getByRole("table", { name: "Kết quả kiểm tra của 2 đường lựa chọn" })).toBeInTheDocument();
    expect(screen.getAllByRole("button", { name: "Kiểm tra lại" })[0]).toHaveAttribute("aria-disabled", "true");
    await waitFor(() => expect(getCheckRun).toHaveBeenCalledTimes(1));
    expect(getCheckRun).toHaveBeenLastCalledWith(HSA, "run-1");

    await tick();
    expect(getCheckRun).toHaveBeenCalledTimes(2);
    expect(screen.getByText("Đang kiểm tra kỹ")).toBeInTheDocument();
    await tick();
    expect(getCheckRun).toHaveBeenCalledTimes(3);

    await waitFor(() => expect(screen.queryByText("Đang kiểm tra kỹ")).not.toBeInTheDocument());
    expect(screen.queryByText(/giới hạn xử lý 120 giây/)).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Kiểm tra kỹ" })).not.toBeInTheDocument();
    expect(screen.getByText(/12 trường hợp: 4 hợp lệ, 8 không hợp lệ, 0 chưa xác nhận được\./)).toBeInTheDocument();
    expect(liveText()).toContain("Đã kiểm tra:");

    // Xong thì không hỏi nữa.
    await tick(POLL_MS * 3);
    expect(getCheckRun).toHaveBeenCalledTimes(3);
  });

  it("lần chạy lỗi hiện lỗi kèm Thử lại, thử lại bắt đầu lần chạy mới", async () => {
    const { user, getCheckRun, startDeepCheck, initial } = await setup();
    getCheckRun.mockImplementation(async (_examId, runId) =>
      runId === "run-1"
        ? { runId, state: "FAILED", result: null, errorCode: "CHECK_RUN_ABANDONED" }
        : { runId, state: "DONE", result: confirmed(initial), errorCode: null },
    );

    await startFromTopCard(user);
    expect(await screen.findByText("Kiểm tra kỹ không hoàn tất")).toBeInTheDocument();
    expect(screen.getByText(/Lần chạy nền bị ngắt trước khi có kết quả/)).toBeInTheDocument();
    expect(liveText()).toContain("Kiểm tra kỹ không hoàn tất");
    // Lỗi: dừng hỏi, kết quả cũ vẫn còn.
    const callsAtError = getCheckRun.mock.calls.length;
    await tick(POLL_MS * 2);
    expect(getCheckRun).toHaveBeenCalledTimes(callsAtError);
    expect(screen.getByRole("table", { name: "Kết quả kiểm tra của 2 đường lựa chọn" })).toBeInTheDocument();

    const alert = screen.getByText("Kiểm tra kỹ không hoàn tất").closest("div[class*='border-danger']") as HTMLElement;
    await user.click(within(alert).getByRole("button", { name: "Thử lại" }));
    expect(startDeepCheck).toHaveBeenCalledTimes(2);
    await waitFor(() => expect(getCheckRun).toHaveBeenLastCalledWith(HSA, "run-2"));
    await waitFor(() => expect(screen.queryByText("Kiểm tra kỹ không hoàn tất")).not.toBeInTheDocument());
    expect(screen.getByText(/12 trường hợp: 4 hợp lệ, 8 không hợp lệ, 0 chưa xác nhận được\./)).toBeInTheDocument();
  });

  it("không bắt đầu được lần chạy nền thì báo lỗi, không hỏi kết quả", async () => {
    const { user, getCheckRun, startDeepCheck } = await setup({ startFails: true });
    await startFromTopCard(user);
    expect(await screen.findByText("Kiểm tra kỹ không hoàn tất")).toBeInTheDocument();
    expect(screen.getByText(/Không lấy được kết quả của lần kiểm tra kỹ/)).toBeInTheDocument();
    expect(startDeepCheck).toHaveBeenCalledTimes(1);
    expect(getCheckRun).not.toHaveBeenCalled();
  });

  it("dừng hỏi khi rời màn: đổi tab thì tạm dừng và hỏi tiếp khi quay lại, gỡ khỏi cây thì dừng hẳn", async () => {
    const { user, getCheckRun, view, element } = await setup();
    await startFromTopCard(user);
    await waitFor(() => expect(getCheckRun).toHaveBeenCalledTimes(1));
    await tick();
    expect(getCheckRun).toHaveBeenCalledTimes(2);

    // Đổi tab: tab kiểm tra vẫn nằm trong DOM nhưng không hỏi nữa.
    view.rerender(element(false));
    await tick(POLL_MS * 3);
    expect(getCheckRun).toHaveBeenCalledTimes(2);
    expect(screen.getByText("Đang kiểm tra kỹ")).toBeInTheDocument();

    // Quay lại: hỏi tiếp lần chạy đang có, không bắt đầu lần mới.
    view.rerender(element(true));
    await waitFor(() => expect(getCheckRun).toHaveBeenCalledTimes(3));
    await tick();
    expect(getCheckRun).toHaveBeenCalledTimes(4);
    expect(getCheckRun.mock.calls.every(([, runId]) => runId === "run-1")).toBe(true);

    view.unmount();
    await tick(POLL_MS * 3);
    expect(getCheckRun).toHaveBeenCalledTimes(4);
  });

  it("G5: rời trang khi đang chạy rồi quay lại thì hiện lại chỉ báo và hỏi tiếp cùng lần chạy, xong thì thay kết quả", async () => {
    const { user, getCheckRun, startDeepCheck, initial, view, element } = await setup();
    await startFromTopCard(user);
    await waitFor(() => expect(getCheckRun).toHaveBeenCalledTimes(1));

    // Đổi tab của bài thi là đổi trang: tab kiểm tra bị gỡ khỏi cây rồi dựng lại.
    view.rerender(<></>);
    expect(screen.queryByText("Đang kiểm tra kỹ")).not.toBeInTheDocument();
    getCheckRun.mockImplementation(async (_examId, runId) =>
      getCheckRun.mock.calls.length < 3
        ? { ...running, runId }
        : { runId, state: "DONE", result: confirmed(initial), errorCode: null },
    );
    view.rerender(element());

    expect(await screen.findByText("Đang kiểm tra kỹ")).toBeInTheDocument();
    await waitFor(() => expect(getCheckRun).toHaveBeenCalledTimes(2));
    await tick();
    await waitFor(() => expect(screen.queryByText("Đang kiểm tra kỹ")).not.toBeInTheDocument());
    expect(screen.getByText(/12 trường hợp: 4 hợp lệ, 8 không hợp lệ, 0 chưa xác nhận được\./)).toBeInTheDocument();
    expect(getCheckRun.mock.calls.every(([, runId]) => runId === "run-1")).toBe(true);
    // Không bắt đầu lần chạy mới khi quay lại.
    expect(startDeepCheck).toHaveBeenCalledTimes(1);

    // Đã xong thì lần sau quay lại không hỏi lại lần chạy cũ.
    const calls = getCheckRun.mock.calls.length;
    view.rerender(<></>);
    view.rerender(element());
    await tick(POLL_MS * 2);
    expect(getCheckRun).toHaveBeenCalledTimes(calls);
  });

  it("hỏi kết quả lỗi thì dừng chu kỳ, báo lỗi kèm Thử lại bắt đầu lần chạy mới", async () => {
    const { user, getCheckRun, startDeepCheck, initial } = await setup();
    getCheckRun.mockRejectedValue(new ExamsApiError(503, "", "UNAVAILABLE"));

    await startFromTopCard(user);
    await waitFor(() => expect(getCheckRun).toHaveBeenCalledTimes(1));
    // Hai lần thử lại của truy vấn rồi mới lỗi; chu kỳ hỏi không tự chạy tiếp.
    await tick();
    expect(getCheckRun).toHaveBeenCalledTimes(2);
    await tick();
    expect(getCheckRun).toHaveBeenCalledTimes(3);

    expect(await screen.findByText("Kiểm tra kỹ không hoàn tất")).toBeInTheDocument();
    expect(screen.getByText(/Không lấy được kết quả của lần kiểm tra kỹ/)).toBeInTheDocument();
    await tick(POLL_MS * 3);
    expect(getCheckRun).toHaveBeenCalledTimes(3);

    // Thử lại từ banner: lần chạy mới, hỏi tới khi xong.
    getCheckRun.mockImplementation(async (_examId, runId) =>
      runId === "run-2"
        ? { runId, state: "DONE", result: confirmed(initial), errorCode: null }
        : { ...running, runId },
    );
    const alert = screen.getByText("Kiểm tra kỹ không hoàn tất").closest("div[class*='border-danger']") as HTMLElement;
    await user.click(within(alert).getByRole("button", { name: "Thử lại" }));
    expect(startDeepCheck).toHaveBeenCalledTimes(2);
    await waitFor(() => expect(getCheckRun).toHaveBeenLastCalledWith(HSA, "run-2"));
    await waitFor(() => expect(screen.queryByText("Kiểm tra kỹ không hoàn tất")).not.toBeInTheDocument());
    expect(screen.getByText(/12 trường hợp: 4 hợp lệ, 8 không hợp lệ, 0 chưa xác nhận được\./)).toBeInTheDocument();
  });

  it("xong rồi thì đổi tab ra vào không hỏi lại lần chạy đã kết thúc", async () => {
    const { user, getCheckRun, initial, view, element } = await setup();
    getCheckRun.mockImplementation(async (_examId, runId) => ({
      runId,
      state: "DONE",
      result: confirmed(initial),
      errorCode: null,
    }));

    await startFromTopCard(user);
    await waitFor(() => expect(getCheckRun).toHaveBeenCalledTimes(1));
    await waitFor(() => expect(screen.getByText(/12 trường hợp: 4 hợp lệ, 8 không hợp lệ, 0 chưa xác nhận được\./)).toBeInTheDocument());

    view.rerender(element(false));
    view.rerender(element(true));
    await tick(POLL_MS * 3);
    expect(getCheckRun).toHaveBeenCalledTimes(1);
  });

  it("đang kiểm tra thường thì nút Kiểm tra kỹ của từng đường cũng tắt", async () => {
    const gate = Promise.withResolvers<ExamCheckResult>();
    const { user, initial } = await setup({
      check: (result) => ({ ...result, paths: result.paths.map((path) => ({ ...path, result: "UNCONFIRMED" })) }),
    });
    const runExamCheck = vi.spyOn(reviewApi, "runExamCheck").mockImplementation(async () => gate.promise);

    const rowButtons = await screen.findAllByRole("button", { name: /Kiểm tra kỹ đường .+/ });
    rowButtons.forEach((button) => expect(button).not.toHaveAttribute("aria-disabled"));
    await user.click(screen.getAllByRole("button", { name: "Kiểm tra lại" })[0]!);

    expect(runExamCheck).toHaveBeenCalledTimes(1);
    // Nút của dòng được bảng dựng lại sau khi trạng thái đổi: hỏi lại trong waitFor, không giữ tham chiếu cũ.
    const rowButtonsAfter = () => screen.getAllByRole("button", { name: /Kiểm tra kỹ đường .+/ });
    await waitFor(() =>
      rowButtonsAfter().forEach((button) => expect(button).toHaveAttribute("aria-disabled", "true")),
    );
    gate.resolve(initial);
    await waitFor(() => rowButtonsAfter().forEach((button) => expect(button).not.toHaveAttribute("aria-disabled")));
  });

  it("R-10.2 & S1-6: Chi tiết theo khối đóng mặc định; bấm Xem nguồn giao nhau tự mở đúng đường và chuyển tiêu điểm tới tiêu đề", async () => {
    const scrollSpy = vi.spyOn(Element.prototype, "scrollIntoView").mockImplementation(() => {});
    const { user } = await setup({
      check: (result) => ({
        ...result,
        paths: result.paths.map((path, index) =>
          index === 1 ? { ...path, result: "UNCONFIRMED" } : { ...path, result: "VALID", issues: [] },
        ),
      }),
    });

    const toggle = await screen.findByRole("button", { name: "Hiện chi tiết theo khối" });
    expect(toggle).toHaveAttribute("aria-expanded", "false");
    expect(screen.queryByRole("table", { name: "Chi tiết theo khối" })).not.toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: "Xem nguồn giao nhau" }));

    expect(screen.getByRole("button", { name: "Ẩn chi tiết theo khối" })).toHaveAttribute("aria-expanded", "true");
    const blocksPanel = document.getElementById("review-blocks-panel")!;
    expect(within(blocksPanel).getByRole("table", { name: "Chi tiết theo khối" })).toBeInTheDocument();
    const tabs = within(blocksPanel).getAllByRole("tab");
    expect(tabs[1]).toHaveAttribute("aria-selected", "true");
    expect(screen.getByRole("heading", { name: "Chi tiết theo khối" })).toHaveFocus();
    expect(scrollSpy).toHaveBeenCalled();
  });

  it("AC-1 & AC-7: admin.exam-check dùng 60s khi healthy + refetch theo tín hiệu, 2s khi unhealthy; 404 không retry; lần chạy đã xong bỏ qua tín hiệu muộn", async () => {
    const hub = createControllableRealtimeHub("healthy");
    const exam = await getExam(HSA);
    const initial = (await reviewApi.getExamCheck({ examId: HSA }))!;
    vi.spyOn(reviewApi, "getExamCheck").mockResolvedValue(initial);
    let mode: "running" | "done" | "404" | "403" | "503" = "running";
    const getCheckRun = vi.spyOn(reviewApi, "getCheckRun").mockImplementation(async (_e, runId) => {
      if (mode === "404") throw new ExamsApiError(404, "", "NOT_FOUND");
      if (mode === "403") throw new ExamsApiError(403, "", "FORBIDDEN");
      if (mode === "503") throw new ExamsApiError(503, "", "INTERNAL_ERROR");
      if (mode === "done") return { runId, state: "DONE", result: confirmed(initial), errorCode: null };
      return { runId, state: "RUNNING", result: null, errorCode: null };
    });
    let started = 0;
    vi.spyOn(reviewApi, "startDeepCheck").mockImplementation(async () => {
      started += 1;
      return { runId: `run-rt-${started}` };
    });

    const user = userEvent.setup();
    const { client } = renderWithProviders(
      <RealtimeProvider hub={hub}>
        <ExamReviewCheck exam={exam} onPreview={() => {}} active />
      </RealtimeProvider>,
    );

    await user.click(await screen.findByRole("button", { name: "Kiểm tra kỹ" }));
    await waitFor(() => expect(getCheckRun).toHaveBeenCalledTimes(1));
    expect(hub.listenerCount("admin.exam-check")).toBe(1);

    const runQuery = client
      .getQueryCache()
      .findAll()
      .find((q) => q.queryKey.includes("run-rt-1") && q.observers.length > 0);
    const readInterval = () => {
      const fn = runQuery?.observers[0]?.options.refetchInterval as
        | ((q: unknown) => number | false)
        | undefined;
      return fn?.(runQuery);
    };
    expect(readInterval()).toBe(60_000);

    // Mất kênh -> về 2s
    act(() => {
      hub.setHealth("unhealthy");
    });
    expect(readInterval()).toBe(2_000);
    act(() => {
      hub.setHealth("healthy");
    });

    // Nhận tín hiệu -> refetch ngay và kết thúc DONE -> hủy đăng ký, bỏ qua tín hiệu đến muộn.
    mode = "done";
    act(() => {
      hub.emit("admin.exam-check", "run-rt-1");
    });
    await waitFor(() => expect(screen.queryByText("Đang kiểm tra kỹ")).not.toBeInTheDocument());
    await waitFor(() => expect(hub.listenerCount("admin.exam-check")).toBe(0));
    const callsWhenDone = getCheckRun.mock.calls.length;
    act(() => {
      hub.emit("admin.exam-check", "run-rt-1");
    });
    expect(getCheckRun).toHaveBeenCalledTimes(callsWhenDone);

    // 404 không retry (chỉ gọi đúng 1 lần rồi chuyển failed).
    const hub2 = createControllableRealtimeHub("healthy");
    mode = "404";
    const callsBefore404 = getCheckRun.mock.calls.length;
    renderWithProviders(
      <RealtimeProvider hub={hub2}>
        <ExamReviewCheck exam={exam} onPreview={() => {}} active />
      </RealtimeProvider>,
    );
    await user.click(await screen.findByRole("button", { name: "Kiểm tra kỹ" }));
    expect(await screen.findByText("Kiểm tra kỹ không hoàn tất")).toBeInTheDocument();
    expect(getCheckRun.mock.calls.length - callsBefore404).toBe(1);
  });

  it("R1-4: 403 trên examCheckRun ẩn trạng thái đang chạy tại chỗ và không lộ lại qua 503", async () => {
    const hub = createControllableRealtimeHub("healthy");
    const exam = await getExam(HSA);
    const initial = (await reviewApi.getExamCheck({ examId: HSA }))!;
    vi.spyOn(reviewApi, "getExamCheck").mockResolvedValue(initial);
    let mode: "running" | "403" | "503" = "running";
    vi.spyOn(reviewApi, "getCheckRun").mockImplementation(async (_e, runId) => {
      if (mode === "403") throw new ExamsApiError(403, "", "FORBIDDEN");
      if (mode === "503") throw new ExamsApiError(503, "", "INTERNAL_ERROR");
      return { runId, state: "RUNNING", result: null, errorCode: null };
    });
    vi.spyOn(reviewApi, "startDeepCheck").mockResolvedValue({ runId: "run-rt-403" });

    const user = userEvent.setup();
    const { client } = renderWithProviders(
      <RealtimeProvider hub={hub}>
        <ExamReviewCheck exam={exam} onPreview={() => {}} active />
      </RealtimeProvider>,
    );

    await user.click(await screen.findByRole("button", { name: "Kiểm tra kỹ" }));
    await waitFor(() => expect(hub.listenerCount("admin.exam-check")).toBe(1));

    mode = "403";
    act(() => {
      hub.emit("admin.exam-check", "run-rt-403");
    });
    await waitFor(() => expect(screen.queryByText("Đang kiểm tra kỹ")).not.toBeInTheDocument());
    expect(await screen.findByText("Kiểm tra kỹ không hoàn tất")).toBeInTheDocument();

    mode = "503";
    await act(async () => {
      await client.refetchQueries({ queryKey: ["exams", "review", HSA, "check-run"] });
    });
    expect(screen.queryByText("Đang kiểm tra kỹ")).not.toBeInTheDocument();
  });
});

