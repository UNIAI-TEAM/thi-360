import type { ApiError, components, FieldError } from "@thi360/api-client";
import { matchesFilter } from "@thi360/ui";
import { createBrowserApiClient } from "@/lib/api/client";
import { ApiStatusError } from "@/lib/api/query-client";

export type SupportGroupStatus = "ACTIVE" | "INACTIVE";

export interface SupportGroup {
  id: string;
  nameVi: string;
  nameEn: string;
  status: SupportGroupStatus;
  intake: boolean;
  activeMemberCount: number;
  version: number;
  canManageMembers: boolean;
}

export interface SupportGroupMember {
  userId: string;
  displayName: string;
  username: string;
  emailMasked: string;
  active: boolean;
}

export interface SupportGroupMemberCandidate {
  userId: string;
  displayName: string;
  username: string;
  emailMasked: string;
}

export interface CreateSupportGroupInput {
  nameVi: string;
  nameEn: string;
}

export interface UpdateSupportGroupInput {
  nameVi: string;
  nameEn: string;
  version: number;
}

export interface SupportGroupStateActionInput {
  version: number;
  reason?: string;
}

export interface MemberScopeChangeResult {
  changed: boolean;
}

export const SUPPORT_GROUP_NAME_MAX_LENGTH = 80;

export const SUPPORT_GROUPS_QUERY_KEYS = {
  all: ["support-groups"] as const,
  list: () => ["support-groups", "list"] as const,
  detail: (id: string) => ["support-groups", "detail", id] as const,
  members: (id: string) => ["support-groups", "members", id] as const,
  candidatesRoot: (id: string) => ["support-groups", "candidates", id] as const,
  candidates: (id: string, query: string) => ["support-groups", "candidates", id, query] as const,
};

export class SupportGroupsApiError extends ApiStatusError {
  readonly code?: string;
  readonly fieldErrors: readonly FieldError[];
  readonly httpStatus: number;

  constructor(status: number, message = "", code?: string, fieldErrors: readonly FieldError[] = []) {
    super(status, message);
    this.name = "SupportGroupsApiError";
    this.httpStatus = status;
    this.code = code;
    this.fieldErrors = fieldErrors;
  }
}

export function toSupportGroupsApiError(status: number, error: unknown): SupportGroupsApiError {
  if (typeof error === "object" && error !== null) {
    const body = error as Partial<ApiError>;
    const code = typeof body.code === "string" ? body.code : undefined;
    const message = typeof body.message === "string" ? body.message : "";
    const fieldErrors = Array.isArray(body.fieldErrors) ? body.fieldErrors : [];
    return new SupportGroupsApiError(status, message, code, fieldErrors);
  }
  return new SupportGroupsApiError(status);
}

type RawSupportGroupView = components["schemas"]["SupportGroupView"];
type RawSupportGroupMemberView = components["schemas"]["SupportGroupMemberView"];
type RawMemberCandidate = components["schemas"]["MemberCandidate"];

function mapGroup(raw: RawSupportGroupView): SupportGroup {
  return {
    id: raw.id ?? "",
    nameVi: raw.nameVi ?? "",
    nameEn: raw.nameEn ?? "",
    status: raw.status === "INACTIVE" ? "INACTIVE" : "ACTIVE",
    intake: raw.intake === true,
    activeMemberCount: raw.activeMemberCount ?? 0,
    version: raw.version ?? 0,
    canManageMembers: raw.canManageMembers === true,
  };
}

function mapMember(raw: RawSupportGroupMemberView): SupportGroupMember {
  return {
    userId: raw.userId ?? "",
    displayName: raw.displayName ?? raw.username ?? "",
    username: raw.username ?? "",
    emailMasked: raw.emailMasked ?? "",
    active: raw.active !== false,
  };
}

function mapCandidate(raw: RawMemberCandidate): SupportGroupMemberCandidate {
  return {
    userId: raw.userId ?? "",
    displayName: raw.displayName ?? raw.username ?? "",
    username: raw.username ?? "",
    emailMasked: raw.emailMasked ?? "",
  };
}

export function primaryGroupName(
  group: Pick<SupportGroup, "nameVi" | "nameEn">,
  locale: string,
): string {
  return locale.toLowerCase().startsWith("en") ? group.nameEn : group.nameVi;
}

export function secondaryGroupName(
  group: Pick<SupportGroup, "nameVi" | "nameEn">,
  locale: string,
): string {
  return locale.toLowerCase().startsWith("en") ? group.nameVi : group.nameEn;
}

export function matchesGroupSearch(
  group: Pick<SupportGroup, "nameVi" | "nameEn">,
  rawQuery: string,
): boolean {
  const query = rawQuery.trim();
  if (!query) return true;
  return matchesFilter(group.nameVi, query) || matchesFilter(group.nameEn, query);
}

export function formatPersonLabel(person: { displayName: string; username: string }): string {
  const name = person.displayName.trim();
  const username = person.username.trim();
  if (name && username && name !== username) return `${name} (${username})`;
  return name || username;
}

export async function listSupportGroups(): Promise<SupportGroup[]> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.GET("/api/v1/admin/support/groups");
  if (!response.ok || !data) throw toSupportGroupsApiError(response.status, error);
  return data.map(mapGroup);
}

export async function getSupportGroup(id: string): Promise<SupportGroup> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.GET("/api/v1/admin/support/groups/{id}", {
    params: { path: { id } },
  });
  if (!response.ok || !data) throw toSupportGroupsApiError(response.status, error);
  return mapGroup(data);
}

export async function createSupportGroup(body: CreateSupportGroupInput): Promise<SupportGroup> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.POST("/api/v1/admin/support/groups", {
    body,
  });
  if (!response.ok || !data) throw toSupportGroupsApiError(response.status, error);
  return mapGroup(data);
}

export async function updateSupportGroup(
  id: string,
  body: UpdateSupportGroupInput,
): Promise<SupportGroup> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.PUT("/api/v1/admin/support/groups/{id}", {
    params: { path: { id } },
    body,
  });
  if (!response.ok || !data) throw toSupportGroupsApiError(response.status, error);
  return mapGroup(data);
}

function buildStateActionBody(
  input: SupportGroupStateActionInput,
): components["schemas"]["SupportGroupVersionRequest"] {
  const reason = input.reason?.trim();
  return reason ? { version: input.version, reason } : { version: input.version };
}

export async function suspendSupportGroup(
  id: string,
  input: SupportGroupStateActionInput,
): Promise<SupportGroup> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.POST("/api/v1/admin/support/groups/{id}/suspend", {
    params: { path: { id } },
    body: buildStateActionBody(input),
  });
  if (!response.ok || !data) throw toSupportGroupsApiError(response.status, error);
  return mapGroup(data);
}

export async function reopenSupportGroup(
  id: string,
  input: SupportGroupStateActionInput,
): Promise<SupportGroup> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.POST("/api/v1/admin/support/groups/{id}/reopen", {
    params: { path: { id } },
    body: buildStateActionBody(input),
  });
  if (!response.ok || !data) throw toSupportGroupsApiError(response.status, error);
  return mapGroup(data);
}

export async function makeIntakeSupportGroup(
  id: string,
  input: SupportGroupStateActionInput,
): Promise<SupportGroup> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.POST(
    "/api/v1/admin/support/groups/{id}/make-intake",
    {
      params: { path: { id } },
      body: buildStateActionBody(input),
    },
  );
  if (!response.ok || !data) throw toSupportGroupsApiError(response.status, error);
  return mapGroup(data);
}

export async function listSupportGroupMembers(id: string): Promise<SupportGroupMember[]> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.GET("/api/v1/admin/support/groups/{id}/members", {
    params: { path: { id } },
  });
  if (!response.ok || !data) throw toSupportGroupsApiError(response.status, error);
  return data.map(mapMember);
}

export async function searchSupportGroupMemberCandidates(
  id: string,
  query: string,
  signal?: AbortSignal,
): Promise<SupportGroupMemberCandidate[]> {
  const client = createBrowserApiClient();
  const trimmed = query.trim();
  const { data, error, response } = await client.GET(
    "/api/v1/admin/support/groups/{id}/member-candidates",
    {
      params: { path: { id }, query: trimmed ? { q: trimmed } : undefined },
      signal,
    },
  );
  if (!response.ok || !data) throw toSupportGroupsApiError(response.status, error);
  return data.map(mapCandidate);
}

export async function addSupportGroupMember(
  groupId: string,
  userId: string,
  reason: string,
): Promise<MemberScopeChangeResult> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.POST("/api/v1/admin/users/{userId}/ops-scope/grants", {
    params: { path: { userId } },
    body: { kind: "QUEUE", groupId, reason },
  });
  if (!response.ok || !data) throw toSupportGroupsApiError(response.status, error);
  return { changed: data.changed !== false };
}

export async function removeSupportGroupMember(
  groupId: string,
  userId: string,
  reason: string,
): Promise<MemberScopeChangeResult> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.POST(
    "/api/v1/admin/users/{userId}/ops-scope/revocations",
    {
      params: { path: { userId } },
      body: { kind: "QUEUE", groupId, reason },
    },
  );
  if (!response.ok || !data) throw toSupportGroupsApiError(response.status, error);
  return { changed: data.changed !== false };
}

export interface SupportGroupsApiDeps {
  listSupportGroups: typeof listSupportGroups;
  getSupportGroup: typeof getSupportGroup;
  createSupportGroup: typeof createSupportGroup;
  updateSupportGroup: typeof updateSupportGroup;
  suspendSupportGroup: typeof suspendSupportGroup;
  reopenSupportGroup: typeof reopenSupportGroup;
  makeIntakeSupportGroup: typeof makeIntakeSupportGroup;
  listSupportGroupMembers: typeof listSupportGroupMembers;
  searchSupportGroupMemberCandidates: typeof searchSupportGroupMemberCandidates;
  addSupportGroupMember: typeof addSupportGroupMember;
  removeSupportGroupMember: typeof removeSupportGroupMember;
}

export const defaultSupportGroupsApiDeps: SupportGroupsApiDeps = {
  listSupportGroups,
  getSupportGroup,
  createSupportGroup,
  updateSupportGroup,
  suspendSupportGroup,
  reopenSupportGroup,
  makeIntakeSupportGroup,
  listSupportGroupMembers,
  searchSupportGroupMemberCandidates,
  addSupportGroupMember,
  removeSupportGroupMember,
};
