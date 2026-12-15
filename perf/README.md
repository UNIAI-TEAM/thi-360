# perf/: đo tải buổi thi 1000 người

Môi trường đo `thi360-perf`, công cụ dựng dữ liệu và kịch bản k6 cho đặc tả `docs/specs/2026-11-29-chiu-tai-1000-nguoi-thi.md` (R-1). Stack này chỉ dùng để đo, không phải cấu hình triển khai.

| Đường dẫn | Nội dung |
| --- | --- |
| `stack/docker-compose.perf.yml` | Compose project `thi360-perf`: nginx, `web-student`, `web-admin` (`next start` trên bản build), `api-1`, `api-2`, `worker`, PostgreSQL, Redis, MinIO, Keycloak (`start`), `nginx-exporter`, cAdvisor, Prometheus, Grafana |
| `stack/backend.Dockerfile`, `stack/web-student.Dockerfile`, `stack/web-admin.Dockerfile` | Ảnh của stack đo, ảnh nền ghim bản |
| `stack/nginx.conf` | `nginx.conf` đầy đủ: cổng vào học viên (`18360`) và quản trị (`18364`), luồng SSE tắt gom đệm/nén (`proxy_read_timeout 75s`), cân bằng hai API, `stub_status`, log JSON (stdout) không chứa query, cookie hay token |
| `stack/up.sh`, `stack/down.sh` | Dựng, gỡ; tự sinh hoặc bổ sung khóa thiếu (`THI360_PRINCIPAL_KEY`, …) trong `stack/.env.perf` mà không in giá trị |
| `realtime/` | Kịch bản đo SSE ĐT 23 / ĐT 24 (`scenarios.json`), bộ ghép mẫu từ `thi360:perf:marks`, `run.sh`, unit test và `nginx-demo-snippet.conf` |
| `seed/realtime.mjs` | Dựng dữ liệu cố định cho các ca đo SSE (`hops`, `latency`, `load-it-doi`, `load-don-ghi`) |
| `stack/measure/` | Lấy mẫu CPU, truy vấn kiểm sau lượt đo, gộp và phân tích số cho báo cáo đo |
| `seed/seed.mjs` | Dựng dữ liệu của buổi thi chuẩn qua API quản trị |
| `k6/exam-session.js` | Kịch bản buổi thi chuẩn |
| `k6/*.test.mjs` | `node --test`, không cần k6 |
| `observability/` | Cấu hình Prometheus, cảnh báo và Grafana (do `PERF-4` viết) |
| `reports/` | Báo cáo đo |

## Cổng và đích scrape

| Cổng trên máy `cty` | Dịch vụ |
| --- | --- |
| `18360` (mọi giao diện) | nginx: cổng vào web học viên và k6, như trình duyệt và app |
| `127.0.0.1:18364` | nginx: cổng vào web quản trị (`web-admin`) |
| `127.0.0.1:18361` | nginx → hai API, chỉ cho `seed.mjs` và công cụ đo |
| `127.0.0.1:18362` | Grafana (người dùng `admin`, mật khẩu `GRAFANA_ADMIN_PASSWORD` trong `.env.perf`) |
| `127.0.0.1:18363` | Prometheus |

Đích scrape chỉ nằm trong mạng của compose, không publish:

| Job | Đích | Đường |
| --- | --- | --- |
| `api` | `api-1:9464`, `api-2:9464` | `/metrics` (`THI360_METRICS_PORT`) |
| `worker` | `worker:9464` | `/metrics` |
| `keycloak` | `keycloak:9000` | `/metrics` (`KC_METRICS_ENABLED`, cổng quản trị) |
| `nginx` | `nginx-exporter:9113` | `/metrics` (đọc `nginx:8080/stub_status`) |
| `cadvisor` | `cadvisor:8080` | `/metrics` (CPU từng container) |

## Dựng và gỡ

```bash
docker ps --format '{{.Names}}'            # ghi lại trước khi dựng
perf/stack/up.sh                           # build nếu thiếu ảnh, chờ mọi dịch vụ healthy
perf/stack/up.sh --build                   # build lại ảnh từ mã hiện tại
perf/stack/down.sh                         # gỡ theo tên project, giữ dữ liệu
perf/stack/down.sh -v                      # gỡ và xóa dữ liệu
docker ps --format '{{.Names}}'            # danh sách ngoài thi360-perf phải như trước
```

`up.sh` cần Docker và Node 22. Mọi bí mật (mật khẩu cơ sở dữ liệu, Keycloak, tài khoản quản trị `platform`, tài khoản tải `PERF_USER_PASSWORD`) nằm trong `perf/stack/.env.perf`; không in, không chép vào báo cáo.

## Dựng dữ liệu

```bash
node perf/seed/seed.mjs --users 1000
```

Chạy lại không tạo trùng: tài khoản `perf-1` … `perf-N`, đề và lớp `PERF-STD`, câu hỏi `PERF-STD-Q001` … `Q040`. Lệnh in số đếm đọc qua API quản trị (`exams`, `questions`, `perfUsers`, `classMembers`) để so giữa hai lần chạy. Đề: HSA, phạm vi môn Toán, chế độ ôn luyện, một phần 15 phút, 40 câu một lựa chọn; 20 câu có ảnh PNG khoảng 230 KB, câu 21 có tệp MP3 180 giây khoảng 2,9 MB. Mỗi học viên được 2 lượt qua lớp `PERF-STD`. Cờ: `--base-url` (mặc định `http://127.0.0.1:18361`), `--exam-code`, `--concurrency`.

## Kịch bản k6

k6 ghim bản `grafana/k6:2.4.0`. Chạy từ gốc repo:

```bash
k6 run -e USERS=20 perf/k6/exam-session.js
# hoặc bằng container, cùng cách gọi:
docker run --rm -v "<gốc repo>:/work" -w /work grafana/k6:2.4.0 run \
  -e USERS=20 -e BASE_URL=http://host.docker.internal:18360 perf/k6/exam-session.js
```

| Biến | Mặc định | Ý nghĩa |
| --- | --- | --- |
| `BASE_URL` | `http://127.0.0.1:18360` | Đích; phải nằm trong danh sách cho phép |
| `PERF_ALLOWED_HOSTS` | | Thêm host được phép, phân cách bằng dấu phẩy |
| `USERS` | `20` | Số người ảo; người ảo thứ `i` dùng tài khoản `perf-<i>` |
| `LOGIN_WINDOW_SEC` | `600` | Đăng nhập rải đều trong khoảng này trước giờ thi |
| `START_WINDOW_SEC` | `120` | Bấm bắt đầu rải đều trong khoảng này từ giờ thi |
| `BEARER_SHARE` | `0.2` | Tỉ lệ người ảo đăng nhập như app và gửi `Authorization: Bearer` |
| `RANGE_SHARE` | `0.5` | Tỉ lệ người ảo dùng cookie tải audio bằng `Range: bytes=0-` như trình duyệt |
| `EXAM_CODE` | `PERF-STD` | Mã đề |
| `PERF_USER_PASSWORD` | đọc từ `perf/stack/.env.perf` | Mật khẩu tài khoản tải |
| `GIT_SHA` | `unknown` | Ghi vào tổng kết |
| `SUMMARY_OUT` | `perf/k6/out/summary.json` | Tệp tổng kết |

Mỗi người ảo đi qua nginx và proxy `/api/**` của `web-student`: đăng nhập trong pha đăng nhập, mở danh sách đề và `prepare`; tới giờ bấm bắt đầu, hỏi `state` mỗi giây (5 giây sau 90 giây) tới `IN_PROGRESS`, gặp `ABORTED` vì `GENERATION_BUSY` thì tự bắt đầu lại tối đa 3 lần sau 2, 4, 8 giây lệch tối đa 20% với `Idempotency-Key` mới; nhận phiên sửa, đi lần lượt 40 câu (tải ảnh khi mở câu, lưu vị trí sau 400 ms, lưu đáp án 800 ms sau khi chọn, 40 câu trải trong 80% thời lượng), heartbeat 30 giây, mở lượt nghe ở câu có audio rồi tải audio một lần và báo tiến độ 10 giây một lần tới hết; gặp 429 thì chờ `Retry-After`; gọi `state` 500 ms sau hạn nộp; đọc kết quả mỗi 3 giây khi còn `GRADING` (tối đa 120 giây); cuối cùng đọc `attemptsLeft` của `prepare` để kiểm đã mất đúng một lượt. Người ảo Bearer làm mới token qua `/auth/mobile/refresh` khi gặp 401 như app; người ảo cookie để proxy tự làm mới khi cookie `thi360_at` hết hạn, và bước `token_refresh` đếm các request đó.

Tổng kết (`SUMMARY_OUT`, chép kèm vào stdout): SHA, đích, RTT và băng thông (đo ở `setup` bằng `/__perf/ping` và tệp 16 MiB `/__perf/blob` của nginx), từng bước với số request, lỗi theo mã (502, 504 tách riêng), p50/p95/p99 phía client; tách `cookie` và `bearer`; số `GENERATION_BUSY` máy chủ trả và số người bỏ cuộc; thời gian từ lần bấm đầu tới `IN_PROGRESS`; `usesConsumedPerUser.violations`.

## Từ chối đích ngoài môi trường đo

`k6/guard.mjs` chạy trước request đầu tiên của cả kịch bản và `seed.mjs`: đích phải là `localhost`, `127.0.0.1`, `host.docker.internal`, `100.110.60.114` (Tailscale của `cty`) hoặc host thêm qua `PERF_ALLOWED_HOSTS`; mọi host thuộc `zone17.click` (gồm `thi360.zone17.click`, `admin.thi360.zone17.click`) bị chặn kể cả khi được thêm. Sai đích thì thoát khác 0 kèm lý do.

```bash
node --test perf/k6/guard.test.mjs perf/k6/summary.test.mjs
```

## Đo N = 1000

Chỉ chạy trong cửa sổ đo của Orchestrator (giữ `mvn.lock` rồi `locks/perf-stack.lock` trên `cty`). Trước mỗi lần: `down.sh -v`, `up.sh`, `seed.mjs --users 1000` để mọi lần bắt đầu từ cùng dữ liệu sạch. k6 chạy trên `cty` (P2-D-96: đường từ máy khác không đủ băng thông) trong container giới hạn CPU, nối thẳng mạng compose tới nginx:

```bash
docker run --rm --name thi360-perf-k6 --cpus=2 --network thi360-perf_default -v "<gốc repo>:/work" -w /work grafana/k6:2.4.0 run \
  -e BASE_URL=http://nginx -e PERF_ALLOWED_HOSTS=nginx -e USERS=1000 -e GIT_SHA=<sha đang đo> \
  -e SUMMARY_OUT=perf/k6/out/<nhãn>.json perf/k6/exam-session.js
```

Trong lúc chạy: `perf/stack/measure/sample-stats.sh <stats.jsonl> & sampler=$!` (dừng bằng `kill $sampler`) ghi CPU từng container (cả k6, nên container k6 mang tên `thi360-perf-k6`). Sau lượt: lưu tổng kết gốc cạnh báo cáo trong `perf/reports/`, rồi dùng `perf/stack/measure/` (`post-run.sql` truy vấn kiểm, `cpu-csv.mjs` gộp CPU theo giây, `analyze.mjs` CPU theo pha, phần chậm thêm do proxy theo `rid` của log nginx, heartbeat trong cửa sổ hết hạn, băng thông). Lần đo nền: `perf/reports/2026-11-baseline.md`.

## Sai khác của môi trường đo so với mặc định

- `THI360_SECURITY_RATELIMIT_LOGINPERIPLIMIT=2000`: k6 đăng nhập 1000 người từ một IP, mặc định chặn ở 20 (100 sau `PERF-2`) mỗi phút (đặc tả A-7).
- Máy phát tải k6 chạy cùng máy `cty` với stack, container giới hạn 2 CPU, nối thẳng mạng compose (P2-D-96); CPU của k6 được ghi cùng các container khác.
- Tiến trình `worker` chạy profile `api,worker` và không nằm trong upstream của nginx, vì profile `worker` riêng chưa khởi động được (`TestApiAbsentSecurityConfig` cần Spring MVC); sửa thuộc `PERF-4`.
- Không nạp dữ liệu dev; hồ sơ kỳ thi HSA do `seed.mjs` khai qua API như dữ liệu dev.
- `THI360_VNPAY_MODE=MOCK`, `THI360_COOKIE_SECURE=false` (HTTP nội bộ), kho tự tạo bucket.
- Keycloak chạy `start` với `--http-enabled=true`, hostname `http://keycloak:8080`, chung máy PostgreSQL với ứng dụng.
- `web-student` gọi API qua thêm một chặng nginx nội bộ (`:8081`) để cân bằng hai API; đặc tả 4.9 chỉ có một nginx trước Next.js.
- nginx không ghi thân phản hồi lớn ra tệp tạm (`proxy_max_temp_file_size 0`), `worker_connections 8192`.
- Mỗi người ảo là một luồng k6 tuần tự: một request chậm làm trễ các mốc khác của chính người đó (heartbeat, lưu), trong khi trình duyệt chạy các timer độc lập. Khi máy chủ quá tải, nhịp gửi thực tế thấp hơn client thật.
