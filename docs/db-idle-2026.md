# Cho DB ngủ ngoài giờ đá (TiDB RU) — 2026/27

TiDB Cloud Starter tính RU theo truy vấn và chỉ "ngủ" khi khoảng 5 phút liền không có truy vấn. Trước 29/12/2026 các job nền chạm DB vài giây một lần nên DB thức 24/24 (khoảng 20 RU/s, ~1,73 triệu RU/ngày so với hạn 50 triệu/tháng).

## Cổng hoạt động thế nào

`MatchWindowSchedule` (`backend/src/main/java/com/premierhub/dbidle/`) giữ lịch mùa 2026 trong bộ nhớ (id, vòng, giờ bóng lăn, `status`, `provider_status`). Hỏi cổng không bao giờ chạm DB.

- **Khung giờ trận:** từ 40 phút trước giờ bóng lăn đến 3 giờ 30 sau. Trận chưa kết thúc sau 3 giờ 30 được kéo tới tối đa 6 giờ sau giờ bóng lăn. Trận `POSTPONED`, `CANCELLED`, `SUSPENDED` không mở khung.
- **Khung giờ mỗi tiếng:** phút 00 đến hết phút 02 (UTC) của mỗi giờ.
- **Nạp lịch:** lúc khởi động, sau mỗi lần `FootballDataSync` thành công, một lần mỗi khung giờ, và tối đa 10 phút một lần trong khung giờ trận. Nạp lỗi thì giữ bản cũ và ghi WARN. Chưa nạp được lần nào thì cổng **mở** (chạy như cũ) và thử lại sau 30 giây, tăng dần đến 10 phút.
- Log INFO chỉ khi đổi trạng thái: `DB_WINDOW state=OPEN|IDLE next=...`.

| Job | Trong khung giờ trận | Ngoài khung giờ trận |
|---|---|---|
| Push detector (15 s) | đọc DB như cũ | không đọc |
| Push sender (tick 2 s) | `claim` khi có tín hiệu, đến hạn gửi lại, mỗi 60 s | `claim` khi có tín hiệu (thông báo thử, sự kiện mới), đến hạn gửi lại, một lần mỗi khung giờ |
| Tỉ số trực tiếp (30 s) | như cũ | không đọc DB, trừ khi còn trận LIVE đang theo dõi |
| football-data (3 / 10 phút / 6 giờ) | 10 phút; 3 phút khi trong bộ nhớ của tỉ số trực tiếp có trận LIVE từ phút 90 trở đi (tối đa 60 phút cho mỗi trận, quá thì về 10 phút) | 6 giờ, chỉ trong khung giờ; lần đầu sau khởi động chạy ngay |
| FPL tạm tính | 2/10 phút như cũ | trong 72 giờ sau một trận: một lần mỗi khung giờ; không có trận trong 72 giờ: không chạm DB |
| Fantasy tự động | 10 phút | một lần mỗi khung giờ, và một lần sau khởi động |
| Dọn session (Spring Session) | phút 01 mỗi giờ (`spring.session.jdbc.cleanup-cron=0 1 * * * *`) | như trái |
| Dọn push / analytics | 04:02 và 03:02 giờ Việt Nam | như trái |
| `/actuator/health` | kiểm DB thật tối đa 60 s một lần | không chạm DB (đã kết nối được ít nhất một lần thì trả UP) |

Nhịp 3 phút chỉ đọc bộ nhớ của `LiveScoreService`, không thêm truy vấn. Mỗi lần đồng bộ gọi football-data 3 request, nên nhiều nhất 3 request/phút, dưới hạn 10 request/phút. Lỗi vẫn lùi dần 10 → 60 phút như cũ.

Từ 31/12/2026 `FootballDataSync` chỉ ghi dòng thật sự đổi (đội, tên đội, trận, giờ bóng lăn, trạng thái, tỉ số, BXH): đọc theo nhóm, so trong bộ nhớ rồi ghi theo lô. Lần đồng bộ không có gì đổi chỉ còn 9 câu lệnh đọc, so với khoảng 1 620 câu trước đó. `payload_hash` đổi một mình không gây ghi. Tỉ số trực tiếp cũng nhận "Hết trận" ngay khi DB báo `FINISHED` (log `LIVE_TIMING ... ftSource=DB`), không chờ FPL.

Session hết hạn vẫn bị từ chối ngay khi đọc; job dọn chỉ xóa dòng cũ. Health vẫn trả DOWN lúc khởi động khi chưa kết nối DB được lần nào, nên deploy sai DB vẫn bị chặn.

Có khách truy cập thì request vẫn đọc DB bình thường; cổng chỉ áp cho job nền.

## Tắt cổng

Đặt biến môi trường `PREMIERHUB_DB_IDLE_ENABLED=false` (mặc định `true`) rồi khởi động lại. Khi tắt, cổng luôn mở và mọi job về nhịp cũ.

## Kiểm tra trên biểu đồ RU của TiDB

TiDB Cloud Console → chọn cluster → **Overview / Usage**, mục **"Capacity used this month"** và biểu đồ Request Units. Sau khi deploy, ngoài giờ đá và lúc không có khách, RU phải gần 0, với các nhịp nhỏ ở phút 00–02 mỗi giờ. Nếu RU vẫn đều đặn cả giờ thì xem log có `DB_WINDOW state=OPEN` (đang trong khung giờ trận, hoặc lịch chưa nạp được) hay có khách truy cập.
