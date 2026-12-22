# Fan chấm điểm — 2026/27

> Trạng thái ngày **23/12/2026**: đã có **backend** và test, đã chạy thử trên H2 dựng từ dump TiDB `pre-ovr-1222`. Migration đã được thử trên TiDB trong một database tạm (đã xóa sau khi thử), rồi **đã chạy trên `defaultdb` ngày 23/12/2026** sau backup `pre-fan-ratings-20261223-021222`: 2 bảng `fan_rating_*` có đủ khóa UNIQUE, khóa ngoại, CHECK, 0 dòng; số đếm các bảng cũ trong preflight không đổi. **Backend đã deploy và đã bật cờ trên production ngày 23/12/2026.** **Frontend** (tab “Chấm điểm” trong trang trận, mùa 2026) đã viết và thử trên H2 với cờ bật, **chưa deploy**. Cờ `PREMIERHUB_FAN_RATING_ENABLED` mặc định tắt trong code.

Hết trận, người xem chấm từng cầu thủ của **một đội** từ 1 đến 10 (bước 0,5) rồi bấm **Chốt**. Đã chốt thì không sửa được. Ai cũng chấm được, không cần đăng nhập. Chỉ sau khi chốt đội đó mới thấy điểm trung bình của cộng đồng cho đội đó.

**Tên hiển thị:** giao diện gọi điểm trung bình của người chấm là **“Cộng đồng”** (nút lớp điểm “Bạn | Cộng đồng | SofaScore”, dòng “Cộng đồng chấm”, tiêu đề “Bạn khác cộng đồng ở đâu?”). Tên trường API (`fan`), biến và bảng (`fan_rating_*`) giữ nguyên.

Mã nguồn: `backend/src/main/java/com/premierhub/fanrating/`.

## Luật

- **Phạm vi:** chỉ mùa 2026 (`league_id=39`, `season_year=2026`).
- **Mở chấm** (`OPEN`) khi trận có `fixtures.status = 'FINISHED'` và đã có số phút cầu thủ.
- **Đóng chấm** (`CLOSED`) từ thời điểm kickoff + 7 ngày (`PREMIERHUB_FAN_RATING_WINDOW`).
  - Kickoff lấy từ `football_data_fixtures.kickoff_utc`.
  - Nếu trận không có giờ kickoff, mốc tính là 00:00 UTC của ngày sau `match_date`, để thời gian chấm không bao giờ ngắn hơn cấu hình.
- **Chưa mở** (`NOT_OPEN`): trận chưa `FINISHED`, hoặc đã xong nhưng chưa có số phút.
- **Cầu thủ được chấm:** đá từ **10 phút** trở lên cho đúng CLB đó.
  - Khi `manual_fixture_player_stats` đã có dòng của trận, dùng số chính thức (`participation_status='PLAYED'` và `minutes`).
  - Chưa có số chính thức thì dùng số tạm `fpl_provisional_player_stats`.
  - Hai nguồn được chọn theo **cả trận**, không trộn từng người.
  - Không cần chờ rating SofaScore.
- **Phiếu hợp lệ:** có từ 1 cầu thủ trở lên. Bị từ chối khi:
  - có cầu thủ ngoài danh sách được chấm (kể cả cầu thủ đội kia);
  - một cầu thủ bị chấm hai lần;
  - điểm ngoài khoảng 1,0–10,0 hoặc không phải bội của 0,5;
  - CLB không đá trận đó.

  Điểm được kiểm trong Java và kiểm lại bằng `CHECK` trong DB.
- **Không có API sửa hay xóa phiếu.**
- **Điểm fan của một cầu thủ** là trung bình của mọi phiếu có chấm người đó, làm tròn 2 chữ số. Trả `null` khi chưa đủ **5 lượt** (`PREMIERHUB_FAN_RATING_MIN_VOTES`). `count` luôn được trả.
- **Không lộ điểm fan trước khi chốt (API 1):** khối `fan` của một CLB chỉ có giá trị khi người gọi đã chốt CLB đó trong trận, hoặc trận đã `CLOSED`. Chốt đội này không làm lộ điểm fan đội kia.
- **Bảng chênh lệch của vòng (API 3) là công khai:** mọi người nhận cùng một danh sách, không phụ thuộc đã chốt hay chưa.
- **Trung bình cả đội** do frontend tự tính, chỉ trên những cầu thủ người đó đã chấm.

### Nhận ra người chấm

- **Đã đăng nhập:** `account_id` lấy từ session. Server bỏ qua mọi ID do client gửi.
- **Khách:**
  - Cookie được cấp khi **xem trận** (API 1), không phải khi chốt: chỉ khi người gọi chưa đăng nhập, chưa có cookie hợp lệ và trận đang `OPEN`. Bước này không ghi DB. Mã là 256 bit ngẫu nhiên, base64url, trong cookie `prismaxi_fan_guest`.
  - Lý do: nếu cấp cookie lúc chốt, hai POST song song (hoặc gửi lại sau khi mất phản hồi) của một khách chưa có cookie sẽ nhận hai mã khác nhau và tạo hai phiếu. Cấp trước khi POST thì mọi POST của trình duyệt đó dùng chung một mã, và khóa UNIQUE giữ đúng một phiếu.
  - POST của khách không có cookie hợp lệ bị từ chối `409 GUEST_COOKIE_REQUIRED`, không tạo phiếu và không tự cấp cookie. Frontend cần gọi lại API 1 rồi chốt lại.
  - Thuộc tính cookie: `HttpOnly`, `SameSite=Lax`, `Path=/`, `Max-Age=31536000`. `Secure` theo `server.servlet.session.cookie.secure`, tức là bật ở prod.
  - DB chỉ lưu `HMAC-SHA-256(PREMIERHUB_FAN_RATING_GUEST_SECRET, mã)` dạng hex.
  - Cookie này độc lập với cookie session và với `visitorId` của thống kê truy cập.
  - Người đã đăng nhập, trận chưa mở hoặc đã đóng, và khi cờ tắt thì không cấp cookie. Xem lại lần hai với cookie hợp lệ thì cookie giữ nguyên.
- **Khách chốt rồi mới đăng nhập:**
  - Ở request fan-ratings đầu tiên có cả session lẫn cookie khách, các phiếu khách chưa gắn của trình duyệt đó được gắn `account_id`. Từ đó không chốt lần hai được, kể cả trên thiết bị khác.
  - Nếu tài khoản đã có phiếu cho cùng trận và CLB thì giữ nguyên cả hai phiếu, không gộp; API hiển thị phiếu của tài khoản.
- **Không lưu gì nhận dạng:** DB không lưu IP. Code không ghi mã khách, bản băm hay cookie vào log; có test kiểm điều này với log ở mức DEBUG.

## Bảng

H2: `backend/src/main/resources/fan-rating-schema.sql`. MySQL/TiDB: `backend/sql/2026-12-23-fan-ratings-mysql.sql`, chạy sau preflight `2026-12-23-fan-ratings-preflight.sql`.

`fan_rating_ballots` — một phiếu là một người, một trận, một CLB:

| Cột | Ý nghĩa |
| --- | --- |
| `id` BIGINT AUTO_INCREMENT | khóa |
| `fixture_id`, `club_id` | FK `fixtures`, `clubs` |
| `account_id` | FK `accounts`; NULL nếu là khách |
| `guest_key` CHAR(64) ascii | HMAC hex; NULL nếu chốt khi đã đăng nhập; vẫn giữ khi phiếu khách được gắn vào tài khoản |
| `locked_at` DATETIME(6) | UTC |

Ràng buộc trên bảng phiếu:
- `UNIQUE (fixture_id, club_id, account_id)` và `UNIQUE (fixture_id, club_id, guest_key)`.
- `CHECK (account_id IS NOT NULL OR guest_key IS NOT NULL)`.
- Chỉ mục `account_id` và `guest_key` phục vụ gắn phiếu khách vào tài khoản. Gom điểm theo trận và CLB dùng tiền tố `(fixture_id, club_id)` của hai khóa UNIQUE.

`fan_rating_scores`:
- Khóa chính `(ballot_id, player_id)`, cột `score DECIMAL(3,1)`.
- `CHECK (score BETWEEN 1.0 AND 10.0 AND score * 2 = FLOOR(score * 2))`.
- FK tới `fan_rating_ballots` và `players`.

**Chống trùng:** TiDB không có SERIALIZABLE, nên không dựa vào "đọc rồi mới ghi". Phiếu và điểm được ghi trong một transaction. Lỗi trùng khóa UNIQUE (`DuplicateKeyException`) được trả thành `409 ALREADY_LOCKED`, kèm phiếu đang có. Bấm đúp hay hai request song song đều chỉ tạo một phiếu.

**Gộp ID cầu thủ sau này:** `fan_rating_scores.player_id` có FK tới `players`, nên script gộp hai hồ sơ trùng phải xử lý cả bảng này, không chỉ `manual_fixture_player_stats` và các bảng thống kê. Chuyển điểm từ ID cũ sang ID giữ lại trước khi xóa ID cũ, nếu không lệnh xóa sẽ bị FK chặn (lỗi 1451). Một phiếu có thể đã chấm **cả hai** ID (khóa chính `(ballot_id, player_id)` sẽ trùng khi chuyển): quyết định trước giữ điểm nào, rồi xóa dòng còn lại. Đây là thao tác sửa hàng loạt, cần backup TiDB trước.

## API

Mọi phản hồi của 3 API đều có `Cache-Control: no-store`. Khách không có session vẫn gọi được cả 3. POST bắt buộc CSRF: lấy token bằng `GET /api/auth/csrf` (tạo session ẩn danh), rồi gửi header `X-CSRF-TOKEN`, giống đăng ký/đăng nhập.

### 1. `GET /api/fan-ratings/matches/{fixtureId}`

```json
{
  "enabled": true,
  "state": "OPEN",
  "closesAt": "2026-12-27T16:30:00Z",
  "clubs": [
    { "clubId": 1000000057, "playerIds": [2000001001, 2000001004, "..."], "myBallot": null, "fan": null },
    {
      "clubId": 1000000066,
      "playerIds": [2000006001, 2000006002, "..."],
      "myBallot": { "lockedAt": "2026-12-22T18:45:34.289654Z", "scores": [{ "playerId": 2000006001, "score": 7.5 }] },
      "fan": { "players": [{ "playerId": 2000006001, "average": 6.5, "count": 7 }, { "playerId": 2000006002, "average": 7.25, "count": 6 }] }
    }
  ]
}
```

- `clubs[0]` là đội nhà. `playerIds` tăng dần.
- `fan.players` gồm các cầu thủ được chấm, cộng thêm người đã có phiếu (số phút chính thức có thể làm một người tụt xuống dưới 10).
- Khách chưa có cookie hợp lệ, trận `OPEN`: kèm `Set-Cookie: prismaxi_fan_guest=...`.
- Khi cờ tắt: `200 {"enabled":false,"state":null,"closesAt":null,"clubs":[]}`, không truy vấn DB, không đặt cookie và **không trả 401 hay 404**.
- Trận không phải mùa 2026: `404 FIXTURE_NOT_FOUND`.

### 2. `POST /api/fan-ratings/matches/{fixtureId}/clubs/{clubId}/ballot`

Body: `{ "scores": [ { "playerId": 2000006001, "score": 7.5 } ] }`

- **Khách phải có cookie `prismaxi_fan_guest`** do API 1 cấp. POST không bao giờ đặt cookie.
- **201:** trả khối CLB như ở API 1; vì đã chốt nên có luôn `fan` (`average` là `null` nếu chưa đủ lượt).
- **409 `ALREADY_LOCKED`:** `{ "code": "ALREADY_LOCKED", "message": "...", "club": { ...khối CLB có myBallot... } }`.
- **Lỗi khác:**

  | Mã HTTP | Mã lỗi |
  | --- | --- |
  | 400 | `INVALID_SCORE`, `PLAYER_NOT_ELIGIBLE`, `DUPLICATE_PLAYER`, `EMPTY_BALLOT`, `CLUB_NOT_IN_FIXTURE`, `FAN_RATING_INPUT` |
  | 404 | `FIXTURE_NOT_FOUND` |
  | 409 | `NOT_OPEN`, `CLOSED`, `FAN_RATING_DISABLED`, `GUEST_COOKIE_REQUIRED` |
  | 403 | thiếu CSRF |
  | 429 | `FAN_RATING_RATE_LIMITED`, kèm `Retry-After` |

- **Giới hạn tần suất:** 30 POST mỗi 10 phút cho mỗi IP, dùng chung cơ chế `AuthRateLimiter` (bộ đếm trong bộ nhớ, mỗi instance một bộ). Ở prod, POST đi qua proxy gate (`AuthProxyFilter`), nên IP là `X-Vercel-Forwarded-For` đã được xác minh.

### 3. `GET /api/fan-ratings/rounds/{gameweek}/gaps`

> **Chưa có giao diện dùng.** Hai khối “Bị chửi oan” / “Được nâng quá” đã được bỏ khỏi tab “Chấm điểm” (23/12/2026); frontend không gọi API này. Backend giữ nguyên API để dùng sau.

- **Chênh lệch:** `fan − SofaScore` của từng cầu thủ trong vòng.
- **Ai được tính:** chỉ người có rating SofaScore chính thức và đủ lượt chấm.
- **`low` ("Bị chửi oan"):** tối đa 3 người có chênh lệch âm nhất.
- **`high` ("Được nâng quá"):** tối đa 3 người có chênh lệch dương nhất.
- **Bằng 0** thì không vào danh sách nào. Hòa nhau thì xếp theo tên.
- **Công khai:** cùng một kết quả cho mọi người gọi (khách, tài khoản, đã chốt hay chưa), cả khi trận còn mở. API này không đọc session hay cookie khách.

```json
{
  "enabled": true, "gameweek": 16, "minVotes": 5,
  "low":  [{ "playerId": 2000001004, "name": "Ben White", "clubId": 1000000057, "club": "Arsenal FC",
             "fixtureId": 1000560699, "fan": 5.92, "sofascore": 8.20, "gap": -2.28, "count": 6 }],
  "high": [{ "playerId": 2000001009, "name": "Eberechi Eze", "clubId": 1000000057, "club": "Arsenal FC",
             "fixtureId": 1000560699, "fan": 7.67, "sofascore": 6.50, "gap": 1.17, "count": 6 }]
}
```

Ví dụ trên lấy từ lần chạy thử với **phiếu giả trên H2**, không phải dữ liệu thật.

Gameweek ngoài 1–38 trả `400 INVALID_GAMEWEEK`. Khi cờ tắt trả `200` với `enabled=false` và hai danh sách rỗng.

## Biến môi trường

| Biến | Mặc định | Ghi chú |
| --- | --- | --- |
| `PREMIERHUB_FAN_RATING_ENABLED` | `false` | Bật tính năng |
| `PREMIERHUB_FAN_RATING_GUEST_SECRET` | trống | **Bắt buộc khi bật**: 32 byte ngẫu nhiên dạng 64 ký tự hex. Thiếu hoặc sai định dạng thì ứng dụng dừng ngay lúc khởi động. Tạo bằng `python -c "import secrets; print(secrets.token_hex(32))"` hoặc `openssl rand -hex 32`. Đổi khóa làm mọi khách cũ thành khách mới. |
| `PREMIERHUB_FAN_RATING_WINDOW` | `7d` | Thời gian mở chấm tính từ kickoff (1 giờ đến 60 ngày) |
| `PREMIERHUB_FAN_RATING_MIN_VOTES` | `5` | Số lượt tối thiểu để trả `average` |
| `PREMIERHUB_FAN_RATING_IP_ATTEMPTS` / `PREMIERHUB_FAN_RATING_IP_WINDOW` | `30` / `10m` | Giới hạn POST theo IP |

## Thứ tự phát hành

1. **Review và commit backend** (người dùng tự commit). Có thể deploy Render khi cờ còn tắt: API 1 trả `enabled=false`, không chạm hai bảng mới.
2. **Backup TiDB** bằng `backend/scripts/backup-tidb.ps1`, vì đây là thao tác đổi schema.
3. **Xác minh đích:** `SELECT VERSION(), DATABASE(), @@tidb_enable_check_constraint` phải trả TiDB, `defaultdb` và `1`. Sau đó chạy `2026-12-23-fan-ratings-preflight.sql`.
4. **Chạy migration** `2026-12-23-fan-ratings-mysql.sql`, rồi kiểm phần đối chiếu ở cuối file: hai bảng có mặt, 0 dòng, số dòng các bảng cũ không đổi.
5. **Đặt biến trên Render:** `PREMIERHUB_FAN_RATING_GUEST_SECRET` trước, rồi `PREMIERHUB_FAN_RATING_ENABLED=true`, rồi redeploy.
6. **Kiểm production:** API 1 với một trận đã xong; chưa chốt thì không có `fan`.
7. **Frontend** (tab “Chấm điểm”: `FanRatingTab.jsx`, `useFanRatingMatch.js`, `api/fanRatings.js`, `utils/fanRating.js`, `utils/fanSquad.js`, `utils/fanShareImage.js`) rồi deploy Vercel. Tab chỉ hiện khi API 1 trả `enabled=true` và trận OPEN hoặc CLOSED, nên deploy frontend trước khi bật cờ vẫn an toàn. Phần proxy Vercel không cần đổi vì `/api/*` đã được gắn proxy secret.

## Kiểm tra

- **Test:** `FanRatingIntegrationTest`, `FanRatingDisabledTest`, `FanRatingRulesTest`, `FanRatingProxyGateTest`, chạy trên H2 in-memory.
- **Chạy thử ngày 23/12/2026** trên H2 dựng từ dump `pre-ovr-1222`, trận `1000560699` (Arsenal 3–2 Man Utd):
  - danh sách được chấm có Arsenal 13 người, Man Utd 15 người;
  - 12 phiếu khách **giả** chỉ nằm trong H2.
- **Thử migration trên TiDB ngày 23/12/2026**, trong database tạm `fan_rating_test` (TiDB v8.5.3, `tidb_enable_check_constraint=1`, `foreign_key_checks=1`). Không ghi vào `defaultdb`.
  - Bảng cha tối thiểu có kiểu `id` giống production (`fixtures`, `clubs`, `players` INT; `accounts` BIGINT), dữ liệu giả.
  - Migration chạy 2 lần đều thành công. Hai bảng là InnoDB, collation `utf8mb4_0900_bin`.
  - Kết quả kiểm:
    - điểm 7.3, 0.5, 10.5 bị chặn (3819), điểm 7.5 được nhận;
    - phiếu trùng của khách và của tài khoản bị chặn (1062);
    - phiếu không có chủ bị chặn (3819);
    - FK chặn trận, CLB, tài khoản, cầu thủ và phiếu không tồn tại (1452), và chặn xóa cầu thủ hay phiếu đang được tham chiếu (1451).
  - Luồng chốt của ứng dụng (`FanRatingService.submit`) với 2 yêu cầu song song, lặp 5 lần cho khách và 5 lần cho tài khoản: mỗi lần đúng 1 phiếu, yêu cầu kia nhận `ALREADY_LOCKED`.
  - Đã xóa `fan_rating_test` sau khi thử, và đã kiểm `defaultdb` không có bảng `fan_rating_*`.
