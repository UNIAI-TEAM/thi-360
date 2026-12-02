# Fixture màn chuẩn bị TSA thật (T16 · AC-2 + AC-6 · D-124)

Các tệp JSON trong thư mục này được chép **nguyên byte** (không chỉnh sửa nội dung, không chuyển kiểu) từ đầu ra API chuẩn bị lượt thi thật (`GET /api/v1/me/entitlements/{id}/prepare`) trên cùng hàng phiên bản đã công bố với fixture thẻ bài.

- **Lớp IT sinh dữ liệu:** `vn.unicom.thi360.exam.application.TsaCardPrepareHandoffIT`
- **Commit SHA:** `0b2ea93913108ec69c692c3f30f026787659b372`
- **Job CI:** `be-t16fix`
- **Đường dẫn artefact gốc:** `reports/T16/ci/0b2ea939/be-t16fix/artifacts/backend/target/tsa-t16-handoff/` (artefact CI: `backend/target/tsa-t16-handoff/<tên-tệp>`)

## Checksum (`sha256sum`)

| Tệp | SHA-256 |
|---|---|
| `tsa-full-edited.prepare.json` | `a03f5fbeebb96151b499baa76ef8ddcede9f1da2983c2ba48c81629a8abefa9b` |
| `tsa-part-reading.prepare.json` | `c18523dfb41df9d30f55b17983074040a566368535c864ce84bb34bdc2c2977e` |
| `tsa-subject-hoa.prepare.json` | `7d5515ca08215217245d80d41230b36e3e5871adab2c584352dc5eff131d0530` |
