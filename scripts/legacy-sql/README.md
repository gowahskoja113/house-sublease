# SQL chạy tay (trước khi dùng Flyway)

Các script trong thư mục này là những lần sửa schema/dữ liệu chạy tay trước khi project
chuyển sang Flyway (12/2026). Toàn bộ thay đổi schema trong đó đã có trong
`src/main/resources/db/migration/V1__baseline_schema.sql`.

Giữ lại để tra cứu, **không cần chạy** trên DB mới. Thay đổi schema từ nay viết thành file
`src/main/resources/db/migration/V{n}__mo_ta.sql`.
