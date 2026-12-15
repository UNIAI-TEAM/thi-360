import { UiStringsProvider } from "@thi360/ui";
import { APP_TIME_ZONE, INTL_FORMATS, normalizeUiLocale, resolveIntlLocale } from "@thi360/web-kit/preferences";
import { createDenialStore, type DenialStore } from "@thi360/web-kit/realtime";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { render } from "@testing-library/react";
import { NextIntlClientProvider } from "next-intl";
import type { AbstractIntlMessages } from "next-intl";
import type { ReactElement, ReactNode } from "react";
import { studentPrincipalGuard } from "@/lib/api/client";
import { DenialStoreProvider } from "@/lib/realtime/gated-query";
import vi from "@/messages/vi.json";

export function renderWithProviders(
  ui: ReactElement,
  {
    client = new QueryClient({ defaultOptions: { queries: { retry: false } } }),
    denialStore = createDenialStore({ epoch: () => studentPrincipalGuard.epoch() }),
    locale = "vi",
    messages = vi,
  }: {
    client?: QueryClient;
    denialStore?: DenialStore;
    locale?: string;
    messages?: AbstractIntlMessages;
  } = {},
) {
  const uiLocale = normalizeUiLocale(locale);
  function Wrapper({ children }: { children: ReactNode }) {
    return (
      <NextIntlClientProvider
        locale={resolveIntlLocale(uiLocale)}
        messages={messages}
        timeZone={APP_TIME_ZONE}
        formats={INTL_FORMATS}
      >
        <UiStringsProvider locale={uiLocale}>
          <QueryClientProvider client={client}>
            <DenialStoreProvider store={denialStore}>{children}</DenialStoreProvider>
          </QueryClientProvider>
        </UiStringsProvider>
      </NextIntlClientProvider>
    );
  }
  return { ...render(ui, { wrapper: Wrapper }), client, denialStore };
}
