import { screen } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import { GradingLayoutView } from "../components/grading-layout-view";
import { makeSession, renderGradingUi } from "./grading-fixtures";

const pathnameMock = vi.hoisted(() => ({ value: "/grading" }));
vi.mock("next/navigation", () => ({
  usePathname: () => pathnameMock.value,
  useRouter: () => ({ push: vi.fn(), replace: vi.fn() }),
  useSearchParams: () => new URLSearchParams(),
}));

describe("AC-4: GradingLayoutView phân quyền tab theo GRADING.VIEW / MODIFY / MANAGE", () => {
  it("phiên chỉ có GRADING.VIEW + GRADING.MODIFY thấy tab Hàng chờ, không thấy Thống kê và Cài đặt", async () => {
    pathnameMock.value = "/grading";
    renderGradingUi(
      <GradingLayoutView>
        <div>Queue body</div>
      </GradingLayoutView>,
      { session: makeSession({ permissions: ["GRADING.VIEW", "GRADING.MODIFY"] }) },
    );

    expect(await screen.findByRole("link", { name: "Hàng chờ" })).toHaveAttribute(
      "aria-current",
      "page",
    );
    expect(screen.queryByRole("link", { name: "Chờ duyệt" })).not.toBeInTheDocument();
    expect(screen.queryByRole("link", { name: "Phúc khảo" })).not.toBeInTheDocument();
    expect(screen.queryByRole("link", { name: "Thống kê" })).not.toBeInTheDocument();
    expect(screen.queryByRole("link", { name: "Cài đặt" })).not.toBeInTheDocument();
    expect(screen.getByText("Queue body")).toBeInTheDocument();
  });

  it("phiên chỉ có GRADING.MODIFY (không VIEW, không MANAGE) vẫn vào được Hàng chờ", async () => {
    pathnameMock.value = "/grading";
    renderGradingUi(
      <GradingLayoutView>
        <div>Modify-only queue</div>
      </GradingLayoutView>,
      { session: makeSession({ permissions: ["GRADING.MODIFY"] }) },
    );

    expect(await screen.findByText("Modify-only queue")).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Hàng chờ" })).toBeInTheDocument();
    expect(screen.queryByRole("link", { name: "Chờ duyệt" })).not.toBeInTheDocument();
    expect(screen.queryByRole("link", { name: "Phúc khảo" })).not.toBeInTheDocument();
    expect(screen.queryByRole("link", { name: "Thống kê" })).not.toBeInTheDocument();
  });

  it("phiên không có GRADING.MANAGE mở trực tiếp /grading/stats, /grading/approvals, /grading/appeals bị chặn 403", async () => {
    for (const path of ["/grading/stats", "/grading/approvals", "/grading/appeals"]) {
      pathnameMock.value = path;
      const { unmount } = renderGradingUi(
        <GradingLayoutView>
          <div>Secret manage body</div>
        </GradingLayoutView>,
        { session: makeSession({ permissions: ["GRADING.VIEW", "GRADING.MODIFY"] }) },
      );

      expect(await screen.findByText("Bạn không có quyền vào trang này")).toBeInTheDocument();
      expect(screen.queryByText("Secret manage body")).not.toBeInTheDocument();
      unmount();
    }
  });

  it("phiên có GRADING.MANAGE hoặc super admin (MASTER) thấy đủ 5 tab Hàng chờ, Chờ duyệt, Phúc khảo, Thống kê, Cài đặt", async () => {
    pathnameMock.value = "/grading/approvals";
    const { unmount } = renderGradingUi(
      <GradingLayoutView>
        <div>Approvals body</div>
      </GradingLayoutView>,
      { session: makeSession({ permissions: ["GRADING.MANAGE"] }) },
    );

    expect(await screen.findByRole("link", { name: "Hàng chờ" })).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Chờ duyệt" })).toHaveAttribute("aria-current", "page");
    expect(screen.getByRole("link", { name: "Phúc khảo" })).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Thống kê" })).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Cài đặt" })).toBeInTheDocument();
    expect(screen.getByText("Approvals body")).toBeInTheDocument();
    unmount();

    pathnameMock.value = "/grading/appeals";
    renderGradingUi(
      <GradingLayoutView>
        <div>Appeals body</div>
      </GradingLayoutView>,
      { session: makeSession({ realm: "MASTER", permissions: [] }) },
    );
    expect(await screen.findByRole("link", { name: "Phúc khảo" })).toHaveAttribute(
      "aria-current",
      "page",
    );
    expect(screen.getByText("Appeals body")).toBeInTheDocument();
  });
});
