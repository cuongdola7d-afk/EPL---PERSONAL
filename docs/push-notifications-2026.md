# Theo dõi đội và thông báo đẩy (Web Push) — 2026/27

> Trạng thái ngày **24/12/2026**: backend (commit 9d25717/f8018a6) đã migration TiDB và (theo người dùng báo) đang chạy production với `PREMIERHUB_PUSH_ENABLED=true` + `PREMIERHUB_PUSH_DRY_RUN=true`. Giao diện chuông (commit 7406b45) chưa deploy. Hộp thông báo, tên người ghi bàn và thẻ đỏ (đợt 24/12) đã viết và kiểm trên H2 local và một database tạm của TiDB, **chưa commit, chưa deploy, chưa chạy migration 24/12 trên `defaultdb`**. Xem [Thứ tự phát hành](#thứ-tự-phát-hành).

Người dùng không cần đăng nhập. Họ theo dõi CLB hoặc bật chuông cho một trận, rồi nhận thông báo đẩy của trình duyệt. Mọi thông báo cũng nằm trong [hộp thông báo](#hộp-thông-báo) trên web.

| Loại | Tiêu đề | Nội dung |
| --- | --- | --- |
| Sắp đá (`KICKOFF`) | `Man Utd – Nottingham Forest` | `30 phút nữa` (số phút thật còn lại) |
| Bàn thắng (`GOAL`) | `Bàn thắng! Bruno Fernandes ghi bàn` | `Man Utd 1 – 0 Nottingham Forest · 24’` |
| Phản lưới | `Bàn thắng! Murillo phản lưới` | như trên |
| Bàn thắng chưa có tên | `Bàn thắng cho Man Utd!` | như trên |
| Hủy bàn (`GOAL_CANCELLED`) | `Bàn thắng bị hủy` | `Man Utd 0 – 0 Nottingham Forest · 26’` |
| Thẻ đỏ (`RED_CARD`) | `Thẻ đỏ! Murillo` (không có tên: `Thẻ đỏ cho Nottingham Forest!`) | `Man Utd 1 – 0 Nottingham Forest · 50’` |
| Hết trận (`FULL_TIME`) | `Hết trận: Man Utd 1 – 0 Nottingham Forest` | `Bạn chấm mấy điểm?` hoặc `Xem lại trận đấu` |

- Không biết phút thì bỏ ` · 24’`.
- Nhiều bàn trong một lần đọc vẫn là **một** thông báo: `Bàn thắng! A và B ghi bàn`, `Bàn thắng! A ghi bàn, B phản lưới`. Cùng một người ghi hai bàn thì chỉ nêu tên một lần.

Code: `backend/src/main/java/com/premierhub/push/` (luật tên và tiêu đề thuần ở `PushGoals`). Lược đồ H2: `backend/src/main/resources/push-schema.sql` (tự nâng cấp file H2 cũ). Production: `backend/sql/2026-12-23-push-preflight.sql` rồi `backend/sql/2026-12-23-push-mysql.sql` (đã chạy), sau đó `backend/sql/2026-12-24-push-inbox-preflight.sql` rồi `backend/sql/2026-12-24-push-inbox-mysql.sql` (chưa chạy).

## Luật

### Ai nhận thông báo của một trận

1. Chuông `enabled=true`: nhận. Chuông `enabled=false`: không nhận, kể cả khi theo dõi CLB.
2. Không có dòng chuông: nhận nếu theo dõi ít nhất một trong hai CLB.
3. Theo dõi cả hai CLB vẫn chỉ nhận một thông báo (mỗi thiết bị nhiều nhất một dòng trong `push_deliveries`).
4. Hủy bàn đi theo tùy chọn "Bàn thắng". Thẻ đỏ có tùy chọn riêng "Thẻ đỏ" (`red_cards_enabled`, mặc định bật).
5. 02:00–07:00 giờ Việt Nam (đổi được bằng `PREMIERHUB_PUSH_NIGHT_START/END`): chỉ gửi cho thiết bị bật tùy chọn ban đêm. Thiết bị khác bị bỏ qua hẳn, không giữ lại tới sáng. Mốc đầu tính là đêm, mốc cuối không tính (01:59 và 07:00 là ban ngày).
6. Thiết bị phải đang có đăng ký (`status = 'ACTIVE'`) và bật đúng loại thông báo.

Danh sách người nhận được tạo bằng **một** câu `INSERT ... SELECT` (`PushRepository.insertMatchDeliveries`), không lặp từng thiết bị.

### Phát hiện sự kiện

- Chỉ mùa 2026 (`league_id = 39`, `season_year = 2026`), các trận có `match_date` từ hôm qua đến ngày mai (UTC).
- Không gọi thêm FPL hay football-data. Nguồn là bảng `fixtures` + `football_data_fixtures` (do các job đồng bộ hiện có cập nhật) và bộ nhớ của `LiveScoreService.currentMatches()` (tỉ số FPL trực tiếp). Tỉ số bàn thắng **chỉ** lấy từ `LiveScoreService`. Tỉ số trong `fixtures` chỉ dùng làm dự phòng cho tiêu đề hết trận. Trộn hai nguồn khi trận đang đá có thể sinh "hủy bàn" giả do một nguồn chậm hơn.
- Trạng thái đã xử lý của mỗi trận nằm ở `push_match_states`. Mỗi tick đọc trạng thái **mọi** trận bằng một câu `SELECT ... WHERE fixture_id IN (...)` (không khóa) và tính trước. Trận không có gì đổi thì **không** mở transaction, không khóa. Trận có thay đổi mới mở transaction, khóa dòng bằng `SELECT ... FOR UPDATE`, **tính lại từ dòng vừa khóa**, rồi ghi `UPDATE ... WHERE seq = ?` trong **cùng** transaction tạo sự kiện. Khi khởi động lại, hoặc hai instance cùng chạy lúc deploy, sự kiện không bị tạo trùng. Lần thấy đầu tiên do khóa chính `fixture_id` chặn.
- Lần đầu thấy một trận đang đá hoặc đã xong: chỉ ghi mốc, không báo các bàn trước đó.
- Tỉ số tăng: báo ngay. Nhiều bàn trong một lần đọc: một thông báo với tỉ số mới.
- Tỉ số giảm: chỉ báo hủy bàn khi **hai lần lấy FPL khác nhau** cùng ra tỉ số thấp hơn đó. `LiveScoreService` lấy mỗi 30 giây còn detector chạy mỗi 15 giây, nên hai tick liên tiếp có thể đọc cùng một lần lấy. Vì vậy lần thấy thấp đầu tiên được giữ ở `pending_home/pending_away` cùng `pending_fetched_at` = thời điểm lấy FPL của nó (`LiveScoreService.currentMatchesWithFetchTime()`: tăng ở mỗi lần lấy thành công, kể cả khi nội dung không đổi; không tăng khi lấy lỗi). Tỉ số và thời điểm lấy được lưu chung trong một object bất biến của `LiveScoreService` và đọc ra thành một cặp, nên một lần lấy chen vào giữa lúc đọc không thể ghép tỉ số mới với thời điểm cũ. Chỉ xác nhận khi lần lấy sau có thời điểm **mới hơn hẳn**, so ở độ chính xác micro giây: đồng hồ Linux có nano giây còn `DATETIME(6)` chỉ giữ micro giây (làm tròn phần còn lại), nên thời điểm được cắt về micro giây trước khi lưu và so sánh; nếu không, đọc lại cùng một lần lấy có thể trông "mới hơn" bản đã lưu. Giá trị nằm trong DB nên đúng cả khi khởi động lại hay chạy 2 instance. Lần đọc trở lại tỉ số cũ thì xóa nó. Không dùng `LiveMatchState.updatedAt` vì nó chỉ đổi khi nội dung đổi.
- Tỉ số thiếu hoặc `NULL` bị bỏ qua: không xác nhận, cũng không xóa giá trị đang chờ. `NULL` không bao giờ được hiểu là 0.
- Chuỗi 1–0, về 0–0, rồi 1–0 lại vẫn báo bàn sau, vì khóa chống trùng dùng số thứ tự: `GOAL:<fixture>:<seq>`.
- Sắp đá: một lần trong 30 phút trước giờ bóng lăn (khóa `KICKOFF:<fixture>:<epoch giờ đá>`). Đổi giờ thì báo theo giờ mới. Trận `POSTPONED`, `CANCELLED` hoặc `SUSPENDED` không nhận gì.
- Hết trận (`FT` từ live hoặc `FINISHED`/`AWARDED` trong `fixtures`): chờ tab Chấm điểm của trận chuyển `OPEN`. Backend chỉ đọc qua `FanRatingService.state()`. Khi đó gửi "Bạn chấm mấy điểm?" kèm `&tab=fan` trong URL. Quá 15 phút (`PREMIERHUB_PUSH_FULL_TIME_WAIT`) mà tab chưa mở thì gửi "Xem lại trận đấu". Quá 3 giờ thì bỏ hẳn.
- Tỉ số trong "Hết trận" lấy **tại lúc tạo thông báo**: tỉ số live mới nhất; không có live thì tỉ số `fixtures` khi trận `FINISHED`/`AWARDED`; không có nữa mới dùng tỉ số đã lưu. Vì vậy tỉ số giảm ngay trong lần lấy có FT (2–1 → FT 1–1) hay được sửa trong lúc chờ tab Chấm điểm vẫn ra đúng. Từ lần đọc báo hết trận, không tạo thêm `GOAL`/`GOAL_CANCELLED`/`RED_CARD`.

#### Tên người ghi bàn

- Lấy từ `goals` của `LiveMatchState` (đã có trong lần lấy FPL hiện tại; không gọi thêm FPL). Mỗi bàn có danh tính `cầu thủ|đội|phản lưới|lần thứ mấy`; các bàn đã xử lý lưu theo trận ở `push_match_states.goals_seen`. So khớp **không** dựa vào thứ tự danh sách.
- Tên chỉ được dùng khi số bàn có tên của **mỗi đội** khớp tỉ số. Không khớp (FPL thường có tỉ số trước, tên sau) thì chờ **một lần lấy FPL mới hơn**, tối đa 60 giây. Việc chờ lưu trong DB (`goal_wait_home/away`, `goal_wait_since`, `goal_wait_fetched_at`) nên đúng cả khi khởi động lại hay hai instance.
- Trong lúc chờ: tỉ số về lại như cũ thì không báo gì; có thêm bàn thì gộp vào **một** thông báo; trận hết thì bỏ bàn đó (chỉ hiện trong "Hết trận"). Hết 60 giây hoặc lần lấy mới vẫn thiếu tên thì gửi `Bàn thắng cho <đội>!`.
- Sau khi đã gửi, nếu FPL đổi người ghi bàn (hoặc bàn chưa có tên nay có tên), tiêu đề **trong hộp thông báo** được sửa (`push_events.title`, `scorers`, log `PUSH_RENAME`), **không** gửi lại. Chỉ sửa cho tới khi "Hết trận" được tạo. Sau một lần hủy bàn, tiêu đề các bàn trước đó giữ nguyên.

#### Thẻ đỏ

- Từ `redCards` của `LiveMatchState`. Lần đầu thấy trận chỉ ghi mốc (không báo thẻ đã có). Mỗi cầu thủ một lần mỗi trận (`push_match_states.red_cards_seen`); thẻ biến mất rồi hiện lại không báo lại.
- Không báo sau hết trận (kể cả thẻ nằm trong lần lấy có FT). Hạn gửi 10 phút.
- Bàn thắng và thẻ đỏ trong cùng một lần đọc tạo hai sự kiện; bàn thắng được tính là **mới hơn** (tạo sau 1 micro giây), nên nếu cả hai chưa gửi thì luật "tin cũ không đè tin mới" bỏ thẻ đỏ (`EXPIRED`) và máy chỉ hiện bàn thắng. Cả hai vẫn có trong hộp thông báo.

### Gửi

- Detector và job gửi chạy trên **luồng riêng** (`PushScheduling`): `push-detector-1` (phát hiện, và dọn dẹp hằng ngày) và `push-sender-1` (gửi). Dịch vụ push treo không chặn detector, và hai job push không chặn các job `@Scheduled` cũ (tỉ số trực tiếp, heartbeat SSE...). Các job cũ giữ nguyên scheduler mặc định của Spring Boot (`scheduling-1`) và vẫn chạy tuần tự; không đổi `spring.task.scheduling.pool.size`. Hai scheduler push cố ý **không** là bean: một bean `TaskScheduler` sẽ khiến Spring Boot bỏ scheduler mặc định và dồn job cũ sang. Cờ tắt thì không tạo luồng push.
- Từ 29/12/2026 hai job push đi qua cổng cho DB ngủ (xem [db-idle-2026.md](db-idle-2026.md)): detector chỉ đọc DB trong khung giờ trận (40 phút trước giờ bóng lăn đến 3 giờ 30 sau, vẫn đủ cho "Sắp đá" và "Hết trận"); job gửi vẫn tick 2 giây nhưng chỉ `claim` khi có tín hiệu sau commit (sự kiện mới, thông báo thử), đến hạn gửi lại, lúc khởi động, mỗi 60 giây trong khung giờ trận và một lần mỗi khung giờ phút 00–02. Đọc DB lỗi thì giữ việc và thử lại sau 10 giây, tăng dần.
- Job gửi nhận việc theo lô có lease (`claim`): các câu lệnh tự commit, và `UPDATE` có điều kiện quyết định dòng nào thuộc về ai. Không dùng `SKIP LOCKED` hay SERIALIZABLE. Lease được lưu ở `next_attempt_at`, nên một instance chết giữa chừng sẽ được instance khác nhận lại khi hết lease.
- Gửi mạng nằm **ngoài** transaction và không giữ kết nối DB (pool production = 4). Sau đó mọi kết quả được ghi trong một transaction ngắn (`batchUpdate`).
- Số luồng gửi bị giới hạn (`PREMIERHUB_PUSH_SEND_CONCURRENCY`, mặc định 16). Timeout kết nối 5 giây, timeout yêu cầu 10 giây. **Không** theo redirect.
- Kết quả theo mã trả về:

  | Mã | Xử lý |
  | --- | --- |
  | 2xx | `SENT` |
  | Lỗi mạng, timeout, 5xx | thử lại lùi dần 10 s, 20 s, 40 s, 80 s; tối đa 5 lần rồi `FAILED` |
  | 429 | theo `Retry-After` (giây hoặc ngày HTTP; mặc định 60 s, tối đa 1 giờ) |
  | 404, 410 | `GONE`, xóa đăng ký của thiết bị (giữ thiết bị và danh sách theo dõi) |
  | 401, 403 | `FAILED`, log cảnh báo `PUSH_VAPID_REJECTED` (lỗi cấu hình VAPID), **không** xóa thiết bị |
  | 3xx, 400, 413… | `FAILED` |

- Hạn gửi: bàn thắng và hủy bàn 10 phút; sắp đá tới giờ bóng lăn; hết trận 3 giờ (tính từ lúc thấy hết trận). Quá hạn thì `EXPIRED`, không gửi muộn. Một lần thử lại rơi sau hạn cũng thành `EXPIRED`. Header `TTL` bằng số giây còn lại tới hạn.
- Mỗi trận chiếm một ô thông báo trên thiết bị: cùng `tag` (`match-<fixture>`) và cùng header `Topic` (`match<fixture>`). `Urgency: high` cho bàn thắng và hủy bàn, `normal` cho loại khác.
- **Tin cũ không đè tin mới**: trước khi gửi một lô, một câu truy vấn tìm các phiếu mà cùng thiết bị, cùng trận đã có phiếu của sự kiện mới hơn (bất kể trạng thái). Các phiếu đó thành `EXPIRED`, không gửi, kể cả khi hai phiếu nằm cùng một lô. Ví dụ 1–0 bị 500, 2–0 đã gửi xong: tới giờ thử lại, 1–0 bị bỏ. Không áp dụng cho `TEST`. "Mới hơn" so theo `created_at` rồi `id`, vì `AUTO_INCREMENT` trên TiDB không chắc tăng dần giữa các máy chủ. Thiết bị không nhận sự kiện mới (ví dụ tắt "Hết trận") vẫn nhận phiếu cũ.
- Payload JSON (mã hóa `aes128gcm`): `type, title, body, url, tag`. `url` là trang trận (`/#matches/<id>?season=2026`). Thông báo hết trận khi tab đã mở thêm `&tab=fan`.
- Tên CLB ngắn quen thuộc: `PushClubNames` (Man Utd, Man City, Nottingham Forest, Tottenham, Wolves…).
- Dọn dẹp hằng ngày lúc 04:02 giờ Việt Nam (phút 02, trong khung giờ cho DB thức; trước 29/12/2026 là 04:40): xóa sự kiện, lượt gửi và trạng thái trận cũ hơn 30 ngày. Thiết bị, theo dõi và chuông được giữ.
- **Có thể gửi trùng**: nếu server chết sau khi dịch vụ push đã nhận nhưng trước khi ghi kết quả, lượt đó được gửi lại sau khi hết lease. Do cùng `tag`, trình duyệt thay thông báo cũ bằng bản mới, không hiện hai cái.

### Bảo mật

- Chống SSRF (`PushEndpointPolicy`): chỉ `https`, cổng mặc định (bỏ trống hoặc 443), không có user info hay fragment. Host phải nằm trong danh sách: `fcm.googleapis.com` (Chrome/Android), `updates.push.services.mozilla.com` (Firefox), `web.push.apple.com` và `*.push.apple.com` (Safari), `*.notify.windows.com` (Edge). Mọi thứ khác bị từ chối: IP, localhost, cổng lạ, domain giả dạng. Endpoint được kiểm lại ngay trước khi gửi.
- Cookie thiết bị riêng `prismaxi_push_device`: 256 bit ngẫu nhiên, `HttpOnly`, `Secure` ở prod (theo `server.servlet.session.cookie.secure`), `SameSite=Lax`, 365 ngày. DB chỉ lưu HMAC-SHA-256 của cookie. Cookie này không liên kết với cookie chấm điểm, `visitorId` hay phiên đăng nhập.
- Cookie chỉ được cấp bởi `GET /me`. Lệnh ghi thiếu cookie trả 409 `DEVICE_COOKIE_REQUIRED`.
- Trình duyệt mất cookie rồi đăng ký lại cùng endpoint: gắn lại vào thiết bị cũ khi **cả** endpoint **và** khóa `auth` khớp. Theo dõi và chuông của cookie mới được gộp vào, không sinh thiết bị thứ hai. Cùng endpoint nhưng khác `auth` trả 409 `ENDPOINT_IN_USE`.
- Không log endpoint, khóa hay cookie. Log chỉ có id lượt gửi, loại sự kiện, trận, tỉ số.
- Lệnh ghi cần CSRF (`X-CSRF-TOKEN` từ `/api/auth/csrf`), đi qua proxy gate (`AuthProxyFilter`, cho `PUT`/`DELETE`/`POST /api/push/**`), và giới hạn 60 lần / 10 phút / IP. CORS cho phép `GET, PUT, DELETE, POST`.
- Mỗi thiết bị theo dõi tối đa 20 CLB và bật chuông tối đa 50 trận chưa đá xong. Trận `FINISHED/AWARDED/CANCELLED` không tính vào giới hạn.
- `POST /test`: tối đa 3 lần / giờ / thiết bị.

## Luồng

```mermaid
flowchart LR
    A["LiveScoreService (FPL, đã có)<br/>fixtures + football_data_fixtures (đã có)"] -->|"PushMatchSource, mỗi 15 s<br/>luồng push-detector-1"| B[PushEventDetector]
    B -->|"1 SELECT mọi trận (không khóa);<br/>chỉ trận có đổi: SELECT … FOR UPDATE<br/>UPDATE push_match_states … WHERE seq = ?"| C[(push_match_states)]
    B -->|cùng transaction| D[(push_events<br/>UNIQUE dedupe_key)]
    D -->|"INSERT … SELECT (bell / follow / tùy chọn / ban đêm)"| E[(push_deliveries<br/>UNIQUE event_id, device_id)]
    E -->|"PushSender mỗi 2 s, luồng push-sender-1:<br/>claim + lease, bỏ phiếu cũ đã có tin mới hơn<br/>(tự commit, không giữ kết nối)"| F[Mã hóa RFC 8291 + VAPID RFC 8292]
    F -->|"HTTPS POST, không redirect,<br/>tối đa 16 luồng, timeout 10 s"| G[FCM / Mozilla / Apple / WNS]
    G -->|mã trả về| H["record(): 1 transaction ngắn<br/>SENT / PENDING / GONE / FAILED / EXPIRED"]
    H --> E
```

## Bảng

| Bảng | Khóa | Nội dung |
| --- | --- | --- |
| `push_devices` | `id`; UNIQUE `cookie_hash`, UNIQUE `endpoint_hash` | HMAC cookie, endpoint, SHA-256 endpoint, `p256dh`, `auth_secret`; 5 tùy chọn (`kickoff`, `goals`, `red_cards_enabled`, `full_time` mặc định bật; `night` mặc định tắt); `status` (`ACTIVE`, `NO_SUBSCRIPTION`, `GONE`); mốc đã đọc hộp thông báo (`inbox_seen_at`, `inbox_seen_event_id`); `created_at`, `last_used_at` |
| `push_club_follows` | `(device_id, club_id)` | theo dõi CLB |
| `push_match_bells` | `(device_id, fixture_id)` | chuông trận, `enabled` |
| `push_match_states` | `fixture_id` | trạng thái `PRE/LIVE/FT`, tỉ số, tỉ số đang chờ xác nhận giảm và thời điểm lấy FPL của nó (`pending_fetched_at`), `seq`, giờ đá đã báo, giờ thấy hết trận, đã báo hết trận chưa; các bàn đã xử lý (`goals_seen`), bàn đang chờ tên (`goal_wait_home/away`, `goal_wait_since`, `goal_wait_fetched_at`), thẻ đỏ đã báo (`red_cards_seen`) |
| `push_events` | `id`; UNIQUE `dedupe_key` | loại (thêm `RED_CARD`), trận, tỉ số, phút (`match_minute`), tiêu đề, nội dung, người ghi bàn (`scorers`), url, tag, urgency, lúc lấy dữ liệu, hạn gửi, số người nhận, tạo lúc chạy thử hay không (`dry_run`) |
| `push_deliveries` | `id`; UNIQUE `(event_id, device_id)` | trạng thái, số lần thử, lần thử tới, chủ lease, hạn lease, mã HTTP cuối |

Mọi thời điểm lưu theo UTC. Migration 23/12 chỉ thêm bảng, chạy lại được, có khóa ngoại tới `fixtures` và `clubs`, và có `CHECK`. Trên TiDB cần `tidb_enable_check_constraint = ON` (preflight có kiểm tra).

Migration 24/12 (`2026-12-24-push-inbox-mysql.sql`) chỉ thêm 11 cột bằng `ADD COLUMN IF NOT EXISTS` (chạy lại được, giữ dữ liệu) rồi thay CHECK loại sự kiện để nhận `RED_CARD`. TiDB không có `DROP CONSTRAINT IF EXISTS` (lỗi 1064) và không cho xóa rồi thêm CHECK trong cùng một `ALTER` (lỗi 8200), nên đó là hai câu riêng. Giữa hai câu có một khoảnh khắc không có CHECK (code chỉ ghi các loại hợp lệ). Nếu lần chạy dừng giữa hai câu, chạy lại **chỉ câu `ADD CONSTRAINT`** (chạy cả file sẽ lỗi ở câu `DROP` vì CHECK không còn). Code đang chạy (7406b45 trở về trước) vẫn chạy bình thường sau migration: đã thử trên database tạm của TiDB.

`dry_run`: sự kiện tạo khi `PREMIERHUB_PUSH_DRY_RUN=true` là `TRUE`. Sự kiện do code cũ tạo có `NULL`; production trước đây chỉ chạy dry-run, nên hộp thông báo chỉ hiện `dry_run = FALSE`, không hiện `TRUE` hay `NULL`.

## API (`/api/push`)

| Lệnh | Mô tả |
| --- | --- |
| `GET /config` | `{enabled, visible, vapidPublicKey}`. `visible = enabled && !dryRun`: giao diện chỉ hiện chuông khi `visible === true` (thiếu trường cũng là ẩn). Khi cờ tắt: `{enabled:false, visible:false}` |
| `GET /me` | `{enabled, registered, clubs:[id], matches:[{fixtureId, enabled, home:{id,name}, away:{id,name}}], preferences:{kickoff, goals, redCards, fullTime, night}, unread}`. `matches` chỉ gồm trận chưa xong. Cấp cookie nếu chưa có; không ghi DB |
| `GET /inbox` | `{unread, matches:[{fixtureId, home, away, items:[{id, type, title, body, url, createdAt, read}]}]}`: thông báo của riêng thiết bị này trong 30 ngày, tối đa 100, nhóm theo trận, mới nhất trước. Có cả lượt `EXPIRED`/`FAILED`; không có `TEST`, lượt `DRY_RUN` hay sự kiện tạo lúc chạy thử. Không có cookie (hoặc cờ tắt): hộp rỗng, không lỗi |
| `POST /inbox/seen` | `{"eventId": 123}` → 204: đánh dấu đã đọc tới thông báo đó (theo `created_at` rồi `id`). Mốc chỉ tiến, không lùi; id của thiết bị khác không làm đổi mốc. Không có cookie: 204, không làm gì |
| `PUT /subscription` | body là `PushSubscription.toJSON()`: `{endpoint, keys:{p256dh, auth}}` → 204 |
| `DELETE /subscription` | xóa đăng ký, giữ theo dõi → 204 |
| `PUT /follows/{clubId}`, `DELETE /follows/{clubId}` | theo dõi / bỏ theo dõi CLB mùa 2026 → 204 |
| `PUT /matches/{fixtureId}` | body `{"enabled": true}` hoặc `false` → 204 |
| `DELETE /matches/{fixtureId}` | bỏ chuông, quay về mặc định theo CLB → 204 |
| `PUT /preferences` | `{kickoff, goals, redCards, fullTime, night}` → 204. Bắt buộc 4 trường cũ; thiếu `redCards` (giao diện cũ) thì giữ giá trị đang có |
| `POST /test` | gửi một thông báo thử cho riêng thiết bị này → 202 |

Mọi lệnh đều idempotent. Mọi phản hồi có `Cache-Control: no-store`. Khi cờ tắt, `/config` và `/me` trả 200 với `enabled=false` (không bao giờ 401/404), còn lệnh ghi trả 409 `PUSH_DISABLED`. Mã lỗi khác: 400 `PUSH_INPUT`, `ENDPOINT_NOT_ALLOWED`, `INVALID_KEYS`; 404 `CLUB_NOT_FOUND`, `FIXTURE_NOT_FOUND`; 409 `DEVICE_COOKIE_REQUIRED`, `ENDPOINT_IN_USE`, `FOLLOW_LIMIT`, `MATCH_LIMIT`, `SUBSCRIPTION_REQUIRED`; 429 `PUSH_RATE_LIMITED` kèm `Retry-After`.

## Biến môi trường

| Biến | Mặc định | Ghi chú |
| --- | --- | --- |
| `PREMIERHUB_PUSH_ENABLED` | `false` | bật API ghi và ba job (phát hiện, gửi, dọn) |
| `PREMIERHUB_PUSH_DRY_RUN` | `true` | phát hiện, ghi DB, log `PUSH_EVENT`, **không gửi** (lượt gửi thành `DRY_RUN`) |
| `PREMIERHUB_PUSH_VAPID_PUBLIC_KEY` | — | bí mật cấu hình; bắt buộc khi bật |
| `PREMIERHUB_PUSH_VAPID_PRIVATE_KEY` | — | **bí mật**; bắt buộc khi bật |
| `PREMIERHUB_PUSH_VAPID_SUBJECT` | — | `mailto:` hoặc URL `https:` liên hệ; bắt buộc khi bật |
| `PREMIERHUB_PUSH_DEVICE_SECRET` | — | **bí mật**, 64 ký tự hex, khóa HMAC cookie thiết bị; bắt buộc khi bật |
| `PREMIERHUB_PUSH_NIGHT_START` / `_END` | `02:00` / `07:00` | giờ Việt Nam |
| `PREMIERHUB_PUSH_FULL_TIME_WAIT` | `15m` | chờ tab Chấm điểm |
| `PREMIERHUB_PUSH_DETECT_INTERVAL_MS` | `15000` | |
| `PREMIERHUB_PUSH_SEND_INTERVAL_MS` | `2000` | |
| `PREMIERHUB_PUSH_SEND_CONCURRENCY` | `16` | 1–128 |
| `PREMIERHUB_PUSH_CLAIM_BATCH` | `200` | 1–2000 |
| `PREMIERHUB_PUSH_REQUEST_TIMEOUT` | `10s` | |
| `PREMIERHUB_PUSH_IP_ATTEMPTS` / `_IP_WINDOW` | `60` / `10m` | giới hạn ghi theo IP |

Bật cờ mà thiếu hoặc sai một khóa (sai định dạng, hai khóa VAPID không cùng cặp, subject sai) thì ứng dụng dừng ngay lúc khởi động và báo rõ tên biến.

### Tạo khóa

Các khóa đặt trong file bí mật ngoài repo (ví dụ `D:\File Jva\PrismaXI-secrets\secrets\`) và biến môi trường của Render. Không commit, không dán vào log hay báo cáo.

```powershell
# Từ backend/: cặp khóa VAPID P-256 (base64url), dùng JDK, không cần thư viện ngoài
.\mvnw.cmd -q compile
java -cp target/classes com.premierhub.push.VapidKeyGenerator

# Khóa HMAC cookie thiết bị: 32 byte = 64 ký tự hex
$bytes = New-Object byte[] 32; [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($bytes); -join ($bytes | ForEach-Object { $_.ToString('x2') })
```

Đổi cặp khóa VAPID làm mọi đăng ký cũ hết hiệu lực: trình duyệt phải đăng ký lại. Đổi `DEVICE_SECRET` làm mọi cookie thiết bị cũ mất liên kết. Đăng ký lại cùng endpoint và `auth` sẽ gắn lại vào thiết bị cũ.

## Giao diện

Code: `frontend/src/push/` (trạng thái chung, nút, sheet), `frontend/src/api/push.js`, `frontend/src/utils/push.js` (luật thuần, có test), `frontend/public/sw.js`, `frontend/public/manifest.webmanifest`, `frontend/public/icons/`. Mẫu thiết kế cuối là `thong-bao-mockup.html` (thanh vàng và khung điện thoại trong mẫu chỉ để xem thử, không đưa lên web).

- **Một chỗ giữ trạng thái:** `PushProvider` bọc toàn bộ App. Sau lần vẽ đầu tiên mới gọi `/config`; chỉ khi `visible === true` mới đăng ký service worker và gọi `/me` **đúng một lần** cho cả trang (trong lúc chạy thử `visible=false`: không chuông, không `/me`, không service worker) (lần đầu `/me` cấp cookie thiết bị, gọi song song sẽ sinh hai cookie; StrictMode cũng chỉ gọi một lần). Cờ tắt hoặc lỗi thì ẩn mọi chuông, web chạy như cũ. Thẻ trận và trang không tự gọi API push.
- **Chuông chỉ sáng khi máy thật sự nhận được:** quyền `granted`, trình duyệt còn đăng ký với đúng khóa VAPID hiện hành, `registered=true`, và trận/CLB đang bật. Thu hồi quyền thì chuông tắt; bấm lại sẽ xin quyền, đăng ký lại và giữ nguyên danh sách.
- **Tự sửa khi tải trang (không bao giờ tự hỏi quyền):** quyền đã `granted`, server còn theo dõi/chuông mà `registered=false` hoặc trình duyệt mất đăng ký thì đăng ký lại âm thầm. Khóa VAPID khác khóa cũ thì hủy đăng ký cũ rồi đăng ký mới.
- **Lần bấm đầu:** `Notification.requestPermission()` được gọi ngay trong lần bấm, trước mọi lệnh mạng (service worker đăng ký sẵn sau `/config`). Thứ tự: quyền → `subscribe` → `PUT /subscription` → theo dõi/chuông. Giao diện đổi trước (optimistic), khóa nút khi đang gửi; lỗi server thì trả lại trạng thái cũ và hiện một dòng lỗi ngắn. Đăng ký với dịch vụ push quá 30 giây thì bỏ, coi như lỗi (đã gặp Chrome profile mới bị treo).
- **Sheet hướng dẫn**, chọn theo thứ tự: trình duyệt trong app (TikTok, Messenger, Facebook, Instagram, Zalo; xét trước iPhone) → iPhone/iPad chưa mở từ màn hình chính (4 bước) → mở từ màn hình chính nhưng không hỗ trợ ("Cần iOS 16.4 trở lên") → quyền bị chặn → trình duyệt khác không hỗ trợ. Đóng hộp xin quyền (vẫn `default`) thì không làm gì.
- **Nút:** trang CLB (mùa 2026/27, cạnh hạng/điểm) "Theo dõi"/"Đang theo dõi", bỏ theo dõi phải xác nhận. Chuông trận ở góc phải thẻ trận (Lịch đấu) và đầu trang trận, chỉ cho trận sắp đá/đang đá mùa 2026/27, bấm là đổi, không hỏi. Mặc định của một trận là "máy có theo dõi một trong hai đội"; mong muốn bằng mặc định thì `DELETE /matches/{id}`, khác thì `PUT` với `enabled`. Thẻ trận vẫn là `<button>`, chuông là phần tử anh em, không lồng. Chuông ở thanh trên mở [hộp thông báo](#hộp-thông-báo).
- **Chuyển động** như mẫu: bật = lắc + nảy + vòng sóng khoảng 1 giây; tắt = lắc ngắn. Chỉ khi người dùng bấm, không khi tải hay đồng bộ; tắt hẳn khi `prefers-reduced-motion`.
- **Trợ năng:** `aria-pressed`, nhãn có tên CLB/trận, vùng bấm 44 px (thanh trên ở màn hẹp: nút trông 38 px nhưng vùng bấm vẫn 44 px), dùng được bằng bàn phím, đóng sheet thì focus về nút đã mở.
- **Mở từ thông báo:** service worker tìm tab prismaXI đang mở, focus và gửi link cho trang (`postMessage`); không có tab thì mở tab mới. Chỉ link cùng origin; link lạ hoặc payload hỏng mở trang chủ. `parseMatchRoute` nhận `tab=fan` (giá trị khác bỏ qua); trang trận mở thẳng tab Chấm điểm nếu có dữ liệu, không thì tab mặc định. Chạy cả khi trận đó đang mở ở tab khác; người dùng đổi tab sau đó thì không bị kéo lại.
- **Gửi thử (chỉ ADMIN):** nút "Gửi thông báo thử" ở trang Quản trị gọi `POST /api/push/test` cho máy đang dùng. Máy chưa đăng ký thì nhắc bật chuông trước.
- **Service worker** chỉ xử lý `push`, `notificationclick`, `pushsubscriptionchange`; không có `fetch`, không cache. `push` luôn hiện thông báo, kể cả payload hỏng (tiêu đề "prismaXI", mở trang chủ). `pushsubscriptionchange` thử đăng ký lại và gửi lên server; không được thì để lần tải trang sau sửa.
- **Thêm vào màn hình chính:** `manifest.webmanifest` (`standalone`, `start_url`/`scope` là `/`, màu `#0a171d`), icon PNG 192, 512, 512 maskable, `apple-touch-icon` 180 và badge đơn sắc nền trong, tất cả vẽ từ `prismaxi-logo.svg` (render một lần bằng Chrome headless, không thêm thư viện). `vercel.json` không cần sửa: `/sw.js`, manifest và icon là file thật, được `{ "handle": "filesystem" }` phục vụ trước luật dồn về `index.html` (có test trong `deployment.test.js`).

### Hộp thông báo

Code: `frontend/src/push/PushInbox.jsx`, luật thuần trong `frontend/src/utils/push.js` (`badgeText`, `inboxGroups`, `inboxTime`…). Theo mẫu `thong-bao-mockup.html` (thanh vàng, khung điện thoại và dòng vàng sau khi bấm trong mẫu chỉ để xem thử).

- Thay sheet "Đang nhận thông báo" cũ. Máy tính: khung thả xuống dưới chuông (420 px). Màn ≤ 600 px: toàn màn hình, có nút đóng. Lúc mở toàn màn hình, hiệu ứng làm mờ của thanh trên được tắt, vì `backdrop-filter` khiến khung `position: fixed` bị cắt theo chiều cao thanh trên.
- Mỗi trận một chồng: thông báo mới nhất, bấm "N thông báo trước" để mở các tin cũ, "Thu gọn" để đóng. Nhóm "Hôm nay" / "Trước đó" theo giờ Việt Nam; hôm nay hiện giờ, cũ hơn hiện ngày. Rỗng: "Chưa có thông báo nào".
- Bấm thông báo nào cũng mở link của nó; "Hết trận" có thêm nút "Chấm điểm" khi link là tab Chấm điểm.
- Số trên chuông = số chưa đọc (`9+` khi trên 9, ẩn khi 0). Mở hộp gọi `POST /inbox/seen` **một lần** với tin mới nhất; tin mới vẫn tô xanh cho tới khi đóng hộp.
- Nút bánh răng mở "Cài đặt thông báo": "Đang nhận" (CLB và trận bật riêng chưa xong, có tên hai đội) và "Báo khi" (5 công tắc: Sắp đá, Bàn thắng, Thẻ đỏ, Hết trận, Báo cả lúc 2h – 7h), có nút quay lại. Bỏ theo dõi vẫn phải xác nhận.
- Tin đến khi trang đang mở: service worker hiện thông báo rồi báo các tab cùng origin (`{type:'prismaxi:push'}`); trang tải lại hộp và chuông rung. Quay lại tab cũng tải lại. Không hỏi định kỳ (không polling).
- Máy không nhận được thông báo (iPhone chưa thêm vào màn hình chính, trình duyệt trong app, quyền bị chặn…) bấm chuông thì hiện sheet hướng dẫn, trừ khi hộp đã có thông báo.
- Đóng bằng Esc, bấm ra ngoài hoặc nút đóng; Esc và nút đóng trả focus về chuông.
- Tối/sáng, `prefers-reduced-motion`, vùng bấm 44 px, tên dài xuống dòng không đè chấm xanh.

### Kiểm thử hộp thông báo (24/12/2026, H2 local)

- `npm test`: 330/330 đạt; `npm run build` đạt (chỉ còn cảnh báo kích thước chunk có từ trước).
- Chrome (Playwright, H2 bản sao, khóa VAPID thử, `DRY_RUN=false`), 150/150 kiểm tra đạt: `visible=false` hoặc thiếu `visible` thì không chuông, chỉ gọi `/config`, không service worker; hộp rỗng; 1366/390/360, tối và sáng, tên rất dài ở 360: số chưa đọc, `seen` đúng 1 lần, nhóm Hôm nay/Trước đó, tô xanh, "Chấm điểm", chồng và "Thu gọn", thả xuống / toàn màn hình (đủ chiều cao), không tràn ngang, nút ≥ 44 px, tiêu đề không đè chấm xanh, cài đặt 5 công tắc, Esc trả focus, bấm ra ngoài, tin đến khi đang mở (đếm 1, chuông rung, tin mới ở trên), bấm mở đúng trận, `9+` với 12 tin. Không lỗi console.

### Kiểm thử giao diện (24/12/2026, H2 local)

- `npm test`: 320/320 đạt (thêm test chọn sheet hướng dẫn, tính trạng thái chuông, chọn PUT/DELETE, `tab=fan`, API push, và `sw.js` với payload tốt, payload hỏng, link khác origin, bấm thông báo, `pushsubscriptionchange`). `npm run build` đạt; `dist/` có `sw.js`, manifest và 5 icon.
- Chrome thật (Playwright, H2 bản sao, khóa VAPID tạo riêng để thử, `DRY_RUN=false`): theo dõi/bỏ theo dõi (có xác nhận), tắt một trận khi đang theo dõi CLB (`PUT false`), bật một trận lẻ (`PUT true`), về mặc định gửi `DELETE`, đổi "Báo khi", tải lại vẫn giữ, lỗi server thì trả lại, quyền bị chặn, đóng hộp xin quyền, sheet iPhone và TikTok, cờ tắt hoặc `/config` lỗi thì ẩn mọi chuông và không gọi `/me`, `/me` đúng 1 lần, `prefers-reduced-motion`, bàn phím và trả focus. Bề rộng 1366/390/360, tối và sáng: không tràn ngang, chuông không đè chữ, không lỗi console.
- Gửi thật: đăng ký FCM thật thành công, "Gửi thông báo thử" làm backend gửi tới FCM (`PUSH_SENT ... SENT=1 dryRun=false`). Chrome do công cụ tự động điều khiển không hiển thị thông báo nào (kể cả `showNotification` gọi trực tiếp), nên bước "thông báo hiện và bấm mở đúng trang" chưa được tự kiểm; cần làm tay trên Chrome thường và điện thoại thật.

## Thứ tự phát hành

1. Deploy backend với `PREMIERHUB_PUSH_ENABLED=false` (mặc định). API đọc trả `enabled=false`.
2. Chạy `2026-12-23-push-preflight.sql`, kiểm tra đích (`TiDB`, `defaultdb`, `tidb_enable_check_constraint = 1`), rồi chạy `2026-12-23-push-mysql.sql`. Migration chỉ thêm bảng mới, không bắt buộc backup theo quy tắc ngày 23/11/2026, nhưng vẫn cần quyền riêng.
3. Đặt 4 biến khóa và bật `PREMIERHUB_PUSH_ENABLED=true`, giữ `PREMIERHUB_PUSH_DRY_RUN=true`.
4. Theo dõi trọn một vòng đấu: các dòng `PUSH_EVENT` (loại, trận, tỉ số, phút, `delayMs` từ lúc lấy dữ liệu), số người nhận, không có sự kiện trùng hay hủy bàn giả. Kiểm tra mức dùng RU trên TiDB.
5. Đặt `PREMIERHUB_PUSH_DRY_RUN=false` để gửi thật. Sau khi có giao diện và service worker thì thử `POST /test` trên điện thoại thật trước.

### Phát hành hộp thông báo, tên người ghi bàn, thẻ đỏ (đợt 24/12)

Làm đúng thứ tự, mỗi bước cần quyền riêng của người dùng:

1. **Migration trước.** Nạp kết nối từ file secret TiDB, chạy `2026-12-24-push-inbox-preflight.sql` (chỉ đọc): đích phải là `TiDB` + `defaultdb`, `tidb_enable_check_constraint = 1`, 6 bảng `push_*`, 0/11 cột mới, 0 sự kiện có loại lạ. Rồi chạy `2026-12-24-push-inbox-mysql.sql` và chạy lại preflight: đủ 11 cột, CHECK có `RED_CARD`. Migration chỉ thêm cột và thay CHECK; backend production đang chạy vẫn chạy được sau migration (đã thử). Đây là đổi schema nên theo quy tắc 23/11/2026 phải backup bằng `backend/scripts/backup-tidb.ps1` trước.
2. **Push và deploy code** (backend + frontend) với `PREMIERHUB_PUSH_DRY_RUN=true` giữ nguyên. Lúc này `/config` trả `visible=false`: người dùng **không thấy gì** (không chuông, không `/me`, không service worker), nhưng backend phát hiện và ghi log `PUSH_EVENT` với tên người ghi bàn (`who=`), thẻ đỏ và `PUSH_RENAME`.
3. **So log trọn một vòng đấu**: mỗi bàn đúng một `GOAL`, tên khớp diễn biến thật, phản lưới đúng, không hủy bàn giả, thẻ đỏ đúng người và không lặp, `PUSH_RENAME` hợp lý, độ trễ (`delayMs`) chấp nhận được. Kiểm tra mức dùng RU trên TiDB.
4. **Đặt `PREMIERHUB_PUSH_DRY_RUN=false`.** Từ đây `visible=true`: chuông và hộp thông báo hiện, thông báo được gửi thật. Hộp thông báo không hiện các sự kiện tạo lúc chạy thử. Thử "Gửi thông báo thử" trên điện thoại thật.

Đã thử trên một database tạm riêng của TiDB (v8.5.3-serverless; đã kiểm tên bằng `DATABASE()` rồi xóa sau khi thử; `defaultdb` chỉ được đọc, trước và sau đều 6 bảng `push_*`, chưa có cột mới): migration chạy 2 lần, dữ liệu và cột cũ giữ nguyên, CHECK nhận `RED_CARD` và từ chối loại lạ (lỗi 3819); code 7406b45 chạy được trước và sau migration; code mới với hai instance chạy song song (chờ tên lưu trong DB, phản lưới, thẻ đỏ không lặp, bàn + thẻ đỏ cùng lần đọc, hết 60 giây rồi sửa tên không gửi lại, hộp thông báo, `seen`, `/me`, dry-run không vào hộp). 54/54 đạt. Phép thử phát hiện và giúp sửa hai lỗi: đọc `DATETIME` qua MySQL Connector/J (trả `LocalDateTime`) và sự kiện dry-run của code cũ lọt vào hộp thông báo (nên có cột `dry_run`).

### Lưu ý phát hành giao diện

Trước đợt 24/12, giao diện chuông (7406b45) hiện chuông ngay khi `enabled=true`, kể cả khi đang chạy thử. Từ đợt 24/12, giao diện dựa vào `visible`, nên có thể deploy cùng backend trong lúc `DRY_RUN=true` mà người dùng không thấy gì. **Không** deploy riêng frontend 7406b45 khi production còn dry-run.

### Trạng thái (23/12/2026)

- **Bước 2 đã xong trên TiDB `defaultdb`** (TiDB v8.5.3-serverless, `tidb_enable_check_constraint = 1`): 6 bảng `push_*` đã tạo, 0 dòng, có `pending_fetched_at`, đủ 8 khóa ngoại, 5 CHECK và các index khai báo. Số dòng các bảng nền không đổi (fixtures 390, trong đó 380 của mùa 2026; clubs 40; football_data_fixtures 380; players 1000; accounts 8; manual_fixture_player_stats 6399; fan_rating_ballots 3; fan_rating_scores 41).
- Trước đó đã thử trên một database tạm riêng của TiDB (đã xóa sau khi thử): migration chạy 2 lần; code thật của package push (khóa trận, chèn đầu tiên song song, hai bên nhận cùng một lô, `INSERT ... SELECT` người nhận, `superseded`, hủy bàn cần 2 lần lấy kể cả thời điểm lẻ nano giây, CHECK/khóa ngoại, múi giờ). Kết quả 46/46 đạt, không gửi thông báo nào ra ngoài. Phép thử này đã phát hiện và giúp sửa lỗi làm tròn thời điểm lấy (xem phần Phát hiện sự kiện).
- **Khóa đã tạo** và nằm ngoài repo, trong thư mục secret của dự án (`PrismaXI-secrets\secrets\push-production.env`): 4 biến khóa, `PREMIERHUB_PUSH_ENABLED=true`, `PREMIERHUB_PUSH_DRY_RUN=true`. Đã kiểm bằng cách khởi động app với H2: app chạy được, `/api/push/config` trả `enabled=true`.
- **Chưa làm:** bước 1 (deploy) và bước 3 (đặt biến trên Render). Phải deploy code có bản sửa làm tròn thời điểm lấy và cặp trạng thái/thời điểm (`LiveScoreService.FetchedMatch`) trước khi bật cờ.

## Kết quả kiểm thử (H2, 23/12/2026)

Mô phỏng một trận đầy đủ (`PushSimulationTest`), đọc mỗi 30 giây từ 35 phút trước giờ đá tới phút 115, có hủy bàn ở phút 26 và một lần đọc `NULL`. Dùng 1.000 thiết bị giả, pool H2 = 4, server push giả cục bộ. Kết quả: 5 sự kiện, 5.000 lượt gửi, 5.000 yêu cầu push, mỗi thiết bị đúng 5 lần, không trùng. Bàn thắng đầu tiên từ lúc phát hiện tới khi gửi xong cho 1.000 thiết bị mất khoảng 0,4 giây. Đỉnh kết nối DB khi gửi là 1. Số đo trên máy local, không phải production.

## Giới hạn đã biết

- Chưa thử trên điện thoại thật (Android Chrome, iPhone thêm vào màn hình chính) và chưa thấy thông báo hiện thật trên máy (xem Kiểm thử giao diện).
- Tốc độ báo bàn phụ thuộc chu kỳ của `LiveScoreService` (30 giây) cộng chu kỳ phát hiện (15 giây). FPL đôi khi trễ hơn truyền hình. Hủy bàn cần thêm một lần lấy FPL (khoảng 30 giây nữa). Bàn chưa có tên chờ thêm một lần lấy (tối đa 60 giây).
- Sau một lần hủy bàn, tiêu đề các bàn trước đó trong hộp thông báo không được sửa tên nữa.
- Khi tên đến cùng lần lấy với một bàn mới mà FPL đổi tên một bàn cũ, không phân biệt chắc chắn bàn nào là bàn mới; thông báo vẫn đúng tỉ số, tên có thể chưa đúng cho tới lần sửa tiêu đề sau.
- Trong lúc deploy, nếu instance cũ (code trước 24/12) và mới chạy cùng lúc, instance cũ có thể báo bàn ngay không chờ tên (tiêu đề kiểu cũ). Chỉ xảy ra trong khoảnh khắc chuyển giao.
- Bấm ra ngoài để đóng hộp không đưa focus về chuông (Esc và nút đóng thì có).
- Màn "Cài đặt thông báo" không có nút đóng riêng (đúng mẫu); dùng nút quay lại, Esc hoặc bấm ra ngoài.
- Bàn thắng nằm đúng trong lần lấy có FT không được báo riêng; nó chỉ hiện trong tỉ số "Hết trận".
- Khi `LiveScoreService` chưa có dữ liệu trận (ví dụ ngoài vòng đang theo dõi), sẽ không có thông báo bàn thắng. Lần đầu có tỉ số chỉ được ghi làm mốc.
- Nếu tỉ số đổi từ chưa có thẳng sang khác 0–0 (server tắt lúc bóng lăn), các bàn đó không được báo, vì lần thấy đầu chỉ ghi mốc.
- Hai thay đổi ngược chiều trong một lần đọc (ví dụ 1–0 → 0–1) được xử lý như một lần giảm: phải chờ lần lấy FPL thứ hai, và chỉ gửi "hủy bàn" với tỉ số mới.
- Có thể gửi trùng nếu server chết giữa lúc gửi và lúc ghi (xem phần Gửi). `tag` làm bản trùng thay thế bản đầu.
- Giới hạn theo IP nằm trong bộ nhớ, tính riêng mỗi instance. Giới hạn 3 lần thử / giờ cũng vậy.
- Cổng 443 viết rõ trong endpoint được chấp nhận. Danh sách host push là danh sách cố định: nếu trình duyệt đổi host, endpoint mới sẽ bị từ chối cho tới khi cập nhật `PushEndpointPolicy`.
- Bảng `push_match_bells` không tự dọn chuông của trận cũ. Chúng không tính vào giới hạn 50.
