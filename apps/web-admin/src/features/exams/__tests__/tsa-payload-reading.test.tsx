import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { boot, openStructure, putCalls, wireBlock, wirePart, wireSection, type Wire } from "./subject-form-harness";
import { diffTsaWire, openTsaRowsAndSaveUnchanged, type TsaTemplateCode } from "./tsa-payload-harness";
import { tsaReadingReference } from "./tsa-reading-harness";

vi.mock(import("@/features/content/api"), async (importOriginal) => {
  const actual = await importOriginal();
  const { getContentReferenceFixture } = await import("@/test/fixtures/content-reference");
  const getContentReference = async (locale?: "vi" | "en") => tsaReadingReference(await getContentReferenceFixture(locale), locale ?? "vi");
  return { ...actual, getContentReference, defaultContentApiDeps: { getContentReference } };
});

const routerMock = vi.hoisted(() => ({ push: vi.fn() }));
vi.mock("next/navigation", () => ({ useRouter: () => routerMock }));
beforeEach(() => routerMock.push.mockReset());

describe("AC-4 (TSA AC 47): mẫu Đọc hiểu mở, lưu không sửa thì thân PUT giống bản nạp", () => {
  it.each<TsaTemplateCode>(["TSA_PART_READING", "TSA_SUBJECT_VAN", "TSA_FULL"])(
    "%s: môn VAN mở form DS, lưu không sửa thì thân PUT không đổi, dòng 2 × 10 giữ 10 điều kiện",
    async (templateCode) => {
      const result = await openTsaRowsAndSaveUnchanged({ templateCode, subjectCode: "VAN" });
      expect(diffTsaWire(result.loadedParts, result.sentParts)).toEqual([]);
      const reading = result.sentParts.flatMap((part) => (part.sections as Wire[]) ?? []).find((section) => section.subjectCode === "VAN")!;
      const block = (reading.blocks as Wire[])[0]!;
      expect(block).toMatchObject({ questionType: "QUESTION_SET", setCount: 2, setSize: 10, questionCount: 20 });
      expect(block.childConditions as Wire[]).toHaveLength(10);
    },
    30_000,
  );
});

describe("AC-4: bài V-ACT có điều kiện vị trí chỉ MAPID không đổi", () => {
  it("mở, sửa một trường ngoài dòng rồi lưu: chỉ trường đó đổi, điều kiện chỉ MAPID giữ nguyên, không có bảng vị trí của T14", async () => {
    const user = userEvent.setup();
    const parts = [
      wirePart(
        [
          wireSection("sec-anh", "ANH", [
            wireBlock("set-anh", { questionType: "QUESTION_SET", setCount: 2, setSize: 5, questionCount: 10, childConditions: [{ from: 2, to: 2, nodeIds: ["kn-MATH"] }] }),
          ]),
        ],
        { id: "part-1", name: "Tiếng Anh" },
      ),
    ];
    const { server } = boot({ kind: "VACT", parts });
    openStructure("?part=part-1");
    const points = await screen.findByRole("textbox", { name: /Điểm tối đa của phần/ });
    expect(document.querySelector("[data-tsa-reading-positions]")).toBeNull();
    expect(document.querySelector("[data-tsa-reading-row]")).toBeNull();
    await user.clear(points);
    await user.type(points, "55");
    await user.click(screen.getByRole("button", { name: "Tiếp tục: Thông tin bán" }));
    await waitFor(() => expect(putCalls(server)).toHaveLength(1));
    const sent = (putCalls(server)[0]!.body as { parts: Wire[] }).parts;
    expect(diffTsaWire(parts, sent)).toEqual(["$[0].maxPoints: undefined -> 55"]);
  });
});
