# Chọn lượt bắt đầu thi

Ca `eligible-grant-prepare.spec.ts` dùng tài khoản, đề và lượt mua do `EligibleGrantBrowserIT` tạo trong cơ sở dữ liệu riêng của Testcontainers. Nó đối chiếu lựa chọn trên trang chuẩn bị, mã từ GET, nội dung POST và lượt thi đã ghi trong DB. Gateway không thu tiền. Ca này cần Docker, hai web đã cài phụ thuộc và Chromium của Playwright.

Từ gốc repo, chạy `pnpm --filter @thi360/e2e test tests/operations/eligible-grant-prepare.spec.ts --project=chromium` như các ca khác. Ca này tự gọi fixture Java để tạo hai lần mua riêng, mở hai web trên loopback và đối chiếu lượt đã ghi trong PostgreSQL; không cần khai báo ID hay phiên người dùng trước. Để chạy riêng fixture từ thư mục `backend` với hai cổng loopback còn trống:

```powershell
$env:EXAM_PRIVATE_STAGE = (Resolve-Path ..).Path
$env:EXAM_WEB_PORT = '23241'
$env:EXAM_ADMIN_PORT = '23242'
./mvnw.cmd -B -ntp "-Dtest=GrantPreparationTokenTest" "-Dit.test=EligibleGrantBrowserIT" verify
```

Lượt chạy tạo một thư mục mới `backend/target/eligible-grant-*` chứa `methods.json` (kết quả phía trình duyệt), `runner.json` (trạng thái thoát) và `runner.log`. Kết quả đối chiếu DB nằm trong báo cáo Failsafe của Java.

## Duyệt và công bố hiệu chỉnh điểm

Từ gốc repo, chạy `pnpm --filter @thi360/e2e test tests/published-score-correction.spec.ts --project=chromium`. Mặc định `ScoreCorrectionApprovalBrowserIT` dựng realm và PostgreSQL dùng riêng, tạo tài khoản cấp quyền, người lập, người duyệt, học viên và ba lượt đã có điểm. Chỉ ứng dụng trong fixture bật tính năng hiệu chỉnh. Khi người lập gửi bản xem trước, host dùng phiên riêng của người cấp quyền để cấp ủy quyền 10 phút. Máy chủ đối chiếu hồ sơ, hai lượt và phiên bản điểm với dữ liệu đã chuẩn bị trước. Người duyệt sử dụng giao diện như bình thường; host đối chiếu quyết định, mã ủy quyền, hai mã công bố và điểm đã lưu sau khi Chromium thoát. Không cần cung cấp tài khoản hoặc tệp phiên.

Nếu đã có môi trường thử riêng, đặt `EXAM_CORRECTION_HANDOFF_DIR` để chạy trên ba phiên có sẵn thay cho fixture tự dựng. Web quản trị cần `NEXT_PUBLIC_SCORE_CORRECTIONS_ENABLED=true` và backend cần `thi360.attempt.score-corrections.enabled=true`. Chỉ dùng hai web trên loopback. Khai báo các biến sau với tiền tố `EXAM_CORRECTION_`:

| Biến (bỏ tiền tố) | Giá trị |
| --- | --- |
| `MAKER_STATE`, `REVIEWER_STATE`, `LEARNER_STATE` | Đường dẫn tới ba tệp phiên Playwright; giữ riêng, không đưa vào thư mục bàn giao. |
| `QUESTION`, `EVIDENCE`, `ISSUED_VERSION`, `RULE_VERSION` | Mã câu, mã căn cứ, phiên bản câu đã phát và phiên bản quy tắc của dữ liệu thử. |
| `ISSUED_ATTEMPT`, `SECOND_ISSUED_ATTEMPT`, `OTHER_VERSION_ATTEMPT` | Hai lượt phải đổi điểm và một lượt dùng phiên bản khác, phải giữ nguyên. |
| `HANDOFF_DIR` | Đường dẫn tuyệt đối tới thư mục riêng, trống, tạo mới cho mỗi lần chạy. |
| `WAIT_MS` | Thời gian chờ biên nhận sau khi mở hồ sơ để duyệt: mặc định 90.000 ms; nhận số nguyên từ 1 đến 300.000. |

Sau khi máy chủ lưu bản xem trước, ca thử ghi `preview.json` vào `EXAM_CORRECTION_HANDOFF_DIR`. Bên có thẩm quyền của realm đối chiếu người duyệt và phạm vi với hồ sơ đã lưu, rồi cấp ủy quyền có thời hạn bằng thao tác đã xác thực. Sau khi cấp thành công, bên đó đặt nguyên tử tệp `scope-ready.json` chứa `{"scope": <nguyên đối tượng preview.json>, "delegationId": "<UUID ủy quyền đã cấp>"}`. Biên nhận báo cho trình duyệt tiếp tục; quyền duyệt vẫn do máy chủ kiểm tra. Thiếu biên nhận khi hết hạn chờ thì ca thử dừng trước bước duyệt.

Sau khi công bố và kiểm điểm/lịch sử của cả ba lượt, ca thử ghi `publication-observed.json`. Để nghiệm thu, đối chiếu `issuerReceiptId` với mã ủy quyền máy chủ đã lưu cho quyết định duyệt, đồng thời kiểm người duyệt và hai mã công bố. Ca `ScoreCorrectionDenialBrowserIT` kiểm riêng nhánh không có ủy quyền (403); kết quả đó không xác nhận nhánh công bố thành công.

## Biên nhận web để hai app đọc

Trên backend thử ở loopback có realm, bucket riêng và chính sách WEB đã bật, chạy `pnpm --filter @thi360/e2e test tests/operations/web-native-receipt.spec.ts --project=chromium`. Để chạy liên thông, cấp trước hai tài khoản trong realm đó; truyền `HT_A_USER`, `HT_A_PASSWORD`, `HT_B_USER` và `HT_B_PASSWORD` riêng cho các runner. Nếu chỉ thử bước web, ca tự đăng ký tài khoản qua luồng OTP.

Phiếu và tin có hai tệp đều được gửi từ giao diện. Ca đọc lại biên nhận, kiểm byte tệp với tài khoản A và kiểm tài khoản B không đọc được phiếu/tệp. Tệp kết quả `web-receipt.json` chỉ chứa runId và mã đối chiếu. Khi thử native, giữ nguyên realm, DB và bucket đến khi cả hai app đã đăng nhập riêng và đọc xong. Kết quả web một mình không xác nhận Android/iOS; không phát lại mã từ stack đã dọn.

## Từ phiếu và Nhật ký tới đúng đơn, đúng lượt thi

Sau khi build web-admin, chạy `pnpm --filter @thi360/e2e test tests/operations/desk-journal-roundtrip.spec.ts --project=chromium`. Fixture `DeskBrowserIT` tạo realm thử, ghi nhận một khoản thu, cấp lượt qua dịch vụ hoàn tất đơn và mở lượt bằng tài khoản học viên. Hai phiếu khác nhau tham chiếu đến đơn và lượt thi. Chromium đối chiếu ID ở API chi tiết, kiểm bộ lọc và focus khi quay lại từng dòng phiếu.

Từ hai sự kiện thu tiền và cấp lượt, Chromium mở chuỗi, đi tới đơn hoặc lượt thi, rồi trở lại cùng liên kết và dòng sự kiện ban đầu. Báo cáo bên trong chứa bốn biên nhận `order-roundtrip`, `attempt-roundtrip`, `order-chain`, `attempt-chain` với mã nghiệp vụ thử và đường điều hướng. Lệnh bên ngoài kiểm kết quả Java và yêu cầu đủ bốn biên nhận.

## Hoàn tiền cần chứng từ nguồn (stack MONEY riêng)

`orders-refund.spec.ts` (AC-8, AC-16), `qa-refund-revoke.spec.ts` và ca 5 của `qa-failure-paths.spec.ts` ghi một chứng từ nguồn thử thẳng vào PostgreSQL qua `docker exec`, nên chỉ chạy trên một stack Compose dùng một lần. Thiếu biến dưới đây thì các ca này được bỏ qua trên stack dev thường. Dựng stack giống job `shared` trong `.github/workflows/e2e.yml`:

```bash
export COMPOSE_PROJECT_NAME=money-e2e-local-1   # phải khớp money-e2e-[a-z0-9-]+
docker compose -f infra/docker-compose.yml up -d
export MONEY_E2E_POSTGRES_CONTAINER="$(docker compose -f infra/docker-compose.yml ps -q postgres)"
export MONEY_E2E_POSTGRES_DATABASE="${THI360_DB_NAME:-thi360}"
export MONEY_E2E_POSTGRES_USER="${THI360_DB_USER:-thi360}"
```

Không trỏ các biến này vào cơ sở dữ liệu dùng chung; `seedRefundDocument` từ chối container không thuộc dịch vụ `postgres` của project `money-e2e-*`.
