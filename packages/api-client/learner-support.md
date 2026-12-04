# UNI-3028: learner support handoff

Base: `d90f7e081e84e710058cd91133c3e5015f7363e0` (POLICY, SUP, FILE). This adapter consumes the 14 learner methods in both exports. It does not add any method to native clients. It covers the learner support (HT) flow; operator workflow (VH) and audit (NK) still need the integrated FLOW/TRACE contracts. Report/export have a separate producer.

Web: import `createLearnerSupportAdapter` from `@thi360/api-client` and pass the existing student `createBrowserApiClient()` so cookie and XSRF handling stay with the application. Use the returned methods below. Android and iOS use their existing generated operations with the same IDs and their own authenticated transports; the TypeScript helper is not a new mobile API.

All paths below are relative to `/api/v1/me/support`. All require the current learner APP session. "Open intake" is decided by the server for the verified channel on each write. A read result never grants a later write, bind, or download.

| Method signature (operationId) | HTTP route | Learner screen / server boundary | Result |
|---|---|---|---|
| `listMySupportSources(kind)` | GET /sources | HT compose; visible sources of this category | Source refs, possibly empty |
| `createSupportTicket(command, mode?)` | POST /tickets | HT submit; open intake, visible references | Recorded ticket receipt |
| `listMySupportTickets(query?)` | GET /tickets | HT my tickets; owner only | Page of ticket views |
| `getMySupportTicket(id)` | GET /tickets/{id} | HT detail; owner only | Ticket view; related ticket and source may be null |
| `listMySupportReceipts(query?)` | GET /receipts | HT submission history; owner only | Page of receipts |
| `getMySupportReceipt(requestKey)` | GET /receipts/{requestKey} | HT recover submission; owner and original key | RECORDED or NOT_RECORDED |
| `listMySupportMessages(id, query?)` | GET /tickets/{id}/messages | HT conversation; public messages on owner's ticket | Page of public text and visible file refs |
| `addMySupportMessage(id, command, mode?)` | POST /tickets/{id}/messages | HT supplement; owner's ticket, open intake, server controls ticket state | Recorded message receipt |
| `getMySupportMessageReceipt(id, messageKey)` | GET /tickets/{id}/receipts/{messageKey} | HT recover supplement; owner, original ticket/key | RECORDED or NOT_RECORDED |
| `putMySupportUpload(messageKey, fileKey, file: Blob)` | PUT /uploads/{messageKey}/{fileKey} | HT attach; open intake, original intent and file keys | Server fileId and processing state |
| `getMySupportUpload(messageKey, fileKey)` | GET /uploads/{messageKey}/{fileKey} | HT attachment status; current owner's upload | Server fileId and processing state |
| `removeMySupportUpload(messageKey, fileKey)` | DELETE /uploads/{messageKey}/{fileKey} | HT remove unbound upload; current owner's upload | void only on 204 |
| `headMySupportFile(id)` | HEAD /files/{id}/content | HT file metadata; readable bound public file owned by this learner | MIME and contentLength: number or null |
| `getMySupportFile(id)` | GET /files/{id}/content | HT download; same server checks again | Nonempty Blob of the returned MIME |

- `query` takes the generated cursor/size parameters. Pass `nextCursor` unchanged to the same list, ticket, and session; null ends pagination. Never paginate by an entity ID.
- `command` is the generated operation's JSON request body. Keep the *unchanged original command* with its key, scoped to the signed-in learner. Use `"submit"` (default) once. After a lost response, use `"resume"` on the same method, command, account and ticket. This reads the receipt first. Only a matching NOT_RECORDED permits a second POST. A recorded ticket supplies ticketId; a missing ticket has no ID. A missing message on a known ticket has no messageId. Do not reconstruct either ID from an intent key. A receipt certifies the key, not the contents of an edited draft.
- Use PNG, JPEG or PDF with the selected file's actual MIME. The request carries the raw Blob. Retain the keys to query an interrupted upload; bind the server's fileId only when READY. PENDING, REJECTED, QUARANTINED and REVOKED do not imply availability. Download via the authenticated client using a visible file ID. HEAD can lack Content-Length through the streaming proxy; null does not mean zero. Do not construct a public URL from a file or storage key.
- `SupportHttpError.status` preserves HTTP status; `.detail` carries the server's code, message, fieldErrors and traceId if a complete API error was returned. Bodyless HEAD and unrecognized HTTP errors have no manufactured detail. A 403 can mean the channel is closed; 404 does not distinguish an unknown resource from one outside the current scope. Preserve 400 validation, 409 intent conflict, and 415 file format. Transport failures and unreadable or unexpected success responses are not acknowledgments.

## Operator boundary at this base

These are **full-schema inventory**, not methods of the learner adapter or approval for a W5 screen. Relative to `/api/v1/admin/support`; verify current server permissions and queue/mandate for each call. Sources: `SupportDeskController`, `EvidenceController`, `EvidenceReportController`, `EvidenceHoldController` and their services.

| Desk action | OperationId and method/path | Server boundary |
|---|---|---|
| Queue | listSupportQueue GET /tickets | SUPPORT.VIEW and current view queues |
| Detail | getSupportDeskTicket GET /tickets/{id} | SUPPORT.VIEW and ticket queue scope; returns desk version |
| Conversation | listSupportDeskMessages GET /tickets/{id}/messages | SUPPORT.VIEW and queue; desk message kinds include internal notes |
| Public reply | replyToSupportTicket POST /tickets/{id}/replies | SUPPORT.VIEW + SUPPORT.MODIFY, modify queue; expectedVersion and messageKey |
| Internal note | addInternalSupportNote POST /tickets/{id}/notes | Same write constraints; never project into a learner conversation |
| Read file | getDeskSupportFile GET /files/{id}/content | SUPPORT.VIEW, current queue and readable file |
| Quarantine | quarantineSupportMessage POST /tickets/{ticket}/messages/{message}/quarantine | SUPPORT.VIEW + SUPPORT.MODIFY and modify queue |
| Hold | holdSupportEvidence POST /files/{id}/holds | SUPPORT.VIEW; server validates investigation mandate |
| Release | releaseSupportEvidence DELETE /files/{id}/holds/{caseId} | SUPPORT.VIEW; server validates mandate |
| Read held file | readHeldSupportEvidence GET /files/{id}/holds/{caseId}/content | SUPPORT.VIEW; case-scoped mandate |

## Check the accepted inputs

The base contains 269 full / 67 mobile operations, with no admin route in mobile. The Git symlink at `apps/ios/Thi360/Core/Network/OpenAPI/openapi.json` resolves to the exact mobile blob `f98d0265f338cc409df94bd39bb2d9d8727f6338`. The indexed API fixture tree is `b043fc73519683e1cf1fedd3a585c6c0e0a374d5`. Native inputs and decoder sources match producer `c46e85f96cf519f537d9d74f588716e38833ce2f`; this is reuse, not a new native run.

Run `pnpm --filter @thi360/api-client test` for 21 JSON captures plus the two indexed zero-byte bodies. Binary success controls separately transfer the three committed samples in `contracts/mobile/evidence/`. These are adapter transport tests, not new server captures. Repeat the producer export/visibility checks on the frozen integrated stage; regenerate only on an allocated producer turn.
