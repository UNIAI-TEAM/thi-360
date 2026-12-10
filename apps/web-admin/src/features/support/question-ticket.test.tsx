import { afterEach, expect, it, vi } from "vitest";
import { fireEvent, screen, within } from "@testing-library/react";
import * as api from "@thi360/api-client";
import en from "@/messages/en.json";
import viMessages from "@/messages/vi.json";
import { renderWithProviders } from "@/test/render";
import { Detail } from "./detail";
import { Queue } from "./queue";

const nav = vi.hoisted(() => ({ search: "", replace: vi.fn() }));
const sessionState = vi.hoisted(() => ({
  status: "ready" as const,
  session: {
    realm: "APP" as "APP" | "MASTER",
    id: "staff-1",
    username: "desk-staff",
    permissions: ["SUPPORT.VIEW", "SUPPORT.MODIFY"],
    homeUrl: "/",
  },
}));

vi.mock("next/navigation", () => ({
  usePathname: () => "/support",
  useSearchParams: () => new URLSearchParams(nav.search),
  useRouter: () => ({ replace: nav.replace }),
}));
vi.mock("@/features/session/session-provider", () => ({
  useSession: () => sessionState,
}));

const ticketId = "10000000-0000-4000-8000-000000000216";
const questionId = "10000000-0000-4000-8000-000000000104";
const outputId = "10000000-0000-4000-8000-000000001104";

afterEach(() => {
  vi.restoreAllMocks();
  nav.search = "";
  nav.replace.mockClear();
  sessionState.session.realm = "APP";
  sessionState.session.permissions = ["SUPPORT.VIEW", "SUPPORT.MODIFY"];
});

it.each([
  { width: 1100, locale: "vi", role: "table", rowRole: "tr", category: "Lỗi câu hỏi", queueName: "Hàng chờ hỗ trợ" },
  { width: 320, locale: "vi", role: "list", rowRole: "li", category: "Lỗi câu hỏi", queueName: "Hàng chờ hỗ trợ" },
  { width: 1100, locale: "en", role: "table", rowRole: "tr", category: "Question issue", queueName: "Support queue" },
] as const)(
  "renders internal SYSTEM QUESTION ticket with em-dash owner at width=$width ($locale)",
  async ({ width, locale, role, rowRole, category, queueName }) => {
    vi.spyOn(HTMLElement.prototype, "getBoundingClientRect").mockReturnValue(
      new DOMRect(0, 0, width, 100),
    );
    vi.spyOn(api, "searchSupportQueue").mockResolvedValue({
      total: 1,
      items: [
        {
          ticketId,
          category: "QUESTION",
          channel: "SYSTEM",
          state: "NEW",
          receivedAt: "2026-12-09T02:15:00Z",
        },
      ],
    });
    renderWithProviders(<Queue />, {
      locale,
      messages: locale === "en" ? en : viMessages,
    });
    const link = await screen.findByRole("link", {
      name: `${category} · #${ticketId.slice(0, 8)}`,
    });
    const area = screen.getByRole(role, { name: queueName });
    const row = link.closest(rowRole)!;
    expect(area).toContainElement(link);
    expect(row).toHaveTextContent(category);
    expect(row).toHaveTextContent("SYSTEM");
    expect(row).toHaveTextContent("—");
    expect(row).not.toHaveTextContent(ticketId);
    expect(row).not.toHaveTextContent("Chưa xác định");
    expect(row).not.toHaveTextContent("Unknown");
  },
);

it("shows question conflict details and opens the published AI output drawer", async () => {
  vi.spyOn(api, "getSupportDeskTicket").mockResolvedValue({
    version: 1,
    queueId: "queue-intake",
    ownerId: undefined,
    channel: "SYSTEM",
    destination: { kind: "AI_OUTPUT", key: outputId },
    questionConflict: {
      questionId,
      versionNo: 3,
      description: "Đề ghi bốn số hạng, chú thích ghi năm số hạng.",
      reportCount: 2,
      outputId,
    },
    ticket: {
      ticketId,
      category: "QUESTION",
      state: "NEW",
      receivedAt: "2026-12-09T02:15:00Z",
    },
  });
  vi.spyOn(api, "listSupportDeskMessages").mockResolvedValue({
    publicMessages: [],
    internalNotes: [],
    nextCursor: undefined,
  });
  vi.spyOn(api, "getSupportTicketHistory").mockResolvedValue({ items: [] });
  const readAi = vi.spyOn(api, "getSupportDeskAiSource").mockResolvedValue({
    outputId,
    feature: "EXPLANATION",
    locale: "vi",
    schemaVersion: 1,
    promptVersion: 1,
    createdAt: "2026-12-09T02:14:00Z",
    publishedAt: "2026-12-09T02:14:05Z",
    content: {
      whyCorrect: "Tổng bốn số hạng là 26. Chú thích không thống nhất với yêu cầu của đề.",
    },
    question: {
      questionId,
      versionNo: 3,
      questionCode: "HSA-Q104",
      stem: "Tính tổng bốn số hạng đầu của cấp số cộng.",
      outcome: "CORRECT",
      options: [],
    },
  });

  renderWithProviders(<Detail id={ticketId} />);

  expect(await screen.findByText("Thông tin lỗi câu hỏi")).toBeVisible();
  expect(screen.getByText("SYSTEM")).toBeVisible();
  expect(screen.queryByText(questionId)).toBeNull();
  expect(screen.getByText("Phiên bản 3")).toBeVisible();
  expect(screen.getByText("2 lần báo")).toBeVisible();
  expect(screen.getByText("Đề ghi bốn số hạng, chú thích ghi năm số hạng.")).toBeVisible();
  expect(readAi).not.toHaveBeenCalled();

  fireEvent.click(screen.getAllByRole("button", { name: "Mở bản AI" })[0]!);
  const drawer = await screen.findByRole("dialog");
  expect(readAi).toHaveBeenCalledWith(expect.anything(), ticketId);
  expect(within(drawer).getByText("Bản AI đã công bố")).toBeVisible();
  expect(await within(drawer).findByText("HSA-Q104")).toBeVisible();
  expect(within(drawer).getByText("v3")).toBeVisible();
  expect(
    within(drawer).getByText(
      "Tổng bốn số hạng là 26. Chú thích không thống nhất với yêu cầu của đề.",
    ),
  ).toBeVisible();
});

it("allows platform admin (MASTER realm) to inspect internal question tickets and open AI output", async () => {
  sessionState.session.realm = "MASTER";
  vi.spyOn(api, "getSupportDeskTicket").mockResolvedValue({
    version: 1,
    queueId: "other-queue",
    ownerId: undefined,
    channel: "SYSTEM",
    destination: { kind: "AI_OUTPUT", key: outputId },
    questionConflict: {
      questionId,
      versionNo: 4,
      description: "Phát hiện mâu thuẫn đáp án.",
      reportCount: 1,
      outputId,
    },
    ticket: {
      ticketId,
      category: "QUESTION",
      state: "NEW",
      receivedAt: "2026-12-09T03:00:00Z",
    },
  });
  vi.spyOn(api, "listSupportDeskMessages").mockResolvedValue({
    publicMessages: [],
    internalNotes: [],
    nextCursor: undefined,
  });
  vi.spyOn(api, "getSupportTicketHistory").mockResolvedValue({ items: [] });
  vi.spyOn(api, "getSupportDeskAiSource").mockResolvedValue({
    outputId,
    feature: "EXPLANATION",
    locale: "vi",
    publishedAt: "2026-12-09T02:59:00Z",
    content: { summary: "Nội dung AI cho platform admin." },
  });

  renderWithProviders(<Detail id={ticketId} />);
  fireEvent.click((await screen.findAllByRole("button", { name: "Mở bản AI" }))[0]!);
  const drawer = await screen.findByRole("dialog");
  expect(await within(drawer).findByText("Nội dung AI cho platform admin.")).toBeVisible();
});

it("renders question conflict details and AI drawer in English without Vietnamese strings", async () => {
  vi.spyOn(api, "getSupportDeskTicket").mockResolvedValue({
    version: 1,
    queueId: "queue-intake",
    ownerId: undefined,
    channel: "SYSTEM",
    destination: { kind: "AI_OUTPUT", key: outputId },
    questionConflict: {
      questionId,
      versionNo: 3,
      description: "Stem mentions four terms while note mentions five.",
      reportCount: 2,
      outputId,
    },
    ticket: {
      ticketId,
      category: "QUESTION",
      state: "NEW",
      receivedAt: "2026-12-09T02:15:00Z",
    },
  });
  vi.spyOn(api, "listSupportDeskMessages").mockResolvedValue({
    publicMessages: [],
    internalNotes: [],
    nextCursor: undefined,
  });
  vi.spyOn(api, "getSupportTicketHistory").mockResolvedValue({ items: [] });
  vi.spyOn(api, "getSupportDeskAiSource").mockResolvedValue({
    outputId,
    feature: "EXPLANATION",
    locale: "en",
    publishedAt: "2026-12-09T02:14:05Z",
    content: { whyCorrect: "Four terms add up to 26." },
    question: {
      questionId,
      versionNo: 3,
      questionCode: "HSA-Q104",
      stem: "Find the sum of the first four terms.",
      outcome: "CORRECT",
      options: [{ label: "B", text: "26", correct: true, chosen: true }],
    },
  });

  renderWithProviders(<Detail id={ticketId} />, { locale: "en", messages: en });
  expect(await screen.findByText("Question issue details")).toBeVisible();
  expect(screen.getByText("Version 3")).toBeVisible();
  expect(screen.getByText("2 reports")).toBeVisible();
  fireEvent.click(screen.getAllByRole("button", { name: "Open AI output" })[0]!);
  const drawer = await screen.findByRole("dialog");
  expect(await within(drawer).findByText("Four terms add up to 26.")).toBeVisible();
  expect(within(drawer).getByText("Correct answer")).toBeVisible();
  expect(within(drawer).getByText("Student choice")).toBeVisible();
  expect(drawer.textContent).not.toMatch(/[àáảãạăằắẳẵặâầấẩẫậèéẻẽẹêềếểễệìíỉĩịòóỏõọôồốổỗộơờớởỡợùúủũụưừứửữựỳýỷỹỵđ]/i);
});
