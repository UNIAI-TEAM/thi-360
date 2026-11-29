# Lần đo nền N = 1000 (PERF-1, UNI-2881)

Đo buổi thi chuẩn (đặc tả `docs/specs/2026-11-29-chiu-tai-1000-nguoi-thi.md` mục 5) trên mã trước mọi sửa đổi của đợt, để các task sau so sánh. Báo cáo chỉ ghi điều đã đo; phần chưa đo được ghi ở mục 5 và 6.

Dữ liệu đi kèm trong `2026-11-baseline/`: tổng kết k6 gốc (`n1000-run1.json`, `n1000-run2.json`, lượt kiểm `n200.json`), CPU theo giây của từng container (`cpu-per-second-*.csv`), kết quả truy vấn cơ sở dữ liệu sau lượt đo (`post-run-*.txt`). Số trong mục 4 và băng thông ở mục 2 tính bằng `perf/stack/measure/analyze.mjs` từ CSV đó và log JSON của nginx (log nginx 83 MB mỗi lượt không commit; giữ trong thư mục Run `reports/PERF-1/runs/`).

## 1. Cấu hình

| Mục | Giá trị |
| --- | --- |
| Ngày | 2026-11-29; cửa sổ đo giữ `mvn.lock` rồi `locks/perf-stack.lock` từ 18:25:45 tới 19:55:40 (+07); trước mỗi lượt không có container ngoài `thi360-perf` và không có tiến trình `java`/`mvn` |
| Mã được đo | `backend/`, `apps/web-student/`, `packages/` giống hệt `integration/app-hoc-vien-cong-thi` @ `afe68586` (`git diff afe68586 10b45954 -- backend apps/web-student packages contracts/mobile/legal` rỗng) |
| Kịch bản k6 | `perf/k6/exam-session.js` @ `10b45954`, k6 `grafana/k6:2.4.0` |
| Ảnh | `thi360-perf-backend` (`eclipse-temurin:21.0.13.1_2-jre-noble`), `thi360-perf-web-student` (`node:22.23.5-bookworm-slim`, `next start`) |
| Máy `cty` | Intel Core i5-10400 (6 nhân, 12 luồng), RAM 32 GB, Windows 10 Pro, Docker Desktop 28.1.1 trên WSL2 (kernel 6.6.87.2); Docker thấy 12 CPU, 15,5 GiB |
| Số bản chạy | nginx 1, `web-student` 1, API 2 (`api-1`, `api-2`, nginx `least_conn`), worker 1, PostgreSQL 1 (chung với Keycloak), Redis 1, MinIO 1, Keycloak 1 |
| Cấu hình ứng dụng | mặc định của mã: pool Hikari 10, Tomcat 200 luồng, sinh đề 4 luồng / hàng chờ 32; container không giới hạn CPU, RAM (trừ k6) |
| Dữ liệu | trước mỗi lượt: `down.sh -v`, `up.sh`, `seed.mjs --users <N>`; đề HSA môn Toán ôn luyện, 1 phần 15 phút, 40 câu một lựa chọn, 20 ảnh PNG ~230 KB, 1 MP3 180 giây ~2,9 MB; mỗi người 2 lượt |
| Thông số kịch bản | `LOGIN_WINDOW_SEC=600`, `START_WINDOW_SEC=120`, `BEARER_SHARE=0.2` (200 người như app), `RANGE_SHARE=0.5` (trong số người dùng cookie) |

## 2. Sai khác của môi trường đo

So với cấu hình mặc định và với kế hoạch (`docs/plans/2026-11-29-chiu-tai-1000-nguoi-thi.md` A5):

1. **k6 chạy trên chính `cty`**, không từ `local` (quyết định P2-D-96 của người yêu cầu). Lý do: đường `local` → `cty` đo được 29,5 Mbps một luồng (tệp 16 MiB, lượt thử N = 20 từ `local`) và khoảng 23 Mbps với tám luồng song song (Orchestrator đo); buổi thi chuẩn đo được cần 7,63 MB mỗi người, trung bình 74,7 / 75,3 Mbps trong 12 phút từ giờ thi và 109,2 / 105,7 Mbps ở đỉnh trung bình 10 giây (lượt 1 / lượt 2, thân phản hồi ở cổng 80). k6 chạy trong container `--cpus=2` (trần 200% một lõi trên 12 luồng); CPU của k6 được ghi theo giây cùng mọi container.
2. **k6 nối thẳng mạng compose tới `nginx:80`**, không qua cổng publish 18360. Lượt kiểm N = 200 đi qua `host.docker.internal:18360` có 1 request lỗi môi trường (`dial: i/o timeout` khi đăng nhập, request không tới nginx) ở lớp chuyển tiếp cổng của Docker Desktop; hai lượt N = 1000 bỏ lớp này. Đường đi trong stack giữ nguyên: nginx → `web-student` (proxy `/api/**`) → nginx `:8081` → API.
3. RTT và băng thông trong tổng kết k6 là của cầu Docker trên cùng máy (RTT dưới 1 ms; một tệp 16 MiB cho 341 và 1597 Mbps), không đại diện cho mạng của điểm thi.
4. `THI360_SECURITY_RATELIMIT_LOGINPERIPLIMIT=2000`: mọi người ảo đến từ một IP (đặc tả A-7).
5. Tiến trình `worker` chạy profile `api,worker` (ngoài upstream của nginx) vì profile `worker` riêng chưa khởi động được ở mã này; `PERF-4` sửa. Lần đo của `PERF-QA` dùng worker đúng profile.
6. `web-student` gọi API qua thêm một chặng nginx nội bộ `:8081` để cân bằng hai API; nginx `worker_connections 8192`, không ghi thân phản hồi lớn ra tệp tạm.
7. Toàn bộ đường đi là HTTP không TLS: `THI360_COOKIE_SECURE=false`; Keycloak chạy `start --http-enabled=true --hostname=http://keycloak:8080`.
8. `THI360_VNPAY_MODE=MOCK`; kho tự tạo bucket (`THI360_S3_AUTO_CREATE_BUCKET=true`); không có dữ liệu dev, hồ sơ kỳ thi HSA khai qua API quản trị.
9. Mỗi người ảo là một luồng k6 tuần tự; khi máy chủ chậm, nhịp gửi thực tế thấp hơn trình duyệt (các timer của trình duyệt độc lập). Ở hai lượt này p99 của mọi bước dưới 110 ms.
10. Không có ảnh chụp bảng Grafana (kế hoạch B3): `perf/observability/` để rỗng cho tới khi `PERF-4` gộp; số đo `thi360_*` chưa có.

## 3. Kết quả phía client (k6), hai lượt N = 1000

Cả hai lượt: 1000/1000 người hoàn tất (cookie 800, Bearer 200), không ai bỏ cuộc, k6 thoát 0. "Trung vị" của hai lượt là trung bình cộng; "độ lệch" là |lượt 1 − lượt 2| / trung vị.

| Chỉ số | Lượt 1 | Lượt 2 | Trung vị | Độ lệch |
| --- | --- | --- | --- | --- |
| Request k6 gửi (= dòng log cổng 80) | 161 186 | 161 166 | 161 176 | 0,01% |
| 5xx (gồm 502, 504) | 0 | 0 | 0 | |
| `GENERATION_BUSY` máy chủ trả / người bỏ cuộc | 0 / 0 | 0 / 0 | 0 / 0 | |
| Bấm bắt đầu → `IN_PROGRESS` p95 / p99 (ms) | 1094 / 1127 | 1087 / 1131 | 1091 / 1129 | 0,6% / 0,4% |
| `usesConsumedPerUser`: kiểm / vi phạm | 1000 / 0 | 1000 / 0 | | |
| 401 của người dùng Bearer (token 5 phút hết hạn; app làm mới rồi gửi lại) | 568 | 556 | 562 | 2,1% |

- Thời gian tới `IN_PROGRESS` phía client bị chặn dưới bởi nhịp hỏi trạng thái 1 giây của màn chờ. Phía máy chủ, từ lúc tạo lượt tới `started_at`: p95 0,083 / 0,080 s, max 0,18 / 0,22 s.
- AC-7 kiểm mọi người đã vào bài, nhưng vế "kể cả người đã gặp `GENERATION_BUSY`" chưa được thử ở nền vì không có lượt nào bị `GENERATION_BUSY`.
- Bước `token_refresh` trong tổng kết gộp hai thứ: request làm mới của người dùng Bearer (568 / 556) và request của người dùng cookie được proxy làm mới phiên trước khi chuyển tiếp (2892 / 2869; thời gian đo là của cả request đó). Vì vậy tổng `count` của các bước (164 078 / 164 035) lớn hơn số request gửi đi.

p95 phía client theo bước (ms); không bước nào có lỗi ngoài 401 hết hạn token của người dùng Bearer:

| Bước | Lượt 1 | Lượt 2 | Trung vị | Độ lệch |
| --- | --- | --- | --- | --- |
| `login` | 81 | 82 | 81,5 | 2,3% |
| `token_refresh` | 57 | 56 | 56,7 | 2,4% |
| `prepare` | 17 | 17 | 16,7 | 0,8% |
| `start` | 59 | 54 | 56,4 | 9,4% |
| `state_poll` | 33 | 32 | 32,4 | 3,5% |
| `claim_session` | 29 | 25 | 27,2 | 14,4% |
| `asset_image` | 36 | 38 | 36,7 | 5,0% |
| `audio_full` | 58 | 62 | 60,3 | 6,7% |
| `audio_range` | 60 | 71 | 65,5 | 17,8% |
| `save_answer` | 33 | 35 | 33,9 | 4,5% |
| `save_position` | 31 | 32 | 31,6 | 4,2% |
| `heartbeat` | 32 | 32 | 31,6 | 0,6% |
| `state_after_deadline` | 34 | 36 | 34,7 | 5,0% |
| `result` | 26 | 26 | 26,5 | 0,0% |

## 4. Kết quả phía máy chủ

**Cơ sở dữ liệu** (`post-run-n1000-run*.txt`): 1000 lượt `SCORED` / `TIME_UP`, mỗi người đúng 1 lượt, 0 lượt `ABORTED`; 0 lượt chưa chấm, 0 lỗi chấm; 0 đáp án nhận sau hạn hiệu lực. Chấm điểm sau hạn hiệu lực: p50 1,54 / 1,54 s, p95 2,42 / 2,42 s, max 2,533 / 2,541 s (trung vị 2,537 s, độ lệch 0,3%).

**Log nginx** (cặp dòng cổng 80 và 8081 cùng `rid`):

- phần chậm thêm do proxy `web-student` khi lưu đáp án (thời gian của cổng 80 trừ cổng 8081; 80 114 / 80 128 cặp): p50 4 / 5 ms, p95 20 / 22 ms (trung vị 21, độ lệch 9,5%), p99 38 / 46 ms;
- heartbeat trong cửa sổ hết hạn (từ `GET …/result` đầu tiên tới cuối cùng, giây 1498–1621 / 1499–1622 tính từ request đầu; heartbeat trong cửa sổ này là của lượt chưa hết giờ): p95 ở cổng 8081 (tới API) 9 / 10 ms, ở cổng 80 19 / 20 ms; 1529 / 1559 request.

**CPU** theo pha, phần trăm một lõi (100% = một luồng), tính từ `cpu-per-second-*.csv` (mẫu `docker stats` gộp theo giây: bỏ dòng lặp, lấy trung bình các mẫu khác nhau trong cùng giây). Pha đăng nhập: 600 giây từ request đầu; bắt đầu: 120 giây kế; làm bài: phần còn lại. Mỗi ô: lượt 1 · lượt 2.

| Container | Đăng nhập TB / p95 | Bắt đầu TB / p95 | Làm bài TB / p95 |
| --- | --- | --- | --- |
| keycloak | 9,3 / 23,6 · 9,6 / 24,8 | 10,3 / 26,0 · 9,5 / 22,3 | 3,7 / 11,5 · 3,8 / 10,3 |
| web-student | 4,7 / 17,1 · 4,4 / 13,5 | 53,3 / 84,0 · 50,3 / 80,9 | 55,3 / 80,5 · 56,3 / 81,3 |
| api-1 | 4,5 / 15,4 · 4,8 / 14,8 | 88,8 / 144,3 · 89,2 / 165,2 | 56,3 / 111,7 · 60,4 / 123,7 |
| api-2 | 4,9 / 15,3 · 4,7 / 13,8 | 89,5 / 158,6 · 86,9 / 132,1 | 55,9 / 113,4 · 58,3 / 114,2 |
| worker | 1,4 / 3,8 · 1,3 / 3,5 | 0,5 / 1,8 · 0,5 / 1,5 | 3,6 / 21,1 · 3,6 / 22,2 |
| postgres | 2,4 / 4,5 · 2,3 / 4,4 | 52,2 / 80,9 · 49,6 / 76,1 | 31,6 / 43,6 · 31,9 / 44,2 |
| nginx | 0,4 / 0,9 · 0,4 / 0,8 | 12,7 / 22,1 · 12,1 / 21,1 | 14,1 / 20,8 · 14,2 / 21,3 |
| redis | 0,8 / 1,3 · 0,8 / 1,2 | 3,6 / 5,9 · 3,5 / 5,5 | 4,2 / 5,7 · 4,2 / 5,8 |
| minio | 0,9 / 3,6 · 0,8 / 3,3 | 5,3 / 10,8 · 4,8 / 8,1 | 4,7 / 9,7 · 4,7 / 8,4 |
| **k6** (trần 200) | 1,4 / 2,0 · 1,4 / 1,8 | 19,3 / 34,9 · 18,3 / 40,0 | 18,1 / 24,0 · 18,3 / 24,7 |

- Giây cao nhất: api 254 / 282% (pha bắt đầu), worker 145 / 179% (pha làm bài, lúc chấm điểm sau hạn), `web-student` 120 / 102%, k6 153 / 80%.
- Tổng CPU trung bình của mọi container kể cả k6: pha đăng nhập 0,3 / 0,3 lõi, pha bắt đầu 3,4 / 3,3 lõi, pha làm bài 2,5 / 2,6 lõi, trên 12 luồng của máy.
- **Đăng nhập:** p95 phía client 81 / 82 ms; CPU Keycloak trong pha đăng nhập trung bình 9,3 / 9,6% một lõi, p95 23,6 / 24,8%.
- **`web-student`:** trung bình 53 / 50% một lõi ở pha bắt đầu và 55 / 56% ở pha làm bài.

## 5. Điều lần đo nền không tái hiện

Ở N = 1000 trên `cty` với cấu hình mặc định, lần đo nền **không** tái hiện `GENERATION_BUSY`, 5xx hay lỗi hết thời gian chờ: không có lượt `ABORTED`, không 502/504, mọi người ảo hoàn tất.

Container dùng CPU nhiều nhất ở pha bắt đầu (1000 người bấm trong 120 giây) là hai bản API (trung bình ~87–90% một lõi mỗi bản, p95 132–165%), PostgreSQL (~50%, p95 76–81%) và `web-student` (~50–53%, p95 81–84%). Không container nào bị giới hạn CPU, và tổng các container (kể cả k6) dùng trung bình ~3,3–3,4 lõi trên 12 luồng của máy (tiến trình Windows ngoài container không được đo); số liệu không cho thấy tài nguyên nào chạm giới hạn.

So với ngưỡng mục 9 (số phía client, là cận trên của thời gian phía máy chủ, trừ dòng "Proxy thêm" lấy từ log nginx và dòng "Chấm điểm" lấy từ cơ sở dữ liệu), trung vị hai lượt:

| Ngưỡng | Đo được / ngưỡng | Tỉ lệ |
| --- | --- | --- |
| Heartbeat p95 | 32 / 300 ms | ≈ 11% |
| Proxy thêm cho lưu đáp án p95 | 21 / 200 ms | ≈ 11% |
| Lưu đáp án p95 | 34 / 500 ms | ≈ 7% |
| Ảnh p95 | 37 / 800 ms | ≈ 5% |
| Đăng nhập p95 | 82 / 2000 ms | ≈ 4% |
| Bắt đầu → `IN_PROGRESS` p99 | 1,13 / 60 s | ≈ 2% |
| Chấm điểm sau hạn, max | 2,54 / 120 s | ≈ 2% |

Chưa đo được ở nền: số kết nối Hikari đang dùng và đang chờ, hàng chờ sinh đề, luồng Tomcat bận, độ trễ phía máy chủ theo endpoint (mục 6). Vì vậy chưa có số liệu cho câu hỏi pool hay hàng chờ còn dư bao nhiêu; chỉ biết là không có lỗi.

## 6. Đối chiếu ngưỡng của đặc tả

Ngưỡng mục 9 lấy độ trễ phía máy chủ từ Prometheus làm số chính; số đo `thi360_*` của backend chưa có ở mã nền (do `PERF-4` thêm), nên các ngưỡng độ trễ dưới đây mới có số phía client hoặc của nginx.

| Ngưỡng (mục 9) | Nền đo được | Chưa đo được |
| --- | --- | --- |
| Sinh đề: không ai bỏ cuộc; `GENERATION_BUSY` ≤ 1% lần bắt đầu; 99% sang `IN_PROGRESS` trong 60 giây | Đạt: 0 bỏ cuộc, 0 `GENERATION_BUSY`, p99 1,13 s | `thi360_generation_rejected_total` |
| 5xx dưới 0,1%; không lỗi chờ kết nối cơ sở dữ liệu hay kho | Đạt về 5xx (0); không có 5xx nào | Số đo pool cơ sở dữ liệu và kho |
| Lưu đáp án p95 ≤ 500 ms | Phía client 33 / 35 ms | Phía máy chủ |
| Heartbeat p95 ≤ 300 ms | Phía client 32 / 32 ms | Phía máy chủ |
| Ảnh p95 ≤ 800 ms | Phía client 36 / 38 ms | Phía máy chủ |
| Đăng nhập p95 ≤ 2 s trong pha đăng nhập | Phía client 81 / 82 ms | Phía máy chủ |
| Proxy thêm cho lưu đáp án p95 ≤ 200 ms | Đạt: 20 / 22 ms (log nginx) | |
| Hết giờ: `max(graded_at − hạn)` ≤ 120 s | Đạt: 2,53 / 2,54 s | |
| Hết giờ: p95 heartbeat của lượt chưa hết giờ trong khoảng đó ≤ 1 s | nginx `:8081` 9 / 10 ms, `:80` 19 / 20 ms | Phía máy chủ |
| AC-47 (a), (c) | Đạt: 0 đáp án sau hạn; 0 lượt chưa chấm hay lỗi chấm | Biến thể hết giờ dồn (`PERF-5`) |
| AC-12: `hikaricp_connections_pending` ở pha bắt đầu | | Cần registry Prometheus của `PERF-4` |
| Chọn phần dồn (AC-56) | Không thuộc buổi thi chuẩn | |

## 7. Cách lặp lại

`perf/README.md` mục "Đo N = 1000". Mỗi lượt: `perf/stack/down.sh -v`, `perf/stack/up.sh`, `node perf/seed/seed.mjs --users 1000`, bật `perf/stack/measure/sample-stats.sh <stats.jsonl> & sampler=$!` (dừng bằng `kill $sampler` khi k6 xong), chạy k6 trong container trên `cty`, rồi:

```bash
docker logs thi360-perf-nginx-1 2>/dev/null | grep '^{' > nginx.jsonl
docker exec -i thi360-perf-postgres-1 psql -U thi360 -d thi360_perf < perf/stack/measure/post-run.sql > post-run.txt
node perf/stack/measure/cpu-csv.mjs stats.jsonl > cpu-per-second.csv
node perf/stack/measure/analyze.mjs cpu-per-second.csv nginx.jsonl 600 120
```
