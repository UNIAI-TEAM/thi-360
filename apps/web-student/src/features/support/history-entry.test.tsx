import { fireEvent, screen } from "@testing-library/react";
import { afterEach, expect, it, vi } from "vitest";
import { AttemptHistoryView } from "@/features/attempt-history/history-view";
import { installContainerWidth } from "@/test/container-width";
import { renderWithProviders } from "@/test/render";
import { STUDENT_SESSION } from "@/test/storefront-fixtures";

vi.mock("next/navigation", () => ({ usePathname: () => "/history", useRouter: () => ({}), useSearchParams: () => new URLSearchParams("kind=HSA&page=2") }));
afterEach(() => { vi.restoreAllMocks(); });
it.each([320,1280])("links only completed history items to their exact support context at %i px", async width => {
  installContainerWidth(width);
  const id = crypto.randomUUID();
  renderWithProviders(<AttemptHistoryView loadCurrentSession={async () => STUDENT_SESSION} loadHistory={async () => ({
    items: [{attemptId:id, examName:"Finished exam", attemptNo:3, examKindCode:"HSA", state:"SCORED", action:"VIEW_RESULT", startedAt:"2026-01-01T00:00:00Z"},
      {attemptId:crypto.randomUUID(), examName:"Running exam", examKindCode:"HSA", state:"IN_PROGRESS", action:"CONTINUE", startedAt:"2026-01-02T00:00:00Z"}],
    page:1, size:20, totalItems:22, totalPages:2 })} loadExamKinds={async () => []} loadSubjects={async () => []}/>);
  if (width === 320) fireEvent.click(await screen.findByText("Hỗ trợ lượt thi này", { selector:"summary" }));
  const entry = await screen.findByRole("link", {name:width === 320 ? /^Finished exam ·/ : "Hỗ trợ lượt thi này"});
  const url = new URL(entry.getAttribute("href")!, location.origin);
  expect(url.searchParams.get("source")).toBe(id);
  expect(url.searchParams.get("from")).toBe("/history?kind=HSA&page=2#support-"+id);
  expect(document.querySelectorAll('a[href^="/account/support/new"]')).toHaveLength(1);
});
