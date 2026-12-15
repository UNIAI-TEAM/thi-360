import { COVER_ASPECT, MAX_UPLOAD_BYTES, MAX_UPLOAD_MB } from "@thi360/ui";
import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it, vi } from "vitest";
import {
  COVER_PATH,
  COVER_URL,
  LISTING_PATH,
  listingServer,
  listingWire,
  NEW_COVER_ASSET,
  renderListingTab,
  VIEW_ONLY,
} from "./listing-fixtures";
import { EXAM_ID } from "./fake-exams-server";

vi.mock("next/navigation", () => ({
  usePathname: () => `/exams/${EXAM_ID}/listing`,
  useSearchParams: () => new URLSearchParams(),
  useRouter: () => ({ push: vi.fn(), replace: vi.fn() }),
}));

beforeEach(() => {
  window.history.replaceState(null, "", `/exams/${EXAM_ID}/listing`);
});

const PNG_SIG = new Uint8Array([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 0, 0, 0, 0]);
const JPEG_SIG = new Uint8Array([0xff, 0xd8, 0xff, 0xe0, 0, 16, 0x4a, 0x46, 0x49, 0x46, 0, 1]);
const WEBP_STATIC_SIG = new Uint8Array([
  0x52, 0x49, 0x46, 0x46, 20, 0, 0, 0, 0x57, 0x45, 0x42, 0x50, 0x56, 0x50, 0x38, 0x20, 8, 0, 0, 0,
]);
const WEBP_ANIM_SIG = new Uint8Array([
  0x52, 0x49, 0x46, 0x46, 20, 0, 0, 0, 0x57, 0x45, 0x42, 0x50, 0x41, 0x4e, 0x49, 0x4d, 8, 0, 0, 0,
]);
const GIF_SIG = new Uint8Array([0x47, 0x49, 0x46, 0x38, 0x39, 0x61]);
const PDF_SIG = new Uint8Array([0x25, 0x50, 0x44, 0x46, 0x2d, 0x31, 0x2e, 0x37]);

const userWithoutAccept = () => userEvent.setup({ applyAccept: false });

const fileInput = async (expectImage = true) => {
  if (expectImage) {
    await screen.findByRole("img", { name: "Ảnh bìa bài thi" });
  } else {
    await screen.findByText(/Kéo ảnh bìa vào đây|Drag cover image here/);
  }
  const input = document.querySelector<HTMLInputElement>('input[type="file"]');
  if (!input) throw new Error("không có ô chọn tệp");
  return input;
};

const currentCover = () => screen.getByRole("img", { name: "Ảnh bìa bài thi" });
const validPng = (name = "bia.png") => new File([PNG_SIG], name, { type: "image/png" });
const validJpeg = (name = "anh.JPG", type = "image/jpeg") => new File([JPEG_SIG], name, { type });
const validWebp = (name = "bia-moi.webp") => new File([WEBP_STATIC_SIG], name, { type: "image/webp" });

function sizedWebp(name: string, size: number): File {
  const file = new File([WEBP_STATIC_SIG], name, { type: "image/webp" });
  Object.defineProperty(file, "size", { value: size, configurable: true });
  return file;
}

const coverRejection = (code: string) => ({
  status: 422,
  body: { code: "EXAM_LISTING_INVALID", message: "x", fieldErrors: [{ field: "file", code, message: "server text" }] },
});

describe("ảnh bìa: FileDropzone và gợi ý chuẩn (AC-1)", () => {
  it("chưa có ảnh (vi): dùng FileDropzone kèm gợi ý chuẩn khớp hằng số và câu công bố, gắn aria-describedby", async () => {
    listingServer(listingWire({ coverAssetId: undefined, coverUrl: undefined, coverFocus: null })).install();
    renderListingTab({ locale: "vi" });

    const input = await fileInput(false);
    expect(input).toHaveAttribute("data-listing-field", "cover");
    expect(screen.getByText("Kéo ảnh bìa vào đây, hoặc bấm Chọn ảnh")).toBeInTheDocument();

    const expectedHint = `Ảnh hiện trong khung 16:9, giống ảnh mặc định. Ảnh khác tỉ lệ vẫn dùng được, bạn bấm Điều chỉnh để chọn phần muốn hiện. Nhận JPG, PNG hoặc WEBP, tối đa ${MAX_UPLOAD_MB} MB. Không có ảnh thì thẻ dùng ảnh mặc định (chỉ là cảnh báo khi công bố).`;
    expect(COVER_ASPECT).toBeCloseTo(16 / 9, 5);
    const hintEl = screen.getByText(expectedHint);
    expect(hintEl.id).toBeTruthy();
    expect(input.getAttribute("aria-describedby")).toContain(hintEl.id);
    expect(screen.queryByRole("button", { name: "Điều chỉnh" })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Bỏ ảnh" })).not.toBeInTheDocument();
  });

  it("chưa có ảnh (en): gợi ý chuẩn tiếng Anh khớp hằng số và câu công bố, không lẫn tiếng Việt", async () => {
    listingServer(listingWire({ coverAssetId: undefined, coverUrl: undefined, coverFocus: null })).install();
    renderListingTab({ locale: "en" });

    const input = await fileInput(false);
    expect(screen.getByText("Drag cover image here, or click Choose image")).toBeInTheDocument();

    const expectedHint = `Image displays in a 16:9 frame, matching the default image. Other aspect ratios still work; click Adjust to choose which part to show. Accepts JPG, PNG, or WEBP, up to ${MAX_UPLOAD_MB} MB. Without an image the card uses a default one (only a warning when publishing).`;
    const hintEl = screen.getByText(expectedHint);
    expect(input.getAttribute("aria-describedby")).toContain(hintEl.id);
  });
});

describe("ảnh bìa: client validation error (AC-3)", () => {
  it("sai định dạng (gif và pdf đổi đuôi): lỗi role=alert kèm tên tệp, không gọi API, giữ nguyên ảnh và vị trí", async () => {
    const server = listingServer(listingWire({ coverFocus: { x: 0.2, y: 0.8 } })).install();
    const user = userWithoutAccept();
    renderListingTab();

    await user.upload(await fileInput(), new File([GIF_SIG], "bia-hsa-thang-11.gif", { type: "image/gif" }));

    const alert = await screen.findByRole("alert");
    expect(alert).toHaveTextContent(
      "Tệp bia-hsa-thang-11.gif không phải ảnh JPG, PNG hoặc WEBP. Bạn hãy chọn ảnh khác. Ảnh hiện tại vẫn được giữ nguyên.",
    );
    expect(server.calls("POST", COVER_PATH)).toHaveLength(0);
    expect(currentCover()).toHaveAttribute("src", COVER_URL);
    expect(currentCover()).toHaveStyle({ objectPosition: "20% 80%" });

    await user.upload(await fileInput(), new File([PDF_SIG], "gia-png.png", { type: "image/png" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("Tệp gia-png.png không phải ảnh JPG, PNG hoặc WEBP.");
    expect(server.calls("POST", COVER_PATH)).toHaveLength(0);
    expect(currentCover()).toHaveStyle({ objectPosition: "20% 80%" });

    await user.click(screen.getByRole("button", { name: "Tiếp tục: Kiểm tra và xem trước" }));
    expect(server.calls("PUT", LISTING_PATH)).toHaveLength(0);
  });

  it("ảnh động WEBP (ANIM): từ chối ngay trên web, không gọi API, giữ nguyên ảnh và vị trí", async () => {
    const server = listingServer(listingWire({ coverFocus: { x: 0.75, y: 0.25 } })).install();
    const user = userWithoutAccept();
    renderListingTab();

    await user.upload(await fileInput(), new File([WEBP_ANIM_SIG], "banner-dong.webp", { type: "image/webp" }));

    const alert = await screen.findByRole("alert");
    expect(alert).toHaveTextContent(
      "Ảnh banner-dong.webp là ảnh động nên chưa dùng được. Bạn hãy chọn ảnh tĩnh JPG, PNG hoặc WEBP. Ảnh hiện tại vẫn được giữ nguyên.",
    );
    expect(server.calls("POST", COVER_PATH)).toHaveLength(0);
    expect(currentCover()).toHaveAttribute("src", COVER_URL);
    expect(currentCover()).toHaveStyle({ objectPosition: "75% 25%" });
  });

  it("quá 20 MB: từ chối ngay trên web, không gọi API, giữ nguyên ảnh và vị trí", async () => {
    const server = listingServer(listingWire({ coverFocus: { x: 0.1, y: 0.9 } })).install();
    const user = userWithoutAccept();
    renderListingTab();

    await user.upload(await fileInput(), sizedWebp("bia-lon.webp", MAX_UPLOAD_BYTES + 1));

    const alert = await screen.findByRole("alert");
    expect(alert).toHaveTextContent("bia-lon.webp");
    expect(alert).toHaveTextContent(`${MAX_UPLOAD_MB} MB`);
    expect(alert).toHaveTextContent("Ảnh hiện tại vẫn được giữ nguyên.");
    expect(server.calls("POST", COVER_PATH)).toHaveLength(0);
    expect(currentCover()).toHaveAttribute("src", COVER_URL);
    expect(currentCover()).toHaveStyle({ objectPosition: "10% 90%" });
  });

  it("đúng 20 MB và ảnh JPEG không có MIME vẫn được gửi lên", async () => {
    const server = listingServer()
      .on("POST", COVER_PATH, { status: 201, body: { assetId: NEW_COVER_ASSET, url: `${COVER_PATH}/${NEW_COVER_ASSET}` } })
      .install();
    const user = userWithoutAccept();
    renderListingTab();

    await user.upload(await fileInput(), sizedWebp("bia-20mb.webp", MAX_UPLOAD_BYTES));
    await waitFor(() => expect(server.calls("POST", COVER_PATH)).toHaveLength(1));

    await user.upload(await fileInput(), validJpeg("anh.JPG", ""));
    await waitFor(() => expect(server.calls("POST", COVER_PATH)).toHaveLength(2));
  });
});

describe("ảnh bìa: server error 422/413/network (AC-3)", () => {
  it.each([
    ["TOO_LARGE", /Ảnh lớn hơn 20 MB\. Bạn hãy chọn ảnh nhẹ hơn\./],
    ["UNSUPPORTED_TYPE", /Tệp bia\.png không phải ảnh JPG, PNG hoặc WEBP/],
    ["DIMENSIONS_TOO_LARGE", /Ảnh bia\.png có hơn 50 triệu điểm ảnh, vượt mức cho phép/],
    ["CORRUPT", /Tệp bia\.png bị hỏng hoặc không đọc hết được/],
    ["EMPTY", /Tệp bia\.png đang trống/],
  ])("%s: hiện lỗi role=alert bằng chữ web và giữ nguyên ảnh cùng vị trí", async (code, message) => {
    const server = listingServer(listingWire({ coverFocus: { x: 0.3, y: 0.7 } }))
      .on("POST", COVER_PATH, coverRejection(code))
      .install();
    const user = userWithoutAccept();
    renderListingTab();

    await user.upload(await fileInput(), validPng("bia.png"));

    const alert = await screen.findByRole("alert");
    expect(alert).toHaveTextContent(message);
    expect(alert).toHaveTextContent("Ảnh hiện tại vẫn được giữ nguyên.");
    expect(screen.queryByText("server text")).not.toBeInTheDocument();
    expect(server.calls("POST", COVER_PATH)).toHaveLength(1);
    expect(currentCover()).toHaveAttribute("src", COVER_URL);
    expect(currentCover()).toHaveStyle({ objectPosition: "30% 70%" });
    await user.click(screen.getByRole("button", { name: "Tiếp tục: Kiểm tra và xem trước" }));
    expect(server.calls("PUT", LISTING_PATH)).toHaveLength(0);
  });

  it("413 từ tầng truyền tải (không có thân lỗi): báo quá 20 MB và giữ ảnh cùng vị trí", async () => {
    listingServer(listingWire({ coverFocus: { x: 0.4, y: 0.6 } }))
      .on("POST", COVER_PATH, { status: 413 })
      .install();
    const user = userWithoutAccept();
    renderListingTab();

    await user.upload(await fileInput(), validPng("bia.png"));
    const alert = await screen.findByRole("alert");
    expect(alert).toHaveTextContent("Ảnh lớn hơn 20 MB. Bạn hãy chọn ảnh nhẹ hơn. Ảnh hiện tại vẫn được giữ nguyên.");
    expect(currentCover()).toHaveAttribute("src", COVER_URL);
    expect(currentCover()).toHaveStyle({ objectPosition: "40% 60%" });
  });

  it("lỗi 500 hoặc mất mạng: báo chung role=alert và giữ nguyên ảnh cùng vị trí", async () => {
    listingServer(listingWire({ coverFocus: { x: 0.8, y: 0.1 } }))
      .on("POST", COVER_PATH, () => {
        throw new TypeError("Failed to fetch");
      })
      .install();
    const user = userWithoutAccept();
    renderListingTab();

    await user.upload(await fileInput(), validPng("bia.png"));
    const alert = await screen.findByRole("alert");
    expect(alert).toHaveTextContent("Chưa tải được ảnh lên. Bạn hãy thử lại. Ảnh hiện tại vẫn được giữ nguyên.");
    expect(currentCover()).toHaveAttribute("src", COVER_URL);
    expect(currentCover()).toHaveStyle({ objectPosition: "80% 10%" });
  });

  it("lỗi khi ô đang trống (FileDropzone): đánh dấu aria-invalid và không hiện câu giữ ảnh cũ", async () => {
    listingServer(listingWire({ coverAssetId: undefined, coverUrl: undefined, coverFocus: null }))
      .on("POST", COVER_PATH, { status: 413 })
      .install();
    const user = userWithoutAccept();
    renderListingTab();

    const input = await fileInput(false);
    await user.upload(input, validPng("bia.png"));

    const alert = await screen.findByRole("alert");
    expect(alert).toHaveTextContent("Ảnh lớn hơn 20 MB. Bạn hãy chọn ảnh nhẹ hơn.");
    expect(alert).not.toHaveTextContent("Ảnh hiện tại vẫn được giữ nguyên.");
    expect(input).toHaveAttribute("aria-invalid", "true");
    expect(input.getAttribute("aria-describedby")).toContain(alert.id);
  });
});

describe("ảnh bìa: đổi và bỏ (AC-2)", () => {
  it("tải ảnh mới lên: thẻ xem trước đổi ngay căn giữa, chưa gắn vào bài cho tới khi Lưu; Lưu gửi assetId mới và coverFocus null", async () => {
    const server = listingServer(listingWire({ coverFocus: { x: 0.2, y: 0.8 } }))
      .on("POST", COVER_PATH, { status: 201, body: { assetId: NEW_COVER_ASSET, url: `${COVER_PATH}/${NEW_COVER_ASSET}` } })
      .on("PUT", LISTING_PATH, {
        status: 200,
        body: listingWire({ revision: 8, coverAssetId: NEW_COVER_ASSET, coverUrl: `${COVER_PATH}/${NEW_COVER_ASSET}`, coverFocus: null }),
      })
      .install();
    const user = userWithoutAccept();
    renderListingTab();

    await user.upload(await fileInput(), validWebp("bia-moi.webp"));

    await waitFor(() => expect(currentCover()).toHaveAttribute("src", `${COVER_PATH}/${NEW_COVER_ASSET}`));
    expect(currentCover()).toHaveStyle({ objectPosition: "50% 50%" });
    expect(screen.getByRole("button", { name: "Điều chỉnh" })).toBeInTheDocument();
    const upload = String(server.calls("POST", COVER_PATH)[0]!.body);
    expect(upload).toContain('name="file"');
    expect(upload).toContain("Content-Type: image/webp");
    expect(server.calls("PUT", LISTING_PATH)).toHaveLength(0);

    const previewImg = document.querySelector('[data-testid="listing-card-preview"] img');
    expect(previewImg).toHaveAttribute("src", `${COVER_PATH}/${NEW_COVER_ASSET}`);
    expect(previewImg).toHaveStyle({ objectPosition: "50% 50%" });

    await user.click(screen.getByRole("button", { name: "Tiếp tục: Kiểm tra và xem trước" }));
    await waitFor(() => expect(server.calls("PUT", LISTING_PATH)).toHaveLength(1));
    expect(server.calls("PUT", LISTING_PATH)[0]!.body).toMatchObject({
      coverAssetId: NEW_COVER_ASSET,
      coverFocus: null,
      expectedRevision: 7,
    });
  });

  it("Bỏ ảnh: quay về FileDropzone, Lưu gửi không có coverAssetId và coverFocus null", async () => {
    const server = listingServer(listingWire({ coverFocus: { x: 0.2, y: 0.8 } }))
      .on("PUT", LISTING_PATH, {
        status: 200,
        body: listingWire({ revision: 8, coverAssetId: undefined, coverUrl: undefined, coverFocus: null }),
      })
      .install();
    const user = userEvent.setup();
    renderListingTab();

    await user.click(await screen.findByRole("button", { name: "Bỏ ảnh" }));
    expect(screen.queryByRole("img", { name: "Ảnh bìa bài thi" })).not.toBeInTheDocument();
    expect(screen.getByText("Kéo ảnh bìa vào đây, hoặc bấm Chọn ảnh")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Điều chỉnh" })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Bỏ ảnh" })).not.toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: "Tiếp tục: Kiểm tra và xem trước" }));
    await waitFor(() => expect(server.calls("PUT", LISTING_PATH)).toHaveLength(1));
    const putBody = server.calls("PUT", LISTING_PATH)[0]!.body as Record<string, unknown>;
    expect(putBody).not.toHaveProperty("coverAssetId");
    expect(putBody.coverFocus).toBeNull();
  });

  it("422 COVER_NOT_FOUND khi lưu: báo ảnh đã chọn không còn dùng được", async () => {
    listingServer()
      .on("PUT", LISTING_PATH, {
        status: 422,
        body: { code: "EXAM_LISTING_INVALID", message: "x", fieldErrors: [{ field: "coverAssetId", code: "COVER_NOT_FOUND", message: "server text" }] },
      })
      .install();
    const user = userEvent.setup();
    renderListingTab();
    await user.click(await screen.findByRole("button", { name: "Bỏ ảnh" }));
    await user.click(screen.getByRole("button", { name: "Tiếp tục: Kiểm tra và xem trước" }));
    expect(await screen.findByText("Ảnh bìa đã chọn không còn dùng được. Chọn lại ảnh rồi lưu.")).toBeInTheDocument();
  });

  it("bài chưa có ảnh: thiếu ảnh chỉ là cảnh báo ở ô kiểm tra", async () => {
    listingServer(
      listingWire({
        coverAssetId: undefined,
        coverUrl: undefined,
        coverFocus: null,
        checkIssues: [{ key: "LISTING:LISTING_COVER_MISSING", code: "LISTING_COVER_MISSING", severity: "WARNING", field: "coverAssetId" }],
      }),
    ).install();
    renderListingTab();

    expect(await screen.findByText("Kéo ảnh bìa vào đây, hoặc bấm Chọn ảnh")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Bỏ ảnh" })).not.toBeInTheDocument();
    expect(screen.getByText(/Chưa có ảnh bìa; thẻ dùng ảnh mặc định\. Không chặn công bố\./)).toBeInTheDocument();
    expect(screen.getByText("Giá bán, số lượt, mô tả đủ để công bố")).toBeInTheDocument();
    expect(screen.queryByText("Đã có ảnh bìa")).not.toBeInTheDocument();
  });
});

describe("ảnh bìa: read only (AC-5)", () => {
  it("read only (chỉ EXAM.VIEW): hiện ảnh theo vị trí đã lưu, không ô chọn, không nút Điều chỉnh, gợi ý bỏ ý bấm Điều chỉnh", async () => {
    listingServer(listingWire({ coverFocus: { x: 0.86, y: 0.24 } })).install();
    renderListingTab({ permissions: VIEW_ONLY });

    const img = await screen.findByRole("img", { name: "Ảnh bìa bài thi" });
    expect(img).toHaveAttribute("src", COVER_URL);
    expect(img).toHaveStyle({ objectPosition: "86% 24%" });
    expect(document.querySelector('input[type="file"]')).toBeNull();
    expect(screen.queryByRole("button", { name: "Điều chỉnh" })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Bỏ ảnh" })).not.toBeInTheDocument();
    expect(screen.queryByText("Đổi ảnh")).not.toBeInTheDocument();
    expect(
      screen.getByText(
        "Ảnh hiện trong khung 16:9, giống ảnh mặc định. Không có ảnh thì thẻ dùng ảnh mặc định (chỉ là cảnh báo khi công bố).",
      ),
    ).toBeInTheDocument();
    expect(screen.queryByText(/bấm Điều chỉnh/)).not.toBeInTheDocument();
  });

  it("read only khi chưa có ảnh: hiện ảnh mặc định và trạng thái Chưa có ảnh bìa, không FileDropzone", async () => {
    listingServer(listingWire({ coverAssetId: undefined, coverUrl: undefined, coverFocus: null })).install();
    renderListingTab({ permissions: VIEW_ONLY });

    expect(await screen.findByText("Chưa có ảnh bìa")).toBeInTheDocument();
    expect(document.querySelector('input[type="file"]')).toBeNull();
    expect(screen.queryByText("Kéo ảnh bìa vào đây, hoặc bấm Chọn ảnh")).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Điều chỉnh" })).not.toBeInTheDocument();
  });
});
