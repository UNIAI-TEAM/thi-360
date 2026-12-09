# Đối chiếu khung vận hành · UNI-3017

W1 kiểm trên **màn nguồn đang chạy**. Học viên mở Hỗ trợ từ menu Tài khoản đến [vùng liên hệ của trang giới thiệu][contact] (`/#support`); đích này không nhận hồ sơ. Trên admin, [registry][registry] biết `desk` (Vận hành, `/support`), `reports` (Vận hành, `/reports`) và `journal` (Hệ thống, `/audit`). Chỉ hiện khi có cả tuyến đã nhập, phạm vi đọc do máy chủ xác nhận và quyền tương ứng `SUPPORT.VIEW`, `REPORT.VIEW`, `AUDIT.VIEW`. W1 chưa có ba tuyến đủ điều kiện, kể cả với tài khoản có toàn quyền. Không dùng chức danh làm điều kiện hay dùng quyền đọc để hiện thao tác ghi.

## Cách dùng ma trận

Mỗi hàng chỉ ra **màn đang có để đối chiếu**, phần thân sẽ thay và người trả bằng chứng cho QA khi có màn đích. Cùng một phiên, tại cùng kích thước, chủ đề, ngôn ngữ, cỡ chữ và trạng thái: chụp nguồn, mở điểm vào thật, chụp đích, rồi Back hoặc đóng ngăn. Ghi cả dòng/nút nhận lại focus. Không dùng ảnh HTML thiết kế thay ảnh chạy thật. Kích thước bên dưới là vùng nhìn CSS hoặc cửa sổ app, không phải kích thước ảnh nhân theo mật độ.

| Bộ | Kích thước, điều hướng và chủ sở hữu |
|---|---|
| W | Web học viên hoặc admin: 320×720 (cảm ứng), 1440×900 (bàn phím), mỗi cỡ **vi/en × sáng/tối**. Web học viên giữ [StudentHeader][header], [StudentUserMenu][menu] và [StudentWorkspaceMain][workspace] với một `banner`, một `main#student-work`; ở landing skip tới `#landing-main`. Admin giữ [AppShell][shell] → [Topbar][topbar], skip tới `#main`, breadcrumb và menu trái hoặc ngăn dưới 1024 px. UIBASE trả nguồn; WEB, DESK, BOARD, JOURNAL trả đích. |
| A | Android: 360×640 và 412×915 dp, rail một cột ở 600 dp, fold mở 840×720, tablet 1280×800 dp. Mỗi cỡ vi/en × sáng/tối; ANDROID trả ảnh + cây semantics. |
| I | iOS: iPhone 390×844, Duo gập 466×678, mở 669×951 và 951×669 pt; iPad 820×1180 và 1180×820 pt, thêm cửa sổ compact khi chia đôi. Mỗi cỡ vi/en × sáng/tối; IOS trả ảnh + cây accessibility. |

Mỗi màn đích cần mẫu **đang tải lần đầu, rỗng, lỗi có thể thử lại, có dữ liệu**; thêm trạng thái phân biệt trong từng hàng. Với lọc, tách rỗng thật, lọc không khớp, dữ liệu chưa đến mốc và số 0 đã xác nhận. Lỗi giữ nháp phù hợp; mất mạng, hết phiên và mất quyền có ca riêng. VH, BC, NK chỉ dành cho web quản trị; HT chỉ cho học viên trên ba nền tảng. Không tạo bản tương ứng trên nền tảng ngoài phạm vi.

## Học viên: màn × nền tảng

| Màn · bộ · chủ ảnh đích | Màn nguồn / thành phần có thật | Vùng thay, trạng thái riêng và điểm trở về |
|---|---|---|
| HT-01 · W · WEB | Đơn của tôi: [OrdersView][student-orders] import `StudentHeader`, `StudentWorkspaceMain`, `ListCard`, `StatusChip`. | Thay sổ đơn bằng danh sách yêu cầu của mình: chưa từng gửi / lọc không khớp / có dòng và mốc; chọn dòng rồi Back giữ bộ lọc, vị trí. Khi đóng kênh chỉ còn liên hệ công khai. |
| HT-01 · A · ANDROID | Tài khoản → Đơn: [paymentGraph][android-orders-route] import `OrdersScreen`, đi trong tab của [Thi360Shell][android-shell]. | Danh sách và bộ lọc như HT-01; rỗng có hành động khi được phép. Back về hàng Tài khoản vừa chọn, giữ rail/bar. |
| HT-01 · I · IOS | [OrderRoutes.orders][ios-orders-route] dựng `OrdersView` dưới [AdaptiveShellView][ios-shell]. | Danh sách như HT-01; từ danh sách hẹp mở chi tiết, rộng giữ dòng đã chọn khi đọc pane phải; đóng kênh không còn nút tạo. |
| HT-02 · W · WEB | Hồ sơ: [ProfileView][web-profile] dùng `FormField`, `Button`; lấy khung W từ Đơn của tôi. | Chỉ thay vùng form: ngữ cảnh đổi loại, tệp bị từ chối, nháp, lỗi trường đầu, đang tra lần gửi, biên nhận. Xác nhận bỏ nháp khi Back; sau thành công trở về nơi vào. |
| HT-02 · A · ANDROID | [ProfileScreen][android-profile] dùng `OutlinedTextField` có nhãn; dùng route con Tài khoản và picker hệ điều hành. | Form một cột, bàn phím không che nút hoặc lỗi; gửi chưa rõ kết quả giữ nháp. Thu bàn phím rồi Back/đóng về nguồn, không thêm tab. |
| HT-02 · I · IOS | [ProfileView][ios-profile] dựng `TextField`; [AdaptiveShellView][ios-shell] giữ `NavigationStack` theo tab. | Form và trình chọn tệp; chữ lớn, lỗi, rời nháp, mất mạng khi gửi. Hủy picker trả focus về nút chọn; xác nhận gửi rồi mới sang biên nhận. |
| HT-03 · W · WEB | Chi tiết đơn: [OrderDetailView][student-detail] import `StudentHeader`, `ListCard`, `StatusChip`; trong khung W dùng [DetailHeader][detail-header], [LiveStatus][live-status]. | Thay thân đơn bằng mã phiếu, trạng thái, trao đổi **công khai**, kết luận; thông báo một tin mới, không đọc lại cả luồng. Back về dòng nguồn hoặc đích có tên nếu dòng biến mất. |
| HT-03 · A · ANDROID | [paymentGraph][android-orders-route] dựng `OrderDetailScreen` với `onBack = { navigator.back() }`. | Chi tiết/trao đổi; phiếu đã đóng hoặc không còn truy cập. Back giữ tab gốc, không lộ tin riêng hay dữ liệu tài khoản cũ. |
| HT-03 · I · IOS | [OrderRoutes.order][ios-orders-route] dựng `OrderDetailView`; `OrdersView` cung cấp `detailPane` cho bố cục rộng. | Chi tiết/trao đổi; lỗi tải tệp hoặc phiếu đã đóng. Kiểm Back ở compact và chọn lại dòng ở split view; VoiceOver đọc người gửi, giờ, tin theo thứ tự. |

## Quản trị: màn × nền tảng

Mọi hàng dùng bộ W, cùng sidebar/ngăn, Topbar, breadcrumb, từ điển và [token][tokens]. Tên component bên dưới là export/import của mã sản phẩm; chúng không xác nhận màn mới đã được ghép. Ở màn hẹp, ưu tiên trường chính trên thẻ, lọc trong ngăn có tên; đóng ngăn trả focus về nút lọc. Nguồn Đơn hàng hiện dùng **vùng lọc mở rộng trong trang**; lấy hành vi/focus của [NavDrawer][navdrawer] cho ngăn đích. Không ghi nhận nguồn đã có ngăn lọc modal.

| Màn · chủ ảnh đích | Màn nguồn / import thực | Thân màn thay; tình huống đối chiếu / trở về |
|---|---|---|
| VH-01 · DESK | Đơn hàng: [OrderListView][admin-orders] dùng `PageHeader`, `Table`, `ListCard`, `LiveStatus`. | Hàng chờ và ngăn lọc; chưa giao, lọc rỗng, chuyển ra khỏi nhóm. Back giữ trang, lọc và dòng; không báo tổng ngoài phạm vi. |
| VH-02 · DESK | [OrderDetailView][admin-detail] dùng `DetailHeader`, `useSetBreadcrumbLeaf`; [OrderStateChip][chips] dùng `StatusChip`. | Trao đổi → đối tượng liên quan → điều tra; nháp công khai/nội bộ riêng, đồng nghiệp vừa sửa, bị rút quyền. Đóng chi tiết về phiếu ở hàng chờ. |
| VH-03 · DESK | [OrderDetailView][admin-detail]: `DetailHeader`, `ListCard`, `Table` cho đối tượng/dòng liên quan. | Thay dòng đơn bằng hồ sơ liên kết theo sự cố; chưa liên kết, gỡ liên kết, hồ sơ khác nhóm. Trở về dòng sự cố, không suy tổng ngoài nhóm. |
| VH-04 · MONEY, EXAM, FLOW; DESK nối nguồn | [Chi tiết đơn][admin-detail] → [RefundDialog][refund], [chi tiết lượt][attempt]; kit [ConfirmDialog][confirm]. | Mở đúng đơn/lượt/chấm; hiện căn cứ, đang xử lý/chưa rõ, thiếu quyền ghi, đã xử lý. Cancel trả nút mở; khi quay lại hồ sơ đọc kết quả miền nguồn, không tự tăng số đếm. |
| BC-01 · BOARD | Dashboard: [OperationsDashboard][dashboard] dùng `PageHeader`, [TrendPanel][trend]; [RbacLayoutView][rbac] dùng `NavTab`, `NavTabs`. | Nhóm, lọc nháp/áp dụng, mốc, chỉ số với bảng tương đương. Nguồn trễ/lỗi ở một nhóm, bằng 0, không có nhóm được đọc; Back giữ nhóm và mốc. |
| BC-02 · BOARD | [ReconciliationReportCard][reconciliation], [OrderListView][admin-orders] (`Table`, `ListCard`), [DetailHeader][detail-header]. | Chỉ số → dòng đối chiếu đúng lọc/mốc. Chỉ xem tổng không thấy dòng/mã/đích chi tiết. Mốc hết hiệu lực cần xác nhận mốc mới. Back về chỉ số đã mở. *(UNI-3120 đã bỏ xem chi tiết từ chỉ số.)* |
| BC-03 · BOARD + EXPORT | [RefundDialog][refund] import `Dialog`; [OrderListView][admin-orders] dùng `LiveStatus`. | Dialog xem trước cột/phạm vi, thông báo đang tạo, sẵn sàng/tải lỗi/hết hiệu lực/mất quyền. Đóng về Xuất dữ liệu; không còn quyền thì về tiêu đề nhóm. |
| NK-01 · JOURNAL | Lịch sử tài khoản: [UserHistoryTab][audit-history] dùng `Table`, `ListCard`, `StatusChip`; [ShiftJournal][shift] tra sự kiện thật. | Tra cứu/lọc → kết quả có phân trang. Kỳ chưa tải khác không có sự kiện; quay lại đúng lọc, trang và dòng đã mở. |
| NK-02 · JOURNAL | Danh mục: [ItemDetailDrawer][item-drawer] import `Drawer`, `DrawerContent`, `DrawerTitle`; lấy chip từ [UserHistoryTab][audit-history]. | Ngăn bản ghi có tiêu đề đọc được, trường được phép, “không áp dụng” khác “giới hạn”. Escape trả dòng nguồn; không hiển thị payload thô. |
| NK-03 · JOURNAL + TRACE | [OrderDetailView][admin-detail] dùng `ListCard` cho đối tượng liên quan, [OrderStateChip][chips] cho trạng thái có chữ. | Chuỗi dọc có nhãn quan hệ; phân biệt chưa phát sinh, không áp dụng và cạnh bị giới hạn (không mã/link). Từ miền nguồn Back về đúng mắt xích. |

## Bằng chứng W1: điều hướng và phiên

| Nguồn đối chứng | Dấu vết trong mã / phép thử cần đối chiếu |
|---|---|
| Admin có quyền nguồn, chưa mở ba tuyến | [Dashboard][dashboard] giữ chỉ số và kỳ báo cáo cũ. Kiểm cả sidebar, ngăn hẹp, lối tắt và breadcrumb; mục tắt không tạo tiêu đề, đếm hay đường rỗng. Dashboard → Đơn hàng vẫn tới danh sách thật. |
| Admin thiếu phạm vi/quyền | Cùng Dashboard, `content.admin` thử bằng phiên riêng: vẫn có Ngân hàng câu hỏi, không có Đơn hàng/giá trị thu; không quảng bá ba đích W1. Học viên mở URL admin → màn từ chối; đăng xuất không còn menu tài khoản riêng. Quyền API do ACCESS thử độc lập. |
| Học viên khi kênh tắt | [StudentUserMenu][menu] → [SupportSection][contact]. Email/điện thoại nếu đã cấu hình; nếu không thì lời nhắn đang cập nhật. Không có ô nhập hoặc điểm gửi tệp. [Lịch sử][web-history] và [Đơn của tôi][student-orders] vẫn mở qua nav. |
| Android nhỏ | [Destination.kt][destination] khai báo đúng `MyExams, History, Account`. [Thi360Shell][android-shell] duyệt `Destination.entries` trong `NavigationBar` dưới 600 dp. [ProfileRoutes][android-profile-route] nối `openOrders`; [AppNavigator.back][android-navigator] dùng `popBackStack()`. |
| Android vừa/lớn | Từ 600 dp dùng `NavigationRail` với cùng ba mục; `isTwoPaneWidthDp` từ 840 dp. [ShellThreeTabsTest][android-test] có `ac1AppOpensAtMyExamsWithThreeTabs`, `ac1EnglishTabs`, `ac3RailShowsThreeTabsAndOpensAtMyExams`. Gập/mở khi đang ở chi tiết; đổi tab rồi quay lại kiểm vị trí/Back. |
| iOS compact | [ShellLayoutResolver][ios-layout] → `compactTabBar`, [AdaptiveShellView][ios-shell] dựng `TabView` trên `Destination.allCases`, mỗi mục có `NavigationStack(path:)`. [AppRouteView][ios-route] nối `.orders` và `.order` tới [OrderRoutes][ios-orders-route]. |
| iOS regular | iPad → `iPadSidebar` / `NavigationSplitView`; iPhone mở → `phoneTwoPaneBook`, Tài khoản giữ hai nửa. [ShellLayoutTests][ios-test] kiểm cả ba mode và compact↔regular; [TabBackStackUITests][ios-back] kiểm đổi tab rồi về lượt kết quả đã mở. Tài khoản → Đơn → chi tiết → Back không phải mục gốc thứ tư. |

Đây là chứng cứ **đọc mã native** trên nền `6bb8335f`; không phải receipt chạy Android/iOS hay nghe thiết bị. ANDROID chạy trong `apps/android`: `./gradlew :app:testDevDebugUnitTest --tests "*ShellThreeTabsTest"` (Windows dùng `.\gradlew.bat`). IOS chạy trong `apps/ios` trên Mac sau `xcodegen generate`: `xcodebuild -project Thi360.xcodeproj -scheme Thi360Dev -derivedDataPath DerivedData -destination 'platform=iOS Simulator,name=iPhone 17' test -only-testing:Thi360Tests/ShellLayoutTests -only-testing:Thi360UITests/TabBackStackUITests`. Ghi SHA ứng dụng, OS/runner, số ca, mã thoát, đường dẫn kết quả; chạy lại khi route native thay đổi.

## Cách lấy mẫu và nghiệm thu

1. Trỏ `THI360_WEB_URL`, `THI360_ADMIN_URL`, `THI360_API_URL` vào bộ dịch vụ e2e riêng có seed; dùng phiên độc lập cho học viên, admin có quyền nguồn, admin thiếu quyền. Chạy `pnpm --filter @thi360/e2e test tests/operations-shell.spec.ts`. [Bộ thử W1][spec] đính kèm PNG và cây ARIA với cùng tên gốc trong kết quả Playwright. Mở ảnh để kiểm nội dung tràn, cắt chữ, focus bị che; không lấy “--list”, ảnh lỗi hoặc cây truy cập thay cho lượt chạy thành công.
2. **Mẫu đối chiếu cụ thể:** chọn `learner orders → account → public contact · 320-vi-dark`. Trong cùng phiên, xem `learner-orders-320-vi-dark` → `learner-menu-320-vi-dark` → `learner-contact-320-vi-dark` (mỗi tên có `.png` và `.aria.txt`). Nguồn dự kiến: “Đơn của tôi”, skip → `main#student-work`, “Menu tài khoản”; mở menu đọc “Hỗ trợ”, Escape về trigger; mở lại, chọn mục đó → `/#support`, vùng “Bạn cần hỗ trợ?”, không form. Đây là **kết quả mong đợi**, chưa phải bản ghi người dùng trình đọc. Khi WEB ghép HT-01, chụp thêm chính phiên này với kênh được phép mở, tên ảnh/cây `HT-01-web-320-vi-dark-open`; ghi href thật, tên vùng, nơi Back trả focus và mọi khác biệt bên cạnh cặp nguồn/đích.
3. Với admin, xem `admin-dashboard-320-vi-dark`, `admin-drawer-320-vi-dark`, `admin-orders-320-vi-dark`; lặp 1440 px (sidebar thay ngăn). So breadcrumb với tiêu đề, kiểm bảng chỉ có một bản trong cây, hẹp dùng thẻ và mở lọc mà không cuộn ngang toàn trang. Hàng “không quyền” dùng `admin-restricted`. Lưu run ID, SHA, fixture/role thử, mã màn, viewport, locale/theme, trạng thái, tên ảnh/cây, kết quả và người kiểm trong packet lane. Không đính phiên đăng nhập/token hay dữ liệu thật.
4. **Đọc và thao tác:** NVDA + Chromium: từ đầu trang dùng Tab đầu tiên và Enter để bỏ qua điều hướng; dùng D/H tới landmark/tiêu đề, Tab và Shift+Tab qua chủ đề → ngôn ngữ → tài khoản. Dùng Enter, mũi tên, Escape, xác nhận đúng tên/vai trò/trạng thái trước–sau và focus trở về. Duyệt bảng bằng Ctrl+Alt+mũi tên, thẻ hẹp bằng danh sách; sau cập nhật chỉ nghe thông báo mới một lần. Ghi câu thực tế đã nghe, phím, nơi focus, tên/phần mềm và phiên bản; đối chiếu cả vi/en. Với lỗi form, thử từ phím gửi về trường lỗi đầu; nếu dòng bị xóa, xác nhận chuyển tới tiêu đề hoặc nút có tên.
5. Android bật TalkBack, iOS bật VoiceOver: vuốt từng phần tử, chạm hai lần để mở Tài khoản/Đơn, đổi tab, quay về và dùng Back bản địa. Thử khi bàn phím mở, xoay/gập, cỡ chữ 130% và 200%, giảm chuyển động. Ghi thứ tự và lời đọc thực tế ở danh sách, nháp, chi tiết và sau khi đóng; đính cây semantics/AX kèm PNG. Vùng thao tác ≥48 dp Android / 44 pt iOS; web cảm ứng ≥44×44 CSS px, kể cả vùng hit bên ngoài biểu tượng. Đo tương phản chữ thông thường ≥4.5:1, focus/điều khiển ≥3:1 trên nền thực ở cả hai theme. Dùng thêm biểu tượng/chữ ngoài màu.
6. Đối chiếu namespace **vi/en**: `support.menuLabel/list/create/detail`, `desk.queue/case/incident/action`, `reports.overview/reconcile/export`, `journal.search/event/trace`. Hai locale dùng cùng tham số: ví dụ `support.detail({code})`, `desk.incident({code})`, `journal.event({code})`; không đọc nguyên `{code}` hoặc tên khóa. Chạy `pnpm --filter @thi360/web-admin test src/messages/messages.test.ts src/messages/source-scan.test.ts` và lệnh tương tự với `@thi360/web-student`. Nhãn/ICU phát sinh chuyển UIBASE, resource native do ANDROID/IOS quản lý. Kiểm lại [chuẩn truy cập và token][design] khi đổi theme.

[design]: ../../../DESIGN.md
[tokens]: ../../../packages/ui/src/styles/tokens.css
[registry]: ../../../apps/web-admin/src/lib/navigation.ts
[header]: ../../../apps/web-student/src/components/student-header.tsx
[menu]: ../../../apps/web-student/src/features/home/student-user-menu.tsx
[workspace]: ../../../apps/web-student/src/components/student-workspace.tsx
[contact]: ../../../apps/web-student/src/features/storefront/landing-sections.tsx
[student-orders]: ../../../apps/web-student/src/features/orders/orders-view.tsx
[student-detail]: ../../../apps/web-student/src/features/orders/order-detail-view.tsx
[web-profile]: ../../../apps/web-student/src/features/account/profile-view.tsx
[web-history]: ../../../apps/web-student/src/features/attempt-history/history-view.tsx
[shell]: ../../../apps/web-admin/src/features/shell/app-shell.tsx
[topbar]: ../../../apps/web-admin/src/features/shell/topbar.tsx
[navdrawer]: ../../../apps/web-admin/src/features/shell/nav-drawer.tsx
[dashboard]: ../../../apps/web-admin/src/features/dashboard/operations-dashboard.tsx
[trend]: ../../../apps/web-admin/src/features/dashboard/trend-panel.tsx
[shift]: ../../../apps/web-admin/src/features/dashboard/shift-journal.tsx
[admin-orders]: ../../../apps/web-admin/src/features/orders/components/order-list-view.tsx
[admin-detail]: ../../../apps/web-admin/src/features/orders/components/order-detail-view.tsx
[chips]: ../../../apps/web-admin/src/features/orders/components/order-status-chips.tsx
[refund]: ../../../apps/web-admin/src/features/orders/components/refund-dialog.tsx
[reconciliation]: ../../../apps/web-admin/src/features/orders/components/reconciliation-report-card.tsx
[attempt]: ../../../apps/web-admin/src/features/attempts/components/attempt-detail-view.tsx
[audit-history]: ../../../apps/web-admin/src/features/users/components/user-history-tab.tsx
[rbac]: ../../../apps/web-admin/src/features/rbac/components/rbac-layout-view.tsx
[item-drawer]: ../../../apps/web-admin/src/features/catalog/components/item-detail-drawer.tsx
[confirm]: ../../../packages/ui/src/components/confirm-dialog.tsx
[detail-header]: ../../../packages/ui/src/components/detail-header.tsx
[live-status]: ../../../packages/ui/src/components/live-status.tsx
[android-shell]: ../../../apps/android/app/src/main/java/vn/unicom/thi360/shell/Thi360Shell.kt
[destination]: ../../../apps/android/app/src/main/java/vn/unicom/thi360/shell/Destination.kt
[android-navigator]: ../../../apps/android/app/src/main/java/vn/unicom/thi360/shell/routes/AppNavigator.kt
[android-profile-route]: ../../../apps/android/app/src/main/java/vn/unicom/thi360/shell/routes/ProfileRoutes.kt
[android-orders-route]: ../../../apps/android/app/src/main/java/vn/unicom/thi360/shell/routes/OrdersRoutes.kt
[android-profile]: ../../../apps/android/app/src/main/java/vn/unicom/thi360/feature/account/ProfileScreen.kt
[android-test]: ../../../apps/android/app/src/test/java/vn/unicom/thi360/shell/ShellThreeTabsTest.kt
[ios-shell]: ../../../apps/ios/Thi360/Shell/AdaptiveShellView.swift
[ios-layout]: ../../../apps/ios/Thi360/Shell/ShellLayout.swift
[ios-orders-route]: ../../../apps/ios/Thi360/Shell/Routes/OrderRoutes.swift
[ios-route]: ../../../apps/ios/Thi360/Shell/Routes/AppRouteView.swift
[ios-profile]: ../../../apps/ios/Thi360/Features/Account/ProfileView.swift
[ios-test]: ../../../apps/ios/Thi360Tests/ShellLayoutTests.swift
[ios-back]: ../../../apps/ios/Thi360UITests/Base/TabBackStackUITests.swift
[spec]: ../../../e2e/tests/operations-shell.spec.ts
