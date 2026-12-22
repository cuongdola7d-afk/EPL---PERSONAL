# Bổ sung OVR FC 27 cho hồ sơ tối thiểu mùa 2026 (22/12/2026)

## 1. Phạm vi

- 12 cầu thủ mùa 2026 có membership đang mở nhưng **chưa có dòng `player_season_profiles`** (`fc27Overall = NULL`), đều là hồ sơ tối thiểu tạo từ GW13–GW16.
- Kiểm trên EA SPORTS FC 27 (`https://www.ea.com/games/ea-sports-fc/ratings?search=<tên>`) ngày 22/12/2026, đối chiếu tên, CLB và ngày sinh (ngày sinh lấy từ FPL `bootstrap-static`, trường `birth_date`). Không dùng nguồn OVR bên thứ ba.
- **Luke Chambers** (`2000030270`, Liverpool FC) **có thẻ EA thật**: OVR `66`, EA `#271976`, Liverpool, sinh `2004-06-24` (khớp FPL `678`). Nhập OVR thật, `estimated=false` (chủ dự án duyệt 22/12/2026).
- **11 cầu thủ còn lại không có thẻ EA FC 27.** Trùng tên đã loại trừ bằng ngày sinh: EA `Dan Casey` (#237470, Wycombe, sinh 1997) khác Dan Casey của Fulham (sinh 2007-08-30); EA `Mor Ndiaye` (#270885, Pogoń Szczecin, sinh 2000) khác Mor Talla Ndiaye của Liverpool (sinh 2008-01-06); EA `Jordan Pickford` khác George Pickford.

## 2. Quy tắc và mốc từng CLB (quy tắc 25/11/2026)

`fc27_overall = MAX(56, min OVR EA thật của CLB)`, tính trên cầu thủ có membership đang mở (`end_date IS NULL`) mùa 2026 ở CLB hiện tại. Loại khỏi mốc: Max Dowman `72`, 13 OVR `USER_PROVIDED_2026-10-02/03` (`player-data-*-2026-10-03/roster-status.csv`), 7 OVR ước tính của `ovr-backfill-2026-11-25/estimated-ovr.csv`. Người giữ mốc thấp nhất còn lại của mỗi CLB được đối chiếu lại trực tiếp trên EA (khớp tên, OVR, ngày sinh).

- **Manchester United FC:** Bendito Mantato (`2000030235`) có `fc27_overall = 62` trong DB nhưng **không tìm thấy trên EA FC 27**, nên không dùng làm mốc; mốc là Jack Fletcher `63`. Nguồn số 62: xem mục 5.
- **Sunderland AFC:** mốc Jules Ahoka `61` là thẻ EA thật của chính cầu thủ (sinh `2006-05-08` khớp) nhưng EA vẫn gắn nhãn CLB cũ Royal Antwerp FC; không đổi membership theo nhãn EA.
- Đối chiếu thêm `player-profile-updates-2026-10-02.csv` (12 OVR người dùng bổ sung 02/10): chỉ Jayden Danns (Liverpool, 63) và `2000030240` (Newcastle, 62) thuộc CLB mục tiêu, đều không thấp hơn mốc EA thật; mốc không đổi.

## 3. Trường hồ sơ và nguồn

| Trường | Nguồn | Ghi chú |
|---|---|---|
| `fc27_overall` | EA FC 27 (Chambers) / quy tắc mục 2 (11 người) | |
| `nationality` | FPL `bootstrap-static` trường `region`, quy đổi tên bằng `https://fantasy.premierleague.com/api/regions/` | Đối chiếu 570 hồ sơ cũ có FPL map: 549 khớp tên; lệch chủ yếu do cách viết (DR Congo, Czechia, Bosnia and Herzegovina) và không áp dụng cho 6 nước ở đây. |
| `birth_date` | FPL `bootstrap-static` trường `birth_date` | Chambers khớp thêm với EA (`6/24/2004`). |
| `preferred_foot` | Chỉ Chambers: EA `preferredFoot = 2` → `LEFT` | Mã EA kiểm bằng hồ sơ đã có: Van Dijk, Rice, Bradley = 1 = `RIGHT`; Saka = 2 = `LEFT` (khớp DB). FPL không có trường này → 11 người `NULL`. |
| `height_cm` | Không có nguồn | EA trả `height` rỗng; FPL không có trường → `NULL`. |
| `shirt_number` | Không có nguồn | FPL `squad_number = null` cho cả 12; EA không có → `NULL`. |

| `player_id` | Cầu thủ | CLB | FPL | Quốc tịch | Ngày sinh | Chân | Cao | Số áo | OVR | `estimated` | Cầu thủ làm mốc (EA thật) |
|---:|---|---|---:|---|---|---|---|---|---:|---|---|
| `2000030267` | Tom Proctor | Sunderland AFC | 675 | England | 2009-06-19 | NULL | NULL | NULL | 61 | `true` | Jules Ahoka (61, EA #85425) |
| `2000030268` | George Pickford | Everton FC | 676 | England | 2007-02-06 | NULL | NULL | NULL | 64 | `true` | Tom King (64, EA #225650) |
| `2000030269` | Jenson Jones | Sunderland AFC | 677 | England | 2006-06-26 | NULL | NULL | NULL | 61 | `true` | Jules Ahoka (61, EA #85425) |
| `2000030270` | Luke Chambers | Liverpool FC | 678 | England | 2004-06-24 | LEFT | NULL | NULL | 66 | `false` | — (thẻ EA thật #271976) |
| `2000030271` | Grady McDonnell | Nottingham Forest FC | 679 | Ireland | 2008-02-17 | NULL | NULL | NULL | 68 | `true` | Steven Benda (68, EA #241076) |
| `2000030272` | Dan Casey | Fulham FC | 680 | England | 2007-08-30 | NULL | NULL | NULL | 62 | `true` | Jonah Kusi-Asare (62, EA #278578) |
| `2000030273` | Afner Cá | Newcastle United FC | 681 | Guinea-Bissau | 2007-07-08 | NULL | NULL | NULL | 62 | `true` | Mark Gillespie (62, EA #198039) |
| `2000030274` | Mor Talla Ndiaye | Liverpool FC | 682 | Senegal | 2008-01-06 | NULL | NULL | NULL | 61 | `true` | Harvey Davies (61, EA #271977) |
| `2000030275` | Daniel Armer | Manchester United FC | 683 | Scotland | 2007-10-23 | NULL | NULL | NULL | 63 | `true` | Jack Fletcher (63, EA #75439) |
| `2000030276` | Jack Whittaker | Sunderland AFC | 685 | England | 2006-10-14 | NULL | NULL | NULL | 61 | `true` | Jules Ahoka (61, EA #85425) |
| `2000030277` | Lucca Benetton | Crystal Palace FC | 686 | England | 2010-08-08 | NULL | NULL | NULL | 62 | `true` | Joél Drakes-Thomas (62, EA #82815) |
| `2000030278` | Reece Munro | Manchester United FC | 684 | Wales | 2006-12-16 | NULL | NULL | NULL | 63 | `true` | Jack Fletcher (63, EA #75439) |

Ghi chú dòng ước tính: `ước tính PremierHub: MAX(56, min OVR EA của <CLB> = X) = Y`, chi tiết từng dòng trong `estimated-ovr.csv`.

## 4. Cách nhập

- `players.csv` theo header 8 cột của `PlayerProfileImporter`; ô trống là SQL `NULL`, không phải 0. Importer chỉ **thêm** dòng hồ sơ mới, không sửa dòng đã có; cả 12 người chưa có dòng hồ sơ.
- Importer không cập nhật dòng đã có, nên sau này muốn bổ sung chiều cao/chân thuận/số áo (hoặc thay OVR ước tính khi EA ra thẻ) sẽ cần cơ chế cập nhật riêng.
- Lệnh (từ `backend/`): `--spring.sql.init.mode=never --spring.main.web-application-type=none --premierhub.player-profiles.enabled=true --premierhub.player-profiles.file=data/ovr-backfill-2026-12-22/players.csv --premierhub.player-profiles.as-of=2026-12-22` (production thêm `--spring.profiles.active=prod --premierhub.auth-proxy.enabled=false`). `PlayerProfileCommand` không tự thoát nên bắt buộc `--spring.main.web-application-type=none`.

## 5. Bendito Mantato — nguồn OVR 62 (chỉ đọc, không sửa)

- `manchester-united-profiles-2026-10-02/sources.md`: "no official FC 27 base player profile found on EA ratings site, so Overall is blank".
- Commit `49cab9d` (02/10/2026, "add: missing player fields") thêm `player-profile-updates-2026-10-02.csv` dòng `2000030235,1000000066,fc27_overall,62` và `player-profiles-2026-10-02-missing-fields.txt` ghi `fc27_overall = 62` với chú thích "Giá trị sau dấu = do người dùng bổ sung ngày 02/10/2026 và đã cập nhật vào MySQL".
- `player-data-production-2026-10-04/profiles-final.csv` mang theo `62`; `docs/fantasy-lineup-validation-2026.md`: "API hiện trả Mantato 62 nên dùng đúng 62".
- DB: `player_season_profiles` không có cột nguồn. Mantato không nằm trong `roster-status.csv` (13 dòng `USER_PROVIDED`).
- Kết luận: 62 là **giá trị người dùng cung cấp 02/10/2026**, không phải OVR EA đã xác minh. Không sửa.

## 6. Checkpoint

- Dump TiDB `pre-ovr-1222-20261222-190328` (`4,391,393` bytes, `58` bảng, SHA-256 `3694f86d954f1d8c1e3007b20b8c2a812b12cc12d8fb6264059552049de46c5b`; chụp sau khi nhập GW16).
- H2 dựng sạch lại từ dump trên (22/12/2026, bản 12 dòng):
  - Lượt 1: `PLAYER_PROFILES season=2026 asOf=2026-12-22 rows=12 inserted=12`. Lượt 2: `rows=12 inserted=0`, ảnh chụp bảng sau lượt 2 trùng byte với lượt 1.
  - `player_season_profiles` mùa 2026: `570` → `582`; 570 dòng cũ giống hệt (hash `ffe9afb7668371e4` trước/sau); tổng `fc27_overall` `43,250` → `44,004` (+`754`).
- TiDB production: `SELECT VERSION(), DATABASE(), @@tidb_enable_check_constraint` = `8.0.11-TiDB-v8.5.3-serverless | defaultdb | 1`.
  - Trước nhập: 570 dòng, hash 570 dòng cũ `ffe9afb7668371e4` (trùng H2).
  - Lượt 1: `rows=12 inserted=12`; lượt 2: `rows=12 inserted=0`. 570 dòng cũ không đổi; 582 dòng, tổng OVR `44,004`.
- `GET https://epl-personal.onrender.com/api/players?season=2026`: HTTP 200, `582` cầu thủ, `0` người `fc27Overall = NULL`; 12 người trả đúng OVR/quốc tịch/ngày sinh như bảng.
- Không commit, push, deploy; không công bố Fantasy.
