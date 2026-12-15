import { expect, it, vi } from "vitest";
import { render, screen, within, fireEvent } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { createApiClient } from "@thi360/api-client";
import { Board } from "./board";
import { createTranslator, type AbstractIntlMessages } from "next-intl";
import enMessages from "@/messages/en.json";
import viMessages from "@/messages/vi.json";
import { columns, reportLabels, type Summary } from "./model";
import { MetricTable, ReportRows } from "./metric-table";

async function selectFilter(label:string,option:string){
  const user=userEvent.setup();
  await user.click(screen.getByRole("combobox",{name:label}));
  await user.click(await screen.findByRole("option",{name:option}));
}

const session = vi.hoisted(() => ({
  permissions: ["REPORT.VIEW", "REPORT.EXPORT", "SUPPORT.VIEW"],
}));
vi.mock("@/features/session/session-provider", () => ({
  useSession: () => ({
    status: "ready",
    session: { ...session, id: "owner", realm: "MASTER" },
  }),
}));
vi.mock("next-intl", async (importActual) => {
  const actual = await importActual<typeof import("next-intl")>();
  const messages: import("next-intl").AbstractIntlMessages = (await import("@/messages/en.json")).default;
  return { ...actual, useLocale: () => "en",
    useTranslations: (namespace: string) => actual.createTranslator({ locale: "en", messages, namespace }) };
});
vi.mock("next/navigation", () => ({
  useSearchParams: () => new URLSearchParams(location.search),
}));
vi.mock("@/lib/api/client", () => ({ createBrowserApiClient: () => client }));
const dictionary = [
  {
    key: "received",
    group: "SUPPORT" as const,
    family: "SUPPORT",
    unit: "ticket",
  },
];
const summary: Summary & { snapshotId: string } = {
  snapshotId: "original",
  filter: { group: "SUPPORT", fromDate: "2026-11-01", toDate: "2026-11-01" },
  asOf: "2026-11-02T00:00:00Z",
  dictionary,
  totals: { received: { availability: "DATA", value: 19 } },
};
let client: ReturnType<typeof createApiClient>;
function board(mode: string, responses: Record<string, () => Response>, retained = summary, draftGroup?:string, path?:string) {
  const calls: Request[] = [];
  client = createApiClient("https://test.invalid", {
    fetch: async (req) => {
      calls.push(req.clone());
      const pathname = new URL(req.url).pathname;
      const path = pathname.includes("/reports/") ? pathname.split("/reports/")[1]! : pathname;
      if (path === "dictionary") return Response.json(retained.dictionary);
      if (path === "snapshots/original") return Response.json(retained);
      if (!responses[path]) throw Error("unexpected " + path);
      return responses[path]!();
    },
  });
  window.history.replaceState(
    null,
    "",
    path ?? "/reports?snapshot=original&mode=" + mode + (draftGroup ? "&group="+encodeURIComponent(draftGroup) : ""),
  );
  render(
    <QueryClientProvider client={new QueryClient()}>
      <Board />
    </QueryClientProvider>,
  );
  return calls;
}
it("withholds the retained aggregate, count and export when ticket membership fails revalidation", async () => {
  board("received", {
    "snapshots/original/tickets": () =>
      Response.json({ total: 19 }, { status: 403 }),
  });
  expect(await screen.findByRole("alert")).toHaveTextContent("current access");
  expect(screen.queryByRole("table")).toBeNull();
  expect(screen.queryByText("19")).toBeNull();
  expect(screen.queryByText("Export CSV")).toBeNull();
});
it("keeps the original job intent during draft edits and clears the page on READY revocation", async () => {
  const expires = new Date(Date.now() + 86_400_000);
  expires.setUTCHours(19, 40, 0, 0);
  const calls = board("received", {
    "snapshots/original/tickets": () =>
      Response.json({
        snapshotId: "original",
        items: [{ metric: "RECEIVED", businessDate: "2026-11-01" }],
        total: 1,
      }),
    exports: () =>
      Response.json({ jobId: "mine", state: "READY", expiresAt: expires.toISOString() }, { status: 202 }),
    "exports/mine": () => Response.json({}, { status: 403 }),
  });
  await screen.findByRole("table");
  expect(screen.getByLabelText("From date")).toHaveValue("01/11/2026");
  expect(screen.getByLabelText("Through date")).toHaveValue("01/11/2026");
  expect(within(screen.getByRole("navigation",{name:"Report group"})).getByRole("link",{current:"page"})).toHaveTextContent("Support");
  expect(screen.getByRole("combobox",{name:"Report detail"})).toHaveTextContent("Received tickets");
  fireEvent.change(screen.getByLabelText("From date"), {
    target: { value: "15/10/2026" },
  });
  await selectFilter("Report detail","Resolved tickets");
  fireEvent.click(screen.getByRole("button", { name: "Export CSV" }));
  const modal = await screen.findByRole("dialog");
  const progress = within(modal).getByRole("status");
  expect(progress).toBeEmptyDOMElement();
  expect(modal).toHaveTextContent("01/11/2026");
  expect(modal).not.toHaveTextContent("15/10/2026");
  expect(modal).toHaveTextContent("Detail rows · Received tickets");
  expect(modal).not.toHaveTextContent("Resolved tickets");
  expect(modal.querySelector("time")).toHaveAttribute("datetime", summary.asOf);
  expect(modal.querySelector("time")).toHaveTextContent(/02\/11\/2026 07:00:00.*Vietnam time/);
  fireEvent.click(within(modal).getByText("Create private file"));
  await within(modal).findByText("Download CSV");
  expect(within(modal).getByRole("status")).toBe(progress);
  expect(progress).toHaveTextContent("Ready");
  const expiry = Array.from(modal.querySelectorAll("time")).find(node => node.dateTime === expires.toISOString());
  expect(expiry).toHaveAttribute("datetime", expires.toISOString());
  expect(expiry).toHaveTextContent(/\d{2}\/\d{2}\/\d{4} 02:40:00.*Vietnam time/);
  const post = calls.find((r) => r.method === "POST")!;
  expect(await post.json()).toEqual({
    snapshotId: "original",
    detail: "TICKET_DETAILS",
  });
  expect(post.headers.get("Idempotency-Key")).toBeTruthy();
  fireEvent.click(within(modal).getByText("Check status"));
  await screen.findByRole("alert");
  expect(screen.queryByRole("table")).toBeNull();
  expect(screen.queryByRole("dialog")).toBeNull();
  expect(calls.some((r) => r.url.includes("download"))).toBe(false);
});
it("previews the applied commerce dimensions after the draft platform and voucher change", async () => {
  const prevPerms = session.permissions;
  session.permissions = ["REPORT.VIEW", "REPORT.EXPORT", "SUPPORT.VIEW", "EXAM.VIEW", "PROMOTION.VIEW"];
  try {
    const voucher = "a".repeat(8) + "-1111-4111-8111-" + "0".repeat(12);
    const draft = voucher.replace("aaaa", "bbbb");
    const productId = "c".repeat(8) + "-1111-4111-8111-" + "0".repeat(12);
    board(
      "totals",
      {
        "/api/v1/admin/promotions": () =>
          Response.json({
            items: [
              { id: voucher, code: "SAVE50", name: "Save 50%" },
              { id: draft, code: "DRAFT10", name: "Draft 10%" },
            ],
          }),
        "/api/v1/admin/exams": () =>
          Response.json({
            items: [{ id: productId, code: "HSA-01", name: "HSA Exam" }],
          }),
        "/api/v1/catalog/options": () => Response.json([]),
        [`/api/v1/admin/exams/${productId}/versions`]: () => Response.json({ items: [] }),
      },
      {
        ...summary,
        dictionary: [{ key: "net", group: "COMMERCE", family: "MONEY", unit: "VND" }],
        filter: {
          ...summary.filter,
          group: "COMMERCE",
          platform: "WEB",
          voucherId: voucher,
          product: { type: "EXAM", id: productId },
          dimensions: { form: "FULL" },
        },
      },
    );
    const trigger = await screen.findByRole("button", { name: "Export CSV" });
    await selectFilter("Order platform", "App");
    const more = screen.getByRole("button", { name: "More filters" });
    expect(more).toHaveAttribute("aria-expanded", "false");
    fireEvent.click(more);
    await vi.waitFor(() =>
      expect(screen.getByRole("combobox", { name: "Voucher ID" })).toHaveTextContent("SAVE50 · Save 50%"),
    );
    await selectFilter("Voucher ID", "DRAFT10 · Draft 10%");
    fireEvent.click(trigger);
    const modal = await screen.findByRole("dialog");
    for (const value of ["Totals", "Website", "SAVE50 · Save 50%", "Exam", "HSA-01 · HSA Exam", "Full exam"])
      expect(within(modal).getByText(value, { exact: value !== "Totals" })).toBeVisible();
    expect(modal).not.toHaveTextContent("DRAFT10 · Draft 10%");
    expect(modal).not.toHaveTextContent(voucher);
    expect(modal).not.toHaveTextContent(draft);
    expect(modal).not.toHaveTextContent(productId);
    expect(within(modal).queryByText("Show filter value")).toBeNull();
    expect(within(modal).queryByText("App", { exact: true })).toBeNull();
  } finally {
    session.permissions = prevPerms;
  }
});
it("preserves a queued ticket job on the next protected page", async () => {
  let page = 0;
  const calls = board("received", {
    "snapshots/original/tickets": () =>
      Response.json({
        snapshotId: "original",
        total: 2,
        items: [
          {
            metric: "RECEIVED",
            businessDate: ++page === 1 ? "2026-11-01" : "2026-11-02",
          },
        ],
        nextCursor: page === 1 ? "opaque" : null,
      }),
    exports: () =>
      Response.json({ jobId: "my-job", state: "QUEUED" }, { status: 202 }),
  });
  fireEvent.click(await screen.findByRole("button", { name: "Export CSV" }));
  fireEvent.click(screen.getByRole("button", { name: "Create private file" }));
  await screen.findByText("Queued");
  fireEvent.keyDown(screen.getByRole("dialog"), { key: "Escape" });
  fireEvent.click(screen.getByRole("button", { name: "Next page" }));
  await screen.findByText("02/11/2026");
  fireEvent.click(screen.getByRole("button", { name: "Export CSV" }));
  expect(await screen.findByText("Queued")).toBeVisible();
  expect(
    screen.queryByRole("button", { name: "Create private file" }),
  ).toBeNull();
  expect(calls.filter((r) => r.method === "POST")).toHaveLength(1);
});
const language = (locale: "vi" | "en") =>
  reportLabels(createTranslator({ locale, messages: (locale === "vi" ? viMessages : enMessages) as AbstractIntlMessages, namespace: "reports" }));
const t = language("en");
it("links a group to the selected dates without carrying the previous snapshot or detail mode", async () => {
  board("received",{"snapshots/original/tickets":()=>Response.json({snapshotId:"original",items:[],total:0})},
    {...summary,dictionary:[...dictionary,{key:"net",group:"COMMERCE",family:"MONEY"}]});
  await screen.findByRole("button",{name:"Export CSV"});
  fireEvent.change(screen.getByLabelText("From date"),{target:{value:"15/10/2026"}});
  const link=screen.getByRole("link",{name:"Sales and grants"});
  expect(Object.fromEntries(new URL(link.getAttribute("href")!,location.origin).searchParams))
    .toEqual({group:"COMMERCE",from:"2026-10-15",to:"2026-11-01"});
});
it("loads the chosen group on tab navigation without a form submission", async () => {
  const calls=board("totals",{snapshots:()=>Response.json({snapshotId:"support-new"})},summary,undefined,
    "/reports?group=SUPPORT&from=2026-10-15&to=2026-11-01");
  await vi.waitFor(()=>expect(location.search).toContain("snapshot=support-new"));
  const posts=calls.filter(req=>req.method==="POST");
  expect(posts).toHaveLength(1);
  expect(await posts[0]!.json()).toMatchObject({filter:{group:"SUPPORT",fromDate:"2026-10-15",toDate:"2026-11-01"}});
  expect(calls.some(req=>req.url.includes("/original"))).toBe(false);
});
it("opens the first report tab with its defaults when /reports is entered without a choice", async () => {
  board("totals",{},summary,undefined,"/reports");
  await vi.waitFor(()=>expect(location.search).toBe("?group=SUPPORT"));
});
it("preserves in-progress filter edits and heading stability when automatic tab open resolves", async () => {
  let resolveTab!: (r: Response) => void;
  const tabResponse = new Promise<Response>((resolve) => { resolveTab = resolve; });
  client = createApiClient("https://test.invalid", {
    fetch: async (req) => {
      const path = new URL(req.url).pathname.split("/reports/")[1]!;
      if (path === "dictionary") return Response.json(summary.dictionary);
      if (path === "snapshots") return tabResponse;
      if (path === "snapshots/support-new") return Response.json({ ...summary, snapshotId: "support-new" });
      throw Error("unexpected " + path);
    },
  });
  window.history.replaceState(null, "", "/reports?group=SUPPORT&from=2026-10-15&to=2026-11-01");
  const qc = new QueryClient();
  const { rerender } = render(
    <QueryClientProvider client={qc}>
      <Board />
    </QueryClientProvider>,
  );
  const heading = await screen.findByRole("heading", { level: 1 });
  fireEvent.change(screen.getByLabelText("From date"), { target: { value: "2026-09-01" } });
  await selectFilter("Report detail", "Resolved tickets");
  resolveTab(Response.json({ snapshotId: "support-new" }));
  await vi.waitFor(() => expect(location.search).toContain("snapshot=support-new"));
  rerender(
    <QueryClientProvider client={qc}>
      <Board />
    </QueryClientProvider>,
  );
  expect(screen.getByRole("heading", { level: 1 })).toBe(heading);
  expect(screen.getByLabelText("From date")).toHaveValue("2026-09-01");
  expect(screen.getByRole("combobox", { name: "Report detail" })).toHaveTextContent("Resolved tickets");
});
it("leaves the report tabs available when the selected scope is forbidden", async () => {
  board("totals",{snapshots:()=>Response.json({code:"FORBIDDEN"},{status:403})},summary,undefined,"/reports?group=SUPPORT");
  expect(await screen.findByRole("alert")).toHaveTextContent("current access");
  expect(screen.getByRole("navigation",{name:"Report group"})).toBeVisible();
  expect(screen.queryByRole("table")).toBeNull();
});
it("keeps each cash amount attached to its own label in the narrow reconciliation list", () => {
  const bounds=vi.spyOn(HTMLElement.prototype,"getBoundingClientRect").mockReturnValue(new DOMRect(0,0,320,300));
  try {
    render(<ReportRows t={t} locale="en" saved={{kind:"cash",group:"COMMERCE",summary,
      rows:[{paymentAmountVnd:1000},{refundAmountVnd:250}],next:undefined}}/>);
    const list=screen.getByRole("list",{name:t("cash")});
    const [payment,refund]=within(list).getAllByRole("listitem");
    expect(payment).toHaveTextContent("1,000");expect(payment).not.toHaveTextContent("250");
    expect(refund).toHaveTextContent("250");expect(refund).not.toHaveTextContent("1,000");
    for(const row of [payment!,refund!])for(const field of ["paymentAmountVnd","refundAmountVnd","reversalAmountVnd"])
      expect(within(row).getByText(t(field))).toBeVisible();
  } finally {bounds.mockRestore();}
});
it.each([
  [1, 120000],
  [0, 120000],
  [0, -120000],
  [1, 70000],
  [1, 120000],
])("keeps issued counts %i independent of net %i", (count, net) => {
  render(
    <MetricTable
      t={t}
      locale="vi"
      summary={{
        dictionary: [
          { key: "people", family: "PURCHASE" },
          { key: "paidOrders", family: "PURCHASE" },
          { key: "net", family: "MONEY", unit: "VND" },
        ],
        totals: {
          people: { availability: "DATA", value: count },
          paidOrders: { availability: "DATA", value: count },
          net: { availability: "DATA", value: net },
        },
      }}
    />,
  );
  expect(
    within(screen.getByRole("rowgroup", { name: "Money" })).getByText(
      new RegExp(net.toLocaleString("vi").replaceAll(".", "\\.")),
    ),
  ).toBeVisible();
  expect(
    within(
      screen.getByRole("rowgroup", { name: "Buyers and orders" }),
    ).getAllByText(String(count)),
  ).toHaveLength(2);
});
it.each([
  ["vi", "Người dùng AI", "Đơn vị hạn mức đã dùng", "Chưa có dữ liệu từ AI"],
  ["en", "AI users", "Quota units used", "No data from the AI source"],
] as const)("distinguishes an unavailable AI source from confirmed zero in %s", (locale, users, units, missing) => {
  render(<MetricTable locale={locale} t={language(locale)} summary={{
    dictionary: [{key:"aiUsers",group:"AI",family:"AI_TASK"},{key:"chargedUnits",group:"AI",family:"AI_TASK"}],
    totals:{aiUsers:{availability:"SOURCE_UNAVAILABLE",reason:"AI_USAGE_NOT_MEASURED"},
      chargedUnits:{availability:"CONFIRMED_ZERO",value:0}},
  }}/>);
  const absent=screen.getByRole("row",{name:new RegExp(users)});
  expect(absent).toHaveTextContent(missing);
  expect(absent.querySelector("strong")).toBeNull();
  const zeroRow=screen.getByRole("row",{name:new RegExp(units)});
  expect(within(zeroRow).getByText("0")).toBeVisible();
  // UNI-3226: số 0 đứng một mình, không kèm nhãn "Đã xác nhận bằng 0".
  expect(zeroRow).not.toHaveTextContent(locale === "vi" ? "Đã xác nhận bằng 0" : "Confirmed zero");
});
it("keeps each saved source cut in the matching ticket preview", async () => {
  board("received", {"snapshots/original/tickets":()=>Response.json({snapshotId:"original",items:[],total:0})},
    {...summary,watermarks:{
      "TICKET_RECEIVED:1":{watermark:0,asOf:"2026-11-01T01:02:03Z"},
      "TICKET_RECEIVED:2":{}, "TICKET_RESOLVED:1":{watermark:947},
    }});
  const trigger=await screen.findByRole("button",{name:"Export CSV"});
  await selectFilter("Report detail","Resolved tickets");
  fireEvent.click(trigger);
  fireEvent.click(within(await screen.findByRole("dialog")).getByText("Source checkpoints"));
  const target=within(await screen.findByRole("dialog")).getByRole("region",{name:"Source checkpoints"});
  expect(within(target).getAllByRole("term").map(node=>node.textContent)).toEqual(["Ticket intake · 1","Ticket intake · 2"]);
  const [zero,absent]=within(target).getAllByRole("definition");
  expect(zero).toHaveTextContent("Version: 0");
  expect(zero!.querySelector("time")).toHaveAttribute("datetime","2026-11-01T01:02:03Z");
  expect(absent).toHaveTextContent("No checkpoint recorded");
  expect(absent!.querySelector("time")).toBeNull();
  expect(target).not.toHaveTextContent("947");
});

it("does not replace missing history or an unpublished rate with zero", () => {
  render(
    <MetricTable
      t={t}
      locale="en"
      summary={{
        dictionary: [
          { key: "knowledgeRate", family: "KNOWLEDGE" },
          { key: "issuedGrants", family: "GRANT" },
        ],
        totals: {
          knowledgeRate: {
            availability: "SOURCE_UNAVAILABLE",
            reason: "NO_PUBLISHED_RULE",
            observed: { questions: 3 },
          },
          issuedGrants: {
            availability: "SOURCE_UNAVAILABLE",
            reason: "NO_HISTORY",
          },
        },
      }}
    />,
  );
  expect(screen.getByText(/Questions: 3/)).toBeVisible();
  expect(screen.getByText("No history is available for this metric.")).toBeVisible();
  expect(screen.queryByText(/%|^0$/)).toBeNull();
});
it.each([
  ["paymentAmountVnd", 120000, 0],
  ["refundAmountVnd", 50000, 1],
  ["reversalAmountVnd", 50000, 2],
] as const)("shows %s only in its own column", (field, amount, index) => {
  render(
    <ReportRows
      t={t}
      locale="en"
      saved={{
        kind: "cash",
        group: "COMMERCE",
        summary,
        rows: [{ [field]: amount }],
        next: undefined,
      }}
    />,
  );
  const cells = within(screen.getAllByRole("row")[1]!).getAllByRole("cell");
  cells.forEach((cell, i) =>
    expect(cell).toHaveTextContent(
      i === index ? amount.toLocaleString("en") : "—",
    ),
  );
});

it.each(["en", "vi"] as const)("keeps storage fields and unrecognised codes out of the report in %s", locale => {
  const {container} = render(<MetricTable locale={locale} t={language(locale)} summary={{
    dictionary:[{key:"gross", family:"MONEY", dateField:"confirmedAt", formula:"primary+excess", distinctKey:"sourceTransition"}],
    totals:{gross:{availability:"SOURCE_UNAVAILABLE",reason:"FUTURE_SERVER_REASON"}},
  }}/>);
  const help = screen.getByText(language(locale)("help_gross"));
  expect(help).toBeVisible();
  expect(container.textContent).not.toMatch(/confirmedAt|primary\+excess|sourceTransition|FUTURE_SERVER_REASON/);
});

it("announces an empty family once and retains definitions without implying zero", () => {
  render(<MetricTable t={t} locale="en" summary={{
    dictionary:[{key:"net", family:"MONEY"},{key:"refund",family:"MONEY"}],
    totals:{net:{availability:"NO_MATCH"},refund:{availability:"NO_MATCH"}},
  }}/>);
  expect(screen.getAllByText(t("NO_MATCH"))).toHaveLength(1);
  expect(screen.getByText(t("help_refund"))).toBeVisible();
  expect(screen.queryByText("0")).toBeNull();
});

it("limits the AI report feature filter to EXPLANATION and STRENGTH_WEAKNESS without PRACTICE (UNI-3123 AC-4)", async () => {
  const user = userEvent.setup();
  board(
    "totals",
    {},
    {
      ...summary,
      dictionary: [{ key: "aiUsers", group: "AI", family: "AI_TASK" }],
      filter: { ...summary.filter, group: "AI" },
      totals: { aiUsers: { availability: "CONFIRMED_ZERO", value: 0 } },
    },
  );
  const trigger = await screen.findByRole("combobox", { name: "AI feature" });
  await user.click(trigger);
  const options = (await screen.findAllByRole("option")).map((el) => el.textContent);
  expect(options).toEqual(["All", "Answer explanations", "Strengths and weaknesses"]);
  expect(options).not.toContain("Practice");
});

it("omits reversed and netRefund from commerce totals export and net descriptions", () => {
  expect(columns("COMMERCE", "totals")).toEqual([
    "people",
    "paidOrders",
    "quantity",
    "primary",
    "excess",
    "gross",
    "voucherDiscount",
    "refund",
    "net",
  ]);
  expect(viMessages.reports).not.toHaveProperty("reversed");
  expect(viMessages.reports).not.toHaveProperty("netRefund");
  expect(viMessages.reports).not.toHaveProperty("help_reversed");
  expect(viMessages.reports).not.toHaveProperty("help_netRefund");
  expect(enMessages.reports).not.toHaveProperty("reversed");
  expect(enMessages.reports).not.toHaveProperty("netRefund");
  expect(enMessages.reports).not.toHaveProperty("help_reversed");
  expect(enMessages.reports).not.toHaveProperty("help_netRefund");
  expect(viMessages.reports.help_net).not.toMatch(/hoàn ròng/i);
  expect(enMessages.reports.help_net).not.toMatch(/net refunds/i);
});

it("renders metric names as plain text without row detail links across report groups", async () => {
  board("totals", {}, {
    ...summary,
    filter: { group: "COMMERCE", fromDate: "2026-11-01", toDate: "2026-11-01" },
    dictionary: [
      { key: "people", group: "COMMERCE", family: "PURCHASE", unit: "person" },
      { key: "paidOrders", group: "COMMERCE", family: "PURCHASE", unit: "order" },
      { key: "primary", group: "COMMERCE", family: "MONEY", unit: "VND" },
      { key: "started", group: "EXAM_LEARNING", family: "ATTEMPT", unit: "attempt" },
      { key: "tasks", group: "AI", family: "AI_TASK", unit: "task" },
      { key: "received", group: "SUPPORT", family: "SUPPORT", unit: "ticket" },
    ],
    totals: {
      people: { availability: "DATA", value: 3 },
      paidOrders: { availability: "DATA", value: 4 },
      primary: { availability: "DATA", value: 120000 },
      started: { availability: "DATA", value: 5 },
      tasks: { availability: "DATA", value: 6 },
      received: { availability: "DATA", value: 7 },
    },
  });
  const table = await screen.findByRole("table");
  expect(within(table).queryAllByRole("link")).toHaveLength(0);
  expect(table.querySelector("svg")).toBeNull();
  for (const key of ["people", "paidOrders", "primary", "started", "tasks", "received"]) {
    const header = within(table).getByRole("rowheader", { name: t(key) });
    expect(header).toBeVisible();
    expect(header.querySelector("a")).toBeNull();
  }
  const links = screen.queryAllByRole("link");
  expect(links.some((link) => link.getAttribute("href")?.includes("/reports/reconcile"))).toBe(false);
  expect(viMessages.reports).not.toHaveProperty("details");
  expect(viMessages.reports).not.toHaveProperty("back");
  expect(enMessages.reports).not.toHaveProperty("details");
  expect(enMessages.reports).not.toHaveProperty("back");
});

it.each([
  ["vi", "Giảm do mã giảm giá", "Tổng tiền giảm nhờ mã giảm giá trên các đơn trong kỳ.", /40\.000/],
  ["en", "Voucher discount", "Total discount from voucher codes on orders counted in the period.", /40,000/],
] as const)("renders voucherDiscount right after gross with currency formatting in %s", (locale, label, help, formatted) => {
  render(
    <MetricTable
      locale={locale}
      t={language(locale)}
      summary={{
        dictionary: [
          { key: "gross", group: "COMMERCE", family: "MONEY", unit: "VND" },
          { key: "voucherDiscount", group: "COMMERCE", family: "MONEY", unit: "VND" },
          { key: "refund", group: "COMMERCE", family: "MONEY", unit: "VND" },
          { key: "net", group: "COMMERCE", family: "MONEY", unit: "VND" },
        ],
        totals: {
          gross: { availability: "DATA", value: 150000 },
          voucherDiscount: { availability: "DATA", value: 40000 },
          refund: { availability: "DATA", value: 0 },
          net: { availability: "DATA", value: 150000 },
        },
      }}
    />,
  );
  const rows = within(screen.getByRole("rowgroup", { name: language(locale)("MONEY") })).getAllByRole("row");
  expect(rows[1]).toHaveTextContent(language(locale)("gross"));
  expect(rows[2]).toHaveTextContent(label);
  expect(rows[2]).toHaveTextContent(formatted);
  expect(rows[2]).toHaveTextContent(help);
  expect(rows[3]).toHaveTextContent(language(locale)("refund"));
});

it("shows empty-period copy instead of expired alert in cash source mode while preserving 410 expiry", async () => {
  const prevPerms = session.permissions;
  session.permissions = ["REPORT.VIEW", "REPORT.EXPORT", "ORDER.VIEW"];
  try {
    const emptyCashSummary: Summary & { snapshotId: string } = {
      snapshotId: "original",
      filter: { group: "COMMERCE", fromDate: "2026-11-01", toDate: "2026-11-01" },
      asOf: "2026-11-02T00:00:00Z",
      watermarks: { commerce: { watermark: 0 } },
      dictionary: [{ key: "net", group: "COMMERCE", family: "MONEY", unit: "VND" }],
      totals: { net: { availability: "NO_MATCH", reason: "NO_MATCHING_ROWS" } },
    };
    const { unmount } = render(
      <QueryClientProvider client={new QueryClient()}>
        <ReportRows
          t={language("vi")}
          locale="vi"
          saved={{ kind: "cash", group: "COMMERCE", summary: emptyCashSummary, rows: [], next: undefined }}
        />
      </QueryClientProvider>,
    );
    expect(screen.getByRole("status")).toHaveTextContent("Không có khoản tiền trong kỳ.");
    unmount();

    board(
      "cash",
      {
        "snapshots/original/cash-source-fields": () =>
          Response.json({ snapshotId: "original", sourceFields: [], total: 0, nextCursor: null }),
      },
      emptyCashSummary,
    );
    expect(await screen.findByText("No cash entries in this period.")).toBeVisible();
    expect(screen.queryByRole("alert")).toBeNull();
    // Unsynced commerce source cut (watermark 0, no asOf) must not show a fake timestamp.
    fireEvent.click(screen.getByText("Report filters"));
    fireEvent.click(screen.getByText("Source checkpoints"));
    const sourceRegion = screen.getByRole("region", { name: "Source checkpoints" });
    expect(sourceRegion).toHaveTextContent("Version: 0");
    expect(sourceRegion).toHaveTextContent("No checkpoint recorded");
    expect(sourceRegion.querySelector("time")).toBeNull();

    // Export dialog also shows the context-specific empty cash message.
    fireEvent.click(screen.getByRole("button", { name: "Export CSV" }));
    expect(within(await screen.findByRole("dialog")).getByText("No cash entries in this period.")).toBeVisible();
  } finally {
    session.permissions = prevPerms;
  }
});

it("still shows the expired alert when cash source mode returns 410", async () => {
  const prevPerms = session.permissions;
  session.permissions = ["REPORT.VIEW", "REPORT.EXPORT", "ORDER.VIEW"];
  try {
    const expiredCashSummary: Summary & { snapshotId: string } = {
      snapshotId: "original",
      filter: { group: "COMMERCE", fromDate: "2026-11-01", toDate: "2026-11-01" },
      asOf: "2026-11-02T00:00:00Z",
      watermarks: { commerce: { watermark: 3, asOf: "2026-11-01T12:00:00Z" } },
      dictionary: [{ key: "net", group: "COMMERCE", family: "MONEY", unit: "VND" }],
      totals: { net: { availability: "DATA", value: 120000 } },
    };
    board(
      "cash",
      {
        "snapshots/original/cash-source-fields": () =>
          Response.json({ code: "REPORT_SNAPSHOT_EXPIRED", nextAction: "REAPPLY" }, { status: 410 }),
      },
      expiredCashSummary,
    );
    expect(await screen.findByRole("alert")).toHaveTextContent("expired");
  } finally {
    session.permissions = prevPerms;
  }
});

it.each([
  ["vi", "Số lượng", "light"],
  ["vi", "Số lượng", "dark"],
  ["en", "Quantity", "light"],
  ["en", "Quantity", "dark"],
] as const)("renders quantity metric right after paidOrders in %s (%s theme)", (locale, label, theme) => {
  document.documentElement.classList.toggle("dark", theme === "dark");
  try {
    render(
      <MetricTable
        locale={locale}
        t={language(locale)}
        summary={{
          dictionary: [
            { key: "people", group: "COMMERCE", family: "PURCHASE", unit: "person" },
            { key: "paidOrders", group: "COMMERCE", family: "PURCHASE", unit: "order" },
            { key: "quantity", group: "COMMERCE", family: "PURCHASE", unit: "unit" },
            { key: "freeOrders", group: "COMMERCE", family: "PURCHASE", unit: "order" },
          ],
          totals: {
            people: { availability: "DATA", value: 2 },
            paidOrders: { availability: "DATA", value: 1 },
            quantity: { availability: "DATA", value: 4 },
            freeOrders: { availability: "DATA", value: 1 },
          },
        }}
      />,
    );
    const rows = within(screen.getByRole("rowgroup", { name: language(locale)("PURCHASE") })).getAllByRole("row");
    expect(rows[2]).toHaveTextContent(language(locale)("paidOrders"));
    expect(rows[3]).toHaveTextContent(label);
    expect(within(rows[3]!).getByText("4")).toBeVisible();
    expect(rows[3]).not.toHaveTextContent("₫");
    expect(rows[3]).not.toHaveTextContent("VND");
    expect(columns("COMMERCE", "totals")).toContain("quantity");
  } finally {
    document.documentElement.classList.remove("dark");
  }
});

it("quantityNote", () => {
  expect(viMessages.reports).toHaveProperty(
    "help_quantity",
    "Gồm cả đơn miễn phí; chưa trừ số lượng đã trả lại hoặc đã hoàn tiền.",
  );
  expect(enMessages.reports).toHaveProperty(
    "help_quantity",
    "Includes free orders; returned or refunded units are not subtracted.",
  );

  for (const [locale, expectedLabel, expectedNote] of [
    ["vi", "Số lượng", "Gồm cả đơn miễn phí; chưa trừ số lượng đã trả lại hoặc đã hoàn tiền."],
    ["en", "Quantity", "Includes free orders; returned or refunded units are not subtracted."],
  ] as const) {
    const { unmount } = render(
      <MetricTable
        locale={locale}
        t={language(locale)}
        summary={{
          dictionary: [{ key: "quantity", group: "COMMERCE", family: "PURCHASE", unit: "unit" }],
          totals: { quantity: { availability: "DATA", value: 4 } },
        }}
      />,
    );
    const header = document.getElementById("metric-quantity");
    expect(header).not.toBeNull();
    expect(header).toHaveTextContent(expectedLabel);
    const row = header!.closest("tr")!;
    expect(within(row).getByText(expectedNote)).toBeVisible();
    unmount();
  }
});
