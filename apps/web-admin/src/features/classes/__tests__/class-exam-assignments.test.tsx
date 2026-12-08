import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import { SessionProvider } from "@/features/session/session-provider";
import type { Session } from "@/features/session/types";
import { installContainerWidth, PHONE_CONTENT_WIDTH } from "@/test/container-width";
import { TEST_ADMIN_SESSION } from "@/test/fixtures";
import { renderWithProviders } from "@/test/render";
import {
  type AssignableBundleItem,
  type AssignableExamItem,
  type ClassDetail,
  type ClassesApiDeps,
  type ClassExamAssignmentItem,
  defaultClassesApiDeps,
} from "../api";
import { ClassDetailView } from "../components/class-detail-view";

const routerMock = vi.hoisted(() => ({ push: vi.fn() }));
vi.mock("next/navigation", () => ({
  useRouter: () => routerMock,
}));

const BASE_CLASS: ClassDetail = {
  id: "00000000-0000-4000-8000-000000000301",
  code: "LOP-HSA-01",
  name: "Lớp HSA 01",
  description: "Nhóm ôn HSA chuyên sâu",
  ownerUserId: "00000000-0000-4000-8000-000000000002",
  ownerUsername: "ops.admin",
  ownerFullName: "Vận hành CSKH",
  status: "ACTIVE",
  memberCount: 2,
  version: 0,
  createdAt: "2026-11-10T08:00:00Z",
  updatedAt: "2026-11-10T08:00:00Z",
};

const ASSIGNABLE_EXAMS: AssignableExamItem[] = [
  {
    examId: "00000000-0000-4000-8000-000000000801",
    code: "HSA-FULL-01",
    name: "Đề luyện tập HSA FULL số 01",
    versionNo: 2,
    examKind: {
      code: "HSA",
      nameVi: "Đánh giá năng lực HSA",
      nameEn: "HSA Aptitude Test",
    },
    scope: "FULL",
    buildMode: "STANDARD",
    defaultResultView: "FULL_SOLUTION",
    activeInClass: false,
  },
  {
    examId: "00000000-0000-4000-8000-000000000802",
    code: "HSA-PART-02",
    name: "Đề tư duy định lượng tuần 2",
    versionNo: 1,
    examKind: {
      code: "HSA",
      nameVi: "Đánh giá năng lực HSA",
      nameEn: "HSA Aptitude Test",
    },
    scope: "PART",
    buildMode: "REVIEW",
    defaultResultView: "SCORE_AND_ANSWERS",
    activeInClass: true,
  },
];

const ASSIGNABLE_BUNDLES: AssignableBundleItem[] = [
  {
    bundleId: "00000000-0000-4000-8000-000000000851",
    code: "BDL-HSA-01",
    name: "Bộ đề luyện thi HSA tổng hợp",
    versionNo: 1,
    examKind: {
      code: "HSA",
      nameVi: "Đánh giá năng lực HSA",
      nameEn: "HSA Aptitude Test",
    },
    defaultResultView: "FULL_SOLUTION",
    examCount: 2,
    exams: [
      {
        examId: ASSIGNABLE_EXAMS[0]!.examId,
        code: ASSIGNABLE_EXAMS[0]!.code,
        name: ASSIGNABLE_EXAMS[0]!.name,
        versionNo: 2,
        activeInClass: false,
      },
      {
        examId: "00000000-0000-4000-8000-000000000803",
        code: "HSA-VAN-03",
        name: "Đề luyện Ngữ văn HSA 03",
        versionNo: 1,
        activeInClass: false,
      },
    ],
    activeInClass: false,
  },
];

const ACTIVE_ASSIGNMENT: ClassExamAssignmentItem = {
  id: "00000000-0000-4000-8000-000000000901",
  classId: BASE_CLASS.id,
  examId: ASSIGNABLE_EXAMS[0]!.examId,
  examCode: ASSIGNABLE_EXAMS[0]!.code,
  examName: ASSIGNABLE_EXAMS[0]!.name,
  examVersionNo: 2,
  examKind: ASSIGNABLE_EXAMS[0]!.examKind,
  scope: "FULL",
  attemptsGranted: 3,
  resultView: "FULL_SOLUTION",
  autoGrantNewMembers: true,
  status: "ACTIVE",
  note: "Bài kiểm tra tuần 1",
  assignedBy: "00000000-0000-4000-8000-000000000002",
  assignedByUsername: "ops.admin",
  assignedAt: "2026-11-22T08:00:00Z",
  revokedBy: null,
  revokedByUsername: null,
  revokedAt: null,
  revokeReason: null,
  grantedMembersCount: 2,
  totalAttemptsUsed: 1,
  totalAttemptsLeft: 5,
  totalAttemptsRevoked: 0,
};

function makeDeps(overrides: Partial<ClassesApiDeps> = {}): Partial<ClassesApiDeps> {
  return {
    ...defaultClassesApiDeps,
    getClass: vi.fn<ClassesApiDeps["getClass"]>(async () => BASE_CLASS),
    listClassMembers: vi.fn<ClassesApiDeps["listClassMembers"]>(async () => ({
      items: [],
      page: 0,
      size: 20,
      totalItems: 0,
      totalPages: 0,
    })),
    listClassExamAssignments: vi.fn<ClassesApiDeps["listClassExamAssignments"]>(async () => []),
    listAssignableClassExams: vi.fn<ClassesApiDeps["listAssignableClassExams"]>(
      async () => ASSIGNABLE_EXAMS,
    ),
    listAssignableClassBundles: vi.fn<ClassesApiDeps["listAssignableClassBundles"]>(async () => []),
    assignClassExams: vi.fn<ClassesApiDeps["assignClassExams"]>(async (_classId, body) => ({
      assignments: [
        {
          ...ACTIVE_ASSIGNMENT,
          attemptsGranted: body.attemptsGranted,
          resultView: body.resultView,
          autoGrantNewMembers: body.autoGrantNewMembers ?? true,
          note: body.note ?? null,
        },
      ],
      totalGrantsCreated: 2,
    })),
    updateClassExamAssignment: vi.fn<ClassesApiDeps["updateClassExamAssignment"]>(
      async (_classId, _assignmentId, body) => ({
        ...ACTIVE_ASSIGNMENT,
        autoGrantNewMembers: body.autoGrantNewMembers,
      }),
    ),
    revokeClassExamAssignment: vi.fn<ClassesApiDeps["revokeClassExamAssignment"]>(async () => ({
      assignment: {
        ...ACTIVE_ASSIGNMENT,
        status: "REVOKED",
        revokedAt: "2026-11-22T09:00:00Z",
        totalAttemptsLeft: 0,
        totalAttemptsRevoked: 5,
      },
      attemptsRevoked: 5,
    })),
    updateClassBundleAssignment: vi.fn<ClassesApiDeps["updateClassBundleAssignment"]>(
      async () => [],
    ),
    revokeClassBundleAssignment: vi.fn<ClassesApiDeps["revokeClassBundleAssignment"]>(
      async () => ({
        assignments: [],
        attemptsRevoked: 0,
      }),
    ),
    ...overrides,
  };
}

function renderDetail(deps: Partial<ClassesApiDeps>, session: Session = TEST_ADMIN_SESSION) {
  return renderWithProviders(
    <SessionProvider loadSession={async () => session}>
      <ClassDetailView classId={BASE_CLASS.id} deps={deps} />
    </SessionProvider>,
  );
}

afterEach(() => {
  vi.unstubAllGlobals();
});

describe("ClassExamAssignmentsSection (UNI-2774)", () => {
  it("hien trang thai trong va cho phep giao bai thi dang xuat ban cho lop", async () => {
    const user = userEvent.setup();
    let assignments: ClassExamAssignmentItem[] = [];
    const assignClassExams = vi.fn<ClassesApiDeps["assignClassExams"]>(async (_classId, body) => {
      const created: ClassExamAssignmentItem = {
        ...ACTIVE_ASSIGNMENT,
        attemptsGranted: body.attemptsGranted,
        resultView: body.resultView,
        autoGrantNewMembers: body.autoGrantNewMembers ?? true,
        note: body.note ?? null,
      };
      assignments = [created];
      return { assignments: [created], totalGrantsCreated: 2 };
    });

    const deps = makeDeps({
      listClassExamAssignments: vi.fn(async () => assignments),
      assignClassExams,
    });

    renderDetail(deps);

    expect(await screen.findByText("Chưa có bài thi nào được giao")).toBeInTheDocument();

    const assignButtons = await screen.findAllByRole("button", { name: "Giao bài thi" });
    await user.click(assignButtons[0]!);

    const dialog = await screen.findByRole("dialog", { name: /Giao bài thi cho lớp LOP-HSA-01/ });
    expect(await within(dialog).findByText("Đã có đợt đang hiệu lực")).toBeInTheDocument();

    await user.click(
      within(dialog).getByRole("checkbox", { name: /Đề luyện tập HSA FULL số 01/ }),
    );

    const attemptsInput = within(dialog).getByLabelText(/Số lượt mỗi học viên/);
    await user.clear(attemptsInput);
    await user.type(attemptsInput, "3");

    const noteInput = within(dialog).getByLabelText("Ghi chú đợt giao");
    await user.type(noteInput, "Bài kiểm tra tuần 1");

    await user.click(within(dialog).getByRole("button", { name: "Giao 1 bài thi" }));

    await waitFor(() => {
      expect(assignClassExams).toHaveBeenCalledTimes(1);
    });
    expect(assignClassExams.mock.calls[0]![0]).toBe(BASE_CLASS.id);
    expect(assignClassExams.mock.calls[0]![1]).toEqual({
      examIds: [ASSIGNABLE_EXAMS[0]!.examId],
      attemptsGranted: 3,
      resultView: "FULL_SOLUTION",
      autoGrantNewMembers: true,
      note: "Bài kiểm tra tuần 1",
    });
    expect(typeof assignClassExams.mock.calls[0]![2]).toBe("string");

    const assignmentsTable = await screen.findByRole("table", {
      name: "Danh sách đợt giao bài thi cho lớp",
    });
    expect(
      await within(assignmentsTable).findByText("Đề luyện tập HSA FULL số 01"),
    ).toBeInTheDocument();
    expect(within(assignmentsTable).getByText("2 HV · đã dùng 1, còn 5")).toBeInTheDocument();
  });

  it("cho phep doi autoGrantNewMembers va thu hoi dot giao bai thi", async () => {
    const user = userEvent.setup();
    let current = { ...ACTIVE_ASSIGNMENT };
    const updateClassExamAssignment = vi.fn<ClassesApiDeps["updateClassExamAssignment"]>(
      async (_classId, _assignmentId, body) => {
        current = { ...current, autoGrantNewMembers: body.autoGrantNewMembers };
        return current;
      },
    );
    const revokeClassExamAssignment = vi.fn<ClassesApiDeps["revokeClassExamAssignment"]>(
      async (_classId, _assignmentId, body) => {
        current = {
          ...current,
          status: "REVOKED",
          revokedAt: "2026-11-22T09:00:00Z",
          revokeReason: body?.reason ?? null,
          totalAttemptsLeft: 0,
          totalAttemptsRevoked: 5,
        };
        return { assignment: current, attemptsRevoked: 5 };
      },
    );

    const deps = makeDeps({
      listClassExamAssignments: vi.fn(async () => [current]),
      updateClassExamAssignment,
      revokeClassExamAssignment,
    });

    renderDetail(deps);

    expect(await screen.findByText("1 đợt giao")).toBeInTheDocument();
    expect(await screen.findByRole("button", { name: "Giao bài thi" })).toBeInTheDocument();

    const assignmentsTable = screen.getByRole("table", {
      name: "Danh sách đợt giao bài thi cho lớp",
    });
    expect(within(assignmentsTable).getByText("Đề luyện tập HSA FULL số 01")).toBeInTheDocument();

    const autoGrantCheckbox = within(assignmentsTable).getByRole("checkbox", {
      name: "Tự động cấp thành viên mới cho bài HSA-FULL-01",
    });
    expect(autoGrantCheckbox).toBeChecked();

    await user.click(autoGrantCheckbox);
    await waitFor(() => {
      expect(updateClassExamAssignment).toHaveBeenCalledWith(BASE_CLASS.id, ACTIVE_ASSIGNMENT.id, {
        autoGrantNewMembers: false,
      });
    });

    await user.click(
      within(assignmentsTable).getByRole("button", { name: "Thu hồi đợt giao bài HSA-FULL-01" }),
    );

    const confirmDialog = await screen.findByRole("dialog", { name: "Thu hồi đợt giao bài thi" });
    await user.type(within(confirmDialog).getByLabelText(/Lý do thu hồi/), "Đổi đề tuần 1");
    await user.click(within(confirmDialog).getByRole("button", { name: "Thu hồi đợt giao" }));

    await waitFor(() => {
      expect(revokeClassExamAssignment).toHaveBeenCalledWith(BASE_CLASS.id, ACTIVE_ASSIGNMENT.id, {
        reason: "Đổi đề tuần 1",
      });
    });
    expect(await within(assignmentsTable).findByText("Đã thu hồi")).toBeInTheDocument();
  });

  it("giao bo de gom thanh mot dong bo de, dem theo dong hien thi, mo rong bai con va thu hoi ca bo (UNI-1785)", async () => {
    const user = userEvent.setup();
    const bundleAssignmentId = "00000000-0000-4000-8000-000000000951";
    let assignments: ClassExamAssignmentItem[] = [];
    const assignClassExams = vi.fn<ClassesApiDeps["assignClassExams"]>(async (_classId, body) => {
      const created: ClassExamAssignmentItem[] = [
        {
          ...ACTIVE_ASSIGNMENT,
          id: "00000000-0000-4000-8000-000000000911",
          examId: ASSIGNABLE_EXAMS[0]!.examId,
          examCode: ASSIGNABLE_EXAMS[0]!.code,
          examName: ASSIGNABLE_EXAMS[0]!.name,
          attemptsGranted: body.attemptsGranted,
          resultView: body.resultView,
          autoGrantNewMembers: body.autoGrantNewMembers ?? true,
          note: body.note ?? null,
          grantedMembersCount: 3,
          totalAttemptsUsed: 1,
          totalAttemptsLeft: 2,
          bundleAssignmentId,
          bundleId: ASSIGNABLE_BUNDLES[0]!.bundleId,
          bundleCode: ASSIGNABLE_BUNDLES[0]!.code,
          bundleName: ASSIGNABLE_BUNDLES[0]!.name,
        },
        {
          ...ACTIVE_ASSIGNMENT,
          id: "00000000-0000-4000-8000-000000000912",
          examId: "00000000-0000-4000-8000-000000000803",
          examCode: "HSA-VAN-03",
          examName: "Đề luyện Ngữ văn HSA 03",
          attemptsGranted: body.attemptsGranted,
          resultView: body.resultView,
          autoGrantNewMembers: body.autoGrantNewMembers ?? true,
          note: body.note ?? null,
          grantedMembersCount: 3,
          totalAttemptsUsed: 0,
          totalAttemptsLeft: 3,
          bundleAssignmentId,
          bundleId: ASSIGNABLE_BUNDLES[0]!.bundleId,
          bundleCode: ASSIGNABLE_BUNDLES[0]!.code,
          bundleName: ASSIGNABLE_BUNDLES[0]!.name,
        },
      ];
      assignments = created;
      return { assignments: created, totalGrantsCreated: 6 };
    });

    const updateClassBundleAssignment = vi.fn<ClassesApiDeps["updateClassBundleAssignment"]>(
      async (_classId, _groupId, body) => {
        assignments = assignments.map((item) => ({
          ...item,
          autoGrantNewMembers: body.autoGrantNewMembers,
        }));
        return assignments;
      },
    );

    const revokeClassBundleAssignment = vi.fn<ClassesApiDeps["revokeClassBundleAssignment"]>(
      async (_classId, _groupId, body) => {
        assignments = assignments.map((item) => ({
          ...item,
          status: "REVOKED",
          autoGrantNewMembers: false,
          revokedAt: "2026-12-08T10:00:00Z",
          revokeReason: body?.reason ?? null,
          totalAttemptsLeft: 0,
          totalAttemptsRevoked: item.totalAttemptsLeft,
        }));
        return { assignments, attemptsRevoked: 5 };
      },
    );

    const deps = makeDeps({
      listClassExamAssignments: vi.fn(async () => assignments),
      listAssignableClassBundles: vi.fn(async () => ASSIGNABLE_BUNDLES),
      assignClassExams,
      updateClassBundleAssignment,
      revokeClassBundleAssignment,
    });

    renderDetail(deps);

    const assignButtons = await screen.findAllByRole("button", { name: "Giao bài thi" });
    await user.click(assignButtons[0]!);

    const dialog = await screen.findByRole("dialog", { name: /Giao bài thi cho lớp LOP-HSA-01/ });
    expect(await within(dialog).findByText("Bộ đề luyện thi HSA tổng hợp")).toBeInTheDocument();
    expect(
      within(dialog).getByText(/Gồm: Đề luyện tập HSA FULL số 01, Đề luyện Ngữ văn HSA 03/),
    ).toBeInTheDocument();

    // Lọc chỉ xem Bộ đề -> ẩn bài thi lẻ
    await user.click(within(dialog).getByRole("button", { name: "Bộ đề (1)" }));
    expect(within(dialog).queryByText("Đề tư duy định lượng tuần 2")).not.toBeInTheDocument();

    // Chọn bộ đề -> nút giao hiển thị "Giao 1 bộ đề"
    await user.click(
      within(dialog).getByRole("checkbox", { name: /Bộ đề luyện thi HSA tổng hợp/ }),
    );
    expect(within(dialog).getByText("Đã chọn 1 bộ đề (2 bài thi)")).toBeInTheDocument();
    expect(within(dialog).getByRole("button", { name: "Giao 1 bộ đề" })).toBeInTheDocument();

    // Bật lại Tất cả và chọn thêm 1 bài đã nằm trong bộ -> vẫn tính 2 bài duy nhất
    await user.click(within(dialog).getByRole("button", { name: "Tất cả (3)" }));
    await user.click(
      within(dialog).getByRole("checkbox", { name: /^Đề luyện tập HSA FULL số 01/ }),
    );
    expect(
      within(dialog).getByText("Đã chọn 1 bộ đề, 1 bài thi lẻ (tổng 2 bài thi)"),
    ).toBeInTheDocument();

    await user.click(within(dialog).getByRole("button", { name: "Giao 1 bộ đề, 1 bài thi" }));

    await waitFor(() => {
      expect(assignClassExams).toHaveBeenCalledTimes(1);
    });
    expect(assignClassExams.mock.calls[0]![1]).toEqual({
      examIds: [ASSIGNABLE_EXAMS[0]!.examId],
      bundleIds: [ASSIGNABLE_BUNDLES[0]!.bundleId],
      attemptsGranted: 1,
      resultView: "FULL_SOLUTION",
      autoGrantNewMembers: true,
    });

    // Bảng gom 2 bài thi trong bộ thành ĐÚNG 1 dòng bộ đề và đếm "1 đợt giao"
    expect(await screen.findByText("1 đợt giao")).toBeInTheDocument();
    const assignmentsTable = await screen.findByRole("table", {
      name: "Danh sách đợt giao bài thi cho lớp",
    });
    expect(within(assignmentsTable).getAllByRole("row")).toHaveLength(2); // 1 header + 1 bundle row
    expect(within(assignmentsTable).getByText("Bộ đề luyện thi HSA tổng hợp")).toBeInTheDocument();
    expect(
      within(assignmentsTable).getByText("BDL-HSA-01 · Đánh giá năng lực HSA · 2 bài thi"),
    ).toBeInTheDocument();
    expect(within(assignmentsTable).getByText("3 HV · đã dùng 1, còn 5")).toBeInTheDocument();
    // Chưa mở rộng -> không hiện dòng bài con tách lẻ
    expect(within(assignmentsTable).queryByText("Đề luyện Ngữ văn HSA 03")).not.toBeInTheDocument();

    // Mở rộng xem các bài con trong bộ
    const expandButton = within(assignmentsTable).getByRole("button", {
      name: "Xem 2 bài thi trong bộ đề Bộ đề luyện thi HSA tổng hợp",
    });
    expect(expandButton).toHaveAttribute("aria-expanded", "false");
    await user.click(expandButton);
    expect(expandButton).toHaveAttribute("aria-expanded", "true");
    expect(within(assignmentsTable).getByText("Các bài thi trong bộ (2)")).toBeInTheDocument();
    expect(within(assignmentsTable).getByText("Đề luyện tập HSA FULL số 01")).toBeInTheDocument();
    expect(within(assignmentsTable).getByText("Đề luyện Ngữ văn HSA 03")).toBeInTheDocument();
    expect(within(assignmentsTable).getByText("3 HV · đã dùng 1, còn 2")).toBeInTheDocument();
    expect(within(assignmentsTable).getByText("3 HV · đã dùng 0, còn 3")).toBeInTheDocument();

    // Thu gọn lại
    await user.click(
      within(assignmentsTable).getByRole("button", {
        name: "Thu gọn danh sách bài thi của bộ đề Bộ đề luyện thi HSA tổng hợp",
      }),
    );
    expect(within(assignmentsTable).queryByText("Đề luyện Ngữ văn HSA 03")).not.toBeInTheDocument();

    // Đổi autoGrant trên dòng bộ đề -> gọi updateClassBundleAssignment nguyên tử
    const autoGrantCheckbox = within(assignmentsTable).getByRole("checkbox", {
      name: "Tự động cấp thành viên mới cho bộ đề BDL-HSA-01",
    });
    expect(autoGrantCheckbox).toBeChecked();
    await user.click(autoGrantCheckbox);
    await waitFor(() => {
      expect(updateClassBundleAssignment).toHaveBeenCalledWith(BASE_CLASS.id, bundleAssignmentId, {
        autoGrantNewMembers: false,
      });
    });

    // Thu hồi trên dòng bộ đề -> mở hộp xác nhận bộ đề và gọi revokeClassBundleAssignment
    await user.click(
      within(assignmentsTable).getByRole("button", {
        name: "Thu hồi đợt giao bộ đề BDL-HSA-01",
      }),
    );
    const confirmDialog = await screen.findByRole("dialog", { name: "Thu hồi đợt giao bộ đề" });
    expect(
      within(confirmDialog).getByText(/gồm 2 bài thi/),
    ).toBeInTheDocument();
    await user.type(within(confirmDialog).getByLabelText(/Lý do thu hồi/), "Thu hồi cả bộ");
    await user.click(within(confirmDialog).getByRole("button", { name: "Thu hồi đợt giao" }));

    await waitFor(() => {
      expect(revokeClassBundleAssignment).toHaveBeenCalledWith(BASE_CLASS.id, bundleAssignmentId, {
        reason: "Thu hồi cả bộ",
      });
    });
    expect(await within(assignmentsTable).findByText("Đã thu hồi")).toBeInTheDocument();
  });

  it("hai lan giao cung mot bo de hien thanh 2 dong rieng va khung hep (the) cho mo rong bai con (UNI-1785)", async () => {
    installContainerWidth(PHONE_CONTENT_WIDTH);
    const user = userEvent.setup();
    const deps = makeDeps({
      listClassExamAssignments: vi.fn(async () => [
        {
          ...ACTIVE_ASSIGNMENT,
          id: "00000000-0000-4000-8000-000000000961",
          examCode: "HSA-TOAN-1",
          examName: "Ôn tập Toán · HSA",
          bundleAssignmentId: "00000000-0000-4000-8000-000000000971",
          bundleId: ASSIGNABLE_BUNDLES[0]!.bundleId,
          bundleCode: ASSIGNABLE_BUNDLES[0]!.code,
          bundleName: ASSIGNABLE_BUNDLES[0]!.name,
          assignedAt: "2026-12-08T10:00:00Z",
        },
        {
          ...ACTIVE_ASSIGNMENT,
          id: "00000000-0000-4000-8000-000000000962",
          examCode: "HSA-VAN-1",
          examName: "Ôn tập Ngữ văn · HSA",
          bundleAssignmentId: "00000000-0000-4000-8000-000000000971",
          bundleId: ASSIGNABLE_BUNDLES[0]!.bundleId,
          bundleCode: ASSIGNABLE_BUNDLES[0]!.code,
          bundleName: ASSIGNABLE_BUNDLES[0]!.name,
          assignedAt: "2026-12-08T10:00:00Z",
        },
        {
          ...ACTIVE_ASSIGNMENT,
          id: "00000000-0000-4000-8000-000000000963",
          examCode: "HSA-TOAN-1",
          examName: "Ôn tập Toán · HSA",
          bundleAssignmentId: "00000000-0000-4000-8000-000000000972",
          bundleId: ASSIGNABLE_BUNDLES[0]!.bundleId,
          bundleCode: ASSIGNABLE_BUNDLES[0]!.code,
          bundleName: ASSIGNABLE_BUNDLES[0]!.name,
          assignedAt: "2026-12-08T09:00:00Z",
        },
        {
          ...ACTIVE_ASSIGNMENT,
          id: "00000000-0000-4000-8000-000000000964",
          examCode: "HSA-LE-1",
          examName: "Đề lẻ độc lập",
          assignedAt: "2026-12-08T08:00:00Z",
        },
      ]),
      listAssignableClassBundles: vi.fn(async () => ASSIGNABLE_BUNDLES),
    });

    renderDetail(deps);

    // 4 dòng con nhưng gồm 2 đợt bộ đề + 1 bài lẻ -> "3 đợt giao"
    expect(await screen.findByText("3 đợt giao")).toBeInTheDocument();
    const list = screen.getByRole("list", { name: "Danh sách đợt giao bài thi cho lớp" });
    expect(within(list).getAllByText("Bộ đề luyện thi HSA tổng hợp")).toHaveLength(2);
    expect(within(list).getByText("Đề lẻ độc lập")).toBeInTheDocument();

    // Mở rộng thẻ bộ đề đầu tiên xem 2 bài con
    const expandCardBtn = within(list).getByRole("button", { name: "Xem 2 bài trong bộ" });
    await user.click(expandCardBtn);
    expect(within(list).getByText("Ôn tập Toán · HSA")).toBeInTheDocument();
    expect(within(list).getByText("Ôn tập Ngữ văn · HSA")).toBeInTheDocument();

    // Kiểm hộp giao bài: báo lỗi khi chưa chọn và xóa lỗi khi bấm Bỏ chọn
    const assignButtons = await screen.findAllByRole("button", { name: "Giao bài thi" });
    await user.click(assignButtons[0]!);
    const dialog = await screen.findByRole("dialog", { name: /Giao bài thi cho lớp LOP-HSA-01/ });
    expect(await within(dialog).findByText("Bộ đề luyện thi HSA tổng hợp")).toBeInTheDocument();

    await user.click(within(dialog).getByRole("button", { name: "Giao bài thi" }));
    expect(
      within(dialog).getByText("Vui lòng chọn ít nhất một bài thi hoặc bộ đề để giao."),
    ).toBeInTheDocument();

    await user.click(
      within(dialog).getByRole("checkbox", { name: /Bộ đề luyện thi HSA tổng hợp/ }),
    );
    expect(within(dialog).getByText("Đã chọn 1 bộ đề (2 bài thi)")).toBeInTheDocument();
    await user.click(within(dialog).getByRole("button", { name: "Bỏ chọn" }));
    expect(within(dialog).getByText("Đã chọn 0 bài thi")).toBeInTheDocument();
    expect(
      within(dialog).queryByText("Vui lòng chọn ít nhất một bài thi hoặc bộ đề để giao."),
    ).not.toBeInTheDocument();
  });
});
