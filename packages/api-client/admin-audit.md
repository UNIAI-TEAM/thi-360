# Journal transport: NK-01 / NK-02 / NK-03

Import the three named functions from `@thi360/api-client` and pass the admin application's existing authenticated client. These are three independent GET requests; listing or opening a direct receipt does not open the chain. All three require live `AUDIT.VIEW`. The server also applies row visibility, destination permissions and current scope. A visible receipt is not authority to follow a target.

| Screen action | Export signature | Server success |
|---|---|---|
| Search / restore original list filters | `listAuditEvents(client: ApiClient, query?: AuditListQuery)` | Promise of PageResponseAuditEventResponse |
| Open the selected direct receipt | `getAuditTraceEventDetail(client: ApiClient, id: string)` | Promise of AuditEventSummary |
| Explicitly open, traverse or page the chain from that receipt | `openAuditEventChain(client: ApiClient, id: string, query?: AuditChainQuery)` | Promise of AuditChain |

The request types come directly from the corresponding generated operations. List forwards targetType, targetId, actorId, action, from, to, module, actorType, outcome, correlationId, relatedAccountId, orderCode, paymentCode, targetVersion, page, size and sort. Restore the original list query when returning from a receipt. Correlation search uses correlationId; the direct summary contains traceId. Versioned entry uses the original targetType, targetId and string targetVersion, without coercion or fallback to an unversioned lookup. The pinned reader checks an exact UUID and the case-sensitive types exam or RESULT for targetVersion. A Ref on the chain instead carries an optional numeric version. No server-provided URL is present in this schema.

For the chain, retain the origin event id, direction, requestedKind, ordered via steps and size; use the server's nextAfter as after for the same branch. Defaults on the server are FORWARD and 25. A via step is KIND:evidenceId:targetId[:pageAnchor]; the server rechecks each visible edge, in order. A Branches object contains ordered recursive branches. PRESENT retains targets, directional edges with evidence, optional nextAfter and nested unavailable terminals. The four neutral terminals (RESTRICTED, NOT_APPLICABLE, NOT_YET, MISSING_SOURCE) expose state only: no IDs, counts, cursor or links. No related object or success status is inferred from an action name. Clear previously visible data on session/permission loss. A 401, 403 or 404 rejects with AuditHttpError (status and server detail if supplied); none becomes empty or a terminal.
