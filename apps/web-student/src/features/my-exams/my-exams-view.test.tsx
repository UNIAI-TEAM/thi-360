import { fireEvent, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { useSyncExternalStore } from "react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { PrepareView } from "@/features/attempt-prepare/prepare-view";
import type { AttemptPrepareResponse } from "@/features/attempt-prepare/api";
import { MY_EXAMS_QUERY_KEY, type MyExamsResponse } from "@/features/my-exams/api";
import { readListReturnUrl } from "@/lib/list-return";
import { renderWithProviders } from "@/test/render";
import { STUDENT_SESSION } from "@/test/storefront-fixtures";
import { MyExamsView } from "./my-exams-view";

const navMocks = vi.hoisted(() => ({
  search: "",
  listeners: new Set<() => void>(),
  setSearch(next: string) {
    this.search = next;
    for (const listener of this.listeners) listener();
  },
  replace: vi.fn((url: string) => {
    const idx = url.indexOf("?");
    navMocks.setSearch(idx >= 0 ? url.slice(idx + 1) : "");
  }),
}));

vi.mock("next/navigation", () => ({
  usePathname: () => "/home",
  useRouter: () => ({ replace: navMocks.replace, push: vi.fn(), refresh: vi.fn() }),
  useSearchParams: () => {
    const search = useSyncExternalStore(
      (cb) => {
        navMocks.listeners.add(cb);
        return () => navMocks.listeners.delete(cb);
      },
      () => navMocks.search,
      () => navMocks.search,
    );
    return new URLSearchParams(search);
  },
}));

beforeEach(() => {
  navMocks.setSearch("");
  navMocks.replace.mockClear();
  window.sessionStorage.clear();
});

const CHECKING_CARD: MyExamsResponse["items"][number] = {
  entitlementId: null,
  code: "HSA-FULL-04",
  name: "Đề thi thử ĐGNL HSA số 4",
  examKind: { code: "HSA", nameVi: "HSA", nameEn: "HSA" },
  format: "FULL",
  scopeLabel: null,
  buildMode: "STANDARD",
  coverUrl: null,
  questionCount: { min: 150, max: 150 },
  durationMinutes: { min: 195, max: 195 },
  attemptsLeft: 0,
  attemptsTotal: 0,
  saleState: "ON_SALE",
  state: "CHECKING",
  activeAttemptId: null,
  activeAttemptState: null,
  resultAttemptId: null,
  hasPendingFulfillment: true,
  pendingOrderCode: "DH261117Q4N8T2",
  actions: ["CHECKING"],
};

const OWNED_CARD: MyExamsResponse["items"][number] = {
  entitlementId: "ent-owned-1",
  code: "HSA-FULL-03",
  name: "Đề thi thử ĐGNL HSA số 3",
  examKind: { code: "HSA", nameVi: "HSA", nameEn: "HSA" },
  format: "FULL",
  scopeLabel: null,
  buildMode: "STANDARD",
  coverUrl: null,
  questionCount: { min: 150, max: 150 },
  durationMinutes: { min: 195, max: 195 },
  attemptsLeft: 2,
  attemptsTotal: 3,
  saleState: "ON_SALE",
  state: "CAN_START",
  activeAttemptId: null,
  activeAttemptState: null,
  resultAttemptId: null,
  hasPendingFulfillment: false,
  pendingOrderCode: null,
  actions: ["START", "BUY_MORE"],
};

describe("MyExamsView · 4 trạng thái AC-17 & AC-18", () => {
  it("đang tải hiện khung giữ chỗ có aria-busy", () => {
    renderWithProviders(<MyExamsView session={STUDENT_SESSION} loadExams={() => new Promise(() => {})} />);

    expect(screen.getByRole("heading", { level: 1, name: "Bài thi của tôi" })).toBeInTheDocument();
    const skeleton = screen.getByRole("status", { name: "Đang tải" });
    expect(skeleton).toHaveAttribute("aria-busy", "true");
    expect(screen.queryByText("Bạn chưa có bài thi nào")).toBeNull();
  });

  it("danh sách rỗng hiện 'Bạn chưa có bài thi nào' kèm nút Khám phá bài thi tới /exams", async () => {
    renderWithProviders(<MyExamsView session={STUDENT_SESSION} loadExams={async () => ({ items: [] })} />);

    expect(await screen.findByRole("heading", { name: "Bạn chưa có bài thi nào" })).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Khám phá bài thi" })).toHaveAttribute("href", "/exams");
  });

  it("có dữ liệu hiện mục Bài đã mua, số lượng, không lặp nút Khám phá bài thi, và khối Đang kiểm tra ở trên", async () => {
    renderWithProviders(
      <MyExamsView
        session={STUDENT_SESSION}
        loadExams={async () => ({ items: [CHECKING_CARD, OWNED_CARD] })}
      />,
    );

    expect(await screen.findByRole("heading", { name: "Bài đã mua" })).toBeInTheDocument();
    expect(screen.getByText("2 bài")).toBeInTheDocument();
    // Thanh trên cùng đã có nút Khám phá, mục Bài đã mua không lặp lại (UNI-3221)
    expect(screen.queryByRole("link", { name: "Khám phá bài thi" })).not.toBeInTheDocument();

    const checkingHeading = screen.getByRole("heading", { name: "Đang kiểm tra" });
    const ownedCardHeading = screen.getByRole("heading", { name: "Đề thi thử ĐGNL HSA số 3" });
    expect(checkingHeading.compareDocumentPosition(ownedCardHeading) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    expect(screen.getByText(/DH261117Q4N8T2/)).toBeInTheDocument();
  });

  it("lỗi tải khi chưa có dữ liệu không bao giờ hiện 'Bạn chưa có bài thi nào' và có nút Thử lại", async () => {
    const loader = vi
      .fn<() => Promise<MyExamsResponse>>()
      .mockRejectedValueOnce(new Error("network"))
      .mockResolvedValueOnce({ items: [OWNED_CARD] });

    renderWithProviders(<MyExamsView session={STUDENT_SESSION} loadExams={loader} />);

    const alert = await screen.findByRole("alert");
    expect(alert).toHaveTextContent("Không tải được danh sách bài thi");
    expect(screen.queryByText("Bạn chưa có bài thi nào")).toBeNull();

    await userEvent.click(screen.getByRole("button", { name: "Thử lại" }));
    expect(await screen.findByRole("heading", { name: "Đề thi thử ĐGNL HSA số 3" })).toBeInTheDocument();
  });

  it("lỗi khi tải lại lúc đang có dữ liệu cũ: giữ thẻ cũ và hiện dải cảnh báo 'Dữ liệu chưa được cập nhật' kèm Thử lại", async () => {
    const reloadLoader = vi
      .fn<() => Promise<MyExamsResponse>>()
      .mockResolvedValueOnce({ items: [CHECKING_CARD, OWNED_CARD] })
      .mockRejectedValueOnce(new Error("timeout"))
      .mockResolvedValueOnce({ items: [OWNED_CARD] });

    renderWithProviders(<MyExamsView session={STUDENT_SESSION} loadExams={reloadLoader} />);
    expect(await screen.findByRole("heading", { name: "Đề thi thử ĐGNL HSA số 4" })).toBeInTheDocument();
    await userEvent.click(screen.getByRole("button", { name: "Tải lại" }));

    const staleAlert = await screen.findByRole("alert");
    expect(staleAlert).toHaveTextContent("Dữ liệu chưa được cập nhật.");
    expect(screen.getByRole("heading", { name: "Đề thi thử ĐGNL HSA số 3" })).toBeInTheDocument();
    expect(screen.queryByText("Bạn chưa có bài thi nào")).toBeNull();

    await userEvent.click(screen.getByRole("button", { name: "Thử lại" }));
    expect(await screen.findByRole("heading", { name: "Đề thi thử ĐGNL HSA số 3" })).toBeInTheDocument();
    expect(screen.queryByRole("alert")).toBeNull();
  });

  it("không trùng React key khi hai thẻ Đang kiểm tra dùng chung pendingOrderCode (R1-17, R1-36) và phân biệt cache key theo userId (R2-15)", async () => {
    expect(MY_EXAMS_QUERY_KEY("stu-a")).not.toEqual(MY_EXAMS_QUERY_KEY("stu-b"));
    const errorSpy = vi.spyOn(console, "error").mockImplementation(() => {});
    try {
      const secondChecking = {
        ...CHECKING_CARD,
        code: "HSA-FULL-05",
        name: "Đề thi thử ĐGNL HSA số 5",
      };
      renderWithProviders(
        <MyExamsView
          session={STUDENT_SESSION}
          loadExams={async () => ({ items: [CHECKING_CARD, secondChecking] })}
        />,
      );

      expect(await screen.findByRole("heading", { name: "Đề thi thử ĐGNL HSA số 4" })).toBeInTheDocument();
      expect(screen.getByRole("heading", { name: "Đề thi thử ĐGNL HSA số 5" })).toBeInTheDocument();
      expect(screen.getByText("2 bài")).toBeInTheDocument();
      const duplicateKeyCalls = errorSpy.mock.calls.filter((args) =>
        args.some((arg) => typeof arg === "string" && arg.includes("same key")),
      );
      expect(duplicateKeyCalls).toHaveLength(0);
    } finally {
      errorSpy.mockRestore();
    }
  });
});

it("filters owned exams without hiding pending fulfillment or dropping purchase actions", async () => {
  const user = userEvent.setup();
  renderWithProviders(<MyExamsView session={STUDENT_SESSION} loadExams={async () => ({
    items: [CHECKING_CARD, { ...OWNED_CARD, name: "Định lượng và số liệu" }],
  })} />);
  await screen.findByRole("heading", { name: "Định lượng và số liệu" });
  await user.type(screen.getByRole("searchbox", { name: "Tìm bài thi" }), "dinh luong");
  expect(screen.getByRole("link", { name: "Mua thêm lượt" })).toBeInTheDocument();
  await user.click(screen.getByRole("button", { name: /Hết lượt/ }));
  expect(screen.queryByRole("heading", { name: "Định lượng và số liệu" })).toBeNull();
  expect(screen.getByRole("link", { name: "Xem đơn" })).toHaveAttribute("href", "/account/orders/DH261117Q4N8T2");
  await user.click(screen.getByRole("button", { name: "Xóa bộ lọc" }));
  expect(screen.getByRole("link", { name: "Bắt đầu" })).toHaveAttribute("href", "/prepare/ent-owned-1");
});

it("UNI-1791: tìm kiếm khớp cả tên lớp phụ trong thẻ gộp Đã mua + lớp", async () => {
  const user = userEvent.setup();
  renderWithProviders(
    <MyExamsView
      session={STUDENT_SESSION}
      loadExams={async () => ({
        items: [
          {
            ...OWNED_CARD,
            entitlementSource: "BOTH",
            classId: "cls-1",
            className: "Lớp 12A1",
            classes: [
              { classId: "cls-1", className: "Lớp 12A1" },
              { classId: "cls-2", className: "Lớp Chuyên Lý" },
            ],
            attemptsLeft: 5,
            attemptsTotal: 5,
          },
        ],
      })}
    />,
  );
  await screen.findByText("Đã mua");
  expect(screen.getByText("Lớp 12A1")).toBeInTheDocument();
  expect(screen.getByText("Lớp Chuyên Lý")).toBeInTheDocument();

  await user.type(screen.getByRole("searchbox", { name: "Tìm bài thi" }), "chuyen ly");
  expect(screen.getByRole("heading", { name: "Đề thi thử ĐGNL HSA số 3" })).toBeInTheDocument();
});

it("UNI-3209: đồng bộ bộ lọc Bài của tôi lên URL, khôi phục khi mở URL và giữ URL khi quay lại từ PrepareView", async () => {
  const user = userEvent.setup();
  const exhaustedCard = {
    ...OWNED_CARD,
    entitlementId: "ent-exh-1",
    code: "HSA-EXH-01",
    name: "Đề thi đã hết lượt",
    state: "EXHAUSTED" as const,
    attemptsLeft: 0,
  };
  const first = renderWithProviders(
    <MyExamsView
      session={STUDENT_SESSION}
      loadExams={async () => ({ items: [OWNED_CARD, exhaustedCard] })}
    />,
  );
  await screen.findByRole("heading", { name: "Đề thi thử ĐGNL HSA số 3" });

  await user.click(screen.getByRole("button", { name: /Có thể bắt đầu/ }));
  expect(navMocks.replace).toHaveBeenCalledWith("/home?state=CAN_START", { scroll: false });

  await user.type(screen.getByRole("searchbox", { name: "Tìm bài thi" }), "hsa");
  await waitFor(() =>
    expect(navMocks.replace).toHaveBeenCalledWith("/home?state=CAN_START&q=hsa", { scroll: false }),
  );
  expect(readListReturnUrl("/home")).toBe("/home?state=CAN_START&q=hsa");
  first.unmount();

  // Mở lại URL có sẵn bộ lọc -> khôi phục đúng trạng thái và ô tìm kiếm
  const reopened = renderWithProviders(
    <MyExamsView
      session={STUDENT_SESSION}
      loadExams={async () => ({ items: [OWNED_CARD, exhaustedCard] })}
    />,
  );
  expect(await screen.findByRole("heading", { name: "Đề thi thử ĐGNL HSA số 3" })).toBeInTheDocument();
  expect(screen.queryByRole("heading", { name: "Đề thi đã hết lượt" })).toBeNull();
  expect(screen.getByRole("searchbox", { name: "Tìm bài thi" })).toHaveValue("hsa");
  reopened.unmount();

  // Vào màn chi tiết chuẩn bị thi -> breadcrumb và nút quay lại dẫn về đúng URL đã lọc
  const prepareData: AttemptPrepareResponse = {
    entitlementId: "ent-owned-1",
    examId: "11111111-1111-1111-1111-111111111111",
    examCode: "HSA-FULL-03",
    examName: "Đề thi thử ĐGNL HSA số 3",
    examKind: { code: "HSA", nameVi: "HSA", nameEn: "HSA" },
    scope: "FULL",
    buildMode: "STANDARD",
    servingStatus: "PUBLISHED",
    timing: "SHARED",
    navigationMode: "FREE",
    attemptsLeft: 2,
    parts: [],
    afterStartChoices: [],
    answerFormats: [],
  };
  renderWithProviders(
    <PrepareView
      entitlementId="ent-owned-1"
      loadCurrentSession={async () => STUDENT_SESSION}
      loadPrepare={async () => prepareData}
    />,
  );

  const main = screen.getByRole("main");
  expect(await within(main).findByRole("link", { name: "Về Bài thi của tôi" })).toHaveAttribute(
    "href",
    "/home?state=CAN_START&q=hsa",
  );
  expect(within(main).getByRole("link", { name: "Bài thi của tôi" })).toHaveAttribute(
    "href",
    "/home?state=CAN_START&q=hsa",
  );
});

describe("MyExamsView · vị trí ảnh bìa (UNI-3351 AC-1)", () => {
  it("đặt object-position theo coverFocus cho thẻ Bài thi của tôi và ảnh nhỏ nhóm bộ đề, mặc định căn giữa", async () => {
    const bundleWithFocus = {
      bundleId: "bnd-focus-1",
      code: "BO-HSA-FOCUS",
      name: "Bộ đề HSA có vị trí ảnh",
      coverUrl: "/api/v1/public/storefront/covers/bundle-focus-1",
      coverFocus: { x: 0.8, y: 0.15 },
    };
    const bundleWithoutFocus = {
      bundleId: "bnd-center-1",
      code: "BO-HSA-CENTER",
      name: "Bộ đề HSA mặc định giữa",
      coverUrl: "/api/v1/public/storefront/covers/bundle-center-1",
      coverFocus: null,
    };
    const cardWithFocus: MyExamsResponse["items"][number] = {
      ...OWNED_CARD,
      entitlementId: "ent-focus-1",
      code: "HSA-FOCUS-01",
      name: "Đề HSA vị trí lệch",
      coverUrl: "/api/v1/public/storefront/covers/exam-focus-1",
      coverFocus: { x: 0.25, y: 0 },
      bundles: [bundleWithFocus],
    };
    const cardDefaultCenter: MyExamsResponse["items"][number] = {
      ...OWNED_CARD,
      entitlementId: "ent-center-1",
      code: "HSA-CENTER-01",
      name: "Đề HSA mặc định giữa",
      coverUrl: "/api/v1/public/storefront/covers/exam-center-1",
      coverFocus: null,
      bundles: [bundleWithoutFocus],
    };
    const cardUndefinedFocus: MyExamsResponse["items"][number] = {
      ...OWNED_CARD,
      entitlementId: "ent-undef-1",
      code: "HSA-UNDEF-01",
      name: "Đề HSA không trường vị trí",
      coverUrl: "/api/v1/public/storefront/covers/exam-undef-1",
    };

    renderWithProviders(
      <MyExamsView
        session={STUDENT_SESSION}
        loadExams={async () => ({ items: [cardWithFocus, cardDefaultCenter, cardUndefinedFocus] })}
      />,
    );

    const focusedGroupHeading = await screen.findByRole("heading", { level: 3, name: "Bộ đề HSA có vị trí ảnh" });
    const focusedGroup = focusedGroupHeading.closest("section")!;
    const focusedBundleImg = focusedGroup.querySelector<HTMLImageElement>(
      'img[src="/api/v1/public/storefront/covers/bundle-focus-1"]',
    );
    expect(focusedBundleImg).not.toBeNull();
    expect(focusedBundleImg!.style.objectPosition).toBe("80% 15%");

    const focusedExamImg = focusedGroup.querySelector<HTMLImageElement>(
      'img[src="/api/v1/public/storefront/covers/exam-focus-1"]',
    );
    expect(focusedExamImg).not.toBeNull();
    expect(focusedExamImg!.style.objectPosition).toBe("25% 0%");

    const centerGroup = screen
      .getByRole("heading", { level: 3, name: "Bộ đề HSA mặc định giữa" })
      .closest("section")!;
    const centerBundleImg = centerGroup.querySelector<HTMLImageElement>(
      'img[src="/api/v1/public/storefront/covers/bundle-center-1"]',
    );
    expect(centerBundleImg).not.toBeNull();
    expect(centerBundleImg!.style.objectPosition).toBe("50% 50%");

    const centerExamImg = centerGroup.querySelector<HTMLImageElement>(
      'img[src="/api/v1/public/storefront/covers/exam-center-1"]',
    );
    expect(centerExamImg).not.toBeNull();
    expect(centerExamImg!.style.objectPosition).toBe("50% 50%");

    const undefExamHeading = screen.getByRole("heading", { level: 3, name: "Đề HSA không trường vị trí" });
    const undefExamImg = undefExamHeading
      .closest("article")!
      .querySelector<HTMLImageElement>('img[src="/api/v1/public/storefront/covers/exam-undef-1"]');
    expect(undefExamImg).not.toBeNull();
    expect(undefExamImg!.style.objectPosition).toBe("50% 50%");

    fireEvent.error(focusedBundleImg!);
    expect(
      focusedGroup.querySelector('img[src="/api/v1/public/storefront/covers/bundle-focus-1"]'),
    ).toBeNull();
    fireEvent.error(focusedExamImg!);
    expect(
      focusedGroup.querySelector('img[src="/api/v1/public/storefront/covers/exam-focus-1"]'),
    ).toBeNull();
    expect(focusedGroup.querySelector(".workspace-cover svg")).not.toBeNull();
  });
});
