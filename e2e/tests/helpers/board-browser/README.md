# Kiểm báo cáo và tệp CSV

Chuẩn bị Java 21, Node, phụ thuộc pnpm, Chromium của Playwright và Docker. Build web quản trị từ đúng checkout: `pnpm --filter @thi360/web-admin build`.

Lệnh trong plan, `pnpm --filter @thi360/e2e test tests/operations-reports.spec.ts`, đăng ký một ca điều phối. Khi chỉ chạy BOARD, dùng `pnpm --filter @thi360/e2e test --config tests/helpers/board-browser/host.config.ts` để bỏ các web server chung của bộ E2E. Cả hai lệnh đều gọi cùng một fixture. Không cần cung cấp tài khoản hoặc ID dữ liệu.

Nếu chỉ đổi bộ lọc, đặt biến môi trường `BOARD_BROWSER_SCOPE=header-filter` và chạy lệnh dùng `host.config.ts` ở trên. Ca này kiểm tra hai mốc báo cáo, xuất CSV và lưu ảnh ở 320 và 1280 px. Khi không đặt biến, lệnh vẫn kiểm đủ cả 13 ca.

Fixture Java tạo database, hai phiên đăng nhập và kho tệp riêng, mở bản web đã build trên loopback, rồi chạy Chromium. Có một ca hai mốc trước/sau khi đảo khoản hoàn, cùng năm tình huống độc lập ở mỗi độ rộng 320 và 1280 px: thu, hoàn, đảo, phiếu tiếp nhận và kỳ không có phiếu xử lý. Ở cả hai độ rộng, một ca khác thử mất nguồn AI, đổi sang Hỗ trợ, đối chiếu một phiếu tiếp nhận và số 0 có căn cứ, rồi quay lại mốc AI ban đầu. Từng tình huống có giới hạn thời gian riêng. Ca điều phối kiểm đủ kết quả, không bỏ qua hay retry, rồi chuyển các ảnh và bản mô tả sang báo cáo Playwright. Hãy đọc `board-fixture/maven.log` trong thư mục kết quả nếu fixture không hoàn tất.

Trên máy đã có cache, có thể đặt `MAVEN_USER_HOME` tới cache wrapper sẵn có và dùng Maven offline với `MAVEN_ARGS=-o` cùng `-Dmaven.repo.local=<kho đã nạp>`. Fixture dùng các image PostgreSQL, Redis, Keycloak, MinIO và Ryuk của bộ integration; dùng lại image đã có trên máy. Cổng 39361 phải còn trống.
