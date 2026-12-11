import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";

const css = readFileSync("src/styles/utilities.css", "utf8");
/** Bỏ chú thích để chỉ xét phần khai báo. */
const code = css.replace(/\/\*[\s\S]*?\*\//g, "");
const tokensCss = readFileSync("src/styles/tokens.css", "utf8");

describe("utilities.css", () => {
  it("không chứa mã màu: màu chỉ đi qua token", () => {
    expect(code).not.toMatch(/#[0-9a-f]{3,8}\b/i);
    expect(code).not.toMatch(/\b(rgb|rgba|hsl|hsla|oklch|oklab)\(/i);
    for (const [, name] of code.matchAll(/var\((--color-[\w-]+)/g)) {
      expect(tokensCss, `thiếu token ${name}`).toContain(`${name}:`);
    }
  });

  it("token màu bóng cuộn có ở cả chế độ sáng và tối", () => {
    expect(tokensCss.match(/--color-scroll-shadow:/g)).toHaveLength(2);
    const dark = tokensCss.slice(tokensCss.indexOf('[data-theme="dark"]'));
    expect(dark).toContain("--color-scroll-shadow:");
  });

  it("hai app cùng nhập file này ngay sau tokens.css", () => {
    for (const app of ["web-admin", "web-student"]) {
      const globals = readFileSync(`../../apps/${app}/src/app/globals.css`, "utf8");
      expect(globals, app).toMatch(
        /@import "[^"]*packages\/ui\/src\/styles\/tokens\.css";\r?\n@import "[^"]*packages\/ui\/src\/styles\/utilities\.css";/,
      );
    }
  });
});

describe("scroll-shadows-y", () => {
  it("khai báo đúng một lần, bằng @utility", () => {
    expect(code.match(/@utility\s+scroll-shadows-y\s*\{/g)).toHaveLength(1);
    expect(code).not.toMatch(/\.scroll-shadows-y/);
  });

  it("vẽ bóng bằng phần tử giả dính mép, không nhận chuột, không chiếm chỗ", () => {
    expect(code).toMatch(/&::before,\s*&::after\s*\{[^}]*position:\s*sticky;[^}]*pointer-events:\s*none;/);
    expect(code).toMatch(/&::before\s*\{[^}]*inset-block-start:\s*0;[^}]*margin-block-end:\s*-0\.75rem;/);
    expect(code).toMatch(/&::after\s*\{[^}]*inset-block-end:\s*0;[^}]*margin-block-start:\s*-0\.75rem;/);
  });

  it("tầng 1: truy vấn trạng thái cuộn theo hai phía", () => {
    expect(code).toMatch(/container-type:\s*scroll-state;/);
    expect(code).toContain("@container scroll-state(scrollable: block-start)");
    expect(code).toContain("@container scroll-state(scrollable: block-end)");
  });

  it("tầng 2: hoạt ảnh theo vị trí cuộn khi chưa có truy vấn trạng thái cuộn", () => {
    const start = code.indexOf("@supports not (container-type: scroll-state)");
    expect(start).toBeGreaterThanOrEqual(0);
    const block = code.slice(start, code.indexOf("@supports not ((container-type", start));
    // `animation` viết tắt đặt lại `animation-timeline`, nên dòng thời gian phải khai báo sau.
    expect(block.indexOf("animation-timeline: scroll()")).toBeGreaterThan(
      block.indexOf("animation: scroll-shadows-show"),
    );
    expect(code).toMatch(/@keyframes scroll-shadows-show\s*\{\s*to\s*\{\s*opacity:\s*1;/);
  });

  it("tầng 3: nền `local` trên màu nền của vùng cuộn khi chưa có cả hai", () => {
    const start = code.indexOf(
      "@supports not ((container-type: scroll-state) or (animation-timeline: scroll()))",
    );
    expect(start).toBeGreaterThanOrEqual(0);
    const block = code.slice(start);
    expect(block.match(/no-repeat\s+local/g)).toHaveLength(2);
    expect(block).toContain("var(--scroll-shadows-surface, var(--color-surface))");
  });

  it("tắt chuyển tiếp độ mờ khi người dùng chọn giảm chuyển động", () => {
    expect(code).toMatch(
      /@media \(prefers-reduced-motion: reduce\)\s*\{\s*&::before,\s*&::after\s*\{\s*transition:\s*none;/,
    );
  });
});

describe("tiện ích chuyển động kit-controls (UNI-3090)", () => {
  it("press-scale và press-scale-icon dùng đúng scale 0.97 / 0.92, nhịp instant -> bouncy, không co khi khóa/bận và tôn trọng giảm chuyển động", () => {
    const pressStart = code.indexOf("@utility press-scale {");
    const pressIconStart = code.indexOf("@utility press-scale-icon {");
    const switchStart = code.indexOf("@utility switch-thumb-motion {");
    expect(pressStart).toBeGreaterThanOrEqual(0);
    expect(pressIconStart).toBeGreaterThan(pressStart);
    expect(switchStart).toBeGreaterThan(pressIconStart);

    const pressBlock = code.slice(pressStart, pressIconStart);
    const pressIconBlock = code.slice(pressIconStart, switchStart);

    for (const [block, expectedScale] of [
      [pressBlock, "scale: 0.97;"],
      [pressIconBlock, "scale: 0.92;"],
    ] as const) {
      expect(block).toContain(expectedScale);
      expect(block).toContain("var(--duration-instant)");
      expect(block).toContain("var(--duration-spring-bouncy)");
      expect(block).toContain("var(--ease-spring-bouncy)");
      expect(block).toContain(':active:not(:disabled):not([aria-disabled="true"]):not([aria-busy="true"])');
      expect(block).toContain("@media (prefers-reduced-motion: no-preference)");
      expect(block).toContain("@media (prefers-reduced-motion: reduce)");
      expect(block).toContain("transition: none;");
    }
  });

  it("switch-thumb-motion trượt bằng translate theo snappy, giãn ngang 4px khi nhấn và giữ mép phải khi đang bật", () => {
    const start = code.indexOf("@utility switch-thumb-motion {");
    const end = code.indexOf("@utility tab-indicator-motion {");
    expect(start).toBeGreaterThanOrEqual(0);
    expect(end).toBeGreaterThan(start);
    const block = code.slice(start, end);

    expect(block).toContain("translate: 1.25rem 0;");
    expect(block).toContain("translate var(--duration-spring-snappy) var(--ease-spring-snappy)");
    expect(block).toContain("width: 1.5rem;");
    expect(block).toContain("translate: 1rem 0;");
    expect(block).toContain("@media (prefers-reduced-motion: no-preference)");
    expect(block).toContain("@media (prefers-reduced-motion: reduce)");
  });

  it("tab-indicator-motion chỉ chuyển tiếp transform, width và height theo snappy khi data-animated=true trong motion-safe", () => {
    const start = code.indexOf("@utility tab-indicator-motion {");
    expect(start).toBeGreaterThanOrEqual(0);
    const block = code.slice(start);

    expect(block).toContain('@media (prefers-reduced-motion: no-preference)');
    expect(block).toContain('&[data-animated="true"]');
    expect(block).toContain("transform var(--duration-spring-snappy) var(--ease-spring-snappy)");
    expect(block).toContain("width var(--duration-spring-snappy) var(--ease-spring-snappy)");
    expect(block).toContain("height var(--duration-spring-snappy) var(--ease-spring-snappy)");
  });

  it("tokens.css khai báo keyframe tooltip-in/out và check-draw theo đúng token thời lượng", () => {
    expect(tokensCss).toContain("--animate-tooltip-in: tooltip-in var(--duration-fast) var(--ease-out);");
    expect(tokensCss).toContain("--animate-tooltip-out: tooltip-out var(--duration-instant) var(--ease-in) forwards;");
    expect(tokensCss).toContain("--animate-check-draw: check-draw var(--duration-fast) var(--ease-out) both;");
    expect(tokensCss).toContain("@keyframes tooltip-in");
    expect(tokensCss).toContain("translate: var(--tooltip-x, 0) var(--tooltip-y, 2px);");
    expect(tokensCss).toContain("@keyframes check-draw");
    expect(tokensCss).toContain("stroke-dashoffset: 1;");
  });

  it("tăng cường tiến bộ <details> dùng chung nằm trong prefers-reduced-motion: no-preference và dùng token smooth/ease-in", () => {
    expect(code).toContain("@supports (interpolate-size: allow-keywords)");
    expect(code).toContain("details::details-content");
    expect(code).toContain("block-size var(--duration-spring-smooth) var(--ease-spring-smooth)");
    expect(code).toContain("block-size calc(var(--duration-spring-smooth) * 0.65) var(--ease-in)");
  });
});

describe("sticky-bar-shell (UNI-3228)", () => {
  it("khai báo container-type: scroll-state có tên, chỉ bật --shadow-md khi đang dính và tắt transition khi reduced-motion", () => {
    const start = code.indexOf("@utility sticky-bar-shell {");
    expect(start).toBeGreaterThanOrEqual(0);
    const block = code.slice(start);

    expect(block).toContain("container-type: scroll-state;");
    expect(block).toContain("container-name: sticky-bar;");
    expect(block).toContain("@container sticky-bar scroll-state(stuck: top)");
    expect(block).toContain('&[data-stuck="true"] > [data-slot="sticky-bar-inner"]');
    expect(block).toContain("box-shadow: var(--shadow-md);");
    expect(block).toContain("@media (prefers-reduced-motion: reduce)");
    expect(block).toContain("transition: none;");
  });
});
