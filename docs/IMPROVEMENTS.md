# Những điểm cần cải thiện — SLMS2026

Rà soát ngày 2026-12-16, cập nhật trạng thái ngày 2026-12-18 (nhánh `chore/project-improvements`).

Ký hiệu: ✅ đã xong · 🟡 làm một phần · ⏳ chưa làm

| # | Hạng mục | Trạng thái | Commit |
|---|---|---|---|
| 1 | Dọn file rác trong git | ✅ | `6a27f6b` |
| 2 | Thiếu test | 🟡 | (rải rác ở các commit) |
| 3 | Schema DB → Flyway | ✅ | `6a530d3` |
| 4 | Service quá lớn | 🟡 | commit tách `MaintenanceServiceImpl` |
| 5 | `catch (Exception)` nuốt lỗi | 🟡 | `7145a8a` |
| 6 | Khoá phân tán cho cron | ✅ | `0aa0b2e` |
| 7 | Hai kênh realtime | ✅ | `4d9e9ed` |
| 8 | Cấu hình (JWT, upload, QR) | ✅ | `155ede4` |
| 9 | README | ✅ | `6a27f6b` |
| 10 | `docs/` lẫn lộn | ✅ | `6a27f6b` |

## 1. File rác trong git ✅
- Bỏ khỏi index: `node_modules/`, `docs/_xlsx_tmp/`, `hs_err_pid*.log`, `entity_inventory.json`, và thêm vào `.gitignore`.
- Các script SQL chạy tay chuyển sang `scripts/`.
- `ContractDraftTemplateBuilderTest` trước đây ghi đè file `.docx` đang được track mỗi lần chạy test. Giờ test không ghi file nữa. Muốn sinh lại template thì chạy với `-Dslms.regenerateContractTemplate=true`.

## 2. Test 🟡
Sửa số liệu: lúc rà soát có **20 file test / 83 test**, không phải 6 file như bản trước ghi.
Hiện có thêm test cho Flyway enum-check sync, ShedLock, push thông báo sau commit, origin WebSocket, JWT/refresh, luồng đăng nhập, giới hạn upload ZIP/Excel, và `MaintenanceNotifier`.

**Còn thiếu:** test cho phần tính hoá đơn tiền nhà và điện nước, webhook PayOS, và phân quyền `@PreAuthorize`.

## 3. Schema DB ✅
- Dùng Flyway:
  - `V1__baseline_schema.sql`: schema hiện tại.
  - `V2__LegacySchemaSync`: logic cũ của `DatabaseSchemaMigration`, đã đóng băng.
  - `V3`: bảng ShedLock.
  - `V4`: `token_version`.
- `ddl-auto` mặc định là `validate`.
- Ràng buộc `CHECK` cho cột enum được đồng bộ tự động khi khởi động (`EnumCheckConstraintSynchronizer`).
- DB cũ được baseline ở V1. Xem README, mục "Thay đổi schema database".

## 4. Service quá lớn 🟡
Đã tách `MaintenanceServiceImpl` từ 2.970 xuống khoảng 2.520 dòng. Phần tách ra nằm trong package `service/impl/maintenance/`:
- `MaintenanceResponseAssembler`: dựng DTO response (chỉ đọc).
- `MaintenanceNotifier`: ghi khay chuông và gửi push.
- `MaintenanceCron`: 2 job `@Scheduled`. Trước đây job tự gọi chính service nên `@Transactional` không qua proxy; giờ gọi qua bean.
- Xoá 2 hàm private không dùng.

**Chưa tách:**

| File | Số dòng |
|---|---|
| `TenantOnboardingServiceImpl` | 2.375 |
| `PropertyOnboardingServiceImpl` | 1.601 |
| `TenantBillingServiceImpl` | 1.395 |
| `UtilityInvoiceServiceImpl` | 1.212 |

Nên viết test cho phần tính tiền (mục 2) trước khi tách các service billing.

## 5. `catch (Exception)` 🟡
Số chỗ bắt `Exception` chung giảm từ 113 xuống 89. Những chỗ còn lại đều log hoặc ném lại, trừ `LegacySchemaSync` (đã đóng băng) và `BulkZoneImport` (ghi lỗi theo từng dòng import).

Các bug thật phát hiện được khi rà:
- Gửi thông báo đổi đơn giá bị trùng thì vi phạm unique, làm cả transaction đổi giá rollback.
- `hashFileContent` tải URL tuỳ ý (lỗ hổng SSRF). Đã thay bằng `RemoteFileHasher`: chỉ HTTPS, chỉ host trong whitelist, có timeout, giới hạn dung lượng, không theo redirect.

## 6. Cron ✅
14 job dùng ShedLock (`@SchedulerLock`, khoá trên bảng `shedlock`, lấy giờ của DB).

## 7. Realtime ✅
- WebSocket là kênh chính.
- SSE `/api/v1/notifications/stream` đánh dấu `@Deprecated`, giữ lại đến khi frontend chuyển xong.
- Thông báo chỉ đẩy đi sau khi commit.
- Origin của WebSocket dùng CORS whitelist thay cho `"*"`.

## 8. Cấu hình ✅
- Thêm refresh token (`POST /auth/refresh`) và thu hồi token (`POST /auth/logout-all`, dựa trên `token_version`).
- Đăng nhập sai trước đây trả 500, giờ trả 401.
- Giới hạn upload cấu hình qua env:
  - Excel: chỉ `.xlsx`, tối đa 20MB.
  - ZIP ảnh: tối đa 20MB/ảnh, 300MB tổng sau giải nén, 2.000 ảnh.
- Xoá `app.qr.base-url`: không có code nào dùng.

**Còn lại:** access token mặc định vẫn 10 ngày, nên rút ngắn khi frontend đã dùng refresh.

## 9–10. README, `docs/` ✅
- Sửa link chết trong mục lục và mô tả thư mục.
- Xoá các template hợp đồng cũ và `SLMS2026_v2.zip`. Template chính thức nằm trong `src/main/resources/templates/contract/`.

## Việc còn mở
- Frontend: chuyển sang dùng refresh token và WebSocket, sau đó rút ngắn hạn access token và bỏ SSE.
- Postman collection chưa có `/auth/refresh` và `/auth/logout-all`.
- Thông báo lỗi khi đăng nhập vào tài khoản bị khoá hoặc chưa kích hoạt vẫn để lộ việc tài khoản có tồn tại.
- Tách 4 service lớn còn lại, và viết test billing trước khi tách.
- `plan.md` nâng cấp Java 25 có lỗi (dòng 90, bước 4/5 trùng). Việc nâng cấp đã làm xong ở nhánh `modernize/java-*`, nên plan chỉ còn giá trị lịch sử.
