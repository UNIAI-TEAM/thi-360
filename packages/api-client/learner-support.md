# UNI-3028: learner support handoff

The learner adapter covers the 15 support operations in the mobile contract. Staff screens use the [desk](desk-transport.md) and [audit](admin-audit.md) adapters.

Web: import `createLearnerSupportAdapter` from `@thi360/api-client` and pass the existing student `createBrowserApiClient()` so cookie and XSRF handling stay with the application. Use the returned methods below. Android and iOS use their existing generated operations with the same IDs and their own authenticated transports; the TypeScript helper is not a new mobile API.

All paths below are relative to `/api/v1/me/support`. All require the current learner APP session. "Open intake" is decided by the server for the verified channel on each write. A read result never grants a later write, bind, or download.

| Method signature (operationId) | HTTP route | Learner screen / server boundary | Result |
|---|---|---|---|
| `getMySupportIntakeState()` | GET /intake-state | Current authenticated learner channel | 200: `{ intakeAllowed: boolean }`; 401: rejects with `SupportHttpError` |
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

- Web: refresh intake on session/channel change. Clear any prior decision while loading, on sign-out, and on error; ignore replies for a superseded session. A 200 false means closed. A 401 means signed out or session unavailable. The adapter requests `no-store` and retains no decision.
- Ticket list and detail preserve optional `latestVisibleAt` and optional nullable `publicDeadlineAt`. Missing stays missing; an explicit null stays null. Never substitute receipt time or a staff SLA.
- `query` takes the generated cursor/size parameters. Pass `nextCursor` unchanged to the same list, ticket, and session; null ends pagination. Never paginate by an entity ID.
- `command` is the generated operation's JSON request body. Keep the *unchanged original command* with its key, scoped to the signed-in learner. Use `"submit"` (default) once. After a lost response, use `"resume"` on the same method, command, account and ticket. This reads the receipt first. Only a matching NOT_RECORDED permits a second POST. A recorded ticket supplies ticketId; a missing ticket has no ID. A missing message on a known ticket has no messageId. Do not reconstruct either ID from an intent key. A receipt certifies the key, not the contents of an edited draft.
- Use PNG, JPEG or PDF with the selected file's actual MIME. The request carries the raw Blob. Retain the keys to query an interrupted upload; bind the server's fileId only when READY. PENDING, REJECTED, QUARANTINED and REVOKED do not imply availability. Download via the authenticated client using a visible file ID. HEAD can lack Content-Length through the streaming proxy; null does not mean zero. Do not construct a public URL from a file or storage key.
- `SupportHttpError.status` preserves HTTP status; `.detail` carries the server's code, message, fieldErrors and traceId if a complete API error was returned. Bodyless HEAD and unrecognized HTTP errors have no manufactured detail. A 403 can mean the channel is closed; 404 does not distinguish an unknown resource from one outside the current scope. Preserve 400 validation, 409 intent conflict, and 415 file format. Transport failures and unreadable or unexpected success responses are not acknowledgments.

## Contract checks

`SupportIntakeStateIT` checks the authenticated channel decision. `SupportPublicTimelineIT` exercises owner-only paging by the most recent visible update. `SupportMobileFixtureIT` and `EvidenceAdmissionIT` compare real HTTP responses with the indexed examples in `contracts/mobile/api/`. Kotlin and Swift consume the mobile export; neither uses the admin document.
