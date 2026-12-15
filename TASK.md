# TASK — Thi 360

- **UNI-3083** · Làm lại màn báo cáo và thao tác xuất CSV. Đã duyệt trên local; Vitest 20/20.

## Đợt tổng hợp: push, SSE, phạm vi vận hành, chuẩn ảnh, phiên bản app (UNI-3290, UNI-3292, UNI-3336, UNI-3337, UNI-3339, UNI-3361)

[Plan v6](docs/plans/2026-12-14-tong-hop.md), G2 duyệt 14/12/2026. Nhánh `integration/tong-hop`; một PR cuối vào `develop`, đóng 16/12/2026: **415/415 điểm**. Full CI chưa chạy, phải xanh trước production 1.1.0.

| Task | UniAI | Sóng | Điểm | Trạng thái | Phạm vi |
|---|---|---:|---:|---|---|
| P1 | UNI-3295 | 1 | 9 | Đã merge |  |
| P2 | UNI-3296 | 1 | 10 | Đã merge |  |
| P3 | UNI-3297 | 1 | 5 | Đã merge |  |
| PD | UNI-3294 | 1 | 4 | Đã merge |  |
| I0 | UNI-3340 | 2 | 3 | Đã merge | Dựng nhánh tích hợp tổng |
| A1 | UNI-3346 | 3 | 13 | Đã merge | Ảnh bìa ở máy chủ: chuẩn hóa, giới hạn mới, vị trí hiển thị |
| A2 | UNI-3347 | 3 | 11 | Đã merge | Ảnh đại diện ở máy chủ: ảnh gốc, vị trí, endpoint mới |
| A3 | UNI-3348 | 3 | 9 | Đã merge | Ô tải ảnh và trình chỉnh vị trí dùng chung (`packages/ui`) |
| O1 | UNI-3341 | 3 | 10 | Đã merge | Nhóm hỗ trợ là bản ghi, nhóm tiếp nhận thay cấu hình |
| O2 | UNI-3342 | 3 | 9 | Đã merge | Quyền `SUPPORT.MANAGE`, quyền mặc định, luật người gán, audit đích người dùng |
| P4 | UNI-3298 | 3 | 8 | Đã merge | Hàng việc push và worker gửi |
| P5 | UNI-3299 | 3 | 9 | Đã merge | API admin "Gửi thông báo" |
| P8 | UNI-3302 | 3 | 4 | Đã merge | Chuông web học viên hiển thị thông báo admin |
| P9 | UNI-3303 | 3 | 10 | Đã merge | App Android: push FCM |
| P10 | UNI-3304 | 3 | 9 | Đã merge | App iOS: push APNs |
| S1 | UNI-3310 | 3 | 12 | Đã merge | Module `realtime` |
| S3 | UNI-3313 | 3 | 7 | Đã merge | Proxy web, luồng `fetch`, so chủ |
| S4 | UNI-3314 | 3 | 9 | Đã merge | Bộ phân phối web |
| SD | UNI-3309 | 3 | 2 | Đã merge | Thiết kế trạng thái từ chối tại chỗ |
| A4 | UNI-3349 | 4 | 7 | Đã merge | Web admin: ô ảnh bìa bài thi và bộ đề |
| A5 | UNI-3350 | 4 | 8 | Đã merge | Ảnh đại diện trên web |
| A6 | UNI-3351 | 4 | 4 | Đã merge | Web học viên: ảnh bìa theo vị trí đã lưu |
| A7 | UNI-3352 | 4 | 8 | Đã merge | Android: trình chỉnh ảnh đại diện |
| A8 | UNI-3353 | 4 | 8 | Đã merge | iOS: trình chỉnh ảnh đại diện |
| O3 | UNI-3343 | 4 | 10 | Đã merge | API quản trị nhóm, phạm vi người dùng, ô chọn; desk trả tên nhóm |
| P6 | UNI-3300 | 4 | 8 | Đã merge | Chạy lần gửi |
| P7 | UNI-3301 | 4 | 7 | Đã merge | Web admin "Gửi thông báo" và nhãn quyền |
| S1H | UNI-3310 | 4 | 0 | Đã merge | Sửa bộ quét EmitCatalogScanner (phát sinh, D-31) |
| S2 | UNI-3312 | 4 | 6 | Đã merge | Header `Thi360-Principal`, read-all có chủ dự kiến |
| S5 | UNI-3315 | 4 | 9 | Đã merge | Điểm phát `attempt`, `ai`, chuông |
| S6 | UNI-3316 | 4 | 8 | Đã merge | Điểm phát hỗ trợ |
| S7 | UNI-3317 | 4 | 6 | Đã merge | Điểm phát đơn, lô nhập, kiểm đề, nhật ký |
| S13 | UNI-3311 | 4 | 2 | Đã merge | Hợp đồng hai luồng: OpenAPI, path mobile, fixture `me-events` |
| X1 | UNI-3339 | 4 | 3 | Đã merge | iOS: hook inspection cho menu tự vẽ (UNI-3339) |
| O4 | UNI-3344 | 5 | 8 | Đã merge | Màn "Nhóm hỗ trợ" và thành viên |
| O5 | UNI-3345 | 5 | 9 | Đã merge | Phạm vi vận hành ở hồ sơ, tên nhóm thay mã, Lịch sử |
| S8 | UNI-3318 | 5 | 10 | Đã merge | Web học viên: nghe tín hiệu, chuông, nguồn phiên |
| S9 | UNI-3319 | 5 | 13 | Đã merge | Web admin: nghe tín hiệu, từ chối tại chỗ |
| S10 | UNI-3320 | 5 | 11 | Đã merge | Android: kênh SSE |
| S11 | UNI-3321 | 5 | 11 | Đã merge | iOS: kênh SSE |
| S12 | UNI-3322 | 6 | 6 | Đã merge | Bộ đo, nginx và bằng chứng đủ chặng |
| QA | UNI-3305,UNI-3323 | 7 | 15 | Đã nghiệm thu | Nghiệm thu đợt |
| X2 | UNI-3355 | 5 | 0 | Đã merge | Web admin: khung tóm tắt trong hộp xác nhận thông báo |
| X3 | UNI-3356 | 5 | 0 | Đã merge | Backend: test tín hiệu ổn định hơn, dọn mã thừa |
| O3R | UNI-3357 | 5 | 0 | Đã merge | Vòng sửa sau review của O3 |
| V1 | UNI-3362 | 3 | 8 | Đã merge | Cổng tương thích hợp đồng trong CI, quy tắc và tài liệu |
| V2 | UNI-3363 | 3 | 7 | Đã merge | Máy chủ: API phiên bản app và đếm bản đang dùng |
| V3 | UNI-3364 | 6 | 10 | Đã merge | Android: gửi phiên bản và chịu dữ liệu lạ |
| V4 | UNI-3365 | 6 | 9 | Đã merge | Android: màn yêu cầu và hộp nhắc cập nhật |
| V5 | UNI-3366 | 6 | 11 | Đã merge | iOS: gửi phiên bản và chịu dữ liệu lạ |
| V6 | UNI-3367 | 6 | 10 | Đã merge | iOS: màn yêu cầu và hộp nhắc cập nhật |
| X4 | UNI-3358,UNI-3359 | 6 | 0 | Đã merge | iOS: ảnh và phiên khi đăng xuất |
| X5 | UNI-3368 | 6 | 0 | Đã merge | Danh sách bài thi: cột Lựa chọn và thời lượng theo phần |
| X6 | UNI-3372 | 6 | 9 | Đã merge | Màn quản trị ngày nghỉ lễ để tính hạn xử lý |
| X7 | UNI-3373 | 6 | 13 | Đã merge | Bỏ luồng ủy nhiệm duyệt và xác nhận tiền hoàn bằng tay |
| X8 | UNI-3374 | 6 | 0 | Đã merge | 15 ca BE-IT đỏ sẵn (mẫu SPT, H-SCA, OpsModuleBootstrapIT) |
| X0 | UNI-3371 | 6 | 0 | Đã merge | Hồ sơ mặc định của 9 kỳ thi vào migration chính |
| X9 | UNI-3375 | 6 | 8 | Đã merge | Quản trị hệ thống quản lý thành viên mọi nhóm hỗ trợ |
| X10 | UNI-3377 | 6 | 0 | Đã merge | Android: hạ nền SSE, 4 lỗi QA Android; test APNs không ổn định |
| X11 | UNI-3378 | 6 | 0 | Đã merge | iOS: đăng xuất khi đang gỡ push, 4 test đỏ sẵn |
| X12 | UNI-3379 | 6 | 0 | Đã merge | Lỗi nhỏ QA lượt 1b và e2e lỗi thời |
| X13 | UNI-3380 | 6 | 0 | Đã merge | Web admin: bỏ UUID ở chi tiết đơn hàng |
| X14 | UNI-3381 | 6 | 0 | Đã merge | Danh mục điểm ghi SSE: thêm lịch ngày nghỉ |
| X15 | UNI-3382 | 6 | 0 | Đã merge | E2E theo giao diện mới của báo cáo và hoàn tiền |
| X16 | UNI-3383 | 6 | 0 | Đã merge | Phát tín hiệu thời gian thực theo lô |

## Vận hành PBI-24–26 · UNI-3010

06/12: **21/24 task, 111/129 điểm** đã đạt local. Ca duyệt/công bố điểm và ca web → Android với hai tài khoản đạt trên cây ghép với `develop` `ee6b8755`. Còn ROLL với JAR nền chưa sửa, IOS (Mac để sau), và nghiệm thu QA liên nền trên bản cuối. Chỉ chạy CI sau đủ 24 task. Bằng chứng và giới hạn.

[Plan 1.3](docs/plans/2026-12-03-van-hanh-pbi-24-26.md) đã duyệt ngày 03/12/2026: 24 task, 7 wave, 129 điểm. Bộ nguồn PBI, đặc tả và thiết kế. Phụ thuộc cứng phải nhập vào nhánh tích hợp trước khi bắt đầu; phụ thuộc mềm chỉ chặn bàn giao. G-MAC chặn nghiệm thu iOS, không chặn viết mã. G-ABI-MAC áp dụng cho lần thay hợp đồng mobile.

| Task | UniAI | Wave | Điểm | Chờ bắt đầu | Chờ bàn giao | Phạm vi |
|---|---|---:|---:|---|---|---|
| CONTRACT | UNI-3015 | 1 | 3 | G2, G3 | — | Chốt hợp đồng, bộ dữ liệu đối chiếu và ranh giới module |
| ACCESS | UNI-3016 | 1 | 5 | G2, G3 | — | Quyền, phạm vi nhóm và thu hồi quyền ở máy chủ; xem [tiến độ](PROGRESS.md) |
| UIBASE | UNI-3017 | 1 | 3 | G2, G3 | CONTRACT, ACCESS | Dùng chung khung điều hướng và thành phần trên cả bốn ứng dụng |
| POLICY | UNI-3018 | 1 | 3 | G2, G3 | CONTRACT, G-ABI-MAC | Chuẩn bị điều kiện mở kênh và hợp đồng cờ phát hành |
| EVENT | UNI-3019 | 2 | 5 | CONTRACT | POLICY | Ghi bằng chứng vận hành vào nhật ký vĩnh viễn |
| SUP | UNI-3020 | 2 | 5 | CONTRACT, ACCESS, POLICY | EVENT, G-ABI-MAC | Lập hồ sơ và tra biên nhận theo đúng chủ |
| MONEY | UNI-3021 | 2 | 8 | CONTRACT, ACCESS, UIBASE | EVENT, SUP | Đối soát một lần thu, quyết định hoàn và khóa cấp lại |
| EXAM | UNI-3022 | 2 | 8 | CONTRACT, ACCESS, UIBASE | EVENT, MONEY, G-ABI-MAC | Xử lý lượt lỗi, duyệt hiệu chỉnh điểm và nối phản hồi AI |
| FILE | UNI-3023 | 3 | 5 | SUP, POLICY, ACCESS, EVENT | G-ABI-MAC | Kiểm tra, cấp quyền đọc và xóa minh chứng |
| FLOW | UNI-3024 | 3 | 8 | SUP, MONEY, EXAM, EVENT, POLICY | FILE | Phân công hồ sơ và tính hạn theo đúng kênh |
| LEDGER | UNI-3025 | 3 | 5 | MONEY, EVENT | — | Chốt người mua, đơn và sổ thu hoàn theo ngày sự kiện |
| METRIC | UNI-3026 | 3 | 5 | SUP, EXAM, MONEY, EVENT | FLOW | Dựng số liệu cấp quyền, thi, kiến thức, AI và hỗ trợ |
| TRACE | UNI-3027 | 3 | 8 | EVENT, ACCESS, MONEY, EXAM, SUP | FLOW, FILE | Tách tìm sự kiện trực tiếp khỏi truy chuỗi hai chiều theo quyền |
| CLIENT | UNI-3028 | 4 | 5 | FILE, FLOW, TRACE | G-ABI-MAC | Bàn giao API thật cho web và hai app |
| REPORT | UNI-3029 | 4 | 5 | LEDGER, METRIC, ACCESS | — | Chốt bộ lọc, phạm vi và mốc đối chiếu của báo cáo |
| WEB | UNI-3030 | 5 | 5 | CLIENT, UIBASE, POLICY | — | Gửi và theo dõi hỗ trợ trong tài khoản học viên |
| ANDROID | UNI-3031 | 5 | 5 | CLIENT, UIBASE, POLICY | — | Hỗ trợ học viên trong điều hướng Compose hiện có |
| IOS | UNI-3032 | 5 | 5 | CLIENT, UIBASE, POLICY | G-MAC | Hỗ trợ học viên trong luồng tài khoản SwiftUI |
| DESK | UNI-3033 | 5 | 5 | CLIENT, UIBASE, FLOW, MONEY, EXAM | — | Tiếp nhận, điều tra và mở đúng nghiệp vụ từ hồ sơ hỗ trợ |
| JOURNAL | UNI-3034 | 5 | 5 | CLIENT, UIBASE, TRACE | — | Tra sự kiện trực tiếp và đọc chuỗi truy vết theo quyền |
| EXPORT | UNI-3035 | 5 | 5 | REPORT, EVENT, ACCESS | — | Tạo và tải CSV theo đúng mốc, người tạo và quyền hiện hành |
| BOARD | UNI-3036 | 6 | 5 | REPORT, EXPORT, CLIENT, UIBASE | — | Đọc tám nhóm số liệu, đối chiếu và xuất cùng mốc |
| ROLL | UNI-3037 | 6 | 5 | EXPORT, DESK, WEB, POLICY | — | Diễn tập nâng cấp, chạy bù và quay lui an toàn |
| QA | UNI-3038 | 7 | 8 | BOARD, ROLL, ANDROID, IOS, JOURNAL | — | Nghiệm thu trên bản mã tích hợp cuối |




- **UNI-3069–UNI-3072** · iOS: bố cục đổi mật khẩu trong ngăn Tài khoản, đồng bộ lưới khi chuyển phần thi, cử chỉ quay lại ở Waiting và Review/Result trên iPad.

- **UNI-3054** · Triển khai dashboard bản 02 với báo cáo thật, hồ sơ đang chờ, bảng tỷ lệ nộp và sổ thu theo ngày; cập nhật menu, header và lề chung của web quản trị.
- **UNI-3052** · Bản mẫu dashboard: giữ menu và header bản 02, dùng nội dung báo cáo của bản trực, bổ sung bảng hồ sơ chờ, tỷ lệ nộp theo kỳ thi và tiền thu theo ngày.

- **UNI-3050** · Landing: đọc giá mới khi mở danh mục/chi tiết ngay sau khi bật hoặc dừng khuyến mãi; làm gọn phần giá và giữ thứ tự thao tác trên thẻ.

- **UNI-3049** · Canvas “Xem cấu trúc” dùng chung cho danh mục TREE: cột theo cấp đã cấu hình, chỉ xếp con của nhánh mở, căn giữa từng cột và quản lý từng nút.

- **UNI-3048** · Web admin: mở dần cây danh mục, quản lý cấu trúc một nhánh và chọn tài khoản theo trang khi gán quyền.

- **UNI-3042** · Bước 1 tạo/sửa bài thi: đưa Phạm vi bài thi lên mục 1, Thông tin chung xuống mục 2.

> Cập nhật: 2026-11-29 · Trạng thái sống nằm trên UniAI (project Thi 360). File này là bản chụp để đọc nhanh trong repo; khi lệch thì UniAI đúng.
> Chi tiết từng task (hợp đồng, thứ tự sóng, trọng số): `docs/plans/2026-11-13-base-port-pbi-01-02.md`. Phụ thuộc trong bảng dưới theo Phần C của plan.

## Dashboard vận hành

- `UNI-2987` — sửa nhật ký dùng tên hoạt động VI/EN, hiển thị người thực hiện và lọc theo tên; đang ở nhánh `fix/UNI-2987-readable-journal`.
- `UNI-2977` — triển khai dashboard quản trị theo thiết kế cuối `UNI-2975`, PR vào develop, bàn giao điều phối sau CI.

## Web học viên

| Issue | Phạm vi | Trạng thái |
|---|---|---|
| UNI-2973 | Triển khai bốn tab học viên theo thiết kế UNI-2970, giữ nguyên landing | in_review |
| UNI-3008 | Tích hợp [landing A đã duyệt](https://share.orca.dev/a/oDkOvHrptAxh) vào trang công khai và bàn giao cho Fable | in_progress |
| UNI-3014 | Gộp landing từ `develop` vào nhánh TSA, giữ TSA là kỳ thứ mười ở web học viên | in_progress |

## Đợt 1 — Port nền + PBI-01 + PBI-02

Issue cha: **UNI-2537** · Thi 360 · Port nền + PBI-01 Tài khoản & phân quyền + PBI-02 Danh mục dùng chung

| Task | Issue | Việc | Phụ thuộc | Trạng thái |
|---|---|---|---|---|
| T01 | UNI-2538 | Nền · Khởi tạo monorepo, CI, môi trường dev (Docker Compose) | — | in_review (đã merge vào `develop` ngày 2026-11-13; người chuyển `done`) |
| T02 | UNI-2539 | Nền · Khung backend modular monolith (Spring Boot, Flyway, OpenAPI, lỗi chuẩn) | T01 | in_review (đã merge vào `integration/dot-1` qua PR #4 ngày 2026-11-13) |
| T03 | UNI-2540 | Nền · Xác thực: Keycloak, đăng nhập/refresh/đăng xuất, phiên, chặn đăng nhập sai | T02 | in_review (đã merge vào `integration/dot-1` qua PR #6 ngày 2026-11-13) |
| T04 | UNI-2541 | PBI-01 · Phân quyền: bảng quyền, vai trò gán quyền, gán vai trò và quyền cho user, người dùng theo quyền, gán hàng loạt (API + engine) | T03 | in_review (đã merge vào `integration/dot-1` qua PR #9 ngày 2026-11-13) |
| T05 | UNI-2542 | Nền · Nhật ký thao tác: bảng chỉ ghi thêm, outbox, worker, API tra cứu | T02 | in_review (đã merge vào `integration/dot-1` qua PR #8 ngày 2026-11-13) |
| T06 | UNI-2543 | Nền · Design system (`packages/ui`) và khung web admin | T01 | in_review (đã merge vào `integration/dot-1` qua PR #5 ngày 2026-11-13) |
| T06b | UNI-2559 | Nền · Tương phản chữ/nền chế độ sáng >= 4,5:1 (con của UNI-2543, ngoài điểm plan) | T06 | in_review (đã merge vào `integration/dot-1` qua PR #7 ngày 2026-11-13) |
| T07 | UNI-2544 | PBI-01 · API quản lý tài khoản | T03, T04, T05 | in_review (đã merge vào `integration/dot-1` qua PR #12 ngày 2026-11-14) |
| T08 | UNI-2545 | PBI-01 · UI phân quyền: một menu bốn tab (Vai trò, Quyền, Người dùng theo quyền, Gán hàng loạt) | T04, T06, T18 | in_review (đã merge vào integration/dot-1, PR #19) |
| T09 | UNI-2546 | PBI-01 · UI quản lý tài khoản | T06, T07, T18 | in_review (đã merge vào integration/dot-1, PR #16) |
| T10 | UNI-2547 | PBI-01 · Lớp học: API + UI | T07, T09 | in_review (đã merge vào integration/dot-1: API PR #15, UI PR #21) |
| T11 | UNI-2548 | PBI-01 · Cấp tài khoản hàng loạt | T07, T10 | in_review (đã merge vào integration/dot-1: backend PR #17, UI PR #22) |
| T12 | UNI-2549 | PBI-01 · Hồ sơ học viên (khung) | T09, T10 | in_review (đã merge vào integration/dot-1, PR #18) |
| T13 | UNI-2550 | PBI-02 · Danh mục: schema, dữ liệu mặc định, API nhóm và giá trị, API lựa chọn | T04, T05 | in_review (đã merge vào `integration/dot-1` qua PR #10 ngày 2026-11-14) |
| T14 | UNI-2551 | PBI-02 · Mã tổ hợp có phiên bản, nơi đang dùng, quy tắc ngừng và xóa | T13 | in_review (đã merge vào `integration/dot-1` qua PR #14 ngày 2026-11-14) |
| T15 | UNI-2552 | PBI-02 · UI Cấu hình chung | T06, T13, T14, T18 | in_review (đã merge vào integration/dot-1: PR #23) |
| T17 | UNI-2555 | Nền · Tùy chỉnh giao diện toàn hệ thống (mục trong menu chính, port từ reap) | T04, T05, T06 | in_review (đã merge vào `integration/dot-1` qua PR #11 ngày 2026-11-14) |
| T18 | UNI-2556 | Nền · Đăng nhập một nơi (SSO) và điều hướng theo vai trò | T03, T04, T06 | in_review (đã merge vào `integration/dot-1` qua PR #13 ngày 2026-11-14) |
| T19 | UNI-2561 | Nền · Đa ngôn ngữ (tiếng Việt mặc định, thêm tiếng Anh) và chế độ sáng/tối theo từng người; hai nút ở thanh trên cùng | T17, T18 | in_review (đã merge vào integration/dot-1, PR #20) |
| T16 | UNI-2553 | Kiểm thử nghiệm thu nền, PBI-01 và kiểm thử bảo mật gọi thẳng API | T02–T15, T17, T18, T19 | in_review (đã merge vào integration/dot-1: PR #24) |

### Việc phát sinh sau đợt 1 (2026-11-14)

Không thuộc điểm của plan đợt 1; mỗi việc một issue con của UNI-2537 và một PR vào `develop`.

| Issue | Việc | PR | Trạng thái |
|---|---|---|---|
| UNI-2574 | Lỗi · Hết hạn access token: trang bị tải lại hoặc về trang đăng nhập thay vì tự làm mới phiên | #26 | in_review |
| UNI-2577 | Lỗi · Danh sách bị nhảy khi đổi bộ lọc | #28 | in_review |
| UNI-2578 | Hộp thoại Tạo tài khoản: bố cục hai cột, hiện đủ trong một khung | #27 | in_review |
| UNI-2576 | Đổi đường dẫn trang của hai web sang tiếng Anh (chồng lên ba PR trên) | #29 | in_review |
| UNI-2598 | Danh sách tài khoản: thêm cột Lớp theo bản vẽ | #38, #39 | in_review |

## Đợt 2 — Mockup web admin PBI-03 + PBI-04 (dữ liệu mẫu)

Issue cha: **UNI-2590** · Mockup web admin PBI-03 Ngân hàng câu hỏi và PBI-04 Bài thi, chạy trên dữ liệu mẫu, chưa nối backend. Bản vẽ: `docs/design/dot-2/`. Quy ước: `DESIGN.md` mục 5.14. Bật bằng `NEXT_PUBLIC_THI360_CONTENT_MOCK` (dev mặc định bật, bản build mặc định tắt).

| Mã | Issue | Việc | Trạng thái |
|---|---|---|---|
| Nền | UNI-2591 | Lớp dữ liệu mẫu, menu Nội dung, kiểu dữ liệu, khung trang soạn bài thi, `ChonKienThuc` | in_review |
| A | UNI-2592 | `/questions`: danh sách, bộ lọc, chọn kiến thức, kiểm tra sẵn sàng, ngừng sử dụng | in_review |
| B | UNI-2593 | Soạn câu hỏi theo 6 dạng, chi tiết, nơi đang dùng, lịch sử phiên bản | in_review |
| C | UNI-2594 | `/questions/import`: nhập câu hỏi từ tệp, bốn bước | in_review |
| D | UNI-2595 | `/exams`, trang Tạo bài thi `/exams/new`, Thông tin chung, Cấu trúc và tổ hợp | in_review |
| E | UNI-2596 | Kiểm tra, xem trước, phiên bản, công bố bài thi | in_review |

Khi có backend: chỉ thay thân các hàm trong `features/<x>/api.ts` (và `*-api.ts`), giữ chữ ký; bỏ `mockOnly` ở menu và `notFound()` theo cờ ở trang.

### Mở rộng 7 kỳ thi và chấm tự luận (dữ liệu mẫu)

Issue cha: **UNI-2599** (con của UNI-2590) · HSA, QDA, BCA, V-ACT, SPT, SP2E, THPTQG; dạng câu Tự luận chấm tay; quy tắc chấm trên câu hỏi. Đặc tả: `docs/specs/2026-11-16-mockup-7-ky-thi.md`.

| Mã | Issue | Việc | Trạng thái |
|---|---|---|---|
| Nền | UNI-2600 | Danh mục mẫu 7 kỳ thi, mẫu cấu trúc, kiểu dữ liệu, dạng Tự luận, quy tắc chấm; seed đủ 12 môn THPT | in_review |
| G | UNI-2601 | Tạo bài thi, danh sách, Thông tin chung cho 7 kỳ thi | in_review |
| H | UNI-2602 | Cấu trúc, ma trận, kiểm tra cấu hình, xem trước, phiên bản; bài mẫu BCA, V-ACT, THPTQG Tin học | in_review |
| I | UNI-2603 | Ngân hàng câu hỏi: Tự luận, bảng điểm Đúng/Sai, quy tắc nhiều đáp án, năng lực, nhập tệp | in_review |
| J | UNI-2604 | Hàng chờ chấm tự luận `/grading` | in_review |

### Backend PBI-03, PBI-04

Issue cha: **UNI-2606** · Thi 360 · Đợt 2 · Backend PBI-03 + PBI-04 và nối web admin. Đặc tả UNI-2605 (`docs/specs/2026-11-16-be-pbi-03-04.md`), plan `docs/plans/2026-11-16-be-pbi-03-04.md` (hợp đồng ở Phần D, sóng ở Phần C). Nhánh tích hợp `integration/dot-2`.

| Task | Issue | Việc | Phụ thuộc | Điểm | Trạng thái |
|---|---|---|---|---|---|
| BE-1 | UNI-2607 | Khung module, quyền, danh mục `COMPETENCY`, idempotency, `content-reference` | — | 8 | in_review (đã merge vào `integration/dot-2` qua PR #46 ngày 2026-11-16) |
| FE-3a | UNI-2608 | Kiểu dữ liệu và dữ liệu mẫu theo spec mục 9.2 | — | 6 | in_review (merge PR #49) |
| BE-2a | UNI-2609 | Câu hỏi: lưu, 8 dạng, trạng thái, revision, tìm kiếm, lọc HTML | BE-1 | 10 | in_review (merge PR #48, #51) |
| BE-4 | UNI-2610 | Bài thi: hồ sơ kỳ thi, mẫu, tạo, cấu trúc, sao chép | BE-1 | 8 | in_review (merge PR #52) |
| BE-5a | UNI-2611 | `PaperSolver` (thuần thuật toán) | BE-1 | 9 | in_review (merge PR #50) |
| FE-3b | UNI-2612 | Giao diện ngân hàng câu hỏi theo UniNote mới | FE-3a | 7 | in_review (merge PR #54) |
| FE-3c | UNI-2613 | Giao diện bài thi theo UniNote mới | FE-3a | 7 | in_review (merge PR #56) |
| BE-2b | UNI-2614 | Ảnh và tệp đính kèm | BE-2a | 5 | in_review (merge PR #53) |
| BE-3 | UNI-2615 | Nhập câu hỏi từ tệp | BE-2a | 7 | in_review (merge PR #55) |
| BE-5b | UNI-2616 | Nguồn câu hỏi, kiểm tra cấu hình, hiệu lực, xem trước | BE-2a, BE-4, BE-5a | 7 | in_review (merge PR #57) |
| FE-4 | UNI-2617 | Trình soạn HTML (TipTap) và KaTeX, nối vào các màn | FE-3b, FE-3c | 5 | in_review (merge PR #58) |
| BE-6 | UNI-2618 | Phiên bản, công bố, ngừng bán, nơi đang dùng | BE-5b | 7 | in_review (merge PR #59) |
| FE-1 | UNI-2619 | Nối API ngân hàng câu hỏi, nhập tệp; chuyển test sang giả lập client | FE-4, BE-2a, BE-2b, BE-3 | 5 | in_review (merge PR #60) |
| FE-2 | UNI-2620 | Nối API bài thi; chuyển test sang giả lập client | FE-3c, FE-4, BE-4, BE-5b, BE-6 | 6 | in_review (merge PR #61) |
| QA | UNI-2621 | E2E, xóa mock PBI-03/04, kiểm thử bảo mật, tài liệu | tất cả | 3 | in_review (merge PR #62) |
| Việc tồn | UNI-2634 | Trả lời BA 17/11 (chùm Toán HSA một đáp án, luôn đảo câu), bộ đề test giả định, lỗi còn lại | QA | — | in_review (merge PR #64 vào `develop`) |

Sóng: 1 BE-1 · FE-3a → 2 BE-2a · BE-4 · BE-5a · FE-3b · FE-3c → 3 BE-2b · BE-3 · BE-5b · FE-4 → 4 BE-6 · FE-1 → 5 FE-2 → 6 QA. `integration/dot-2` vào `develop` qua PR #63 (`8986f0f`) ngày 2026-11-17; việc tồn UNI-2634 làm thẳng trên `develop`.

### Trình soạn nội dung đầy đủ (UNI-2638)

Issue cha: **UNI-2638**. Đặc tả `docs/specs/2026-11-17-trinh-soan-noi-dung.md`, plan `docs/plans/2026-11-17-trinh-soan-noi-dung.md`, đặc tả bổ sung `docs/specs/2026-11-17-giu-thu-tu-phuong-an.md`. Nhánh tích hợp `integration/editor`.

| Task | Issue | Việc | Điểm | Trạng thái |
|---|---|---|---|---|
| ED-0a | UNI-2639 | Backend: bộ lọc HTML, luật cấu trúc, quy tắc Sẵn sàng, `blankNumberStart` | 12 | in_review (merge PR #69) |
| ED-0b | UNI-2640 | Web nền: node TipTap, `RichTextView`, thanh công cụ, registry | 18 | in_review (merge PR #68) |
| ED-1 | UNI-2641 | Menu `/`, `$…$`, khung công thức đang chọn, hộp công thức toán (mathlive) | 18 | in_review (merge PR #73) |
| ED-2 | UNI-2642 | Hóa học, Ký hiệu, Sơ đồ lai | 10 | in_review (merge PR #76) |
| ED-3 | UNI-2643 | Bảng số liệu, Hình, Đoạn trích | 12 | in_review (merge PR #74) |
| ED-4 | UNI-2644 | Gạch chân đánh nhãn, chỗ trống đánh số | 12 | in_review (merge PR #75) |
| ED-5 | UNI-2645 | Dán từ Word (OMML sang LaTeX, bốn bộ tự sửa) | 12 | in_review (merge PR #72) |
| QA | UNI-2646 | E2E 7 luồng, kích thước gói, việc để lại | 6 | in_review (merge PR #77) |
| Cờ thứ tự | UNI-2648 | Cờ "Giữ thứ tự phương án", cảnh báo `OPTION_REFERS_TO_OTHERS`, cột nhập | — | in_review (merge PR #79) |

### Thương mại và lượt thi (PBI-05 đến PBI-13)

| Issue | Việc | Trạng thái |
|---|---|---|
| UNI-2622 | Đặc tả thương mại `docs/specs/2026-11-16-thuong-mai-pbi-05-09.md` (trang giới thiệu, danh mục, đăng ký, email, khuyến mãi, voucher, đơn hàng, VNPAY, hoàn tiền, Bài thi của tôi) và đặc tả lượt thi `docs/specs/2026-11-16-luot-thi-pbi-10-13.md` (làm bài 7 kỳ thi, lưu và khôi phục, chấm, kết quả, lịch sử). Plan triển khai `docs/plans/2026-11-17-thuong-mai-luot-thi-pbi-05-13.md` (36 task, 103 điểm, sửa theo đợt 2B: cổng G0b, bộ đề CM-6, FB), đã qua 2 lượt review và các lượt review theo 2B; M.Trường duyệt 2026-11-17; chưa cook | in_progress |

### Đợt 2B · Cập nhật bài thi và ma trận theo UniNote PBI-04 2026-11-17

| Issue | Việc | Trạng thái |
|---|---|---|
| UNI-2647 | Đặc tả `docs/specs/2026-11-17-pbi04-dot-2b.md`, bảng yêu cầu `docs/specs/2026-11-17-pbi04-dot-2b-yeu-cau.md`, plan `docs/plans/2026-11-17-pbi04-dot-2b.md` (17 task, 100 điểm). Đã qua 4 lượt review của Fable; M.Trường chốt K6 đến K15 và duyệt 2026-11-17; PR #70 đã merge. Bản vẽ G2: PR #78 (`docs/design/dot-2b/`). Cook ở một đợt chạy riêng sau khi trình soạn vào `develop` | in_progress |
| UNI-2649 | Issue cha đợt 2B (cook từ 2026-11-17, nhánh `integration/dot-2b` từ `develop` 23c64377, Orca Run `run_89ebffeca5a8`) | in_progress |

Sub-issue theo plan A5 (17 task, 100 điểm):

| Task | Issue | Điểm | Sóng | Task | Issue | Điểm | Sóng |
|---|---|---|---|---|---|---|---|
| BE-1 | UNI-2650 | 10 | 1 | BE-9 | UNI-2660 | 4 | 4 |
| BE-2 | UNI-2651 | 4 | 1 | FE-1 | UNI-2661 | 6 | 2 |
| BE-3 | UNI-2652 | 4 | 1 | FE-2 | UNI-2662 | 8 | 2 |
| BE-10 | UNI-2653 | 3 | 2 | FE-3a | UNI-2663 | 8 | 3 |
| BE-4a | UNI-2654 | 6 | 2 | FE-3b | UNI-2664 | 9 | 4 |
| BE-4b | UNI-2655 | 4 | 3 | FE-4 | UNI-2665 | 7 | 3 |
| BE-5 | UNI-2656 | 10 | 3 | QA | UNI-2666 | 9 | 5 |
| BE-8 | UNI-2657 | 5 | 3 | | | | |
| BE-6 | UNI-2658 | 5 | 2 | | | | |
| BE-7 | UNI-2659 | 6 | 2 | | | | |

Bổ sung V-ACT, THPTQG (UNI-2671, kế hoạch `docs/plans/2026-11-18-pbi04-dot-2b-bo-sung-vact-thpt.md`). Tổng đợt tăng từ 100 lên 127 điểm.

| Task | Issue | Điểm | Nội dung |
|---|---|---|---|
| BE-11 | UNI-2672 | 2 | Hợp đồng mở rộng: cờ mẫu, `percent`, `everyChildInScope` |
| BE-12 | UNI-2673 | 5 | Bộ giải: chùm cỡ linh hoạt, mọi câu con thuộc chủ đề |
| BE-13 | UNI-2674 | 6 | Mẫu THPTQG, V-ACT, phạm vi mới, bài ôn |
| BE-14 | UNI-2675 | 2 | Nhãn và dữ liệu câu hỏi mẫu |
| BE-15 | UNI-2676 | 3 | Kiểm tra: chặn công bố, khóa số câu, chờ mapping |
| FE-5 | UNI-2677 | 3 | Web admin: bước 1 cho V-ACT, THPTQG |
| G2b | UNI-2678 | 0 | Bản vẽ bổ sung (cổng thiết kế) |

Bổ sung H-SCA, V-SAT (UNI-2687, kế hoạch `docs/plans/2026-11-18-pbi04-dot-2b-bo-sung-hsca-vsat.md`). Tổng đợt tăng từ 127 lên 160 điểm.

| Task | Issue | Điểm | Nội dung |
|---|---|---|---|
| BE-16 | UNI-2688 | 3 | Hợp đồng mở rộng, mã kỳ thi, nhãn |
| BE-17 | UNI-2689 | 4 | Nguồn câu: audio, dạng câu con, số phương án, chiều điểm |
| BE-18 | UNI-2690 | 6 | Mẫu H-SCA, V-SAT, hồ sơ, phạm vi |
| BE-19 | UNI-2691 | 3 | Dữ liệu câu mẫu, có audio |
| BE-20 | UNI-2692 | 3 | Kiểm tra: khóa dòng, tệp audio, thang, đối chiếu theo lệnh |
| BE-21 | UNI-2693 | 3 | Tiếng Anh V-SAT: bài đọc dùng chung |
| FE-6 | UNI-2694 | 3 | Web admin: bước 1 cho H-SCA, V-SAT |
| FE-7 | UNI-2695 | 4 | Web admin: bước 2, audio, khóa dòng, ví dụ chấm |
| FE-8 | UNI-2696 | 2 | Web admin: kiểm tra và sinh thử |
| G2c | UNI-2697 | 0 | Bản vẽ bổ sung (cổng thiết kế) |

Đã merge vào `integration/dot-2b` (issue chuyển `in_review`, chờ người duyệt):

- BE-3 UNI-2652, PR #81 (`fef09eb7`), 2026-11-18.
- BE-1 UNI-2650, PR #82 (`829c51fa`), 2026-11-18.
- BE-2 UNI-2651, PR #83 (`ce3a53e9`), 2026-11-18.
- BE-4a UNI-2654, PR #84 (`f2d19d44`), 2026-11-18.
- BE-6 UNI-2658, PR #85 (`93cd54f6`), 2026-11-18.
- BE-7 UNI-2659, PR #86 (`a378a74c`), 2026-11-18.
- FE-1 UNI-2661, PR #87 (`5adff8ce`), 2026-11-18.
- BE-4b UNI-2655, PR #88 (`d7424481`), 2026-11-18.
- BE-10 UNI-2653, PR #89 (`750133d7`), 2026-11-18.
- BE-8 UNI-2657, PR #90 (`98a42e93`), 2026-11-18.
- BE-5 UNI-2656, PR #91 (`89c040e9`), 2026-11-18.
- G2b UNI-2678, PR #92 (`d30122ea`), 2026-11-18.
- FE-2 UNI-2662, PR #93 (`f8911d89`), 2026-11-18.
- BE-11 UNI-2672, PR #94 (`2df2b9d6`), 2026-11-18.
- BE-9 UNI-2660, PR #95 (`8aaa964d`), 2026-11-18.
- FE-3a UNI-2663, PR #97 (`d5b7ea05`), phần gốc, 2026-11-18.
- BE-14 UNI-2675, PR #96 (`8bb2a79a`), 2026-11-18.
- BE-12 UNI-2673, PR #98 (`e7c92466`), 2026-11-18.
- FE-4 UNI-2665, PR #99 (`567e9cb7`), 2026-11-18, phần gốc; phần bổ sung làm sau BE-15.
- BE-13 UNI-2674, PR #100 (`2c0684f2`), 2026-11-18.
- FE-3a phần thêm UNI-2663, PR #101 (`2f014645`), 2026-11-18.
- FE-5 UNI-2677, PR #102 (`379549a0`), 2026-11-18.
- FE-3b UNI-2664, PR #103 (`c5aecbfd`), 2026-11-18.
- BE-15 UNI-2676, PR #104 (`5660ae73`), 2026-11-18.
- FE-4 phần thêm UNI-2665, PR #105 (`fed64900`), 2026-11-18.
- FIX-QA UNI-2686, PR #106 (`b82b3bb0`), 2026-11-18.
- G2c UNI-2697, PR #107 (`2a7dfbd1`), 2026-11-18.
- BE-16 UNI-2688, PR #108 (`bb622ceb`), 2026-11-18.
- FE-6 UNI-2694, PR #109 (`b682cc16`), 2026-11-19.
- BE-17 UNI-2689, PR #110 (`70287be8`), 2026-11-19.
- BE-19 UNI-2691, PR #111 (`6e6445ea`), 2026-11-19.
- BE-20 UNI-2692, PR #113 (`f610e74e`), 2026-11-19.
- BE-18 UNI-2690, PR #112 (`c3999a50`), 2026-11-19.
- FE-7 UNI-2695, PR #114 (`c0adb5d9`), 2026-11-19.
- FIX-AUDIO UNI-2698, PR #115 (`9f9f9c07`), 2026-11-19.
- BE-21 UNI-2693, PR #116 (`d6511a38`), 2026-11-19.
- FE-8 UNI-2696, PR #117 (`91baffa8`), 2026-11-19.
- FIX-RELOAD UNI-2699, PR #118 (`8f03793b`), 2026-11-19.
- QA UNI-2666, PR #119 (`8919f77c`), 2026-11-19.

### Thứ tự làm

```
Sóng 1:  T02 · T06
Sóng 2:  T03 · T05
Sóng 3:  T04
Sóng 4:  T18 · T07 · T17
Sóng 5:  T08 · T09 · T10 (API)
Sóng 6:  T10 (UI) · T11 · T12
Sóng 7:  T16
Đa ngôn ngữ: T19 (sau T17, T18)
```

**Danh mục mở lại (2026-11-14, M.Trường):** T13, T14, T15 (PBI-02 Danh mục dùng chung) từng hoãn ngày 2026-11-13, nay làm trong đợt chạy này. Chi tiết: plan mục A7.

## Đợt 3 — Thương mại và lượt thi (PBI-05 đến PBI-13)

Issue cha: **UNI-2702** · Plan `docs/plans/2026-11-17-thuong-mai-luot-thi-pbi-05-13.md` (44 task, 138 điểm, 10 sóng) · nhánh tích hợp `integration/dot-3` · cook bắt đầu 2026-11-19 (zone17-builder, lane trên ba máy: local, bro, cty).

| Task | Issue | Việc | Phụ thuộc cứng | Phụ thuộc mềm | Điểm | Trạng thái |
|---|---|---|---|---|---|---|
| C-0 | UNI-2703 | Khung module `commerce`, `attempt`; quyền bit 18–26; hợp đồng SPI; `StudentLearningProvider` nhận danh sách; pepper; ngôn ngữ ưa dùng; danh sách IP miễn giới hạn tần suất |  |  | 3 | merge PR #124 (`b64c9e14`) |
| C-0b | UNI-2704 | Profile `e2e`, đồng hồ thử, `/api/v1/test/**`, `ForbiddenKeysAssert` |  |  | 1 | merge PR #123 (`2b72ce26`) |
| ML | UNI-2705 | Gửi thư `shared/mail` (hàng thư, worker, SMTP, mẫu vi/en, endpoint đọc thư cho E2E) |  | C-0b | 3 | merge PR #127 (`265ea998`) |
| TS | UNI-2701 | Dựng lại seed đề test `TEST-*` theo mẫu BA (UNI-2701, cổng G0c cũ) | G0b |  | 3 | merge PR #136 (`5e70f8e8`) |
| FU | UNI-2700 | Việc tồn đọng của đợt 2B (UNI-2700, 41 mục) | EX-1, EX-2, TS | FA-1 | 8 | merge PR #155 (`858cb28c`) |
| EX-1 | UNI-2706 | Module `exam`: thông tin bán, ảnh bìa (kèm dọn ảnh bỏ), kiểm tra khi công bố, quy tắc E24, sự kiện, `PublishedExamPort`, đọc giờ qua `Clock` | G0b, TS | C-0b | 4 | merge PR #140 (`ba90c125`) |
| EX-2 | UNI-2707 | Module `exam`: `PaperSolverPort` trên mô hình 2B, `PreviewPaperPort`, đo hiệu năng | G0b, TS |  | 2 | merge PR #138 (`f77deccb`) |
| DS | UNI-2708 | Bộ dữ liệu bài đã công bố cho 9 kỳ thi, dùng cho test, dev, E2E | EX-1 | EX-2 | 4 | merge PR #145 (`9389da7f`) |
| VP-1 | UNI-2709 | Thử VNPAY sandbox trước khi làm cổng thật; vector chữ ký thật | G2 |  | 1 | đã merge vào `integration/dot-3` (PR #121, `171ee506`, 2026-11-19); AC-3, AC-12 chờ VNPAY (Q9), VP-2 đo lại |
| ID-1 | UNI-2710 | Đăng ký, xác minh email, đổi email | C-0, ML |  | 3 | merge PR #137 (`9c73a563`) |
| ID-2 | UNI-2711 | Quên và đặt lại mật khẩu, hồ sơ, ảnh đại diện | C-0, ML |  | 2 | merge PR #139 (`1250752a`) |
| CM-1 | UNI-2712 | Bảng chiếu sản phẩm, API công khai | C-0, C-0b, EX-1 | DS | 3 | merge PR #141 (`25e2e8f7`) |
| CM-2 | UNI-2713 | Khuyến mãi, voucher, tính giá, cảnh báo giá sàn, tổng tiền đã giảm, lịch sử thay đổi | CM-1 |  | 5 | merge PR #156 (`e82928eb`) |
| CM-4a | UNI-2714 | Bảng quyền dùng, `EntitlementPort`, cấp quyền nội bộ | C-0 |  | 2 | merge PR #128 (`55994db7`) |
| CM-4b | UNI-2715 | `exam-access`, `/me/exams` | CM-1, CM-4a |  | 2 | merge PR #146 (`9ce34f90`) |
| CM-3a | UNI-2716 | Đơn hàng, cổng giả lập, IPN, trang quay lại, đơn 0 đồng, cấp quyền sau thu tiền, quy tắc một khoản được tính mỗi đơn | CM-2, CM-4b, ML |  | 5 | merge PR #163 (`29c6cbdf`) |
| CM-3b | UNI-2717 | Cổng VNPAY thật, `querydr`, đơn hết hạn, tiền về muộn sau hết hạn | CM-3a | VP-1 | 3 | merge PR #165 (`04965899`) |
| CM-5 | UNI-2718 | Quản lý đơn, người mua, hoàn tiền, tiếp tục cấp quyền, đối soát, xử lý tiền về trên lần đã ghi thất bại | CM-3a |  | 5 | merge PR #168 (`bcfdde0b`) |
| VP-2 | UNI-2719 | Luồng VNPAY sandbox thật có IPN, qua bản demo | CM-3b, FS-3, FA-3, DS, G2 |  | 1 | merge PR #173 (`0b2493f6`) |
| CM-6 | UNI-2720 | Bộ đề: bảng, công bố, bảng chiếu, đơn nhiều bài, cấp quyền từng bài, hoàn tiền, voucher phạm vi bộ | CM-1, CM-3a, CM-4b, DS | CM-5 | 3 | merge PR #174 (`aa66e370`) |
| AT-1 | UNI-2721 | Lượt thi: bảng, chuẩn bị, bắt đầu và sinh đề chạy nền, đảo, trạng thái, `AttemptGuard` | C-0, C-0b, EX-1, EX-2, CM-4a, DS |  | 5 | merge PR #157 (`11527568`) |
| AT-2a | UNI-2722 | Chuyển phần tuần tự, hoàn thành phần, nộp, đóng lượt, worker hạn giờ | AT-1 |  | 4 | merge PR #160 (`d75b1369`) |
| AT-2b | UNI-2723 | Chọn phần 3, thử lại, sinh lỗi | AT-2a |  | 2 | merge PR #164 (`f0d05797`) |
| AT-3 | UNI-2724 | Lưu bài, phiên sửa, tiếp quản, tài nguyên của lượt | AT-1 | AT-2a | 4 | merge PR #166 (`26db8dac`) |
| AT-4 | UNI-2725 | Chấm tự động, tổng hợp, kết quả, xem lại, lịch sử, ảnh lời giải, xem riêng 12 và 18 câu | AT-2a | AT-2b, AT-3 | 5 | merge PR #172 (`6fc8bd9c`) |
| AT-5 | UNI-2726 | Hàng chờ chấm tự luận, số đếm, chấm lại, vận hành lượt, API chấm và kéo dài đề làm thử | AT-4 |  | 4 | merge PR #176 (`6a6552f2`) |
| AT-6 | UNI-2727 | Phát audio có giới hạn lần nghe, kiểm tệp audio khi mở lượt | AT-2a, AT-3 |  | 3 | merge PR #169 (`ebefab8d`) |
| AT-7 | UNI-2728 | Chấm H-SCA, V-SAT, kết quả theo phân đoạn | AT-4 | AT-5 | 2 | merge PR #180 (`9037dacb`) |
| AT-8 | UNI-2729 | THPTQG chuyển tự do giữa các phần | AT-2a | AT-3, AT-6 | 2 | merge PR #171 (`41a9e3f7`) |
| FS-1 | UNI-2730 | Web học viên: trang giới thiệu, danh mục, chi tiết; `proxy.ts`; thanh đầu trang | CM-1 | CM-4b, FS-4 | 3 | merge PR #149 (`1e49a9e5`) |
| FS-2 | UNI-2731 | Web học viên: đăng ký, xác minh, quên mật khẩu, hồ sơ | ID-1, ID-2 | FS-1 | 3 | merge PR #142 (`db46d807`) |
| FS-3 | UNI-2732 | Web học viên: xác nhận mua, kết quả thanh toán, Bài thi của tôi, đơn của tôi | CM-3a, CM-4b, FS-1 | AT-1, FS-2 | 3 | merge PR #167 (`0afe8021`) |
| FS-4 | UNI-2733 | `packages/ui`: thành phần 8 dạng câu (làm bài và chỉ đọc); đưa bộ hiển thị nội dung (`RichTextView`, mọi loại nút, KaTeX, mhchem) vào `packages/ui` |  |  | 3 | merge PR #122 (`4f3820ab`) |
| FS-5 | UNI-2734 | Web học viên: chuẩn bị (có chọn định hướng Tin học), chờ sinh đề, màn làm bài, lưu, ngoại tuyến, tiếp quản | FS-4, AT-2b, AT-3, CM-3a, AT-8 |  | 4 | merge PR #179 (`5e578a36`) |
| FS-6 | UNI-2735 | Web học viên: kết quả, xem lại, lịch sử, ảnh lời giải, xem riêng 12 và 18 câu | FS-4, AT-4, FS-1, CM-3a |  | 3 | merge PR #177 (`d67dab4f`) |
| FS-7 | UNI-2736 | Web học viên: audio, phân đoạn, nhập ký hiệu và kết quả của H-SCA, V-SAT | FS-5, FS-6, AT-6, AT-7 |  | 3 | merge PR #181 (`447d78fd`) |
| FB | UNI-2737 | Bộ đề trên web: màn admin "Bộ đề"; thẻ, chi tiết, mua bộ và nhóm thẻ theo bộ ở web học viên | CM-6, FS-1, FS-3, FA-1 | FA-3 | 2 | merge PR #178 (`85517a06`) |
| FA-1 | UNI-2738 | Web admin: tab Thông tin bán, ảnh bìa, cảnh báo chấm tay, menu của đợt | EX-1, FS-4 | DS | 2 | merge PR #144 (`ac60b21d`) |
| FA-2 | UNI-2739 | Web admin: Khuyến mãi | CM-2, FA-1 |  | 3 | merge PR #161 (`664edae8`) |
| FA-3 | UNI-2740 | Web admin: Đơn hàng, người mua, hoàn tiền, đối soát tiền về muộn | CM-5, FA-1 |  | 4 | merge PR #170 (`5d7ddfa3`) |
| FA-4 | UNI-2741 | Web admin: hàng chờ chấm thật, vận hành lượt, làm thử như học viên (phần web) | AT-5, FA-1, FS-4, FS-5, FS-6 |  | 3 | merge PR #182 (`a6ef4908`) |
| FA-5 | UNI-2742 | Web admin: màn Sinh thử dùng giao diện câu hỏi chung, audio khi làm thử | FA-4, FS-7 |  | 2 | merge PR #183 (`28bd7da2`) |
| LP | UNI-2743 | Web admin: tab Hồ sơ học tập nối Quyền sử dụng và Lịch sử lượt thi | CM-4b, AT-4, FA-1 |  | 2 | merge PR #175 (`7bf21d7c`) |
| QA | UNI-2744 | E2E đầu cuối, kiểm thử bảo mật, tài liệu | C-0, C-0b, ML, TS, FU, EX-1, EX-2, FS-4, VP-1, CM-4a, DS, ID-1, ID-2, CM-1, FA-1, AT-1, CM-2, CM-4b, FS-1, FS-2, AT-2a, AT-3, CM-3a, FA-2, AT-2b, AT-4, AT-6, AT-8, CM-3b, CM-5, CM-6, FS-3, AT-5, AT-7, LP, FS-5, FS-6, FA-3, FB, FA-4, VP-2, FS-7, FA-5 |  | 4 | merge PR #184 (`3c5f95d8`), hoàn tất 138/138 điểm Đợt 3 |

**Ngoài plan (không tính vào 138 điểm):** lỗi UI/UX khi thiết lập HSA, uniworkos UNI-1695 (BA giao M.Trường ngày 2026-11-19, M.Trường yêu cầu mở luồng sửa song song). Issue cha UniAI **UNI-2749**. Xong thì merge vào `integration/dot-3`, rồi cherry-pick sang nhánh hotfix từ `develop`, PR vào `develop` và dựng lại bản demo.

| Lane | Issue UniAI | uniworkos | Việc | Trạng thái |
|---|---|---|---|---|
| HSA-A | UNI-2750, UNI-2751 | 1696, 1697 | Bước 1 tạo bài thi: bỏ các dòng thừa; bảng tổng quan sửa được ở tab Thông tin chung | merge PR #129 (`8c9eb3e6`); vào `develop`: PR #130 (`e0240ffd`) |
| HSA-B | UNI-2752, UNI-2753, UNI-2754 | 1698, 1699, 1700 | Bước cấu trúc: kiểm tra bài ôn tập, số câu trên đề chỉ đọc, gọn bảng chỉ tiêu, dòng "Bộ câu hỏi" trong chỉ tiêu dạng trả lời | merge PR #133 (`469c034e`); vào `develop`: PR #134 (`12ec91a8`) |
| HSA-C | UNI-2755, UNI-2756, UNI-2757 | 1701, 1702, 1703 | Ma trận HSA cố định Bắt buộc, màu khi phân bổ vượt, bỏ dòng "Nguồn phù hợp với bộ lọc" | merge PR #125 (`ed52d43e`); vào `develop`: PR #126 (`fd67d223`) |
| HSA-D | UNI-2758 | 1704 | Luồng thiết lập MAPID: Toàn bài / Theo ma trận MAPID | vào `develop`: PR #147 (`e6b3b71d`); forward-merge PR #148 (`5bd43aff`) |
| HSA-E | UNI-2760 | 1705 | Bước Kiểm tra và Xem trước: các cột không thẳng hàng | merge PR #131 (`cf789ed9`); vào `develop`: PR #132 (`9b8a7e2e`) |
| HSA-F | UNI-2749 (2751, 2752, 2753, 2755, 2756) | 1697, 1698, 1699, 1701, 1702 | BA vòng 2 HSA: quay lại bước 1 sửa thông tin và đổi chế độ dựng bài, gộp Xem trước, làm gọn thẻ môn và bảng phân bổ | merge PR #158 (`4ab461eb`), demo đã cập nhật |
| HSA-G | UNI-2770 | 1707 | Điều chỉnh form Thêm quy tắc MAPID theo phạm vi và kiểm tra xung đột giữa các dòng | vào `develop`: PR #152 (`c69484fb`), demo đã cập nhật; forward-merge PR #153 (`ada02513`) |

**Ngoài plan, thay đổi theo yêu cầu (AD-34):** khóa giá trị hệ thống của danh mục, issue UniAI **UNI-2759**.

| Lane | Issue | Việc | Trạng thái |
|---|---|---|---|
| CL | UNI-2759 | 52 giá trị của 6 nhóm EXAM, SUBJECT, GRADE, QUESTION_LEVEL, QUESTION_FORMAT, TASK_TYPE thành giá trị hệ thống: chỉ sửa tên, mô tả, thứ tự | merge PR #135 (`b4e575c4`), chỉ vào `integration/dot-3` |
| CR-1 | UNI-2761 | Form theo môn: bảng đăng ký, khớp và chọn biểu mẫu, điều hướng, chặn lưu (6 điểm, sóng 1) | merge PR #143 (`52168620`) |
| CR-4 | UNI-2762 | Form theo môn: luật máy chủ giới hạn chùm và câu điền môn Khoa học HSA, QDA (4 điểm, sóng 1, nộp sau EX-1) | merge PR #150 (`d66469eb`) |
| CR-2 | UNI-2763 | Form theo môn: Ma trận môn QDA, BCA, V-ACT (3 điểm, sóng 2) | merge PR #151 (`6600d6c4`) |
| CR-3 | UNI-2764 | Form theo môn: Danh sách dòng lấy câu (6 điểm, sóng 2) | merge PR #154 (`31cc852e`) |
| CR-2H | UNI-2765 | Form theo môn: Ma trận môn HSA, nhúng quy tắc MAPID của HSA-D + HSA-G và Sử/Địa UNI-1706 (2 điểm, sóng 3) | merge PR #159 (`ac0f96d8`), demo đã cập nhật |
| CR-5 | UNI-2766 | Form theo môn: nghiệm thu, `DESIGN.md` (3 điểm, sóng 4) | merge PR #162 (`7fd21bf8`), hoàn tất 24/24 điểm FTM |

Đặc tả `docs/specs/2026-11-19-form-theo-mon.md` và plan `docs/plans/2026-11-19-form-theo-mon.md` (bản 4, 24 điểm, báo riêng ngoài mẫu số 138).

Trạng thái sống nằm trên UniAI; khi lệch thì UniAI đúng.

## App học viên native — khung và xác thực (một phần PBI-19)

Issue cha: **UNI-2785**. Đặc tả `docs/specs/2026-11-25-app-hoc-vien-khung-xac-thuc.md` (bản 6, 94 tiêu chí hiệu lực `AC-1..AC-94`, bỏ `AC-95..AC-97` theo D-28), kế hoạch `docs/plans/2026-11-25-app-hoc-vien-khung-xac-thuc.md` (bản 4, 12 task, 5 sóng, 62 điểm), thiết kế `docs/design/app-hoc-vien/`. Sóng 1–4 (`11/12` task, `58/62` điểm) đã merge vào `integration/app-hoc-vien` (PR #204–#214, base `25bc46e1`); Sóng 5 QA (`UNI-2809`, `4` điểm) đang hoàn tất nghiệm thu trên nhánh `feature/UNI-2809-qa-app-hoc-vien` (báo cáo: `docs/acceptance/app-hoc-vien.md`).

| Sóng | Task | Issue | Việc | Điểm | Trạng thái |
|---|---|---|---|---:|---|
| 1 | BE-1 | UNI-2798 | Backend: API xác thực mobile và phiên mobile | 8 | in_review (merge PR #208, `aa822855`) |
| 1 | WEB-1 | UNI-2799 | Web học viên: bảng màu cho app và tệp xác minh deep link | 3 | in_review (merge PR #205, `1a17cdcc`) |
| 1 | DOC-1 | UNI-2800 | Tài liệu kiến trúc và quy ước giao diện app | 1 | in_review (merge PR #204, `e056f65c`) |
| 1 | AND-1 | UNI-2801 | Android: dự án, môi trường, CI và khung điều hướng | 5 | in_review (merge PR #207, `9e270df0`) |
| 1 | IOS-1 | UNI-2802 | iOS: dự án, môi trường, CI và khung điều hướng | 5 | in_review (merge PR #206, `4e9caedd`) |
| 2 | AND-2 | UNI-2803 | Android: lõi phiên, lưu token an toàn và đăng nhập | 6 | in_review (merge PR #209, `4b9613ad`) |
| 2 | IOS-2 | UNI-2804 | iOS: lõi phiên, lưu token an toàn và đăng nhập | 6 | in_review (merge PR #210, `ae6fb3e0`) |
| 3 | AND-3 | UNI-2805 | Android: đăng ký có OTP, quên và đặt lại mật khẩu, đổi mật khẩu | 5 | in_review (merge PR #211, `0deae789`) |
| 3 | IOS-3 | UNI-2806 | iOS: đăng ký có OTP, quên và đặt lại mật khẩu, đổi mật khẩu | 5 | in_review (merge PR #212, `c2718a9c`) |
| 4 | AND-4 | UNI-2807 | Android: Tài khoản, sinh trắc học và màn khóa, giao diện theo cấu hình admin | 7 | in_review (merge PR #214, `25bc46e1`) |
| 4 | IOS-4 | UNI-2808 | iOS: Tài khoản, Face ID / Touch ID và màn khóa, giao diện theo cấu hình admin | 7 | in_review (merge PR #213, `f8b1d51d`) |
| 5 | QA | UNI-2809 | Nghiệm thu đợt chạy | 4 | in_review (nhánh `feature/UNI-2809-qa-app-hoc-vien` → `integration/app-hoc-vien`; báo cáo `docs/acceptance/app-hoc-vien.md`) |

## App học viên native — port cổng thi (`UNI-2820`)

Issue cha: **UNI-2820**. Đặc tả `docs/specs/2026-11-26-app-hoc-vien-cong-thi.md` (Bản 10, 184 yêu cầu, 787 tiêu chí), kế hoạch `docs/plans/2026-11-26-app-hoc-vien-cong-thi.md` (Version 9, 33 task, 6 sóng, 237 điểm), thiết kế `docs/design/app-hoc-vien/`. Sóng 1–5 (`32/33` task, `229/237` điểm) đã merge vào `integration/app-hoc-vien-cong-thi` (PR #228–#272, base `a1b5bee9`, gồm `AND-PLAYER R2` PR #272 `P2-D-75` và `IOS-PAY R2` PR #271 `P2-D-76`); Sóng 6 QA (`UNI-2873`, `8` điểm) nghiệm thu trên `8c0a5d21`, báo cáo QA và `docs/acceptance/app-hoc-vien-cong-thi.md`, chờ PR cuối.

| Sóng | Task | Issue | Việc | Điểm | Trạng thái |
|---|---|---|---|---:|---|
| 1 | BRAND-1 | UNI-2844 | Đổi tên hiển thị sang `Thi360` trên web và backend, tên sản phẩm trong thư lấy từ cấu hình | 3 | in_review (merge PR #229, `4b6866f7`) |
| 1 | WEB-1 | UNI-2843 | Web học viên: Trang dự phòng `/checkout/result/app`, deep link, màu trạng thái, hai trang văn bản từ `contracts/mobile/legal/` | 6 | in_review (merge PR #228, `116fd0cd`) |
| 1 | RT-1 | UNI-2845 | Bộ mẫu đối chiếu nội dung đề và công thức (4.029 công thức, 43 mẫu HTML, 226 tờ tham chiếu web) | 6 | in_review (merge PR #230, `c3eae211`) |
| 1 | BE-2 | UNI-2842 | Backend: chọn `vnp_ReturnUrl` theo kênh đăng nhập phiên (`MOBILE` → `/checkout/result/app`) | 3 | in_review (merge PR #231, `c54b86b3`) |
| 1 | BE-1 | UNI-2841 | Backend: hợp đồng API mobile và bộ tệp mẫu đối chiếu cho cổng thi | 8 | in_review (merge PR #232 `479cc415`, PR #234 `5e5d93da`) |
| 1 | AND-BASE | UNI-2846 | Android: nền chung cho các màn cổng thi (tuyến, `LoadState`, kho theo tài khoản, thương hiệu, pháp lý) | 9 | in_review (merge PR #233, `3bec09f6`) |
| 1 | IOS-BASE | UNI-2847 | iOS: nền chung cho các màn cổng thi (tuyến, `LoadState`, kho theo tài khoản, thương hiệu, pháp lý) | 9 | in_review (merge PR #240 `77540b37`, PR #270 `f1fec2dc`) |
| 2 | BE-3 | UNI-2848 | Backend: tự xóa tài khoản học viên và điều kiện chặn cấp quyền sau khi xóa (D-22) | 5 | in_review (merge PR #235, `d25ffe24`) |
| 2 | AND-SAVE | UNI-2860 | Android: bộ máy lượt thi (phiên sửa, lưu bài, bản nháp ngoại tuyến, đồng hồ) | 10 | in_review (merge PR #236, `ffdd22f0`) |
| 2 | IOS-SAVE | UNI-2861 | iOS: bộ máy lượt thi (phiên sửa, lưu bài, bản nháp ngoại tuyến, đồng hồ) | 10 | in_review (merge PR #248, `e6440c77`) |
| 2 | AND-MY | UNI-2854 | Android: Bài thi của tôi và Lịch sử | 6 | in_review (merge PR #241, `07d7ad90`) |
| 2 | IOS-MY | UNI-2855 | iOS: Bài thi của tôi và Lịch sử | 6 | in_review (merge PR #261, `0e032b93`) |
| 2 | AND-RICH | UNI-2862 | Android: nội dung đề và công thức (RaTeX 0.1.16) | 9 | in_review (merge PR #242, `9910d550`) |
| 2 | IOS-RICH | UNI-2863 | iOS: nội dung đề và công thức (SwaTex 0.6.0) | 9 | in_review (merge PR #249, `cff63756`) |
| 2 | AND-CAT | UNI-2850 | Android: danh mục và chi tiết bài thi (mục Trang chủ) | 7 | in_review (merge PR #247, `e386228b`) |
| 2 | IOS-CAT | UNI-2851 | iOS: danh mục và chi tiết bài thi (mục Trang chủ) | 7 | in_review (merge PR #255, `1855807e`) |
| 2 | AND-PAY | UNI-2852 | Android: mua bài thi, thanh toán VNPAY và đơn hàng | 9 | in_review (merge PR #251, `8ab0b7a8`) |
| 2 | IOS-PAY | UNI-2853 | iOS: mua bài thi, thanh toán VNPAY và đơn hàng | 9 | in_review (merge PR #260 `7b213b22`, PR #271 `a1b5bee9` R2 `P2-D-76`) |
| 3 | WEB-2 | UNI-2849 | Web học viên: xóa tài khoản; nhãn tự xóa ở màn chi tiết người dùng web admin | 3 | in_review (merge PR #243, `dc8c3323`) |
| 3 | AND-PROFILE | UNI-2856 | Android: Hồ sơ và tự xóa tài khoản trong mục Tài khoản | 8 | in_review (merge PR #253, `dc14c075`) |
| 3 | IOS-PROFILE | UNI-2857 | iOS: Hồ sơ và tự xóa tài khoản trong mục Tài khoản | 8 | in_review (merge PR #264, `17acbc1e`) |
| 3 | AND-Q | UNI-2864 | Android: các dạng câu, cách trả lời và chế độ xem lại | 10 | in_review (merge PR #254 `5a93ec44`, PR #269 `0e7a141a`) |
| 3 | IOS-Q | UNI-2865 | iOS: các dạng câu, cách trả lời và chế độ xem lại | 10 | in_review (merge PR #256, `82c91c37`) |
| 3 | AND-PREP | UNI-2858 | Android: màn chuẩn bị, bắt đầu lượt thi và màn chờ | 5 | in_review (merge PR #257, `1b990624`) |
| 3 | IOS-PREP | UNI-2859 | iOS: màn chuẩn bị, chọn phần trước khi bắt đầu và màn chờ | 5 | in_review (merge PR #263, `12651089`) |
| 4 | AND-AUDIO | UNI-2868 | Android: tệp đính kèm và audio của câu | 6 | in_review (merge PR #258, `14e0877e`) |
| 4 | IOS-AUDIO | UNI-2869 | iOS: tệp đính kèm và audio của câu | 6 | in_review (merge PR #265, `2076fbd1`) |
| 4 | AND-RESULT | UNI-2870 | Android: kết quả và xem lại bài | 8 | in_review (merge PR #259, `4429fceb`) |
| 4 | IOS-RESULT | UNI-2871 | iOS: kết quả và xem lại bài | 8 | in_review (merge PR #266, `24be9180`) |
| 4 | AND-PLAYER | UNI-2866 | Android: màn làm bài (thanh trên, bảng câu hỏi, chuyển phần, chọn phần, hoàn thành phần, nộp bài) | 10 | in_review (merge PR #262 `74a3a159`, PR #272 `18f10143` R2 `P2-D-75`) |
| 4 | IOS-PLAYER | UNI-2867 | iOS: màn làm bài (thanh trên, bảng câu hỏi, chuyển phần, chọn phần, hoàn thành phần, nộp bài) | 10 | in_review (merge PR #267, `f0e4080e`) |
| 5 | DOC-1 | UNI-2872 | Cập nhật tài liệu kiến trúc, quy ước giao diện và README cho cổng thi app | 1 | in_review (merge PR #268, `41fe0c0e`) |
| 6 | QA | UNI-2873 | Nghiệm thu đợt chạy (gỡ giữ chỗ, E2E đầu-cuối, cách ly tài khoản, đo hiệu năng, nghiệm thu trực quan 668 dòng) | 8 | in_review (nghiệm thu trên 8c0a5d21; chờ PR cuối vào integration/app-hoc-vien-cong-thi) |

## Chịu tải 1000 người thi cùng lúc (yêu cầu thay đổi của UNI-2820)

Issue: **UNI-2880**, chạy trong đợt `UNI-2820` trên nhánh `integration/app-hoc-vien-cong-thi`. Đặc tả `docs/specs/2026-11-29-chiu-tai-1000-nguoi-thi.md` (bản 5), kế hoạch `docs/plans/2026-11-29-chiu-tai-1000-nguoi-thi.md` (bản 5, 10 task, 4 sóng, 54 điểm). Báo cáo đo: `perf/reports/2026-11-baseline.md`, `2026-11-tuning.md`, `2026-11-deadline.md`, `2026-11-final.md`.

| Sóng | Task | Issue | Việc | Điểm | Trạng thái |
|---|---|---|---|---:|---|
| 1 | PERF-1 | UNI-2881 | Kịch bản k6, stack đo `thi360-perf`, lần đo nền | 8 | in_review (merge PR #281, `d769230e`) |
| 1 | PERF-3A | UNI-2883 | Tài sản lượt thi đọc theo luồng từ kho, `Range`, pool S3 | 7 | in_review (merge PR #282, `cdf414c5`) |
| 1 | PERF-4 | UNI-2884 | Số đo Prometheus qua cổng riêng, bảng Grafana, cảnh báo | 5 | in_review (merge PR #288, `17972741`) |
| 1 | WEB-3 | UNI-2896 | Web học viên tự thử lại khi sinh đề bận | 3 | in_review (merge PR #285, `512a4927`) |
| 1 | AND-NET | UNI-2887 | Android tự thử lại, tương thích header tài sản mới | 4 | in_review (merge PR #290, `a2bc75a9`) |
| 1 | IOS-NET | UNI-2897 | iOS tự thử lại, tương thích header tài sản mới | 4 | in_review (merge PR #291, `76b66ec8`) |
| 2 | PERF-3B | UNI-2898 | Cache ảnh theo hạn phần, kiểm quyền tài sản rẻ | 7 | in_review (merge PR #289, `47f9af20`) |
| 2 | PERF-2 | UNI-2882 | Pool kết nối, sức chứa sinh đề, giới hạn đăng nhập, khóa đồng bộ mã quyền (`UNI-2905`) | 7 | in_review (merge PR #293, `813fee67`) |
| 3 | PERF-5 | UNI-2885 | Hết giờ đồng loạt và chọn phần dồn: đo, không đổi mã đóng bài | 6 | in_review (merge PR #298, `8c538003`) |
| 4 | PERF-QA | UNI-2899 | Lần đo cuối N = 1000, tài liệu, gỡ stack đo | 3 | in_review (PR #308, nhánh `feature/UNI-2899-perf-qa-lan-do-cuoi`) |

Việc theo dõi sau (chưa tạo issue, ngoài phạm vi đặc tả chịu tải):

| Việc | Ghi chú |
|---|---|
| Giới hạn đăng nhập theo tài khoản hoặc theo danh sách IP của điểm thi | D-11 chỉ nâng mặc định theo IP lên 100 lần mỗi phút; một điểm thi đông sau một IP vẫn có thể chạm ngưỡng (Q-5) |
| Kết quả của Q-7 (cả phòng chọn phần cùng lúc) | Đã đo trong `PERF-5` và `PERF-QA` với đề HSA thu gọn (`perf/reports/2026-11-deadline.md` mục 6); đề HSA, QDA đầy đủ 195 phút chưa đo lặp được |
| `Clear-Site-Data` khi đăng xuất trên web | D-7 chấp nhận để ảnh đề trong bộ đệm riêng của trình duyệt tới hạn của phần; xóa khi đăng xuất là việc sau |
| `UNI-2965`: thêm bản `web-student` và đo lại hết giờ dồn, chọn phần dồn | Lần đo cuối: qua một bản `web-student`, heartbeat và `GET state` chờ p95 8,7–10,1 s khi cả phòng hết giờ trong 10 giây, request tới 15–21 s khi cả phòng chọn phần; API dưới 0,11 s. Người yêu cầu chấp nhận là rủi ro (`P2-D-135`), `perf/reports/2026-11-final.md` mục 8.1 |
| `UNI-2938`: lỗi 502 hiếm của proxy `web-student` | 0–6 request mỗi lượt N = 1000, không tới API; một lần rơi vào request bắt đầu lượt. `perf/reports/2026-11-final.md` mục 8.2 |
| Pool cơ sở dữ liệu khi đóng bài trùng chọn phần | Cả đợt 4 / 8 lượt chọn phần dồn có request chờ kết nối trong cửa sổ đóng bài (`PERF-5` đỉnh 3–8; lần đo cuối một lượt 10 chờ, 20 / 20 đang dùng), 0 timeout. `perf/reports/2026-11-final.md` mục 3 |

## AI cho học viên — CR-1 phân tích luyện thi (`UNI-3148`, thuộc `UNI-3087`)

| Task | Issue | Việc | Trạng thái |
|---|---|---|---|
| CR1-T0 | UNI-3152 | Hợp đồng dữ liệu CR-1: DTO, SPI, OpenAPI, JSON mẫu | merge PR #483 |
| CR1-T1 | UNI-3153 | Backend phân tích: mức, dạng câu, độ khó, kỳ thi, ổn định, xu hướng, luyện tiếp | merge PR #483 |
| CR1-T2 | UNI-3154 | Backend: khối Đánh giá lượt này | merge PR #483 |
| CR1-T3 | UNI-3155 | Nhận xét AI v2 | merge PR #483 |
| CR1-T4 | UNI-3156 | Web học viên: mức, khối mới, đánh giá lượt | merge PR #483 |
| CR1-T5 | UNI-3157 | Android: mức, khối mới, đánh giá lượt | merge PR #483 |
| CR1-T6 | UNI-3158 | iOS: mức, khối mới, đánh giá lượt | merge PR #483 |
| CR1-T7 | UNI-3173 | Web: trình bày gọn Chưa đủ dữ liệu (R-23) | merge PR #483 |
| CR1-T8 | UNI-3174 | Android: trình bày gọn Chưa đủ dữ liệu (R-23) | merge PR #483 |
| CR1-T9 | UNI-3175 | iOS: trình bày gọn Chưa đủ dữ liệu (R-23) | merge PR #483 |
| QA-CR1 | UNI-3159 | Nghiệm thu, PR, deploy (CI đầy đủ: người dùng chạy sau) | merge PR #483, deploy demo |

### Sau CR-1 (10/12)

| Issue | Việc | Trạng thái |
|---|---|---|
| UNI-3195 | Chữ chờ AI: "AI đang soạn nội dung, chờ trong giây lát…" (web, Android, iOS) | merge PR #506, deploy demo |
| UNI-3196 | Ảnh PNG trong suốt: AI đọc sai, chế độ tối không thấy chữ đen | cha của 3197–3200 |
| UNI-3197 | Backend: ghép nền theo độ tương phản trước khi gửi model đọc ảnh, chép LaTeX, làm mới mô tả/giải thích cũ | merge PR #508, deploy demo |
| UNI-3198 | Web: tấm nền ảnh theo độ tương phản (`data-ink`) | merge PR #498 |
| UNI-3199 | Android: tấm nền ảnh theo độ tương phản | merge PR #499 |
| UNI-3200 | iOS: tấm nền ảnh theo độ tương phản | merge PR #497 |
| UNI-3204 | CR-2: tách cổng mức năng lực khỏi cổng nhãn (R-24, ruleVersion 3) | merge PR #505, deploy demo |
| UNI-3214 | CR-3: nhận xét AI sơ bộ khi chưa đủ điều kiện đánh giá (R-25, D-31, D-32) | merge PR #524, #525, #526, #531 + sửa sau demo, deploy demo |

## Backlog

| Issue | Việc | Ghi chú |
|---|---|---|
| UNI-2554 | Đăng nhập Google và gộp tài khoản theo email | Quy tắc đã chốt, xem spec mục 4.5. Cần báo BA cập nhật SRS |

## Các đợt sau (chưa tạo issue)

| Đợt | PBI | Ghi chú |
|---|---|---|
| 2 · Nội dung | 03 Ngân hàng câu hỏi, 04 Bài thi và ma trận | Mockup giao diện ở UNI-2590, UNI-2599; đặc tả backend ở UNI-2605; triển khai ở UNI-2606 (mục Đợt 2 ở trên) |
| 3 · Thi | 10–13 Làm bài, lưu bài, chấm, kết quả | Port một phần từ `lms-exam` |
| 4 · Thương mại | 05, 06, 07–09 | Port nhiều từ `lms-exam/commercial` và `exam-portal` |
| 5 · AI | 14–18 | Làm mới |
| 6 · Mobile | 19–23 | Native Android và iOS (quyết định 2026-11-25). Đợt đầu, khung và xác thực, ở mục App học viên native phía trên (UNI-2785); các PBI còn lại chưa tạo issue |
| 7 · Vận hành | 24–26 | Port `commercial/support`, phần xuất báo cáo |

- **UNI-3085** · Báo cáo theo kỳ, bản in và tự tải khi đổi nhóm; đã kiểm tra local.
