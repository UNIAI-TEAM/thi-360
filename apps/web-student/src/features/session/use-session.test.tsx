import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { render, screen } from "@testing-library/react";
import { renderToString } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import { SESSION_QUERY_KEY, type StudentSession } from "./api";
import { useStudentSession } from "./use-session";

const STUDENT: StudentSession = {
  id: "u-stu",
  username: "student01",
  fullName: "Student One",
  realm: "APP",
  access: "EXAM",
  permissions: [],
  homeUrl: "http://localhost:3000/home",
};

function Probe({ loadCurrentSession }: { loadCurrentSession: () => Promise<StudentSession> }) {
  const session = useStudentSession(loadCurrentSession);
  if (session.isLoading) return <div data-testid="state">loading</div>;
  if (session.data) return <div data-testid="state">{session.data.username}</div>;
  return <div data-testid="state">empty</div>;
}

describe("useStudentSession", () => {
  it("stays in loading state during SSR/hydration snapshot even when SESSION_QUERY_KEY is already cached", () => {
    const client = new QueryClient();
    client.setQueryData(SESSION_QUERY_KEY, STUDENT);
    const loadCurrentSession = vi.fn().mockResolvedValue(STUDENT);

    const html = renderToString(
      <QueryClientProvider client={client}>
        <Probe loadCurrentSession={loadCurrentSession} />
      </QueryClientProvider>,
    );

    expect(html).toContain(">loading<");
    expect(html).not.toContain("student01");
  });

  it("returns cached session immediately on client mount after hydration", () => {
    const client = new QueryClient();
    client.setQueryData(SESSION_QUERY_KEY, STUDENT);
    const loadCurrentSession = vi.fn().mockResolvedValue(STUDENT);

    render(
      <QueryClientProvider client={client}>
        <Probe loadCurrentSession={loadCurrentSession} />
      </QueryClientProvider>,
    );

    expect(screen.getByTestId("state")).toHaveTextContent("student01");
  });
});
