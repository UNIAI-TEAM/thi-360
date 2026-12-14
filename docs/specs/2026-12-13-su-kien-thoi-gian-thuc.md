# Spec: Kênh sự kiện thời gian thực (SSE) thay polling trên web và app

> Status: draft v9, chờ review vòng 9 · Version: 9 · Author: Claude (Opus 5.5) · Reviewer: omp gptrelay gpt-6.3-astra
> Tracking: UNI-3292 · Làm cùng đợt với UNI-3290 (thông báo đẩy). Chuông của UNI-3290 là một chủ đề trong kênh này.

## 1. Summary

Các màn đang poll để biết trạng thái đã đổi sẽ nhận tín hiệu qua Server-Sent Events (SSE), trên web học viên, web admin, Android và iOS. Máy chủ chỉ báo "thứ này vừa đổi"; màn tự tải lại bằng API hiện có.

Kênh khỏe thì màn cập nhật ngay khi có tín hiệu, còn poll giãn về 60 giây làm lưới an toàn (D-5). Kênh không khỏe thì poll chạy như hôm nay. Lưới an toàn là chỗ dựa cho mọi ca hiếm: tín hiệu bị mất, thay đổi theo giờ, thay đổi phạm vi quyền. Spec không thiết kế tín hiệu riêng cho các ca đó mà ghi rõ giới hạn độ trễ (§6, AC-11).

## 2. Sources & empirical spikes

| Source | Version / date | Saved copy or result |
| --- | --- | --- |
| Yêu cầu và duyệt của người dùng | 2026-12-13 | Mục 10; lời gốc duyệt §11 ở `.thi360-dev/push/decisions-q.md` |
| Khảo sát mọi chỗ poll | develop `8ee20fb79`, 2026-12-13 | Phụ lục A, đối chiếu lại sau ba vòng review |
| Bản nháp R-11 "chuông web tức thì" của UNI-3290 (r5–r7) | 2026-12-13 | `.thi360-dev/push/reviews/spec-v6-with-sse-r11.md`; quy tắc giữ ở R-3…R-5, AC-31 |
| Review vòng 1–8 của spec này | 2026-12-13 | `.thi360-dev/push/reviews/s1-report.md` … `s8-report.md`; bảng xử lý ở Review log |
| Chuẩn: [WHATWG SSE](https://html.spec.whatwg.org/multipage/server-sent-events.html) (định dạng khung); [Fetch đọc theo luồng](https://developer.mozilla.org/en-US/docs/Web/API/Streams_API/Using_readable_streams); [Spring `SseEmitter`](https://docs.spring.io/spring-framework/docs/current/javadoc-api/org/springframework/web/servlet/mvc/method/annotation/SseEmitter.html); [Redis Pub/Sub](https://redis.io/docs/latest/develop/pubsub/) (giao tối đa một lần); [Web Locks](https://developer.mozilla.org/en-US/docs/Web/API/Web_Locks_API); [BroadcastChannel](https://developer.mozilla.org/en-US/docs/Web/API/BroadcastChannel) | 2026-12-13 | Dùng cho R-1…R-5 |

## 3. Scope

- **In scope:**
  - Một kênh SSE cho học viên (web và app), một kênh cho nhân viên (web admin).
  - Phát tín hiệu sau commit theo quy tắc bảng nguồn (AC-5), qua Redis pub/sub cho nhiều máy backend.
  - 31 dòng poll ở Phụ lục A chuyển sang "nghe tín hiệu, tải lại", giữ lưới an toàn và dự phòng.
  - Header `Thi360-Principal` trên mọi phản hồi đã xác thực (AC-18).
  - Ngoại lệ tối thiểu ở xử lý lỗi chung: refresh lỗi tạm thời không phải mất phiên (AC-32); 403 của riêng một tài nguyên hiển thị tại chỗ ở cả hai web (AC-20).
- **Out of scope:**
  - Gửi dữ liệu qua kênh; WebSocket; replay; ID tương quan; Web Push (D-3); thay push khi app đóng (UNI-3290).
  - Heartbeat phiên làm bài, đồng hồ phía client, debounce, thử lại khi lỗi, nút tải thủ công.
  - Tín hiệu đổi phiên hay đổi quyền của nhân viên. Phiên và quyền do kiểm ở `ping` và GET hiện có lo (AC-12).
  - Giữ poll như hôm nay, không nghe kênh: iOS #24 (D-6); web admin `/me` và menu vận hành (#33, #34, D-9).
- **Must not change:**
  - API đọc và dữ liệu chúng trả về.
  - Hành vi khi kênh không khỏe: chu kỳ, điều kiện dừng, thời hạn, trần lượt, có poll khi tab ẩn hay không.
  - Luồng đăng nhập, CSRF. Xử lý lỗi chung chỉ đổi đúng hai ngoại lệ trên.

## 4. Current state

- **Poll:** 34 dòng ở bốn ứng dụng (9 web học viên, 9 web admin, 7 Android, 9 iOS); dòng 35 là nhánh của 8–10. Chu kỳ 0,5–60 giây. Chuông và bàn hỗ trợ dừng khi tab ẩn; chuẩn bị đề, phần đang sinh, chờ thanh toán vẫn poll khi ẩn.
- **Backend:** chưa có SSE hay Redis pub/sub; đã có Redis cho phiên và cache, outbox DB quét 2 giây. `@Scheduled` chỉ bật ở profile `worker`.
- **Phiên và quyền:** `SessionFilter` tạo principal từ JWT và snapshot quyền; `SessionData` không giữ hạn access. Thu hồi phiên là lệnh Redis, kể cả khi đăng nhập mới đẩy phiên cũ ra (`SessionStore:67-74`). Snapshot quyền xóa qua `AuthzSnapshotService.evictAll`, có thể lùi qua outbox khi Redis lỗi. Grant hàng vận hành (`ops_group_grant`) được đọc thẳng từ bảng.
- **Quyền admin:** mọi `/api/v1/admin/**` cần `@RequirePermission` (`RULES.md` §4, `EndpointPermissionCoverageTest`). Platform admin vượt mọi cổng quyền và phạm vi.
- **Lỗi chung:** cả hai web chuyển mọi 403 của query sang trang `/forbidden` (`apps/web-admin/src/lib/api/query-client.ts:20-48`, `apps/web-student/src/providers/query-provider.tsx:22-25,77-95`).
- **Xác thực client:**
  - Web: cookie qua proxy dùng chung `packages/web-kit/src/proxy.ts`. Refresh lỗi mạng/5xx thì request vẫn đi và nhận 401. Proxy chỉ chuyển các header request có trong danh sách (`:18-28,154-160`). Hai web khác origin, chung cookie tên miền cha.
  - Android: OkHttp + Bearer; `TokenAuthenticator` trả `null` cho mọi kết quả khác `Refreshed`, gồm `TransientFailure` và `Offline` (`core/session/SessionManager.kt:357-378`). Khôi phục phiên bỏ qua `/me` nếu đã có `accountId` (`:194-199,390-395`).
  - iOS: Bearer, refresh, ràng buộc tài khoản trong middleware OpenAPI (`Core/Network/NetworkMiddlewares.swift:140-166`); `URLSession.bytes` trần không qua đó. `Core/Session/SessionStore.swift:61-76` cũng chỉ gọi `/me` khi thiếu ID.
- **Bộ đo:** `perf/stack` có hai API, worker, chỉ web học viên.

## 5. Terms

| Term | Meaning |
| --- | --- |
| Kênh | Một kết nối SSE. Web: một `fetch` đọc theo luồng cho mọi tab của một origin (D-7). App: một kết nối khi app ở foreground. |
| Tab giữ kênh | Tab web giữ kết nối và chuyển khung cho các tab khác cùng origin (AC-30). |
| Tín hiệu | Sự kiện SSE: tên chủ đề + khóa (nếu có). Không có nội dung. |
| Tín hiệu không khóa | `data: {}`: mọi màn nghe chủ đề đó tải lại. |
| Kênh khỏe | Theo AC-15: đã nhận `ready`, chưa lỗi hay đóng, chưa im quá 60 giây. |
| Đồng bộ | Màn tải lại bằng API hiện có. |
| Lưới an toàn | Poll 60 giây khi kênh khỏe (D-5); chỗ vốn ≥ 60 giây giữ chu kỳ cũ. |
| Dự phòng | Poll đúng chu kỳ hôm nay, khi kênh không khỏe. |
| Mốc client | Lần tải theo giờ client đã tự đặt hôm nay: hạn chọn phần, hết giờ bài. |
| Hạn chờ | Thời hạn màn dùng để thôi chờ hoặc báo: 120 giây chấm, trần lượt AI, 60 giây thanh toán. Lịch tệp #22–23 là lịch ngủ hữu hạn, không phải hạn. |

## 6. Requirements

### R-1 Hai kênh

- Acceptance criteria:
  - **AC-1** *(Học viên)* `GET /api/v1/me/events` (`text/event-stream`, `Cache-Control: private, no-store`, header chống gom đệm). Chỉ phiên học viên, web (cookie) và app (Bearer). Không phiên: 401. Phiên quản trị hoặc platform admin: 403.
  - **AC-2** *(Nhân viên)* `GET /api/v1/admin/events`, cùng định dạng.
    - Phiên `MANAGE` và `@RequirePermission(anyOf = {SUPPORT_VIEW, ORDER_VIEW, GRADING_VIEW, GRADING_MODIFY, GRADING_MANAGE, USER_MODIFY, EXAM_VIEW, AUDIT_VIEW})`: quyền đọc của các GET mà màn dùng kênh gọi. Platform admin qua cổng như mọi endpoint admin.
    - `MANAGE` không có quyền nào trong danh sách: 403, màn chỉ poll. Không thêm hay đổi quyền của ai. Giữ `EndpointPermissionCoverageTest`.
    - Không phiên: 401. Học viên: 403.
  - **AC-3** *(Chung)* Chủ, realm, `sid`, quyền lấy từ phiên đã xác thực. GET không cần CSRF. Từ chối thì không mở. Mỗi lần mở (được hay bị từ chối) để lại dấu vết trong log truy cập hiện có (`TraceIdFilter`), không ghi token, `sid`, nội dung hay từng nhịp. Kênh học viên có trong hợp đồng web và mobile; kênh nhân viên chỉ trong hợp đồng web.

### R-2 Chủ đề và người nhận

- Acceptance criteria:
  - **AC-4** *(Khung)* `event: <chủ đề>` và `data: {"key": "<khóa>"}` (một khóa) hoặc `data: {}`. Không `id`, nội dung, điểm, tên hay trạng thái. Sự kiện điều khiển (`data: {}`): `ready` (gửi và đẩy ngay khi sẵn sàng nhận), `ping` (mỗi 25 giây), `evicted` (nhường chỗ, AC-13), `resync` (có thể đã lỡ tín hiệu; mọi màn đồng bộ một lần).
  - **AC-5** *(Quy tắc bảng nguồn)* **Mọi giao dịch làm đổi dòng của một bảng nguồn phát các chủ đề của bảng đó, sau commit.**

    | Bảng nguồn | Chủ đề | Khóa | Người nhận |
    | --- | --- | --- | --- |
    | `attempt.attempt`, `attempt_part`, `attempt_item`, `attempt_event` (chỉ loại `COMPENSATED`), `essay_grade`, `essay_ai_draft`, `official_grade_item`, `official_grade_revision`, `score_correction`, `score_correction_target`, `score_publication`, `regrade_case`, `regrade_case_item`; `ai.task`, `ai.output` của tác vụ gắn một lượt thi | `attempt` | attemptId | chủ lượt thi |
    | `ai.task`, `ai.output` của nhận xét phân tích | `practice.commentary` | — | chủ |
    | `attempt.student_notification` | `learner.bell` | — | chủ dòng |
    | `support.ticket`, `message`, `message_file`, `evidence`, `evidence_hold`, `evidence_erasure` (khi đổi phần học viên thấy được) | `support.thread` | ticketId | chủ phiếu (AC-29) |
    | `support.evidence`, `message_file`, `evidence_hold`, `message` (ẩn/hiện nội dung) | `support.upload` | messageKey hoặc ticketId | AC-29 |
    | mọi bảng `support.*` | `desk.tickets` | — | `SUPPORT_VIEW` |
    | `commerce.purchase_order`, `payment` | `order.status` | mã đơn | chủ đơn |
    | `commerce.purchase_order`, `payment`, `refund` | `ops.queues` | — | `ORDER_VIEW` |
    | `attempt.attempt_item`, `essay_assignment`, `essay_grade`, `regrade_case` | `ops.queues` | — | `GRADING_VIEW/MODIFY/MANAGE` |
    | `identity.import_batch` | `admin.import-batch` | batchId | `USER_MODIFY` |
    | `exam.exam_check_job` | `admin.exam-check` | id của job (là `runId` mà #31 đọc) | `EXAM_VIEW` |
    | `audit.audit_event` (chèn) | `audit.feed` | — | `AUDIT_VIEW` |

    - Rollback, câu ghi đổi 0 dòng, `ON CONFLICT DO NOTHING` không chèn: không phát. Cập nhật lô: phát cho các khóa thực sự đổi ở giao dịch đó. Thu hồi lease thất bại: không phát.
    - Điểm ghi không thay đổi trạng thái mà vòng poll đang chờ (ví dụ lưu đáp án và vị trí đơn thuần khi làm bài — GET có trả `answer`, `answerSeq`, `lastPosition` nhưng không màn nào poll để chờ chúng; giao dịch đóng phần/bài kèm đáp án vẫn phát —, heartbeat, lưu nháp chấm với `attempt` (vẫn phát `ops.queues`), chỉ đặt `next_query_at`, lưu từng dòng nhập, ghi `exam.exam_check_run`) được khai báo "không phát" kèm lý do trong danh mục của AC-33.
    - Platform admin nhận mọi chủ đề nhân viên.
  - **AC-6** *(Lọc người nhận)*
    - Chủ đề có khóa của nhân viên (`admin.import-batch`, `admin.exam-check`) và mọi chủ đề học viên: lọc theo đúng điều kiện đọc của GET tương ứng.
    - Chủ đề không khóa của nhân viên (`desk.tickets`, `ops.queues`, `audit.feed`): chỉ lọc theo quyền ở bảng AC-5, không theo hàng chờ, người giao hay phạm vi nhật ký. Tín hiệu không mang dữ liệu; màn tải lại đúng GET mà người đó được đọc. Không cần xét ai mất hay được thêm dòng.
    - Kiểm quyền lúc gửi theo cổng quyền thực tế của GET: snapshot phiên, cộng phép kiểm mã quyền hiện hành mà GET desk và nhật ký đang làm (qua SPI sẵn có của module chủ, như `LiveOperationsAccess`, `AuditEventScope`). Chỉ kiểm mã quyền, không đưa hàng, người giao hay phạm vi bản ghi vào phân phối. GET từ chối thì kênh không gửi chủ đề đó; chủ đề còn quyền vẫn tới.
  - **AC-7** *(Gộp)* Theo `(chủ đề, khóa)` mỗi kênh: tín hiệu đầu gửi ngay; các tín hiệu sau trong cửa sổ gộp thành một, gửi lúc cửa sổ hết, sau commit cuối. Cửa sổ: 1 giây; `desk.tickets` 5 giây; `ops.queues`, `audit.feed` 15 giây.
  - **AC-8** *(Không làm chậm đường ghi)* Phát lỗi, không ai nghe, kênh đọc chậm: bỏ qua, không làm lỗi hay chậm giao dịch, worker, lô ghi chuông. Ghi tới một kênh kẹt không chặn kênh khác hay lô kế tiếp.
  - **AC-29** *(Hỗ trợ phía học viên)*
    - Tệp nháp chưa gắn tin: `support.upload` tới người tải lên, khóa `messageKey`.
    - Thay đổi trên tin công khai (tin mới, kết luận, bổ sung, ẩn/hiện do cách ly, giữ, gỡ giữ, xóa chủ) và trạng thái phiếu: `support.thread` (và `support.upload` nếu đổi khả năng xem tệp) tới chủ phiếu, khóa `ticketId`.
    - Lọc theo **quyền đọc phiếu**, không theo quyền đọc nội dung tệp sau thay đổi: tệp vừa bị giữ hay ẩn vẫn phát để #25 HEAD lại và đóng bản xem.
    - NOTE và tệp của NOTE, phiếu SYSTEM không chủ: không phát cho học viên.
    - Trùng chuỗi giữa `messageKey` và `ticketId` chỉ làm màn xác minh lại đúng GET/HEAD nó được phép gọi.
  - **AC-33** *(Bài kiểm cơ học cho AC-5)* Một test quét mã nguồn backend, đơn vị là **điểm ghi**, không phải lớp:
    - Điểm ghi = (lớp, phương thức, bảng nguồn, loại ghi), nhận diện từ chuỗi SQL `INSERT`/`UPDATE`/`DELETE` và lời gọi phương thức ghi của repository JPA ánh xạ bảng nguồn (`save*`, `delete*`, mọi phương thức `@Modifying`). Đếm số lần xuất hiện của mỗi điểm.
    - Ngoài cú pháp quét được, danh mục khai báo tay các dạng ghi đã biết mà bộ quét không thấy: hàm SQL ghi gọi qua `@Query` native (ví dụ `AttemptRepository.captureOfficialGrade` ghi `official_grade_*`) và cập nhật entity ngầm không gọi `save` (ví dụ `attempt_item` trong `AttemptGradingService`), kèm điểm nào cùng giao dịch đã phát thay. Bộ quét đếm cả lời gọi các hàm ghi có tên trong danh mục; cam kết cơ học chỉ áp cho cú pháp này.
    - Danh mục ghi từng điểm kèm số lần: chủ đề nó phát, hoặc "không phát" kèm lý do. Test so khớp đúng tập và số lần; chỉ dịch số dòng không làm đỏ.
    - Test có fixture âm: một lớp giả trong thư mục test ghi bảng nguồn mà không khai báo; chạy bộ quét trên fixture phải báo thiếu. Thêm một câu ghi mới vào lớp đã khai báo, kể cả cùng bảng, hoặc thêm một lời gọi `captureOfficialGrade`, cũng phải báo thiếu.
    - Test quét chỉ chứng minh có khai báo. Việc phát thật do IT mỗi chủ đề: một lần ghi thật phát đúng khung tới đúng người; rollback, ghi 0 dòng, mất lease không phát; lớp có cả điểm phát và điểm miễn thì kiểm cả hai; công bố sửa điểm phát `attempt` đúng chủ và khóa sau commit.

### R-3 Nhiều máy, mất tín hiệu, vòng đời

- Acceptance criteria:
  - **AC-9** Tín hiệu giữa các máy backend đi qua Redis pub/sub.
  - **AC-10** Máy giữ kênh mất kênh nhận Redis: đóng các kênh của mình, không gửi `ready` cho kênh mới tới khi đăng ký lại xong.
  - **AC-11** *(Giới hạn chấp nhận)* Màn đang theo dõi, đang hiện, có GET thành công: trạng thái mới hiện trong khoảng một chu kỳ lưới an toàn cộng thời gian tải, khi:
    - một tín hiệu bị mất (pub/sub giao tối đa một lần);
    - thay đổi chỉ theo giờ (đơn UNKNOWN quá 24 giờ, hạn chấm, câu chấm im 30 phút về WAITING, hạn trả lời hoàn tiền, tệp hết hạn, kiểm đề bỏ dở 150 giây);
    - dữ liệu phụ lấy từ module khác hiện trên màn (đồng hồ cấp quyền từ đơn trên chi tiết phiếu, tên hồ sơ).

    Không bảo đảm khi app ở nền, tab ẩn, màn đã dừng theo dõi, hoặc GET đang lỗi. #21–23 giữ lịch cũ (AC-17) nên không chậm hơn hôm nay.
  - **AC-12** *(Vòng đời, phiên, quyền)*
    - Khi mở, máy chủ ghi hạn access token đã xác minh (không lưu token). Kênh tự đóng ở `min(30 phút, hạn access)`; client nối lại qua refresh sẵn có.
    - Lúc mở kênh, nếu hạn access đã xác minh không còn ở tương lai (decoder JWT chung có dung sai 60 giây), trả 401 **trước** khi cấp suất hay gửi `ready`, để client đi đường refresh theo 401 sẵn có. Không đổi dung sai JWT chung.
    - Ở mỗi `ping`, kiểm lại phiên (`sid`, chủ) và tư cách ở AC-1/AC-2 theo quyền hiện hành. Phiên đã thu hồi (kể cả bị đăng nhập mới đẩy ra), hết hạn, hay mất tư cách: đóng. Kho phiên lỗi (kể cả lỗi kết nối): ngừng phát và đóng, không coi là thu hồi. Refresh đổi `sid`: kênh cũ đóng ở nhịp kế.
    - Vì vậy kênh không còn phục vụ phiên đã mất quá khoảng 25 giây. Không có tín hiệu riêng cho đổi phiên hay đổi quyền.
    - Quyền hay phạm vi nhân viên đổi: dữ liệu trên màn được sửa khi các GET đang chạy (lưới 60 giây hoặc do tín hiệu) trả kết quả mới, hoặc 403 tại chỗ. Giống hôm nay.
    - `ping`, kiểm phiên, đóng theo hạn chạy trong module kênh trên máy API (bộ hẹn giờ riêng), không phụ thuộc profile `worker`. Kênh mở không giữ luồng xử lý; đóng thì dọn tài nguyên.
  - **AC-13** *(Giới hạn)* Mỗi tài khoản tối đa 10 suất kênh trên toàn cụm, ghi ở Redis. Mở suất thứ 11: thu hồi suất cũ nhất trước khi cấp suất mới, không phụ thuộc client nhận khung cuối. Máy giữ kênh cũ gửi `evicted` nếu ghi được rồi đóng. Kênh mất suất bị dọn ở `ping` kế. Không đụng phiên đăng nhập.

### R-4 Client

Áp dụng cho bốn ứng dụng. Màn đăng ký nghe qua một bộ phân phối chung phía client.

- Acceptance criteria:
  - **AC-14** *(Mở, đóng)*
    - Mở khi có ít nhất một màn đang nghe và: web có ít nhất một tab hiện; app ở foreground.
    - Web: mọi tab của origin ẩn quá 60 giây thì đóng kênh (không phải lỗi); mỗi màn theo đúng hành vi hôm nay khi tab ẩn. App: đóng ngay khi vào nền.
    - Hủy mọi bộ hẹn giờ khi rời trang, đăng xuất, hết phiên.
  - **AC-15** *(Khỏe)* Khỏe sau khi nhận `ready` trong 10 giây. Trước `ready`, màn giữ lịch cũ. Lỗi, EOF, đóng, hoặc quá 60 giây không nhận khung nào: không khỏe (AC-19).
  - **AC-16** *(Đồng bộ)*
    - Màn danh sách và màn đếm nghe theo chủ đề; màn chi tiết nghe theo khóa của nó và tín hiệu không khóa của chủ đề; nháp chờ tệp nghe theo `messageKey`. Mọi màn bàn hỗ trợ, dashboard, nhật ký nghe theo chủ đề (tín hiệu không khóa).
    - Đồng bộ khi: có tín hiệu khớp; kênh mở thành công (sau `ready`); nhận `resync`; tab hoặc app hiện lại.
    - Tab ẩn không tự tải vì tín hiệu; ghi nợ và đồng bộ một lần khi hiện.
    - Đăng ký nghe trước lượt đọc đầu. Đã đọc trước khi đăng ký (cache) thì đọc lại một lần sau khi đăng ký.
    - Gộp các lý do đã biết trước khi bắt đầu tải. Lý do đến khi đang tải: đúng một lượt bù sau đó. Phản hồi cũ đến muộn không ghi đè.
    - Điều kiện dừng của màn ưu tiên hơn mọi lý do đồng bộ. Màn đã dừng theo dõi không chạy lại vì tín hiệu.
  - **AC-17** *(Lưới an toàn và hạn chờ, D-5)*
    - Kênh khỏe: poll nhanh hơn 60 giây giãn thành 60 giây; chỗ ≥ 60 giây giữ nguyên. Mốc client, điều kiện dừng, thông báo giữ nguyên; không GET sớm hơn hạn máy chủ.
    - #21 (hạn 60 giây) và #22–23 (lịch ngủ hữu hạn theo tập tệp, tổng 17,5 giây mỗi vòng, không phải trần thời gian thực) **giữ lịch cũ cả khi khỏe**, chỉ thêm đồng bộ khi có tín hiệu. Không quy đổi, không phát sinh lượt chỉ vì chạm hạn hay hết lịch, không cấp lại hạn hay vòng ngủ. Tín hiệu khớp nhận được khi còn theo dõi vẫn theo AC-16: nếu lượt đang bay trả kết quả chưa kết thúc công việc thì chạy đúng một lượt bù, kể cả khi lượt đó rơi sau hạn.
    - Màn có hạn chờ dài hơn (#8–10 chấm 120 giây, #13 và #16 trần 150 lượt): hạn tính như màn đó hôm nay tính. #13, #16 chưa từng giãn lịch: giữ vòng 150 lượt. Đã giãn: dùng mốc 300 giây từ đầu công việc, không cấp lại khi rớt kênh. Lỗi liên tiếp chỉ đếm trên lượt đọc thật.
    - **Nợ bù:** nếu màn đã giãn lịch trong lúc chờ và tới hạn (hoặc hiện lại sau hạn) mà chưa ở trạng thái cuối, đọc đúng một lần trước khi báo hết hạn, dù `ready` đã về hay chưa. Áp kết quả lượt đó trước. GET đang chạy bắt đầu trước hạn không thay cho lượt này. Lượt lỗi thì báo như hôm nay. Màn chưa từng giãn lịch: như hôm nay.
  - **AC-18** *(Đúng người)*
    - Backend gắn `Thi360-Principal` vào mọi phản hồi đã xác thực, kể cả luồng: HMAC mờ của `(realm, mã tài khoản)` bằng một khóa máy chủ chung cho mọi máy API. Không lộ ID. Phản hồi có header này không được cache dùng chung: GET công khai cache được (`AppearanceController`, `StorefrontPublicController`, `public, max-age=60`) không gắn header và client không so chủ trên chúng, kể cả khi request mang Bearer.
    - Client dùng chung (`packages/api-client`; lớp mạng của app) giữ giá trị gắn với lần nạp phiên hiện hành và so với mọi phản hồi. Lệch: ẩn dữ liệu cũ, đóng kênh và mọi lịch, bỏ phản hồi đang chờ và phản hồi lệch, tải lại theo phiên mới.
    - Chưa có giá trị (app khôi phục phiên đã có `accountId`, nâng cấp từ bản cũ): lấy từ `/me` đã đối chiếu đúng tài khoản trước khi nhận khung hay gửi read-all. Offline thì chưa mở kênh, không xóa phiên.
    - Luồng web mở bằng `fetch` đọc theo luồng trong `packages/api-client` (D-7). Đọc mã HTTP và `Thi360-Principal` trước khung đầu; lệch thì không phân phối khung nào.
    - Tab theo chỉ nhận khung mang giá trị chủ khớp (AC-30). Tín hiệu đổi phiên cùng origin giữa các tab giữ làm phần tăng tốc.
    - Read-all của client mới gửi chủ dự kiến (giá trị đang giữ); máy chủ so với phiên, lệch thì 409 không cập nhật. Client cũ không gửi vẫn như hiện tại.
    - App đổi tài khoản thì đóng kênh cũ trước khi mở kênh mới.
  - **AC-30** *(Web: một kênh cho mọi tab)*
    - Mỗi origin một luồng. Tab giữ kênh bầu bằng Web Locks, chuyển mọi khung qua BroadcastChannel kèm giá trị chủ của luồng.
    - Tab giữ kênh phát ngay trạng thái kênh khi đổi (khỏe, không khỏe vì lỗi/EOF/đóng). Tab mới gia nhập hỏi và nhận trạng thái hiện tại cùng tuổi khung thật gần nhất; không coi trả lời này là `ready` mới.
    - Mỗi tab hiện tự áp hạn im 60 giây trên khung thật nhận được. Quá hạn: tự vào dự phòng, không chờ khóa, không mở thêm kết nối.
    - Hết màn nghe trên toàn origin thì đóng luồng và nhả khóa. Tab giữ kênh rời trang: tab khác lấy khóa, mở luồng mới, mọi tab đồng bộ sau `ready`.
    - Không đọc được `fetch` theo luồng, không có Web Locks hay BroadcastChannel: chỉ poll.
  - **AC-31** *(Chuông)*
    - Web: lượt đồng bộ gồm tải số; chuông mở thì tải danh sách từ trang đầu, bỏ các trang sau đã lệch; chuông đóng thì đánh dấu danh sách cũ. Áp cho cả lưới và dự phòng, kể cả khi số không đổi. Không thêm poll danh sách khi chuông đóng.
    - App: push foreground (UNI-3290 AC-29) là một lý do đồng bộ chuông, gộp theo AC-16.
    - Client mới khai báo `ANNOUNCEMENT` ở mọi lượt tải và read-all (UNI-3290 AC-30). Phản hồi cũ không ghi đè cache số hay danh sách. Kết quả read-all cũ (204 đến sau một lượt đồng bộ mới hơn) không được áp cục bộ: không ghi 0, không đánh dấu đã đọc cho mục đến sau; cần thì dùng lượt đồng bộ hiện có.

### R-5 Dự phòng

- Acceptance criteria:
  - **AC-19** *(Vào dự phòng)* Khi kênh không khỏe:
    1. Đóng luồng; không tự nối lại song song.
    2. Lúc chuyển sang dự phòng mà đang hiện: mỗi màn đã giãn lịch chạy ngay một lượt (gộp với lượt đến hạn), rồi theo chu kỳ hôm nay, giữ hạn gốc.
    3. Thử nối sau 5, 10, 30 giây, sau đó mỗi 60 giây. Lần nối không gửi thêm GET, không dời hẹn giờ poll. Một lịch nối tại một thời điểm. Web: lịch nối chạy khi origin còn ít nhất một tab hiện (cùng điều kiện AC-14), không theo riêng tab giữ khóa; app: hoãn khi ở nền.
    4. Nối lại khỏe: về lưới an toàn và đồng bộ một lần.
  - **AC-20** *(Phân loại lỗi bằng lượt đọc bình thường)*
    - Lỗi riêng tài nguyên (404, 403 tài nguyên, 409, 429): chỉ màn đó xử lý. Cả hai web: query của màn dùng kênh hiển thị 403 tài nguyên tại chỗ, không qua handler `/forbidden` chung. Giữ đường chung cho mất tư cách thật (ví dụ `ATTEMPT_ACCESS_FORBIDDEN` khi mất quyền thi, `APP_STUDENT_ONLY` từ refresh), `ORIGIN_INVALID`, 401 thật.
    - **Quy tắc từ chối theo nguồn GET.** Mỗi nguồn GET (khóa = chủ + tài nguyên + endpoint; ví dụ phiếu, lịch sử phiếu, đồng hồ hoàn tiền, sự cố, chi tiết nhật ký, phần đơn của dashboard) tự giữ trạng thái từ chối của mình:
      - Ghi ngay lúc **chính GET đó** nhận 403, 404 che phạm vi, hoặc 400 cursor (hai danh sách #26), kể cả khi lượt tải còn gọi tiếp GET khác (ví dụ chi tiết phiếu đọc lại phiếu sau khi lịch sử trả 404). Không phụ thuộc lỗi cuối của query gộp.
      - Dữ liệu và thao tác lấy từ nguồn đó (thân, số, tuổi hàng, liên kết, nhãn điều hướng, cờ `editable`) bị ẩn tới khi **chính GET đó** trả 2xx. 2xx của nguồn khác không mở lại; lỗi tạm đến sau (5xx, mất mạng) không làm dữ liệu cũ hiện lại. Nguồn khác trên cùng màn vẫn cập nhật (ví dụ #28 mất `ORDER_VIEW`: ẩn phần đơn, phần chấm giữ nguyên).
      - **Nhóm cổng:** các nguồn GET cùng kiểm một cổng quyền trên cùng tài nguyên dùng chung một trạng thái từ chối của nhóm. Ví dụ: phiếu và `/messages` cùng cổng "xem phiếu P"; chi tiết sự cố là cổng "xem sự cố I"; chi tiết nhật ký là cổng "xem bản ghi E". Một nguồn trong nhóm nhận 403/404 che phạm vi thì mọi dữ liệu, mã, nhãn và thao tác phụ thuộc cổng đó bị ẩn ngay; chỉ hiện lại khi một lượt đọc mới của cổng thành công. Nguồn đã bị từ chối vẫn phải tự trả 2xx thì dữ liệu của nó mới hiện lại. Nguồn có cổng khác (ví dụ `/history` với cổng "sửa phiếu P") giữ trạng thái riêng: 404 của nó chỉ ẩn lịch sử và `editable`, phiếu vẫn xem chỉ đọc.
      - Mã HTTP lấy qua một helper dùng chung cho mọi loại lỗi client (`DeskHttpError`, `AuditHttpError`, `ApiStatusError`, …), không qua hàm `denied` riêng của bàn hỗ trợ.
      - Không áp cho 404 của nháp tệp (#22–23). 403/404/400 ở đây không phải mất phiên.
    - 403 tài nguyên không kích hoạt refresh, tải lại trang hay điều hướng (web admin hôm nay refresh và tải lại một lần trước khi sang `/forbidden`).
    - Lỗi mạng, hết giờ, 5xx, refresh lỗi tạm (AC-32): không xóa phiên. Áp trước các quy tắc riêng của màn cho cả lượt đồng bộ do tín hiệu (#25 đóng bản xem khi HEAD lỗi; #15 dừng sau lỗi; #31 hết lượt thử thì ngừng, khung đến muộn không chạy lại); rồi mới dùng mặc định giữ lịch hôm nay và giữ dữ liệu đang hiện.
    - Hai danh sách #26 sau 400 cursor: bỏ cursor, giữ bộ lọc, đọc trang đầu một lần; vẫn lỗi thì hiện lỗi tại chỗ, không lặp. Màn không tự kéo người dùng về trang đầu ở mỗi tín hiệu.
    - 401 sau khi refresh thất bại thật, hoặc mất tư cách thật: nhánh hiện có, dừng kênh, lịch nối và mọi poll.
    - Mở luồng bị 403: không thử nối tới khi phiên đổi; màn chỉ poll.
  - **AC-21** Nhận `evicted`: không nối lại theo lịch; poll dự phòng; thử mở ở lần ẩn → hiện **xảy ra sau** sự kiện (một tab đang hiện sẵn không đủ). Mất khung `evicted` thì theo AC-19.
  - **AC-22** Người dùng không thấy lỗi nào do kênh.
  - **AC-32** *(Refresh lỗi tạm không phải mất phiên)*
    - Proxy web: refresh lỗi mạng, hết giờ, 5xx thì trả 503, không gửi tiếp để nhận 401. Refresh bị từ chối thật như hôm nay.
    - Android: `TransientFailure` và `Offline` là lỗi tạm cho luồng và GET; không dọn phiên, không trả 401.
    - iOS: client SSE đi qua middleware Bearer/refresh/ràng buộc tài khoản hiện có.

### R-6 Thời gian, tải, hạ tầng

- Acceptance criteria:
  - **AC-23** *(Thời gian)* Kênh khỏe, đang hiện: ≤ 3 giây p95 từ commit tới khi giao diện đổi; `desk.tickets` ≤ 8 giây; `ops.queues`, `audit.feed` ≤ 18 giây. Đợt gộp đo từ commit cuối. Mẫu cố định trước khi chạy; mẫu không đến là trượt; thiếu điều kiện đầu thì cả lượt chạy không hợp lệ (không loại từng mẫu).
    - **Chuông:** 1.000 tài khoản nhận trong một lần gửi admin 10.000 người (UNI-3290), huy hiệu chưa chạm `99+`, mỗi tài khoản một tab đã `ready`, có đích push hợp lệ > 0. Qua hai chặng proxy của `perf/stack`, hai máy backend. Báo cùng AC-24, AC-43 của UNI-3290.
    - **Kết quả bài:** 200 học viên cố định; worker chấm tạm dừng tới khi cả 200 trang kết quả hiện GRADING, rồi mới chấm. Đo từ commit ghi điểm tới lúc hiện điểm.
    - **Web admin:** 10 tab hàng phiếu cùng quyền, cùng hàng (trang đầu 20 dòng, bộ lọc mặc định, mới nhất trước). 50 phiếu mới tạo qua API, mỗi phiếu cách nhau 6 giây (ngoài cửa sổ gộp 5 giây), trong 5 phút; trang đầu không bị đẩy quá 20 phiếu trước khi đo xong từng phiếu. Mẫu = mỗi cặp (phiếu, tab), đủ 500 mẫu.
    - **Dashboard và nhật ký:** dùng 5 tab dashboard và 5 tab nhật ký của AC-24. Cố định trước 20 lần ghi làm đổi bộ đếm đang nhìn (`ops.queues`) và 20 bản ghi thuộc trang/lọc đang mở (`audit.feed`). Mỗi lần ghi cách nhau hơn 15 giây (ngoài cửa sổ gộp) và cho giá trị hiển thị khác giá trị trước. Mẫu = mỗi cặp (thay đổi, tab): 100 mẫu dashboard, 100 mẫu nhật ký. Hai p95 tính trên đúng 100 cặp mỗi nhóm. Thêm một đợt gộp cố định trước (nhiều lần ghi trong 15 giây, giá trị cuối khác đầu) cho mỗi nhóm, báo riêng ngoài p95: đủ 5 tab tới giá trị cuối trong ≤ 18 giây từ commit cuối. Hai p95 riêng, đo từ commit bảng nguồn (nhật ký: commit chèn `audit.audit_event`) tới khi UI đổi.
    - **App:** không đo p95. Test tích hợp client với khung SSE thật: tín hiệu dẫn tới đúng GET, giao diện đổi; `ping` 25 giây không bị read timeout 30 giây của Android cắt.
  - **AC-24** *(Tải)* So bản mới (kênh khỏe) với bản hôm nay trên một phối cảnh cố định, hai ca. Đạt khi **tổng request của từng ca** ở bản mới thấp hơn.
    - Phối cảnh (30 phút, cùng dữ liệu đầu, cùng lần chuyển màn): 100 học viên trang chính chuông đóng; 10 mở chuông; 50 chờ chấm tự luận; 30 chuẩn bị đề; 20 chờ thanh toán; 20 luồng hỗ trợ; 20 lời giải AI đang sinh. 10 nhân viên hàng phiếu, 5 dashboard, 5 nhật ký. Ghi lại mốc vào/ra thật của công việc hữu hạn (ví dụ thanh toán dừng sau 60 giây).
    - Ca ít đổi: mỗi phút một lần ghi mỗi nhóm, khóa khác nhau. Ca dồn ghi: thêm 100 phiếu mới trong 60 giây và 50 câu chấm xong trong 60 giây.
    - Đếm mọi lượt đọc do các màn trong phối cảnh gây ra, từ trước khi mở tab: lưới, tín hiệu, `ready`, bù, retry, phân trang, danh sách chuông, invalidate. Báo theo nhóm; báo số kết nối riêng. Cấu hình lưu cùng kịch bản.
  - **AC-25** *(Kênh chậm)* IT: giữ một lần ghi tới một kênh. Kênh khác trên cùng máy vẫn nhận; lô ghi kế tiếp commit trước khi lần ghi kẹt được thả.
  - **AC-26** *(Proxy, nginx)*
    - Proxy chuyển thân luồng từng sự kiện, không gom; giữ cookie, refresh, `Thi360-Principal`; tab đóng thì hủy upstream. Timeout 60 giây hiện có chỉ chờ header.
    - Khai báo loại tin và chủ dự kiến của read-all tới backend như khi gọi trực tiếp. Plan chọn body/tham số; nếu chọn header mới thì thêm vào danh sách header proxy chuyển tiếp.
    - nginx demo (ngoài repo) và `perf/stack/nginx.conf`: không gom thân đường luồng, timeout đọc dư so với 25 giây (ví dụ 75 giây), không cắt kênh khỏe trước 30 phút, không nén làm chậm sự kiện.
    - Bằng chứng qua đủ chặng (80 → web → 8081 → backend) cho cả hai web: `ready` và khung đúng hạn; ngắt tab hủy upstream; gom đệm trước `ready` vào dự phòng sau 10 giây, sau `ready` sau 60 giây.
  - **AC-27** *(App)* Android: OkHttp + Bearer + refresh hiện có. iOS: AC-32. Kênh đóng theo hạn access rồi nối lại. Không giữ kênh ở nền.

## 7. Effect on what exists

| What is affected | Where | How it changes | Requirement |
| --- | --- | --- | --- |
| Kênh SSE (mới) | module `realtime`: hai controller, sổ kênh, suất Redis, bộ hẹn giờ `ping`/kiểm phiên/đóng theo hạn, gộp, Redis pub/sub | Mới | R-1…R-3 |
| Ranh giới module (`RULES.md` §4) | `realtime/spi`: cổng phát sau commit; SPI "tài khoản X đọc được khóa K của chủ đề T không" cho chủ đề có khóa, do module chủ dữ liệu cài | Module chỉ gọi qua `spi`; `realtime` không nhập lớp nội bộ hay join chéo schema | R-2 |
| Điểm phát | mọi lớp ghi bảng nguồn ở AC-5; danh mục và test quét AC-33 | Gọi cổng phát sau commit; không đổi logic | AC-5, AC-33 |
| Bảo mật | `SecurityConfig`, `@RequirePermission(anyOf…)` kênh nhân viên, `SessionFilter`/`SessionStore` (kiểm ở `ping`, hạn access lúc mở) | Dùng lại; coverage test giữ nguyên | R-1, AC-12 |
| Header chủ phản hồi | `shared/security` filter gắn `Thi360-Principal`. Khóa HMAC: biến cấu hình mới, chung mọi máy API, thêm vào `application.yml`, `.env.example`, cấu hình triển khai và `perf/stack`; không đưa giá trị thật vào repo | Mới | AC-18 |
| Read-all chuông | `MeNotificationController`, `StudentNotificationQuery` | Chủ dự kiến tùy chọn; lệch trả 409 | AC-18 |
| Proxy web | `packages/web-kit/src/proxy.ts`, `session-refresh.ts` | Luồng đi thẳng; refresh lỗi tạm trả 503; giữ `Thi360-Principal`; khai báo loại tin và chủ dự kiến tới backend | AC-26, AC-32 |
| Client web dùng chung | `packages/api-client/src`: mở luồng bằng `fetch`, kiểm chủ trên mọi phản hồi, chủ dự kiến read-all. `packages/web-kit`: bộ phân phối, Web Locks + BroadcastChannel, lưới, dự phòng | Mới | R-4, R-5 |
| Lỗi chung hai web | `apps/web-admin/src/lib/api/query-client.ts`, `apps/web-admin/src/providers/query-provider.tsx:87-119`, `apps/web-student/src/providers/query-provider.tsx:77-95`, `web-kit/src/client.ts`; màn có nhiều nguồn như `wa/dashboard/operations-queue.tsx` (#28), `wa/support/notifications.tsx` (#27); hai danh sách `wa/support/queue.tsx`, `wa/support/incidents.tsx`; ba chi tiết `wa/support/detail.tsx`, `wa/support/incident.tsx`, `wa/audit/detail.tsx` và nhãn `wa/shell/breadcrumb-leaf.tsx`, `topbar.tsx`; helper lấy mã HTTP dùng chung thay cho `wa/support/shared.tsx` `denied` và `wa/audit/shared.tsx` `getErrorStatus` | Trạng thái từ chối theo nguồn GET (AC-20); 403 tài nguyên tại chỗ; 400 cursor ở hai danh sách bàn hỗ trợ đọc lại trang đầu một lần; không refresh/tải lại/điều hướng, ẩn dữ liệu cũ của nguồn bị từ chối; 503 không dọn phiên | AC-20, AC-32 |
| Nguồn phiên web | web học viên `features/auth/login-view.tsx`, xác minh đăng ký mở phiên (`features/account/register-view.tsx:77-80` → `account/api.ts:109-111`), phiên tùy chọn của trang công khai (`features/session/api.ts:22-47`), `features/session`; web admin `features/session/api.ts:9-15` (GET `/me`), `:18-24` (refresh), `:26-38` (đăng xuất), `session-provider.tsx` | Mở phiên thành công (đăng nhập hoặc xác minh đăng ký) phát tín hiệu đổi phiên cùng origin; giá trị chủ lấy từ `/me` của phiên mới (không từ phản hồi POST vừa đặt cookie) trước khi nhận khung hay gửi read-all | AC-18 |
| Web học viên, web admin | các dòng ở Phụ lục A | Nghe tín hiệu, lưới, dự phòng | R-4, R-5 |
| Android | `core/network` (SSE OkHttp, `TokenAuthenticator`, so chủ), `core/session/SessionManager.kt` (lỗi tạm; lấy chủ khi khôi phục), bộ phân phối, chuông nhận push; nơi áp kết quả read-all `NotificationBellViewModel.kt:203-225` | Như trên | R-4, R-5, AC-27, AC-31, AC-32 |
| iOS | `Core/Network` (SSE qua middleware, so chủ), `Core/Session/SessionStore.swift` (lấy chủ khi khôi phục), `TokenRefresher.swift`, bộ phân phối; `SupportConversation` HEAD ngay khi có tín hiệu; nơi áp kết quả read-all `Features/Notifications/State/NotificationsViewModel.swift:88-101` | Như trên | R-4, R-5, AC-27, AC-32, D-6 |
| Hợp đồng web | `packages/api-client/openapi.json`, `schema.d.ts` (sinh lại) | Hai API luồng, header, chủ dự kiến, 409 | R-1, AC-18 |
| Hợp đồng mobile | `contracts/mobile/openapi-mobile.json`; `MobileOpenApiExportIT` (+1 path so với nền lúc gộp, cập nhật read-all sao chép); `contracts/mobile/api/index.json`, mẫu lỗi 401/403 của kênh và 409 read-all, mỗi mẫu một IT chứng nhận (`MobileFixtureInventoryTest`, `MobileNotificationFixturesIT`); iOS `Thi360Tests/Session/ContractFixturesTests.swift` thêm operation luồng vào tập `generatedOperationIds` viết tay (Android `ContractFixturesTest.kt` tự dò); read-all của app đi qua `NotificationRepository.kt:41` và `NotificationsAPI.swift:143` | 200 dạng luồng kiểm bằng khung thật; kiểm sinh/đọc trên hai app, không commit mã sinh | R-1 |
| Tương thích | app 1.0.0, web chưa cập nhật | Không khai báo loại mới, không gửi chủ dự kiến, không mở SSE vẫn như trước | §9 |
| nginx, bộ đo | nginx demo; `perf/stack/nginx.conf`, `docker-compose.perf.yml` (thêm web admin, định tuyến qua hai chặng); `perf/` kịch bản trình duyệt hai web và cấu hình phối cảnh | Luồng đi thẳng; đo AC-23, AC-24, AC-26 | R-6 |

## 8. Data and migration

Không có bảng mới. Suất và pub/sub ở Redis, có hạn sống. Chưa có production; không thiết kế chuyển đổi dữ liệu cũ.

## 9. Non-functional requirements

| Kind | Requirement | How it is checked |
| --- | --- | --- |
| Quyền riêng tư | Khung chỉ có chủ đề và một khóa (AC-4); tín hiệu có khóa chỉ tới người đọc được khóa đó (AC-6, AC-29); `Thi360-Principal` không lộ ID | IT ma trận: chủ đề học viên chỉ tới chủ; NOTE và tệp NOTE, phiếu SYSTEM không tới học viên; nháp chưa gắn chỉ tới người tải; lô, kiểm đề theo quyền GET; nhân viên thiếu quyền chủ đề không khóa không nhận |
| Đầy đủ điểm phát | AC-5, AC-33 | Test quét + IT từng chủ đề |
| Hiệu năng | AC-23…AC-25 | Bộ đo + IT |
| Độ tin cậy | AC-10, AC-11, AC-17, AC-19…AC-22, AC-30 | IT ngắt Redis, ngắt kênh. e2e: kênh chỉ còn `ping` qua hạn 120/300 giây; nền ở 119 giây, kết quả ở 120, hiện sau 120 khi `ready` chậm; GET đầu 503/treo/404, 403 tại chỗ không chuyển trang; kênh lỗi liên tục; tab giữ kênh treo, lỗi sau khi tab mới gia nhập, rời trang; read-all giữ 204 trong khi tin mới làm số lên 1 rồi thả 204 cũ: huy hiệu còn 1, tin mới còn chưa đọc (web, Android, iOS); #21 và #22–23 nhận tín hiệu khi GET cuối đang bay trả trạng thái cũ: đúng một lượt bù, không tín hiệu thì không thêm GET |
| Bảo mật | AC-1…AC-3, AC-12, AC-18, AC-32 | IT 401/403 theo từng nhóm một quyền, `MANAGE` không quyền liên quan, platform admin; thu hồi phiên, phiên bị đăng nhập mới đẩy ra, mất tư cách: kênh đóng ở `ping` kế; hết access; refresh 503/mất mạng rồi hồi phục trên ba đường; hai origin A → B khi luồng A còn phát; app có `accountId` thiếu giá trị chủ, offline rồi online; chi tiết phiếu, sự cố, nhật ký 200 → 404 (mất phạm vi) → 503 → 200: thân, mã, nhãn điều hướng không hiện lại giữa 404 và 200, đối chứng 200 → 503 vẫn giữ dữ liệu; lịch sử phiếu 404 → lượt đó đọc lại phiếu 503 → lượt sau phiếu 200 nhưng lịch sử vẫn 404: phiếu hiện chỉ đọc (`editable` ẩn), lịch sử cũ không hiện, chỉ hiện khi chính GET lịch sử trả 200; GET phiếu 200 rồi `/messages` 404 (phiếu vừa chuyển ra ngoài phạm vi) → lượt sau GET phiếu 503: thân, mã, nhãn và thao tác của P ẩn ngay ở 404 và vẫn ẩn sau 503; lượt đọc mới của cổng thành công thì hiện dữ liệu mới, tin nhắn chỉ hiện khi chính `/messages` trả 200; chi tiết nhật ký nhận `AuditHttpError(404)` (hoặc phản hồi HTTP 404 thật): nhãn hành động biến mất ngay, vẫn ẩn qua 503, chỉ hiện lại từ 200 mới; mở kênh khi `exp` vừa qua 5 giây trả 401 và app refresh, chỉ một luồng khỏe; xác minh đăng ký ở tab khác làm tab cũ và trang công khai nạp phiên mới |
| Giới hạn | AC-13, AC-30 | IT 10/11 suất bằng kết nối độc lập dùng chung một phiên hợp lệ; tách ca nhiều tab cùng origin dùng một luồng |
| Tương thích | Client cũ không bị ảnh hưởng | Test hợp đồng + IT gọi API cũ |

## 10. Decisions

| ID | Decision | Decided by, when | In their words | Supersedes |
| --- | --- | --- | --- | --- |
| D-1 | Làm SSE ngay đợt này, lỗi thì quay về poll | Người dùng, 2026-12-13 | "ok làm SSE luôn đợt này. nếu SSE lỗi thì fallback polling." | — |
| D-2 | Áp cho mọi chỗ đang poll, bốn ứng dụng | Người dùng, 2026-12-13 | "tất cả những chỗ nào đang dùng polling thì thêm sse vào" — "cả web và app, web admin và học viên" | Chỉ chuông web (R-11 nháp) |
| D-3 | Không làm Web Push | Người dùng, 2026-12-13 | "à thế thì k cần. t tưởng là làm cái real time cho cái quả chuông trên web" | — |
| D-4 | Tách issue UNI-3292, cook cùng đợt UNI-3290 | Claude, 2026-12-13 | — | — |
| D-5 | Kênh khỏe: cập nhật ngay khi có tín hiệu, poll nhanh hơn 60 giây giãn thành 60 giây; kênh không khỏe: poll chu kỳ cũ, chạy ngay; điều kiện dừng, thời hạn, trần lượt, mốc client giữ nguyên | Người dùng, 2026-12-13 | Chọn "Giữ poll chậm 60s làm lưới an toàn" | "Kênh khỏe thì tắt poll" (v1) |
| D-6 | iOS #24 giữ poll 15 giây; iOS #25 giữ HEAD 5 giây và HEAD ngay khi có tín hiệu thu hồi | Người dùng, 2026-12-13 | "ok đồng ý cả hai, giữ như đề xuất" | Chủ đề `support.intake` (v1) |
| D-7 | Web mở luồng bằng `fetch` đọc theo luồng trong `packages/api-client`, không dùng `EventSource` | Điều phối, 2026-12-13 (S2-01) | — | `EventSource` (v1, v2) |
| D-8 | Thu gọn: dựa vào lưới an toàn và kiểm ở `ping` cho ca hiếm, ghi rõ giới hạn; điểm phát theo quy tắc bảng nguồn kèm test quét | Điều phối, 2026-12-13 (vòng 3) | — | Danh sách điểm ghi, `admin.session`, xét trước/sau từng tài nguyên (v3) |
| D-9 | Bỏ #33, #34 khỏi đợt này (giữ poll 15 giây). Chủ đề nhân viên chỉ lọc theo quyền; `desk.tickets` ≤ 8 giây, `ops.queues`/`audit.feed` ≤ 18 giây; 10 suất mỗi tài khoản | Người dùng, 2026-12-13 | "Đồng ý bỏ 2 chỗ"; "Đồng ý" | §11 v4 |

## 11. Assumptions to confirm

Không còn. Các mặc định của v4 đã được người dùng duyệt (D-9).

## 12. Open questions

Không có.

## Phụ lục A. Các chỗ poll trong phạm vi

Viết tắt: `ws/` = `apps/web-student/src/features/`, `wa/` = `apps/web-admin/src/features/`, `and/` = `apps/android/app/src/main/java/vn/unicom/thi360/`, `ios/` = `apps/ios/Thi360/`. API có tiền tố `/api/v1`. Số dòng là khóa truy vết; dòng 35 là nhánh của 8–10. Điểm phát không liệt kê ở đây mà theo quy tắc AC-5 và danh mục AC-33.

| # | Ứng dụng | Chỗ poll | API | Chu kỳ hôm nay, điều kiện dừng | Kênh khỏe | Chủ đề |
| --- | --- | --- | --- | --- | --- | --- |
| 1 | web HV | `ws/attempt-prepare/preparing-screen.tsx:145-208` (`prepare-view.tsx:308`, `attempt-player.tsx:2618`) | GET `/me/attempts/{id}` | 1 giây, 5 giây sau 90 giây; dừng khi khác STARTING; ABORTED riêng; vẫn poll khi ẩn | 60 giây | `attempt` |
| 2 | Android | `and/feature/prepare/waiting/WaitingPoller.kt:18-20, 99-167` | như 1 | như 1, foreground | 60 giây | `attempt` |
| 3 | iOS | `ios/Features/Prepare/Waiting/WaitingPoller.swift:30-32, 120-188` | như 1 | như 1, scene active | 60 giây | `attempt` |
| 4 | web HV | `ws/attempt-player/attempt-player.tsx:1851-1861` | như 1 | 1,5 giây khi phần đang sinh; vẫn poll khi ẩn | 60 giây | `attempt` |
| 5 | web HV | `ws/attempt-player/attempt-player.tsx:1875-1886, 1908-1938` | như 1 | quá hạn chọn: 0,5 giây rồi hẹn 2 giây từ tick kiểm kế tiếp; mốc và lý do do server quyết định: hết hạn chọn đóng **bài** (CHOICE_TIMEOUT) khi hạn chọn sớm hơn hạn chung; SHARED trùng hạn hoặc hạn chung trước thì TIME_UP; PER_PART hết giờ phần có thể mở phần kế | 60 giây + mốc client | `attempt` |
| 6 | Android | `and/feature/attemptengine/PartPolling.kt:38-73` (`AttemptEngine.kt:866-871`) | như 1 | 1,5 giây khi sinh; quá hạn chọn ngủ 0,5 giây rồi lặp 2 giây sau lời gọi | 60 giây + mốc client | `attempt` |
| 7 | iOS | `ios/Features/AttemptEngine/PartPolling.swift:5-7, 62-90` (`AttemptEngine.swift:1221-1230, 1377-1402`) | như 1 | như 6 | 60 giây + mốc client | `attempt` |
| 8 | web HV | `ws/attempt-result/use-attempt-result-query.ts:22-39, 64-77, 129-147` (`attempt-submitted-view.tsx:271`, `result-view.tsx:581`) | GET `/me/attempts/{id}/result` | GRADING 3 giây/120 giây (ẩn hủy hẹn, hiện đặt lại 120); nháp AI 5 giây/120 giây rồi 60 giây; chờ duyệt, phúc khảo 60 giây | 60 giây; nợ bù AC-17 | `attempt` |
| 9 | Android | `and/feature/result/GradingPoller.kt:29-42, 199-246, 309-365` | như 8 | GRADING 3/120, kiểm hạn khi về foreground; nháp AI nhanh chỉ khi `!regrading`. Màn vừa nộp (`ClosedGradingController.kt:73-81`) chỉ theo GRADING, không có nhánh #35 | như 8 | `attempt` |
| 10 | iOS | `ios/Features/Result/State/GradingPoller.swift:22-67, 178-202, 292-375` | như 8 | như 9; màn vừa nộp `ClosedGradingViewModel.swift:103-125, 223-239` chỉ theo GRADING | như 8 | `attempt` |
| 11 | web HV | `ws/attempt-review/explanations.ts:19, 31-32, 212-222` | GET `/me/attempts/{id}/ai-explanations` | 2 giây khi còn mục đang sinh | 60 giây | `attempt` |
| 12 | Android | `and/feature/result/review/ReviewViewModel.kt:247, 360-370` | như 11 | như 11 | 60 giây | `attempt` |
| 13 | iOS | `ios/Features/Result/Review/ReviewViewModel.swift:39, 420-451` | như 11 | 2 giây × 150 lượt (không tự gán `.timeout`); 5 lỗi liên tiếp báo lỗi dịch vụ | 60 giây; trần 300 giây | `attempt` |
| 14 | web HV | `ws/practice-analysis/use-commentary.ts:24, 106-114` | GET `/me/practice-analysis/commentary` | 2 giây khi đang sinh | 60 giây | `practice.commentary` |
| 15 | Android | `and/feature/analysis/AnalysisViewModel.kt:435-476, 527` | như 14 | 2 giây; GET lỗi thì dừng | 60 giây | `practice.commentary` |
| 16 | iOS | `ios/Features/Analysis/State/AnalysisViewModel.swift:51, 535-643` | như 14 | 2 giây × 150 rồi `.timeout`; 5 lỗi liên tiếp dừng với `.providerUnavailable`, giữ bản trước | 60 giây; trần 300 giây | `practice.commentary` |
| 17 | web HV | `ws/notifications/use-unread-count.ts:28-50` (`notification-bell.tsx:59-78, 115-142`) | GET `/me/notifications/unread-count`; danh sách `/me/notifications` khi mở | 60 giây khi hiện | 60 giây, AC-31 | `learner.bell` |
| 18 | Android | `and/feature/notifications/NotificationBellViewModel.kt:93-101, 291` | GET `/me/notifications/unread-count` | 60 giây, foreground; chỉ tải số | 60 giây; push là lý do đồng bộ | `learner.bell` |
| 19 | iOS | `ios/Features/Notifications/State/NotificationBellModel.swift:30, 61-83, 128-143` | như 18 | 60 giây, active; chỉ tải số | như 18 | `learner.bell` |
| 20 | web HV | `ws/support/thread.tsx:26, 132-156` | GET `/me/support/tickets/{id}`, `/messages` | 5 giây khi hiện | 60 giây | `support.thread` |
| 21 | web HV | `ws/checkout/checkout-result-view.tsx:37-38, 50-52, 168-221` | GET `/me/orders/{code}` | 2 giây khi chờ, quá 60 giây báo hết chờ (không GET ở giây 60); vẫn poll khi ẩn | lịch cũ + tín hiệu (AC-17) | `order.status` |
| 22 | Android | `and/feature/support/SupportEditor.kt:151-178` | GET `/me/support/uploads/{messageKey}/{fileKey}` | 1,5 → 3 → 5 → 8 giây rồi dừng; 404 trả null, không đưa lại vào vòng | lịch cũ + tín hiệu | `support.upload` |
| 23 | iOS | `ios/Features/Support/SupportEditor.swift:534-563` | như 22 | như 22; 404 trả nil nhưng giữ tệp cho nhịp sau | lịch cũ + tín hiệu | `support.upload` |
| 25 | iOS | `ios/Features/Support/SupportConversation.swift:150-182` | HEAD `/me/support/files/{id}/content` | 5 giây khi xem tệp; đóng khi HEAD từ chối/lỗi, nền, đổi người | 5 giây (D-6) + HEAD ngay khi có tín hiệu | `support.upload` |
| 26 | web admin | `wa/support/shared.tsx:46-51` (queue:666, detail:247 và :1858, incidents:641, incident:321, profile-entry:8, ticket-return:16) | `/admin/support/tickets/search`, `/tickets/{id}`, `/messages`, `/history`, `/refund-clock`, `/incidents`, `/incidents/{id}` | 4 giây khi hiện, không dừng theo trạng thái | 60 giây | `desk.tickets` |
| 27 | web admin | `wa/support/notifications.tsx:14, 33-55, 100-106` | `/admin/support/tickets/search` (`filterVersion:1`, NEW, `size=1`); tăng thì invalidate hàng phiếu nếu đang ở đó, nơi khác hiện toast | 60 giây khi hiện; `SUPPORT.VIEW` và mục desk | 60 giây | `desk.tickets` |
| 28 | web admin | `wa/dashboard/operations-queue.tsx:13-32, 42-64` | `/admin/orders/attention`, `/admin/grading/items/counts`, `/admin/grading/items` (WAITING, `page:0, size:1`, chỉ khi `waiting > 0`) | 60 giây | 60 giây | `ops.queues` |
| 29 | web admin | `wa/dashboard/pending-cases.tsx:15-17, 30-40` | `/admin/grading/items` hoặc `/admin/orders?attention=…` (5 dòng) | 60 giây | 60 giây | `ops.queues` |
| 30 | web admin | `wa/bulk-import/components/bulk-import-batch-view.tsx:57, 205-210` | GET `/admin/import-batches/{id}` | 2 giây khi `UPLOADED`, `CONFIRMED` hoặc `PROCESSING` (`wa/bulk-import/utils.ts:175-176`) | 60 giây | `admin.import-batch` |
| 31 | web admin | `wa/exams/review-queries.ts:75, 151-164` | GET `/admin/exams/{examId}/check/runs/{runId}` | 2 giây khi RUNNING; dừng DONE/FAILED/lỗi; 404 không thử lại; tối đa hai lần thử lại | 60 giây | `admin.exam-check` |
| 32 | web admin | `wa/audit/shared.tsx:11-17` (search:316, trace:304, detail:60, event-fields:39) | `/admin/audit-events`, `/{id}`, `/{id}/chain` | 15 giây, không dừng | 60 giây | `audit.feed` |
| 35 | (nhánh 8–10) | `essayAiPending` | `/result` | 5 giây/120 giây, sau đó 60 giây nếu còn chờ duyệt | như 8 | `attempt` |

Giữ poll như hôm nay, không nghe kênh: #24 iOS `ios/Shell/Routes/SupportRoutes.swift:102-123` (`intake-state` 15 giây, D-6); #33 `wa/audit/shared.tsx:90-94` (`/me` 15 giây) và #34 `wa/session/session-provider.tsx:37-52` (`/admin/operations/entries` 15 giây) theo D-9.

Không phải poll trạng thái: heartbeat phiên làm bài, tiến độ audio, đồng hồ xuất báo cáo, đổi khóa khi sang ngày, đồng hồ phía client, debounce, thử lại, nút tải thủ công.

## Review log

| Round | Date | Reviewer / Panel | Blocking | Should fix | Minor | Rejected (with reason) | Report |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | 2026-12-13 | omp gptrelay gpt-6.3-astra | 10 | 9 | 1 | Bác một phần S1-05 (header nền tảng qua proxy): web không poll `intake-state`, iOS giữ poll (D-6) | `.thi360-dev/push/reviews/s1-report.md` |
| 2 | 2026-12-13 | omp gptrelay gpt-6.3-astra | 5 | 9 | 2 | 0 | `.thi360-dev/push/reviews/s2-report.md` |
| 3 | 2026-12-13 | omp gptrelay gpt-6.3-astra | 4 | 10 | 2 | 0 bác; S2-17, S2-18 xử lý bằng cách bỏ `admin.session` (D-8, §11) thay vì sửa mốc phát | `.thi360-dev/push/reviews/s3-report.md` |
| 4 | 2026-12-13 | omp gptrelay gpt-6.3-astra | 2 | 7 | 2 | 0 | `.thi360-dev/push/reviews/s4-report.md` |
| 5 | 2026-12-13 | omp gptrelay gpt-6.3-astra | 1 | 6 | 1 | 0 | `.thi360-dev/push/reviews/s5-report.md` |
| 6 | 2026-12-13 | omp gptrelay gpt-6.3-astra | 1 | 4 | 3 | 0 | `.thi360-dev/push/reviews/s6-report.md` |
| 7 | 2026-12-13 | omp gptrelay gpt-6.3-astra | 1 | 1 | 0 | 0 | `.thi360-dev/push/reviews/s7-report.md` |
| 8 | 2026-12-13 | omp gptrelay gpt-6.3-astra | 1 | 0 | 0 | 0 | `.thi360-dev/push/reviews/s8-report.md` |
| 9 | 2026-12-13 | omp gptrelay gpt-6.3-astra | — | — | — | — | `.thi360-dev/push/reviews/s9-report.md` |

### Xử lý review vòng 1 (v2)

| Finding | Xử lý |
| --- | --- |
| S1-01 | AC-2 `MANAGE` + `anyOf` quyền đọc; giữ coverage test |
| S1-02 | AC-6 theo quyền đọc của GET, không ngoại lệ người tạo |
| S1-03 | v2: AC-28 không khóa cho bên mất quyền. v4: chủ đề desk không khóa (AC-6) |
| S1-04 | AC-29 |
| S1-05 | Bỏ `support.intake`; #24 giữ poll (D-6) |
| S1-06, S1-07 | Lưới an toàn (D-5), AC-11 |
| S1-08 | v2 bổ sung điểm ghi. v4: quy tắc bảng nguồn + test quét (AC-5, AC-33) |
| S1-09 | AC-19 bật poll ngay; AC-20 phân loại bằng lượt đọc thường |
| S1-10 | AC-18 `Thi360-Principal` |
| S1-11 | AC-32 |
| S1-12 | AC-12 hạn access; bộ hẹn giờ trong module |
| S1-13 | AC-31 |
| S1-14 | AC-16, AC-17; app đóng khi nền |
| S1-15 | AC-16 đăng ký trước khi đọc; AC-7 gửi cuối |
| S1-16 | v2 bổ sung. v4: thuộc quy tắc bảng nguồn |
| S1-17 | AC-23, AC-24 |
| S1-18 | AC-30 một luồng mỗi origin; IT 10/11 riêng |
| S1-19 | §7 hợp đồng mobile, SPI |
| S1-20 | Sửa số đếm, tham chiếu |

### Xử lý review vòng 2 (v3)

| Finding | Xử lý |
| --- | --- |
| S2-01 | D-7 `fetch` theo luồng; kiểm chủ trước khung; tab theo chỉ nhận khung khớp chủ |
| S2-02, S2-03 | v3: xét trước/sau từng tài nguyên, hợp trước/sau. v4: thay bằng chủ đề không khóa lọc theo quyền (AC-6) |
| S2-04 | v3 bổ sung điểm ghi. v4: quy tắc bảng nguồn |
| S2-05 | AC-24 phối cảnh cố định, tổng từng ca |
| S2-06 | AC-20 403 tại chỗ (v4 mở rộng sang web học viên) |
| S2-07 | AC-32 thêm `Offline` |
| S2-08 | AC-30 hạn im theo từng tab |
| S2-09 | AC-15, AC-19 trước `ready` giữ lịch cũ; nối không dời hẹn giờ |
| S2-10 | AC-17 hạn tính như hôm nay; v4 rút gọn |
| S2-11 | AC-16 nghe theo chủ đề/khóa/`messageKey` |
| S2-12 | v3 mốc `admin.session`. v4: bỏ `admin.session`, dựa vào kiểm ở `ping` (AC-12) |
| S2-13 | AC-23 bài đo web admin; §7 bộ đo |
| S2-14 | AC-31 push là lý do đồng bộ của app |
| S2-15, S2-16 | Phụ lục A; §7 cấu hình khóa, đường dẫn, hợp đồng |

### Xử lý review vòng 3 (v4)

| Finding | Kiểm trên code | Xử lý |
| --- | --- | --- |
| S2-17 | Đúng: `OperationsScopeAdministration` không gọi `evictAll`; `evictAll` có thể lùi qua outbox | Bỏ `admin.session` (đề xuất §11). AC-6 lọc lúc gửi theo cùng nguồn quyền mà GET dùng, nên kênh và GET đổi cùng lúc; AC-12 ghi giới hạn |
| S2-18 | Đúng: ngoài nhật ký, `/me` chỉ có `staleTime` | Không hứa hơn hôm nay: GET của màn (lưới 60 giây) trả dữ liệu mới hoặc 403 tại chỗ; phiên mất thì kênh đóng ở `ping` kế (AC-12, AC-11) |
| S2-19 | Đúng: `QueryDrClaimRepository` đổi CREATED → UNKNOWN; `FulfillmentService:153-165`, `LateSuccessReviewService`, `RefundService:376-382` | Quy tắc bảng nguồn `commerce.purchase_order`, `payment`, `refund` (AC-5) + test quét (AC-33); cập nhật lô phát theo khóa thực sự đổi |
| S2-20 | Đúng: phạm vi nhật ký theo sự cố liên kết | `audit.feed` không khóa lọc theo `AUDIT_VIEW`, không theo phạm vi (AC-6); thay đổi phạm vi không kèm bản ghi mới nằm trong giới hạn AC-11 |
| S2-21 | Đúng: chi tiết sự cố hiện trạng thái phiếu liên kết; đồng hồ cấp quyền đọc từ đơn | Mọi bảng `support.*` phát `desk.tickets` không khóa, mọi màn desk nghe theo chủ đề; dữ liệu phụ từ module khác theo lưới (AC-11) |
| S2-22 | Hợp lý | AC-30: tab giữ kênh phát trạng thái khi đổi; tab mới hỏi trạng thái và tuổi khung, không coi là `ready`; hết màn nghe thì nhả khóa |
| S2-23 | Đúng: `GradingPoller.kt:218-220` chuyển thẳng hết giờ | AC-17 nợ bù theo việc đã giãn lịch, không theo `ready` |
| S2-24 | Đúng: `web-student/providers/query-provider.tsx` chuyển mọi 403 | AC-20 áp cho cả hai web; giữ đường chung cho mất tư cách thật |
| S2-25 | Đúng: hai app bỏ qua `/me` khi có `accountId` | AC-18 lấy giá trị chủ từ `/me` khi thiếu, offline không xóa phiên; §7 thêm `SessionStore.swift`, `SessionManager.kt` |
| S2-26 | Hợp lý | AC-17: hạn ≤ 60 giây giữ lịch cũ (không quy đổi); trần AI 300 giây từ lúc bắt đầu, lỗi đếm trên lượt đọc thật, đổi chế độ không cấp lại hạn |
| S2-27 | Hợp lý | AC-23: tạm dừng worker tới khi đủ 200 trang GRADING; lượt chạy thiếu điều kiện là không hợp lệ; desk đo theo cặp (phiếu, tab) trên trang đầu |
| S2-28 | Đúng: danh sách chuông và invalidate #27 không ở cột API cũ | AC-24 đếm mọi lượt đọc do màn gây ra từ trước khi mở tab; ghi mốc công việc hữu hạn; báo số kết nối riêng |
| S2-29 | Đúng: tạo phiên có thể đẩy phiên cũ (`SessionStore:67-74`) | AC-12 kiểm ở `ping` đóng kênh của phiên bị đẩy ra (≤ khoảng 25 giây); IT 10/11 dùng một phiên |
| S2-30 | Đúng: proxy chỉ chuyển header trong danh sách | AC-26 bất biến khai báo loại tin và chủ dự kiến tới backend; §7 mỗi mẫu lỗi một IT chứng nhận |
| S2-31 | Đúng | Phụ lục A sửa #5–7, #20 (bỏ neo đọc), #26 |
| S2-32 | Hợp lý | AC-11 giới hạn lời hứa vào màn đang theo dõi, đang hiện, GET thành công; §5 dẫn "khỏe" về AC-15 |

### Xử lý review vòng 4 (v5)

| Finding | Kiểm trên code | Xử lý |
| --- | --- | --- |
| S4-01 | Đúng: `operations-queue.tsx` dựng dòng từ `attention.data` dù lần sau lỗi | AC-20: 403 tài nguyên ẩn dữ liệu cũ của chính nguồn bị từ chối, nguồn khác vẫn cập nhật; §7 thêm #27, #28 |
| S4-02 | Đúng: khóa theo lớp không bắt được câu ghi mới trong lớp cũ; có 27 phương thức `@Modifying` | AC-33: đơn vị là điểm ghi (lớp, phương thức, bảng, loại) có đếm số lần; tính `@Modifying`; fixture âm phải đỏ; quét chứng minh khai báo, IT chứng minh phát |
| S4-03 | Đúng: `COMPENSATED` lưu ở `attempt.attempt_event`, `AttemptResultService:203` đọc | AC-5 thêm `attempt_event` chỉ loại `COMPENSATED` |
| S4-04 | Đúng: giữ tệp chỉ ghi `evidence_hold`; HEAD bị từ chối khi giữ hoặc ẩn | AC-5 thêm `evidence_hold`, `message` cho `support.upload`; AC-29 lọc theo quyền đọc phiếu |
| S4-05 | Đúng: `exam_check_run` upsert theo `exam_id`, id mới mỗi lần | AC-5 chỉ `exam_check_job`, khóa = id job; `exam_check_run` vào danh sách "không phát"; Phụ lục A #31 |
| S4-06 | Đúng: iOS ngủ 2 giây rồi chờ GET mỗi vòng | AC-17: chưa giãn giữ 150 lượt, đã giãn dùng mốc 300 giây; AC-11 "giữ lịch cũ" chỉ cho #21–23 |
| S4-07 | Hợp lý | AC-23 thêm mẫu p95 riêng cho `ops.queues`, `audit.feed` trên các tab của AC-24 |
| S4-08 | — | Người dùng duyệt bỏ #33, #34 (D-9) |
| S4-09 | Hợp lý | AC-19 lịch nối web theo điều kiện "có tab hiện" của origin; AC-21 `evicted` cần cạnh ẩn → hiện sau sự kiện |
| S4-10 | Đúng | Phụ lục A #9–10, #18–19, #27, #28, #30 |
| S4-11 | Đúng | §7 dẫn `api.ts:9-15`, `:18-24`, `:26-38`; hai `query-provider.tsx`; AC-20 403 tài nguyên không refresh, không tải lại |

### Xử lý review vòng 5 (v6)

| Finding | Kiểm trên code | Xử lý |
| --- | --- | --- |
| S5-01 | Đúng: cursor sai phạm vi ném `TicketWorkflow.invalid()` → 400; `shared.tsx` `denied` chỉ coi 401/403/404 là từ chối | AC-20: ở hai danh sách #26, 400 với cursor thì ngừng hiện trang cũ, bỏ cursor, đọc trang đầu một lần, lỗi tiếp thì báo tại chỗ. Dùng lại nhánh `denied` sẵn có. Không chọn "mỗi tín hiệu về trang đầu" vì tín hiệu desk tới mỗi 5 giây sẽ kéo người đang xem trang 2 về trang 1; không chọn "tải lại mọi trang" vì cursor cũ vẫn lỗi |
| S5-02 | Hợp lý: GET desk và nhật ký kiểm thêm quyền sống ngoài snapshot | AC-6 lọc theo cổng quyền thực tế của GET, thêm kiểm mã quyền hiện hành qua SPI sẵn có; không lọc theo hàng |
| S5-03 | Đúng: `captureOfficialGrade` là `@Query` native gọi hàm ghi; `attempt_item` đổi qua dirty checking | AC-33: danh mục khai báo tay hai dạng này, đếm lời gọi hàm ghi có tên, ca âm cho `captureOfficialGrade`; cam kết cơ học giới hạn ở cú pháp quét |
| S5-04 | Hợp lý | AC-20: quy tắc riêng của màn (#25, #15, #31) đi trước mặc định giữ dữ liệu khi lỗi tạm |
| S5-05 | Hợp lý | AC-23: lần ghi cách nhau ngoài cửa sổ gộp, giá trị phân biệt được, một đợt gộp cố định trước; lịch tạo phiếu không đẩy khỏi trang đầu; đủ 500/100/100 mẫu |
| S5-06 | Đúng: `StorefrontPublicController:107` đặt `public, max-age=60` | AC-18: GET công khai cache được không gắn và không so `Thi360-Principal` |
| S5-07 | Hợp lý | §7 hợp đồng mobile thêm `ContractFixturesTests.swift` (`generatedOperationIds`) và hai nơi gọi read-all của app |
| S5-08 | Đúng | §5, AC-17: #22–23 là lịch ngủ hữu hạn, không phải hạn ≤ 60 giây |

### Xử lý review vòng 6 (v7)

| Finding | Kiểm trên code | Xử lý |
| --- | --- | --- |
| S6-01 | Đúng: phiếu ngoài phạm vi trả 404 (`SupportRecords.missing()`); `denied` chỉ xét lỗi hiện tại. Lỗi có từ trước với poll hôm nay | AC-20: bất biến không dùng lại dữ liệu bị từ chối mở rộng sang 404 che phạm vi ở ba màn chi tiết và nhãn điều hướng; trạng thái từ chối giữ theo khóa tới 2xx; dùng lại `denied`; không đụng 404 nháp tệp; §7 dòng lỗi chung thêm các tệp |
| S6-02 | Đúng: `TwoIssuerJwtDecoder:139` dùng `JwtTimestampValidator` mặc định (dung sai 60 giây) | AC-12: mở kênh với hạn đã qua trả 401 trước suất và `ready`; không đổi dung sai chung |
| S6-03 | Hợp lý | AC-17: #21–23 không phát sinh lượt vì chạm hạn, nhưng tín hiệu đã nhận vẫn được một lượt bù theo AC-16 |
| S6-04 | Đúng: iOS áp `clearUnread()` ở `NotificationsViewModel.swift`, không ở `NotificationBellModel.swift` | AC-31: không áp kết quả read-all cũ lên đồng bộ mới hơn; §7 thêm nơi áp ở Android và iOS; §9 thêm ca |
| S6-05 | Đúng: `verifyRegistration` mở phiên mà không đi qua form đăng nhập | §7 nguồn phiên web thêm xác minh đăng ký và phiên tùy chọn; chủ lấy từ `/me` của phiên mới |
| S6-06 | Đúng: GET trả `answer`, `answerSeq`, `lastPosition` | AC-5: lý do miễn đổi thành "không thay đổi trạng thái mà vòng poll đang chờ"; đóng phần/bài kèm đáp án vẫn phát |
| S6-07 | Hợp lý | AC-23: hai p95 trên đúng 100 cặp mỗi nhóm; đợt gộp báo riêng ngoài p95 |
| S6-08 | Đúng: `AttemptLifecycleService:612-640` | Phụ lục A #5: mốc và lý do do server quyết định, SHARED trùng hạn ưu tiên TIME_UP |

### Xử lý review vòng 7 (v8)

| Finding | Kiểm trên code | Xử lý |
| --- | --- | --- |
| S7-01 | Đúng: chi tiết phiếu bắt 404 của `/history` rồi đọc lại phiếu trong cùng lượt; 503 ở lần đọc lại che mất 404 | AC-20 viết lại thành quy tắc chung theo nguồn GET: trạng thái từ chối ghi ngay tại chính GET bị từ chối, chỉ chính GET đó trả 2xx mới mở lại; cờ `editable` thuộc nguồn lịch sử; §9 thêm ca lịch sử 404 → phiếu 503 → phiếu 200 |
| S7-02 | Đúng: `getAuditTraceEventDetail` ném `AuditHttpError`, `denied` của bàn hỗ trợ chỉ nhận `DeskHttpError` | AC-20: mã HTTP lấy qua helper dùng chung cho mọi loại lỗi client; §7 thay `denied`/`getErrorStatus` bằng helper; §9 thêm ca `AuditHttpError(404)` |

### Xử lý review vòng 8 (v9)

| Finding | Kiểm trên code | Xử lý |
| --- | --- | --- |
| S8-01 | Đúng: GET phiếu và `/messages` cùng gọi `staffTicket(session, id, QueueAction.VIEW)`, ngoài hàng trả 404 | AC-20 thêm nhóm cổng: nguồn cùng cổng quyền trên cùng tài nguyên dùng chung trạng thái từ chối; `/history` (cổng sửa) giữ trạng thái riêng; §9 thêm ca phiếu 200 → `/messages` 404 → phiếu 503 |
