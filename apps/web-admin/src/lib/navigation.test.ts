import { Home } from "lucide-react";
import { describe, expect, it } from "vitest";
import {
  filterNavigation,
  HIDDEN_NAV_ITEMS,
  isActivePath,
  NAVIGATION,
  type NavGroup,
  resolveBreadcrumb,
  shortcutItems,
} from "./navigation";

/** Cây giả: mỗi dạng quyền (null, một mã, một trong các mã) có ít nhất một mục. */
const TREE: readonly NavGroup[] = [
  {
    id: "overview",
    items: [{ id: "dashboard", href: "/", icon: Home, permission: null, excludeFromShortcuts: true }],
  },
  {
    id: "users",
    items: [
      { id: "accounts", href: "/users", icon: Home, permission: "USER.VIEW" },
      { id: "classes", href: "/classes", icon: Home, permission: "CLASS.VIEW" },
    ],
  },
  {
    id: "system",
    items: [
      { id: "rbac", href: "/rbac", icon: Home, permission: ["ROLE.VIEW", "PERMISSION.VIEW"] },
      { id: "appearance", href: "/giao-dien", icon: Home, permission: "APPEARANCE.MODIFY" },
    ],
  },
];

const ids = (groups: readonly NavGroup[]) => groups.map((g) => [g.id, g.items.map((i) => i.id)]);

describe("filterNavigation", () => {
  it("bộ quyền quản trị tài khoản: thấy Tài khoản, không thấy Lớp học và nhóm Hệ thống", () => {
    const granted = new Set(["USER.VIEW", "USER.MODIFY"]);

    expect(ids(filterNavigation(TREE, granted))).toEqual([
      ["overview", ["dashboard"]],
      ["users", ["accounts"]],
    ]);
  });

  it("bộ quyền hệ thống: mục có danh sách quyền hiện khi có một trong các mã", () => {
    const granted = new Set(["PERMISSION.VIEW", "APPEARANCE.MODIFY"]);

    expect(ids(filterNavigation(TREE, granted))).toEqual([
      ["overview", ["dashboard"]],
      ["system", ["rbac", "appearance"]],
    ]);
  });

  it("không có quyền nào: chỉ còn mục không đòi quyền", () => {
    expect(ids(filterNavigation(TREE, new Set()))).toEqual([["overview", ["dashboard"]]]);
  });

  it("danh sách quyền rỗng không mở cho ai", () => {
    const tree: NavGroup[] = [
      { id: "g", items: [{ id: "x", href: "/x", icon: Home, permission: [] }] },
    ];

    expect(filterNavigation(tree, new Set(["USER.VIEW"]))).toEqual([]);
  });

  it("không đổi cây gốc", () => {
    filterNavigation(TREE, new Set());

    expect(TREE[1]?.items).toHaveLength(2);
  });
});

describe("shortcutItems", () => {
  it("theo thứ tự menu, đã lọc quyền, bỏ Bảng điều khiển", () => {
    const granted = new Set(["USER.VIEW", "CLASS.VIEW", "ROLE.VIEW"]);

    expect(shortcutItems(TREE, granted).map((i) => i.id)).toEqual(["accounts", "classes", "rbac"]);
  });

  it("không quyền nào: không có lối tắt", () => {
    expect(shortcutItems(TREE, new Set())).toEqual([]);
  });
});

describe("resolveBreadcrumb", () => {
  it("khớp mục theo đường dẫn, kể cả trang con", () => {
    expect(resolveBreadcrumb(TREE, "/users")?.item.id).toBe("accounts");
    expect(resolveBreadcrumb(TREE, "/users/abc")?.group.id).toBe("users");
  });

  it("'/' chỉ khớp Bảng điều khiển, không khớp mọi đường dẫn", () => {
    expect(resolveBreadcrumb(TREE, "/")?.item.id).toBe("dashboard");
    expect(resolveBreadcrumb(TREE, "/khong-co")).toBeNull();
  });

  it("không khớp tiền tố chuỗi ('/users-x' không thuộc '/users')", () => {
    expect(resolveBreadcrumb(TREE, "/users-x")).toBeNull();
  });
});

describe("NAVIGATION của đợt 1", () => {
  it("giữ thứ tự nhóm hiện có, thêm Vận hành trước Hệ thống", () => {
    expect(NAVIGATION.map((g) => g.id)).toEqual(["overview", "users", "content", "commerce", "operations", "system"]);
    const contentGroup = NAVIGATION.find((g) => g.id === "content");
    expect(contentGroup?.items).toEqual(
      expect.arrayContaining([
        expect.objectContaining({
          id: "catalog",
          href: "/catalog",
          permission: "CATALOG.VIEW",
        }),
      ]),
    );
  });

  it("có mục Tùy chỉnh giao diện trong nhóm Hệ thống với quyền APPEARANCE.MODIFY", () => {
    const systemGroup = NAVIGATION.find((g) => g.id === "system");
    expect(systemGroup?.items).toEqual(
      expect.arrayContaining([
        expect.objectContaining({
          id: "appearance",
          href: "/appearance",
          permission: "APPEARANCE.MODIFY",
        }),
      ]),
    );
  });

  it("có mục Phân quyền trong nhóm Hệ thống với quyền ROLE.VIEW hoặc PERMISSION.VIEW", () => {
    const systemGroup = NAVIGATION.find((g) => g.id === "system");
    expect(systemGroup?.items).toEqual(
      expect.arrayContaining([
        expect.objectContaining({
          id: "rbac",
          href: "/rbac",
          permission: ["ROLE.VIEW", "PERMISSION.VIEW"],
        }),
      ]),
    );
  });

  it("bốn trang con của Phân quyền vẫn thuộc mục Phân quyền: sidebar sáng và breadcrumb đúng", () => {
    const rbacItem = NAVIGATION.flatMap((g) => g.items).find((item) => item.id === "rbac")!;
    for (const path of ["/rbac", "/rbac/roles", "/rbac/permissions", "/rbac/users", "/rbac/bulk-assign"]) {
      expect(isActivePath(rbacItem, path), path).toBe(true);
      const trail = resolveBreadcrumb(NAVIGATION, path);
      expect(trail?.group.id, path).toBe("system");
      expect(trail?.item.id, path).toBe("rbac");
    }
  });

  it("có mục Tài khoản trong nhóm Người dùng với quyền USER.VIEW", () => {
    const usersGroup = NAVIGATION.find((g) => g.id === "users");
    expect(usersGroup?.items).toEqual(
      expect.arrayContaining([
        expect.objectContaining({
          id: "accounts",
          href: "/users",
          permission: "USER.VIEW",
        }),
      ]),
    );
  });

  it("có mục Lớp học trong nhóm Người dùng với quyền CLASS.VIEW và breadcrumb khớp /classes/[id]", () => {
    const usersGroup = NAVIGATION.find((g) => g.id === "users");
    expect(usersGroup?.items).toEqual(
      expect.arrayContaining([
        expect.objectContaining({
          id: "classes",
          href: "/classes",
          permission: "CLASS.VIEW",
        }),
      ]),
    );
    const trail = resolveBreadcrumb(NAVIGATION, "/classes/123");
    expect(trail?.group.id).toBe("users");
    expect(trail?.item.id).toBe("classes");
  });
  it("có mục Cấu hình AI trong nhóm Hệ thống với quyền AI_CONFIG.MANAGE, ẩn khi thiếu quyền", () => {
    const systemGroup = NAVIGATION.find((g) => g.id === "system");
    expect(systemGroup?.items).toEqual(
      expect.arrayContaining([
        expect.objectContaining({
          id: "aiConfig",
          href: "/ai-config",
          permission: "AI_CONFIG.MANAGE",
        }),
      ]),
    );

    const withManage = new Set(["AI_CONFIG.MANAGE"]);
    const visibleWith = filterNavigation(NAVIGATION, withManage);
    expect(visibleWith.find((g) => g.id === "system")?.items.map((item) => item.id)).toEqual(["aiConfig"]);
    expect(shortcutItems(NAVIGATION, withManage).map((item) => item.id)).toContain("aiConfig");

    const withoutManage = new Set([
      "USER.VIEW",
      "ROLE.VIEW",
      "PERMISSION.VIEW",
      "APPEARANCE.MODIFY",
      "AUDIT.VIEW",
    ]);
    const visibleWithout = filterNavigation(NAVIGATION, withoutManage);
    expect(visibleWithout.find((g) => g.id === "system")?.items.map((item) => item.id)).not.toContain("aiConfig");
    expect(shortcutItems(NAVIGATION, withoutManage).map((item) => item.id)).not.toContain("aiConfig");

    const trail = resolveBreadcrumb(NAVIGATION, "/ai-config");
    expect(trail?.group.id).toBe("system");
    expect(trail?.item.id).toBe("aiConfig");
  });
});

describe("mục nội dung theo quyền (B8: bỏ cờ dữ liệu mẫu)", () => {
  const contentIds = (granted: string[]) =>
    filterNavigation(NAVIGATION, new Set(granted))
      .find((g) => g.id === "content")
      ?.items.map((item) => item.id);

  it("Ngân hàng câu hỏi, Bài thi và Chấm tự luận đứng đầu nhóm Nội dung", () => {
    const contentGroup = NAVIGATION.find((g) => g.id === "content");
    expect(contentGroup?.items.map((item) => item.id)).toEqual(["questions", "exams", "grading", "catalog"]);
    // Màn chấm một câu tự luận vẫn thuộc mục Chấm tự luận.
    expect(resolveBreadcrumb(NAVIGATION, "/grading/item-001")?.item.id).toBe("grading");
  });

  it("mọi mục Nội dung hiện theo đúng quyền xem, riêng /grading chấp nhận VIEW, MODIFY hoặc MANAGE (AC-4)", () => {
    expect(contentIds(["CATALOG.VIEW"])).toEqual(["catalog"]);
    expect(contentIds(["QUESTION.VIEW", "EXAM.VIEW", "GRADING.VIEW"])).toEqual(["questions", "exams", "grading"]);
    expect(contentIds(["EXAM.VIEW"])).toEqual(["exams"]);
    expect(contentIds(["GRADING.VIEW"])).toEqual(["grading"]);
    expect(contentIds(["GRADING.MODIFY"])).toEqual(["grading"]);
    expect(contentIds(["GRADING.MANAGE"])).toEqual(["grading"]);

    // Vai trò Người chấm (GRADING.VIEW + GRADING.MODIFY): sidebar chỉ có Bảng điều khiển và Chấm tự luận.
    const graderGroups = filterNavigation(NAVIGATION, new Set(["GRADING.VIEW", "GRADING.MODIFY"]));
    expect(ids(graderGroups)).toEqual([
      ["overview", ["dashboard"]],
      ["content", ["grading"]],
    ]);

    // Breadcrumb khớp các tab con /grading/approvals, /grading/appeals và /grading/stats.
    expect(resolveBreadcrumb(NAVIGATION, "/grading/approvals")?.item.id).toBe("grading");
    expect(resolveBreadcrumb(NAVIGATION, "/grading/appeals")?.item.id).toBe("grading");
    expect(resolveBreadcrumb(NAVIGATION, "/grading/stats")?.item.id).toBe("grading");
  });
});

describe("menu của đợt 3 (FA-1 & FA-4)", () => {
  const visible = (granted: string[]) => filterNavigation(NAVIGATION, new Set(granted), []);
  const idsOf = (groups: readonly NavGroup[], groupId: string) =>
    groups.find((group) => group.id === groupId)?.items.map((item) => item.id);

  it("menu thương mại theo quyền: mỗi mục chỉ hiện khi có đúng quyền của mục, kể cả vai trò tùy chỉnh", () => {
    const commerce = NAVIGATION.find((group) => group.id === "commerce");
    expect(commerce?.items.map((item) => [item.id, item.permission])).toEqual([
      ["promotions", "PROMOTION.VIEW"],
      ["orders", "ORDER.VIEW"],
      ["bundles", "EXAM.VIEW"],
    ]);

    expect(idsOf(visible(["PROMOTION.VIEW"]), "commerce")).toEqual(["promotions"]);
    expect(idsOf(visible(["ORDER.VIEW"]), "commerce")).toEqual(["orders"]);
    expect(idsOf(visible(["EXAM.VIEW"]), "commerce")).toEqual(["bundles"]);
    expect(idsOf(visible(["PROMOTION.VIEW", "EXAM.VIEW"]), "commerce")).toEqual(["promotions", "bundles"]);
    // Quyền sửa không thay quyền xem; quyền của mục khác không mở mục này.
    expect(idsOf(visible(["PROMOTION.MODIFY", "ORDER.REFUND", "USER.VIEW"]), "commerce")).toBeUndefined();
    expect(idsOf(visible([]), "commerce")).toBeUndefined();
  });

  it("mục lượt thi hiện", () => {
    // UNI-3164: Lượt thi nằm đầu nhóm Vận hành; không còn nhóm Học viên.
    const operations = NAVIGATION.find((group) => group.id === "operations");
    expect(operations?.items[0]).toEqual(
      expect.objectContaining({ id: "attempts", href: "/attempts", permission: "ATTEMPT.VIEW" }),
    );
    expect(NAVIGATION.find((group) => group.id === "learners")).toBeUndefined();

    // Có ATTEMPT.VIEW: hiện ở sidebar (nhóm Vận hành) và thẻ lối tắt.
    const withAttemptView = new Set(["ATTEMPT.VIEW"]);
    expect(idsOf(filterNavigation(NAVIGATION, withAttemptView), "operations")).toEqual(["attempts"]);
    expect(shortcutItems(NAVIGATION, withAttemptView).map((item) => item.id)).toContain("attempts");

    // Thiếu ATTEMPT.VIEW (dù có ATTEMPT.MODIFY hoặc GRADING.VIEW): ẩn ở cả sidebar và lối tắt.
    const withoutAttemptView = new Set(["ATTEMPT.MODIFY", "GRADING.VIEW", "USER.VIEW"]);
    expect(idsOf(filterNavigation(NAVIGATION, withoutAttemptView), "operations")).toBeUndefined();
    expect(shortcutItems(NAVIGATION, withoutAttemptView).map((item) => item.id)).not.toContain("attempts");

    // Mục Chấm tự luận hiện theo bất kỳ quyền GRADING.VIEW / GRADING.MODIFY / GRADING.MANAGE.
    expect(idsOf(filterNavigation(NAVIGATION, new Set(["GRADING.VIEW"])), "content")).toEqual(["grading"]);
    expect(idsOf(filterNavigation(NAVIGATION, new Set(["GRADING.MODIFY"])), "content")).toEqual(["grading"]);
    expect(idsOf(filterNavigation(NAVIGATION, new Set(["GRADING.MANAGE"])), "content")).toEqual(["grading"]);
    expect(idsOf(filterNavigation(NAVIGATION, new Set(["ATTEMPT.VIEW"])), "content")).toBeUndefined();

    // Lượt thi không nằm trong nhóm Người dùng và breadcrumb khớp /attempts/[id].
    expect(idsOf(filterNavigation(NAVIGATION, new Set(["ATTEMPT.VIEW", "USER.VIEW"])), "users")).toEqual(["accounts"]);
    expect(resolveBreadcrumb(NAVIGATION, "/attempts/abc")?.group.id).toBe("operations");
  });

  it("danh sách ẩn đã rỗng sau FA-4; bundles hiện ở sidebar và lối tắt khi có EXAM.VIEW và ẩn khi thiếu EXAM.VIEW", () => {
    expect([...HIDDEN_NAV_ITEMS]).toEqual([]);

    const everything = new Set(["PROMOTION.VIEW", "ORDER.VIEW", "EXAM.VIEW", "ATTEMPT.VIEW", "USER.VIEW"]);
    const groups = filterNavigation(NAVIGATION, everything);
    const shown = groups.flatMap((group) => group.items.map((item) => item.id));
    expect(shown).toContain("attempts");
    expect(shown).toContain("promotions");
    expect(shown).toContain("orders");
    expect(shown).toContain("bundles");
    expect(idsOf(groups, "commerce")).toEqual(["promotions", "orders", "bundles"]);
    expect(idsOf(groups, "operations")).toEqual(["attempts"]);
    expect(idsOf(groups, "content")).toEqual(["exams"]);

    const shortcuts = shortcutItems(NAVIGATION, everything).map((item) => item.id);
    expect(shortcuts).toContain("attempts");
    expect(shortcuts).toContain("promotions");
    expect(shortcuts).toContain("orders");
    expect(shortcuts).toContain("bundles");
    expect(shortcuts).toContain("exams");

    // Khi có EXAM.VIEW riêng lẻ: bundles hiện ở cả sidebar và lối tắt.
    const onlyExamView = new Set(["EXAM.VIEW"]);
    expect(idsOf(filterNavigation(NAVIGATION, onlyExamView), "commerce")).toEqual(["bundles"]);
    expect(shortcutItems(NAVIGATION, onlyExamView).map((item) => item.id)).toContain("bundles");

    // Khi thiếu EXAM.VIEW: bundles ẩn ở cả sidebar và lối tắt.
    const withoutExamView = new Set(["PROMOTION.VIEW", "ORDER.VIEW", "EXAM.MODIFY", "EXAM.PUBLISH"]);
    const noBundlesGroups = filterNavigation(NAVIGATION, withoutExamView);
    expect(idsOf(noBundlesGroups, "commerce")).toEqual(["promotions", "orders"]);
    expect(shortcutItems(NAVIGATION, withoutExamView).map((item) => item.id)).not.toContain("bundles");
  });

  it("mục khuyến mãi hiện ở sidebar và lối tắt khi có PROMOTION.VIEW", () => {
    const granted = new Set(["PROMOTION.VIEW"]);
    const groups = filterNavigation(NAVIGATION, granted);
    expect(idsOf(groups, "commerce")).toEqual(["promotions"]);
    expect(shortcutItems(NAVIGATION, granted).map((item) => item.id)).toContain("promotions");
  });

  it("mục đơn hàng hiện ở sidebar và lối tắt khi có ORDER.VIEW (AC-20)", () => {
    const granted = new Set(["ORDER.VIEW"]);
    const groups = filterNavigation(NAVIGATION, granted);
    expect(idsOf(groups, "commerce")).toEqual(["orders"]);
    expect(shortcutItems(NAVIGATION, granted).map((item) => item.id)).toContain("orders");
  });

  it("truyền danh sách ẩn tùy chỉnh vẫn lọc đúng", () => {
    const granted = new Set(["PROMOTION.VIEW", "ORDER.VIEW", "EXAM.VIEW", "ATTEMPT.VIEW"]);
    const groups = filterNavigation(NAVIGATION, granted, ["attempts"]);
    expect(idsOf(groups, "commerce")).toEqual(["promotions", "orders", "bundles"]);
    expect(idsOf(groups, "operations")).toBeUndefined();
  });
});

describe("operations entry points", () => {
  it.each([
    ["desk", "/support", "SUPPORT.VIEW", "operations"],
    ["reports", "/reports", "REPORT.VIEW", "operations"],
    ["journal", "/audit", "AUDIT.VIEW", "system"],
  ] as const)("%s requires a reachable destination, current scope and read permission", (id, href, read, group) => {
    const all = NAVIGATION.flatMap((section) => section.items);
    const entry = all.find((item) => item.id === id);
    expect(entry).toMatchObject({ href, permission: read });
    const granted = new Set([read]);
    expect(shortcutItems(NAVIGATION, granted).some((item) => item.id === id)).toBe(false);
    expect(resolveBreadcrumb(NAVIGATION, href)).toBeNull();

    const available = { entries: new Set([id]), permissions: granted };
    const visible = filterNavigation(NAVIGATION, granted, [], available.entries);
    expect(shortcutItems(NAVIGATION, granted, available.entries)).toContain(entry);
    expect(visible.find((section) => section.id === group)?.items).toContain(entry);
    expect(resolveBreadcrumb(visible, href, available)?.item).toBe(entry);
    expect(resolveBreadcrumb(NAVIGATION, href, { ...available, permissions: new Set() })).toBeNull();
    expect(filterNavigation(NAVIGATION, new Set([read.replace("VIEW", "MODIFY")]), [], available.entries)
      .flatMap((section) => section.items)).not.toContain(entry);
    expect(filterNavigation(NAVIGATION, new Set(), [], available.entries)
      .flatMap((section) => section.items)).not.toContain(entry);
  });

  it("mục Gửi thông báo nằm trong nhóm Vận hành với quyền ANNOUNCEMENT.VIEW (ĐT 49)", () => {
    const operations = NAVIGATION.find((group) => group.id === "operations");
    expect(operations?.items).toEqual(
      expect.arrayContaining([
        expect.objectContaining({
          id: "announcements",
          href: "/announcements",
          permission: "ANNOUNCEMENT.VIEW",
        }),
      ]),
    );

    const withView = new Set(["ANNOUNCEMENT.VIEW"]);
    expect(
      filterNavigation(NAVIGATION, withView)
        .find((group) => group.id === "operations")
        ?.items.map((item) => item.id),
    ).toEqual(["announcements"]);
    expect(shortcutItems(NAVIGATION, withView).map((item) => item.id)).toEqual(["announcements"]);

    const withoutView = new Set(["USER.VIEW", "ATTEMPT.VIEW"]);
    expect(
      filterNavigation(NAVIGATION, withoutView)
        .find((group) => group.id === "operations")
        ?.items.map((item) => item.id),
    ).toEqual(["attempts"]);
    expect(shortcutItems(NAVIGATION, withoutView).map((item) => item.id)).not.toContain(
      "announcements",
    );

    for (const path of ["/announcements", "/announcements/new", "/announcements/abc", "/announcements/abc/edit"]) {
      const trail = resolveBreadcrumb(NAVIGATION, path);
      expect(trail?.group.id, path).toBe("operations");
      expect(trail?.item.id, path).toBe("announcements");
    }
  });

  it("mục Nhóm hỗ trợ chỉ phụ thuộc SUPPORT.MANAGE, tách biệt với hàng chờ /support (ĐT-O 10, 11)", () => {
    const operations = NAVIGATION.find((group) => group.id === "operations");
    expect(operations).toBeDefined();
    const deskItem = operations?.items.find((item) => item.id === "desk");
    const groupsItem = operations?.items.find((item) => item.id === "supportGroups");
    if (!deskItem || !groupsItem) throw new Error("Thiếu mục desk hoặc supportGroups trong NAVIGATION");

    expect(groupsItem).toMatchObject({
      id: "supportGroups",
      href: "/support/groups",
      permission: "SUPPORT.MANAGE",
    });

    // Người chỉ có SUPPORT.MANAGE (không có nhóm hay quyền desk) thấy Nhóm hỗ trợ và Ngày nghỉ lễ, không thấy Hỗ trợ.
    const onlyManage = new Set(["SUPPORT.MANAGE"]);
    const manageVisible = filterNavigation(NAVIGATION, onlyManage);
    expect(manageVisible.find((group) => group.id === "operations")?.items.map((item) => item.id)).toEqual([
      "supportGroups",
      "supportHolidays",
    ]);
    expect(shortcutItems(NAVIGATION, onlyManage).map((item) => item.id)).toEqual([
      "supportGroups",
      "supportHolidays",
    ]);

    // Người chỉ có quyền desk + nhóm thấy Hỗ trợ và Ngày nghỉ lễ, không thấy Nhóm hỗ trợ.
    const onlyDesk = new Set(["SUPPORT.VIEW", "SUPPORT.MODIFY"]);
    const deskEntries = new Set(["desk"] as const);
    const deskVisible = filterNavigation(NAVIGATION, onlyDesk, [], deskEntries);
    expect(deskVisible.find((group) => group.id === "operations")?.items.map((item) => item.id)).toEqual([
      "desk",
      "supportHolidays",
    ]);
    expect(shortcutItems(NAVIGATION, onlyDesk, deskEntries).map((item) => item.id)).toEqual([
      "desk",
      "supportHolidays",
    ]);

    // Khi ở /support/groups hoặc /support/groups/[id]: chỉ Nhóm hỗ trợ sáng, không sáng nhầm Hỗ trợ.
    for (const path of ["/support/groups", "/support/groups/g-1"]) {
      expect(isActivePath(groupsItem, path), path).toBe(true);
      expect(isActivePath(deskItem, path), path).toBe(false);
      const trail = resolveBreadcrumb(NAVIGATION, path);
      expect(trail?.group.id, path).toBe("operations");
      expect(trail?.item.id, path).toBe("supportGroups");
    }
    expect(isActivePath(deskItem, "/support")).toBe(true);
    expect(isActivePath(deskItem, "/support/incidents")).toBe(true);
    expect(isActivePath(groupsItem, "/support")).toBe(false);
  });

  it("mục Ngày nghỉ lễ hiện với SUPPORT.VIEW hoặc SUPPORT.MANAGE, không sáng nhầm Hỗ trợ (UNI-3372)", () => {
    const operations = NAVIGATION.find((group) => group.id === "operations");
    const deskItem = operations?.items.find((item) => item.id === "desk");
    const holidaysItem = operations?.items.find((item) => item.id === "supportHolidays");
    if (!deskItem || !holidaysItem) throw new Error("Thiếu mục desk hoặc supportHolidays trong NAVIGATION");

    expect(holidaysItem).toMatchObject({
      id: "supportHolidays",
      href: "/support/holidays",
      permission: ["SUPPORT.VIEW", "SUPPORT.MANAGE"],
    });

    expect(
      filterNavigation(NAVIGATION, new Set(["SUPPORT.VIEW"]))
        .find((group) => group.id === "operations")
        ?.items.map((item) => item.id),
    ).toEqual(["supportHolidays"]);
    expect(
      filterNavigation(NAVIGATION, new Set(["SUPPORT.MANAGE"]))
        .find((group) => group.id === "operations")
        ?.items.map((item) => item.id),
    ).toEqual(["supportGroups", "supportHolidays"]);
    expect(
      filterNavigation(NAVIGATION, new Set(["ORDER.VIEW"]))
        .find((group) => group.id === "operations"),
    ).toBeUndefined();

    expect(isActivePath(holidaysItem, "/support/holidays")).toBe(true);
    expect(isActivePath(deskItem, "/support/holidays")).toBe(false);
    const trail = resolveBreadcrumb(NAVIGATION, "/support/holidays");
    expect(trail?.group.id).toBe("operations");
    expect(trail?.item.id).toBe("supportHolidays");
  });
});
