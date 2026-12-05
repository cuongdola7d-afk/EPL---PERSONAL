# Thu thập GW13 mùa 2026/27 — 10/10 trận FINISHED (04/12/2026)

## 1. Nguồn và trạng thái FPL lúc thu thập

- **Thời điểm thu thập:** 04/12/2026 ~21:34 giờ Việt Nam (14:34 UTC).
- **Lịch, trạng thái, tỉ số:** Aiven MySQL `fixtures` — cả 10/10 trận đã ở trạng thái `FINISHED` từ đồng bộ football-data.org, khớp 1-1 với FPL.
- **FPL API (`bootstrap-static/`, `fixtures/?event=13`, `event/13/live/`):** cả **10/10 trận** đều đã chốt `finished = true`, `finished_provisional = true` (`fpl_status = FINISHED` trong `fpl/fixture-map.csv`).
- **Đội hình & rating SofaScore:** `SofaScore lineups (trình duyệt người dùng, Claude xuất CSV 04/12/2026)` — tệp nguyên gốc lưu tại `backend/data/gw13-2026/gw13-sofascore-ratings.csv` (10 trận, 400 dòng, 303 dòng có rating; dùng thay cho `screenshot-evidence.csv`).

## 2. Danh sách 10 trận GW13

| Fixture ID | FPL ID | Sofa Event ID | Trận đấu | Ngày UTC | Tỉ số | Sơ đồ (Home / Away) | PLAYED (Rated / Unrated) | DNP |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| `1000560662` | `130` | `16363693` | Tottenham Hotspur FC vs Fulham FC | 2026-12-03 | 1–1 | `4-3-3` / `4-2-3-1` | 31 (31 / 0) | 9 |
| `1000560663` | `127` | `16363687` | Liverpool FC vs Sunderland AFC | 2026-12-02 | 2–1 | `4-2-3-1` / `4-2-3-1` | 29 (29 / 0) | 11 |
| `1000560664` | `126` | `16363685` | Hull City AFC vs Nottingham Forest FC | 2026-12-02 | 1–1 | `5-4-1` / `3-4-2-1` | 29 (29 / 0) | 11 |
| `1000560665` | `124` | `16363680` | Chelsea FC vs Crystal Palace FC | 2026-12-02 | 2–1 | `4-2-3-1` / `3-4-2-1` | 30 (30 / 0) | 10 |
| `1000560666` | `121` | `16363676` | Aston Villa FC vs Everton FC | 2026-12-02 | 2–1 | `4-2-3-1` / `4-2-3-1` | 32 (32 / 0) | 8 |
| `1000560667` | `123` | `16363679` | Brentford FC vs Arsenal FC | 2026-12-02 | 1–1 | `4-4-2` / `4-2-3-1` | 31 (30 / 1) | 9 |
| `1000560668` | `125` | `16363682` | Coventry City FC vs Ipswich Town FC | 2026-12-01 | 2–0 | `4-2-3-1` / `4-2-3-1` | 31 (30 / 1) | 9 |
| `1000560669` | `128` | `16363689` | Manchester City FC vs Leeds United FC | 2026-12-02 | 2–0 | `4-2-3-1` / `3-4-2-1` | 31 (31 / 0) | 9 |
| `1000560670` | `129` | `16363691` | Newcastle United FC vs Manchester United FC | 2026-12-02 | 2–1 | `4-2-3-1` / `4-2-3-1` | 32 (30 / 2) | 8 |
| `1000560671` | `122` | `16363678` | AFC Bournemouth vs Brighton & Hove Albion FC | 2026-12-02 | 0–0 | `4-2-3-1` / `4-2-3-1` | 31 (31 / 0) | 9 |

- **Tổng GW13:** `400` dòng (`307` `PLAYED` gồm `303` có rating và `4` `UNRATED` đã xác nhận; `93` `DID_NOT_PLAY`).
- **Ánh xạ SofaScore mới:** `backend/data/sofascore-2026/player-map.csv` (`400` cầu thủ).
- **Đối chiếu SofaScore ↔ FPL:** `0` lệch vai trò đá chính/dự bị, `0` cầu thủ FPL có phút không ghép được, `87` chênh lệch phút theo quy ước (SofaScore tính phút thay người kèm bù giờ cho dự bị vào cuối trận; FPL giới hạn 90' và làm tròn phút thay người). Dữ liệu nhập dùng phút từ FPL theo đúng quy trình.

## 3. Hồ sơ tối thiểu mới tạo (theo quy tắc 23/11/2026)

- **George Pickford** (`player_id = 2000030268`, Everton FC `1000000062`, nhóm vị trí `GOALKEEPER`, membership `[2026-12-02, NULL)`, số áo `#50` dự bị không vào sân trên SofaScore `sofa_player_id=1651828`, FPL `element_id = 676`).
- **Jenson Jones** (`player_id = 2000030269`, Sunderland AFC `1000000071`, nhóm vị trí `DEFENDER`, membership `[2026-12-02, NULL)`, số áo `#48` dự bị không vào sân trên SofaScore `sofa_player_id=1185668`, FPL `element_id = 677`).
- Cả hai đã kiểm tra không trùng hồ sơ cũ trong `players`, chỉ tạo tối thiểu qua `ManualRosterCommand` (`backend/data/gw13-2026/manual-memberships-current-2026-GW13.csv`), không thêm OVR, vị trí Fantasy chi tiết, giá hay ảnh. Đã cập nhật `backend/data/fpl-2026/player-map.csv`.

## 4. Ngoại lệ đã xác nhận

- **4 cầu thủ `PLAYED` không được SofaScore chấm (`confirmed-unrated.csv` — giữ `rating = NULL`, điểm Fantasy = 0):**
  - `1000560668` Coventry City: Sidiki Cherif (`2000002029`, 1').
  - `1000560667` Brentford: Fabio Carvalho (`153066`, 2').
  - `1000560670` Newcastle United: Valentino Livramento (`158694`, 1'), Aladji Bamba (`2000030077`, 1').
- **Lượt chọn Fantasy GW13 ngoài danh sách trận (`confirmed-not-registered.csv`):** `0` dòng (chưa có lượt chốt đội nào cho GW13 tại thời điểm thu thập).

## 5. Checkpoint kiểm tra và nhập dữ liệu

- **Thử nghiệm H2 mới từ backup Aiven (`aiven-before-grid-tables-20261202-011256.sql`, 2 lượt):**
  - Lượt 1: `MANUAL_ROSTER rows=2 playersInserted=2 membershipsInserted=2 intervalsInserted=2 intervalsUpdated=0`; `MANUAL_MATCH_STATS rows=400 inserted=400`; `MANUAL_EXTRA_STATS rows=307 inserted=307`; `MATCH_LINEUPS clubs=20 clubChanges=20 verifiedFormations=160 fixtureChanges=40 players=400 playerChanges=400`; `FANTASY_EVIDENCE fixtures=10 fixture_changes=10 unrated_changes=4 absence_changes=0`; `MANUAL_SEASON_STATS throughGW=13 fixtures=130 matchRows=5200 seasonRows=602 updated=0 missingMinutes=0 missingGoals=0 missingAssists=0`.
  - Lượt 2 (idempotent): toàn bộ `inserted=0` / `changes=0` / `updated=0`.
- **Nhập production (Aiven MySQL, nhập vòng thường — không backup Aiven theo quy tắc 23/11/2026, 2 lượt):**
  - Lượt 1: `MANUAL_ROSTER rows=2 playersInserted=2 membershipsInserted=2 intervalsInserted=2 intervalsUpdated=0`; `MANUAL_MATCH_STATS rows=400 inserted=400`; `MANUAL_EXTRA_STATS rows=307 inserted=307`; `MATCH_LINEUPS clubs=20 clubChanges=20 verifiedFormations=160 fixtureChanges=40 players=400 playerChanges=400`; `FANTASY_EVIDENCE fixtures=10 fixture_changes=10 unrated_changes=4 absence_changes=0`; `MANUAL_SEASON_STATS throughGW=13 fixtures=130 matchRows=5200 seasonRows=602 updated=0 missingMinutes=0 missingGoals=0 missingAssists=0`.
  - Lượt 2 (idempotent): toàn bộ `inserted=0` / `changes=0` / `updated=0`.
- **Đối chiếu API production sau nhập:**
  - `GET /api/matches?season=2026&matchweek=13`: đủ `10/10` trận `FINISHED`, `hasManualStats=true`.
  - `GET /api/fantasy/2026/team-of-week?gameweek=13`: `status=COMPLETE`, `formation=4-3-3`, `totalRating=91.9`, `completedFixtures=10`, `recordedFixtures=10`, `playedCount=307`, `ratedCount=303`, `candidateCount=303`, `excludedNullRatings=4`, `excludedMissingPositions=0`, `missingSlots=[]`, `conflicts=[]`.
  - `GET /api/fantasy/2026/worst-of-week?gameweek=13`: `status=COMPLETE`, `formation=4-3-3`, `totalRating=66.2`, `candidateCount=220`, `excludedNullRatings=4`, `excludedMissingPositions=0`, `missingSlots=[]`, `conflicts=[]`.
- **Trạng thái Fantasy GW13:** `status=AWAITING_RESULTS`, `configured=true`, `scheduleComplete=true`, `deadlineUtc=2026-12-01T19:30:00Z`, `rosterAsOf=2026-11-28`, `0` lượt chốt đội trong `fantasy_submitted_picks`. Đã nhập đủ 10/10 bằng chứng fixture và 4 ngoại lệ `UNRATED` — sẵn sàng để hệ thống/ADMIN công bố (không tự công bố trong lượt này).
