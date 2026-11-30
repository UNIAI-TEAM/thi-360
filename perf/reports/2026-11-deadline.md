# Hết giờ đồng loạt: đóng bài, outbox, chấm điểm, N = 1000 (PERF-5, UNI-2885)

Đo ba kịch bản của đặc tả `docs/specs/2026-11-29-chiu-tai-1000-nguoi-thi.md` (mục 5, R-8) trên cấu hình của `PERF-2`: buổi thi chuẩn, biến thể hết giờ dồn, biến thể chọn phần dồn (hai phương án tự chọn `ANH` và `SCIENCE`, `P2-D-112`). Kết luận theo AC-50: **mọi số đo đạt AC-47, AC-49, AC-56 nên không đổi mã đóng bài, outbox hay chấm điểm**. Báo cáo chỉ ghi điều đã đo.

Dữ liệu đi kèm trong `2026-11-deadline/`:
- tổng kết k6 gốc `<lượt>.json` và một dòng số chính mỗi lượt `summary.jsonl`;
- ba truy vấn của AC-47 `queries-<lượt>.txt` (`perf/seed/queries/*.sql`) và truy vấn kiểm chung `post-run-<lượt>.txt` (`perf/stack/measure/post-run.sql`);
- số đo Prometheus trong cửa sổ đóng bài `prom-close-window-<lượt>.jsonl`;
- độ trễ ở hai cổng nginx theo nhóm request trong cùng cửa sổ `edge-window-<lượt>.json`;
- đầu ra của `deadline-align` `align-burst-<n>.txt` (1000 lượt được dời, khoảng đích, khoảng cách tới commit); số đo chọn phần phía cơ sở dữ liệu `choice-<lượt>.txt`;
- ảnh chụp bảng Grafana `thi360-exam` của lượt `sci-2` `grafana-sci-2.webp`. Chỉ có ảnh của lượt cuối: mỗi lượt bắt đầu bằng `down.sh -v` nên Prometheus mất dữ liệu của lượt trước, và ảnh chưa được chụp trước khi gỡ ở các lượt `standard`, `burst`, `anh`, `sci-1`. Số Prometheus của mọi lượt nằm trong `prom-close-window-<lượt>.jsonl`, lấy trước khi gỡ.

Log nginx (khoảng 40–80 MB mỗi lượt), CPU từng giây và kết nối PostgreSQL không commit; giữ trong thư mục Run, `reports/PERF-5/runs/<lượt>/`.

## 1. Cấu hình

| Mục | Giá trị |
| --- | --- |
| Ngày, cửa sổ đo | 2026-11-30, `P2-D-114`: giữ `mvn.lock` rồi `locks/perf-stack.lock` từ 10:30:08 tới 15:51:11 (+07). Trước khi dựng: không tiến trình Java, không container ngoài `thi360-perf` |
| Mã được đo | `bd5b4aab` (nhánh `feature/UNI-2885-perf-5-het-gio-dong-loat` gộp `PERF-2` @ `7e48910c`), cây `947a7f1b`. Cả 12 lượt cùng SHA và cùng ảnh `thi360-perf-backend` dựng ở lượt khói đầu (`up.sh --build`). Sau đó nhánh gộp `integration/app-hoc-vien-cong-thi` @ `813fee67` (`PERF-2` squash): `git diff bd5b4aab <đầu nhánh> -- backend perf infra` gồm tệp của báo cáo này và commit `0c49c5ef` sau khi đo (phát hiện của Reviewer): `perf/k6/exam-session.js` bỏ năm `export` không ai dùng (`k6 inspect` giống hệt), `perf/seed/deadline-align.sql` thêm bước kiểm khoảng đích ≥ 60 s trước `COMMIT` (câu lệnh ghi không đổi; hai lượt đo có khoảng cách 89,96 s nên vẫn qua bước kiểm). `backend`, `infra` giống hệt cây đo |
| Máy, số bản chạy | Như `2026-11-tuning.md` mục 1: `cty` (i5-10400, 32 GB, Docker Desktop WSL2); k6 `grafana/k6:2.4.0` `--cpus=2` trên mạng compose; nginx 1, `web-student` 1, API 2, worker 1, PostgreSQL 1 chung với Keycloak (`KC_DB_POOL_MAX_SIZE=30`) |
| Cấu hình backend | Mặc định của `PERF-2`: pool 20, sinh đề 8 luồng, hàng chờ 256. Không đặt gì cho `thi360.outbox` (relay tuần tự, `poll-delay` 2 giây, 200 sự kiện mỗi lần quét) hay worker đóng bài (quét 10 giây, tuần tự, 200 lượt mỗi lô) |
| Mỗi lượt | `down.sh -v`, `up.sh`, `seed.mjs --users 1000` (lượt chọn phần thêm `hsa-full.mjs --users 1000`), k6, chờ hàng chờ `attempt.finished` cạn, ba truy vấn, Prometheus. Dụng cụ: `reports/PERF-5/tools/measure-run.sh` trong thư mục Run |
| Sai khác của môi trường đo | Như lần đo nền mục 2 (gồm `THI360_SECURITY_RATELIMIT_LOGINPERIPLIMIT=2000`, k6 cùng máy) |
| Lượt | khói N = 20 bốn kịch bản (đăng nhập 60 s, bắt đầu 30 s); N = 1000: `standard-1/2`, `burst-1/2`, `anh-1/2`, `sci-1/2` (đăng nhập 600 s, bắt đầu 120 s) |

## 2. Kịch bản và công cụ

- **Buổi thi chuẩn:** `perf/k6/exam-session.js` (của `PERF-1`; `PERF-5` chỉ tách khối dùng lại theo `P2-D-109`, `k6 inspect` trước và sau giống hệt).
- **Hết giờ dồn:** `perf/k6/scenarios/deadline-burst.js` + `perf/seed/deadline-align.{mjs,sql}`. Hai bên dùng chung mốc `ALIGN_AT`. Tới mốc, công cụ chờ đủ 1000 lượt `IN_PROGRESS` của `perf-*`, rồi trong một transaction dời `deadline_at` của mọi phần `OPEN` (và của lượt `SHARED`; đề đo là `PER_PART` nên `attempt.deadline_at` rỗng) vào khoảng 10 giây bắt đầu 90 giây sau lúc chạy, tăng `version`. Mỗi người ảo đọc lại `state` một lần 20–30 giây sau mốc và theo hạn mới. Công cụ từ chối container ngoài danh sách, project compose khác `thi360-perf`, `DOCKER_HOST` từ xa (`node --test perf/seed/deadline-align.test.mjs`).
- **Chọn phần dồn:** `perf/k6/scenarios/choice-burst.js` + `perf/seed/hsa-full.mjs` (đề `PERF-HSA-FULL`, mục 6). `CHOICE_OPTION=ANH|SCIENCE`; người ảo chọn ngay khi phần tự chọn chờ chọn, hỏi `state` mỗi 1,5 giây như web tới khi phần `OPEN`, không gọi `/retry`. `SCIENCE`: 10 tổ hợp 3/5 môn chia đều theo chỉ số người ảo (100 mỗi tổ hợp).

## 3. AC-47: đáp án sau hạn, độ trễ chấm, lượt chưa chấm

Truy vấn chạy sau khi hàng chờ `attempt.finished` cạn (ở mọi lượt: cạn trước lần kiểm đầu).

| Lượt | Lượt hết giờ / có điểm | `late-answers` | `grading-lag` max (p95), s | `ungraded` | Kẹt `IN_PROGRESS` quá hạn |
| --- | --- | --- | --- | --- | --- |
| standard-1 | 1000 / 1000 | 0 | 2,5 (2,4) | 0 | 0 |
| standard-2 | 1000 / 1000 | 0 | 2,6 (2,4) | 0 | 0 |
| burst-1 | 1000 / 1000 | 0 | 32,8 (32,4) | 0 | 0 |
| burst-2 | 1000 / 1000 | 0 | 32,2 (31,7) | 0 | 0 |
| anh-1 | 1000 / 1000 | 0 | 11,1 (2,6) | 0 | 0 |
| anh-2 | 1000 / 1000 | 0 | 10,1 (2,7) | 0 | 0 |
| sci-1 | 1000 / 1000 | 0 | 9,8 (2,6) | 0 | 0 |
| sci-2 | 1000 / 1000 | 0 | 11,1 (2,7) | 0 | 0 |

Ngưỡng mục 9: `max(graded_at − hạn)` ≤ 120 s. Trung vị hai lượt (AC-9): buổi thi chuẩn 2,55 s (độ lệch 3,9%); hết giờ dồn 32,5 s (1,8%). Đạt ở cả hai kịch bản AC-47 yêu cầu, và ở cả hai phương án chọn phần.

Mọi lượt: 1000 / 1000 người ảo `completed`, 0 `GENERATION_BUSY`, `usesConsumedPerUser` 0 vi phạm, 1000 lượt `SCORED` / `TIME_UP`, mỗi người đúng một lượt (`post-run-*.txt`).

## 4. AC-49: heartbeat và đọc trạng thái trong lúc đóng dồn

Cửa sổ đóng bài: buổi thi chuẩn và chọn phần = từ hạn sớm nhất tới hạn muộn nhất + 180 s; hết giờ dồn = khoảng đích của `deadline-align` −10 s tới +190 s. Prometheus phía máy chủ là số đo chính (mục 9), job `api`:

| Lượt | heartbeat p95 (ms) | `GET state` p95 (ms) | lưu đáp án p95 (ms) | Đóng bởi request / worker | `close_lag` max (s) | Chấm một lượt p95 (ms) | Outbox `attempt.finished` đỉnh / tuổi cũ nhất (s) | Hikari pending đỉnh / timeout |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| standard-1 | 24 | 35 | 24 | 965 / 55 | 0,6 | 48 | 23 / 10,4 | 0 / 0 |
| standard-2 | 24 | 32 | 24 | 973 / 47 | 0,7 | 48 | 19 / 10,1 | 0 / 0 |
| burst-1 | 46 | 92 | 46 | 779 / 271 | 8,9 | 58 | 750 / 31,3 | 0 / 0 |
| burst-2 | 35 | 94 | 40 | 756 / 291 | 9,0 | 50 | 697 / 32,9 | 0 / 0 |
| anh-1 | 34 | 47 | 43 | 925 / 80 | 9,1 | 85 | 25 / 9,0 | 8 / 0 |
| anh-2 | 35 | 48 | 45 | 935 / 70 | 8,8 | 83 | 14 / 8,2 | 3 / 0 |
| sci-1 | 31 | 46 | 42 | 940 / 65 | 7,8 | 81 | 15 / 11,0 | 0 / 0 |
| sci-2 | 30 | 46 | 42 | 928 / 77 | 9,1 | 83 | 25 / 11,9 | 3 / 0 |

Ngưỡng: p95 heartbeat của lượt chưa hết giờ ≤ 1 s trong lúc đóng dồn. Histogram không tách lượt đã hết giờ khỏi lượt chưa hết giờ; số trên gồm cả hai, nên là cận trên. Trung vị hết giờ dồn: heartbeat p95 40,5 ms (độ lệch 27%), `state` p95 93 ms (2,2%). Đạt.

Số đếm "đóng bởi" là `increase()` của Prometheus, nội suy nên lệch vài đơn vị so với 1000. Trong hết giờ dồn, worker đóng khoảng 26–28% số lượt (trước khi người ảo gọi `state` 500 ms sau hạn), buổi thi chuẩn 5%.

**Chỗ chậm nhất là relay outbox.** Hết giờ dồn đẩy 700–750 sự kiện `attempt.finished` vào hàng chờ trong khoảng 10 giây; relay xử lý tuần tự nên sự kiện cũ nhất chờ tới 33 s, và lượt cuối có điểm sau hạn 32–33 s. Còn dư khoảng 3,6 lần trước ngưỡng 120 s. Chấm một lượt p95 50–58 ms; CPU worker đỉnh 2,8–3,1 lõi trong cửa sổ (`reports/PERF-5/runs/burst-*/stats-stream.jsonl`).

### 4.1 Độ trễ người thi thấy qua `web-student` (ngoài phạm vi `PERF-5`)

Log nginx ghi cùng `rid` ở cổng 80 (trước proxy `web-student`) và cổng 8081 (API), nên tách được phần chậm của proxy (`edge-window-*.json`):

| Lượt | Nhóm | Cổng 80 p95 / max (s) | Cổng 8081 p95 (s) |
| --- | --- | --- | --- |
| standard-1 | heartbeat; `GET state`; lưu đáp án | 0,021 / 0,066; 0,039 / 0,069; 0,026 / 0,035 | 0,011; 0,034; 0,015 |
| burst-1 | heartbeat; `GET state`; lưu đáp án | 0,985 / 9,18; 8,91 / 9,22; 0,425 / 9,16 | 0,047; 0,083; 0,042 |
| burst-2 | heartbeat; `GET state`; lưu đáp án | 5,93 / 9,13; 9,03 / 9,18; 0,604 / 9,16 | 0,033; 0,095; 0,034 |
| anh-1 | heartbeat; `GET state`; lưu đáp án | 0,494 / 17,5; 0,468 / 17,9; 0,513 / 17,9 | 0,032; 0,044; 0,039 |
| sci-2 | heartbeat; `GET state`; lưu đáp án | 0,484 / 15,5; 0,431 / 15,7; 0,496 / 16,0 | 0,030; 0,042; 0,037 |

- Trong `burst-1`, từ 06:26:25 tới 06:26:43 (10 s hạn mới cộng 1000 lượt `GET state` 500 ms sau hạn), độ trễ ở cổng 80 tăng gần tuyến tính 0 → 9,2 s rồi về dưới 0,1 s. Cùng lúc API trả `GET state` trong p95 83 ms, max 148 ms. `burst-2` cùng mẫu.
- CPU `web-student` (một tiến trình Node) đỉnh 126–129% trong cửa sổ hết giờ dồn, 141–145% trong cửa sổ chọn phần; buổi thi chuẩn 58%.
- Vậy khi cả phòng hết giờ trong 10 giây, người thi qua web (và app, vì app cũng đi qua `/api/**` của `web-student` trong stack đo) có thể chờ tới ~9 s cho `state`, heartbeat, lưu đáp án. Phía máy chủ (AC-49) không bị.
- Đây là giới hạn của một bản `web-student`, không phải của đóng bài, outbox hay chấm điểm (Owned paths của `PERF-5`), nên lane không sửa. Đề nghị: `PERF-QA` và người yêu cầu xem số bản `web-student` (khuyến nghị "nên có bản thứ hai" của `2026-11-tuning.md` mục 6), và có tính phần chậm thêm do proxy vào ngưỡng "Proxy" của mục 9 cho hai biến thể hay không (mục 9 chỉ áp ngưỡng đó cho buổi thi chuẩn, nơi p95 là 6–11 ms).

## 5. AC-56: chọn phần dồn

`choiceToOpenMs` của k6 tính từ ngay trước POST chọn tới phản hồi `state` đầu tiên thấy phần `OPEN` (độ phân giải 1,5 s của nhịp hỏi); cột phía máy chủ là `attempt_part.started_at − choice_confirmed_at` (`choice-*.txt`).

| Chỉ số | anh-1 | anh-2 | sci-1 | sci-2 |
| --- | --- | --- | --- | --- |
| Người ảo tới lúc chọn / chọn thành công | 1000 / 1000 | 1000 / 1000 | 1000 / 1000 | 1000 / 1000 |
| Người phải bấm thử lại (`manualRetryNeeded`) | 0 | 0 | 0 | 0 |
| Phần `GENERATION_FAILED` (k6 / sự kiện `GENERATION_FAILED`) | 0 / 0 | 0 / 0 | 0 / 0 | 0 / 0 |
| `GENERATION_BUSY` của sinh phần | 0 | 0 | 0 | 0 |
| Tỉ lệ `OPEN` trong 60 s | 100% | 100% | 100% | 100% |
| Chọn → `OPEN` phía máy chủ p50 / p95 / p99 / max (s) | 0,080 / 0,123 / 0,202 / 0,586 | 0,080 / 0,129 / 0,169 / 0,369 | 0,067 / 0,101 / 0,146 / 0,350 | 0,068 / 0,105 / 0,159 / 0,258 |
| Chọn → thấy `OPEN` phía k6 p50 / p95 / p99 / max (s) | 1,57 / 1,86 / 2,18 / 17,6 | 1,56 / 1,84 / 2,05 / 15,9 | 1,57 / 1,79 / 1,98 / 14,5 | 1,57 / 1,79 / 1,97 / 2,2 |
| Khoảng 1000 lần xác nhận chọn, đo từ `choice_confirmed_at`: toàn bộ / p1–p99 (s) | 136,8 / 130,2 | 137,8 / 128,1 | 133,6 / 126,6 | 133,8 / 125,2 |

Ngưỡng: không ai phải bấm thử lại; 99% có phần `OPEN` trong 60 s kể từ lúc chọn. Đạt ở cả hai phương án, cả hai lượt. Không lượt nào cần tới lượt tự thử lại của máy chủ (30 s, 2 phút, 5 phút), nên `PartGenerationRetryWorker` không đổi và không có `PartGenerationRetryJitterTest`.

Max phía k6 (14–18 s) nằm ở phần chậm của `web-student` mục 4.1, không ở sinh phần (max phía máy chủ ≤ 0,59 s).

Khoảng chọn (P2-D-111 điều 3): 1000 lần xác nhận chọn trải trong 134–138 s, 98% giữa trong 125–130 s. Khoảng này do phần đầu bắt đầu rải trong 120 giây (`START_WINDOW_SEC`) cộng thời gian chờ `state` sau hạn; mỗi giây có khoảng 7–8 lần chọn.

Phân bố tổ hợp của `SCIENCE` (`choiceBurst.combinations`, cả hai lượt): `LY-HOA-SINH`, `LY-HOA-SU`, `LY-HOA-DIA`, `LY-SINH-SU`, `LY-SINH-DIA`, `LY-SU-DIA`, `HOA-SINH-SU`, `HOA-SINH-DIA`, `HOA-SU-DIA`, `SINH-SU-DIA`: mỗi tổ hợp 100 người ảo (người ảo `vu` dùng tổ hợp `(vu − 1) mod 10`).

## 6. Khác với đề HSA đầy đủ (P2-D-111)

| Phần | Đề HSA `FULL` thật (mẫu `HSA_FULL`) | Đề đo `PERF-HSA-FULL` |
| --- | --- | --- |
| 1. Toán học và xử lí số liệu | 50 câu, 75 phút | 20 câu một lựa chọn, 10 phút |
| 2. Ngôn ngữ – Văn học | 50 câu, 60 phút | Bỏ |
| 3. Khoa học hoặc Tiếng Anh (`CHOICE`, chọn 1 sau khi bắt đầu) | `SCIENCE` (`SUBJECT_CHOICE` chọn 3/5 môn, 17/17/16, ma trận lớp và độ khó bắt buộc) hoặc `ANH` (50 câu, 11 nhóm gồm 3 bộ 1 × 5), 60 phút | **Nguyên văn mẫu cả hai phương án**, chỉ đổi thời lượng 60 → 5 phút và thứ tự 3 → 2 |
| Tổng | 150 câu, 195 phút | 70 câu, 15 phút |

- **Lý do:** một lượt đo phải nằm trong khoảng 35 phút của cửa sổ đo; bài 195 phút không đo lặp được. Phần Văn và phần Toán đứng trước không tham gia đỉnh được đo.
- **Vì sao không làm nhẹ đỉnh:** AC-56 đo đỉnh sinh phần tự chọn khi cả phòng chọn. Phần được sinh giữ đúng mẫu (cùng nhóm, ma trận, chỉ tiêu, số câu), ngân hàng cùng cỡ như seed chuẩn (đúng số câu đề cần: Tiếng Anh 50, mỗi môn khoa học 17 đơn vị). `perf/seed/hsa-full.test.mjs` so phần tự chọn sau khi thu với mẫu trong migration (`V202611180652`, áp `V202611190100`) bằng `deepEqual`, trừ thời lượng và thứ tự. Thời lượng phần tự chọn không vào việc sinh. Ngân hàng đúng cỡ nghĩa là bộ giải không có lựa chọn; với ngân hàng thật lớn hơn, truy vấn ứng viên đọc nhiều dòng hơn, nên đây là cận dưới của chi phí truy vấn, không phải cận trên.
- **Tỉ lệ chọn:** mỗi lượt toàn bộ 1000 người chọn cùng một phương án, đo riêng `ANH` (2 lượt) và `SCIENCE` (2 lượt) theo `P2-D-112`. Toàn bộ chọn một phương án dồn mọi việc sinh vào cùng một loại phần; chia đôi hai phương án không thêm việc nào mà hai trường hợp này chưa có. Theo mã bộ giải (`PaperSolver.solvePick`, `ChoiceGroupAllocator`, `TrimPolicy`), mỗi lần sinh `SCIENCE` có nhiều bước hơn `ANH` (phân bổ 17/17/16, ma trận bắt buộc, bước cắt), nên toàn bộ `SCIENCE` được coi là trường hợp nặng nhất; tổ hợp môn không chênh đáng kể (tổ hợp toàn tự nhiên 9 nhóm, các tổ hợp khác 7–8). Số đo không phân biệt được hai phương án: chọn → `OPEN` phía máy chủ p99 0,15–0,16 s (`SCIENCE`) so với 0,17–0,20 s (`ANH`), không có hàng chờ sinh đề ở cả hai.

## 7. AC-48: đua đóng bài và chấm điểm

`backend/src/test/java/vn/unicom/thi360/attempt/AttemptDeadlineRaceIT.java` (Testcontainers PostgreSQL, ép thứ tự bằng chốt chặn và `pg_stat_activity`):

1. heartbeat giữ khóa đóng lượt, worker bỏ qua (`SKIP LOCKED`);
2. worker giữ khóa, heartbeat chờ rồi thấy `GRADING`;
3. worker giữ khóa, nộp bài chờ rồi nhận `TIME_UP`;
4. hai relay cùng lấy một sự kiện `attempt.finished`: relay thứ hai bỏ qua, chấm đúng một lần;
5. chấm lỗi một lần, relay thử lại sau backoff và chấm; gọi chấm lại lần nữa không tạo điểm thứ hai.

Mỗi ca khẳng định: đóng đúng một lần tại hạn, một lần trừ quyền dùng, một sự kiện outbox, một sự kiện `GRADED`, lượt `SCORED`, sự kiện outbox đã xử lý. Sau mọi lượt đo, `ungraded.sql` = 0 và không lượt nào kẹt (mục 3).

## 8. Lỗi 5xx

| Lượt | 5xx / request | Chi tiết |
| --- | --- | --- |
| standard-1 | 1 / 164 023 | 502 heartbeat |
| standard-2 | 0 / 164 052 | |
| burst-1 | 1 / 79 793 | 502 heartbeat, 06:21:10, trước cửa sổ đóng |
| burst-2 | 0 / 78 370 | |
| anh-1 | 3 / 188 851 | 502 heartbeat (một trong cửa sổ chọn phần) |
| anh-2 | 3 / 188 808 | 502 heartbeat |
| sci-1 | 0 / 189 091 | |
| sci-2 | 3 / 188 796 | 502 heartbeat |

Mọi 502 cùng kiểu `2026-11-tuning.md` mục 3: chỉ có dòng cổng 80, không có dòng 8081 cùng `rid`, trả trong ≤ 0,15 s, `web-student` không ghi log. Tỉ lệ lớn nhất 0,0016% < 0,1%. Không có 5xx nào từ API (Prometheus `http_5xx` rỗng ở mọi cửa sổ).

## 9. AC-50: quyết định

Mọi ngưỡng của AC-47 (buổi thi chuẩn và hết giờ dồn) và AC-49 đạt trên cấu hình của `PERF-2` mà không đổi gì ở `thi360.outbox` hay worker đóng bài; AC-56 đạt ở cả hai phương án mà không cần lệch mốc thử lại. Vì vậy `PERF-5` **không** đổi mã sản phẩm: `git diff --stat origin/integration/app-hoc-vien-cong-thi...HEAD -- backend/src/main` rỗng. Ba phương án sửa của hợp đồng (giảm `poll-delay`, relay song song, worker đóng bài song song) không dùng.

Dư địa đo được: hết giờ dồn có lượt cuối có điểm sau 33 s trên ngưỡng 120 s, do relay outbox tuần tự (mục 4). Nếu số người trong một đợt hết giờ tăng khoảng 3,5 lần trên cùng phần cứng thì relay là chỗ đầu tiên chạm ngưỡng; phương án (1) của hợp đồng là bước đầu tiên khi đó.

## 10. Cách lặp lại

Trong cửa sổ đo (giữ `mvn.lock` rồi `perf-stack.lock`), từ gốc checkout, mỗi lượt:

1. `bash perf/stack/down.sh -v`; `bash perf/stack/up.sh` (thêm `--build` ở lượt đầu); `node perf/seed/seed.mjs --users 1000`; lượt chọn phần thêm `node perf/seed/hsa-full.mjs --users 1000`.
2. k6 trong container như `perf/README.md` mục "Đo N = 1000", với tệp kịch bản:
   - buổi thi chuẩn: `perf/k6/exam-session.js`;
   - hết giờ dồn: `ALIGN_AT=$(( $(date +%s%3N) + (600 + 120 + 180) * 1000 ))`, chạy `perf/k6/scenarios/deadline-burst.js` với `-e ALIGN_AT=$ALIGN_AT`, đồng thời `node perf/seed/deadline-align.mjs --at $ALIGN_AT --expect 1000`;
   - chọn phần dồn: `perf/k6/scenarios/choice-burst.js` với `-e CHOICE_OPTION=ANH` hoặc `SCIENCE`.
3. Chờ `shared.outbox_event` hết `attempt.finished` chưa xử lý, rồi `perf/seed/queries/{late-answers,grading-lag,ungraded}.sql` qua `docker exec -i thi360-perf-postgres-1 psql -U thi360 -d thi360_perf`.
