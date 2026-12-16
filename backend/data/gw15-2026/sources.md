# Thu thập GW15 mùa 2026/27 — 10/10 trận FINISHED (16/12/2026, TiDB Cloud Starter)

## 1. Xác minh đích DB, nguồn và trạng thái FPL lúc thu thập

- **Thời điểm thu thập chốt:** 16/12/2026 ~16:03 giờ Việt Nam (16/12/2026 09:03 UTC).
- **Xác minh đích production trước khi ghi (`SELECT VERSION(), DATABASE(), @@tidb_enable_check_constraint`):**
  - `VERSION() = 8.0.11-TiDB-v8.5.3-serverless`, `DATABASE() = defaultdb`, `@@tidb_enable_check_constraint = 1`. Tuyệt đối không ghi vào Aiven.
  - Lưu ý TiDB phát hiện khi nhập `FANTASY_EVIDENCE` (`SERIALIZABLE` isolation): đã bật `SET GLOBAL tidb_skip_isolation_level_check = 1` và xác nhận `@@tidb_skip_isolation_level_check = 1` trong phiên mới.
- **Backup TiDB trước khi nhập (`backend/scripts/backup-tidb.ps1 -Label pre-gw15`):**
  - `D:\File Jva\PrismaXI-secrets\backups\tidb\pre-gw15-20261216-160426\tidb-pre-gw15-20261216-160426.sql` (`4,112,909` bytes, `58` bảng, SHA-256 `a91d6d56cb62711dd72872a7d7485fe51eb47402f735d5ac9a41a29b47fb484f`).
- **FPL API (`bootstrap-static/`, `fixtures/?event=15`, `event/15/live/`):** cả **`10/10` trận** đều đã chốt `finished = true`, `data_checked = true` (`fpl_status = FINISHED` trong `fpl/fixture-map.csv`).
- **Đội hình & rating SofaScore:** `SofaScore lineups (trình duyệt người dùng, xuất CSV 15/12/2026)` — tệp nguyên gốc lưu tại `backend/data/gw15-2026/gw15-sofascore-ratings.csv` (`10` trận, `400` dòng, `296` dòng có rating).

## 2. Danh sách 10 trận GW15

| Fixture ID | FPL ID | Sofa Event ID | Trận đấu | Ngày UTC | Tỉ số | Sơ đồ (Home / Away) | PLAYED (Rated / Unrated) | DNP |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| `1000560691` | `145` | `16363714` | Fulham FC vs Brentford FC | 2026-12-12 | 0–2 | `4-2-3-1` / `4-2-3-1` | 32 (31 / 1) | 8 |
| `1000560686` | `147` | `16363716` | Ipswich Town FC vs Newcastle United FC | 2026-12-12 | 0–3 | `3-4-2-1` / `4-2-3-1` | 32 (29 / 3) | 8 |
| `1000560690` | `148` | `16363717` | Liverpool FC vs Leeds United FC | 2026-12-12 | 0–0 | `4-2-3-1` / `3-4-2-1` | 27 (27 / 0) | 13 |
| `1000560689` | `149` | `16363719` | Manchester City FC vs Chelsea FC | 2026-12-12 | 3–3 | `4-2-3-1` / `4-2-3-1` | 28 (28 / 0) | 12 |
| `1000560688` | `141` | `16363709` | Arsenal FC vs AFC Bournemouth | 2026-12-13 | 4–1 | `4-2-3-1` / `4-2-3-1` | 32 (31 / 1) | 8 |
| `1000560685` | `142` | `16363710` | Brighton & Hove Albion FC vs Everton FC | 2026-12-13 | 2–1 | `4-2-3-1` / `4-2-3-1` | 31 (30 / 1) | 9 |
| `1000560682` | `150` | `16363720` | Sunderland AFC vs Nottingham Forest FC | 2026-12-13 | 2–2 | `3-4-2-1` / `3-4-2-1` | 28 (28 / 0) | 12 |
| `1000560687` | `143` | `16363712` | Coventry City FC vs Aston Villa FC | 2026-12-13 | 0–6 | `3-4-2-1` / `4-2-3-1` | 31 (30 / 1) | 9 |
| `1000560683` | `144` | `16363713` | Crystal Palace FC vs Manchester United FC | 2026-12-13 | 2–1 | `3-4-2-1` / `4-2-3-1` | 30 (30 / 0) | 10 |
| `1000560684` | `146` | `17371068` | Hull City AFC vs Tottenham Hotspur FC | 2026-12-14 | 2–0 | `5-3-2` / `4-2-3-1` | 32 (32 / 0) | 8 |

- **Tổng GW15:** `400` dòng (`303` `PLAYED` gồm `296` có rating và `7` `UNRATED` đã xác nhận; `97` `DID_NOT_PLAY`).
- **Ánh xạ SofaScore (`backend/data/sofascore-2026/player-map.csv`):** `376` khớp qua `sofa_player_id`, `24` ghép mới (`20` cũ + `4` mới) → tổng `450` cầu thủ; `0` không khớp/mơ hồ.
- **Đối chiếu SofaScore ↔ FPL:** `0` lệch vai trò, `0` cầu thủ FPL có phút bị thiếu, `0` thẻ trên ghế dự bị; `90` chênh lệch phút theo quy ước (dữ liệu nhập giữ phút FPL). Tổng chỉ số khớp 100%: `minutes=19,728`, `goals=31`, `assists=31`, `yellow_cards=43`, `red_cards=0`, `extra_rows=303`, `bonus=61`, `bps=3,778`.

## 3. 4 hồ sơ tối thiểu mới tạo (theo quy tắc 23/11/2026)

- **Dan Casey** (`2000030272`, Fulham FC `1000000063`, `MIDFIELDER`, `[2026-12-12, NULL)`, `#47`, Sofa `1899737`, FPL `680`).
- **Afner Cá** (`2000030273`, Newcastle United FC `1000000067`, `FORWARD`, `[2026-12-12, NULL)`, `#54`, Sofa `2338529`, FPL `681` `Afner Bernardinho Cá`).
- **Mor Talla Ndiaye** (`2000030274`, Liverpool FC `1000000064`, `DEFENDER`, `[2026-12-12, NULL)`, `#75`, Sofa `2169894`, FPL `682` `Talla Ndiaye`).
- **Daniel Armer** (`2000030275`, Manchester United FC `1000000066`, `DEFENDER`, `[2026-12-13, NULL)`, `#57`, Sofa `1545160`, FPL `683`).
- File nhập: `backend/data/gw15-2026/manual-memberships-current-2026-GW15.csv`; đã cập nhật `backend/data/fpl-2026/player-map.csv` đủ 6 cột và chạy `FplMappingReaderTest` (**4/4 PASS**).

## 4. Ngoại lệ đã xác nhận

- **7 cầu thủ `PLAYED` không được SofaScore chấm (`confirmed-unrated.csv` — giữ `rating = NULL`, điểm Fantasy = 0):**
  - `1000560691` Brentford FC: Fabio Carvalho (`153066`, `SUB_USED`, 3').
  - `1000560686` Ipswich Town FC: Marcelino Núñez (`2000011005`, `SUB_USED`, 2'); Newcastle United FC: Sven Botman (`2000030130`, `SUB_USED`, 2'), Yoane Wissa (`2000030072`, `SUB_USED`, 2').
  - `1000560688` Arsenal FC: Myles Lewis-Skelly (`2000001024`, `SUB_USED`, 1').
  - `1000560685` Brighton & Hove Albion FC: Michael Svoboda (`2000030120`, `SUB_USED`, 1').
  - `1000560687` Aston Villa FC: Leon Goretzka (`2000030149`, `STARTER`, 7').
- **Lượt chọn Fantasy GW15 ngoài danh sách trận (`confirmed-not-registered.csv`):** `0` dòng (`0` lượt chốt đội cho GW15).

## 5. Checkpoint kiểm tra và nhập dữ liệu

- **Thử nghiệm H2 mới từ dump TiDB `pre-gw15` (2 lượt):**
  - Lượt 1: `ROSTER rows=4 playersInserted=4 membershipsInserted=4 intervalsInserted=4`; `MATCH_STATS inserted=400`; `EXTRA_STATS inserted=303`; `LINEUPS clubs=20 clubChanges=20 verifiedFormations=200 fixtureChanges=40 players=400 playerChanges=400`; `EVIDENCE fixtures=10 fixture_changes=10 unrated_changes=7 absence_changes=0`; `SEASON_STATS throughGW=15 fixtures=150 matchRows=6000 seasonRows=608 updated=0 missing=0`.
  - Lượt 2 (idempotent): toàn bộ `inserted=0 / changes=0 / updated=0`.
- **Nhập production TiDB `defaultdb` (2 lượt):**
  - Lượt 1: khớp y hệt H2 (`ROSTER=4`, `MATCH_STATS=400`, `EXTRA_STATS=303`, `LINEUPS=400/200`, `EVIDENCE=10/7`, `SEASON_STATS throughGW=15 fixtures=150 matchRows=6000 seasonRows=608 updated=0`).
  - Lượt 2 (idempotent): toàn bộ `inserted=0 / changes=0 / updated=0`.
- **Đối chiếu API production sau nhập (`https://prismaxi.vercel.app`):**
  - `GET /api/matches?season=2026&matchweek=15`: `10/10` `FINISHED`, `hasManualStats=true`; `GET /api/matches/1000560686/details?season=2026`: `20/20` cầu thủ.
  - `GET /api/standings?season=2026`: `20` CLB, tất cả `played=15`.
  - `GET /api/players?season=2026`: `579` cầu thủ (`+4` hồ sơ mới).
  - `GET /api/fantasy/2026/team-of-week?gameweek=15`: `status=COMPLETE`, `4-3-3`, `totalRating=95.3`, `playedCount=303`, `ratedCount=296`, `excludedNullRatings=7`, `excludedMissingPositions=0`, `missingSlots=[]`, `conflicts=[]`.
    - 11 cầu thủ: `GK` James Trafford (`2000014002`, Leeds, `9.9`), `LB` Ian Maatsen (`2000030064`, Aston Villa, `8.1`), `LCB` Dan Burn (`18961`, Newcastle, `8.2`), `RCB` Luka Vušković (`2000030046`, Brighton, `8.5`), `RB` Trai Hume (`2000020035`, Sunderland, `7.7`), `LCM` Martin Odegaard (`2000001008`, Arsenal, `8.8`), `CM` Declan Rice (`2000001023`, Arsenal, `8.9`), `RCM` Johan Manzambi (`2000030146`, Aston Villa, `8.7`), `LW` Florian Wirtz (`2000003007`, Liverpool, `8.8`), `ST` Matias Fernandez-Pardo (`2000030238`, Newcastle, `8.9`), `RW` Alysson (`2000030062`, Aston Villa, `8.8`).
  - `GET /api/fantasy/2026/worst-of-week?gameweek=15`: `status=COMPLETE`, `4-3-3`, `totalRating=63.2`, `candidateCount=217`, `missingSlots=[]`, `conflicts=[]`.
  - `GET /api/fantasy/2026/gameweeks/15`: `recommendedGameweek=16`, `status=PUBLISHED` (`0` lượt chốt đội). Không tự công bố/commit/push/deploy.
