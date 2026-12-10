import { render, screen, waitFor } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import {
  clearListScrollPosition,
  readListReturnUrl,
  readListScrollPosition,
  useListReturnHref,
  useListScrollRestore,
  useRecordListReturn,
  validateListReturnHref,
  writeListReturnUrl,
  writeListScrollPosition,
} from "./list-return";

function Recorder({ listPath, href }: { listPath: string; href: string }) {
  useRecordListReturn(listPath, href);
  return null;
}

function Reader({ listPath }: { listPath: string }) {
  const href = useListReturnHref(listPath);
  return <a href={href}>Back</a>;
}

function ScrollHarness({ listPath, href, ready }: { listPath: string; href: string; ready: boolean }) {
  useListScrollRestore(listPath, href, ready);
  return <div>list</div>;
}

describe("list-return shared helper", () => {
  beforeEach(() => {
    window.sessionStorage.clear();
  });

  afterEach(() => {
    vi.restoreAllMocks();
  });

  it("records and reads filtered list URLs per list path and falls back to base path", () => {
    expect(readListReturnUrl("/exams")).toBe("/exams");

    writeListReturnUrl("/exams", "/exams?kind=HSA&q=toan&sort=PRICE_ASC");
    writeListReturnUrl("/account/orders", "/account/orders?state=FULFILLED&page=2");

    expect(readListReturnUrl("/exams")).toBe("/exams?kind=HSA&q=toan&sort=PRICE_ASC");
    expect(readListReturnUrl("/account/orders")).toBe("/account/orders?state=FULFILLED&page=2");
    expect(readListReturnUrl("/home")).toBe("/home");
  });

  it("rejects external, protocol-relative, or mismatched-path URLs", () => {
    expect(validateListReturnHref("/exams", "https://evil.example/exams?q=1")).toBeNull();
    expect(validateListReturnHref("/exams", "//evil.example/exams")).toBeNull();
    expect(validateListReturnHref("/exams", "/home?state=CAN_START")).toBeNull();
    expect(validateListReturnHref("/exams", "/exams?kind=HSA\nLocation: evil")).toBeNull();

    window.sessionStorage.setItem("thi360:list-return:/exams", "https://evil.example/phish");
    expect(readListReturnUrl("/exams")).toBe("/exams");
  });

  it("degrades safely when sessionStorage throws", () => {
    vi.spyOn(Storage.prototype, "setItem").mockImplementation(() => {
      throw new Error("QuotaExceededError");
    });
    vi.spyOn(Storage.prototype, "getItem").mockImplementation(() => {
      throw new Error("SecurityError");
    });

    expect(() => writeListReturnUrl("/exams", "/exams?kind=HSA")).not.toThrow();
    expect(readListReturnUrl("/exams")).toBe("/exams");
  });

  it("hooks record list URL and expose saved href in detail views", () => {
    const rec = render(<Recorder listPath="/history" href="/history?kind=HSA&page=2" />);
    rec.unmount();

    render(<Reader listPath="/history" />);
    expect(screen.getByRole("link", { name: "Back" })).toHaveAttribute("href", "/history?kind=HSA&page=2");
  });

  it("saves and restores scroll position once for matching filtered URL", async () => {
    const scrollTo = vi.fn();
    vi.spyOn(window, "scrollTo").mockImplementation(scrollTo);

    writeListScrollPosition("/exams", "/exams?kind=HSA", 480);
    expect(readListScrollPosition("/exams", "/exams?kind=HSA")).toBe(480);
    expect(readListScrollPosition("/exams", "/exams?kind=TSA")).toBeNull();

    render(<ScrollHarness listPath="/exams" href="/exams?kind=HSA" ready={true} />);

    await waitFor(() => {
      expect(scrollTo).toHaveBeenCalledWith({ top: 480, behavior: "instant" });
    });
    expect(readListScrollPosition("/exams", "/exams?kind=HSA")).toBeNull();

    writeListScrollPosition("/exams", "/exams?kind=HSA", 120);
    clearListScrollPosition("/exams");
    expect(readListScrollPosition("/exams", "/exams?kind=HSA")).toBeNull();
  });
});
