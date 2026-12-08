# Thu thập GW14 mùa 2026/27 — 10/10 trận FINISHED (08/12/2026)

## 1. Nguồn và trạng thái FPL lúc thu thập

- **Thời điểm thu thập chốt:** 08/12/2026 ~02:18 giờ Việt Nam (07/12/2026 19:18 UTC). *(Trước đó ngày 07/12/2026 ~01:52 VN cả 10/10 trận mới ở trạng thái `finished_provisional = true, finished = false`, đã giữ chờ theo quy tắc 23/11/2026.)*
- **Lịch, trạng thái, tỉ số:** Aiven MySQL `fixtures` — cả `10/10` trận đã ở trạng thái `FINISHED` từ đồng bộ football-data.org, khớp 1-1 với FPL và SofaScore.
- **FPL API (`bootstrap-static/`, `fixtures/?event=14`, `event/14/live/`):** cả **`10/10` trận** đều đã chốt `finished = true`, `finished_provisional = true` (`fpl_status = FINISHED` trong `fpl/fixture-map.csv`).
- **Đội hình & rating SofaScore:** `SofaScore lineups (trình duyệt người dùng, Claude xuất CSV 07/12/2026)` — tệp nguyên gốc lưu tại `backend/data/gw14-2026/gw14-sofascore-ratings.csv` (`10` trận, `400` dòng, `302` dòng có rating; dùng thay cho `screenshot-evidence.csv`).

## 2. Danh sách 10 trận GW14

| Fixture ID | FPL ID | Sofa Event ID | Trận đấu | Ngày UTC | Tỉ số | Sơ đồ (Home / Away) | PLAYED (Rated / Unrated) | DNP |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| `1000560676` | `134` | `16363701` | Chelsea FC vs Liverpool FC | 2026-12-05 | 3–0 | `4-2-3-1` / `4-2-3-1` | 31 (30 / 1) | 9 |
| `1000560679` | `131` | `16363695` | Aston Villa FC vs Crystal Palace FC | 2026-12-05 | 3–3 | `4-2-3-1` / `3-4-2-1` | 32 (32 / 0) | 8 |
| `1000560678` | `132` | `16363698` | AFC Bournemouth vs Hull City AFC | 2026-12-05 | 0–2 | `4-2-3-1` / `5-4-1` | 32 (32 / 0) | 8 |
| `1000560674` | `136` | `16363703` | Leeds United FC vs Ipswich Town FC | 2026-12-05 | 2–1 | `3-4-2-1` / `3-4-2-1` | 32 (30 / 2) | 8 |
| `1000560673` | `137` | `16363705` | Manchester United FC vs Coventry City FC | 2026-12-05 | 3–1 | `4-2-3-1` / `4-2-3-1` | 31 (30 / 1) | 9 |
| `1000560680` | `139` | `16363707` | Nottingham Forest FC vs Brighton & Hove Albion FC | 2026-12-05 | 0–0 | `3-4-2-1` / `4-2-3-1` | 30 (30 / 0) | 10 |
| `1000560677` | `133` | `16363700` | Brentford FC vs Manchester City FC | 2026-12-05 | 1–1 | `4-2-3-1` / `4-2-3-1` | 32 (32 / 0) | 8 |
| `1000560681` | `135` | `16363702` | Everton FC vs Fulham FC | 2026-12-06 | 2–2 | `4-2-3-1` / `4-2-3-1` | 29 (29 / 0) | 11 |
| `1000560675` | `138` | `16363706` | Newcastle United FC vs Sunderland AFC | 2026-12-06 | 0–1 | `4-2-3-1` / `4-2-3-1` | 29 (29 / 0) | 11 |
| `1000560672` | `140` | `16363708` | Tottenham Hotspur FC vs Arsenal FC | 2026-12-06 | 1–1 | `4-2-3-1` / `4-2-3-1` | 31 (28 / 3) | 9 |

- **Tổng GW14:** `400` dòng (`309` `PLAYED` gồm `302` có rating và `7` `UNRATED` đã xác nhận; `91` `DID_NOT_PLAY`).
- **Ánh xạ SofaScore (`backend/data/sofascore-2026/player-map.csv`):** `374` khớp trực tiếp qua `sofa_player_id`, `26` ghép mới qua tên + CLB + số áo (`24` cầu thủ cũ + `2` hồ sơ mới), nâng tổng ánh xạ lên `426` cầu thủ; `0` cầu thủ không ghép được hoặc mơ hồ.
- **Đối chiếu SofaScore ↔ FPL:** `0` lệch vai trò đá chính/dự bị, `0` cầu thủ FPL có phút không ghép được, `0` thẻ trên ghế dự bị (`bench-cards.csv`), `93` chênh lệch phút theo quy ước (SofaScore tính phút thay người kèm bù giờ; FPL giới hạn 90' và làm tròn phút thay người). Dữ liệu nhập giữ phút theo FPL.

## 3. Hồ sơ tối thiểu mới tạo & bổ sung membership (theo quy tắc 23/11/2026)

- **Luke Chambers** (`player_id = 2000030270`, Liverpool FC `1000000064`, nhóm vị trí `DEFENDER`, membership `[2026-12-05, NULL)`, số áo `#44` dự bị không vào sân trên SofaScore `sofa_player_id = 1134530`, FPL `element_id = 678`).
- **Grady McDonnell** (`player_id = 2000030271`, Nottingham Forest FC `1000000351`, nhóm vị trí `MIDFIELDER`, membership `[2026-12-05, NULL)`, số áo `#49` dự bị không vào sân trên SofaScore `sofa_player_id = 1567716`, FPL `element_id = 679`).
- **Bổ sung khoảng membership cho Modou Kéba Cissé** (`player_id = 2000030263`, Aston Villa FC `1000000058`): trước đó bị đóng ở `[2026-11-08, 2026-11-25]` trong đợt dọn ngày 25/11/2026, nhưng có tên trên ghế dự bị Aston Villa ở GW14 (`2026-12-05`, `#48`, `sofa_player_id = 1944705`) và còn trạng thái `status='a'` trên FPL (`element_id = 672`). Đã bổ sung khoảng mở mới `[2026-12-05, NULL)` không chồng lấn bằng `ManualRosterCommand`, giữ nguyên khoảng cũ.
- File nhập: `backend/data/gw14-2026/manual-memberships-current-2026-GW14.csv`; đã cập nhật `backend/data/fpl-2026/player-map.csv`. Không thêm OVR, vị trí Fantasy chi tiết, giá hay ảnh cho 2 cầu thủ mới.

## 4. Ngoại lệ đã xác nhận

- **7 cầu thủ `PLAYED` không được SofaScore chấm (`confirmed-unrated.csv` — giữ `rating = NULL`, điểm Fantasy = 0):**
  - `1000560676` Liverpool FC: James McConnell (`2000003022`, `SUB_USED`, 1').
  - `1000560674` Leeds United FC: Jaka Bijol (`2000014003`, `SUB_USED`, 1'); Ipswich Town FC: Cédric Kipré (`2000020046`, `SUB_USED`, 2').
  - `1000560673` Manchester United FC: Leny Yoro (`2000006014`, `STARTER`, 4' — rời sân sớm).
  - `1000560672` Tottenham Hotspur FC: Dejan Kulusevski (`30435`, `SUB_USED`, 1'), Omar Marmoush (`2000030107`, `SUB_USED`, 1'), Archie Gray (`2000030017`, `SUB_USED`, 1').
- **Lượt chọn Fantasy GW14 ngoài danh sách trận (`confirmed-not-registered.csv`):** `0` dòng (`0` lượt chốt đội cho GW14 trong `fantasy_submitted_picks`).

## 5. Checkpoint kiểm tra và nhập dữ liệu

- **Thử nghiệm H2 mới từ backup Aiven (`aiven-before-grid-tables-20261202-011256.sql`, đồng bộ nền GW13, sau đó chạy 2 lượt GW14):**
  - Lượt 1: `MANUAL_ROSTER rows=3 playersInserted=2 membershipsInserted=2 intervalsInserted=3 intervalsUpdated=0`; `MANUAL_MATCH_STATS rows=400 inserted=400`; `MANUAL_EXTRA_STATS rows=309 inserted=309`; `MATCH_LINEUPS clubs=20 clubChanges=20 verifiedFormations=180 fixtureChanges=40 players=400 playerChanges=400`; `FANTASY_EVIDENCE fixtures=10 fixture_changes=10 unrated_changes=7 absence_changes=0`; `MANUAL_SEASON_STATS throughGW=14 fixtures=140 matchRows=5600 seasonRows=604 updated=0 missingMinutes=0 missingGoals=0 missingAssists=0`.
  - Lượt 2 (idempotent): toàn bộ `inserted=0` / `changes=0` / `updated=0`.
- **Nhập production (Aiven MySQL, nhập vòng thường — không backup Aiven theo quy tắc 23/11/2026, 2 lượt):**
  - Lượt 1: `MANUAL_ROSTER rows=3 playersInserted=2 membershipsInserted=2 intervalsInserted=3 intervalsUpdated=0`; `MANUAL_MATCH_STATS rows=400 inserted=400`; `MANUAL_EXTRA_STATS rows=309 inserted=309`; `MATCH_LINEUPS clubs=20 clubChanges=20 verifiedFormations=180 fixtureChanges=40 players=400 playerChanges=400`; `FANTASY_EVIDENCE fixtures=10 fixture_changes=10 unrated_changes=7 absence_changes=0`; `MANUAL_SEASON_STATS throughGW=14 fixtures=140 matchRows=5600 seasonRows=604 updated=0 missingMinutes=0 missingGoals=0 missingAssists=0`.
  - Lượt 2 (idempotent): toàn bộ `inserted=0` / `changes=0` / `updated=0`.
- **Đối chiếu API production sau nhập:**
  - `GET /api/matches?season=2026&matchweek=14`: đủ `10/10` trận `FINISHED`, `hasManualStats=true`.
  - `GET /api/fantasy/2026/team-of-week?gameweek=14`: `status=COMPLETE`, `formation=4-3-3`, `totalRating=93.5`, `completedFixtures=10`, `recordedFixtures=10`, `playedCount=309`, `ratedCount=302`, `candidateCount=302`, `excludedNullRatings=7`, `excludedMissingPositions=0`, `missingSlots=[]`, `conflicts=[]`.
    - 11 cầu thủ: `GK` Konstantinos Tzolakis (`2000010001`, Hull City, `8.8`), `LB` Diogo Dalot (`2000006002`, Man Utd, `7.8`), `LCB` Gabriel Magalhaes (`2000001006`, Arsenal, `8.2`), `RCB` Luka Vušković (`2000030046`, Brighton, `8.7`), `RB` Trai Hume (`2000020035`, Sunderland, `7.8`), `LCM` Moises Caicedo (`2000005018`, Chelsea, `8.4`), `CM` Bruno Fernandes (`2000006008`, Man Utd, `10.0`), `RCM` Andrey Santos (`2000006016`, Man Utd, `8.3`), `LW` Yéremy Pino (`2000020105`, Crystal Palace, `8.4`), `ST` Jean-Philippe Mateta (`2000020102`, Crystal Palace, `8.4`), `RW` Ibrahim Mbaye (`2000030150`, Aston Villa, `8.7`).
  - `GET /api/fantasy/2026/worst-of-week?gameweek=14`: `status=COMPLETE`, `formation=4-3-3`, `totalRating=64.9`, `candidateCount=216`, `excludedNullRatings=7`, `excludedMissingPositions=0`, `missingSlots=[]`, `conflicts=[]`.
    - 11 cầu thủ: `GK` Zion Suzuki (`2000030124`, Aston Villa, `5.4`), `LB` Ian Maatsen (`2000030064`, Aston Villa, `5.7`), `LCB` Jaydee Canvot (`2000020096`, Crystal Palace, `6.2`), `RCB` James Hill (`2000030109`, Bournemouth, `5.8`), `RB` Michael Kayode (`2000030004`, Brentford, `6.0`), `LCM` Mason Mount (`2000006007`, Man Utd, `6.1`), `CM` Adam Wharton (`2000020098`, Crystal Palace, `6.3`), `RCM` João Gomes (`2000030057`, Aston Villa, `5.8`), `LW` Bradley Barcola (`2000003017`, Liverpool, `5.6`), `ST` Emersonn (`2000011001`, Ipswich, `5.7`), `RW` Noni Madueke (`2000001015`, Arsenal, `6.3`).
- **Trạng thái Fantasy GW14 (`GET /api/fantasy/2026/gameweeks/14`):** `recommendedGameweek=15`, `configured=true`, `scheduleComplete=true`, `status=PUBLISHED` (`0` lượt chốt đội trong `fantasy_submitted_picks`). Không tự công bố/tái công bố trong lượt này.
