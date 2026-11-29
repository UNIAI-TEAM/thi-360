# Lần đo nền N = 1000 (PERF-1, UNI-2881)

Đo buổi thi chuẩn (đặc tả `docs/specs/2026-11-29-chiu-tai-1000-nguoi-thi.md` mục 5) trên mã trước mọi sửa đổi của đợt, để các task sau so sánh. Báo cáo chỉ ghi điều đã đo; phần chưa đo được ghi rõ ở mục 6.

## 1. Cấu hình

| Mục | Giá trị |
| --- | --- |
| Ngày | 2026-11-29, cửa sổ đo 18:25:45 → 19:55:40 (+07), giữ `mvn.lock` rồi `locks/perf-stack.lock` |
| Mã được đo | backend, `apps/web-student`, `packages/` giống hệt `integration/app-hoc-vien-cong-thi` @ `afe68586` (`git diff afe68586 10b45954 -- backend apps/web-student packages contracts/mobile/legal` rỗng) |
| Kịch bản k6 | `perf/k6/exam-session.js` @ `10b45954`, k6 `grafana/k6:2.4.0` |
| Ảnh | `thi360-perf-backend` (`eclipse-temurin:21.0.13.1_2-jre-noble`), `thi360-perf-web-student` (`node:22.23.5-bookworm-slim`, `next start`) |
| Máy `cty` | Intel Core i5-10400 (6 nhân, 12 luồng), RAM 32 GB, Windows 10 Pro, Docker Desktop 28.1.1 trên WSL2 (kernel 6.6.87.2), Docker thấy 12 CPU, 15,5 GiB |
| Số bản chạy | nginx 1, `web-student` 1, API 2 (`api-1`, `api-2`, cân bằng `least_conn`), worker 1, PostgreSQL 1 (chung với Keycloak), Redis 1, MinIO 1, Keycloak 1 (`start`) |
| Cấu hình ứng dụng | mặc định của mã: pool Hikari 10, Tomcat 200 luồng, sinh đề 4 luồng / hàng chờ 32; không đặt giới hạn CPU, RAM cho container |
| Dữ liệu | trước mỗi lượt: `down.sh -v`, `up.sh`, `seed.mjs --users <N>`; đề HSA môn Toán ôn luyện, 1 phần 15 phút, 40 câu một lựa chọn, 20 ảnh PNG ~230 KB, 1 MP3 180 giây ~2,9 MB; mỗi người 2 lượt |
| Thông số kịch bản | `LOGIN_WINDOW_SEC=600`, `START_WINDOW_SEC=120`, `BEARER_SHARE=0.2` (200 người như app), `RANGE_SHARE=0.5` (trong số người dùng cookie) |

## 2. Sai khác của môi trường đo

So với cấu hình mặc định và với kế hoạch (`docs/plans/2026-11-29-chiu-tai-1000-nguoi-thi.md` A5):

1. **k6 chạy trên chính `cty`**, không từ `local` (quyết định P2-D-96 của người yêu cầu). Lý do: đường `local` → `cty` đo được 29,5 Mbps một luồng và ~23 Mbps tám luồng song song, trong khi buổi thi chuẩn cần ~85 Mbps trung bình (mỗi người ~7,8 MB ảnh, audio, JSON). k6 chạy trong container giới hạn `--cpus=2` (trần 200% một lõi trên 12 luồng). CPU của k6 được ghi theo giây cùng mọi container (mục 4 và `2026-11-baseline/cpu-per-second-*.csv`).
2. **k6 nối thẳng mạng compose tới `nginx:80`**, không qua cổng publish 18360. Lượt kiểm N = 200 đi qua `host.docker.internal:18360` có 1 request lỗi môi trường (`dial: i/o timeout` ở đăng nhập, không tới nginx) do lớp chuyển tiếp cổng của Docker Desktop; hai lượt N = 1000 bỏ lớp này. Đường đi trong stack giữ nguyên: nginx → `web-student` (proxy `/api/**`) → nginx `:8081` → API.
3. RTT và băng thông trong tổng kết là của cầu Docker trên cùng máy (RTT < 1 ms; băng thông một tệp 16 MiB 341 và 1597 Mbps, dao động lớn vì chỉ một mẫu), không đại diện cho mạng của điểm thi.
4. `THI360_SECURITY_RATELIMIT_LOGINPERIPLIMIT=2000`: mọi người ảo đến từ một IP (đặc tả A-7).
5. Tiến trình `worker` chạy profile `api,worker` (ngoài upstream của nginx) vì profile `worker` riêng chưa khởi động được ở mã này; `PERF-4` sửa. Lần đo của `PERF-QA` dùng worker đúng profile.
6. `web-student` gọi API qua thêm một chặng nginx nội bộ `:8081` để cân bằng hai API; nginx `worker_connections 8192`, không ghi thân phản hồi lớn ra tệp tạm.
7. Mỗi người ảo là một luồng k6 tuần tự; khi máy chủ chậm, nhịp gửi thực tế thấp hơn trình duyệt (các timer của trình duyệt độc lập). Ở hai lượt này mọi bước có p99 dưới 110 ms nên ảnh hưởng không đáng kể.
8. Không có dữ liệu dev; hồ sơ kỳ thi HSA khai qua API quản trị.

## 3. Kết quả phía client (k6), hai lượt N = 1000

Cả hai lượt: 1000/1000 người hoàn tất (`completed`; cookie 800, Bearer 200), không người nào bỏ cuộc, k6 thoát 0. Tổng kết gốc: `2026-11-baseline/n1000-run1.json`, `n1000-run2.json` (và lượt kiểm `n200.json`).

| Chỉ số | Lượt 1 | Lượt 2 | Trung vị | Độ lệch |
| --- | --- | --- | --- | --- |
| Request của k6 | 164 078 | 164 035 | | 0,03% |
| 5xx (gồm 502, 504) | 0 | 0 | 0 | |
| `GENERATION_BUSY` máy chủ trả / người bỏ cuộc | 0 / 0 | 0 / 0 | 0 / 0 | |
| Bấm bắt đầu → `IN_PROGRESS` p95 / p99 (ms) | 1094 / 1127 | 1087 / 1131 | 1091 / 1129 | 0,6% / 0,4% |
| `usesConsumedPerUser.violations` (trên 1000 người đã vào bài) | 0 | 0 | 0 | |
| 401 của người dùng Bearer (token 5 phút hết hạn, app làm mới rồi gửi lại) | 568 | 556 | | |

Thời gian tới `IN_PROGRESS` phía client bị chặn dưới bởi nhịp hỏi trạng thái 1 giây của màn chờ: phía máy chủ, từ lúc tạo lượt tới `started_at` có p95 0,083 / 0,080 s, max 0,18 / 0,22 s (truy vấn cơ sở dữ liệu sau lượt đo).

p95 phía client theo bước (ms), mọi bước không có lỗi ngoài 401 hết hạn token của người dùng Bearer:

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

Phần chậm thêm do proxy `web-student` khi lưu đáp án (thời gian request của nginx cổng 80 trừ cổng 8081 cùng `rid`, 80 114 và 80 128 cặp): p50 4 / 5 ms, p95 20 / 22 ms, p99 38 / 46 ms.

## 4. Kết quả phía máy chủ

Cơ sở dữ liệu sau mỗi lượt (`tools/post-run.sql` trong thư mục Run): 1000 lượt `SCORED` / `TIME_UP`, mỗi người đúng 1 lượt, 0 lượt `ABORTED`; chấm điểm sau hạn hiệu lực p50 1,54 s, p95 2,42 s, max 2,53 / 2,54 s; 0 lượt chưa chấm, 0 lỗi chấm; 0 đáp án nhận sau hạn.

CPU theo pha, phần trăm một lõi (100% = một luồng), lượt 1 / lượt 2. Pha đăng nhập: 600 giây đầu; bắt đầu: 120 giây kế; làm bài: phần còn lại. Số theo giây: `2026-11-baseline/cpu-per-second-n1000-run1.csv`, `-run2.csv` (lấy mẫu `docker stats` ~1 giây).

| Container | Đăng nhập TB / p95 | Bắt đầu TB / p95 | Làm bài TB / p95 |
| --- | --- | --- | --- |
| keycloak | 9,3 / 23,9 · 9,6 / 27,7 | 10,3 / 26,3 · 9,7 / 26,4 | 3,7 / 10,9 · 3,8 / 12,4 |
| web-student | 4,7 / 20,9 · 4,3 / 17,2 | 53,3 / 84,4 · 50,5 / 81,4 | 55,3 / 83,9 · 56,6 / 85,8 |
| api-1 | 4,5 / 15,9 · 4,8 / 15,7 | 88,8 / 153,9 · 90,0 / 167,8 | 56,4 / 120,6 · 60,5 / 129,2 |
| api-2 | 4,9 / 16,5 · 4,8 / 14,5 | 89,5 / 159,1 · 87,3 / 143,1 | 55,9 / 119,7 · 58,3 / 123,5 |
| worker | 1,4 / 4,2 · 1,3 / 4,2 | 0,5 / 2,1 · 0,5 / 1,8 | 3,6 / 22,2 · 3,9 / 21,5 |
| postgres | 2,4 / 5,2 · 2,3 / 5,0 | 52,2 / 82,9 · 50,2 / 81,1 | 31,6 / 44,7 · 32,1 / 46,2 |
| nginx | 0,4 / 0,9 · 0,4 / 0,9 | 12,7 / 22,1 · 12,2 / 21,4 | 14,1 / 21,5 · 14,2 / 21,8 |
| redis | 0,8 / 1,4 · 0,8 / 1,4 | 3,6 / 6,0 · 3,5 / 5,6 | 4,2 / 6,0 · 4,2 / 6,0 |
| minio | 0,9 / 3,8 · 0,8 / 3,7 | 5,3 / 12,5 · 4,8 / 9,6 | 4,7 / 10,4 · 4,7 / 10,0 |
| **k6** (trần 200) | 1,4 / 2,1 · 1,4 / 2,1 | 19,3 / 32,4 · 18,3 / 27,9 | 18,1 / 24,3 · 18,3 / 25,2 |

Đỉnh một giây cao nhất: api 289% / 282% (pha bắt đầu), worker 145% / 310% (pha làm bài, lúc chấm điểm sau hạn), k6 153% / 127%. Tổng CPU trung bình của cả stack và k6 ở pha bắt đầu khoảng 3,4 lõi trên 12 luồng.

Đăng nhập: p95 phía client 81 / 82 ms; CPU Keycloak trong pha đăng nhập trung bình 9,3 / 9,6% một lõi, p95 24 / 28%.

## 5. Điều lần đo nền không tái hiện

Ở N = 1000 trên `cty` với cấu hình mặc định, lần đo nền **không** tái hiện `GENERATION_BUSY`, 5xx hay lỗi hết thời gian chờ: không có lượt `ABORTED`, không 502/504, mọi người ảo hoàn tất. Các chỉ số gần giới hạn nhất ở pha bắt đầu (1000 người bấm trong 120 giây):

- mỗi bản API trung bình ~89% một lõi, p95 ~140–170%, đỉnh ~280–290%;
- PostgreSQL trung bình ~50% một lõi, p95 ~81–83%;
- `web-student` trung bình ~50–57% một lõi, p95 ~81–86% ở cả pha bắt đầu lẫn làm bài; đây là một tiến trình Node.js một luồng chính.

Không đo được trực tiếp ở nền: số kết nối Hikari đang dùng và đang chờ, hàng chờ sinh đề, luồng Tomcat bận (mục 6). Kết luận rằng pool hay hàng chờ "còn dư" vì vậy chưa có số liệu, chỉ biết là không có lỗi.

## 6. Đối chiếu ngưỡng của đặc tả

Ngưỡng mục 9 lấy độ trễ phía máy chủ từ Prometheus làm số chính; số đo `thi360_*` của backend chưa có ở mã nền (do `PERF-4` thêm), nên các ngưỡng độ trễ dưới đây mới có số phía client, luôn lớn hơn hoặc bằng thời gian phía máy chủ.

| Ngưỡng (mục 9) | Nền đo được | Ghi chú |
| --- | --- | --- |
| Sinh đề: không ai bỏ cuộc; `GENERATION_BUSY` ≤ 1% lần bắt đầu; 99% sang `IN_PROGRESS` trong 60 giây | Đạt: 0 bỏ cuộc, 0 `GENERATION_BUSY`, p99 1,13 s | `thi360_generation_rejected_total` chưa có |
| 5xx dưới 0,1%; không lỗi chờ kết nối cơ sở dữ liệu hay kho | Đạt về 5xx (0); lỗi chờ kết nối: không thấy 5xx nào, chưa có số đo pool | |
| Lưu đáp án p95 ≤ 500 ms | Phía client 33 / 35 ms | Phía máy chủ chưa đo được |
| Heartbeat p95 ≤ 300 ms | Phía client 32 / 32 ms | Phía máy chủ chưa đo được |
| Ảnh p95 ≤ 800 ms | Phía client 36 / 38 ms | Phía máy chủ chưa đo được |
| Đăng nhập p95 ≤ 2 s trong pha đăng nhập | Phía client 81 / 82 ms | Phía máy chủ chưa đo được |
| Proxy thêm cho lưu đáp án p95 ≤ 200 ms | 20 / 22 ms (log nginx) | |
| Hết giờ: `max(graded_at − hạn)` ≤ 120 s | Đạt: 2,5 s | p95 heartbeat của lượt chưa hết giờ trong lúc đóng dồn: không áp dụng, buổi thi chuẩn hết giờ rải theo giờ bắt đầu |
| AC-47 (a), (c) | 0 đáp án sau hạn; 0 lượt chưa chấm hay lỗi chấm | Biến thể hết giờ dồn là của `PERF-5` |
| AC-12: `hikaricp_connections_pending` ở pha bắt đầu | Chưa đo được | Cần registry Prometheus của `PERF-4` |
| Chọn phần dồn (AC-56) | Không thuộc buổi thi chuẩn | |

## 7. Cách lặp lại

`perf/README.md` mục "Đo N = 1000". Mỗi lượt: `perf/stack/down.sh -v`, `perf/stack/up.sh`, `node perf/seed/seed.mjs --users 1000`, rồi k6 trong container trên `cty`:

```bash
docker run --rm --cpus=2 --network thi360-perf_default -v "<gốc repo>:/work" -w /work grafana/k6:2.4.0 run \
  -e BASE_URL=http://nginx -e PERF_ALLOWED_HOSTS=nginx -e USERS=1000 -e GIT_SHA=<sha> \
  -e SUMMARY_OUT=perf/k6/out/<nhãn>.json perf/k6/exam-session.js
```

CPU lấy bằng `docker stats` liên tục trong lúc chạy; log nginx (`docker logs thi360-perf-nginx-1`) cho phần chậm thêm do proxy theo `rid`.
