# Thu thập GW17 mùa 2026/27 — 10/10 trận FINISHED (28/12/2026, TiDB Cloud Starter)

## 1. Xác minh đích DB, nguồn và trạng thái FPL lúc thu thập

- **Thời điểm thu thập chốt:** 28/12/2026 ~19:43–19:55 giờ Việt Nam (12:43–12:55 UTC). Số liệu FPL tải lại lúc `19:54:42` (+07:00) vào `fpl/raw/`.
- **Xác minh đích production trước khi ghi:** xem mục 6.
- **Dump TiDB (`backend/scripts/backup-tidb.ps1 -Label pre-gw17`):** chạy chỉ để dựng H2 từ dump mới nhất có đủ GW16 và các trận GW17 đã `FINISHED` (dump 24/12 có trước lúc GW17 kết thúc); không phải backup bắt buộc vì đây là nhập vòng thường. `D:\File Jva\PrismaXI-secrets\backups\tidb\pre-gw17-20261228-194438\tidb-pre-gw17-20261228-194438.sql` (`4,718,312` bytes, `66` bảng, SHA-256 `31fd9e100579f1a7153604ba9c4da968612aa387d0a8756dfe50d2329c68e329`). H2 dựng từ dump: `6,399` dòng `manual_fixture_player_stats` (GW1–GW16), `4,936` dòng chỉ số mở rộng, chưa có dòng GW17.
- **FPL API (`bootstrap-static/`, `fixtures/?event=17`, `event/17/live/`):** cả **`10/10` trận** `finished = true` và `finished_provisional = true` (`fpl_status = FINISHED` trong `fpl/fixture-map.csv`). **`events[17].finished = true`, `events[17].data_checked = true`** lúc lấy (FPL đã đóng cả vòng).
- **Đội hình & rating SofaScore:** `SofaScore lineups (người dùng xuất CSV, gửi kèm yêu cầu 28/12/2026)` — tệp nguyên gốc `backend/data/gw17-2026/gw17-sofascore-ratings.csv` (`42,592` bytes, SHA-256 `38fa9439cd80ce8f490c184d129469dee03b0465a0b97a8c64b92a030eec2ab3`; lấy từ tệp đính kèm của yêu cầu vì không có trong thư mục Downloads, SHA khớp yêu cầu). `10` trận, `400` dòng (`220` STARTER, `86` SUB_USED, `94` SUB_UNUSED), `296` dòng có rating, mỗi đội `20` cầu thủ. Không có BOM, cột `side` viết thường (`home`/`away`).

## 2. Danh sách 10 trận GW17

| Fixture ID | FPL ID | Sofa Event ID | Trận đấu | Ngày UTC | Tỉ số | Sơ đồ (Home / Away) | PLAYED (Rated / Unrated) | DNP |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| `1000560702` | `161` | `16363733` | Aston Villa FC vs Leeds United FC | 2026-12-26 | 2–0 | `4-2-3-1` / `3-4-2-1` | 30 (28 / 2) | 10 |
| `1000560705` | `164` | `16363736` | Everton FC vs Sunderland AFC | 2026-12-26 | 0–2 | `4-2-3-1` / `5-3-2` | 27 (27 / 0) | 13 |
| `1000560708` | `165` | `16363737` | Fulham FC vs Brighton & Hove Albion FC | 2026-12-26 | 0–4 | `4-3-3` / `4-2-3-1` | 31 (31 / 0) | 9 |
| `1000560711` | `167` | `16363740` | Ipswich Town FC vs Brentford FC | 2026-12-26 | 0–0 | `4-2-3-1` / `4-2-3-1` | 32 (32 / 0) | 8 |
| `1000560709` | `170` | `16363743` | Tottenham Hotspur FC vs AFC Bournemouth | 2026-12-26 | 1–0 | `4-2-3-1` / `4-2-3-1` | 32 (30 / 2) | 8 |
| `1000560710` | `166` | `16363738` | Hull City AFC vs Liverpool FC | 2026-12-26 | 1–1 | `4-3-3` / `4-3-3` | 31 (30 / 1) | 9 |
| `1000560707` | `169` | `16363742` | Newcastle United FC vs Manchester City FC | 2026-12-26 | 1–2 | `4-1-4-1` / `4-2-3-1` | 30 (30 / 0) | 10 |
| `1000560706` | `162` | `16363734` | Coventry City FC vs Chelsea FC | 2026-12-27 | 1–3 | `3-4-2-1` / `4-2-3-1` | 31 (29 / 2) | 9 |
| `1000560703` | `168` | `16363741` | Manchester United FC vs Nottingham Forest FC | 2026-12-27 | 2–0 | `4-2-3-1` / `3-4-2-1` | 31 (29 / 2) | 9 |
| `1000560704` | `163` | `16363735` | Crystal Palace FC vs Arsenal FC | 2026-12-27 | 1–1 | `3-4-2-1` / `4-3-3` | 31 (30 / 1) | 9 |

- **Tổng GW17:** `400` dòng (`306` `PLAYED` gồm `296` có rating và `10` `UNRATED` đã xác nhận; `94` `DID_NOT_PLAY`).
- **Ánh xạ SofaScore (`backend/data/sofascore-2026/player-map.csv`):** `386` khớp qua `sofa_player_id`; `9` cầu thủ đã có hồ sơ được thêm vào bản đồ Sofa sau khi kiểm membership 2026 đang mở đúng CLB và FPL element đúng đội: Lamare Bogarde (`2000030067`, Sofa `1089388`), Alfie Cresswell (`2000020081`, `1809530`), Daniel Ballard (`2000020032`, `958878`), Emile Smith Rowe (`2000030142`, `867445`), Ellery Balcombe (`2000030166`, `860205`), Dillon Phillips (`2000020015`, `377166`), Giovanni Leoni (`2000030230`, `1473137`), James McAtee (`2000013001`, `1003334`), Illan Meslier (`2000001019`, `906076`); `5` hồ sơ tạo mới (mục 3); `0` không khớp/mơ hồ (`build_gw.py`: `400/400`, `0` PROBLEM).
- **Đối chiếu SofaScore ↔ FPL:** `0` bất thường (`FPL_PLAYED_NOT_IN_SQUAD`, `RATING_WITH_ZERO_MINUTES`, `BENCH_CARD`, `SCORE_MISMATCH`; `anomalies.csv` chỉ có tiêu đề), `0` cầu thủ FPL có phút bị thiếu (`unmapped.csv` rỗng), `0` thẻ trên ghế dự bị (`bench-cards.csv` rỗng); `89` chênh lệch phút theo quy ước (thường ±1 phút; dự bị vào sân cuối trận SofaScore tính cả bù giờ, ví dụ Jacob Greaves 11' Sofa / 3' FPL) — dữ liệu nhập giữ phút FPL. Villa–Leeds 2–0: cầu thủ ghi `1` bàn (Nicolas Jackson), bàn còn lại là phản lưới của Ilia Gruev (Leeds, `own_goals=1`), khớp tỉ số. Tổng chỉ số (FPL, mốc 19:54): `PLAYED=306`, `minutes=19,735`, `goals=21`, `assists=18`, `yellow_cards=40`, `red_cards=0`, `own_goals=1`, `extra_rows=306`, `bonus=63`.

## 3. 5 hồ sơ tối thiểu mới tạo (theo quy tắc 23/11/2026)

Cả 5 có trong lineups SofaScore **và** là phần tử trên FPL (`bootstrap-static`, FPL ID do người dùng cung cấp và đã đối chiếu đội/vị trí/ngày sinh), đã tìm theo tên trên toàn bộ `players`/`manual_player_memberships` và không có hồ sơ trùng (không nhầm Callum Mills với Michael Mills `2000030242` Newcastle; Will Wright không phải Haji Wright `2000030181` Coventry hay James Wright `2000030151` Aston Villa). Số áo lấy từ CSV SofaScore, không trùng số áo đang dùng ở CLB. Quốc tịch theo `region` FPL, ngày sinh theo `birth_date` FPL; không thêm vị trí Fantasy chi tiết, giá hay ảnh.

| player_id | Cầu thủ | CLB | Nhóm vị trí | Membership | Áo | Sofa | FPL | fc27_overall |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| `2000030279` | Callum Mills | Leeds United FC `1000000341` | MID | `[2026-12-26, NULL)` | `#72` | `2007817` | `687` | `60` (thẻ EA SPORTS FC 27 chính thức #88609, `estimated=false`) |
| `2000030280` | Jacob Knightbridge | Tottenham Hotspur FC `1000000073` | GK | `[2026-12-26, NULL)` | `#51` | `1066931` | `689` | `62` — ước tính PremierHub: MAX(56, min OVR EA của Tottenham Hotspur FC = 62) = 62 |
| `2000030281` | Will Wright | Liverpool FC `1000000064` | FWD | `[2026-12-26, NULL)` | `#79` | `1984100` | `688` | `61` — ước tính PremierHub: MAX(56, min OVR EA của Liverpool FC = 61) = 61 |
| `2000030282` | Reggie Watson | Chelsea FC `1000000061` | MID | `[2026-12-27, NULL)` | `#31` | `2045421` | `690` | `64` — ước tính PremierHub: MAX(56, min OVR EA của Chelsea FC = 64) = 64 |
| `2000030283` | Dean Benamar | Crystal Palace FC `1000000354` | DEF | `[2026-12-27, NULL)` | `#54` | `1899540` | `691` | `62` — ước tính PremierHub: MAX(56, min OVR EA của Crystal Palace FC = 62) = 62 |

- **OVR:** Callum Mills có thẻ cơ bản chính thức trên EA SPORTS FC 27 (`ea.com/games/ea-sports-fc/ratings`, Leeds United, sinh 2008-09-19 khớp FPL) nên dùng `60` thật theo quy tắc OVR, không ước tính. 4 người còn lại EA FC 27 chưa có thẻ (Will Wright trên EA là người khác, sinh 1997, Barnet), dùng `MAX(56, min OVR EA thật của CLB)`; min CLB chỉ tính membership 2026 đang mở có OVR từ EA thật, loại các số ước tính/người dùng cung cấp. Người giữ mức min: Tottenham — Jun'ai Byfield (62, EA #81899), Callum Olusesi (62, EA #75770); Liverpool — Harvey Davies (61, EA #271977); Chelsea — Teddy Sharman-Lowe (64, EA #257126); Crystal Palace — Joél Drakes-Thomas (62, EA #82815). Chi tiết: `estimated-ovr.csv` (`estimated=true` để thay khi EA ra thẻ).
- **File nhập:** `manual-memberships-current-2026-GW17.csv` (importer roster), `player-profiles-2026-GW17.csv` (importer `player-profiles`, chỉ thêm, `as-of=2026-12-28`). Đã cập nhật `backend/data/fpl-2026/player-map.csv` (5 dòng, FPL `687`–`691`) và `backend/data/sofascore-2026/player-map.csv` (14 dòng). `.\mvnw.cmd test` toàn bộ: **820 test, 0 lỗi, 4 skipped**.

## 4. Ngoại lệ đã xác nhận

- **10 cầu thủ `PLAYED` (1–2 phút FPL) không được SofaScore chấm (`confirmed-unrated.csv` — giữ `rating = NULL`, điểm Fantasy = 0):**
  - `1000560702` Matteo Ruggeri (`2000030063`, 1').
  - `1000560702` George Hemmings (`2000030123`, 1').
  - `1000560703` Joshua Zirkzee (`2000006011`, 2').
  - `1000560703` Shea Lacey (`2000006026`, 2').
  - `1000560704` Evann Guessand (`2000020107`, 1').
  - `1000560706` Valentín Barco (`2000005004`, 1').
  - `1000560706` Geovany Quenda (`2000005016`, 1').
  - `1000560709` Archie Gray (`2000030017`, 1').
  - `1000560709` Conor Gallagher (`2000030025`, 1').
  - `1000560710` Lewis Koumas (`2000003023`, 2').
- **Lượt chọn Fantasy GW17 ngoài danh sách trận (`confirmed-not-registered.csv`):** `0` dòng (GW17 không có đội Fantasy nào đã chốt: `0` bản ghi `fantasy_entries` cho GW17).
- **Dữ liệu thiếu (`missing.csv`):** `0` dòng.

## 5. Thay đổi mã

- Không thay đổi mã trong repo. Jar local được đóng gói lại (`.\mvnw.cmd -DskipTests package`, sau lượt test toàn bộ ở mục 3) để chứa `fpl-2026/player-map.csv` mới.
- Tổng mùa: `ManualMatchStatsImporter` tự gọi `ManualSeasonStatsService.rebuildLatestComplete()` khi có dòng mới, nên bước `SEASON_STATS` riêng báo `updated=0` ngay ở lượt 1 (đã đối chiếu: `0` dòng `player_season_stats` 2026 lệch số trận/phút/bàn so với `manual_fixture_player_stats`). GW16 khác vì service lúc đó còn bị chặn bởi trận 19 người.
- Công cụ ngoài repo `D:\File Jva\PrismaXI-tools\` (dùng lần đầu cho TiDB ở GW17) có 2 lỗi chặn bước kiểm danh tính, đã sửa tối thiểu: (1) `run_import.sh` tính `HERE` sau khi `cd backend/` nên không tìm thấy `TidbIdent.java` — chuyển dòng `HERE=...` lên trước mọi `cd`; (2) `TidbIdent.java` gọi `setReadOnly(true)` bị TiDB từ chối (`READ ONLY` chỉ là noop khi `tidb_enable_noop_functions` tắt) — bỏ lệnh này, phép kiểm vẫn chỉ là một câu `SELECT`. Không ghi gì vào TiDB trước khi kiểm danh tính đạt.

## 6. Checkpoint kiểm tra và nhập dữ liệu

- **H2 mới dựng từ dump TiDB `pre-gw17` (2 lượt; bước hồ sơ chạy sau roster vì `run_import.sh` không có bước `player-profiles`):**
  - Lượt 1: `ROSTER rows=5 playersInserted=5 membershipsInserted=5 intervalsInserted=5`; `PLAYER_PROFILES rows=5 inserted=5`; `MATCH_STATS inserted=400`; `EXTRA_STATS inserted=306`; `LINEUPS clubs=20 clubChanges=20 verifiedFormations=240 fixtureChanges=40 players=400 playerChanges=400`; `EVIDENCE fixtures=10 fixture_changes=10 unrated_changes=10 absence_changes=0`; `SEASON_STATS throughGW=17 fixtures=170 matchRows=6799 seasonRows=616 updated=0 missingMinutes=0 missingGoals=0 missingAssists=0`.
  - Lượt 2 (idempotent): toàn bộ `inserted=0 / changes=0 / updated=0`.
- **Xác minh đích production trước khi ghi (`SELECT VERSION(), DATABASE(), @@tidb_enable_check_constraint`):** `8.0.11-TiDB-v8.5.3-serverless | defaultdb | 1`. Trước khi ghi: `manual_fixture_player_stats` `6,399` (GW1–GW16), `0` dòng GW17, extra `4,936`, `MAX(players.id) = 2000030278`, `0` `fantasy_entries` GW17. Không ghi vào Aiven.
- **Nhập production TiDB `defaultdb` (2 lượt, 28/12/2026 ~20:01–20:08):** lượt 1 khớp y hệt H2 lượt 1; lượt 2 toàn bộ `inserted=0 / changes=0 / updated=0`. Đọc lại TiDB: GW17 `400` dòng (`306` PLAYED, `94` DID_NOT_PLAY, `296` có rating, `19,735` phút, `21` bàn, `18` kiến tạo, `40` vàng, `0` đỏ), `306` dòng chỉ số mở rộng; tổng `manual_fixture_player_stats` `6,799` (= `6,399` + `400`), `manual_fixture_player_extra_stats` `5,242` (= `4,936` + `306`). 5 hồ sơ mới có `player_season_profiles` (số áo, OVR như mục 3), `player_season_stats` (nhóm vị trí) và membership mở.
- **Đối chiếu API production sau nhập (`https://prismaxi.vercel.app`, ~20:09):**
  - `GET /api/matches?season=2026&matchweek=17`: `10/10` `FINISHED`, `hasManualStats=true`; `GET /api/matches/{id}/details?season=2026` cho cả 10 trận: tập `playerId` khớp CSV (`40/40` mỗi trận, không thừa), `evidenceStatus=MANUAL_VERIFIED`, `dataStatus=CONFIRMED`.
  - `GET /api/standings?season=2026`: `20` CLB, tất cả `played=17`. `GET /api/players?season=2026`: `587` cầu thủ (`+5`).
  - `GET /api/fantasy/2026/team-of-week?gameweek=17`: `status=COMPLETE`, `4-3-3`, `totalRating=92.7`, `playedCount=306`, `ratedCount=296`, `excludedNullRatings=10`, `completedFixtures=10`, `recordedFixtures=10`, `missingSlots=[]`, `conflicts=[]`; 11 ID khác nhau: GK Antonín Kinský (`2000030015`, 8.4); LB Destiny Udogie (`2000030016`, 7.7); LCB John Egan (`2000010005`, 7.8); RCB Kevin Danso (`2000030103`, 7.9); RB Dominik Szoboszlai (`2000003008`, 8.1); LCM Elliot Anderson (`2000004003`, 8.4); CM Noah Sadiki (`2000020036`, 8.7); RCM Jack Hinshelwood (`2000030041`, 8.3); LW Rio Ngumoha (`2000003024`, 9.2); ST João Pedro (`2000005008`, 9.7); RW Cole Palmer (`2000005009`, 8.5). GW16 giữ `98.3`.
  - `GET /api/fantasy/2026/worst-of-week?gameweek=17`: `status=COMPLETE`, `4-3-3`, `totalRating=65.2`, `candidateCount=220`, `missingSlots=[]`, `conflicts=[]`.
  - `GET /api/fantasy/2026/gameweeks/17`: `status=AWAITING_RESULTS`, `canEdit=false`, `recommendedGameweek=18`. Readiness ADMIN chưa đọc được (cần đăng nhập ADMIN). Không tự công bố/commit/push/deploy.
