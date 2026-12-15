# Spec: Quản lý phạm vi vận hành — nhóm hỗ trợ và phạm vi báo cáo

> Trạng thái: đã duyệt G1 (bản 0.4); bản 0.5 sửa câu chữ giao diện (D-8) và AC-23 theo D-7; bản 0.6 thêm lý do không bắt buộc cho thao tác trên nhóm (D-9); bản 0.7 cho người có quyền quản lý gán mọi nhóm (D-10, UNI-3375) · Phiên bản: 0.7 · Tác giả: agent (Opus 5.5, zone17-builder spec) · Reviewer: omp gptrelay/gpt-6.2-astra (high)
> Theo dõi: UNI-3336 (nguồn: UNI-3326 mục 8 và 20, 14/12/2026)

## 1. Tóm tắt

Hiện không ai gán được nhân viên vào nhóm hỗ trợ hay phạm vi báo cáo. Service gán đã có nhưng không có API, không có màn hình, và danh sách người được phép gán trong cấu hình đang trống. Vì vậy chỉ platform admin xem được hàng chờ hỗ trợ và báo cáo.

Sau đợt này:

- nhóm hỗ trợ là bản ghi có tên tiếng Việt và tiếng Anh, có màn quản lý riêng;
- ở hồ sơ người dùng, người có quyền gán hoặc thu hồi cả phạm vi hỗ trợ lẫn phạm vi báo cáo;
- ở màn nhóm hỗ trợ, người có quyền thêm hoặc gỡ thành viên của nhóm đó;
- mỗi thay đổi phạm vi cần lý do và được ghi nhật ký;
- các vai trò hệ thống phù hợp có sẵn quyền hỗ trợ và báo cáo.

## 2. Nguồn

| Nguồn | Phiên bản | Ghi chú |
|---|---|---|
| Issue UNI-3336 | 2026-12-14 09:59Z | Hiện trạng và mục tiêu |
| Spec vận hành 1.1.1 | `docs/specs/2026-12-03-van-hanh-pbi-24-26.md` §2 dòng 36–41, dòng 191 | Quyền `SUPPORT.*`, `REPORT.*`, phạm vi nhóm; “mặc định chưa cấp” (D-1 thay câu này) |
| Plan vận hành, task ACCESS | `docs/plans/2026-12-03-van-hanh-pbi-24-26.md:274-300` | Gán phạm vi qua quản trị được ủy nhiệm có audit |
| Quy tắc tương thích mobile | `.thi360-dev/uni-3326-fix/compat.md` | Android 1.0.1 versionCode 26121410, iOS 1.0.1 build 202612141332; mốc API develop @ `07e16daf4`; API mobile chỉ cộng thêm |
| Trả lời của người dùng | 2026-12-14 17:11, qua main session | D-1…D-5 ở §10 |
| Code | develop @ `79d483015` | Xem §4 |

Không cần spike: mọi điểm kỹ thuật trả lời được từ code.

## 3. Phạm vi

- **Trong phạm vi:**
  - nhóm hỗ trợ thành bản ghi; nhóm tiếp nhận thành bản ghi thay cho cấu hình;
  - màn quản lý nhóm hỗ trợ, gồm thêm/gỡ thành viên;
  - phần “Phạm vi vận hành” ở chi tiết người dùng;
  - quy tắc ai được gán;
  - quyền mới `SUPPORT.MANAGE` và quyền mặc định của vai trò hệ thống;
  - hiện tên nhóm thay cho mã `NH-xxxxxx` ở mọi nơi trong web-admin.
- **Ngoài phạm vi:**
  - sổ ủy nhiệm nghiệp vụ `OperationsDelegations` (`thi360.identity.operations.delegation.grantors`) giữ nguyên;
  - luật xem/xử lý phiếu, báo cáo và xuất chỉ đổi đúng như R-2, R-4, R-9 nêu, ngoài ra giữ nguyên;
  - không tự định tuyến phiếu theo loại vào nhiều nhóm;
  - không có màn trên app học viên, không đổi API học viên;
  - không xóa cứng nhóm;
  - không thu hồi dây chuyền: người gán mất quyền thì phạm vi họ đã cấp trước đó vẫn giữ.
- **Không được đổi:**
  - luật kiểm phạm vi ở máy chủ (`LiveOperationsAccess`):
    - xem phiếu cần `SUPPORT.VIEW` và nhóm; xử lý cần thêm `SUPPORT.MODIFY`;
    - báo cáo cần `REPORT.VIEW` và nhóm báo cáo; số tổng hỗ trợ theo nhóm cần thêm nhóm báo cáo Hỗ trợ và nhóm hỗ trợ đó;
    - xuất cần thêm `REPORT.EXPORT`;
  - phiên bản phạm vi (`identity.ops_scope_version`) tăng khi cấp hoặc thu hồi;
  - platform admin vượt mọi cổng quyền và phạm vi;
  - chính sách kênh tiếp nhận (`OpsChannelPolicy`);
  - API mà app Android/iOS 1.0.1 dùng.

## 4. Hiện trạng

- **Service gán.** `OperationsScopeAdministration.queue/metric` (`identity/application/scope/OperationsScopeAdministration.java:39-98`) ghi hoặc xóa dòng `identity.ops_group_grant`.
  - Đòi lý do 1–500 ký tự, chặn tự gán cho mình, đòi `USER.ASSIGN` cùng `SUPPORT.VIEW` (nhóm) hoặc `REPORT.VIEW` (báo cáo).
  - Chỉ kiểm tài khoản đang hoạt động khi cấp, không kiểm khi thu hồi.
  - Ghi audit `OPS_SCOPE_GRANT|REVOKE` với đích `PRINCIPAL` khi có dòng đổi (`:83-90`).
  - Không controller nào gọi service này; chỉ có `OpsScopeAdministrationIT`.
- **Người gán.** Người gán phải nằm trong `thi360.identity.operations.scope-administrators` (`ScopeGrantAuthorities.java:11`), và danh sách phải phủ đúng nhóm hoặc chỉ số. Platform admin cũng không ngoại lệ (`OperationsScopeAdministration.java:64-69`). Cấu hình hiện trống.
- **Nhóm chỉ là UUID.** Cột `group_key` nhận UUID hoặc `COMMERCE`/`EXAM_LEARNING`/`AI`/`SUPPORT` (`db/migration/identity/V202612031101__operations_scope.sql:8-16`). Không có bảng nhóm.
- **Nhóm tiếp nhận nằm trong cấu hình** `thi360.operations.intake.queue-id` (biến `THI360_OPERATIONS_INTAKE_QUEUEID`, `.env.example:133-135`).
  - Nơi đọc: `TicketIntake.java:66,122`, `QuestionConflictService.java:45,62`, `WorkflowQueries` và `LiveOperationsAccess.java:48`.
  - Để trống thì học viên không gửi được phiếu. Ngoài nhóm, học viên còn cần kênh tiếp nhận đang mở (`TicketIntake.java:91-103`, `OpsChannelPolicy`).
- **Xung đột câu hỏi.** `QuestionConflictService.java:58-75` có ba nhánh: trả lại phiếu cũ theo output, gộp vào phiếu đang mở, hoặc tạo phiếu mới vào nhóm tiếp nhận.
- **Platform admin thấy “mọi nhóm đã biết”,** tức nhóm tiếp nhận cộng nhóm đã có người được gán (`LiveOperationsAccess.java:89-100`).
- **Cổng ghi không kiểm trạng thái nhóm.** Cổng ghi phiếu và sự cố (`requireModify`, `LiveOperationsAccess.java:119-149`; gọi từ `TicketWorkflow.java:64-79`, `IncidentWorkflow.java:110-116`) chỉ kiểm người, phạm vi và quyền. Nó khóa dòng phạm vi bằng `FOR SHARE` trong transaction của lệnh.
- **Hiển thị nhóm.** Admin hiện nhóm bằng `NH-` + 6 ký tự đầu UUID (`support/intake/SupportDisplay.java:14-19`) hoặc “nhóm tiếp nhận mặc định” (`apps/web-admin/src/features/support/shared.tsx:140-149`).
  - Ô chọn đích chuyển phiếu (`GET …/support/tickets/{id}/transfer-queues`) và đích tạo sự cố (`GET …/support/incidents/queues`) liệt kê theo mã này.
  - Bộ lọc nhóm của báo cáo hỗ trợ nhận `teamId` (`reporting/query/AppliedReports.java:60-89`). Người chỉ có `REPORT.VIEW` + báo cáo Hỗ trợ + nhóm vẫn đọc được số tổng của nhóm, nhưng không mở được phiếu (`SupportReportScopeIT.java:23-37`).
- **Quyền hỗ trợ và báo cáo.** `SUPPORT.VIEW` (bit 27), `SUPPORT.MODIFY` (28), `REPORT.VIEW` (29), `REPORT.EXPORT` (30) đã có trong DB.
  - Không vai trò hệ thống nào có các quyền này, kể cả `system_admin` (`PermissionCatalogSync.java:77-115`).
  - Vì bốn quyền đã tồn tại, `grantNewPermissionsToSystemRoles` không tự gán chúng (`:252-278`).
  - Bit lớn nhất hiện là 32 (`GRADING.MANAGE`).
- **Chi tiết người dùng.** Tab `roles` hiển thị `UserRbacTab`; tài khoản đã xóa mềm chỉ có phần tóm tắt vai trò (`users/components/user-roles-permissions-placeholder.tsx:37-47`).
  - Tab Lịch sử chỉ hiện khi có `AUDIT.VIEW`. Tab lọc sự kiện theo `targetType: "USER"` và `targetId` (`features/users/api.ts:227-239`), hiện tác nhân, hành động và lý do (`user-history-tab.tsx:93-141`).
  - Sự kiện phạm vi hiện ghi đích `PRINCIPAL` nên không hiện ở tab này.
- **Menu Vận hành.** Menu lấy `/api/v1/admin/operations/entries`, làm mới mỗi 15 giây và khi quay lại tab (`features/session/session-provider.tsx:39-52`).
- **Mobile.** API desk `/api/v1/admin/support/**` chỉ web-admin dùng; app mobile không đọc nhóm.

## 5. Thuật ngữ

| Thuật ngữ | Nghĩa ở đây |
|---|---|
| Nhóm hỗ trợ | Bản ghi đại diện một hàng chờ phiếu (trong code là `queue`/`team`). Mỗi phiếu và mỗi sự cố thuộc đúng một nhóm |
| Nhóm tiếp nhận | Nhóm hỗ trợ nhận mọi phiếu mới (học viên gửi, xung đột câu hỏi tạo mới). Luôn có đúng một, và luôn Đang hoạt động |
| Phạm vi hỗ trợ | Tập nhóm hỗ trợ một người được gán (`ops_group_grant` kind `QUEUE`) |
| Nhóm báo cáo | Một trong bốn nhóm chỉ số: Thương mại `COMMERCE`, Thi và học tập `EXAM_LEARNING`, AI `AI`, Hỗ trợ `SUPPORT` |
| Phạm vi báo cáo | Tập nhóm báo cáo một người được gán (kind `METRIC`) |
| Thành viên nhóm | Người dùng APP có phạm vi hỗ trợ chứa nhóm đó |
| Người gán | Người thực hiện cấp hoặc thu hồi phạm vi |
| Đích mới | Nhóm nhận việc mới: đích chuyển phiếu, nhóm của sự cố mới, nhóm được cấp mới |

## 6. Yêu cầu

### R-1 Nhóm hỗ trợ là bản ghi có tên song ngữ

Mỗi nhóm có:

- tên tiếng Việt và tên tiếng Anh, bắt buộc cả hai, 1–80 ký tự sau khi bỏ khoảng trắng đầu cuối;
- trạng thái Đang hoạt động hoặc Tạm ngưng;
- cờ nhóm tiếp nhận.

Tên tiếng Việt không được trùng giữa các nhóm, so trên dạng chuẩn hóa (chữ thường, bỏ khoảng trắng đầu cuối). Tên tiếng Anh cũng vậy. UUID của nhóm không hiện ở đâu trong giao diện.

- Nguồn: brief mục 4; UNI-3336.
- Tiêu chí:
  - **AC-1** Có `SUPPORT.MANAGE`, nhập tên vi “Hỗ trợ thanh toán”, tên en “Payment support” rồi lưu: nhóm mới hiện trong danh sách, Đang hoạt động, không phải nhóm tiếp nhận. Đổi giao diện sang en thì hiện “Payment support”.
  - **AC-2** *(Từ chối)* Lưu tên “ hỗ trợ THANH TOÁN ” khi đã có “Hỗ trợ thanh toán”: máy chủ trả 409 `SUPPORT_GROUP_NAME_TAKEN`, ô tên báo lỗi bằng câu thân thiện vi/en, không bản ghi nào đổi. Thiếu một trong hai tên hoặc quá 80 ký tự: 400 kèm lỗi theo trường.
  - **AC-3** *(Đồng thời)* Hai người cùng mở sửa một nhóm, người thứ hai lưu sau: nhận 409 phiên bản cũ; giao diện báo dữ liệu đã đổi và nạp lại, không ghi đè.

### R-2 Nhóm tiếp nhận là bản ghi, bỏ cấu hình

Sau khi triển khai luôn có đúng một nhóm tiếp nhận, và nhóm đó Đang hoạt động. Phiếu học viên mới và phiếu xung đột câu hỏi **được tạo mới** vào nhóm tiếp nhận hiện hành. Biến `THI360_OPERATIONS_INTAKE_QUEUEID` và khóa `thi360.operations.intake.queue-id` bị bỏ khỏi code, `.env.example` và cấu hình triển khai.

Người có `SUPPORT.MANAGE` đổi được nhóm tiếp nhận sang một nhóm Đang hoạt động khác:

- lệnh đổi là một giao dịch: hoặc đổi trọn vẹn, hoặc giữ nguyên nhóm cũ;
- các lệnh đổi chạy lần lượt; sau mỗi commit có đúng một nhóm tiếp nhận;
- phiếu đã có không đổi nhóm;
- việc học viên có gửi được phiếu hay không vẫn theo chính sách kênh, không phụ thuộc lệnh đổi.

- Nguồn: brief mục 4.
- Tiêu chí:
  - **AC-4** Trên DB demo sau khi triển khai, không xóa dữ liệu:
    - có nhóm tiếp nhận “Tiếp nhận chung” / “General intake” mang đúng UUID tiếp nhận cũ;
    - phiếu và sự cố thuộc UUID đó hiện tên nhóm này; người đã được gán UUID đó vẫn thấy đúng các phiếu ấy;
    - phiếu, sự cố hay phạm vi trỏ tới UUID khác (nếu có) giữ nguyên liên kết, hiện tên của bản ghi riêng theo §8, không bị gộp vào nhóm tiếp nhận.
  - **AC-5** Máy chủ không có biến `THI360_OPERATIONS_INTAKE_QUEUEID`, kênh tiếp nhận đang mở: học viên gửi yêu cầu từ web, Android 1.0.1 (versionCode 26121410) và iOS 1.0.1 (build 202612141332). Phiếu được tạo trong nhóm tiếp nhận; phản hồi API giống hệt trước (cùng trường, cùng mã trạng thái).
  - **AC-6** *(Kênh đóng)* Vẫn có nhóm tiếp nhận hợp lệ nhưng kênh tiếp nhận đang đóng: gửi phiếu bị từ chối với đúng mã trạng thái và mã lỗi như trước, không tạo phiếu.
  - **AC-7** Đặt “Hỗ trợ thanh toán” làm nhóm tiếp nhận qua `ConfirmDialog`:
    - phiếu học viên gửi sau đó vào nhóm này; phiếu cũ vẫn ở nhóm cũ;
    - nhóm cũ hết nhãn tiếp nhận; trong danh sách chỉ một nhóm mang nhãn này.
  - **AC-8** *(Xung đột câu hỏi)* Đổi nhóm tiếp nhận giữa hai lần báo xung đột:
    - xung đột mới độc lập tạo phiếu mới ở nhóm mới;
    - báo lại theo output cũ trả đúng phiếu cũ;
    - báo trùng câu/phiên bản đang có phiếu mở thì gộp vào phiếu đó, không đổi nhóm của nó, không tạo phiếu thứ hai.
  - **AC-9** *(Từ chối, đồng thời)* Các lệnh sau trả 409 `SUPPORT_GROUP_INTAKE_CONFLICT` và không đổi gì:
    - tạm ngưng nhóm tiếp nhận;
    - đặt nhóm Tạm ngưng làm nhóm tiếp nhận;
    - đặt nhóm A làm nhóm tiếp nhận trong lúc một người khác vừa tạm ngưng A, nếu lệnh tạm ngưng commit trước.

    Hai người cùng đặt hai nhóm khác nhau làm tiếp nhận: cả hai lệnh chạy lần lượt; kết quả cuối là nhóm của lệnh commit sau, và vẫn đúng một nhóm tiếp nhận. Giao diện không chào các lựa chọn bị từ chối.

### R-3 Màn quản lý nhóm hỗ trợ

Web-admin có màn “Nhóm hỗ trợ” trong khu Vận hành › Hỗ trợ.

- **Danh sách** nêu:
  - tên theo ngôn ngữ đang dùng, tên ngôn ngữ còn lại ở dòng phụ;
  - trạng thái bằng chip có chữ;
  - nhãn tiếp nhận;
  - số thành viên đang hoạt động.
- **Thao tác:** Thêm nhóm, Sửa tên, Tạm ngưng nhóm / Mở lại nhóm, Đặt làm nhóm tiếp nhận. Mỗi thao tác đổi trạng thái đi qua `ConfirmDialog`. Hộp tạm ngưng, mở lại và đặt tiếp nhận có ô lý do **không bắt buộc** (D-9): bỏ trống vẫn xác nhận được; quá 500 ký tự sau khi bỏ khoảng trắng hai đầu thì báo lỗi tại ô và không gửi.
- **Xem một nhóm:** danh sách thành viên, gồm tên, tên đăng nhập và liên kết tới chi tiết người dùng. Thêm/gỡ thành viên theo R-11.
- Màn có đủ bốn trạng thái, dùng được từ 360 px, sáng/tối, vi/en.

Quyền:

- mở màn, xem danh sách nhóm (kể cả Tạm ngưng) và danh sách thành viên: `SUPPORT.MANAGE` (D-3);
- tạo nhóm, sửa tên, đổi trạng thái, đặt tiếp nhận: `SUPPORT.MANAGE`;
- platform admin luôn được.

Mục menu “Nhóm hỗ trợ” chỉ phụ thuộc `SUPPORT.MANAGE` (platform admin luôn thấy). Mục này không phụ thuộc mục “Hỗ trợ” dẫn tới hàng chờ, và không mở quyền vào hàng chờ: người chỉ có `SUPPORT.MANAGE` thấy mục quản lý nhưng không thấy hàng chờ; người chỉ có quyền desk và nhóm thì thấy hàng chờ nhưng không thấy mục quản lý.

- Nguồn: brief mục 4; D-3, D-4.
- Tiêu chí:
  - **AC-10** Người chỉ có `SUPPORT.MANAGE` (không có quyền desk, không có nhóm, không có `USER.ASSIGN`) đi từ menu tới màn “Nhóm hỗ trợ”:
    - thấy mọi nhóm kể cả Tạm ngưng, mỗi nhóm có tên, trạng thái, nhãn tiếp nhận, số thành viên;
    - xem được thành viên nhưng không có nút thêm/gỡ;
    - không có UUID hay mã `NH-` nào trên màn; menu không có mục hàng chờ “Hỗ trợ”.

    Người chỉ có `SUPPORT.VIEW`, `SUPPORT.MODIFY` và một nhóm vẫn dùng hàng chờ như cũ, không thấy mục “Nhóm hỗ trợ”.
  - **AC-11** *(Từ chối)* Người không có `SUPPORT.MANAGE` (và không phải platform admin) gọi API danh sách quản lý, tạo, sửa, đổi trạng thái hoặc đặt tiếp nhận: 403, không bản ghi nào đổi. Mục menu “Nhóm hỗ trợ” không hiện với họ.

### R-4 Nhóm Tạm ngưng

Nhóm Tạm ngưng không nhận việc mới. Máy chủ kiểm trạng thái **đích mới** ngay lúc ghi, trong cùng transaction với lệnh, và áp dụng cả với platform admin:

- chuyển phiếu vào nhóm Tạm ngưng: từ chối;
- tạo sự cố trong nhóm Tạm ngưng: từ chối;
- cấp mới nhóm Tạm ngưng cho ai đó: từ chối;
- thao tác **trên phiếu hoặc sự cố đã ở trong nhóm** (xem, trả lời, nhận, kết luận, chuyển ra nhóm Đang hoạt động khác) vẫn làm được với người còn phạm vi nhóm đó;
- thu hồi phạm vi nhóm Tạm ngưng vẫn làm được.

Mở lại nhóm thì nhóm nhận việc mới như cũ.

- Nguồn: A-6 (D-5).
- Tiêu chí:
  - **AC-12** P có `SUPPORT.VIEW`, `SUPPORT.MODIFY`, nhóm “Hỗ trợ thanh toán” và “Tiếp nhận chung”; “Hỗ trợ thanh toán” có hai phiếu còn mở T1, T2. Tạm ngưng “Hỗ trợ thanh toán” (không phải tiếp nhận):
    - P trả lời và kết luận được T1; P chuyển được T2 sang “Tiếp nhận chung”;
    - Q chỉ có `SUPPORT.VIEW` và nhóm “Hỗ trợ thanh toán”: đọc được phiếu của nhóm nhưng mọi lệnh ghi bị chặn như luật hiện hành;
    - nhóm không còn trong ô chọn đích chuyển, đích sự cố hay ô chọn cấp mới.

    Mở lại nhóm: nhóm xuất hiện lại trong các ô chọn đó và chọn làm đích mới được.
  - **AC-13** *(Lệnh đã mở)* Người dùng mở ô chọn đích lúc “Hỗ trợ thanh toán” còn Đang hoạt động, người khác tạm ngưng nhóm, rồi người đầu xác nhận. Áp cho chuyển phiếu, tạo sự cố và cấp phạm vi, kể cả khi người xác nhận là platform admin. Máy chủ trả 409 `SUPPORT_GROUP_INACTIVE`, không phiếu, sự cố, phạm vi hay audit nào đổi; giao diện báo nhóm đã tạm ngưng và nạp lại ô chọn.

### R-5 Tên nhóm thay mã trong web-admin

Mọi chỗ web-admin đang hiện mã `NH-xxxxxx` hoặc “nhóm tiếp nhận mặc định” đổi sang tên nhóm theo ngôn ngữ đang dùng:

- danh sách và chi tiết phiếu;
- đích chuyển phiếu;
- danh sách, chi tiết và màn tạo sự cố;
- bộ lọc nhóm của báo cáo hỗ trợ;
- đích phiếu trong nhật ký.

Ô chọn nhóm là ô chọn có tìm kiếm theo tên vi hoặc en. Code hiển thị mã suy từ UUID (`SupportDisplay.queueShortCode`, cờ `defaultIntakeQueue`, `formatQueueLabel` theo mã) bị gỡ, không để lại code chết. Các API này chỉ web-admin dùng, nên được đổi trường cùng lúc với web-admin.

- Nguồn: quy tắc dự án về UUID và ô chọn có tìm kiếm; UNI-3326.
- Tiêu chí:
  - **AC-14** Người có nhóm “Tiếp nhận chung” và “Hỗ trợ thanh toán” mở một phiếu ở nhóm tiếp nhận, bấm chuyển nhóm, gõ “thanh”: ô chọn chỉ còn “Hỗ trợ thanh toán”. Chọn và xác nhận thì chi tiết phiếu hiện “Hỗ trợ thanh toán”; giao diện en hiện “Payment support”.
  - **AC-15** Trên dữ liệu có ít nhất hai nhóm, không trang nào trong `/support`, `/support/incidents`, `/support/groups`, `/reports`, tab Lịch sử và màn Nhật ký hiện chuỗi `NH-` hay UUID của nhóm.

### R-6 Ai được gán phạm vi (D-2, D-10)

Bỏ danh sách `thi360.identity.operations.scope-administrators` cùng `ScopeGrantAuthorities`. Người gán là người dùng APP (không phải platform admin) phải thỏa đủ:

1. có `USER.ASSIGN`;
2. có `SUPPORT.VIEW` khi cấp/thu hồi nhóm hỗ trợ, hoặc `REPORT.VIEW` khi cấp/thu hồi nhóm báo cáo;
3. thỏa một trong hai:
   - có quyền quản lý tương ứng: `SUPPORT.MANAGE` với nhóm hỗ trợ, `REPORT.MANAGE` với nhóm báo cáo. Khi đó cấp và thu hồi được **mọi** nhóm loại đó, kể cả nhóm mình không ở trong và nhóm vừa tạo chưa có ai;
   - nhóm được cấp/thu hồi nằm trong phạm vi của chính mình;
4. người được gán không phải chính mình.

Các điều kiện được kiểm ngay lúc ghi, trong cùng transaction với lệnh. Quyền quản lý chỉ mở việc gán cho người khác: `SUPPORT.MANAGE` không cho xem yêu cầu của nhóm mình không thuộc về, `REPORT.MANAGE` không cho xem số liệu của nhóm báo cáo mình chưa có.

Nếu việc thu hồi quyền hay phạm vi của người gán commit trước, lệnh cấp/thu hồi của họ thất bại: không tạo hay xóa dòng phạm vi, không tăng phiên bản, không ghi audit. Platform admin vượt mọi điều kiện này và cấp được mọi nhóm hỗ trợ Đang hoạt động, mọi nhóm báo cáo.

**Quy tắc chung của mọi lệnh cấp/thu hồi.** Áp dụng cho cả hai luồng gán: chi tiết người dùng (R-7) và màn nhóm (R-11).

- **Hộp thoại lý do:** mỗi lần cấp hoặc thu hồi mở `ConfirmDialog` nêu rõ người, nhóm và hành động. Ô lý do bắt buộc, 1–500 ký tự sau khi bỏ khoảng trắng đầu cuối. Theo `DESIGN.md` (D-7), nút xác nhận luôn bấm được: thiếu lý do hoặc lý do quá 500 ký tự thì báo lỗi ngay tại ô lý do và không gửi.
- **Lệnh lặp:** cấp lại cái đã có, hay thu hồi cái chưa có, thì không đổi gì và không ghi audit. Giao diện báo trạng thái hiện tại thay vì báo thành công.
- **Tài khoản không hoạt động** (ngừng hoạt động hoặc đã xóa mềm): cấp bị từ chối với 409 `OPS_SCOPE_TARGET_INACTIVE`; thu hồi vẫn làm được.
- **Người được gán:** chỉ người dùng APP. Platform admin không phải người được gán, không xuất hiện trong ô chọn người hay trong danh sách thành viên.
- **Nhóm Tạm ngưng:** không cấp mới (R-4); thu hồi được.

- Nguồn: D-2, D-10; quy tắc platform admin vượt mọi cổng.
- Tiêu chí:
  - **AC-16** Platform admin không có trong cấu hình nào cấp nhóm hỗ trợ và nhóm báo cáo cho B: thành công, có audit với tác nhân loại PLATFORM.
  - **AC-17** *(Từ chối)* D có `USER.ASSIGN` và `SUPPORT.VIEW`, không có `SUPPORT.MANAGE`, có nhóm “Tiếp nhận chung” nhưng không có “Hỗ trợ thanh toán”:
    - D cấp “Tiếp nhận chung” cho B thành công;
    - D cấp hoặc thu hồi “Hỗ trợ thanh toán” bị 403;
    - ô chọn của D chỉ chào “Tiếp nhận chung”.

    Thiếu `USER.ASSIGN`: mọi API ghi phạm vi trả 403, giao diện chỉ đọc. Tự gán cho mình: 403.
  - **AC-18** *(Thứ tự commit)* Lệnh cấp của D cho B chạy song song với lệnh thu hồi của người khác, xét hai trường hợp: thu hồi `USER.ASSIGN` của D, hoặc thu hồi nhóm (hoặc nhóm báo cáo) của D. Mỗi trường hợp thử cả nhóm hỗ trợ lẫn nhóm báo cáo. Người gán nhờ quyền quản lý (D-10) cũng theo đúng thứ tự này khi bị thu hồi `SUPPORT.MANAGE` hoặc `REPORT.MANAGE`.
    - Thu hồi commit trước: lệnh của D trả 403, không có dòng phạm vi, phiên bản hay audit mới cho B.
    - Lệnh của D commit trước: phạm vi của B được giữ (không thu hồi dây chuyền).
  - **AC-41** S thuộc vai trò `system_admin`, chưa ở nhóm hỗ trợ nào: tạo nhóm mới, thêm B rồi gỡ B ra, mỗi lần một lý do, đều thành công và có audit. S làm được như vậy ở cả màn nhóm lẫn hồ sơ B; ô chọn nhóm chào mọi nhóm Đang hoạt động B chưa có.
  - **AC-42** S chưa có nhóm báo cáo nào: cấp và thu hồi được cả bốn nhóm báo cáo cho B.
  - **AC-43** *(Từ chối)* S tự gán cho mình nhóm hỗ trợ hoặc nhóm báo cáo: 403, giao diện không có nút. Người có `USER.ASSIGN`, `REPORT.VIEW` nhưng không có `REPORT.MANAGE` và không có nhóm báo cáo đó: 403.
  - **AC-44** *(Không mở dữ liệu)* S chưa ở nhóm nào: không xem được yêu cầu hỗ trợ của nhóm nào và không xem được số liệu của nhóm báo cáo nào, trước và sau khi gán cho người khác.

### R-7 Gán và thu hồi ở chi tiết người dùng

Tab “Vai trò & quyền” ở chi tiết người dùng có thêm phần “Phạm vi vận hành”:

- **Nhóm hỗ trợ:**
  - danh sách nhóm người này được gán, ghi chú nếu nhóm Tạm ngưng;
  - nút “Thêm nhóm” mở ô chọn có tìm kiếm, chỉ chào nhóm Đang hoạt động mà người gán được cấp (R-6) và người này chưa có;
  - mỗi nhóm có nút “Gỡ khỏi nhóm”.
- **Nhóm báo cáo:** bốn nhóm với trạng thái Có/Không; người gán được phép thì bật/tắt bằng công tắc.

Mọi lệnh theo quy tắc chung ở R-6.

**Ghi chú tác dụng:** khi người được gán thiếu quyền, phần này nêu đúng chức năng chưa dùng được, nhưng vẫn cho gán (A-5):

- nhóm hỗ trợ khi thiếu `SUPPORT.VIEW`: “Cần thêm quyền Xem phiếu hỗ trợ thì mới xem được phiếu của các nhóm này”;
- nhóm hỗ trợ khi có `SUPPORT.VIEW` nhưng thiếu `SUPPORT.MODIFY`: “Hiện chỉ xem được phiếu. Cần thêm quyền Xử lý phiếu hỗ trợ để xử lý”;
- nhóm báo cáo khi thiếu `REPORT.VIEW`: “Cần thêm quyền Xem báo cáo thì mới xem được các nhóm này”;
- nhóm hỗ trợ cộng nhóm báo cáo Hỗ trợ khi có `REPORT.VIEW`: còn mở số tổng hỗ trợ của nhóm đó trong Báo cáo. Ghi chú không được nói phạm vi “không có tác dụng” trong trường hợp này.

**Tài khoản không hoạt động:** phần này vẫn hiện, kể cả ở phần tóm tắt dành cho tài khoản đã xóa mềm (nơi hiện không mount `UserRbacTab`). Phần này cho thu hồi, không cho cấp.

API mới nằm dưới `/api/v1/admin/**`, có `@RequirePermission`, dùng lại `OperationsScopeAdministration` cho thao tác ghi, có trong OpenAPI và `packages/api-client`.

- Nguồn: brief mục 4.
- Tiêu chí:
  - **AC-19** Người gán được phép mở chi tiết người dùng B (đang hoạt động, có `SUPPORT.VIEW` và `SUPPORT.MODIFY`), thêm nhóm “Hỗ trợ thanh toán” với lý do “Nhận ca thanh toán từ 15/12”:
    - phần Phạm vi vận hành của B hiện nhóm này ngay;
    - từ request dữ liệu kế tiếp, máy chủ trả phiếu của nhóm trong hàng chờ của B;
    - mục Hỗ trợ trên menu của B hiện ra sau lần tải danh sách mục vận hành (`/api/v1/admin/operations/entries`) thành công kế tiếp. Quyền dữ liệu ở máy chủ vẫn đổi từ request kế tiếp, bất kể menu. Theo hành vi hiện có của `session-provider.tsx:48-53`:
      - lỗi mạng hoặc 5xx: menu giữ các mục của lần tải thành công trước;
      - 401/403: menu bỏ các mục vận hành, không dùng lại kết quả cũ.
  - **AC-20** Thu hồi nhóm đó của B kèm lý do, B đang mở trang:
    - ngay request dữ liệu kế tiếp, máy chủ không trả phiếu, số đếm hay byte tệp của nhóm cho B, kể cả qua URL cũ hay trang đang mở;
    - B không còn nhóm nào thì mục Hỗ trợ biến khỏi menu sau lần tải danh sách mục vận hành thành công kế tiếp. Ẩn menu không được dùng làm bằng chứng thu hồi.
  - **AC-21** Bật nhóm báo cáo “Thương mại” cho C (có `REPORT.VIEW`, không có `REPORT.EXPORT`) kèm lý do: C mở Báo cáo thấy nhóm Thương mại; gọi xuất bị 403 như hiện hành. Tắt lại thì nhóm biến mất khỏi Báo cáo của C.
  - **AC-22** *(Thu hồi khi đang xuất)* E có `REPORT.VIEW`, `REPORT.EXPORT` và nhóm Thương mại, đã tạo job xuất tổng Thương mại được chấp nhận. Thu hồi nhóm Thương mại của E: job đang chạy hoặc tệp đã xong bị khóa theo luật hiện hành, không trả byte qua URL cũ.
  - **AC-23** *(Từ chối)* Lý do trống, toàn khoảng trắng hoặc quá 500 ký tự (D-7):
    - bấm nút xác nhận (nút luôn bấm được) thì ô lý do báo lỗi ngay tại chỗ, focus về ô lý do, hộp thoại vẫn mở và không có request nào được gửi;
    - gọi thẳng API trả 400, không đổi gì, không audit.
  - **AC-24** *(Tài khoản không hoạt động)* F có nhóm “Tiếp nhận chung”, rồi bị ngừng hoạt động; G tương tự nhưng bị xóa mềm.
    - Cấp nhóm mới cho F hoặc G: 409 `OPS_SCOPE_TARGET_INACTIVE`, không đổi gì.
    - Thu hồi “Tiếp nhận chung” của F hoặc G: thành công, dòng phạm vi biến mất, đúng một sự kiện audit.
  - **AC-25** *(Lặp)* Hai người cùng cấp một nhóm cho B gần như cùng lúc: chỉ có một dòng phạm vi và một sự kiện audit; người kia thấy trạng thái đã có sau khi tải lại.

### R-8 Quyền mặc định của vai trò hệ thống (D-1, D-3)

Thêm quyền mới `SUPPORT.MANAGE` “Quản lý nhóm hỗ trợ” và `REPORT.MANAGE` “Quản lý nhóm báo cáo” (D-10) ở các bit kế tiếp. Vai trò hệ thống được **thêm** các quyền dưới đây; mọi quyền vai trò đang có và mọi tùy chỉnh khác giữ nguyên:

| Vai trò hệ thống | Thêm quyền |
|---|---|
| `system_admin` | `SUPPORT.VIEW`, `SUPPORT.MODIFY`, `SUPPORT.MANAGE`, `REPORT.VIEW`, `REPORT.EXPORT`, `REPORT.MANAGE` |
| `operations` | `SUPPORT.VIEW`, `SUPPORT.MODIFY`, `REPORT.VIEW` |
| `content_admin`, `grader`, `student` | không đổi |

- Quyền không mở dữ liệu khi chưa được gán phạm vi: người có quyền mà chưa có nhóm thì không thấy hàng chờ hay nhóm báo cáo nào, đúng luật hiện hành.
- Cài mới thì seed mặc định này.
- DB đang chạy được thêm **một lần** khi triển khai. Nếu sau đó quản trị viên chủ động gỡ một quyền, khởi động lại hay triển khai lại không gán lại quyền đó.
- Ảnh chụp quyền của người thuộc vai trò được làm mới, nên quyền mới có tác dụng từ request kế tiếp.

- Nguồn: D-1, D-3. D-1 thay câu “mặc định chưa cấp” ở spec vận hành dòng 191 và plan dòng 284.
- Tiêu chí:
  - **AC-26** DB demo sau khi triển khai: `system_admin` và `operations` có đủ quyền cũ cộng các quyền ở bảng, không mất quyền nào. Người thuộc `operations` chưa được gán nhóm:
    - không thấy mục Hỗ trợ trên menu, vì luật điều hướng hiện hành cần ít nhất một nhóm (`LiveOperationsAccess.java:107-113`);
    - mở thẳng `/support` thì thấy trạng thái rỗng có lời giải thích rằng người này chưa thuộc nhóm hỗ trợ nào, không lỗi, không phiếu.
  - **AC-27** DB mới tinh: vai trò hệ thống có đúng bộ quyền cũ cộng bảng trên.
  - **AC-28** *(Không gán lại)* Trên DB đã nâng cấp, gỡ `REPORT.EXPORT` khỏi `system_admin` rồi khởi động lại ứng dụng: quyền vẫn bị gỡ. Một vai trò hệ thống đã tùy biến (thêm quyền khác) vẫn giữ tùy biến sau khi nâng cấp.

### R-9 Ai đọc được gì

| Dữ liệu | Ai đọc được | Nội dung |
|---|---|---|
| Phạm vi vận hành của B (chi tiết người dùng) | `USER.VIEW` (ngoại lệ hẹp, chỉ trên hồ sơ B) | Tên các nhóm hỗ trợ và nhóm báo cáo B đang có. Không mở danh mục nhóm |
| Danh mục quản lý nhóm, thành viên nhóm | `SUPPORT.MANAGE` | Mọi nhóm kể cả Tạm ngưng; thành viên |
| Ô chọn nhóm để cấp | `USER.ASSIGN` + `SUPPORT.VIEW` | Nhóm Đang hoạt động trong phạm vi người gán (platform admin và người có `SUPPORT.MANAGE`: mọi nhóm Đang hoạt động) |
| Ô chọn người để thêm vào nhóm (R-11) | `USER.ASSIGN` + `SUPPORT.VIEW` + (nhóm trong phạm vi người gán hoặc `SUPPORT.MANAGE`) | Người dùng APP đang hoạt động, tìm theo tên, tên đăng nhập, email (email che như desk hiện nay). Loại chính người gán và người đã là thành viên |
| Đích chuyển một phiếu | Luật desk hiện hành (`SUPPORT.VIEW` + `SUPPORT.MODIFY`, phiếu trong phạm vi) | Nhóm Đang hoạt động trong phạm vi người dùng, trừ nhóm hiện tại của phiếu. Có thể rỗng |
| Đích tạo sự cố (không gắn phiếu) | Luật desk hiện hành (`SUPPORT.VIEW` + `SUPPORT.MODIFY`) | Mọi nhóm Đang hoạt động trong phạm vi người dùng. Có thể rỗng |
| Bộ lọc nhóm của báo cáo hỗ trợ | `REPORT.VIEW` + nhóm báo cáo Hỗ trợ + nhóm hỗ trợ | Chỉ tên các nhóm hỗ trợ người đó có (platform admin: mọi nhóm). Không đòi `SUPPORT.VIEW` |

Platform admin đọc được tất cả. Cách trả lỗi:

- thiếu quyền chức năng của một API: 403;
- danh mục quản lý nhóm: không lọc theo nhóm của người quản lý; người có `SUPPORT.MANAGE` mà không có nhóm nào vẫn thấy mọi nhóm;
- đích tạo sự cố, ô chọn nhóm để cấp, bộ lọc báo cáo: đủ quyền nhưng không có nhóm nào thì trả `200` với danh sách rỗng;
- đích chuyển một phiếu: phiếu ngoài phạm vi (kể cả khi người gọi không có nhóm nào) và phiếu không tồn tại trả cùng một 404, như desk hiện nay (`WorkflowQueries.java:655-660,671-686`), để người gọi không phân biệt được hai trường hợp. Chỉ khi đọc được phiếu mà không có đích hợp lệ thì trả `200` với danh sách rỗng;
- ngoài việc lọc nhóm Tạm ngưng và trả tên nhóm, hợp đồng của các API desk giữ nguyên.

- Tiêu chí:
  - **AC-29** Người chỉ có `USER.VIEW` mở hồ sơ B: thấy tên nhóm của B. Gọi API danh mục quản lý, ô chọn nhóm để cấp, ô chọn người, hay bất kỳ lệnh ghi nào: 403.
  - **AC-30** Người có `REPORT.VIEW`, nhóm báo cáo Hỗ trợ và nhóm “Tiếp nhận chung”, không có `SUPPORT.VIEW`:
    - bộ lọc báo cáo hỗ trợ chỉ có “Tiếp nhận chung”, lọc ra số tổng của nhóm này;
    - không tìm thấy nhóm khác; mở phiếu bị chặn.

    Thu hồi nhóm “Tiếp nhận chung” của người này thì mất cả số tổng của nhóm.
  - **AC-37** *(Mã lỗi desk)* Người có `SUPPORT.VIEW` và `SUPPORT.MODIFY`:
    - xin đích chuyển cho một phiếu ngoài nhóm của mình và cho một ID phiếu không tồn tại: cả hai nhận cùng 404;
    - chỉ có đúng một nhóm Đang hoạt động: ô đích chuyển của phiếu trong nhóm đó rỗng, ô đích tạo sự cố có nhóm đó;
    - không có nhóm nào: đích tạo sự cố trả `200 []`; xin đích chuyển cho một ID phiếu có thật và cho một ID không tồn tại: cả hai cùng 404.

    Người chỉ có `SUPPORT.MANAGE`, không có nhóm, vẫn thấy toàn bộ danh mục nhóm (AC-10).

    Người thiếu `SUPPORT.MODIFY` gọi hai API đích: 403.

### R-10 Platform admin và danh sách nhóm

Platform admin thấy mọi nhóm trong bảng nhóm, thay cho “nhóm tiếp nhận + nhóm đã được gán”. Platform admin có mọi nhóm báo cáo, vào được màn nhóm và cấp được mọi phạm vi mà không cần cấu hình. Ràng buộc trạng thái nhóm ở R-4 vẫn áp dụng với platform admin.

- Tiêu chí:
  - **AC-31** Tạo nhóm mới chưa ai được gán: ngay sau khi tạo, platform admin thấy nhóm này trong bộ lọc báo cáo hỗ trợ, trong đích chuyển phiếu và trong ô chọn cấp phạm vi.

### R-11 Thêm/gỡ thành viên tại màn nhóm (D-4)

Ở màn một nhóm, người gán được phép làm hai việc:

- **Thêm thành viên:** ô chọn người có tìm kiếm (R-9), rồi hộp thoại lý do.
- **Gỡ khỏi nhóm:** nút “Gỡ khỏi nhóm” trên từng dòng, rồi cùng hộp thoại.

Thao tác này chính là cấp/thu hồi phạm vi hỗ trợ cho người đó. Nó dùng cùng logic máy chủ, cùng quy tắc R-6 (kể cả quy tắc chung), cùng audit và cùng mã lỗi với R-7. Để vào màn cần `SUPPORT.MANAGE`; để ghi cần thỏa R-6 với nhóm này. Ai có `SUPPORT.MANAGE` mà không thỏa R-6 thì chỉ xem được danh sách thành viên. Nhóm Tạm ngưng chỉ cho gỡ, không cho thêm (R-4).

- Nguồn: D-4.
- Tiêu chí:
  - **AC-32** Platform admin mở “Hỗ trợ thanh toán”, thêm B kèm lý do: B có nhóm này ở phần Phạm vi vận hành trên hồ sơ, và nhật ký có một sự kiện giống hệt sự kiện cấp ở R-7. Gỡ B ở màn nhóm: B mất nhóm đó.
  - **AC-33** *(Từ chối)* H có `SUPPORT.MANAGE` nhưng không có `USER.ASSIGN`: thấy danh sách thành viên, không có nút thêm/gỡ; gọi thẳng API ghi bị 403. D (AC-17) thêm người vào “Hỗ trợ thanh toán” qua API: 403.
  - **AC-38** *(Người dùng APP)* K là người dùng APP có `SUPPORT.MANAGE`, `USER.ASSIGN`, `SUPPORT.VIEW`, không cần ở trong nhóm “Hỗ trợ thanh toán”. Từ màn nhóm đó, K thêm rồi gỡ người dùng APP B, mỗi lần một lý do:
    - sau mỗi bước, danh sách thành viên và phần Phạm vi vận hành trên hồ sơ B đổi cùng nhau;
    - mỗi bước có đúng một sự kiện audit mang lý do K đã nhập.

    Sau khi nhóm Tạm ngưng, K vẫn gỡ được thành viên cũ nhưng không có nút thêm; gọi API thêm trả 409 `SUPPORT_GROUP_INACTIVE`.
  - **AC-39** *(Ô chọn người)* K tìm theo tên của chính mình, tên một thành viên đang có và tên một người hợp lệ: chỉ người hợp lệ hiện trong kết quả. Hai trường hợp xảy ra trước khi K xác nhận thêm người hợp lệ đó:
    - một phiên khác vừa thêm người này: không có dòng phạm vi hay sự kiện thứ hai, giao diện báo người này đã là thành viên;
    - người này vừa bị ngừng hoạt động: 409 `OPS_SCOPE_TARGET_INACTIVE`, không đổi gì.

### R-12 Audit đọc được

Mỗi lần cấp/thu hồi phạm vi, và mỗi thao tác trên nhóm (tạo, đổi tên, tạm ngưng, mở lại, đặt tiếp nhận), ghi một sự kiện audit trong cùng transaction.

- Sự kiện gồm tác nhân, đối tượng, giá trị trước/sau cần thiết và lý do; lý do bắt buộc với cấp/thu hồi, không bắt buộc với tạm ngưng, mở lại và đặt tiếp nhận (D-9). Có lý do thì sự kiện ghi đúng lý do đó; bỏ trống hoặc toàn khoảng trắng thì sự kiện không có lý do.
  - **AC-40** Tạm ngưng, mở lại, đặt tiếp nhận: có lý do “Gộp nhóm từ 16/12” thì sự kiện audit mang đúng lý do đã bỏ khoảng trắng hai đầu; chỉ gửi `version`, hoặc lý do trống, thì thao tác vẫn chạy và sự kiện không có lý do; lý do 501 ký tự thì bị từ chối, nhóm không đổi, không có sự kiện.
- Sự kiện phạm vi ghi đích là **người dùng được gán** (loại `USER`, id người dùng), để hiện ở tab Lịch sử của họ.
- Sự kiện lưu kèm tên nhóm vi/en tại thời điểm ghi, cùng thông tin hiển thị tác nhân.
- Tab Lịch sử hiện nhãn vi/en (“Thêm vào nhóm hỗ trợ”, “Gỡ khỏi nhóm hỗ trợ”, “Bật nhóm báo cáo”, “Tắt nhóm báo cáo”; en: “Added to support team”, “Removed from support team”, “Report group turned on”, “Report group turned off”) kèm tên nhóm, tác nhân và lý do, không UUID.
- Xem Lịch sử vẫn cần `AUDIT.VIEW` như hiện nay; quyền gán không mở quyền xem nhật ký.

- Tiêu chí:
  - **AC-34** Sau AC-19 và AC-20, đổi tên nhóm thành “Thanh toán & hoàn tiền” / “Payments & refunds”. Người có `USER.VIEW` và `AUDIT.VIEW` mở tab Lịch sử của B:
    - thấy hai dòng “Thêm vào nhóm hỗ trợ” và “Gỡ khỏi nhóm hỗ trợ”, đúng người gán và lý do;
    - tên nhóm là tên lúc ghi: “Hỗ trợ thanh toán” ở giao diện vi, “Payment support” ở giao diện en.

    Màn Nhật ký lọc theo người dùng B và loại sự kiện phạm vi ra đúng hai sự kiện đó. Người có `USER.VIEW` và `USER.ASSIGN` nhưng không có `AUDIT.VIEW` không thấy tab Lịch sử.
  - **AC-35** Đổi tên nhóm: nhật ký có sự kiện kèm tên cũ và tên mới ở cả vi và en.

### R-13 Không làm hỏng app mobile

Không đổi đường dẫn, trường, kiểu, mã trạng thái, mã lỗi hay ý nghĩa của API học viên (`/api/v1/me/**`, support học viên, storefront…). Mọi thay đổi API nằm dưới `/api/v1/admin/**`.

- Tiêu chí:
  - **AC-36** So OpenAPI của mọi đường dẫn ngoài `/api/v1/admin/**` với mốc develop @ `07e16daf4`: không có thay đổi, hoặc chỉ thêm trường tùy chọn. AC-5 và AC-6 đạt với hai bản app 1.0.1 đã nêu.

## 7. Ảnh hưởng tới phần đang có

| Phần bị ảnh hưởng | Ở đâu | Thay đổi | Yêu cầu |
|---|---|---|---|
| Bảng nhóm mới | migration `identity` mới | Bảng nhóm hỗ trợ; seed nhóm tiếp nhận và bản ghi cho UUID cũ | R-1, R-2 |
| Lưu phạm vi | `identity.ops_group_grant` | Nhóm `QUEUE` phải là nhóm có thật; cấp mới chỉ vào nhóm Đang hoạt động | R-1, R-4 |
| Đọc phạm vi, cổng ghi | `identity/application/scope/LiveOperationsAccess.java` | Platform admin lấy mọi nhóm từ bảng; bỏ `intakeQueue`; `requireModify` kiểm đích mới Đang hoạt động | R-2, R-4, R-10 |
| Service gán | `OperationsScopeAdministration.java`, `ScopeGrantAuthorities.java` | Điều kiện R-6 kiểm lúc ghi có khóa; xóa `ScopeGrantAuthorities`; audit đích `USER` + tên nhóm; mã lỗi tài khoản không hoạt động | R-6, R-7, R-12 |
| Tạo phiếu | `support/intake/TicketIntake.java`, `QuestionConflictService.java` | Lấy nhóm tiếp nhận qua SPI identity thay cho cấu hình | R-2 |
| Desk, sự cố, chuyển nhóm | `support/workflow/WorkflowQueries.java`, `TicketWorkflow.java`, `IncidentWorkflow.java`, `support/intake/SupportIntake.java`, `SupportDisplay.java` | Trả tên nhóm; gỡ `queueShortCode` và `defaultIntakeQueue`; đích chỉ nhóm Đang hoạt động | R-4, R-5 |
| Báo cáo | `reporting/query/AppliedReports.java`, `apps/web-admin/src/features/reports` | Bộ lọc nhóm hiện tên theo R-9 | R-5, R-9, R-10 |
| Nhật ký | `audit/trace`, `apps/web-admin/src/features/audit`, `features/users/components/user-history-tab.tsx` | Đích phiếu hiện tên nhóm; Lịch sử hiện sự kiện phạm vi kèm tên nhóm | R-5, R-12 |
| Quyền | `identity/spi/Permission.java`, `Permissions.java`, `PermissionCatalogSync.java` | `SUPPORT.MANAGE` (bit 33); mặc định vai trò hệ thống; nâng cấp một lần | R-3, R-8 |
| Web-admin người dùng | `features/users/components/user-roles-permissions-placeholder.tsx`, `features/rbac/components/user-rbac-tab.tsx` | Phần Phạm vi vận hành, kể cả với tài khoản đã xóa | R-7 |
| Web-admin hỗ trợ | `features/support/*`, menu Vận hành (`lib/navigation.ts`, mục riêng theo `SUPPORT.MANAGE`), route `/support/groups` mới | Màn Nhóm hỗ trợ, thành viên; nhãn nhóm | R-3, R-5, R-11 |
| Cấu hình | `.env.example:133-135`, `application*.yml`, `deploy-develop.sh`, `.env` demo | Bỏ `THI360_OPERATIONS_INTAKE_QUEUEID` và `scope-administrators` | R-2, R-6 |
| Test hiện có | `OpsScopeAdministrationIT`, `OpsScopeRevocationIT`, `PlatformAdminOpsBypassIT`, `DeskBrowserIT`, `DeskSourceRoutingIT`, `QueueCommandGuardIT`, `SupportReportScopeIT`, `OperationsAccessFixture`, test web-admin `support/*.test.tsx` dùng `queueCode` | Sửa theo hành vi mới | R-2, R-4, R-5, R-6 |
| Tài liệu | `DESIGN.md` (menu Vận hành, màn mới), `.env.example` | Cập nhật qua PR | R-3 |

## 8. Dữ liệu và migration

- **Nơi đặt bảng.** Bảng nhóm hỗ trợ mới thuộc schema `identity`. Lý do: identity đã quyết định “nhóm nào tồn tại” cho phạm vi, và module support vẫn đọc qua SPI identity như hiện nay, nên không có phụ thuộc vòng.
- **Trường:** id UUID; tên vi, tên en; hai cột tên chuẩn hóa có ràng buộc duy nhất; trạng thái; cờ tiếp nhận với chỉ mục duy nhất một phần (tối đa một nhóm tiếp nhận); `version`; thời điểm và người tạo/sửa.
- **Luôn đúng một nhóm tiếp nhận Đang hoạt động.** Chỉ mục giữ “tối đa một”. Lệnh đổi tiếp nhận và lệnh tạm ngưng giữ phần “ít nhất một, Đang hoạt động” bằng cách chạy lần lượt trong một transaction (R-2, AC-9).
- **Seed nhóm tiếp nhận.** Migration seed “Tiếp nhận chung / General intake” làm nhóm tiếp nhận, dùng đúng UUID đang đặt ở `THI360_OPERATIONS_INTAKE_QUEUEID` trên demo (A-1). Phiếu, sự cố, dữ liệu báo cáo và phạm vi đang có trên demo vì vậy đã trỏ sẵn vào bản ghi, không phải chuyển hay xóa dữ liệu.
  - Trước khi triển khai, người triển khai đối chiếu giá trị biến trên demo với UUID trong migration. Thiếu hoặc khác thì dừng, không đoán.
  - DB mới tinh nhận cùng bản seed.
- **UUID nhóm cũ khác** mà dữ liệu đang có tham chiếu (phiếu, sự cố, phạm vi), nếu có: mỗi UUID nhận một bản ghi riêng, tên tạm “Nhóm cũ n / Legacy group n”, trạng thái Tạm ngưng. Liên kết giữ nguyên, không gộp. Chưa có production nên không thiết kế thêm.
- **Quyền mặc định cho DB đang chạy:** thêm một lần các liên kết vai trò–quyền ở R-8. Có dấu “đã áp dụng” để lần sau không chạy lại. Plan chọn cách làm: migration gọn, hoặc nhánh nâng cấp một lần trong `PermissionCatalogSync`.
- **Quay lui:** không hỗ trợ quay về bản ứng dụng cũ trên dữ liệu đã nâng cấp. Bản cũ cần biến cấu hình đã bỏ và không biết nhóm tiếp nhận đã đổi. Lỗi sau triển khai được sửa tiến, phù hợp giai đoạn chưa có production.

## 9. Yêu cầu phi chức năng

| Loại | Yêu cầu | Cách kiểm |
|---|---|---|
| Bảo mật | Mọi API mới có `@RequirePermission`. Ma trận đọc theo R-9. Test 403 cho từng API khi thiếu quyền. Platform admin qua mọi cổng quyền và phạm vi (nhưng vẫn chịu R-4) | IT Testcontainers |
| Hiệu lực | Cấp/thu hồi có tác dụng ở máy chủ từ request dữ liệu kế tiếp, vì phiên bản phạm vi tăng trong cùng transaction. Menu đổi sau lần làm mới kế tiếp | IT theo kiểu `OpsScopeRevocationIT`; test hai phiên |
| Đồng thời | Thứ tự commit ở AC-9, AC-13, AC-18, AC-25 | IT có hai transaction song song |
| Ngôn ngữ, giao diện | Mọi chuỗi mới có trong `vi.json` và `en.json`; sáng/tối; 360 px không cuộn ngang; hộp thoại dùng được bằng bàn phím và trình đọc màn hình, đóng thì focus về nút mở | vitest + Playwright cho các màn bị ảnh hưởng |
| Tương thích | R-13 | So OpenAPI với mốc |
| Câu chữ | Nhãn, nút, thông báo tiếng Việt tự nhiên, thân thiện, không giọng ra lệnh; nút xác nhận nói đúng việc (“Gỡ khỏi nhóm”, “Tạm ngưng nhóm”). Nhãn chốt theo bảng nhãn trong `docs/design/previews/UNI-3336/README.md` | Review thiết kế, review FE |

## 10. Quyết định

| ID | Quyết định | Ai, khi nào | Nguyên văn | Thay cho |
|---|---|---|---|---|
| D-1 | Quyền mặc định theo bảng R-8 | Người dùng, 2026-12-14 17:11 (qua main session) | “Q-2 đồng ý khuyến nghị.” | Spec vận hành dòng 191, plan dòng 284 |
| D-2 | Gán dựa trên quyền: `USER.ASSIGN` + quyền tương ứng + chỉ cấp nhóm mình có; bỏ `scope-administrators` | Người dùng, 2026-12-14 17:11 | “Q-1 B (dựa trên quyền).” | `ScopeGrantAuthorities` |
| D-3 | Quyền mới `SUPPORT.MANAGE` quản lý danh mục nhóm | Người dùng, 2026-12-14 17:11 | “Q-3 A (quyền mới SUPPORT.MANAGE).” | — |
| D-4 | Thêm/gỡ thành viên ngay tại màn nhóm, giữ luồng ở chi tiết người dùng, chung logic và quy tắc | Người dùng, 2026-12-14 17:11 | “thêm/bớt thành viên NGAY TẠI NHÓM (không chỉ xem): dùng ô chọn người có tìm kiếm, cùng hộp thoại lý do và audit, vẫn giữ luồng gán ở chi tiết người dùng; hai luồng dùng chung logic và quy tắc chỉ cấp nhóm mình có.” | Khuyến nghị “chỉ xem” ở bản 0.1 |
| D-5 | Giả định A-1…A-6 được chấp nhận | Người dùng, 2026-12-14 17:11 | “Giả định A-1..A-6 không phản đối.” | — |
| D-6 | Không viết plan riêng; UNI-3336 và UNI-3337 gom một plan chung do phiên chính điều phối | Người dùng, 2026-12-14 (qua main session) | “hai spec gom vào MỘT plan chung” | — |
| D-7 | AC-23 theo `DESIGN.md` dòng 314: nút xác nhận luôn bấm được, lỗi lý do hiện tại ô lý do, không gửi | Phiên chính, 2026-12-14 (msg_79536c35c038) | “Nút xác nhận luôn bấm được; nếu thiếu lý do hoặc lý do quá 500 ký tự thì báo lỗi ngay tại ô lý do và không gửi.” | AC-23 bản 0.4 (“nút xác nhận không bật”) |
| D-8 | Nhãn trạng thái và thao tác nhóm: Đang hoạt động / Tạm ngưng; nút Tạm ngưng nhóm / Mở lại nhóm (en: Active / Suspended, Suspend team / Reopen team) | Người dùng, 2026-12-14 (qua main session) | “đổi ‘Dùng lại nhóm’ và ‘Ngừng dùng nhóm’ đi” | Đang dùng / Ngừng dùng, Ngừng dùng nhóm / Dùng lại nhóm |
| D-9 | Ô lý do không bắt buộc cho tạm ngưng, mở lại, đặt nhóm tiếp nhận, làm ngay trong đợt tổng hợp | Người dùng, 2026-12-15 (qua main session) | “thêm và k bắt buộc” | plan B1.4 chỉ nhận `{version}` |
| D-10 | Người có `USER.ASSIGN`, quyền xem và quyền quản lý tương ứng gán được mọi nhóm, không cần ở trong nhóm; thêm quyền `REPORT.MANAGE`, mặc định chỉ `system_admin` | Người dùng, 2026-12-15 (qua main session, UNI-3375) | “chỗ này k ổn. sys admin đúng ra thì phải có quyền CRUD nhóm chứ nhỉ?”; phần nhóm báo cáo: người dùng đồng ý 15/12 | Phần “chỉ cấp nhóm mình có” của D-2, D-4 với người có quyền quản lý |

Bản ghi đầy đủ: `.thi360-dev/ops-scope/decisions.md`.

## 11. Giả định (đã xác nhận theo D-5)

| Giả định | Vì sao có vẻ an toàn | Đã xác nhận |
|---|---|---|
| A-1 Seed nhóm tiếp nhận bằng đúng UUID đang cấu hình trên demo, không xóa dữ liệu hỗ trợ demo | Không phải xóa hay chuyển dữ liệu; UUID chỉ là định danh, không phải bí mật | D-5 |
| A-2 Tên nhóm tiếp nhận mặc định “Tiếp nhận chung” / “General intake” | Đổi được ngay trên màn nhóm | D-5 |
| A-3 Không xóa cứng nhóm; chỉ Tạm ngưng | Phiếu, sự cố, báo cáo và audit đều tham chiếu nhóm | D-5 |
| A-4 Phần Phạm vi vận hành nằm trong tab “Vai trò & quyền” | Cùng chỗ với gán vai trò | D-5 |
| A-5 Cho gán phạm vi cả khi người được gán chưa có quyền tương ứng, kèm ghi chú đúng chức năng | Phạm vi và quyền là hai lớp độc lập (spec vận hành §2) | D-5 |
| A-6 Nhóm Tạm ngưng: người đã được gán vẫn xử lý được phiếu cũ của nhóm | Không bỏ rơi phiếu đang mở | D-5 |

## 12. Câu hỏi mở

Không còn. Q-1…Q-4 đã có trả lời ở D-1…D-4.

## Nhật ký review

| Vòng | Ngày | Reviewer | Chặn | Nên sửa | Nhỏ | Bác (lý do) | Báo cáo |
|---|---|---|---|---|---|---|---|
| 1 (full) | 2026-12-14 | omp gptrelay/gpt-6.2-astra high | 5 | 10 | 0 | 0 | `.thi360-dev/ops-scope/reviews/round1-report.md` |
| 2 (delta) | 2026-12-14 | omp gptrelay/gpt-6.2-astra high | 1 | 5 (+S1-13 còn mở) | 2 | 0 | `.thi360-dev/ops-scope/reviews/round2-report.md` |
| 3 (delta) | 2026-12-14 | omp gptrelay/gpt-6.2-astra high | 1 (S3-1) | 0 (+S1-13 còn mở) | 0 | 0 | `.thi360-dev/ops-scope/reviews/round3-report.md` |
| 3 xác nhận | 2026-12-14 | omp gptrelay/gpt-6.2-astra high | 0 | 0 | 0 | 0 | `.thi360-dev/ops-scope/reviews/round3-verify-report.md` — VERDICT: pass |
| 0.5 (delta, cùng review thiết kế vòng 2) | 2026-12-14 | omp gptrelay/gpt-6.3-astra medium | 0 | 3 (câu chữ, đã sửa) | 2 | 0 | `.thi360-dev/ops-scope/reviews/design-round2-report.md`, `design-round2-resolution.md` |
