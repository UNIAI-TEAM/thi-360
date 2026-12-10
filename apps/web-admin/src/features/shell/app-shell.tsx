"use client";

import { useTranslations } from "next-intl";
import { useEffect, useRef, type ReactNode } from "react";
import { usePathname } from "next/navigation";
import { useSupportNewTicketNotifier } from "@/features/support/notifications";
import { BreadcrumbLeafProvider } from "./breadcrumb-leaf";
import { ShellMainProvider } from "./shell-main";
import { Sidebar } from "./sidebar";
import { Topbar } from "./topbar";
import { useNavPreference } from "./nav-preferences";
import styles from "./shell.module.css";

export function AppShell({ children }: { children: ReactNode }) {
  const t = useTranslations("shell");
  const [width, setWidth] = useNavPreference("width", "rail");
  const expanded = width === "expanded";
  const main = useRef<HTMLElement>(null);
  const pathname = usePathname();
  const previous = useRef(pathname);
  useSupportNewTicketNotifier();
  useEffect(() => {
    if (pathname !== previous.current && !window.location.hash && main.current) main.current.scrollTop = 0;
    previous.current = pathname;
  }, [pathname]);

  useEffect(() => {
    const toggle = (event: KeyboardEvent) => {
      if (
        event.defaultPrevented ||
        event.repeat ||
        event.key !== "[" ||
        event.ctrlKey ||
        event.altKey ||
        event.metaKey ||
        !window.matchMedia("(min-width: 801px)").matches ||
        document.querySelector('[role="dialog"], dialog[open]') ||
        (event.target instanceof Element &&
          event.target.closest('input, select, textarea, [contenteditable]:not([contenteditable="false"])'))
      )
        return;
      event.preventDefault();
      setWidth(expanded ? "rail" : "expanded");
    };
    document.addEventListener("keydown", toggle);
    return () => document.removeEventListener("keydown", toggle);
  }, [expanded, setWidth]);

  return (
    <BreadcrumbLeafProvider>
      <div className={styles.shell} data-expanded={expanded}>
        <a
          href="#main"
          onClick={() => {
            const firstControl = main.current?.querySelector<HTMLElement>(
              "a[href], button, input:not([type=hidden]), select, textarea, [tabindex='0']",
            );
            if (!firstControl?.matches('[data-slot="detail-header"] > a:first-child')) return;
            // Keep native fragment scrolling/history; move focus only after the skip reached main.
            requestAnimationFrame(() => {
              if (document.activeElement === main.current && firstControl.isConnected) firstControl.focus();
            });
          }}
          className="sr-only focus:not-sr-only focus:absolute focus:z-50 focus:m-2 focus:rounded-sm focus:bg-surface focus:px-3 focus:py-2"
        >
          {t("skipToContent")}
        </a>
        <Topbar />
        <Sidebar expanded={expanded} onToggle={() => setWidth(expanded ? "rail" : "expanded")} />
        <div data-testid="content-column" className={styles.column}>
          <main ref={main} id="main" tabIndex={-1} className={styles.main}>
            <ShellMainProvider>{children}</ShellMainProvider>
          </main>
        </div>
      </div>
    </BreadcrumbLeafProvider>
  );
}
