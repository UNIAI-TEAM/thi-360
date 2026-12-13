import { focusRing } from "@thi360/ui";
import { act, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import { addToCart } from "@/features/cart/cart-lock";
import enMessages from "@/messages/en.json";
import { studentContainer } from "@/lib/styles";
import { renderWithProviders } from "@/test/render";
import * as support from "@/features/support/submission";
import { StudentHeader } from "./student-header";
import { StudentWorkspaceMain } from "./student-workspace";

const nav = vi.hoisted(() => ({ pathname: "/" }));
vi.mock("next/navigation", () => ({ usePathname: () => nav.pathname }));

const STUDENT = {
  id: "u-stu",
  username: "student01",
  fullName: "Học viên 01",
  realm: "APP" as const,
  access: "EXAM" as const,
  permissions: [],
  homeUrl: "http://localhost:3000/home",
};

describe("StudentHeader", () => {
  it("khách thấy Đăng nhập, Đăng ký; không có điều hướng; nút giao diện và ngôn ngữ còn đó (AC-14)", () => {
    nav.pathname = "/";
    renderWithProviders(<StudentHeader account={{ kind: "guest" }} />);

    const banner = screen.getByRole("banner");
    expect(within(banner).getByRole("link", { name: "Đăng nhập" })).toHaveAttribute("href", "/login");
    expect(within(banner).getByRole("link", { name: "Đăng ký" })).toHaveAttribute("href", "/register");
    expect(within(banner).queryByRole("navigation")).toBeNull();
    expect(within(banner).queryByRole("button", { name: "Menu tài khoản" })).toBeNull();
    expect(within(banner).getByRole("button", { name: "Chuyển sang chế độ tối" })).toBeInTheDocument();
    expect(within(banner).getByRole("button", { name: "Chọn ngôn ngữ" })).toBeInTheDocument();
  });

  it("khách ở trang con: Đăng nhập, Đăng ký mang callbackUrl về đúng trang đó", () => {
    nav.pathname = "/exams/HSA-FULL-01";
    renderWithProviders(<StudentHeader account={{ kind: "guest" }} />);

    expect(screen.getByRole("link", { name: "Đăng nhập" })).toHaveAttribute(
      "href",
      "/login?callbackUrl=%2Fexams%2FHSA-FULL-01",
    );
    expect(screen.getByRole("link", { name: "Đăng ký" })).toHaveAttribute(
      "href",
      "/register?callbackUrl=%2Fexams%2FHSA-FULL-01",
    );
  });

  it("đã đăng nhập thấy Bài thi của tôi, Lịch sử, Phân tích luyện thi, Đơn của tôi và menu tài khoản (AC-20, UNI-3149)", () => {
    nav.pathname = "/home";
    renderWithProviders(<StudentHeader account={{ kind: "user", session: STUDENT }} />);

    const banner = screen.getByRole("banner");
    const navigation = within(banner).getByRole("navigation", { name: "Điều hướng chính" });
    const links = within(navigation).getAllByRole("link");
    expect(links.map((link) => [link.textContent, link.getAttribute("href")])).toEqual([
      ["Bài thi của tôi", "/home"],
      ["Lịch sử", "/history"],
      ["Phân tích luyện thi", "/history/analysis"],
      ["Đơn của tôi", "/account/orders"],
    ]);
    expect(within(navigation).getByRole("link", { name: "Bài thi của tôi" })).toHaveAttribute("aria-current", "page");
    expect(within(navigation).getByRole("link", { name: "Lịch sử" })).not.toHaveAttribute("aria-current");
    expect(within(navigation).getByRole("link", { name: "Phân tích luyện thi" })).not.toHaveAttribute("aria-current");
    expect(within(navigation).queryByRole("link", { name: "Hồ sơ" })).toBeNull();
    expect(within(navigation).getByRole("link", { name: "Đơn của tôi" })).not.toHaveAttribute("aria-current");
    expect(within(banner).getByRole("button", { name: "Menu tài khoản" })).toBeInTheDocument();
    expect(within(banner).queryByRole("link", { name: "Đăng nhập" })).toBeNull();
    expect(within(banner).queryByRole("link", { name: "Đăng ký" })).toBeNull();
    expect(within(banner).getByRole("button", { name: "Chuyển sang chế độ tối" })).toBeInTheDocument();
    expect(within(banner).getByRole("button", { name: "Chọn ngôn ngữ" })).toBeInTheDocument();
  });

  it.each(["default", "landing"] as const)("mục điều hướng có icon ở header %s (UNI-3166)", (variant) => {
    renderWithProviders(<StudentHeader account={{ kind: "user", session: STUDENT }} variant={variant} />);
    for (const name of ["Bài thi của tôi", "Lịch sử", "Phân tích luyện thi", "Đơn của tôi"]) {
      expect(screen.getByRole("link", { name }).querySelector("svg")).not.toBeNull();
    }
  });

  it("đánh dấu Lịch sử đang chọn khi ở trang /history", () => {
    nav.pathname = "/history";
    renderWithProviders(<StudentHeader account={{ kind: "user", session: STUDENT }} />);

    expect(screen.getByRole("link", { name: "Lịch sử" })).toHaveAttribute("aria-current", "page");
    expect(screen.getByRole("link", { name: "Bài thi của tôi" })).not.toHaveAttribute("aria-current");
  });

  it("tài khoản quản trị chỉ có menu tài khoản, không có điều hướng dẫn tới trang của học viên (R1-9)", () => {
    nav.pathname = "/";
    renderWithProviders(
      <StudentHeader
        account={{ kind: "user", session: { ...STUDENT, access: "MANAGE", permissions: ["USER.VIEW"] } }}
      />,
    );

    const banner = screen.getByRole("banner");
    expect(within(banner).queryByRole("navigation")).toBeNull();
    expect(within(banner).queryByRole("link", { name: "Bài thi của tôi" })).toBeNull();
    expect(within(banner).queryByRole("link", { name: "Hồ sơ" })).toBeNull();
    expect(within(banner).getByRole("button", { name: "Menu tài khoản" })).toBeInTheDocument();
  });

  it("mục điều hướng đánh dấu trang hiện tại cả với trang con", () => {
    nav.pathname = "/account/orders/DH-1";
    renderWithProviders(<StudentHeader account={{ kind: "user", session: STUDENT }} />);

    expect(screen.getByRole("link", { name: "Đơn của tôi" })).toHaveAttribute("aria-current", "page");
    expect(screen.getByRole("link", { name: "Bài thi của tôi" })).not.toHaveAttribute("aria-current");
  });

  it("ở /history/analysis chỉ Phân tích luyện thi đang chọn, Lịch sử không sáng cùng (UNI-3149)", () => {
    nav.pathname = "/history/analysis";
    renderWithProviders(<StudentHeader account={{ kind: "user", session: STUDENT }} />);

    expect(screen.getByRole("link", { name: "Phân tích luyện thi" })).toHaveAttribute("aria-current", "page");
    expect(screen.getByRole("link", { name: "Lịch sử" })).not.toHaveAttribute("aria-current");
  });

  it("phiên đang tải giữ chỗ nút tài khoản, chưa hiện Đăng nhập hay điều hướng", () => {
    nav.pathname = "/";
    renderWithProviders(<StudentHeader account={{ kind: "loading" }} />);

    expect(screen.getByTestId("user-menu-placeholder")).toBeInTheDocument();
    expect(screen.queryByRole("link", { name: "Đăng nhập" })).toBeNull();
    expect(screen.queryByRole("navigation")).toBeNull();
    expect(screen.getByRole("button", { name: "Chọn ngôn ngữ" })).toBeInTheDocument();
  });

  it("tiếng Anh: nhãn lấy từ file dịch, không lẫn tiếng Việt", () => {
    nav.pathname = "/";
    const view = renderWithProviders(<StudentHeader account={{ kind: "guest" }} />, {
      locale: "en",
      messages: enMessages,
    });
    expect(screen.getByRole("link", { name: "Sign in" })).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Register" })).toBeInTheDocument();
    view.unmount();

    renderWithProviders(<StudentHeader account={{ kind: "user", session: STUDENT }} />, {
      locale: "en",
      messages: enMessages,
    });
    expect(screen.getByRole("navigation", { name: "Main navigation" })).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "My exams" })).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "History" })).toHaveAttribute("href", "/history");
    expect(screen.getByRole("link", { name: "Practice analysis" })).toHaveAttribute("href", "/history/analysis");
    expect(screen.getByRole("link", { name: "My orders" })).toHaveAttribute("href", "/account/orders");
  });

  it("đánh dấu Đơn của tôi đang chọn cả ở chi tiết đơn", () => {
    nav.pathname = "/account/orders/DH261117K7M2Q9";
    renderWithProviders(<StudentHeader account={{ kind: "user", session: STUDENT }} />);

    expect(screen.getByRole("link", { name: "Đơn của tôi" })).toHaveAttribute("aria-current", "page");
    expect(screen.getByRole("link", { name: "Bài thi của tôi" })).not.toHaveAttribute("aria-current");
  });

  it.each(["default", "landing"] as const)(
    "logo đầu trang (%s) có vòng focus nhìn thấy và vùng chạm tối thiểu 44px trên màn cảm ứng",
    (variant) => {
      nav.pathname = "/";
      renderWithProviders(<StudentHeader account={{ kind: "guest" }} variant={variant} />);

      const logoLink = within(screen.getByRole("banner")).getByRole("link", { name: "Thi360" });
      expect(logoLink).toHaveClass(...focusRing.split(" "), "pointer-coarse:min-h-11");
    },
  );

  it.each([
    [true, "/account/support"],
    [false, "/#support"],
  ])("menu Hỗ trợ theo trạng thái tiếp nhận (mở: %s)", async (intakeAllowed, href) => {
    const api = support.supportApi(null);
    vi.spyOn(api, "getMySupportIntakeState").mockResolvedValue({ intakeAllowed });
    const factory = vi.spyOn(support, "supportApi").mockReturnValue(api);
    try {
      renderWithProviders(<StudentHeader account={{ kind: "user", session: STUDENT }} />);
      await waitFor(() => expect(factory).toHaveBeenCalled());
      const user = userEvent.setup();
      screen.getByRole("button", { name: "Menu tài khoản" }).focus();
      await user.keyboard("{Enter}");
      await waitFor(() => expect(screen.getByRole("menuitem", { name: "Hỗ trợ" })).toHaveAttribute("href", href));
    } finally { vi.restoreAllMocks(); }
  });

  it("trên trang hỗ trợ, menu Hỗ trợ trỏ về chính trang và không đọc lại quyền gửi phiếu", async () => {
    nav.pathname = "/account/support";
    const factory = vi.spyOn(support, "supportApi");
    try {
      renderWithProviders(<StudentHeader account={{ kind: "user", session: STUDENT }} />);
      const user = userEvent.setup();
      screen.getByRole("button", { name: "Menu tài khoản" }).focus();
      await user.keyboard("{Enter}");
      expect(screen.getByRole("menuitem", { name: "Hỗ trợ" })).toHaveAttribute("href", "/account/support");
      expect(factory).not.toHaveBeenCalled();
    } finally { vi.restoreAllMocks(); nav.pathname = "/"; }
  });

  it.each(["default", "landing"] as const)(
    "khung nội dung thanh đầu trang (%s) dùng chung chuẩn studentContainer (max-w 1440px, px-4 sm:px-6)",
    (variant) => {
      nav.pathname = "/";
      renderWithProviders(<StudentHeader account={{ kind: "user", session: STUDENT }} variant={variant} />);

      const banner = screen.getByRole("banner");
      const inner = banner.querySelector("div");
      expect(inner).not.toBeNull();
      expect(inner!).toHaveClass(...studentContainer.split(" "));
    },
  );

  it("khung nội dung chính không gian học viên dùng chung chuẩn studentContainer", () => {
    renderWithProviders(
      <StudentWorkspaceMain>
        <p>Nội dung</p>
      </StudentWorkspaceMain>,
    );

    const main = screen.getByRole("main");
    expect(main).toHaveClass(...studentContainer.split(" "));
  });

  it("nút Khám phá trỏ tới /exams, hiện cả trên màn hẹp và đánh dấu đang chọn khi ở /exams", () => {
    nav.pathname = "/home";
    const view = renderWithProviders(<StudentHeader account={{ kind: "user", session: STUDENT }} />);

    const banner = screen.getByRole("banner");
    const exploreLink = within(banner).getByRole("link", { name: "Khám phá" });
    expect(exploreLink).toHaveAttribute("href", "/exams");
    expect(exploreLink).not.toHaveAttribute("aria-current");
    expect(exploreLink).toHaveClass(
      "bg-primary-fill",
      "text-on-primary",
      "rounded-full",
      "pointer-coarse:after:absolute",
    );
    expect(exploreLink).not.toHaveClass("hidden");
    expect(within(exploreLink).getByText("Khám phá")).toHaveClass("sr-only", "sm:not-sr-only");
    view.unmount();

    nav.pathname = "/exams";
    const activeView = renderWithProviders(
      <StudentHeader account={{ kind: "user", session: STUDENT }} />,
    );
    const activeExplore = within(screen.getByRole("banner")).getByRole("link", { name: "Khám phá" });
    expect(activeExplore).toHaveAttribute("aria-current", "page");
    expect(activeExplore).toHaveClass("ring-2", "ring-primary-text", "underline");
    activeView.unmount();

    nav.pathname = "/home";
    const enView = renderWithProviders(
      <StudentHeader account={{ kind: "user", session: STUDENT }} />,
      { locale: "en", messages: enMessages },
    );
    expect(within(screen.getByRole("banner")).getByRole("link", { name: "Explore" })).toHaveAttribute("href", "/exams");
    enView.unmount();

    nav.pathname = "/";
    const landingGuest = renderWithProviders(<StudentHeader account={{ kind: "guest" }} variant="landing" />);
    expect(within(screen.getByRole("banner")).getByRole("link", { name: "Chọn bài thi" })).toHaveAttribute("href", "/exams");
    expect(within(screen.getByRole("banner")).getByRole("link", { name: "FAQ" })).toHaveAttribute("href", "#faq");
    landingGuest.unmount();

    renderWithProviders(
      <StudentHeader
        account={{ kind: "user", session: { ...STUDENT, access: "MANAGE", permissions: ["USER.VIEW"] } }}
      />,
    );
    expect(within(screen.getByRole("banner")).queryByRole("link", { name: "Khám phá" })).toBeNull();
  });

  it("học viên thấy cùng một header ở mọi màn, kể cả landing; bản tiếp thị chỉ cho khách ở landing (UNI-3169)", () => {
    nav.pathname = "/";
    for (const variant of ["default", "landing"] as const) {
      const view = renderWithProviders(<StudentHeader account={{ kind: "user", session: STUDENT }} variant={variant} />);
      const banner = screen.getByRole("banner");
      expect(banner).toHaveClass("workspace-head");
      expect(within(banner).getByRole("navigation")).toHaveClass("workspace-nav");
      view.unmount();
    }
    const guest = renderWithProviders(<StudentHeader account={{ kind: "guest" }} variant="landing" />);
    expect(screen.getByRole("banner")).not.toHaveClass("workspace-head");
    guest.unmount();
  });

  it("liên kết bỏ qua tới nội dung chỉ có khi trang truyền đích skipTo", () => {
    const plain = renderWithProviders(<StudentHeader account={{ kind: "user", session: STUDENT }} />);
    expect(within(screen.getByRole("banner")).queryByRole("link", { name: "Đến nội dung" })).toBeNull();
    plain.unmount();
    renderWithProviders(<StudentHeader account={{ kind: "user", session: STUDENT }} skipTo="#student-work" />);
    expect(screen.getByRole("banner").querySelector('a[href="#student-work"]')).not.toBeNull();
  });

  it.each(["/account/orders", "/account/support"])(
    "wordmark đầu trang (%s) co gọn dưới sm để vừa 320px, giữ h-9 từ sm trở lên",
    (pathname) => {
      nav.pathname = pathname;
      renderWithProviders(<StudentHeader account={{ kind: "user", session: STUDENT }} />);

      const wordmark = within(screen.getByRole("banner")).getByRole("img", { name: "Thi360" });
      expect(wordmark).toHaveClass("h-auto", "w-21", "min-[370px]:w-25", "sm:h-9", "sm:w-auto");
    },
  );

  it("khách ở trang công khai (default) co gọn đệm và cỡ chữ nút dưới sm để không tràn ở 390px", () => {
    nav.pathname = "/dieu-khoan-giao-dich-chung";
    renderWithProviders(<StudentHeader account={{ kind: "guest" }} />);

    const banner = screen.getByRole("banner");
    expect(within(banner).getByRole("link", { name: "Đăng nhập" })).toHaveClass(
      "h-11",
      "px-1.5",
      "text-field-label",
      "sm:px-4",
      "sm:text-label",
    );
    expect(within(banner).getByRole("link", { name: "Đăng ký" })).toHaveClass(
      "h-11",
      "px-2",
      "text-field-label",
      "sm:px-4",
      "sm:text-label",
    );
  });

  it("chuông thông báo nằm giữa nhóm giao diện/ngôn ngữ và menu tài khoản cho học viên; ẩn với khách, loading và quản trị", () => {
    nav.pathname = "/home";
    const studentView = renderWithProviders(<StudentHeader account={{ kind: "user", session: STUDENT }} />);
    const banner = screen.getByRole("banner");
    const localeBtn = within(banner).getByRole("button", { name: "Chọn ngôn ngữ" });
    const bellBtn = within(banner).getByRole("button", { name: "Thông báo" });
    const menuBtn = within(banner).getByRole("button", { name: "Menu tài khoản" });

    expect(
      Boolean(localeBtn.compareDocumentPosition(bellBtn) & Node.DOCUMENT_POSITION_FOLLOWING),
    ).toBe(true);
    expect(
      Boolean(bellBtn.compareDocumentPosition(menuBtn) & Node.DOCUMENT_POSITION_FOLLOWING),
    ).toBe(true);
    studentView.unmount();

    const guestView = renderWithProviders(<StudentHeader account={{ kind: "guest" }} />);
    expect(screen.queryByRole("button", { name: /Thông báo/ })).toBeNull();
    guestView.unmount();

    const loadingView = renderWithProviders(<StudentHeader account={{ kind: "loading" }} />);
    expect(screen.queryByRole("button", { name: /Thông báo/ })).toBeNull();
    loadingView.unmount();

    const adminView = renderWithProviders(
      <StudentHeader
        account={{ kind: "user", session: { ...STUDENT, access: "MANAGE", permissions: ["USER.VIEW"] } }}
      />,
    );
    expect(screen.queryByRole("button", { name: /Thông báo/ })).toBeNull();
    adminView.unmount();
  });

  afterEach(() => {
    window.localStorage.clear();
  });

  it("học viên thấy biểu tượng giỏ hàng dẫn tới /cart kèm số dòng cập nhật live; khách thấy biểu tượng giỏ dẫn tới /login?callbackUrl=%2Fcart; quản trị viên không thấy", async () => {
    nav.pathname = "/home";
    const guestView = renderWithProviders(<StudentHeader account={{ kind: "guest" }} />);
    const guestCartLink = within(screen.getByRole("banner")).getByRole("link", { name: "Giỏ hàng" });
    expect(guestCartLink).toHaveAttribute("href", "/login?callbackUrl=%2Fcart");
    expect(guestCartLink.querySelector("[data-cart-count]")).toBeNull();
    guestView.unmount();

    const adminView = renderWithProviders(
      <StudentHeader account={{ kind: "user", session: { ...STUDENT, access: "MANAGE", permissions: ["USER.VIEW"] } }} />,
    );
    expect(within(screen.getByRole("banner")).queryByRole("link", { name: /Giỏ hàng/ })).toBeNull();
    adminView.unmount();

    const studentView = renderWithProviders(<StudentHeader account={{ kind: "user", session: STUDENT }} />);
    const cartLink = within(screen.getByRole("banner")).getByRole("link", { name: "Giỏ hàng" });
    expect(cartLink).toHaveAttribute("href", "/cart");
    expect(cartLink.querySelector("[data-cart-count]")).toBeNull();

    await act(async () => {
      await addToCart(STUDENT.id, "HSA-01");
    });

    await waitFor(() => {
      const updated = within(screen.getByRole("banner")).getByRole("link", { name: "Giỏ hàng (1 sản phẩm)" });
      expect(updated.querySelector("[data-cart-count]")).toHaveTextContent("1");
    });

    studentView.unmount();
    nav.pathname = "/cart";
    renderWithProviders(<StudentHeader account={{ kind: "user", session: STUDENT }} />, {
      locale: "en",
      messages: enMessages,
    });
    const enCartLink = within(screen.getByRole("banner")).getByRole("link", { name: "Cart (1 item)" });
    expect(enCartLink).toHaveAttribute("aria-current", "page");
  });
});
