import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it } from "vitest";
import en from "@/messages/en.json";
import vi from "@/messages/vi.json";
import { renderWithProviders } from "@/test/render";
import { FaqSection, HeroSection, StepsSection, WhySection } from "./landing-sections";
import styles from "./landing-sections.module.css";

describe("landing sections", () => {
  it("khối quy trình dùng chung lớp nền của Lợi ích và nút chính của hero", () => {
    renderWithProviders(<><WhySection /><StepsSection /><HeroSection /></>);
    const steps = screen.getByRole("region", { name: vi.landing.steps.title });
    expect(steps).toHaveClass(styles.surface!);
    expect(within(steps).getByRole("link", { name: vi.landing.steps.cta }).className)
      .toBe(screen.getByRole("link", { name: vi.landing.hero.cta }).className);
  });

  it("offers the catalog first and preserves even a punctuated system kind as one filter", async () => {
    const user = userEvent.setup();
    renderWithProviders(<HeroSection examKinds={["B+C / 1", "VSAT"]} />);
    const catalog = screen.getByRole("link", { name: "Khám phá bài thi" });
    const kinds = within(screen.getByRole("list", { name: "Các kỳ thi" }));
    const first = kinds.getByRole("link", { name: "B+C / 1" });
    const url = new URL((first as HTMLAnchorElement).href);
    expect([url.pathname, url.searchParams.get("kind"), url.hash]).toEqual(["/exams", "B+C / 1", ""]);
    expect(kinds.getAllByRole("link")).toHaveLength(2);
    await user.tab();
    expect(catalog).toHaveFocus();
    await user.tab();
    expect(first).toHaveFocus();
  });

  it("opens another FAQ independently and can close an initially open answer", async () => {
    const user = userEvent.setup();
    renderWithProviders(<FaqSection />);
    const section = within(screen.getByRole("region", { name: vi.landing.faq.title }));
    const first = section.getByText(vi.landing.faq.items.formats.question).closest("summary")!;
    const third = section.getByText(vi.landing.faq.items.otherAccount.question).closest("summary")!;
    await user.click(third);
    expect(first.parentElement).toHaveAttribute("open");
    expect(third.parentElement).toHaveAttribute("open");
    await user.click(first);
    expect(first.parentElement).not.toHaveAttribute("open");
    expect(third.parentElement).toHaveAttribute("open");
  });

  it.each([
    ["vi", vi, "Đề thi thử HSA", "Lịch sử luyện thi", "BIÊN NHẬN MẪU"],
    ["en", en, "HSA practice exam", "Practice history", "SAMPLE RECEIPT"],
  ] as const)("prints the illustrations in %s without adding questions or products to screen-reader navigation", (locale, messages, exam, history, receipt) => {
    renderWithProviders(<><HeroSection /><WhySection /><StepsSection /></>, { locale, messages });
    for (const text of [exam, history, receipt]) {
      const drawing = screen.getByText(text).closest("svg");
      expect(drawing).toHaveAttribute("aria-hidden", "true");
      expect(drawing?.querySelector("a, button, [tabindex]")).toBeNull();
    }
    const why = within(screen.getByRole("region", { name: messages.landing.why.title }));
    expect(why.getAllByRole("heading", { level: 3 }).map((heading) => heading.textContent)).toEqual(
      (["structure", "choose", "results"] as const).map((key) => messages.landing.why.items[key].title),
    );
    for (const key of ["structure", "choose", "results"] as const) {
      expect(why.getByText(messages.landing.why.items[key].description)).toBeInTheDocument();
    }
    const journey = within(screen.getByRole("region", { name: messages.landing.steps.title }));
    expect(journey.getAllByRole("heading", { level: 3 }).map((heading) => heading.textContent)).toEqual(
      (["choose", "pay", "start", "result"] as const).map((key) => messages.landing.steps.items[key].title),
    );
    expect(journey.getByRole("link", { name: messages.landing.steps.cta })).toHaveAttribute("href", "/exams");
  });
});
