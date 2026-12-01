# Thu thập GW12 mùa 2026/27 — 10/10 trận FINISHED (01/12/2026)

## 1. Nguồn và trạng thái FPL lúc thu thập

- **Thời điểm thu thập:** 01/12/2026 ~07:42 giờ Việt Nam (00:42 UTC).
- **Lịch, trạng thái, tỉ số:** PremierHub API (`/api/matches?season=2026&matchweek=12`) & Aiven MySQL `fixtures` — cả 10/10 trận đã ở trạng thái `FINISHED` từ auto-sync football-data.org, khớp 1-1 với FPL.
- **FPL API (`bootstrap-static/`, `fixtures/?event=12`, `event/12/live/`):** cả **10/10 trận** đều đã chốt `finished = true`, `finished_provisional = true` (`provisional = 0`, `fpl_status = FINISHED` trong `fpl/fixture-map.csv`).
- **Ảnh SofaScore:** đủ **20 ảnh** (10 cặp sơ đồ 11v11 + danh sách thay người/dự bị) do người dùng gửi ngày 01/12/2026.

## 2. Danh sách 10 trận GW12

| Fixture ID | FPL ID | Trận đấu | Ngày UTC | Tỉ số | Sơ đồ (Home / Away) | Ảnh | PLAYED (Rated / Unrated) | DNP |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| `1000560652` | `117` | Leeds United FC vs Coventry City FC | 2026-11-28 | 3–0 | `3-4-2-1` / `3-4-2-1` | 5–6 | 32 (32 / 0) | 8 |
| `1000560653` | `116` | Ipswich Town FC vs Aston Villa FC | 2026-11-28 | 2–2 | `4-2-3-1` / `4-2-3-1` | 7–8 | 30 (30 / 0) | 10 |
| `1000560654` | `111` | Arsenal FC vs Manchester City FC | 2026-11-29 | 2–2 | `4-2-3-1` / `4-2-3-1` | 19–20 | 30 (30 / 0) | 10 |
| `1000560655` | `118` | Manchester United FC vs Brentford FC | 2026-11-28 | 0–4 | `4-2-3-1` / `4-2-3-1` | 1–2 | 31 (31 / 0) | 9 |
| `1000560656` | `114` | Everton FC vs Liverpool FC | 2026-11-29 | 1–1 | `4-2-3-1` / `4-2-3-1` | 9–10 | 31 (27 / 4) | 9 |
| `1000560657` | `115` | Fulham FC vs AFC Bournemouth | 2026-11-29 | 1–2 | `4-2-3-1` / `4-2-3-1` | 15–16 | 32 (32 / 0) | 8 |
| `1000560658` | `119` | Nottingham Forest FC vs Chelsea FC | 2026-11-27 | 3–2 | `3-4-2-1` / `4-2-3-1` | 3–4 | 30 (29 / 1) | 10 |
| `1000560659` | `112` | Brighton & Hove Albion FC vs Newcastle United FC | 2026-11-29 | 0–1 | `4-2-3-1` / `4-2-3-1` | 11–12 | 31 (31 / 0) | 9 |
| `1000560660` | `120` | Sunderland AFC vs Tottenham Hotspur FC | 2026-11-29 | 0–2 | `4-2-3-1` / `4-2-3-1` | 17–18 | 31 (29 / 2) | 9 |
| `1000560661` | `113` | Crystal Palace FC vs Hull City AFC | 2026-11-29 | 2–3 | `4-2-3-1` / `5-4-1` | 13–14 | 32 (32 / 0) | 8 |

- **Tổng GW12:** `400` dòng (`310` `PLAYED` gồm `303` có rating và `7` `UNRATED` đã xác nhận; `90` `DID_NOT_PLAY`).
- **Đối chiếu FPL ↔ ảnh:** `unmapped.csv = 0`, `bench-cards.csv = 0`, `missing.csv = 0`, `anomalies.csv = 0`.

## 3. Hồ sơ tối thiểu mới tạo (theo quy tắc 23/11/2026)

- **Tom Proctor** (`player_id = 2000030267`, Sunderland AFC `1000000071`, nhóm vị trí `MIDFIELDER`, membership `[2026-11-29, NULL)`, số áo `#77` dự bị không vào sân trên ảnh 18 SofaScore, FPL `element_id = 675`).
  - Đã kiểm tra không trùng hồ sơ cũ trong `players`.
  - Chỉ tạo tối thiểu (`players`, `player_season_stats`, `manual_player_memberships`) qua `ManualRosterCommand` (`backend/data/gw12-2026/manual-memberships-current-2026-GW12.csv`); không thêm OVR, vị trí Fantasy chi tiết, giá hay ảnh.
  - Đã cập nhật `backend/data/fpl-2026/player-map.csv` (`675 -> 2000030267`).

## 4. Ngoại lệ đã xác nhận

- **7 cầu thủ `PLAYED` không được SofaScore chấm (`confirmed-unrated.csv` — giữ `rating = NULL`, điểm Fantasy = 0):**
  - `1000560656` (Everton–Liverpool, ảnh 10): Lewis Koumas (`2000003023`, 1'), Merlin Röhl (`2000020090`, 1'), Brennan Johnson (`2000020093`, 1'), Carlos Alcaraz (`2000020094`, 1').
  - `1000560658` (Nott'm Forest–Chelsea, ảnh 4): Ryan Yates (`19305`, 1').
  - `1000560660` (Sunderland–Tottenham, ảnh 18): Destiny Udogie (`2000030016`, 1'), Mateus Fernandes (`2000030024`, 1').
- **5 lượt chọn Fantasy GW12 ngoài danh sách trận (`confirmed-not-registered.csv`, `NOT_REGISTERED`, điểm Fantasy = 0):**
  - `1000560653` Aston Villa: Aaron Wan-Bissaka (`18846`).
  - `1000560656` Liverpool: Cody Gakpo (`2000003011`).
  - `1000560659` Newcastle: Matias Fernandez-Pardo (`2000030238`).
  - `1000560660` Tottenham: Wilson Odobert (`2000030250`).
  - `1000560661` Crystal Palace: Ismaïla Sarr (`2218`).

## 5. Checkpoint kiểm tra và nhập dữ liệu

- **Chuẩn bị file & đối chiếu:** hoàn tất `10/10` trận (`400` dòng thống kê, `310` dòng chỉ số mở rộng, `140` sơ đồ tích lũy / `400` vai trò cầu thủ GW12, `1` hồ sơ tối thiểu, `7` `confirmed-unrated`, `5` `confirmed-not-registered`, `0` missing, `0` anomalies).
- **Thử nghiệm H2 mới từ backup Aiven (`aiven-goal-events-before-20261128-145113.sql`, 2 lượt):**
  - Lượt 1: `MANUAL_ROSTER playersInserted=1 membershipsInserted=1 intervalsInserted=1 intervalsUpdated=0`; `MANUAL_MATCH_STATS rows=400 inserted=400`; `MANUAL_EXTRA_STATS rows=310 inserted=310`; `MATCH_LINEUPS clubs=20 clubChanges=20 verifiedFormations=140 fixtureChanges=40 players=400 playerChanges=400`; `FANTASY_EVIDENCE fixtures=10 fixture_changes=10 unrated_changes=7 absence_changes=5`; `MANUAL_SEASON_STATS throughGW=12 fixtures=120 matchRows=4800 seasonRows=600 updated=0 missingMinutes=0 missingGoals=0 missingAssists=0`.
  - Lượt 2 (idempotent): toàn bộ `inserted=0` / `changes=0` / `updated=0`.
- **Nhập production (Aiven MySQL `defaultdb`, nhập vòng thường — không backup Aiven theo quy tắc 23/11/2026, 2 lượt):**
  - Lượt 1: `MANUAL_ROSTER rows=1 playersInserted=1 membershipsInserted=1 intervalsInserted=1 intervalsUpdated=0`; `MANUAL_MATCH_STATS rows=400 inserted=400`; `MANUAL_EXTRA_STATS rows=310 inserted=310`; `MATCH_LINEUPS clubs=20 clubChanges=20 verifiedFormations=140 fixtureChanges=40 players=400 playerChanges=400`; `FANTASY_EVIDENCE fixtures=10 fixture_changes=10 unrated_changes=7 absence_changes=5`; `MANUAL_SEASON_STATS throughGW=12 fixtures=120 matchRows=4800 seasonRows=600 updated=0 missingMinutes=0 missingGoals=0 missingAssists=0`.
  - Lượt 2 (idempotent): toàn bộ `inserted=0` / `changes=0` / `updated=0`.
- **Đối chiếu API production sau nhập:**
  - `GET /api/matches?season=2026&matchweek=12`: đủ `10/10` trận `FINISHED`, `hasManualStats=true`.
  - `GET /api/matches/{id}/details?season=2026`: đủ `10/10` trận có đội hình `11v11` đúng sơ đồ, chỉ số mở rộng `extra`, và các cầu thủ `UNRATED` giữ `rating=null`, `fantasyPoints=null`.
  - `GET /api/fantasy/2026/team-of-week?gameweek=12`: `status=COMPLETE`, `formation=4-3-3`, `totalRating=95.6`, `completedFixtures=10`, `recordedFixtures=10`, `playedCount=310`, `ratedCount=303`, `excludedNullRatings=7`, `excludedMissingPositions=0`, `missingSlots=[]`, `conflicts=[]`, đủ 11 ID không trùng (GK Lukáš Horníček 10.0; LB Leif Davis 8.4, LCB Tarik Muharemović 7.9, RCB Jan Paul van Hecke 9.4, RB Dominik Szoboszlai 8.1; LCM Sean Longstaff 9.2, CM James Maddison 9.2, RCM Alex Scott 8.3; LW Jack Grealish 7.8, ST Erling Haaland 8.2, RW Dango Ouattara 9.1).
- **Trạng thái Fantasy GW12:** `status=AWAITING_RESULTS`, `configured=true`, `scheduleComplete=true`, `deadlineUtc=2026-11-27T19:30:00Z`, `rosterAsOf=2026-11-25`. Đã nhập đủ 10/10 bằng chứng fixture, 7 unrated và 5 `NOT_REGISTERED` cho toàn bộ 22 lượt chọn đã chốt — sẵn sàng để hệ thống tự công bố / ADMIN công bố (không tự công bố trong lượt này).

