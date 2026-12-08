import { execFileSync } from "node:child_process";
import { randomUUID } from "node:crypto";
import { expect, type APIRequestContext } from "@playwright/test";

import { ADMIN_URL } from "./editor-qa";

/** Refund specs seed their source document straight into Postgres, so they run only on the disposable MONEY stack
 * (see tests/operations/README.md). The ordinary dev stack skips them; seedRefundDocument still enforces the guard. */
export const moneyE2eStack = Boolean(process.env.MONEY_E2E_POSTGRES_CONTAINER && process.env.MONEY_E2E_POSTGRES_DATABASE
  && process.env.MONEY_E2E_POSTGRES_USER && process.env.COMPOSE_PROJECT_NAME?.startsWith("money-e2e-"));
export const moneyE2eSkipReason = "Needs the disposable MONEY E2E stack: COMPOSE_PROJECT_NAME=money-e2e-* and "
  + "MONEY_E2E_POSTGRES_CONTAINER/_DATABASE/_USER (tests/operations/README.md)";

/** Seed a synthetic verified source document in the explicitly selected disposable E2E database.
 * Decision creation, source matching, ticket authorization and settlement still go through the API. */
export function seedRefundDocument(orderCode: string, paymentId: string, ceilingVnd: number, canonicalCase = randomUUID()) {
  const container = process.env.MONEY_E2E_POSTGRES_CONTAINER;
  const db = process.env.MONEY_E2E_POSTGRES_DATABASE;
  const user = process.env.MONEY_E2E_POSTGRES_USER;
  if (!container || !db || !user || !/^[a-zA-Z0-9_-]+$/.test(container) || !/^[a-zA-Z0-9_]+$/.test(db)
      || !/^[a-zA-Z0-9_]+$/.test(user) || !Number.isSafeInteger(ceilingVnd) || ceilingVnd <= 0) {
    throw new Error("A private MONEY E2E Postgres container, database and user are required");
  }
  const owner = execFileSync("docker", ["inspect", "--format", '{{index .Config.Labels "com.docker.compose.project"}}/{{index .Config.Labels "com.docker.compose.service"}}', container],
    { encoding: "utf8" }).trim();
  const project = process.env.COMPOSE_PROJECT_NAME;
  if (!project || !/^money-e2e-[a-z0-9-]+$/.test(project) || owner !== project + "/postgres") throw new Error("Expected a disposable MONEY E2E Compose project");
  const documentId = randomUUID();
  const result = execFileSync("docker", ["exec", "-i", container, "psql", "-XAtq", "-v", "ON_ERROR_STOP=1",
    "-U", user, "-d", db, "-v", `doc=${documentId}`, "-v", `source=${canonicalCase}`, "-v", `payment=${paymentId}`,
    "-v", `code=${orderCode}`, "-v", `amount=${ceilingVnd}`], {
    encoding: "utf8",
    input: `INSERT INTO commerce.refund_source_finding(document_id,canonical_case_id,payment_id,original_txn_ref,ceiling_vnd,verified_at)
      SELECT :'doc'::uuid, :'source'::uuid, p.id, p.txn_ref, :'amount'::bigint, now()
      FROM commerce.payment p JOIN commerce.purchase_order o ON o.id=p.order_id
      WHERE p.id=:'payment'::uuid AND o.code=:'code' AND p.state='SUCCEEDED' AND p.amount_vnd>=:'amount'::bigint
      RETURNING document_id;\n`,
  }).trim();
  expect(result).toBe(documentId);
  return documentId;
}

export async function seedFullPrincipalDocument(api: APIRequestContext, orderCode: string) {
  const res = await api.get(`${ADMIN_URL}/api/v1/admin/orders/${encodeURIComponent(orderCode)}`);
  expect(res.status()).toBe(200);
  const body = await res.json() as { payments: { id: string; state: string; duplicate: boolean; amountVnd: number; refundableAmountVnd: number }[] };
  const principal = body.payments.filter(p => p.state === "SUCCEEDED" && !p.duplicate);
  expect(principal).toHaveLength(1);
  expect(principal[0]!.refundableAmountVnd).toBe(principal[0]!.amountVnd);
  return seedRefundDocument(orderCode, principal[0]!.id, principal[0]!.amountVnd);
}

export async function approveRefundDocument(api: APIRequestContext, headers: Record<string, string>,
  code: string, paymentId: string, documentId: string, amountVnd: number) {
  const response = await api.post(`${ADMIN_URL}/api/v1/admin/orders/${encodeURIComponent(code)}/payments/${paymentId}/refund-decisions`,
    { headers, data: { sourceCaseId: documentId, amountVnd, reason: "Verified disposable test evidence" } });
  expect(response.status(), await response.text()).toBe(200);
  const decision = await response.json() as { id: string; amountVnd: number };
  expect(decision.amountVnd).toBe(amountVnd);
  expect(decision.id).toBeTruthy();
  return decision.id;
}
