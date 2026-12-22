# Thu thập GW16 mùa 2026/27 — 10/10 trận FINISHED (22/12/2026, TiDB Cloud Starter)

## 1. Xác minh đích DB, nguồn và trạng thái FPL lúc thu thập

- **Thời điểm thu thập chốt:** 22/12/2026 ~18:24–18:45 giờ Việt Nam (11:24–11:45 UTC).
- **Xác minh đích production trước khi ghi (`SELECT VERSION(), DATABASE(), @@tidb_enable_check_constraint`):** `VERSION() = 8.0.11-TiDB-v8.5.3-serverless`, `DATABASE() = defaultdb`, `@@tidb_enable_check_constraint = 1`. Trước khi ghi production chưa có dòng `manual_fixture_player_stats` nào của GW16 (6.000 dòng = GW1–GW15). Không ghi vào Aiven.
- **Backup TiDB (`backend/scripts/backup-tidb.ps1 -Label pre-gw16`):** chạy chỉ để dựng H2 từ dump mới nhất có đủ GW15 (dump `pre-gw15` cũ không chứa GW15); không phải backup bắt buộc vì đây là nhập vòng thường. `D:\File Jva\PrismaXI-secrets\backups\tidb\pre-gw16-20261222-182811\tidb-pre-gw16-20261222-182811.sql` (`4,283,138` bytes, `58` bảng, SHA-256 `481a05c11c66490d69c3e8958e43e93f67a8a541bcd7f4ff4c73c4fc157c3514`).
- **FPL API (`bootstrap-static/`, `fixtures/?event=16`, `event/16/live/`):** cả **`10/10` trận** `finished = true` (`fpl_status = FINISHED` trong `fpl/fixture-map.csv`). **`events[16].data_checked = false`, `events[16].finished = false`** lúc lấy (FPL chưa đóng cả vòng; số liệu có thể được FPL chỉnh nhẹ về sau).
- **Đội hình & rating SofaScore:** `SofaScore lineups (trình duyệt người dùng, xuất CSV 22/12/2026)` — tệp nguyên gốc `backend/data/gw16-2026/gw16-sofascore-ratings.csv` (`10` trận, `399` dòng, `305` dòng có rating; Crystal Palace chỉ có `19` cầu thủ trong danh sách gốc của SofaScore, các đội khác `20`). Tệp không có BOM và cột `side` viết hoa (`HOME`/`AWAY`).

## 2. Danh sách 10 trận GW16

| Fixture ID | FPL ID | Sofa Event ID | Trận đấu | Ngày UTC | Tỉ số | Sơ đồ (Home / Away) | PLAYED (Rated / Unrated) | DNP |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| `1000560695` | `153` | `16363723` | Brentford FC vs Newcastle United FC | 2026-12-19 | 1–4 | `4-2-3-1` / `4-2-3-1` | 32 (32 / 0) | 8 |
| `1000560692` | `156` | `16363727` | Leeds United FC vs Fulham FC | 2026-12-19 | 3–0 | `3-4-2-1` / `3-4-2-1` | 32 (31 / 1) | 8 |
| `1000560696` | `158` | `16363729` | Manchester City FC vs Hull City AFC | 2026-12-19 | 2–1 | `4-2-3-1` / `5-3-2` | 32 (32 / 0) | 8 |
| `1000560698` | `152` | `16363722` | AFC Bournemouth vs Coventry City FC | 2026-12-19 | 1–1 | `4-2-3-1` / `3-4-2-1` | 31 (31 / 0) | 9 |
| `1000560700` | `157` | `16363728` | Liverpool FC vs Tottenham Hotspur FC | 2026-12-19 | 2–1 | `4-2-3-1` / `4-2-3-1` | 31 (30 / 1) | 9 |
| `1000560693` | `154` | `16363724` | Brighton & Hove Albion FC vs Ipswich Town FC | 2026-12-20 | 4–0 | `4-2-3-1` / `3-4-2-1` | 32 (32 / 0) | 8 |
| `1000560694` | `159` | `16363730` | Nottingham Forest FC vs Everton FC | 2026-12-20 | 2–1 | `3-4-2-1` / `4-2-3-1` | 30 (30 / 0) | 10 |
| `1000560697` | `160` | `16363731` | Sunderland AFC vs Crystal Palace FC | 2026-12-20 | 2–2 | `3-1-4-2` / `3-4-2-1` | 29 (27 / 2) | 10 |
| `1000560699` | `151` | `16363721` | Arsenal FC vs Manchester United FC | 2026-12-20 | 3–2 | `4-2-3-1` / `4-2-3-1` | 31 (30 / 1) | 9 |
| `1000560701` | `155` | `16363726` | Chelsea FC vs Aston Villa FC | 2026-12-21 | 0–2 | `4-2-3-1` / `4-2-3-1` | 30 (30 / 0) | 10 |

- **Tổng GW16:** `399` dòng (`310` `PLAYED` gồm `305` có rating và `5` `UNRATED` đã xác nhận; `89` `DID_NOT_PLAY`).
- **Ánh xạ SofaScore (`backend/data/sofascore-2026/player-map.csv`):** `389` khớp qua `sofa_player_id`, `7` ghép mới theo tên chính xác + thành viên CLB hiệu lực tại ngày trận (Robinio Vaz, Anis Mehmeti, Thomas Meunier, Evann Guessand, Martín Zubimendi, João Pedro, Matteo Ruggeri), `3` hồ sơ tạo mới; `0` không khớp/mơ hồ.
- **Đối chiếu SofaScore ↔ FPL:** `0` bất thường (`FPL_PLAYED_NOT_IN_SQUAD`, `RATING_WITH_ZERO_MINUTES`, `BENCH_CARD`, `SCORE_MISMATCH`), `0` cầu thủ FPL có phút bị thiếu (`unmapped.csv` rỗng), `0` thẻ trên ghế dự bị; `98` chênh lệch phút theo quy ước (dữ liệu nhập giữ phút FPL). Tổng chỉ số (FPL, khớp mốc 18:24): `PLAYED=310`, `minutes=19,591`, `goals=34`, `assists=32`, `yellow_cards=45`, `red_cards=3`, `own_goals=0`, `extra_rows=310`, `bonus=64`.

## 3. 3 hồ sơ tối thiểu mới tạo (theo quy tắc 23/11/2026)

Cả 3 là dự bị không vào sân (`SUB_UNUSED`, `DID_NOT_PLAY`), có trong lineups SofaScore **và** là phần tử mới trên FPL (`bootstrap-static`), đã tìm theo tên trên toàn bộ `manual_player_memberships`/`players` và không có hồ sơ trùng. Không thêm OVR, vị trí Fantasy chi tiết, giá hay ảnh.

- **Jack Whittaker** (`2000030276`, Sunderland AFC `1000000071`, `MIDFIELDER`, `[2026-12-20, NULL)`, `#40`, Sofa `1805616`, FPL `685`).
- **Lucca Benetton** (`2000030277`, Crystal Palace FC `1000000354`, `GOALKEEPER`, `[2026-12-20, NULL)`, `#81`, Sofa `2154554`, FPL `686`).
- **Reece Munro** (`2000030278`, Manchester United FC `1000000066`, `DEFENDER`, `[2026-12-20, NULL)`, `#55`, Sofa `1545200`, FPL `684`).
- File nhập: `backend/data/gw16-2026/manual-memberships-current-2026-GW16.csv`; đã cập nhật `backend/data/fpl-2026/player-map.csv` và `backend/data/sofascore-2026/player-map.csv`. `.\mvnw.cmd test` toàn bộ: **620 test, 0 lỗi, 4 skipped**.

## 4. Ngoại lệ đã xác nhận

- **5 cầu thủ `PLAYED` (đều 1 phút) không được SofaScore chấm (`confirmed-unrated.csv` — giữ `rating = NULL`, điểm Fantasy = 0):**
  - `1000560692` Jean-Mattéo Bahoya (`2000030226`, 1').
  - `1000560697` Eddie Nketiah (`2000020101`, 1').
  - `1000560697` Juan Riquelme Angulo (`2000030255`, 1').
  - `1000560699` Joshua Zirkzee (`2000006011`, 1').
  - `1000560700` James McConnell (`2000003022`, 1').
- **Lượt chọn Fantasy GW16 ngoài danh sách trận (`confirmed-not-registered.csv`):** `0` dòng (GW16 không có đội Fantasy nào đã chốt: `0` bản ghi `fantasy_entries` cho GW16).

## 5. Thay đổi mã để tổng mùa theo kịp dữ liệu thực tế

- `ManualSeasonStatsService` trước đây cứng `40` dòng/trận, `20` người/CLB và `400` dòng/vòng nên chặn GW16 (Crystal Palace `19` người, `399` dòng). Đã sửa cơ chế chung: một phía vẫn phải có đúng `20` dòng, **trừ khi** có đội hình đã xác nhận (`fixture_lineup_players`, `roles_verified_on` có giá trị, đúng `11` STARTER) liệt kê đúng số người bằng số dòng thống kê; đồng thời mọi dòng thống kê đã lưu phải khớp membership ngày trận và dòng `player_season_stats`. Thêm 2 test mới trong `ManualSeasonStatsServiceTest` (19 người có đội hình khớp được nhận; thiếu dòng so với đội hình vẫn bị chặn). Không dùng SQL tay.
- `ManualSeasonStatsService` chỉ được các lệnh CLI nhập liệu (`ManualMatchStatsImporter`, `ManualMatchStatsPatchImporter`, `ManualSeasonStatsCommand`) gọi, không chạy trên web server, nên không cần deploy; tổng mùa GW16 đã tính bằng jar local đóng gói từ mã đã sửa. Mã chưa commit. Không tự deploy.

## 6. Checkpoint kiểm tra và nhập dữ liệu

- **H2 mới dựng từ dump TiDB `pre-gw16` (2 lượt):**
  - Lượt 1: `ROSTER rows=3 playersInserted=3 membershipsInserted=3 intervalsInserted=3`; `MATCH_STATS inserted=399`; `EXTRA_STATS inserted=310`; `LINEUPS clubs=20 clubChanges=20 verifiedFormations=220 fixtureChanges=40 players=399 playerChanges=399`; `EVIDENCE fixtures=10 fixture_changes=10 unrated_changes=5 absence_changes=0`; `SEASON_STATS throughGW=16 fixtures=160 matchRows=6399 seasonRows=611 updated=310`.
  - Lượt 2 (idempotent): toàn bộ `inserted=0 / changes=0 / updated=0`.
- **Nhập production TiDB `defaultdb` (2 lượt):** lượt 1 khớp y hệt H2; lượt 2 toàn bộ `inserted=0 / changes=0 / updated=0`. Đọc lại TiDB: GW16 `399` dòng (`310` PLAYED, `89` DID_NOT_PLAY, `305` có rating, `19,591` phút, `34` bàn, `32` kiến tạo, `45` vàng, `3` đỏ), `310` dòng chỉ số mở rộng; tổng `manual_fixture_player_stats` `6,399` (= `6,000` GW1–GW15 + `399`), `manual_fixture_player_extra_stats` `4,936` (= `4,626` + `310`).
- **Đối chiếu API production sau nhập (`https://prismaxi.vercel.app`):**
  - `GET /api/matches?season=2026&matchweek=16`: `10/10` `FINISHED`, `hasManualStats=true`; `GET /api/matches/{id}/details?season=2026` cho cả 10 trận: tập `playerId` khớp CSV, `evidenceStatus=MANUAL_VERIFIED`, `dataStatus=CONFIRMED`, Sunderland–Crystal Palace `20/19` cầu thủ.
  - `GET /api/standings?season=2026`: `20` CLB, tất cả `played=16`. `GET /api/players?season=2026`: `582` cầu thủ (`+3`).
  - `GET /api/fantasy/2026/team-of-week?gameweek=16`: `status=COMPLETE`, `4-3-3`, `totalRating=98.3`, `playedCount=310`, `ratedCount=305`, `excludedNullRatings=5`, `completedFixtures=10`, `recordedFixtures=10`, `missingSlots=[]`, `conflicts=[]`; GW15 giữ `95.3`.
  - `GET /api/fantasy/2026/worst-of-week?gameweek=16`: `status=COMPLETE`, `4-3-3`, `totalRating=64.6`, `candidateCount=217`, `missingSlots=[]`, `conflicts=[]`.
  - `GET /api/fantasy/2026/gameweeks/16`: `status=AWAITING_RESULTS`, `canEdit=false`, `recommendedGameweek=17`. Readiness ADMIN chưa đọc được (cần đăng nhập ADMIN). Không tự công bố/commit/push/deploy.
