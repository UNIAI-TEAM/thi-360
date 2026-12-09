import { useVirtualizer } from "@tanstack/react-virtual";
import { act, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { useState } from "react";
import { describe, expect, it, vi } from "vitest";
import { TreeView, type TreeViewItem } from "./tree-view";

vi.mock(import("@tanstack/react-virtual"), { spy: true });

const SAMPLE_ITEMS: TreeViewItem[] = [
  {
    id: "n-1",
    parentId: null,
    depth: 1,
    code: "0D1",
    name: "Mệnh đề. Tập hợp",
    hasChildren: true,
    leafCount: 4,
    refsSummary: "Toán · Lớp 10",
  },
  {
    id: "n-1-1",
    parentId: "n-1",
    depth: 2,
    code: "0D1-1",
    name: "Mệnh đề",
    hasChildren: true,
    leafCount: 2,
  },
  {
    id: "n-1-1-1",
    parentId: "n-1-1",
    depth: 3,
    code: "0D1-1-1",
    name: "Mệnh đề chứa biến",
    hasChildren: false,
    statusLabel: "Ngừng theo cấp trên",
    statusTone: "warning",
    inactive: true,
  },
  {
    id: "n-2",
    parentId: null,
    depth: 1,
    code: "0D2",
    name: "Bất phương trình",
    hasChildren: false,
    leafCount: 0,
    statusLabel: "Ngừng sử dụng",
    statusTone: "neutral",
    inactive: true,
  },
];

function TreeHarness({
  initialItems = SAMPLE_ITEMS,
  initialExpanded = [],
  onLazyLoad,
}: {
  initialItems?: TreeViewItem[];
  initialExpanded?: string[];
  onLazyLoad?: (item: TreeViewItem) => TreeViewItem[];
}) {
  const [items, setItems] = useState<TreeViewItem[]>(initialItems);
  const [expanded, setExpanded] = useState<Set<string>>(() => new Set(initialExpanded));
  const [selectedId, setSelectedId] = useState<string | null>(null);

  function handleToggle(item: TreeViewItem) {
    setExpanded((prev) => {
      const next = new Set(prev);
      if (next.has(item.id)) {
        next.delete(item.id);
      } else {
        next.add(item.id);
        if (onLazyLoad && !items.some((i) => i.parentId === item.id)) {
          const children = onLazyLoad(item);
          setItems((curr) => [...curr, ...children]);
        }
      }
      return next;
    });
  }

  return (
    <TreeView
      aria-label="Cây thử nghiệm"
      items={items}
      expandedIds={expanded}
      selectedId={selectedId}
      onToggleExpand={handleToggle}
      onSelect={(item) => setSelectedId(item.id)}
      labels={{
        expandNode: (name) => `Mở ${name}`,
        collapseNode: (name) => `Thu gọn ${name}`,
        loadingChildren: "Đang tải",
      }}
    />
  );
}

describe("TreeView", () => {
  it("cuộn theo chỉ số và focus đúng nút mới ngoài cửa sổ khi tầng tải xong", async () => {
    vi.spyOn(Element.prototype, "clientHeight", "get").mockReturnValue(270);
    vi.spyOn(HTMLElement.prototype, "offsetHeight", "get").mockReturnValue(54);
    const roots = Array.from({ length: 150 }, (_, i) => ({
      ...SAMPLE_ITEMS[3]!, id: `root-${i}`, code: `C${i}`, name: `Chương ${i}`,
    }));
    const added = { ...roots[0]!, id: "new", code: "NEW", name: "Chương mới" };
    const props = {
      "aria-label": "Cây", windowRows: true, expandedIds: new Set<string>(),
      labels: { expandNode: (n: string) => n, collapseNode: (n: string) => n },
      onSelect: vi.fn(), onToggleExpand: vi.fn(),
    };
    const view = render(<TreeView {...props} items={roots} />);
    const instance = vi.mocked(useVirtualizer).mock.results.at(-1)!.value!;
    const scroll = vi.spyOn(instance, "scrollToIndex");
    const onRevealed = vi.fn();
    view.rerender(<TreeView {...props} items={roots} revealItemId={added.id} onItemRevealed={onRevealed} />);
    expect(scroll).not.toHaveBeenCalled();
    expect(screen.queryByRole("treeitem", { name: "NEW Chương mới" })).toBeNull();

    // Nút được chèn ở giữa danh sách, không phải nút cuối như khi nhấn End.
    const items = [...roots.slice(0, 91), added, ...roots.slice(91)];
    view.rerender(<TreeView {...props} items={items} revealItemId={added.id} onItemRevealed={onRevealed} />);
    await waitFor(() => expect(scroll).toHaveBeenCalledWith(91, expect.objectContaining({ behavior: "instant" })));
    const row = await screen.findByRole("treeitem", { name: "NEW Chương mới" });
    await waitFor(() => expect(row).toHaveFocus());
    expect(row).toHaveAttribute("tabindex", "0");
    expect(onRevealed).toHaveBeenCalledTimes(1);
    expect(props.onSelect).not.toHaveBeenCalled();
  });

  it.each([false, true])("đánh dấu dòng sau khi chuyển focus, tùy giảm chuyển động: %s", (reduce) => {
    const media = window.matchMedia.bind(window);
    vi.spyOn(window, "matchMedia").mockImplementation((query) => ({
      ...media(query), matches: query === "(prefers-reduced-motion: reduce)" && reduce,
    }));
    const props = {
      "aria-label": "Cây", items: SAMPLE_ITEMS, expandedIds: new Set<string>(),
      labels: { expandNode: (n: string) => n, collapseNode: (n: string) => n },
      onSelect: vi.fn(), onToggleExpand: vi.fn(),
    };
    const view = render(<TreeView {...props} />);
    const row = screen.getByRole("treeitem", { name: "0D2 Bất phương trình" });
    row.animate = vi.fn();
    view.rerender(<TreeView {...props} revealItemId="n-2" />);
    expect(row).toHaveFocus();
    expect(row).toHaveAttribute("aria-selected", "false");
    expect(row.animate).toHaveBeenCalledTimes(reduce ? 0 : 1);
  });

  it("tên truy cập của treeitem là mã rồi tên như chữ đang hiện, không gộp chip, số đếm, nút mở/đóng (VIS-10, C-06)", () => {
    render(<TreeHarness initialExpanded={["n-1", "n-1-1"]} />);
    const items = screen.getAllByRole("treeitem");
    expect(items[0]).toHaveAccessibleName("0D1 Mệnh đề. Tập hợp");
    expect(items[1]).toHaveAccessibleName("0D1-1 Mệnh đề");
    expect(items[2]).toHaveAccessibleName("0D1-1-1 Mệnh đề chứa biến");
    expect(items[3]).toHaveAccessibleName("0D2 Bất phương trình");
    expect(screen.getByRole("treeitem", { name: "0D1-1-1 Mệnh đề chứa biến" })).toBe(items[2]);
  });

  it("trạng thái khác Hoạt động và liên kết riêng là mô tả của dòng (C-06)", () => {
    render(<TreeHarness initialExpanded={["n-1", "n-1-1"]} />);
    const items = screen.getAllByRole("treeitem");
    // Liên kết riêng: mô tả lấy từ dòng chữ đầy đủ, kể cả khi cây hẹp chỉ hiện chip +N.
    expect(items[0]).toHaveAccessibleDescription("Toán · Lớp 10");
    // Nút đang hoạt động, không có liên kết riêng: không có mô tả.
    expect(items[1]).not.toHaveAttribute("aria-describedby");
    expect(items[2]).toHaveAccessibleDescription("Ngừng theo cấp trên");
    expect(items[3]).toHaveAccessibleDescription("Ngừng sử dụng");
  });

  it("mô tả gồm cả trạng thái lẫn liên kết khi dòng có cả hai (C-06)", () => {
    render(
      <TreeView
        aria-label="Cây mô tả"
        items={[
          {
            id: "a",
            parentId: null,
            depth: 1,
            code: "CH1",
            name: "Hàm số",
            hasChildren: false,
            statusLabel: "Ngừng sử dụng",
            refsSummary: "Toán học, Lớp 10",
            refsCount: 2,
          },
        ]}
        expandedIds={new Set()}
        onToggleExpand={vi.fn()}
        onSelect={vi.fn()}
        labels={{ expandNode: (n) => n, collapseNode: (n) => n }}
      />,
    );
    const row = screen.getByRole("treeitem", { name: "CH1 Hàm số" });
    expect(row).toHaveAccessibleDescription("Ngừng sử dụng Toán học, Lớp 10");
  });

  it("render đúng role=tree, treeitem, aria-level, aria-expanded, aria-selected và chỉ hiện chip khi khác Hoạt động", () => {
    render(<TreeHarness initialExpanded={["n-1", "n-1-1"]} />);

    const tree = screen.getByRole("tree", { name: "Cây thử nghiệm" });
    const items = within(tree).getAllByRole("treeitem");
    expect(items).toHaveLength(4);

    expect(items[0]).toHaveAttribute("aria-level", "1");
    expect(items[0]).toHaveAttribute("aria-expanded", "true");
    expect(items[0]).toHaveAttribute("aria-setsize", "2");
    expect(items[0]).toHaveAttribute("aria-posinset", "1");
    expect(items[0]).toHaveAttribute("aria-selected", "false");
    expect(within(items[0]!).getByText("0D1")).toBeInTheDocument();
    expect(within(items[0]!).getByText("Toán · Lớp 10")).toBeInTheDocument();
    expect(within(items[0]!).getByText("4")).toBeInTheDocument();
    expect(within(items[0]!).queryByText("Hoạt động")).not.toBeInTheDocument();

    expect(items[2]).toHaveAttribute("aria-level", "3");
    expect(items[2]).not.toHaveAttribute("aria-expanded");
    expect(within(items[2]!).getByText("Ngừng theo cấp trên")).toBeInTheDocument();

    expect(items[3]).toHaveAttribute("aria-level", "1");
    expect(items[3]).toHaveAttribute("aria-setsize", "2");
    expect(items[3]).toHaveAttribute("aria-posinset", "2");
    expect(items[3]).not.toHaveAttribute("aria-expanded");
    expect(within(items[3]!).getByText("Ngừng sử dụng")).toBeInTheDocument();
  });

  it("nạp con lười theo parentId khi bấm nút mở rộng", async () => {
    const lazyMock = vi.fn((item: TreeViewItem) => [
      {
        id: `${item.id}-child`,
        parentId: item.id,
        depth: item.depth + 1,
        code: "0D1-1",
        name: "Bài con mới nạp",
        hasChildren: false,
      },
    ]);

    render(
      <TreeHarness
        initialItems={[SAMPLE_ITEMS[0]!, SAMPLE_ITEMS[3]!]}
        onLazyLoad={lazyMock}
      />,
    );

    expect(screen.queryByText("Bài con mới nạp")).not.toBeInTheDocument();
    await userEvent.click(screen.getByRole("button", { name: "Mở Mệnh đề. Tập hợp" }));

    expect(lazyMock).toHaveBeenCalledTimes(1);
    expect(screen.getByText("Bài con mới nạp")).toBeInTheDocument();
  });

  it("hỗ trợ điều hướng bàn phím ArrowDown, ArrowUp, ArrowRight, ArrowLeft, Home, End và Enter", async () => {
    render(<TreeHarness />);

    const root1 = screen.getAllByRole("treeitem")[0]!;
    root1.focus();
    expect(root1).toHaveFocus();

    // ArrowRight mở root1
    await userEvent.keyboard("{ArrowRight}");
    expect(root1).toHaveAttribute("aria-expanded", "true");
    expect(screen.getByText("Mệnh đề")).toBeInTheDocument();

    // ArrowRight lần nữa chuyển focus vào con đầu tiên (n-1-1)
    await userEvent.keyboard("{ArrowRight}");
    const child1 = screen.getAllByRole("treeitem")[1]!;
    expect(child1).toHaveFocus();

    // Enter chọn item đang focus
    await userEvent.keyboard("{Enter}");
    expect(child1).toHaveAttribute("aria-selected", "true");

    // End nhảy tới item cuối cùng (0D2)
    await userEvent.keyboard("{End}");
    const last = screen.getAllByRole("treeitem").at(-1)!;
    expect(last).toHaveFocus();

    // Home nhảy về item đầu tiên (0D1)
    await userEvent.keyboard("{Home}");
    expect(root1).toHaveFocus();

    // ArrowDown xuống child1, rồi ArrowLeft thu gọn child1 hoặc quay về cha
    await userEvent.keyboard("{ArrowDown}");
    expect(child1).toHaveFocus();
    await userEvent.keyboard("{ArrowLeft}");
    expect(root1).toHaveFocus();

    // ArrowLeft trên root1 đang mở sẽ thu gọn root1
    await userEvent.keyboard("{ArrowLeft}");
    expect(root1).toHaveAttribute("aria-expanded", "false");
    expect(screen.queryByText("Mệnh đề")).not.toBeInTheDocument();

    // ArrowUp / ArrowDown di chuyển giữa các nút gốc
    await userEvent.keyboard("{ArrowDown}");
    expect(screen.getAllByRole("treeitem")[1]).toHaveFocus();
    await userEvent.keyboard("{ArrowUp}");
    expect(root1).toHaveFocus();
  });

  it("không chặn Enter/Space khi focus đang ở nút thao tác bên trong renderTrailing", async () => {
    const onSelect = vi.fn();
    const onTrailingClick = vi.fn();

    render(
      <TreeView
        aria-label="Cây có nút thao tác"
        items={SAMPLE_ITEMS}
        expandedIds={new Set()}
        selectedId={null}
        onToggleExpand={vi.fn()}
        onSelect={onSelect}
        labels={{
          expandNode: (name) => `Mở ${name}`,
          collapseNode: (name) => `Thu gọn ${name}`,
        }}
        renderTrailing={(item) => (
          <button type="button" onClick={() => onTrailingClick(item.id)}>
            Sửa {item.code}
          </button>
        )}
      />,
    );

    const trailingBtn = screen.getByRole("button", { name: "Sửa 0D1" });
    trailingBtn.focus();
    expect(trailingBtn).toHaveFocus();

    await userEvent.keyboard("{Enter}");
    expect(onTrailingClick).toHaveBeenCalledTimes(1);
    expect(onTrailingClick).toHaveBeenCalledWith("n-1");
    expect(onSelect).not.toHaveBeenCalled();

    await userEvent.keyboard(" ");
    expect(onTrailingClick).toHaveBeenCalledTimes(2);
    expect(onSelect).not.toHaveBeenCalled();
  });

  it("giữ nguyên lớp text-text-secondary cho nút cấp 3 đang hoạt động", () => {
    const activeDepth3Items: TreeViewItem[] = [
      SAMPLE_ITEMS[0]!,
      SAMPLE_ITEMS[1]!,
      {
        id: "n-1-1-active",
        parentId: "n-1-1",
        depth: 3,
        code: "0D1-1-2",
        name: "Mệnh đề kéo theo",
        hasChildren: false,
      },
    ];

    render(<TreeHarness initialItems={activeDepth3Items} initialExpanded={["n-1", "n-1-1"]} />);

    const label = screen.getByText("Mệnh đề kéo theo");
    expect(label).toHaveClass("text-body", "font-normal", "text-text-secondary");
    expect(label).not.toHaveClass("text-text");
  });

  it("hỗ trợ renderLeading và renderRowWrapper mà không ảnh hưởng role=tree", () => {
    render(
      <TreeView
        aria-label="Cây mở rộng"
        items={SAMPLE_ITEMS}
        expandedIds={new Set()}
        selectedId={null}
        onToggleExpand={vi.fn()}
        onSelect={vi.fn()}
        labels={{
          expandNode: (name) => `Mở ${name}`,
          collapseNode: (name) => `Thu gọn ${name}`,
        }}
        renderLeading={(item) => <span data-testid={`lead-${item.id}`}>{item.code}</span>}
        renderRowWrapper={(item, row) => (
          <div data-testid={`wrap-${item.id}`} role="none">
            {row}
          </div>
        )}
      />,
    );

    expect(screen.getByTestId("wrap-n-1")).toBeInTheDocument();
    expect(screen.getByTestId("lead-n-1")).toHaveTextContent("0D1");
    expect(screen.getAllByRole("treeitem")).toHaveLength(2);
  });

  it("dòng đang chọn hiện đủ tên, không giới hạn hai dòng (C-14)", async () => {
    render(<TreeHarness />);
    const row = screen.getByRole("treeitem", { name: "0D1 Mệnh đề. Tập hợp" });
    const name = within(row).getByText("Mệnh đề. Tập hợp");
    expect(name).toHaveClass("line-clamp-2");

    await userEvent.click(row);
    expect(row).toHaveAttribute("aria-selected", "true");
    expect(name).not.toHaveClass("line-clamp-2");
  });

  describe("mở thao tác của dòng bằng phím (C-08)", () => {
    function renderWithMenu(onRowMenu = vi.fn()) {
      render(
        <>
          <p id="tree-hint">Shift+F10 để mở thao tác</p>
          <TreeView
            aria-label="Cây có menu"
            aria-describedby="tree-hint"
            items={SAMPLE_ITEMS}
            expandedIds={new Set()}
            onToggleExpand={vi.fn()}
            onSelect={vi.fn()}
            onRowMenu={onRowMenu}
            labels={{ expandNode: (n) => `Mở ${n}`, collapseNode: (n) => `Thu gọn ${n}` }}
            renderTrailing={(item) => (
              <button type="button" tabIndex={-1}>
                Thao tác {item.code}
              </button>
            )}
          />
        </>,
      );
      return onRowMenu;
    }

    it("Shift+F10 và phím menu gọi onRowMenu cho dòng đang focus; F10 không kèm Shift thì không", async () => {
      const onRowMenu = renderWithMenu();
      const [first, second] = screen.getAllByRole("treeitem");
      first!.focus();
      await userEvent.keyboard("{Shift>}{F10}{/Shift}");
      expect(onRowMenu).toHaveBeenLastCalledWith(expect.objectContaining({ id: "n-1" }));

      await userEvent.keyboard("{ArrowDown}");
      expect(second).toHaveFocus();
      await userEvent.keyboard("{ContextMenu}");
      expect(onRowMenu).toHaveBeenLastCalledWith(expect.objectContaining({ id: "n-2" }));

      await userEvent.keyboard("{F10}");
      expect(onRowMenu).toHaveBeenCalledTimes(2);
    });

    it("khai báo phím trên dòng, cây mô tả bằng dòng hướng dẫn, và chỉ là một điểm dừng Tab", () => {
      renderWithMenu();
      const tree = screen.getByRole("tree");
      expect(tree).toHaveAccessibleDescription("Shift+F10 để mở thao tác");
      const rows = screen.getAllByRole("treeitem");
      for (const row of rows) {
        expect(row).toHaveAttribute("aria-keyshortcuts", "Shift+F10 ContextMenu");
      }
      const tabStops = tree.querySelectorAll('[tabindex="0"], button:not([tabindex="-1"])');
      expect(tabStops).toHaveLength(1);
      expect(tabStops[0]).toBe(rows[0]);
    });

    it("chặn menu chuột phải của trình duyệt chỉ ngay sau phím menu, chuột phải vẫn như cũ", async () => {
      renderWithMenu();
      const row = screen.getAllByRole("treeitem")[0]!;
      row.focus();
      await userEvent.keyboard("{ContextMenu}");
      expect(fireEvent.contextMenu(row)).toBe(false);
      // Lần chuột phải sau đó không bị chặn.
      expect(fireEvent.contextMenu(row)).toBe(true);

      // Phím menu rồi bấm chuột (không có contextmenu từ phím): chuột phải ngay sau đó vẫn như cũ.
      await userEvent.keyboard("{ContextMenu}");
      fireEvent.pointerDown(row);
      expect(fireEvent.contextMenu(row)).toBe(true);
    });

    it("không truyền onRowMenu thì không khai báo phím", () => {
      render(<TreeHarness />);
      expect(screen.getAllByRole("treeitem")[0]).not.toHaveAttribute("aria-keyshortcuts");
    });

    it("focus trả về một dòng bằng mã cũng chuyển điểm dừng Tab sang dòng đó", () => {
      renderWithMenu();
      const rows = screen.getAllByRole("treeitem");
      act(() => rows[1]!.focus());
      expect(rows[1]).toHaveAttribute("tabindex", "0");
      expect(rows[0]).toHaveAttribute("tabindex", "-1");
    });
  });

  // V2-1: jsdom không có layout; kiểm tra hợp đồng lớp quyết định ai được giữ chiều rộng khi dòng hẹp.
  it("dòng hẹp: tên giữ >= 8rem và xuống tối đa hai dòng, mã chip bị chặn max-w-24, chip trạng thái và cụm thao tác không co, liên kết thu về +N", () => {
    render(
      <TreeView
        aria-label="Cây hẹp"
        items={[
          {
            id: "a",
            parentId: null,
            depth: 1,
            code: "CH_MWG2P0WN_DAI_QUA_MUC",
            name: "Chương có tên khá dài để kiểm tra",
            hasChildren: false,
            leafCount: 3,
            statusLabel: "Ngừng sử dụng",
            statusTone: "neutral",
            refsSummary: "Toán học, Lớp 10",
            refsCount: 2,
          },
        ]}
        expandedIds={new Set()}
        onToggleExpand={vi.fn()}
        onSelect={vi.fn()}
        labels={{ expandNode: (n) => n, collapseNode: (n) => n }}
        renderTrailing={() => <button type="button">Thao tác</button>}
      />,
    );

    const row = screen.getByRole("treeitem");
    const name = screen.getByText("Chương có tên khá dài để kiểm tra");
    // C-14: hai dòng thay vì cắt một dòng; không dựa vào `title`; dòng được focus bằng bàn phím hiện đủ tên.
    expect(name).toHaveClass(
      "@min-[22rem]:min-w-[8rem]",
      "@min-[22rem]:flex-1",
      "line-clamp-2",
      "group-focus-visible:line-clamp-none",
    );
    expect(name).not.toHaveClass("truncate");
    expect(name).not.toHaveAttribute("title");
    expect(row).toHaveClass("group");

    const code = screen.getByText("CH_MWG2P0WN_DAI_QUA_MUC");
    expect(code).toHaveClass("max-w-24", "truncate", "shrink-0");

    // Chip trạng thái đứng ngay sau tên (thứ tự hiển thị từ 22rem) và không bị ép co.
    const status = screen.getByText("Ngừng sử dụng");
    expect(status).toHaveClass("shrink-0", "@min-[22rem]:order-3");
    expect(code).toHaveClass("@min-[22rem]:order-1");
    expect(name).toHaveClass("@min-[22rem]:order-2");

    // Cây hẹp (dưới 22rem): tên một dòng riêng, mã và chip xuống dòng phụ; từ 22rem dòng phụ nhập vào hàng chính.
    const lines = name.parentElement!;
    expect(lines).toHaveClass("flex-col", "@min-[22rem]:flex-row");
    const meta = code.parentElement!;
    expect(meta.parentElement).toBe(lines);
    expect(meta).toHaveClass("flex-wrap", "@min-[22rem]:contents");
    expect(status.parentElement).toBe(meta);
    expect(name.compareDocumentPosition(meta) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    expect(screen.getByText("3").parentElement).toBe(meta);

    // Cụm thao tác không co: nút "⋯" không bao giờ tràn ra ngoài viền cây.
    const actions = screen.getByRole("button", { name: "Thao tác" }).parentElement;
    expect(actions).toHaveClass("shrink-0");

    // Liên kết: chữ đầy đủ chỉ từ @3xl; dưới đó là chip +N có tên đầy đủ ở aria-label.
    const refsFull = screen.getByText("Toán học, Lớp 10");
    expect(refsFull).toHaveClass("hidden", "@3xl:inline", "truncate", "max-w-48");
    const refsCollapsed = within(row).getByRole("img", { name: "Toán học, Lớp 10" });
    expect(refsCollapsed).toHaveTextContent("+2");
    expect(refsCollapsed).toHaveClass("@3xl:hidden", "shrink-0");

    // Vùng chứa cho các biến thể @3xl là chính cây.
    expect(screen.getByRole("tree")).toHaveClass("@container");
  });
});

describe("TreeView ở bề rộng điện thoại", () => {
  it("thụt cấp 12px khi cây hẹp, 28px từ 22rem", () => {
    render(
      <TreeView
        aria-label="Cây"
        items={SAMPLE_ITEMS}
        expandedIds={new Set(["n-1", "n-1-1"])}
        onToggleExpand={vi.fn()}
        onSelect={vi.fn()}
        labels={{ expandNode: (n) => n, collapseNode: (n) => n }}
      />,
    );
    const leaf = screen.getByRole("treeitem", { name: /Mệnh đề chứa biến/ });
    const indents = Array.from(leaf.children).filter((child) => child.getAttribute("aria-hidden") === "true");
    expect(indents).toHaveLength(2);
    for (const indent of indents) {
      expect(indent).toHaveClass("w-3", "@min-[22rem]:w-7");
      expect(indent).not.toHaveClass("w-7");
    }
  });
});

describe("TreeView: chuyển động mở/thu nhánh và chevron theo lò xo smooth (UNI-3091)", () => {
  it("mở nhánh bọc con trong nhóm có grid-template-rows + chevron xoay cùng nhịp (mở smooth, thu base ease-in), tôn trọng giảm chuyển động", async () => {
    render(<TreeHarness />);
    const toggle = screen.getByRole("button", { name: "Mở Mệnh đề. Tập hợp" });
    const chevron = toggle.querySelector("svg") as SVGElement;
    expect(chevron).toHaveClass(
      "transition-transform",
      "duration-(--duration-base)",
      "ease-(--ease-in)",
      "motion-reduce:transition-none",
    );
    expect(chevron).not.toHaveClass("rotate-90");

    await userEvent.click(toggle);
    expect(chevron).toHaveClass(
      "rotate-90",
      "duration-(--duration-spring-smooth)",
      "ease-(--ease-spring-smooth)",
    );
    const branch = document.querySelector<HTMLElement>("[data-tree-branch]");
    expect(branch).not.toBeNull();
    expect(branch).toHaveAttribute("role", "group");
    expect(branch).toHaveAttribute("data-state", "open");
    expect(branch).toHaveClass(
      "grid",
      "grid-rows-[1fr]",
      "motion-safe:transition-[grid-template-rows,opacity]",
      "motion-safe:duration-(--duration-spring-smooth)",
      "motion-safe:ease-(--ease-spring-smooth)",
    );
  });

  it("nhánh đã mở sẵn lúc tải đầu không chạy hiệu ứng starting; đóng nhánh chờ animation hoàn tất mới gỡ DOM", async () => {
    render(<TreeHarness initialExpanded={["n-1"]} />);
    const branch = document.querySelector<HTMLElement>("[data-tree-branch]")!;
    expect(branch).toHaveAttribute("data-state", "open");
    expect(branch.className).not.toContain("starting:grid-rows-[0fr]");

    let finishClose!: () => void;
    const finished = new Promise<void>((resolve) => {
      finishClose = resolve;
    });
    branch.getAnimations = () => [{ finished } as unknown as Animation];

    await userEvent.click(screen.getByRole("button", { name: "Thu gọn Mệnh đề. Tập hợp" }));
    expect(branch).toHaveAttribute("data-state", "closed");
    expect(branch).toHaveAttribute("aria-hidden", "true");
    expect(branch).toHaveClass("grid-rows-[0fr]", "opacity-0", "motion-safe:duration-(--duration-base)", "motion-safe:ease-(--ease-in)");
    expect(screen.getByText("Mệnh đề")).toBeInTheDocument();

    await act(async () => {
      finishClose();
      await finished;
    });
    expect(screen.queryByText("Mệnh đề")).not.toBeInTheDocument();
  });

  it("nơi gọi lọc sẵn items theo expandedIds (như TreeItemsPanel) vẫn giữ nhánh con trong lúc chạy hiệu ứng thu gọn", async () => {
    function FilteredHarness() {
      const [expanded, setExpanded] = useState<Set<string>>(() => new Set(["n-1"]));
      const filteredItems = SAMPLE_ITEMS.filter(
        (item) => !item.parentId || expanded.has(item.parentId),
      );
      return (
        <TreeView
          aria-label="Cấu trúc kiến thức"
          items={filteredItems}
          expandedIds={expanded}
          selectedId={null}
          onToggleExpand={(item) =>
            setExpanded((prev) => {
              const next = new Set(prev);
              if (next.has(item.id)) next.delete(item.id);
              else next.add(item.id);
              return next;
            })
          }
          onSelect={() => {}}
          labels={{
            expandNode: (name) => `Mở ${name}`,
            collapseNode: (name) => `Thu gọn ${name}`,
          }}
        />
      );
    }

    render(<FilteredHarness />);
    const branch = document.querySelector<HTMLElement>("[data-tree-branch]")!;
    let finishClose!: () => void;
    const finished = new Promise<void>((resolve) => {
      finishClose = resolve;
    });
    branch.getAnimations = () => [{ finished } as unknown as Animation];

    await userEvent.click(screen.getByRole("button", { name: "Thu gọn Mệnh đề. Tập hợp" }));
    expect(branch).toHaveAttribute("data-state", "closed");
    expect(branch).toHaveAttribute("aria-hidden", "true");
    expect(screen.getByText("Mệnh đề")).toBeInTheDocument();

    await act(async () => {
      finishClose();
      await finished;
    });
    expect(screen.queryByText("Mệnh đề")).not.toBeInTheDocument();
  });
});
