import { readFileSync } from "node:fs";
import { resolve } from "node:path";
import { fireEvent, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import {
  PALETTE_GROUPS,
  PRESET_PALETTES,
  resolveThemeTokens,
  SCALE_STEPS,
  THEME_STYLE_ELEMENT_ID,
  toast,
  Toaster,
} from "@thi360/ui";
import { afterEach, describe, expect, it, vi } from "vitest";
import { SessionProvider } from "@/features/session/session-provider";
import { ApiStatusError } from "@/lib/api/query-client";
import en from "@/messages/en.json";
import viMessages from "@/messages/vi.json";
import { TEST_ADMIN_SESSION } from "@/test/fixtures";
import { renderWithProviders } from "@/test/render";
import { PRINCIPAL_HEADER_NAME, PrincipalMismatchError } from "@thi360/api-client";
import { getPrincipalGuard } from "@/lib/api/client";
import {
  AppearanceApiError,
  applyAppearanceToDocument,
  loadAppearance as apiLoadAppearance,
  resetAppearance as apiResetAppearance,
  saveAppearance as apiSaveAppearance,
  type AppearanceLoader,
  type AppearanceResetter,
  type AppearanceResponse,
  type AppearanceSaver,
} from "./api";
import { AppearanceView } from "./appearance-view";

vi.mock("./actions", () => ({
  revalidateAppearance: vi.fn(async () => undefined),
}));

const DEFAULT_SERVER: AppearanceResponse = {
  palette: { presetId: "ocean-balanced" },
  mode: "light",
  version: 2,
};

const VIETNAMESE_DIACRITIC_RE =
  /[àáảãạăằắẳẵặâầấẩẫậèéẻẽẹêềếểễệìíỉĩịòóỏõọôồốổỗộơờớởỡợùúủũụưừứửữựỳýỷỹỵđÀÁẢÃẠĂẰẮẲẴẶÂẦẤẨẪẬÈÉẺẼẸÊỀẾỂỄỆÌÍỈĨỊÒÓỎÕỌÔỒỐỔỖỘƠỜỚỞỠỢÙÚỦŨỤƯỪỨỬỮỰỲÝỶỸỴĐ]/;

interface PaletteOracle {
  presets: Array<{
    id: string;
    group: string;
    name: { vi: string; en: string };
  }>;
}

function readPaletteOracle(): PaletteOracle {
  const path = resolve(process.cwd(), "../../packages/ui/src/theme/__fixtures__/palette-source.json");
  return JSON.parse(readFileSync(path, "utf8")) as PaletteOracle;
}

function collectLeafKeys(obj: unknown, prefix = ""): string[] {
  if (typeof obj !== "object" || obj === null || Array.isArray(obj)) {
    return [prefix];
  }
  const keys: string[] = [];
  for (const [key, value] of Object.entries(obj)) {
    const next = prefix ? `${prefix}.${key}` : key;
    keys.push(...collectLeafKeys(value, next));
  }
  return keys;
}

function renderAppearance({
  permissions = TEST_ADMIN_SESSION.permissions,
  loadAppearance = async () => DEFAULT_SERVER,
  saveAppearance = async (payload) => ({ ...payload, version: payload.version + 1 }),
  resetAppearance = async () => ({
    palette: { presetId: "ocean-balanced" },
    mode: "light",
    version: 3,
  }),
  locale = "vi",
}: {
  permissions?: readonly string[];
  loadAppearance?: AppearanceLoader;
  saveAppearance?: AppearanceSaver;
  resetAppearance?: AppearanceResetter;
  locale?: "vi" | "en";
} = {}) {
  const activeMessages = locale === "en" ? en : viMessages;
  return renderWithProviders(
    <>
      <SessionProvider
        loadSession={async () => ({ ...TEST_ADMIN_SESSION, permissions: [...permissions] })}
      >
        <AppearanceView
          loadAppearance={loadAppearance}
          saveAppearance={saveAppearance}
          resetAppearance={resetAppearance}
        />
      </SessionProvider>
      <Toaster
        containerAriaLabel={activeMessages.common.notificationsLabel}
        closeButtonAriaLabel={activeMessages.common.closeToast}
      />
    </>,
    { locale, messages: activeMessages },
  );
}

afterEach(() => {
  toast.dismiss();
  delete document.documentElement.dataset.theme;
  document.documentElement.style.cssText = "";
  document.getElementById(THEME_STYLE_ELEMENT_ID)?.remove();
  vi.unstubAllGlobals();
  document.cookie = "thi360_xsrf=; expires=Thu, 01 Jan 1970 00:00:00 GMT; path=/";
  document.cookie = "thi360_theme=; expires=Thu, 01 Jan 1970 00:00:00 GMT; path=/";
});

describe("AppearanceView", () => {
  it("chặn khi thiếu quyền APPEARANCE.MODIFY", async () => {
    renderAppearance({ permissions: ["USER.VIEW"] });

    expect(
      await screen.findByRole("heading", { name: "Bạn không có quyền vào trang này" }),
    ).toBeInTheDocument();
  });

  it("đủ bốn trạng thái: đang tải, lỗi (Thử lại), rỗng (Khôi phục mặc định), có dữ liệu", async () => {
    const deferred = Promise.withResolvers<AppearanceResponse | null>();
    const loadMock = vi.fn<AppearanceLoader>().mockReturnValueOnce(deferred.promise);
    const { unmount } = renderAppearance({ loadAppearance: loadMock });
    expect(screen.getByRole("status", { name: "Đang tải" })).toBeInTheDocument();
    unmount();

    const retryLoad = vi
      .fn<AppearanceLoader>()
      .mockRejectedValueOnce(new ApiStatusError(500))
      .mockResolvedValueOnce(null);
    const resetMock = vi.fn<AppearanceResetter>().mockResolvedValue(DEFAULT_SERVER);

    renderAppearance({ loadAppearance: retryLoad, resetAppearance: resetMock });

    await userEvent.click(await screen.findByRole("button", { name: "Thử lại" }));
    expect(await screen.findByText("Chưa có cấu hình giao diện")).toBeInTheDocument();

    await userEvent.click(screen.getByRole("button", { name: "Khôi phục mặc định" }));
    await waitFor(() => expect(resetMock).toHaveBeenCalledWith({ version: 0 }));
    expect(await screen.findByRole("heading", { name: "Tùy chỉnh giao diện" })).toBeInTheDocument();
  });

  it("hiển thị 4 tab nhóm (6/6/6/18), 3 tiêu đề nhóm ở Tất cả, huy hiệu Mặc định và chấm nhóm đang chọn", async () => {
    renderAppearance({
      loadAppearance: async () => ({
        palette: { presetId: "mint-harmonious" },
        mode: "light",
        version: 2,
      }),
    });

    await screen.findByRole("heading", { name: "Tùy chỉnh giao diện" });

    const tablist = screen.getByRole("tablist");
    const tabs = within(tablist).getAllByRole("tab");
    expect(tabs).toHaveLength(4);
    expect(tabs[0]).toHaveAttribute("aria-selected", "true");
    expect(tabs[0]).toHaveTextContent(/Tương phản ấm – lạnh/);
    expect(tabs[3]).toHaveTextContent("Tất cả (18)");

    expect(tabs[0]!.querySelector("[data-active-preset-dot]")).toBeNull();
    expect(tabs[1]!.querySelector("[data-active-preset-dot]")).not.toBeNull();
    expect(within(screen.getByRole("tabpanel")).getAllByRole("button")).toHaveLength(6);

    const oceanBtn = screen.getByRole("button", { name: /Biển Bắc Âu & Gỗ lũa/ });
    expect(within(oceanBtn).getByText("Mặc định")).toBeInTheDocument();
    expect(
      within(screen.getByRole("button", { name: /Hải quân trầm & Đất nung/ })).queryByText(
        "Mặc định",
      ),
    ).toBeNull();

    await userEvent.click(tabs[1]!);
    expect(within(screen.getByRole("tabpanel")).getAllByRole("button")).toHaveLength(6);
    expect(screen.getByText(/Chuyển sắc êm dịu/i)).toBeInTheDocument();

    await userEvent.click(tabs[2]!);
    expect(within(screen.getByRole("tabpanel")).getAllByRole("button")).toHaveLength(6);
    expect(screen.getByText(/Filled Tonal/)).toBeInTheDocument();

    await userEvent.click(tabs[3]!);
    const allPanel = screen.getByRole("tabpanel");
    const headings = within(allPanel).getAllByRole("heading", { level: 3 });
    expect(headings.map((heading) => heading.textContent)).toEqual(
      PALETTE_GROUPS.map((group) => viMessages.appearance.groups[group].tab),
    );
    expect(within(allPanel).getAllByRole("button")).toHaveLength(18);
  });

  it("hỗ trợ điều hướng bàn phím trên 4 tab: ArrowRight/ArrowLeft vòng, Home, End", async () => {
    renderAppearance();
    await screen.findByRole("heading", { name: "Tùy chỉnh giao diện" });

    const tabs = screen.getAllByRole("tab");
    tabs[0]!.focus();
    expect(tabs[0]).toHaveFocus();

    await userEvent.keyboard("{ArrowRight}");
    expect(tabs[1]).toHaveFocus();
    expect(tabs[1]).toHaveAttribute("aria-selected", "true");

    await userEvent.keyboard("{ArrowRight}{ArrowRight}{ArrowRight}");
    expect(tabs[0]).toHaveFocus();
    expect(tabs[0]).toHaveAttribute("aria-selected", "true");

    await userEvent.keyboard("{ArrowLeft}");
    expect(tabs[3]).toHaveFocus();
    expect(tabs[3]).toHaveAttribute("aria-selected", "true");
    expect(within(screen.getByRole("tabpanel")).getAllByRole("button")).toHaveLength(18);

    await userEvent.keyboard("{Home}");
    expect(tabs[0]).toHaveFocus();
    expect(tabs[0]).toHaveAttribute("aria-selected", "true");

    await userEvent.keyboard("{End}");
    expect(tabs[3]).toHaveFocus();
    expect(tabs[3]).toHaveAttribute("aria-selected", "true");
  });

  it("chế độ mặc định là nhóm radio có tên, thẻ bộ có vòng focus, vùng xem trước đổi theo chế độ nháp", async () => {
    renderAppearance();
    await screen.findByRole("heading", { name: "Tùy chỉnh giao diện" });
    expect(screen.getByRole("heading", { name: "Chế độ mặc định" })).toBeInTheDocument();
    expect(
      screen.getByText("Áp dụng cho người chưa tự chọn chế độ ở thanh trên cùng"),
    ).toBeInTheDocument();

    const modeGroup = screen.getByRole("radiogroup", { name: "Chế độ mặc định" });
    expect(within(modeGroup).queryByRole("tab")).toBeNull();
    const light = within(modeGroup).getByRole("radio", { name: "Sáng" });
    const dark = within(modeGroup).getByRole("radio", { name: "Tối" });
    expect(within(modeGroup).getAllByRole("radio")).toHaveLength(2);
    expect(light).toBeChecked();
    expect(dark).not.toBeChecked();
    expect(light).toHaveAttribute("name", dark.getAttribute("name")!);
    expect(light.closest("label")).toHaveClass("after:border-b-2");
    expect(dark.closest("label")).not.toHaveClass("after:border-b-2");

    await userEvent.click(dark);
    expect(dark).toBeChecked();
    expect(light).not.toBeChecked();
    expect(screen.getByTestId("appearance-preview")).toHaveAttribute("data-theme", "dark");
    expect(document.documentElement.dataset.theme).toBeUndefined();
    expect(dark.closest("label")).toHaveClass("after:border-b-2");

    await userEvent.click(screen.getByRole("tab", { name: "Tất cả (18)" }));
    const cards = [
      ...within(screen.getByRole("tabpanel")).getAllByRole("button"),
      screen.getByRole("button", { name: /Tự tùy chỉnh/ }),
    ];
    expect(cards).toHaveLength(19);
    expect(cards.filter((card) => card.getAttribute("aria-pressed") === "true")).toHaveLength(1);
    for (const card of cards) expect(card).toHaveClass("focus-visible:ring-primary-text");
    for (const name of Object.values(viMessages.appearance.presets)) {
      expect(cards.some((card) => card.textContent?.includes(name)), name).toBe(true);
    }
  });

  it("chọn bộ và đổi chế độ Sáng/Tối chỉ cập nhật bản nháp và biến CSS xem trước, chưa gọi API", async () => {
    const saveMock = vi.fn<AppearanceSaver>();
    renderAppearance({ saveAppearance: saveMock });
    await screen.findByRole("heading", { name: "Tùy chỉnh giao diện" });

    const preview = screen.getByTestId("appearance-preview");
    const navyBtn = screen.getByRole("button", { name: /Hải quân trầm & Đất nung/ });
    await userEvent.click(navyBtn);

    expect(navyBtn).toHaveAttribute("aria-pressed", "true");
    expect(saveMock).not.toHaveBeenCalled();

    const lightTokens = resolveThemeTokens({ presetId: "navy-balanced" }, "light");
    expect(preview.style.getPropertyValue("--color-primary-fill")).toBe(lightTokens.primaryFill);
    expect(preview.style.getPropertyValue("--color-accent-500")).toBe(lightTokens.accent500);
    expect(preview.style.getPropertyValue("--color-primary-600")).toBe(lightTokens.primary600);
    expect(preview.style.getPropertyValue("--color-on-primary")).toBe(lightTokens.onPrimary);
    expect(preview.style.getPropertyValue("--color-on-accent")).toBe(lightTokens.onAccent);
    expect(navyBtn).toHaveTextContent(`${lightTokens.primaryFill} · ${lightTokens.accent500}`);

    const modeGroup = screen.getByRole("radiogroup", { name: "Chế độ mặc định" });
    const lightRadio = within(modeGroup).getByRole("radio", { name: "Sáng" });
    const darkRadio = within(modeGroup).getByRole("radio", { name: "Tối" });
    expect(lightRadio).toBeChecked();
    expect(lightRadio.closest("label")).toHaveClass("after:border-b-2");

    await userEvent.click(darkRadio);
    expect(darkRadio).toBeChecked();
    expect(preview).toHaveAttribute("data-theme", "dark");
    expect(document.documentElement.dataset.theme).toBeUndefined();
    expect(saveMock).not.toHaveBeenCalled();

    const darkTokens = resolveThemeTokens({ presetId: "navy-balanced" }, "dark");
    expect(preview.style.getPropertyValue("--color-primary-fill")).toBe(darkTokens.primaryFill);
    expect(preview.style.getPropertyValue("--color-accent-500")).toBe(darkTokens.accent500);
    expect(preview.style.getPropertyValue("--color-on-primary")).toBe(darkTokens.onPrimary);
    expect(navyBtn).toHaveTextContent(`${darkTokens.primaryFill} · ${darkTokens.accent500}`);
  });

  it("vùng xem trước có đủ 10 ô dải màu, thẻ bài thi học viên và chặn focus bằng inert", async () => {
    renderAppearance();
    await screen.findByRole("heading", { name: "Tùy chỉnh giao diện" });

    const scaleEl = screen.getByTestId("preview-scale");
    const stepBoxes = Array.from(scaleEl.querySelectorAll<HTMLElement>("[data-scale-step]"));
    expect(stepBoxes).toHaveLength(10);
    expect(stepBoxes.map((el) => Number(el.dataset.scaleStep))).toEqual([...SCALE_STEPS]);

    const tokens = resolveThemeTokens({ presetId: "ocean-balanced" }, "light");
    const preview = screen.getByTestId("appearance-preview");
    expect(preview).toHaveAttribute("inert");
    expect(preview).toHaveAttribute("aria-hidden", "true");
    expect(preview.style.getPropertyValue("--preview-hero-start")).toBe(tokens.heroStart);
    expect(preview.style.getPropertyValue("--preview-hero-end")).toBe(tokens.heroEnd);

    expect(within(preview).getByText("Thẻ bài thi trên cổng học viên")).toBeInTheDocument();
    expect(within(preview).getByText("-20%")).toBeInTheDocument();
    expect(
      within(preview).getByText("Đề thi thử Đánh giá năng lực HSA số 01"),
    ).toBeInTheDocument();
    expect(within(preview).getByText("Mua bài thi")).toBeInTheDocument();
    expect(within(preview).getByText("Vào bài thi · Còn 3 lượt")).toBeInTheDocument();

    const previewControls = preview.querySelectorAll("button, input, a[href], [tabindex]");
    expect(previewControls).toHaveLength(6);
    for (const control of previewControls) {
      expect(control).toHaveAttribute("tabindex", "-1");
    }
    expect(screen.queryByRole("button", { name: "Nút chính" })).toBeNull();
  });

  it("Tự tùy chỉnh tách ngoài tab, chép màu bộ đang chọn, báo lỗi sau blur, chặn lưu và đưa tiêu điểm vào ô sai", async () => {
    const saveMock = vi.fn<AppearanceSaver>();
    renderAppearance({ saveAppearance: saveMock });
    await screen.findByRole("heading", { name: "Tùy chỉnh giao diện" });

    const tabpanel = screen.getByRole("tabpanel");
    const customBtn = screen.getByRole("button", { name: /Tự tùy chỉnh/ });
    expect(tabpanel.contains(customBtn)).toBe(false);

    await userEvent.click(screen.getByRole("button", { name: /Hải quân trầm & Đất nung/ }));
    await userEvent.click(customBtn);

    expect(customBtn).toHaveAttribute("aria-pressed", "true");
    for (const tab of screen.getAllByRole("tab")) {
      expect(tab.querySelector("[data-active-preset-dot]")).toBeNull();
    }

    const navyTokens = resolveThemeTokens({ presetId: "navy-balanced" }, "light");
    const primaryInput = screen.getByLabelText("Màu chính") as HTMLInputElement;
    const accentInput = screen.getByLabelText("Màu nhấn") as HTMLInputElement;
    expect(primaryInput.value).toBe(navyTokens.scale[600]);
    expect(accentInput.value).toBe(navyTokens.accent500);

    await userEvent.clear(primaryInput);
    await userEvent.type(primaryInput, "#12G");
    expect(screen.queryByRole("alert")).toBeNull();
    expect(primaryInput).not.toHaveAttribute("aria-invalid");
    expect(screen.queryByText(/Mã màu phải có dạng #RRGGBB/)).toBeNull();
    expect(screen.getByText(viMessages.appearance.primaryHelper)).toBeInTheDocument();

    await userEvent.tab();
    const hexError = screen.getByRole("alert");
    expect(hexError).toHaveTextContent(/Mã màu phải có dạng #RRGGBB, ví dụ #1F506B/);
    expect(primaryInput).toHaveAttribute("aria-invalid", "true");
    expect(primaryInput.getAttribute("aria-describedby")).toContain(hexError.id);

    await userEvent.clear(primaryInput);
    await userEvent.type(primaryInput, "#123456");
    expect(screen.queryByRole("alert")).toBeNull();
    expect((screen.getByLabelText("Chọn màu chính") as HTMLInputElement).value).toBe("#123456");
    await userEvent.type(primaryInput, "{Backspace}");
    expect(screen.queryByRole("alert")).toBeNull();

    await userEvent.clear(primaryInput);
    await userEvent.type(primaryInput, "#BAD");
    await userEvent.click(screen.getByRole("button", { name: "Lưu và áp dụng" }));
    expect(saveMock).not.toHaveBeenCalled();
    expect(primaryInput).toHaveAttribute("aria-invalid", "true");
    expect(primaryInput).toHaveFocus();
    expect(screen.getByRole("alert")).toHaveTextContent(/#1F506B/);

    await userEvent.clear(primaryInput);
    await userEvent.type(primaryInput, "#1F506B");
    await userEvent.clear(accentInput);
    await userEvent.type(accentInput, "#ZZ");
    await userEvent.click(screen.getByRole("button", { name: "Lưu và áp dụng" }));
    expect(saveMock).not.toHaveBeenCalled();
    expect(accentInput).toHaveAttribute("aria-invalid", "true");
    expect(accentInput).toHaveFocus();
    expect(screen.getByRole("alert")).toHaveTextContent(/#795832/);

    await userEvent.clear(accentInput);
    await userEvent.type(accentInput, "#795832");
    expect((screen.getByLabelText("Chọn màu nhấn") as HTMLInputElement).value).toBe("#795832");
    expect(screen.getByText(/Hai màu dùng được/)).toBeInTheDocument();

    const primaryPicker = screen.getByLabelText("Chọn màu chính") as HTMLInputElement;
    fireEvent.change(primaryPicker, { target: { value: "#fde047" } });
    expect(primaryInput.value).toBe("#FDE047");
    expect(screen.getByTestId("appearance-preview").style.getPropertyValue("--color-primary-600")).toBe("#FDE047");
    expect(screen.getByText(/Nút chính sẽ dùng chữ tối \(tương phản/)).toBeInTheDocument();

    await userEvent.clear(primaryInput);
    await userEvent.type(primaryInput, "#E02424");
    expect(screen.getByText("Màu chính dễ nhầm với màu báo lỗi")).toBeInTheDocument();

    await userEvent.clear(primaryInput);
    await userEvent.type(primaryInput, "#1F506B");
    await userEvent.clear(accentInput);
    await userEvent.type(accentInput, "#D32F2F");
    expect(screen.getByText("Màu nhấn dễ nhầm với màu báo lỗi")).toBeInTheDocument();

    await userEvent.clear(primaryInput);
    await userEvent.type(primaryInput, "#E02424");
    expect(screen.getByText("Màu chính và màu nhấn dễ nhầm với màu báo lỗi")).toBeInTheDocument();

    await userEvent.clear(primaryInput);
    await userEvent.type(primaryInput, "#1F506B");
    await userEvent.clear(accentInput);
    await userEvent.type(accentInput, "#22536E");
    expect(screen.getByText("Nút nhấn sẽ không nổi bật so với nút chính")).toBeInTheDocument();
  });

  it("D-65: bấm Tự tùy chỉnh từ một bộ luôn chép màu của bộ đó, kể cả khi đã có màu tự chọn lưu trước hoặc vừa nhập", async () => {
    renderAppearance({
      loadAppearance: async () => ({
        palette: { presetId: "ocean-balanced", custom: { primary: "#0F3C6E", accent: "#00B4A6" } },
        mode: "light",
        version: 5,
      }),
    });
    await screen.findByRole("heading", { name: "Tùy chỉnh giao diện" });
    const expectColorsOf = (presetId: "ocean-balanced" | "navy-balanced") => {
      const tokens = resolveThemeTokens({ presetId }, "light");
      expect((screen.getByLabelText("Màu chính") as HTMLInputElement).value).toBe(tokens.scale[600]);
      expect((screen.getByLabelText("Màu nhấn") as HTMLInputElement).value).toBe(tokens.accent500);
    };

    await userEvent.click(screen.getByRole("button", { name: /Tự tùy chỉnh/ }));
    expectColorsOf("ocean-balanced");

    const primaryInput = screen.getByLabelText("Màu chính");
    await userEvent.clear(primaryInput);
    await userEvent.type(primaryInput, "#7C3AED");
    await userEvent.click(screen.getByRole("button", { name: /Hải quân trầm & Đất nung/ }));
    expect(screen.queryByLabelText("Màu chính")).not.toBeInTheDocument();

    await userEvent.click(screen.getByRole("button", { name: /Tự tùy chỉnh/ }));
    expectColorsOf("navy-balanced");
  });

  it.each([412, 409])("lưu và áp dụng gửi đúng body, hiện toast, xử lý xung đột %i và khôi phục mặc định qua hộp thoại", async (conflictStatus) => {
    const saveMock = vi
      .fn<AppearanceSaver>()
      .mockRejectedValueOnce(new ApiStatusError(conflictStatus))
      .mockResolvedValueOnce({
        palette: { presetId: "navy-balanced" },
        mode: "dark",
        version: 4,
      });
    const loadMock = vi
      .fn<AppearanceLoader>()
      .mockResolvedValueOnce(DEFAULT_SERVER)
      .mockResolvedValueOnce({
        palette: { presetId: "mint-balanced" },
        mode: "light",
        version: 3,
      });
    const resetMock = vi.fn<AppearanceResetter>().mockResolvedValue({
      palette: { presetId: "ocean-balanced" },
      mode: "light",
      version: 5,
    });

    renderAppearance({
      loadAppearance: loadMock,
      saveAppearance: saveMock,
      resetAppearance: resetMock,
    });

    await screen.findByRole("heading", { name: "Tùy chỉnh giao diện" });
    await userEvent.click(screen.getByRole("button", { name: /Hải quân trầm & Đất nung/ }));
    await userEvent.click(screen.getByRole("radio", { name: "Tối" }));

    const scrollSpy = vi.fn();
    Element.prototype.scrollIntoView = scrollSpy;

    await userEvent.click(screen.getByRole("button", { name: "Lưu và áp dụng" }));
    expect(
      await screen.findByText(/Cấu hình giao diện đã được cập nhật từ nơi khác/),
    ).toBeInTheDocument();
    expect(scrollSpy).toHaveBeenCalled();

    await userEvent.click(screen.getByRole("button", { name: "Tải lại cấu hình mới nhất" }));
    await waitFor(() => expect(loadMock).toHaveBeenCalledTimes(2));

    const mintTokens = resolveThemeTokens({ presetId: "mint-balanced" }, "light");
    expect(
      getComputedStyle(document.documentElement).getPropertyValue("--color-primary-fill").trim(),
    ).toBe(mintTokens.primaryFill);

    await userEvent.click(screen.getByRole("tab", { name: /Chuyển sắc đồng điệu/ }));
    await userEvent.click(screen.getByRole("tab", { name: /Tương phản ấm – lạnh/ }));
    await userEvent.click(screen.getByRole("button", { name: /Hải quân trầm & Đất nung/ }));
    await userEvent.click(screen.getByRole("radio", { name: "Tối" }));
    await userEvent.click(screen.getByRole("button", { name: "Lưu và áp dụng" }));

    await waitFor(() => expect(saveMock).toHaveBeenCalledTimes(2));
    expect(saveMock).toHaveBeenLastCalledWith({
      palette: { presetId: "navy-balanced" },
      mode: "dark",
      version: 3,
    });
    expect(document.documentElement.dataset.theme).toBe("dark");
    expect(
      await screen.findByText("Đã lưu và áp dụng giao diện mới cho toàn hệ thống."),
    ).toBeInTheDocument();

    const darkNavyTokens = resolveThemeTokens({ presetId: "navy-balanced" }, "dark");
    expect(
      getComputedStyle(document.documentElement).getPropertyValue("--color-primary-fill").trim(),
    ).toBe(darkNavyTokens.primaryFill);
    expect(document.getElementById(THEME_STYLE_ELEMENT_ID)?.textContent).toContain(':root[data-theme="dark"]');
    expect(screen.getByRole("region", { name: /Thông báo/ })).toBeInTheDocument();

    await userEvent.click(screen.getByRole("tab", { name: /Đồng tông tối giản/ }));
    await userEvent.click(screen.getByRole("button", { name: "Khôi phục mặc định" }));
    const cancelDialog = await screen.findByRole("dialog");
    await userEvent.click(within(cancelDialog).getByRole("button", { name: "Hủy" }));
    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
    expect(resetMock).not.toHaveBeenCalled();

    await userEvent.click(screen.getByRole("button", { name: "Khôi phục mặc định" }));
    const confirmDialog = await screen.findByRole("dialog");
    const confirmBtn = within(confirmDialog).getByRole("button", { name: "Khôi phục mặc định" });
    expect(confirmBtn).toHaveClass("bg-danger-solid");
    await userEvent.click(confirmBtn);

    await waitFor(() => expect(resetMock).toHaveBeenCalledWith({ version: 4 }));
    expect(document.documentElement.dataset.theme).toBe("light");
    expect(
      getComputedStyle(document.documentElement).getPropertyValue("--color-primary-600").trim().toUpperCase(),
    ).toBe("#386682");
    expect(screen.getAllByRole("tab")[0]).toHaveAttribute("aria-selected", "true");
    expect(screen.getByRole("button", { name: /Biển Bắc Âu & Gỗ lũa/ })).toHaveAttribute(
      "aria-pressed",
      "true",
    );
    expect(screen.getByRole("radio", { name: "Sáng" })).toBeChecked();
    expect(await screen.findByText("Đã khôi phục giao diện mặc định.")).toBeInTheDocument();
  });

  it("giữ nguyên data-theme theo cookie thi360_theme khi bấm Lưu và áp dụng nhưng vẫn cập nhật style tag", async () => {
    document.documentElement.dataset.theme = "dark";
    document.cookie = "thi360_theme=dark; path=/";
    const saveMock = vi.fn<AppearanceSaver>().mockResolvedValueOnce({
      palette: { presetId: "navy-balanced" },
      mode: "light",
      version: 3,
    });

    renderAppearance({ saveAppearance: saveMock });
    await screen.findByRole("heading", { name: "Tùy chỉnh giao diện" });
    await userEvent.click(screen.getByRole("button", { name: /Hải quân trầm & Đất nung/ }));
    await userEvent.click(screen.getByRole("radio", { name: "Sáng" }));
    await userEvent.click(screen.getByRole("button", { name: "Lưu và áp dụng" }));

    await waitFor(() => expect(saveMock).toHaveBeenCalledTimes(1));
    expect(document.documentElement.dataset.theme).toBe("dark");
    expect(document.getElementById(THEME_STYLE_ELEMENT_ID)?.textContent).toContain("#133870");
  });

  it("hiển thị thông báo lỗi theo mã lỗi next-intl, không dùng message thô từ backend", async () => {
    const saveMock = vi
      .fn<AppearanceSaver>()
      .mockRejectedValueOnce(
        new AppearanceApiError(400, "Raw backend error text", "VALIDATION_FAILED"),
      );

    renderAppearance({ saveAppearance: saveMock });
    await screen.findByRole("heading", { name: "Tùy chỉnh giao diện" });
    await userEvent.click(screen.getByRole("button", { name: "Lưu và áp dụng" }));

    const alerts = await screen.findAllByRole("alert");
    expect(
      alerts.some((node) =>
        node.textContent?.includes("Dữ liệu màu hoặc bộ phối màu không hợp lệ."),
      ),
    ).toBe(true);
    expect(screen.queryByText("Raw backend error text")).not.toBeInTheDocument();
  });

  it("AC-1: tên 18 bộ phối màu trong vi.json và en.json khớp hoàn toàn tệp oracle palette-source.json", () => {
    const oracle = readPaletteOracle();
    expect(oracle.presets).toHaveLength(PRESET_PALETTES.length);

    const viPresets = viMessages.appearance.presets as Record<string, string>;
    const enPresets = en.appearance.presets as Record<string, string>;
    const oracleIds = oracle.presets.map((preset) => preset.id).sort();

    expect(Object.keys(viPresets).sort()).toEqual(oracleIds);
    expect(Object.keys(enPresets).sort()).toEqual(oracleIds);

    for (const preset of oracle.presets) {
      expect(viPresets[preset.id]).toBe(preset.name.vi);
      expect(enPresets[preset.id]).toBe(preset.name.en);
    }
  });

  it("AC-7: nhánh appearance của vi.json/en.json cùng tập khóa và màn vi/en không lẫn chuỗi ngôn ngữ kia", async () => {
    expect(collectLeafKeys(viMessages.appearance)).toEqual(collectLeafKeys(en.appearance));

    const { container: viContainer, unmount } = renderAppearance({ locale: "vi" });
    await screen.findByRole("heading", { name: "Tùy chỉnh giao diện" });
    await userEvent.click(screen.getByRole("tab", { name: "Tất cả (18)" }));
    await userEvent.click(screen.getByRole("button", { name: /Tự tùy chỉnh/ }));

    const viText = viContainer.textContent ?? "";
    expect(screen.getAllByText(/tương phản \d+,\d:1/).length).toBeGreaterThan(0);
    expect(viText).toContain("Thẻ bài thi trên cổng học viên");
    for (const enPhrase of [
      "Appearance settings",
      "Warm–Cool Contrast",
      "Analogous Harmony",
      "Minimal Tonal",
      "Nordic Ocean",
      "Student portal exam card",
      "Restore defaults",
      "Save and apply",
    ]) {
      expect(viText).not.toContain(enPhrase);
    }
    unmount();

    const { container: enContainer } = renderAppearance({ locale: "en" });
    await screen.findByRole("heading", { name: "Appearance settings" });
    expect(screen.getByText(/contrast 8\.7:1/)).toBeInTheDocument();

    await userEvent.click(screen.getByRole("tab", { name: "All (18)" }));
    await userEvent.click(screen.getByRole("button", { name: /Custom/ }));

    const enText = enContainer.textContent ?? "";
    expect(enText).toContain("Student portal exam card");
    expect(VIETNAMESE_DIACRITIC_RE.test(enText)).toBe(false);
    for (const viPhrase of [
      "Tùy chỉnh giao diện",
      "Tương phản ấm – lạnh",
      "Chuyển sắc đồng điệu",
      "Đồng tông tối giản",
      "Biển Bắc Âu",
      "Thẻ bài thi trên cổng học viên",
      "Khôi phục mặc định",
      "Lưu và áp dụng",
    ]) {
      expect(enText).not.toContain(viPhrase);
    }
  });
});

describe("appearance api client", () => {
  it("loadAppearance gọi GET /api/v1/appearance và trả null khi 204", async () => {
    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(Response.json(DEFAULT_SERVER))
      .mockResolvedValueOnce(new Response(null, { status: 204 }));
    vi.stubGlobal("fetch", fetchMock);

    await expect(apiLoadAppearance()).resolves.toEqual(DEFAULT_SERVER);
    await expect(apiLoadAppearance()).resolves.toBeNull();

    const firstRequest = fetchMock.mock.calls[0]?.[0] as Request;
    expect(firstRequest.method).toBe("GET");
    expect(firstRequest.url).toMatch(/\/api\/v1\/appearance$/);
    expect(firstRequest.credentials).toBe("include");
    expect(firstRequest.cache).toBe("no-store");
  });

  it("saveAppearance gửi PUT kèm XSRF token và giữ xử lý lỗi 412 / 400", async () => {
    document.cookie = "thi360_xsrf=xsrf-token-123; path=/";
    const savedResponse: AppearanceResponse = {
      palette: { presetId: "navy-balanced" },
      mode: "dark",
      version: 3,
    };
    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(Response.json(savedResponse))
      .mockResolvedValueOnce(
        Response.json(
          { code: "VERSION_CONFLICT", message: "Cấu hình đã thay đổi", fieldErrors: [], traceId: "t1" },
          { status: 412 },
        ),
      )
      .mockResolvedValueOnce(
        Response.json(
          { code: "VALIDATION_FAILED", message: "Mã màu không hợp lệ", fieldErrors: [], traceId: "t2" },
          { status: 400 },
        ),
      );
    vi.stubGlobal("fetch", fetchMock);

    const result = await apiSaveAppearance({
      palette: { presetId: "navy-balanced" },
      mode: "dark",
      version: 2,
    });
    expect(result).toEqual(savedResponse);

    const firstRequest = fetchMock.mock.calls[0]?.[0] as Request;
    expect(firstRequest.method).toBe("PUT");
    expect(firstRequest.url).toMatch(/\/api\/v1\/admin\/appearance$/);
    expect(firstRequest.headers.get("x-xsrf-token")).toBe("xsrf-token-123");
    expect(firstRequest.credentials).toBe("include");

    await expect(
      apiSaveAppearance({ palette: { presetId: "navy-balanced" }, mode: "dark", version: 2 }),
    ).rejects.toMatchObject({
      name: "AppearanceApiError",
      status: 412,
      code: "VERSION_CONFLICT",
    } satisfies Partial<AppearanceApiError>);

    await expect(
      apiSaveAppearance({
        palette: { presetId: "custom", custom: { primary: "bad", accent: "#795832" } },
        mode: "light",
        version: 2,
      }),
    ).rejects.toMatchObject({
      name: "AppearanceApiError",
      status: 400,
      code: "VALIDATION_FAILED",
      message: "Mã màu không hợp lệ",
    } satisfies Partial<AppearanceApiError>);
  });

  it("resetAppearance gửi POST /api/v1/admin/appearance/reset kèm XSRF token", async () => {
    document.cookie = "thi360_xsrf=xsrf-reset; path=/";
    const fetchMock = vi.fn().mockResolvedValueOnce(Response.json(DEFAULT_SERVER));
    vi.stubGlobal("fetch", fetchMock);

    const result = await apiResetAppearance({ version: 2 });
    expect(result).toEqual(DEFAULT_SERVER);

    const request = fetchMock.mock.calls[0]?.[0] as Request;
    expect(request.method).toBe("POST");
    expect(request.url).toMatch(/\/api\/v1\/admin\/appearance\/reset$/);
    expect(request.headers.get("x-xsrf-token")).toBe("xsrf-reset");
    expect(await request.json()).toEqual({ version: 2 });
  });

  it("AC-5: PUT /admin/appearance và POST /admin/appearance/reset đi qua PrincipalGuard; GET công khai /api/v1/appearance không so principal", async () => {
    const guard = getPrincipalGuard();
    guard.reset();
    guard.bind("APP:admin-A");
    document.cookie = "thi360_xsrf=xsrf-guard; path=/";

    try {
      const fetchMock = vi
        .fn<typeof fetch>()
        .mockResolvedValueOnce(
          new Response(JSON.stringify(DEFAULT_SERVER), {
            status: 200,
            headers: {
              "Content-Type": "application/json",
              [PRINCIPAL_HEADER_NAME]: "APP:other-principal",
            },
          }),
        )
        .mockResolvedValueOnce(
          new Response(JSON.stringify(DEFAULT_SERVER), {
            status: 200,
            headers: {
              "Content-Type": "application/json",
              [PRINCIPAL_HEADER_NAME]: "APP:admin-B",
            },
          }),
        )
        .mockResolvedValueOnce(
          new Response(JSON.stringify(DEFAULT_SERVER), {
            status: 200,
            headers: {
              "Content-Type": "application/json",
              [PRINCIPAL_HEADER_NAME]: "APP:admin-B",
            },
          }),
        );
      vi.stubGlobal("fetch", fetchMock);

      // GET công khai không so principal -> vẫn thành công dù header khác.
      const loaded = await apiLoadAppearance();
      expect(loaded).toEqual(DEFAULT_SERVER);

      // PUT admin đi qua PrincipalGuard -> lệch principal thì từ chối ngay.
      await expect(
        apiSaveAppearance({ palette: { presetId: "ocean-balanced" }, mode: "light", version: 1 }),
      ).rejects.toBeInstanceOf(PrincipalMismatchError);

      // POST reset admin đi qua PrincipalGuard -> lệch principal thì từ chối ngay.
      await expect(apiResetAppearance({ version: 1 })).rejects.toBeInstanceOf(PrincipalMismatchError);
    } finally {
      guard.reset();
    }
  });
});

describe("applyAppearanceToDocument", () => {
  it("áp dụng config.mode khi không có cookie hoặc cookie sai giá trị và cập nhật style tag", () => {
    applyAppearanceToDocument({
      palette: { presetId: "navy-balanced" },
      mode: "dark",
      version: 1,
    });
    expect(document.documentElement.dataset.theme).toBe("dark");
    expect(document.getElementById(THEME_STYLE_ELEMENT_ID)?.textContent).toContain("#133870");

    document.cookie = "thi360_theme=sepia; path=/";
    applyAppearanceToDocument({
      palette: { presetId: "ocean-balanced" },
      mode: "light",
      version: 2,
    });
    expect(document.documentElement.dataset.theme).toBe("light");
    expect(document.getElementById(THEME_STYLE_ELEMENT_ID)?.textContent).toContain("#1F506B");
  });

  it("ưu tiên cookie thi360_theme hợp lệ khi áp dụng cấu hình mới và vẫn cập nhật style tag", () => {
    document.cookie = "thi360_theme=dark; path=/";
    applyAppearanceToDocument({
      palette: { presetId: "navy-balanced" },
      mode: "light",
      version: 1,
    });
    expect(document.documentElement.dataset.theme).toBe("dark");
    expect(document.getElementById(THEME_STYLE_ELEMENT_ID)?.textContent).toContain("#133870");

    document.cookie = "thi360_theme=light; path=/";
    applyAppearanceToDocument({
      palette: { presetId: "ocean-balanced" },
      mode: "dark",
      version: 2,
    });
    expect(document.documentElement.dataset.theme).toBe("light");
    expect(document.getElementById(THEME_STYLE_ELEMENT_ID)?.textContent).toContain("#1F506B");
  });
});
