# Thu thập GW18 mùa 2026/27 — 10/10 trận FINISHED (31/12/2026, TiDB Cloud Starter)

## 1. Xác minh đích DB, nguồn và trạng thái FPL lúc thu thập

- **Thời điểm thu thập chốt:** 31/12/2026 ~19:56–20:10 giờ Việt Nam (12:56–13:10 UTC). Số liệu FPL tải lại lúc `20:01:39` (+07:00, `fetched_at=2026-12-31T13:01:39Z`) vào `fpl/raw/`.
- **Xác minh đích production trước khi ghi:** xem mục 6.
- **Dump TiDB (`backend/scripts/backup-tidb.ps1 -Label pre-gw18`):** chạy chỉ để dựng H2 từ dump mới nhất có đủ GW17 và các trận GW18 đã `FINISHED` (dump `pre-gw17` có trước lúc nhập GW17); không phải backup bắt buộc vì đây là nhập vòng thường. `D:\File Jva\PrismaXI-secrets\backups\tidb\pre-gw18-20261231-195644\tidb-pre-gw18-20261231-195644.sql` (`4,988,673` bytes, `66` bảng, SHA-256 `ae7eb0f530da33aa3ea218510ab72043677e9f779bc558129c2a5465746d9fd8`). H2 dựng từ dump: `6,799` dòng `manual_fixture_player_stats` (GW1–GW17), `5,242` dòng chỉ số mở rộng, chưa có dòng GW18; cả 10 trận GW18 `FINISHED` với tỉ số khớp FPL.
- **FPL API (`bootstrap-static/`, `fixtures/?event=18`, `event/18/live/`, `event-status/`):** cả **`10/10` trận** `finished = true` và `finished_provisional = true` (`fpl_status = FINISHED` trong `fpl/fixture-map.csv`). **`events[18].finished = true`, `events[18].data_checked = true`** lúc lấy (12:56 UTC và lại lúc 13:01 UTC trong `fpl/raw/bootstrap-static.json`; lúc soạn yêu cầu ~17:00 còn `false`, nay FPL đã đóng cả vòng nên không cần đối chiếu lại). `event-status/`: ngày `2026-12-29` và `2026-12-30` đều `points=r`, `bonus_added=true`, `leagues=Updated`.
- **Đội hình & rating SofaScore:** `SofaScore lineups (người dùng xuất CSV, gửi kèm yêu cầu 31/12/2026)` — tệp nguyên gốc `backend/data/gw18-2026/gw18-sofascore-ratings.csv` (`42,744` bytes, SHA-256 `7ba606bcfeacced3a8d16108be344191c6da5b28ee8c12c964370122fb662aee`; lấy từ tệp đính kèm của yêu cầu vì không có trong thư mục Downloads, SHA và kích thước khớp yêu cầu). `10` trận, `400` dòng (`220` STARTER, `88` SUB_USED, `92` SUB_UNUSED), `303` dòng có rating, mỗi đội `20` cầu thủ. Không có BOM, cột `side` viết thường (`home`/`away`).

## 2. Danh sách 10 trận GW18

| Fixture ID | FPL ID | Sofa Event ID | Trận đấu | Ngày UTC | Tỉ số | Sơ đồ (Home / Away) | PLAYED (Rated / Unrated) | DNP |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| `1000560716` | `176` | `16363750` | Hull City AFC vs Leeds United FC | 2026-12-29 | 0–5 | `4-2-3-1` / `3-4-2-1` | 32 (32 / 0) | 8 |
| `1000560719` | `180` | `16363755` | Tottenham Hotspur FC vs Brighton & Hove Albion FC | 2026-12-29 | 1–1 | `4-2-3-1` / `4-2-3-1` | 32 (32 / 0) | 8 |
| `1000560720` | `174` | `16363748` | Everton FC vs Manchester City FC | 2026-12-29 | 0–0 | `4-2-3-1` / `4-2-3-1` | 28 (28 / 0) | 12 |
| `1000560713` | `172` | `16363745` | Coventry City FC vs Brentford FC | 2026-12-30 | 1–3 | `4-2-3-1` / `4-2-3-1` | 30 (30 / 0) | 10 |
| `1000560721` | `173` | `16363747` | Crystal Palace FC vs AFC Bournemouth | 2026-12-30 | 0–2 | `3-4-2-1` / `4-2-3-1` | 32 (32 / 0) | 8 |
| `1000560712` | `175` | `16363749` | Fulham FC vs Arsenal FC | 2026-12-30 | 1–2 | `4-2-3-1` / `4-2-3-1` | 31 (30 / 1) | 9 |
| `1000560717` | `178` | `16363753` | Manchester United FC vs Sunderland AFC | 2026-12-30 | 2–0 | `4-2-3-1` / `3-4-2-1` | 28 (26 / 2) | 12 |
| `1000560715` | `179` | `16363754` | Newcastle United FC vs Nottingham Forest FC | 2026-12-30 | 2–2 | `4-2-3-1` / `3-4-2-1` | 31 (30 / 1) | 9 |
| `1000560714` | `171` | `16363744` | Aston Villa FC vs Liverpool FC | 2026-12-30 | 2–5 | `4-2-3-1` / `4-2-3-1` | 32 (31 / 1) | 8 |
| `1000560718` | `177` | `16363752` | Ipswich Town FC vs Chelsea FC | 2026-12-30 | 0–4 | `4-2-3-1` / `4-2-3-1` | 32 (32 / 0) | 8 |

- **Tổng GW18:** `400` dòng (`308` `PLAYED` gồm `303` có rating và `5` `UNRATED` đã xác nhận; `92` `DID_NOT_PLAY`).
- **Ánh xạ SofaScore (`backend/data/sofascore-2026/player-map.csv`):** `389` khớp qua `sofa_player_id`; `7` cầu thủ đã có hồ sơ được thêm vào bản đồ Sofa sau khi kiểm membership 2026 đang mở đúng CLB (từ `2026-09-30`, chưa đóng) và FPL element đúng đội: Abdülkadir Ömür (`2000030202`, Sofa `826155`, Hull, FPL `292`), Ben Davies (`2000030104`, `94758`, Tottenham, FPL `508`), Kaye Furo (`2000030162`, `1403098`, Brentford, FPL `107`), Veljko Milosavljević (`2000030153`, `1406130`, Bournemouth, FPL `63`), Daniel Jebbison (`2000030040`, `1096136`, Bournemouth, FPL `608`), Enzo Le Fée (`2000020037`, `984014`, Sunderland, FPL `542`), Nicolás Domínguez (`2000020076`, `871765`, Nottingham Forest, FPL `487`); `4` hồ sơ tạo mới (mục 3); `0` không khớp/mơ hồ (`build_gw.py`: `400/400`, `0` PROBLEM).
- **Đối chiếu SofaScore ↔ FPL:** `0` bất thường (`FPL_PLAYED_NOT_IN_SQUAD`, `RATING_WITH_ZERO_MINUTES`, `BENCH_CARD`, `SCORE_MISMATCH`; `anomalies.csv` chỉ có tiêu đề), `0` cầu thủ FPL có phút bị thiếu (`unmapped.csv` rỗng), `0` thẻ trên ghế dự bị (`bench-cards.csv` rỗng). Danh sách ra sân khớp ở cả 20 đội (`308` = `220` đá chính + `88` dự bị vào sân). `91` chênh lệch phút theo quy ước (thường ±1 phút; dự bị vào sân cuối trận SofaScore tính cả bù giờ, ví dụ Fabio Carvalho 11' Sofa / 5' FPL, Jordan Henderson và Jamie Gittens 11' / 6', Lewis Koumas 12' / 5') — dữ liệu nhập giữ phút FPL. Tổng bàn của cầu thủ khớp tỉ số cả 10 trận (`0` phản lưới). Tổng chỉ số (FPL, mốc 20:01): `PLAYED=308`, `minutes=19,655`, `goals=33`, `assists=29`, `yellow_cards=42`, `red_cards=3` (Frank Onyeka — Coventry, Tyrone Mings — Aston Villa, Dan Burn — Newcastle), `own_goals=0`, `extra_rows=308`, `bonus=63`. Khớp mốc FPL ghi trong yêu cầu (`308` / `19,655` / `33` / `29` / `42` / `3` / `0`).

## 3. 4 hồ sơ tối thiểu mới tạo (theo quy tắc 23/11/2026)

Cả 4 có trong lineups SofaScore **và** là phần tử trên FPL (`bootstrap-static`, FPL ID do người dùng cung cấp và đã đối chiếu đội/vị trí), đã tìm theo tên trên toàn bộ `players` và không có hồ sơ trùng (Ben Robinson không phải Antonee Robinson `2000030086`/`19549` Fulham; Felix Scott không phải Alex Scott `2000030110`/`304853` Bournemouth hay Scott McTominay `903`; không có hồ sơ nào tên Ezenwata/Chizaram/Kindon). Số áo lấy từ CSV SofaScore, không trùng số áo đang dùng ở CLB. Nhóm vị trí theo FPL (`element_type`). FPL chưa có `birth_date` và `region` của cả 4 nên ngày sinh và quốc tịch để trống; không thêm vị trí Fantasy chi tiết, giá hay ảnh.

| player_id | Cầu thủ | CLB | Nhóm vị trí | Membership | Áo | Sofa | FPL | fc27_overall |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| `2000030284` | Chizaram Ezenwata | Chelsea FC `1000000061` | FWD | `[2026-12-30, NULL)` | `#62` | `1913027` | `693` | `64` — ước tính PremierHub: MAX(56, min OVR EA của Chelsea FC = 64) = 64 |
| `2000030285` | Ben Robinson | Hull City AFC `1000000322` | DEF | `[2026-12-29, NULL)` | `#52` | `2993859` | `692` | `60` — ước tính PremierHub: MAX(56, min OVR EA của Hull City AFC = 60) = 60 |
| `2000030286` | Ben Kindon | Sunderland AFC `1000000071` | DEF | `[2026-12-30, NULL)` | `#58` | `1798956` | `694` | `61` — ước tính PremierHub: MAX(56, min OVR EA của Sunderland AFC = 61) = 61 |
| `2000030287` | Felix Scott | Sunderland AFC `1000000071` | MID | `[2026-12-30, NULL)` | `#49` | `1899472` | `695` | `61` — ước tính PremierHub: MAX(56, min OVR EA của Sunderland AFC = 61) = 61 |

- **Felix Scott:** SofaScore ghi vị trí `F`, FPL ghi `MID` (`element_type=3`); dùng FPL theo yêu cầu.
- **Chizaram Ezenwata:** đá chính trận Ipswich–Chelsea (Sofa `STARTER`, rating `6.4`; FPL `79` phút). Membership mở từ ngày trận `2026-12-30` nên có trong đội hình và thống kê Chelsea. Ben Robinson, Ben Kindon, Felix Scott ngồi dự bị không vào sân (`DID_NOT_PLAY`).
- **OVR:** EA SPORTS FC 27 (`ea.com/games/ea-sports-fc/ratings`, tìm theo tên đầy đủ, họ và tên riêng; trang tìm kiếm đã thử lại với Callum Mills → `60` #88609) không có thẻ cơ bản của cả 4 nên dùng `MAX(56, min OVR EA thật của CLB)`; min CLB chỉ tính membership 2026 đang mở có OVR từ EA thật, loại các số ước tính trong `ovr-backfill-2026-11-25/`, `ovr-backfill-2026-12-22/` và `gw17-2026/estimated-ovr.csv`. Người giữ mức min (đã kiểm lại trên EA ngày 31/12): Chelsea — Teddy Sharman-Lowe (64, EA #257126); Hull — Cathal McCarthy (60, EA #79579); Sunderland — Jules Ahoka (61, EA #85425). Chi tiết: `estimated-ovr.csv` (`estimated=true` để thay khi EA ra thẻ).
- **File nhập:** `manual-memberships-current-2026-GW18.csv` (importer roster), `player-profiles-2026-GW18.csv` (importer `player-profiles`, chỉ thêm, `as-of=2026-12-31`, chạy với `--spring.main.web-application-type=none`). Đã cập nhật `backend/data/fpl-2026/player-map.csv` (4 dòng, FPL `692`–`695`) và `backend/data/sofascore-2026/player-map.csv` (11 dòng). `.\mvnw.cmd package` (chạy toàn bộ test trước khi đóng gói): **894 test, 0 lỗi, 4 skipped**.

## 4. Ngoại lệ đã xác nhận

- **5 cầu thủ `PLAYED` (1 phút FPL) không được SofaScore chấm (`confirmed-unrated.csv` — giữ `rating = NULL`, điểm Fantasy = 0):**
  - `1000560712` Ezri Konsa (`2000001013`, Arsenal, 1').
  - `1000560714` Giovanni Leoni (`2000030230`, Liverpool, 1').
  - `1000560715` Sven Botman (`2000030130`, Newcastle, 1').
  - `1000560717` Joshua Zirkzee (`2000006011`, Manchester United, 1').
  - `1000560717` Tyler Fletcher (`2000030236`, Manchester United, 1').
- **Lượt chọn Fantasy GW18 ngoài danh sách trận (`confirmed-not-registered.csv`):** `0` dòng (GW18 không có đội Fantasy nào đã chốt: `0` bản ghi `fantasy_entries` cho GW18).
- **Dữ liệu thiếu (`missing.csv`):** `0` dòng.

## 5. Thay đổi mã

- Không thay đổi mã trong repo. Jar local được đóng gói lại (`.\mvnw.cmd package`, gồm lượt test toàn bộ ở mục 3) để chứa `fpl-2026/player-map.csv` mới.
- Importer `player-profiles` không nằm trong danh sách lệnh tự thoát của `PremierHubApplication`, nên JVM không thoát sau khi in `PLAYER_PROFILES ...` (đã ghi xong). Script tạm ngoài repo chờ dòng kết quả rồi dừng đúng tiến trình java mà nó khởi chạy; không sửa mã.

## 6. Checkpoint kiểm tra và nhập dữ liệu

- **H2 mới dựng từ dump TiDB `pre-gw18` (2 lượt; bước hồ sơ chạy sau roster vì `run_import.sh` không có bước `player-profiles`):**
  - Lượt 1: `ROSTER rows=4 playersInserted=4 membershipsInserted=4 intervalsInserted=4`; `PLAYER_PROFILES rows=4 inserted=4`; `MATCH_STATS inserted=400`; `EXTRA_STATS inserted=308`; `LINEUPS clubs=20 clubChanges=20 verifiedFormations=260 fixtureChanges=40 players=400 playerChanges=400`; `EVIDENCE fixtures=10 fixture_changes=10 unrated_changes=5 absence_changes=0`; `SEASON_STATS throughGW=18 fixtures=180 matchRows=7199 seasonRows=620 updated=0 missingMinutes=0 missingGoals=0 missingAssists=0`. Bước evidence lần đầu dừng vì `sources.md` chưa có (importer cần tệp nguồn không rỗng, chỉ lưu đường dẫn); đã viết tệp này rồi chạy tiếp evidence + season.
  - Lượt 2 (idempotent): toàn bộ `inserted=0 / changes=0 / updated=0`.
  - Tổng mùa: `0` cầu thủ có tổng số trận/phút/bàn/kiến tạo trong `player_season_stats` (cộng các dòng theo CLB) lệch với `manual_fixture_player_stats` 2026.
- **Xác minh đích production trước khi ghi (`SELECT VERSION(), DATABASE(), @@tidb_enable_check_constraint`):** `8.0.11-TiDB-v8.5.3-serverless | defaultdb | 1`. Trước khi ghi: `manual_fixture_player_stats` `6,799` (GW1–GW17), `0` dòng GW18, extra `5,242`, `MAX(players.id) = 2000030283` (`1,005` cầu thủ), `0` `fantasy_entries` GW18, chưa có hồ sơ nào trong 4 tên mới. Không ghi vào Aiven.
- **Nhập production TiDB `defaultdb` (2 lượt, 31/12/2026 ~20:12–20:35):** lượt 1 khớp y hệt H2 lượt 1; lượt 2 toàn bộ `inserted=0 / changes=0 / updated=0` (`ROSTER playersInserted=0`, `PLAYER_PROFILES inserted=0`, `MATCH_STATS inserted=0`, `EXTRA_STATS inserted=0`, `LINEUPS clubChanges=0 fixtureChanges=0 playerChanges=0`, `EVIDENCE fixture_changes=0 unrated_changes=0 absence_changes=0`, `SEASON_STATS updated=0`). Đọc lại TiDB: GW18 `400` dòng (`308` PLAYED, `92` DID_NOT_PLAY, `303` có rating, `19,655` phút, `33` bàn, `29` kiến tạo, `42` vàng, `3` đỏ), `308` dòng chỉ số mở rộng; tổng `manual_fixture_player_stats` `7,199` (= `6,799` + `400`), `manual_fixture_player_extra_stats` `5,550` (= `5,242` + `308`), `MAX(players.id) = 2000030287` (`1,009` cầu thủ). 4 hồ sơ mới có `player_season_profiles` (số áo, OVR như mục 3), `player_season_stats` (nhóm vị trí) và membership mở từ ngày trận.
- **Đối chiếu API production sau nhập (`https://prismaxi.vercel.app`, ~20:20–20:30):**
  - `GET /api/matches?season=2026&matchweek=18`: `10/10` `FINISHED`, `hasManualStats=true`; `GET /api/matches/{id}/details?season=2026` cho cả 10 trận: tập `playerId` khớp CSV (`40/40` mỗi trận, không thừa), `evidenceStatus=MANUAL_VERIFIED`, `dataStatus=CONFIRMED`. Ipswich–Chelsea: Chizaram Ezenwata (`2000030284`) trong `awayLineup` là `STARTER`, `ST`, 79 phút, rating `6.40`.
  - `GET /api/standings?season=2026`: `20` CLB, tất cả `played=18`. `GET /api/players?season=2026`: `591` cầu thủ (`587` + `4`).
  - **Bàn thắng không bị cộng hai lần:** bàn/kiến tạo của từng cầu thủ trên `GET /api/players?season=2026` (`591` người), cộng `players[]` của `GET /api/clubs/{id}/statistics?season=2026` cho cả 20 CLB (`recordedMatches=18`) và `GET /api/players/{id}?season=2026` của `48` cầu thủ có bàn/kiến tạo GW18 đều khớp tổng `manual_fixture_player_stats` 2026 đọc từ TiDB (`0` lệch; trang CLB `489` bàn = DB `489`). Danh sách cầu thủ có `488` bàn vì Liam Millar (`2000020013`, Hull, 1 bàn GW2) không còn membership mở, có từ trước. Bản đang chạy: `origin/main` = `00d53fe` (gồm `9b0ab68`, push 31/12 19:54); API không trả mã phiên bản nên không xác định được Render đã deploy commit nào. Vì GW18 đã có số liệu chính thức nên kết quả khớp DB ở cả bản trước lẫn sau `9b0ab68`.
  - `GET /api/fantasy/2026/team-of-week?gameweek=18`: `status=COMPLETE`, `4-3-3`, `totalRating=94.8`, `playedCount=308`, `ratedCount=303`, `excludedNullRatings=5`, `completedFixtures=10`, `recordedFixtures=10`, `missingSlots=[]`, `conflicts=[]`; 11 ID khác nhau: GK Alisson Becker (`2000003001`, 8.3); LB James Justin (`2000014004`, 7.9); LCB Nico Elvedi (`2000020080`, 8.6); RCB Sepp van den Berg (`2000030158`, 8.4); RB Dominik Szoboszlai (`2000003008`, 7.9); LCM Trey Nyoni (`2000003021`, 9.3); CM Moisés Caicedo (`2000005018`, 9.5); RCM Anton Stach (`2000014001`, 9.2); LW Florian Wirtz (`2000003007`, 9.3); ST Marcus Rashford (`2000006009`, 8.2); RW Jaidon Anthony (`2000030010`, 8.2). GW17 giữ `92.7`.
  - `GET /api/fantasy/2026/worst-of-week?gameweek=18`: `status=COMPLETE`, `4-3-3`, `totalRating=63.1`, `candidateCount=216`, `missingSlots=[]`, `conflicts=[]`.
  - `GET /api/fantasy/2026/gameweeks/18`: `status=AWAITING_RESULTS`, `canEdit=false`, `recommendedGameweek=19`. Readiness ADMIN chưa đọc được (cần đăng nhập ADMIN). Không tự công bố/commit/push/deploy.
