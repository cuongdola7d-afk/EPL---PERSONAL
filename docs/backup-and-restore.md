# Hướng dẫn Backup TiDB Cloud Starter và Dựng H2 Thử Nghiệm

> Cập nhật theo mốc cutover **15/12/2026** (chuyển production từ Aiven sang **TiDB Cloud Starter, AWS Singapore**). Luôn dùng đúng 2 lệnh cố định `backup-tidb.ps1` và `h2-from-latest-backup.ps1` trong `backend/scripts/`; không tự viết script backup hoặc script dựng H2 mới cho từng đợt thao tác.
>
> *Ghi chú lịch sử:* `backend/scripts/backup-aiven.*` đã gỡ khỏi repo ngày **23/12/2026**, sau khi đường lùi Aiven hết hạn ngày 21/12/2026. Các dump Aiven cũ trong `backend/local-backups/` và `PrismaXI-secrets` vẫn giữ nguyên. **Không dùng Aiven.**

## 1. Vị trí lưu, bảo mật và hạn mức TiDB

- **Database production:** **TiDB Cloud Starter** (region **AWS Singapore**), database `defaultdb`, JDBC URL dạng `jdbc:mysql://<host>:4000/defaultdb`. Backend dùng trust store hệ thống của JDK (`cacerts`) với `sslMode=VERIFY_IDENTITY`, không cần file CA riêng.
- **Vị trí lưu backup:** mọi bản dump TiDB được lưu **ngoài repo** tại `D:\File Jva\PrismaXI-secrets\backups\tidb\<Label>-<yyyyMMdd-HHmmss>\tidb-<Label>-<yyyyMMdd-HHmmss>.sql`.
- **Cảnh báo bảo mật:** file dump chứa bảng `accounts` (gồm email người dùng và mật khẩu đã băm) và dữ liệu phiên. **Không bao giờ** đẩy lên GitHub, đưa vào repo, đính kèm vào issue/PR hoặc chia sẻ qua link công khai.
- **Secrets:** thông tin kết nối TiDB nằm ngoài repo tại `D:\File Jva\PrismaXI-secrets\secrets\tidb-production.env` (`TIDB_HOST`, `TIDB_PORT`, `TIDB_USER`, `TIDB_PASSWORD`, `TIDB_DATABASE`). Script chỉ nạp vào tiến trình con `mysqldump`, không in ra màn hình, không ghi tạm secrets ra đĩa.
- **Hạn mức miễn phí TiDB Cloud Starter:** **5 GiB lưu trữ** và **50 triệu RU/tháng**. Nếu vượt hạn mức, instance sẽ từ chối kết nối mới. Kiểm tra định kỳ trong **TiDB Cloud Console → chọn cluster → Overview / Usage → mục "Capacity used this month"**.

## 2. Hai lệnh cố định

Chạy từ thư mục gốc repo `D:\File Jva\EPL---PERSONAL` trên Windows PowerShell 5.1+ (nếu máy bật ExecutionPolicy `Restricted`, chạy qua `powershell -NoProfile -ExecutionPolicy Bypass -File .\backend\scripts\...`):

### Backup TiDB Cloud Starter (chạy tay hằng tuần & trước thao tác nguy hiểm)

```powershell
.\backend\scripts\backup-tidb.ps1 -Label weekly
```

- Tự chạy `mysqldump` qua TLS (`--ssl-mode=VERIFY_IDENTITY` với system CA bundle), `--routines`, `--triggers`, `--set-gtid-purged=OFF`, `--column-statistics=0`, `--default-character-set=utf8mb4`, `--skip-lock-tables`, `--skip-add-locks`. *(Không dùng `--single-transaction` vì `mysqldump` 8/9 gửi `ROLLBACK TO SAVEPOINT sp` không tương thích với TiDB.)*
- Tự kiểm tra dòng kết thúc `Dump completed`, đếm số bảng `CREATE TABLE` và tính SHA-256.
- In ra đúng **1 dòng kết quả**:

```text
BACKUP_OK path=D:\File Jva\PrismaXI-secrets\backups\tidb\weekly-20261215-165000\tidb-weekly-20261215-165000.sql bytes=4114000 tables=58 sha256=<64-hex>
```

Nếu thiếu `mysqldump`, thiếu file secrets/CA bundle hoặc kết nối lỗi, lệnh in `BACKUP_FAILED <lý do>` (đã che secrets) và trả mã thoát khác 0.

### Dựng H2 thử nghiệm từ bản backup mới nhất (không kết nối TiDB)

```powershell
.\backend\scripts\h2-from-latest-backup.ps1
```

Hoặc chỉ định rõ một file `.sql`:

```powershell
.\backend\scripts\h2-from-latest-backup.ps1 -Backup "D:\File Jva\PrismaXI-secrets\backups\tidb\weekly-20261215-165000\tidb-weekly-20261215-165000.sql"
```

- Tự tìm bản dump mới nhất trong `D:\File Jva\PrismaXI-secrets\backups\tidb\` (fallback về `backend/local-backups/` nếu chưa có dump TiDB).
- Tạo mới hoàn toàn file H2 tại `backend/target/h2-from-backup/premierhub.mv.db` từ các file schema local và toàn bộ câu `INSERT` của file dump (bỏ qua `SPRING_SESSION*`).
- Hoàn toàn offline, **không kết nối TiDB**.

## 3. Khi nào bắt buộc backup (quy tắc 23/11/2026 — giữ nguyên cho TiDB)

- **Bắt buộc backup trước khi chạy production:**
  - Đổi schema (chạy migration `CREATE`/`ALTER`/`DROP`).
  - Xóa hoặc sửa hàng loạt dữ liệu đã có (ví dụ: gộp ID trùng, dọn dữ liệu cũ).
  - Nhập lại hoặc ghi đè dữ liệu cũ.
- **Khuyến nghị định kỳ:** chạy tay `.\backend\scripts\backup-tidb.ps1 -Label weekly` **mỗi tuần 1 lần** để chống rủi ro nhà cung cấp.
- **Không bắt buộc backup:**
  - Nhập dữ liệu vòng đấu thường (chỉ thêm dòng mới, importer idempotent, đã chạy thử thành công 2 lượt trên H2 mới dựng từ dump gần nhất).
- Nếu người dùng đã ghi rõ trong prompt *"người dùng đã backup lúc …"* thì không chạy backup lại.

## 4. Hai lưu ý quan trọng của TiDB khi khôi phục / import

1. **Ràng buộc `CHECK` (`tidb_enable_check_constraint`):** mặc định TiDB tắt ép ràng buộc `CHECK`. Sau khi tạo cluster mới hoặc trước khi mở ghi production, kiểm tra `SELECT @@tidb_enable_check_constraint;` và đảm bảo đã bật bằng `SET GLOBAL tidb_enable_check_constraint = ON;` để ép các ràng buộc như Fantasy OVR ≤ 910.
2. **Introducer `_cp850'` khi nạp dump từ MySQL cũ:** dump xuất từ MySQL 8.4 trên Windows có thể chứa `_cp850'...'` trong biểu thức `CHECK` mà TiDB từ chối (`ERROR 1115`). Luôn đổi `_cp850'` thành `_utf8mb4'` trên **bản sao** của file dump, **không sửa file dump gốc**. *(Dump xuất trực tiếp từ TiDB bằng `backup-tidb.ps1` không có `_cp850'` và nạp thẳng lại vào TiDB được ngay.)*

## 5. Cách khôi phục

### (1) Mở dump để kiểm tra hoặc dựng H2 local

- Chạy `.\backend\scripts\h2-from-latest-backup.ps1 -Backup <file.sql>` để dựng lại đúng trạng thái database tại thời điểm backup trên H2 local.

### (2) Khôi phục ngược lên TiDB production

> **Cảnh báo:** **Chỉ thực hiện khi người dùng yêu cầu rõ ràng bằng chỉ thị riêng.** Không bao giờ tự khôi phục lên TiDB production.

Trình tự an toàn bắt buộc khi được yêu cầu khôi phục:

1. **Backup hiện trạng trước khi ghi đè:** chạy `.\backend\scripts\backup-tidb.ps1 -Label before-restore`.
2. **Tạm dừng thao tác ghi bên ngoài:** đảm bảo các job tự động (`FplProvisionalSync`, `FantasyAutomation`, `FootballDataAutoSync`) không chạy đè trong lúc restore.
3. **Khôi phục từ file dump đã xác minh SHA-256:** nạp credentials từ `D:\File Jva\PrismaXI-secrets\secrets\tidb-production.env` vào biến môi trường con `MYSQL_PWD` và nạp qua `mysql.exe` với `--ssl-mode=VERIFY_IDENTITY --ssl-ca="C:\Program Files\Git\mingw64\etc\ssl\certs\ca-bundle.crt" --default-character-set=utf8mb4 defaultdb`.
4. **Kiểm tra sau khôi phục:** đối chiếu tổng số bảng (`58` bảng), số dòng các bảng trọng yếu và xác nhận `SELECT @@tidb_enable_check_constraint;` trả về `1`.

## 6. Khuyến nghị lưu trữ dài hạn

- Thỉnh thoảng sao chép thư mục `D:\File Jva\PrismaXI-secrets\backups\tidb\` sang ổ USB hoặc cloud cá nhân có bảo mật riêng tư (không chia sẻ công khai).
- Giữ khoảng **5 bản backup gần nhất** cộng thêm các mốc lớn (cutover, trước migration).
