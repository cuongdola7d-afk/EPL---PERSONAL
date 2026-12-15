# Quy trình thu thập Gameweek PrismaXI — mùa 2026/27

Áp dụng bắt buộc khi người dùng nhắn “Tổng hợp GW N mùa 2026/27”, “thu thập Gameweek…” hoặc tương đương. Một yêu cầu như vậy cho phép chuẩn bị, kiểm tra và nhập production dữ liệu **đã xác minh** của các fixture FINISHED theo quy trình dưới đây; không cần chờ yêu cầu “nhập SQL” riêng. Không tự chạy định kỳ, mở GW, công bố/tái công bố Fantasy, commit, push hoặc deploy. Chỉ xử lý Premier League `league_id=39`, mùa 2026/27 (`season=2026` trong CSV/API, `season_year=2026` trong SQL). Không sửa mùa 2024/25, snapshot đội Fantasy, deadline hoặc rosterAsOf.

Mục tiêu vận hành từ 21/10/2026: người dùng gửi ảnh rating/danh sách trận cuối đủ 10 trận và yêu cầu thu thập thì tự hoàn thành đến readiness, để ADMIN chỉ còn công bố. Không dừng ở CSV hoặc nhập thống kê. Tự xử lý dự bị không vào sân, người ngoài danh sách và PLAYED được xác nhận không chấm bằng căn cứ đúng fixture/player; chỉ hỏi bổ sung khi thiếu nguồn, không đọc được ảnh, danh tính/membership chưa xác định hoặc trận chưa FINISHED. Không báo ready khi những điều kiện này chưa đạt.

## Quy trình mỗi vòng (tóm tắt)

- **A. Tự động:**
  - auto-sync lịch và tỉ số (`football-data.org`);
  - tỉ số live (FPL);
  - số liệu tạm FPL (`FplProvisionalSync`) khoảng 100 phút sau giờ đá.
- **B. Mỗi trận:**
  - người dùng gửi 2 ảnh SofaScore (sơ đồ + điểm đánh giá, danh sách thay người/dự bị);
  - kiểm tra `fixtures/?event=N` trên FPL đã `finished=true` (nếu mới `finished_provisional` thì **không nhập**, báo lại cho người dùng và chờ — trong lúc chờ web đã có số liệu tạm từ `FplProvisionalSync`);
  - lấy FPL, ghép ảnh, tạo hồ sơ tối thiểu nếu thiếu theo quy tắc 23/11/2026; ghi trạng thái FPL lúc lấy vào `sources.md` và báo cáo;
  - tạo H2 thử nghiệm **từ dump TiDB mới nhất** (không dùng lại file H2 cũ), chạy nhập H2 rồi production TiDB (`defaultdb`, kiểm tra `SELECT VERSION()` có `TiDB` trước khi ghi) 2 lượt (không cần backup TiDB với nhập vòng thường);
  - nếu có sửa bất kỳ file nào trong `backend/data/` được đóng gói vào JAR (`fpl-2026/player-map.csv`, `team-map.csv`, `match-lineups-2026-10-04/{clubs,players}.csv`), **bắt buộc** chạy `.\mvnw.cmd test` (hoặc ít nhất `.\mvnw.cmd -Dtest=FplMappingReaderTest test`) từ `backend/` trước khi báo xong;
  - kiểm tra web thật;
  - người dùng tự commit và push (không cần deploy nếu chỉ có dữ liệu).
- **C. Chốt vòng:** đủ 10 trận thì kiểm tra tổng mùa, Đội hình tiêu biểu và readiness; người dùng tự công bố Fantasy bằng tài khoản ADMIN.

## 1. Bắt đầu từ phần còn lại của vòng được giao

1. Đọc checkpoint và file đã có của đúng GW; kiểm tra Git và dữ liệu liên quan. Nếu vòng đã hoàn thành, chỉ báo trạng thái hoặc xử lý phần người dùng yêu cầu bổ sung. Không thu thập lại GW đã xong, không kiểm kê toàn database.
2. Lấy đúng 10 fixture của GW từ API PremierHub và đối chiếu database/provider. Dùng ID nội bộ `fixtures.id`, không nhầm với `football_data_fixtures.provider_id`; ánh xạ bằng `football_data_fixtures.fixture_id`. Giữ thời điểm UTC đầy đủ từ `utcDate`/`kickoff_utc`, không tự thêm giờ vào ngày không có giờ. Nếu API chưa trả đủ 10, báo thiếu/mapping sai trước khi kết luận vòng đủ; không bịa fixture.
3. Chuẩn bị dữ liệu mùa đầy đủ cho mã đồng bộ football-data.org hiện có; sau khi xác minh đích và backup ở mục 6, chạy sync để cập nhật lịch, trạng thái, tỉ số và BXH, rồi đọc lại database/API và xác nhận mapping `fixture_id` từng trận. Không đưa JSON một GW vào batch yêu cầu 20 CLB/380 fixture/20 dòng BXH. Trận chưa đá hoặc chưa được provider xác nhận xong phải giữ trạng thái tương ứng, không tự đổi thành `FINISHED`.
4. **Điều kiện bắt đầu thu thập (chốt ngày 24/11/2026 — chỉ nhập khi FPL đã chốt `finished=true`):** trước khi nhập, luôn kiểm tra `fixtures/?event=N` trên FPL. Trận phải đạt `FINISHED` trên football-data.org **và** `finished=true` trên FPL API. Trận nào mới ở trạng thái `finished_provisional=true` (chưa `finished=true`) thì **không nhập**: báo lại cho người dùng và chờ (trong lúc chờ, web đã có số liệu tạm từ job `FplProvisionalSync`). Luôn ghi rõ trạng thái FPL lúc lấy vào `sources.md` và báo cáo (xem [fpl-collection-2026.md](fpl-collection-2026.md)). Xử lý cả hai đội của **mọi fixture đủ điều kiện** trong GW. Ghi trận hoãn, chưa kết thúc hoặc chưa chốt FPL vào danh sách chờ trong `sources.md` và `missing.csv`. Không để trận chờ ngăn phần độc lập của các trận đã chốt.
5. Có thể chia nội bộ thành batch 5 trận nhưng phải tiếp tục hết danh sách FINISHED, không dừng ở batch đầu. Lấy đúng danh sách trận và cầu thủ thực tế, không ép 10 trận đã xong hoặc 40 người/trận.

Khi cần đọc database, chỉ truy vấn đúng GW/fixture/player liên quan. Ví dụ SQL chỉ đọc, thay `6` bằng GW được giao:

```sql
SELECT f.id, f.gameweek, f.home_club_id, f.away_club_id,
       f.match_date, f.status, f.home_goals, f.away_goals,
       d.provider_id, d.kickoff_utc
FROM fixtures f
LEFT JOIN football_data_fixtures d ON d.fixture_id=f.id
WHERE f.league_id=39 AND f.season_year=2026 AND f.gameweek=6
ORDER BY f.id;
```

Importer membership dùng `fixtures.match_date`, không dùng ngày hiện tại hoặc ngày Việt Nam của giao diện để tự sửa khoảng membership.

## 2. Nguồn và roster

| Dữ liệu | Nguồn được dùng |
| --- | --- |
| Lịch, thời điểm UTC, trạng thái, tỉ số, BXH | football-data.org; tận dụng dữ liệu/cache đã có |
| Phút, bàn thắng, kiến tạo, thẻ vàng, thẻ đỏ | GW1–GW10: StatMuse (đã chốt, không nhập lại). Từ GW11: FPL API qua collector, xem [fpl-collection-2026.md](fpl-collection-2026.md); giữ thông tin chưa xác minh là trống |
| Chỉ số mở rộng (xG, xA, tắc bóng, cứu thua, BPS…) | FPL API, bảng `manual_fixture_player_extra_stats` |
| Rating | SofaScore do người dùng gửi ảnh hoặc bảng; không tự tìm rating, không dùng nguồn khác hoặc OVR |
| Đá chính, dự bị, người vào thay, sơ đồ thực tế, vị trí trận | Bằng chứng đã có hoặc ảnh Lineups người dùng cung cấp |

Ghi URL **nếu nguồn có URL**, hoặc tham chiếu ảnh/bảng người dùng gửi, ngày kiểm tra và phạm vi nguồn theo fixture/CLB trong `sources.md`. Ảnh Lineups là bằng chứng hợp lệ; không yêu cầu hay bịa URL SofaScore khi nguồn là ảnh. Không suy ra đá chính từ rating, phút, eligiblePositions hay sơ đồ thường dùng. Giữ sơ đồ mặc định do người dùng chốt; không biến nó thành sơ đồ trận đã xác minh. Cần đủ danh sách trận của cả hai đội, 11 người đá chính không trùng ID mỗi đội, dự bị vào sân và dự bị không vào sân, sơ đồ/vị trí cần để dựng sân, cùng phút/bàn/kiến tạo/thẻ và chỉ số mở rộng (từ GW11 thu thập bằng FPL collector rồi ghép ảnh rating SofaScore theo [fpl-collection-2026.md](fpl-collection-2026.md); GW1–GW10 giữ nguyên số liệu cơ bản StatMuse, không nhập lại).

Đối chiếu `player_id`, membership tại ngày trận và roster hiện đang hiển thị. Khi có căn cứ CLB/ngày bắt đầu, dùng importer membership hiện có xử lý khoảng cũ và thêm khoảng hiện hành `end_date` trống cho người xác nhận còn thuộc CLB; kiểm tra không chồng lấn, không đổi ID và không tự kéo dài từ đầu mùa hoặc chỉ thêm một ngày của GW. Nếu chưa có căn cứ ngày bắt đầu/CLB hoặc nghi ngờ có nhiều ID có thể khớp, ghi tên, fixture, CLB và phần cần xác nhận rồi dừng hỏi; không âm thầm bỏ người, đặt ID/ngày giả. Lịch sử trận phải dựa trên membership **tại ngày trận**, không phụ thuộc roster hiện tại.

**Quyết định thường trực ngày 23/11/2026 — Tự tạo hồ sơ tối thiểu:** được **tự tạo hồ sơ tối thiểu không cần hỏi** khi cầu thủ chưa có trong database, nếu thỏa đủ các điều kiện sau:
- Cầu thủ có trong ảnh đội hình SofaScore **và** có trên FPL (`bootstrap-static`).
- Đã kiểm tra không trùng người với hồ sơ cũ (đối chiếu tên, CLB cũ/mới, FPL element). Nếu nghi trùng thì **dừng và hỏi**.
- Chỉ tạo thông tin tối thiểu: `players`, nhóm vị trí mùa trong `player_season_stats` (`GOALKEEPER`/`DEFENDER`/`MIDFIELDER`/`FORWARD`), và `manual_player_memberships`. **Không** thêm OVR, vị trí Fantasy chi tiết (`player_specific_positions`/`player_eligible_positions`), giá hay ảnh.
- Ghi rõ lý do, ID mới và nguồn vào `sources.md` của vòng, đồng thời liệt kê trong báo cáo.

Chỉ bổ sung hồ sơ đầy đủ, OVR và vị trí Fantasy chi tiết của người mới khi được yêu cầu. Giữ mọi ngoại lệ người dùng đã xác nhận, dẫn lại bằng chứng thay vì yêu cầu xác nhận lại.

## 3. Một thư mục và một CSV thống kê cuối cho mỗi GW

Quy ước cho vòng mới, ví dụ `backend/data/gw11-2026/`:

```text
gw11-2026/
├── manual-match-stats-2026-GW11.csv
├── sources.md
├── missing.csv
├── confirmed-unrated.csv          # Khi có người đã được xác nhận SofaScore không chấm; không phải rating đang chờ
├── confirmed-not-registered.csv   # Khi có cầu thủ Fantasy được xác nhận ngoài danh sách trận
├── anomalies.csv                  # Khi bước ghép FPL + ảnh rating phát hiện bất thường (từ GW11)
├── fpl/                           # Đầu ra collector FPL (từ GW11): raw/, fixture-map.csv, fpl-match-stats-*, fpl-extra-stats-*
└── lineups/                       # Chỉ tạo khi có dữ liệu cần nhập bằng LineupBatchImporter
    ├── clubs.csv
    ├── formations.csv
    └── players.csv
```

Một CSV thống kê chung cho toàn vòng sau khi chốt; trong khi làm tiếp cập nhật cùng file, không nhân bản REVIEW/RATINGS/FINAL. Các vòng cũ đã chia batch được tái sử dụng nguyên trạng theo checkpoint; không thu thập lại hoặc dọn/move hàng loạt. Chỉ tạo file phụ khi importer thực sự cần, ví dụ patch cho một fixture đã nhập hoặc ảnh nguồn cần giữ.

### CSV thống kê: đúng header 10 cột hiện có

Header lấy từ `ManualMatchStatsCsvReader.HEADER`:

```csv
season,fixture_id,player_id,status,rating,minutes,goals,assists,yellow_cards,red_cards
```

- UTF-8; `season=2026`; khóa duy nhất `(fixture_id,player_id)`. Không thêm tên, CLB, vai trò, formation hoặc fantasy_points vào file này. Luôn giữ cột rating kể cả khi đang chờ ảnh.
- Reader không hỗ trợ trường có dấu nháy kép hoặc tab. Ô trống là chưa biết/NULL; không viết chữ `NULL`, không dùng dấu phẩy làm dấu thập phân. Rating nằm trong 0..10 với tối đa hai chữ số thập phân; phút 0..180, bàn/kiến tạo 0..20, thẻ vàng 0..2, thẻ đỏ 0..1 theo reader.
- Reader cho phép trường PLAYED còn trống để chuẩn bị file; đọc thành công **không có nghĩa** dữ liệu đã đầy đủ hoặc đã kiểm tra membership.

### `missing.csv` và checkpoint

Dùng header đã có trong các batch cũ, như `backend/data/gw2-first-two/missing.csv`:

```csv
fixture_id,club,player_id,name,field
```

Mỗi trường thiếu một dòng; ID/tên để trống khi vấn đề thuộc cấp fixture hoặc chưa biết ID. Cột `field` ghi trường đang thiếu như rating/minutes hoặc vấn đề ID/membership/xác nhận đội hình; đây là danh sách công việc, không phải CSV nhập SQL. Diễn giải vấn đề, trận chờ, ngoại lệ và thông tin cần người dùng bổ sung trong `sources.md`. Không thêm cột vào CSV thống kê để chứa các ghi chú này.

Giữ một checkpoint ngắn ngay trong `sources.md`, cập nhật sau mỗi batch hoặc khi nhận ảnh mới:

- GW/mùa; danh sách fixture đã xử lý cả hai đội, còn chờ và lý do.
- Chỉ số/rating/đội hình đã hoàn thành; ảnh hoặc trường còn thiếu, ngoại lệ đã xác nhận.
- File thống kê dùng để nhập, lần kiểm tra reader/membership gần nhất; phần thay đổi kể từ checkpoint.
- Trạng thái riêng: chuẩn bị file, kiểm tra local, đã nhập local, đã nhập production, API đã đối chiếu, tổng mùa cập nhật đến GW nào. Chưa làm bước nào thì ghi “chưa”.
- Fantasy ghi riêng: đã nhập bằng chứng CSV cuối/đủ danh sách hai đội, unrated và ngoài danh sách trận chưa; readiness còn blocker theo fixture/nguyên nhân gì, kết quả đã công bố chưa/currentVersion. “Đã nhập thống kê” hoặc “sân đã hiện 11v11” không đồng nghĩa readiness đạt.
- Bước tiếp theo cụ thể. Phiên sau tiếp tục bước đó, không bắt đầu lại từ đầu.

### Dữ liệu đội hình: giữ định dạng importer hiện có

`LineupBatchImporter.importDirectory` đọc đúng ba file trong `lineups/` với các header sau:

```csv
club_id,season_year,default_formation,updated_on,scope_from_gw,scope_to_gw,verified_matches,formation_counts,fixture_ids,default_source,source_note
```

```csv
fixture_id,club_id,season_year,formation,verified_on,source_url
```

```csv
fixture_id,club_id,season_year,player_id,role,match_position,row_index,slot_index,substitution_in_minute,substitution_out_minute,verified_on,source_note
```

- `clubs.csv` bắt buộc có CLB liên quan; giữ default nguồn `USER` đã chốt. Các số đếm/phạm vi phải khớp observations trong `formations.csv`; không lấy mẫu một GW ghi đè lịch sử mẫu đã lưu. Nếu cần mẫu tích lũy, kế thừa observations đã có, không thu thập lại; đối chiếu trước khi nhập.
- `formations.csv` chỉ chứa sơ đồ trận đã xác minh. `source_url` nhận URL SofaScore hợp lệ hoặc mã tham chiếu `USER_SCREENSHOT: ...` mô tả ảnh người dùng đã cung cấp, fixture và CLB trong `sources.md`. Không tạo URL giả hoặc ghi sơ đồ CLB thành sơ đồ trận. File chưa có observations có thể chỉ có header.
- Vai trò hợp lệ: `STARTER`, `SUB_USED`, `SUB_UNUSED`; đúng 11 STARTER đã xác nhận mỗi đội. Danh sách ID của cả đội phải khớp thống kê đã lưu: STARTER/SUB_USED tương ứng PLAYED, SUB_UNUSED tương ứng DID_NOT_PLAY. Không yêu cầu 20 người/CLB ở importer đội hình.
- `match_position`/tọa độ chỉ ghi khi có bằng chứng. `row_index` và `slot_index` phải cùng trống hoặc cùng có giá trị; tọa độ cần formation trận đã xác minh, STARTER và match_position. Phút thay người có thể trống nếu chưa biết; không suy ra từ tổng phút. Không sửa vị trí mùa/Fantasy.
- Cùng một đội/trận phải dùng ngày và ghi chú nguồn thống nhất. Không tự ghi đè metadata khác nội dung: importer đội hình có upsert, vì vậy phải so sánh trước và báo xung đột từng cầu thủ/trường, không dựa vào importer để tự từ chối mọi thay đổi.

`lineups.csv` 10 cột trong các batch cũ là bằng chứng thu thập, **không phải** đầu vào trực tiếp của LineupBatchCommand. Có thể tái sử dụng để chuẩn bị ba file đúng header trên; thiếu vai trò thì báo thiếu, không suy đoán.

## 4. NULL, số 0 và điều kiện hoàn thành

- Không biến ô chưa biết thành 0. Chỉ ghi 0 khi nguồn/bằng chứng xác nhận không có sự kiện đó.
- PLAYED cần đủ minutes, goals, assists, yellow_cards, red_cards và rating, hoặc ngoại lệ rating đã được người dùng xác nhận. Phút PLAYED phải dương hoặc còn trống trong bản chưa đầy đủ.
- PLAYED không được SofaScore chấm: giữ rating trống và `fantasy_points` SQL NULL, ghi xác nhận trong sources.md. Phân biệt với “chưa gửi/chưa đọc được rating”; trường hợp sau vẫn nằm trong missing.csv. Không gán rating/fantasy_points bằng 0 cho người không được chấm.
- Bước chấm Fantasy đã có importer xác nhận riêng: dùng `confirmed-unrated.csv` cùng nguồn để lưu ngoại lệ vào `fantasy_unrated_confirmations`; CSV cuối và đội hình đã xác minh dùng để xác nhận fixture. Giữ CSV thống kê 10 cột, không tự thêm cột hoặc ghi NULL thành 0. Nhập bằng chứng đã xác minh cùng batch sau backup; lệnh/các header, xử lý rating sửa và điều kiện đầy đủ ở [fantasy-results-2026.md](fantasy-results-2026.md).

**Quyết định thường trực ngày 13/10/2026:** người đã ra sân nhưng không được SofaScore chấm mặc định nhận **0 điểm Fantasy**, giống điểm của người không ra sân. Nếu ảnh/bảng rating cuối người dùng cung cấp xác minh rõ trường hợp đó, tự ghi căn cứ `(fixture_id,player_id)`/tham chiếu ảnh trong nguồn, thêm `confirmed-unrated.csv`, nhập bằng chứng và kiểm tra readiness; không cần hỏi lại riêng từng cầu thủ. Giữ `PLAYED`, chỉ số thi đấu thực tế, rating/fantasy_points thô NULL; điểm 0 là kết quả scoring có lý do `SOFASCORE_UNRATED_CONFIRMED`. Không đổi participationStatus, không gán rating 0, không áp dụng cho GW khác. Nguồn chưa có, bị cắt/không đọc được hoặc rating đang chờ không phải xác nhận không chấm; tiếp tục ghi missing và yêu cầu bổ sung nếu cần. Người confirmed-unrated không được đưa vào đội tiêu biểu bằng rating giả.
- Đối chiếu **mọi lượt chọn trong các đội Fantasy đã chốt** với fixture và danh sách trận. `SUB_UNUSED`/`DID_NOT_PLAY` có dòng thống kê trận và điểm 0; người ngoài danh sách cuối đầy đủ của fixture FINISHED được tự ghi `confirmed-not-registered.csv` với `NOT_REGISTERED` để nhận 0 điểm riêng theo `(fixture_id,player_id)`. **Quyết định thường trực 21/10/2026:** không cần biết vắng do chấn thương, treo giò, quyết định HLV hay lý do khác, không hỏi lại lý do. Kiểm tra membership ngày trận và không có thống kê/vai trò mâu thuẫn; không tạo dòng DID_NOT_PLAY/rating giả. Giữ hỗ trợ `INJURY_NOT_REGISTERED` cho căn cứ chấn thương cũ. Thiếu dòng đơn thuần hoặc nguồn chưa đầy đủ vẫn pending; không suy rộng sang GW khác.
- DID_NOT_PLAY cần bằng chứng: rating trống, minutes=0; importer tính fantasy_points=0. Các sự kiện chỉ 0 khi có căn cứ; reader cho phép sự kiện trống và từ chối sự kiện dương đối với DID_NOT_PLAY.
- Nếu nguồn không truy xuất được, báo một danh sách thiếu gộp theo trận/CLB/cầu thủ để người dùng cung cấp. Tiếp tục phần không phụ thuộc dữ liệu thiếu.
- Chỉ gọi **toàn GW đầy đủ** khi danh sách trận đã xác nhận, không còn trận chờ và cả hai đội của mọi trận đã có dữ liệu/bằng chứng bắt buộc hoặc ngoại lệ được xác nhận. Nếu chỉ các trận FINISHED hiện có đã đủ, báo rõ số trận xử lý và số còn chờ. Tách độ đầy đủ của thống kê, đội hình và tổng mùa; không dùng “đủ 400 dòng” thay cho kiểm tra thực tế.

## 5. Kiểm tra đầu vào trước khi nhập

Reader/importer chung hiện có:

| Thành phần | Kiểm tra/hành vi thực tế |
| --- | --- |
| `ManualMatchStatsCsvReader.read(Path)` | Header, 10 cột, khóa trùng, kiểu/range, status, season; không mở database |
| `ManualMatchStatsImporter.importFile(Path)` | Fixture FINISHED mùa 2026, membership duy nhất trong CLB trận, dòng player_season_stats đúng CLB, khóa không bị fixture_player_stats của provider sở hữu; transaction và không ghi đè thống kê khác nội dung |
| `ManualMatchStatsPatchImporter.fillMissing(Path,int)` | Chỉ bổ sung NULL của dòng đã tồn tại trong một fixture, kiểm tra membership/status, từ chối giá trị xung đột; ô trống không đổi dữ liệu |
| `ManualExtraStatsImporter.importFile(Path)` | Nhập bảng `manual_fixture_player_extra_stats` (GW1–GW38 mùa 2026), idempotent, transaction, không ghi đè giá trị khác NULL và không bao giờ ghi vào `manual_fixture_player_stats` |
| `LineupBatchImporter.importDirectory(Path)` | Kiểm tra schema CSV đội hình, vai trò, 11 STARTER, ID/status khớp thống kê, tọa độ và phạm vi formation; sau đó mới upsert |

Repo **không có cờ dry-run/validate-only** cho các command nhập này. Không gọi command trên production để thử validation; khởi động Spring cũng có thể chạy SQL init theo cấu hình hiện tại. Kiểm tra membership/khóa/xung đột bằng đọc hẹp trên dữ liệu đã có. Muốn chạy đầy đủ validator của importer, dùng bản database local tách biệt đã có đủ fixture, roster, membership và thống kê liên quan; báo rõ có nhập local hay chưa. Chỉ dùng importer membership sau khi đã đối chiếu nguồn và khoảng cũ; không chạy roster importer hoặc tự gán ngày để che lỗi. Nếu chưa kiểm tra được một điều kiện, ghi rõ trong checkpoint.

Ví dụ gọi reader chung từ `backend/` bằng JShell của JDK đang có, không khởi động Spring/database. Dùng lớp đã biên dịch khớp mã hiện tại; nếu chưa có lớp, chỉ biên dịch riêng reader dưới đây, không chạy Maven full test/build:

```powershell
javac -encoding UTF-8 --release 21 -d target/gameweek-reader src/main/java/com/premierhub/manualstats/ManualMatchStatsCsvReader.java
jshell --class-path target/gameweek-reader
```

Trong JShell, thay đường dẫn GW cho đúng:

```java
import java.nio.file.Path;
import com.premierhub.manualstats.ManualMatchStatsCsvReader;
var rows = new ManualMatchStatsCsvReader().read(Path.of("data/gw6-2026/manual-match-stats-2026-GW6.csv"));
System.out.println("rows=" + rows.size());
```

Thoát bằng `/exit`. Lỗi reader là lỗi đầu vào cần sửa; không báo đạt khi còn exception. Đây chỉ là kiểm tra định dạng/giá trị, không phải kiểm tra membership hoặc tuyên bố đủ dữ liệu. Không viết test Java riêng cho từng GW.

Membership theo importer: `manual_player_memberships.start_date <= fixtures.match_date` và `end_date IS NULL OR end_date > fixtures.match_date`, thuộc một trong hai CLB trận, đồng thời có khóa mùa/CLB tương ứng trong `player_season_stats` khi nhập dòng mới. Khoảng là `[start_date,end_date)`. Giữ nguyên dữ liệu ngày; thiếu hoặc nhiều membership hợp lệ phải báo.

Khi nhận rating mới: ghép đúng `(fixture_id,player_id)` với ảnh/bảng, kiểm tra tên/CLB bằng ID hiện có; chỉ cập nhật rating được cung cấp, giữ các chỉ số cũ. Chạy reader chung và đối chiếu **phần thay đổi**, không thu thập lại phút/bàn/thẻ. Không dùng patch để thay giá trị khác đã lưu.

## 6. Nhập production phần đã xác minh (sau kiểm thử H2)

Yêu cầu “Tổng hợp GW N mùa 2026/27” đã cho phép bước nhập dữ liệu **các fixture FINISHED được xác minh** theo quy trình thường trực. Nếu người dùng giới hạn rõ “chỉ chuẩn bị/chưa nhập SQL” thì giữ giới hạn đó. Không nhập phần còn thiếu ảnh, rating, membership hoặc trận chưa FINISHED. Trước khi ghi:

1. **Xác nhận đích TiDB Cloud Starter (`defaultdb`) trước khi ghi (từ GW15 / cutover 15/12/2026):**
   - Production đã chuyển sang **TiDB Cloud Starter (AWS Singapore)**; **tuyệt đối không nhập dữ liệu mới vào Aiven nữa** (Aiven chỉ còn đường lùi đến 21/12/2026).
   - Nạp thông tin kết nối **chỉ từ** `D:\File Jva\PrismaXI-secrets\secrets\tidb-production.env` (`TIDB_HOST`, `TIDB_PORT`, `TIDB_USER`, `TIDB_PASSWORD`, `TIDB_DATABASE=defaultdb`), ghép JDBC URL dạng `jdbc:mysql://<TIDB_HOST>:4000/defaultdb?sslMode=VERIFY_IDENTITY&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true` (dùng trust store hệ thống của JDK, không cần file CA riêng; không in mật khẩu/URL chứa bí mật; `backend/.env.local` không bao giờ trỏ tới database thật).
   - **Bắt buộc kiểm tra danh tính DB trước khi chạy bất kỳ importer nào:** chạy truy vấn chỉ đọc `SELECT VERSION(), DATABASE(), @@tidb_enable_check_constraint;` và xác nhận `VERSION()` có chuỗi **`TiDB`**, `DATABASE()` là **`defaultdb`**, và `@@tidb_enable_check_constraint = 1`. Nếu không thấy `TiDB` (tránh nhập nhầm vào Aiven MySQL hoặc H2) thì **dừng ngay**.
2. **Quyết định thường trực ngày 23/11/2026, 24/11/2026 & 15/12/2026 — H2 thử nghiệm và Backup TiDB:**
   - **H2 thử nghiệm:** trước mỗi đợt nhập, luôn tạo lại bản H2 local **từ dump TiDB mới nhất** bằng `.\backend\scripts\h2-from-latest-backup.ps1` (không dùng lại file H2 cũ) và chạy thử thành công 2 lượt trước khi ghi production.
   - **Không bắt buộc backup TiDB** khi nhập dữ liệu vòng đấu thường (chỉ thêm dòng mới bằng các importer idempotent đã chạy thử thành công trên H2 local mới).
   - **Bắt buộc** chạy `.\backend\scripts\backup-tidb.ps1 -Label <nhãn>` (lưu ngoài Git tại `D:\File Jva\PrismaXI-secrets\backups\tidb\`) trước mọi thao tác nguy hiểm: đổi schema/migration; xóa hoặc sửa hàng loạt dữ liệu đã có (ví dụ gộp ID trùng); nhập lại hoặc ghi đè dữ liệu cũ. Lưu đường dẫn, dung lượng, số bảng và SHA-256 trong checkpoint; không dùng `premierhub.snapshot.mode`.
3. So sánh đầu vào với dữ liệu đích theo fixture/player_id và từng trường. Lỗi/xung đột báo fixture, player_id, tên, trường, giá trị đã lưu và giá trị dự kiến; không tự đổi hoặc xóa dữ liệu cũ. Kiểm tra schema cần thiết trước khi nhập đội hình; không âm thầm chạy migration.
4. Sau khi sync fixture/BXH và đối chiếu ID, nhập membership đã xác minh bằng importer hiện có, rồi thống kê trận → chỉ số mở rộng FPL (`manual_fixture_player_extra_stats`) → đội hình/sơ đồ → bằng chứng Fantasy (CSV cuối, unrated và vắng mặt nếu có). Đọc kết quả, chạy lại đúng đầu vào để xác nhận không thêm/cập nhật; đối chiếu MySQL và API từng trận. Các lệnh dưới đây chạy từ `backend/`, dùng JAR hiện có khớp code được duyệt. Không bật runner thường trực hoặc thay cấu hình deploy.

Nhập CSV thống kê chung của GW, ví dụ GW11:

```powershell
java -jar target/premierhub-backend-0.1.0-SNAPSHOT.jar --spring.profiles.active=prod --spring.sql.init.mode=never --premierhub.manual-match-stats.enabled=true --premierhub.manual-match-stats.file=data/gw11-2026/manual-match-stats-2026-GW11.csv
```

Chạy lại phải báo `MANUAL_MATCH_STATS ... inserted=0`; command thường không có bộ đếm updated vì không cập nhật dòng cũ. Cấu hình `spring.sql.init.mode=never` dùng property Spring đã có, tránh chạy `schema.sql`/SQL init khi chỉ nhập dữ liệu vào schema đã xác minh.

Sau khi nhập thống kê trận, nhập chỉ số mở rộng từ FPL vào `manual_fixture_player_extra_stats` (bảng đã có trên production từ 21/11/2026, không chạy lại migration):

```powershell
java -jar target/premierhub-backend-0.1.0-SNAPSHOT.jar --spring.profiles.active=prod --spring.sql.init.mode=never --premierhub.manual-extra-stats.enabled=true --premierhub.manual-extra-stats.file=data/gw11-2026/fpl/fpl-extra-stats-2026-GW11.csv
```

Chạy lại lần 2 phải báo `inserted=0` (chi tiết và lưu ý về 2 cầu thủ trùng ID xem [fpl-collection-2026.md](fpl-collection-2026.md)).

Nếu bổ sung rating/chỉ số vào NULL **đã nhập**, command patch chỉ nhận một fixture mỗi lần. Chỉ lúc này mới tạo CSV 10 cột nhỏ cho fixture đó trong cùng thư mục GW; ô trống nghĩa là không đổi. Trỏ file patch đã kiểm tra vào option `premierhub.manual-match-stats.file`, thêm option thật `premierhub.manual-match-stats.fill-missing-fixture`. Ví dụ PowerShell dùng biến đích đã chốt:

```powershell
java -jar target/premierhub-backend-0.1.0-SNAPSHOT.jar --spring.profiles.active=prod --spring.sql.init.mode=never --premierhub.manual-match-stats.enabled=true "--premierhub.manual-match-stats.file=$patchFile" "--premierhub.manual-match-stats.fill-missing-fixture=$fixtureId"
```

`$patchFile` là đường dẫn file một fixture, `$fixtureId` là ID nội bộ thật đã xác nhận, phải gán trước khi chạy; không dùng ID ví dụ để ghi SQL. Lần lặp phải báo `updated=0 filled_cells=0`. Patch không thêm người mới và không được dùng cả CSV nhiều fixture. CSV chung cuối vòng vẫn là bản dữ liệu đầy đủ dùng để đối chiếu; không nhập lại bằng importer thường nếu dữ liệu đích đang thiếu trường mà CSV đã bổ sung.

Nhập đội hình sau thống kê, chỉ khi có bộ ba CSV hợp lệ, đủ nguồn và đã kiểm tra không ghi đè metadata khác nội dung:

```powershell
java -jar target/premierhub-backend-0.1.0-SNAPSHOT.jar --spring.profiles.active=prod --spring.sql.init.mode=never --premierhub.match-lineups.enabled=true --premierhub.match-lineups.directory=data/gw6-2026/lineups
```

Lặp phải có `clubChanges=0`, `fixtureChanges=0`, `playerChanges=0`; số observations/players trong Result là số đầu vào, không phải số thay đổi.

### Tổng mùa: giới hạn hiện có phải báo riêng

`ManualMatchStatsImporter`/patch gọi `ManualSeasonStatsService.rebuildLatestComplete()` khi có thay đổi. Service hiện vẫn xác định vòng hoàn chỉnh bằng 10 fixture FINISHED/400 dòng, và `rebuildThroughGameweek` kiểm tra 40 dòng/trận, 20 người/CLB cho **mọi vòng từ GW1**. Đây là giới hạn code hiện hữu, không phải quy tắc thu thập mới. Số dòng thực tế khác 40 hoặc còn trận hoãn có thể làm tổng mùa chỉ dừng ở GW trước; ngay cả tổng 400 cũng chưa đủ nếu số người từng đội không khớp giới hạn cũ.

Không bịa DID_NOT_PLAY/khóa người để qua kiểm tra. Vẫn xử lý các trận FINISHED độc lập; báo rõ thống kê trận đã nhập và tổng mùa chưa theo kịp. Nếu giới hạn service chặn cập nhật từ dữ liệu thực tế, kiểm tra và sửa **cơ chế chung** khi có đủ căn cứ/kiểm tra mã đúng phạm vi; nếu chưa xử lý được trong lượt thì ghi blocker và không tuyên bố tổng mùa đã cập nhật. Không chạy SQL tổng mùa thủ công để lách validator.

Khi dữ liệu thực tế đáp ứng điều kiện service, chạy tái tính hiện có rồi lặp xác nhận `updated=0`:

```powershell
java -jar target/premierhub-backend-0.1.0-SNAPSHOT.jar --spring.profiles.active=prod --spring.sql.init.mode=never --premierhub.manual-season-stats.enabled=true --premierhub.manual-season-stats.through-gameweek=6
```

Đọc lại `player_season_stats.appearances`, `minutes`, `goals`, `assists`; chỉ PLAYED cộng vào tổng. Trường PLAYED còn thiếu giữ tổng tương ứng NULL. Xác nhận phạm vi GW thực sự đã cập nhật, không chỉ suy từ việc importer không báo lỗi. Xem thêm [player-season-stats-2026.md](player-season-stats-2026.md); yêu cầu 40/400 ở tài liệu cũ mô tả giới hạn service, không áp đặt số người trong quy trình này.

### Đối chiếu sau nhập

- `GET /api/matches?season=2026&matchweek=6`: đúng danh sách fixture/trạng thái/tỉ số của vòng, không chỉ đếm trận đã nhập.
- Với **từng** fixture FINISHED đã nhập: `GET /api/matches/{fixture_id}/details?season=2026`, đối chiếu đúng hai CLB, tập playerId, participationStatus, minutes/goals/assists/yellowCards/redCards/rating/fantasyPoints và trường `extra` (chỉ số mở rộng FPL, bỏ qua nếu cầu thủ không có dòng) với CSV và membership ngày trận. Không ép 20 người/đội khi nguồn thực tế khác. PLAYED không được chấm phải có cả rating/fantasyPoints NULL; DID_NOT_PLAY có fantasyPoints=0.
- Với mỗi fixture FINISHED: đối chiếu homeLineup/awayLineup đúng 11 STARTER không trùng ID mỗi đội, SUB_USED/SUB_UNUSED đúng bằng chứng, formation/vị trí/source và sân 11v11 trên trình duyệt. Thiếu dữ liệu phải hiện thiếu, không suy từ sơ đồ giao diện.
- Sau mỗi GW đủ dữ liệu, kiểm tra `GET /api/fantasy/2026/team-of-week?gameweek={gw}`: 11 playerId không trùng, đúng vị trí được phép và rating nguồn, tổng rating khớp; đối chiếu completedFixtures/recordedFixtures với các trận thực tế đã nhập. Đội hình tiêu biểu được tính trực tiếp từ database mỗi lần đọc, không cần importer/bảng mới và không phụ thuộc công bố điểm Fantasy. Tab mặc định theo GW đang hiển thị ở Vòng thi, cho chọn GW1–38 và tự tải lại khi tab đang mở hoặc quay lại trang. Thiếu rating/vị trí/trận phải báo đúng, không điền giả; hướng dẫn ở [team-of-week-2026.md](team-of-week-2026.md).
- Đọc API lịch sử và roster hiện tại của cầu thủ liên quan; GW cũ giữ nguyên, lịch sử trận dùng membership tại ngày trận. Kiểm tra readiness ADMIN sau khi nhập bằng chứng; phân nhóm cảnh báo theo fixture/nguyên nhân (CSV cuối, unrated, thiếu dòng, đội hình, fixture pending) và đối chiếu từng lượt chọn của đội Fantasy đã chốt.
- Không báo API đã phản ánh nếu chưa kiểm tra hoặc backend đang chạy chưa có chức năng tương ứng. Dữ liệu đơn thuần không cần deploy; nếu cần sửa mã thì xử lý phạm vi đó khi được giao, chạy test/build liên quan một lần.

### Nối sang kết quả Fantasy — thao tác công bố riêng

**Bước tự động khi thu thập đủ 10 trận:** sau khi toàn bộ fixture FINISHED có dữ liệu hai đội, thống kê/rating hoặc ngoại lệ không chấm, đội hình và bằng chứng đã xác minh/nhập, phải tự đọc lại đội hình tiêu biểu của chính GW đang làm và kiểm tra API/tab. Service tính lại trực tiếp từ dữ liệu mới, không cần ghi một bảng đội tiêu biểu; kiểm tra 11 ID không trùng, vị trí hợp lệ, rating nguồn, tổng rating và độ phủ 10/10 trận. Ghi bước đã hoàn thành cùng kết quả vào checkpoint/báo cáo cuối; người dùng không cần yêu cầu riêng. Nếu thiếu vị trí, có xung đột nhiều trận hoặc phiên bản production chưa hỗ trợ thì báo đúng nguyên nhân, không tự điền và không tuyên bố đã cập nhật web. Thao tác này không công bố điểm Fantasy, không sửa đội đã chốt/deadline/rosterAsOf hoặc tự deploy mã.

Sau thống kê và bộ đội hình thực đã được xác nhận/nhập, dùng `FantasyEvidenceCommand` với CSV cuối 10 cột, `sources.md`, sidecar `confirmed-unrated.csv` và `confirmed-not-registered.csv` nếu có để ghi bằng chứng fixture, unrated và ngoài danh sách trận. **Phải nhập bằng chứng xác nhận CSV cuối/danh sách đầy đủ của cả hai đội cho từng fixture FINISHED**; chỉ có thống kê hoặc sân 11v11 chưa đủ readiness. Command không sửa rating thô hoặc công bố điểm. Rating chưa thu thập không vào sidecar và không tính 0; người được xác nhận không chấm giữ rating/fantasy_points NULL, scoring chỉ có căn cứ 0 sau khi xác nhận trong database. Header, command production/local, cách chạy lại và xử lý rating sửa ở [quy trình kết quả Fantasy](fantasy-results-2026.md#vận-hành-gw6-từ-thu-thập-đến-kết-quả).

Thay `{gw}` bằng vòng đang làm trong GET `/api/fantasy/2026/admin/gameweeks/{gw}/readiness`. Khi đủ 10 fixture và readiness đạt, báo để **ADMIN chủ động công bố**; Codex không gọi `publish-results` hoặc `recalculate-results` trong quy trình tổng hợp. Nhập xong một số trận hoặc toàn thống kê không tự công bố; trận hoãn/chưa FINISHED tiếp tục chặn kết quả cuối.

GW6 production đã OPEN và lưu đội thật đã kiểm chứng, không lặp migration/luồng lưu khi thu thập. Trước deadline người chơi có một nút **Lưu đội hình**, được lưu lại; sau hạn giữ sân/khóa/chờ kết quả, sau công bố có điểm 11 người/tổng/BXH GW và mùa. Chủ dự án đã cho phép cấp ADMIN riêng ID 2 để vận hành; phiên mới đã kiểm chứng readiness 200/ready=false, USER ID 1 bị 403. Việc thu thập/nhập vẫn không tự công bố điểm hoặc cho phép đổi quyền tài khoản khác. Xem [checkpoint production](fantasy-production-2026-10-05.md).

## 7. Báo cáo cuối mỗi lượt

1. Đủ 10 fixture API, mapping/sync trạng thái/tỉ số/BXH; số fixture FINISHED đã hoàn thành cả hai đội, còn thiếu/chờ và lý do. Trạng thái từng GW lấy từ checkpoint hiện hành, không giữ nhãn pending cũ khi đã xác nhận FINISHED. GW6 đã nhập trận cuối ngày 13/10/2026; còn chờ deploy backend xử lý căn cứ vắng mặt và kiểm tra readiness production trước khi ADMIN công bố.
2. Số PLAYED, DID_NOT_PLAY, PLAYED có rating, PLAYED không được chấm đã xác nhận và PLAYED còn chờ rating. Không gộp NULL của DID_NOT_PLAY vào “không được chấm”. Báo độ đầy đủ thống kê và đội hình riêng.
3. Một danh sách thông tin còn thiếu gộp theo fixture/CLB/cầu thủ để người dùng bổ sung.
4. CSV thống kê cuối, đội hình, bằng chứng Fantasy và nguồn/missing/checkpoint; trạng thái kiểm tra, backup, nhập local/production, idempotence, đối chiếu API/trình duyệt, tổng mùa thực tế và cảnh báo readiness theo fixture/nguyên nhân. Nêu rõ bước đã xong và bước chờ ảnh/rating/trận chưa đá. Nếu chưa nhập thì ghi rõ.
5. File cần commit và commit message phù hợp phần thực sự đã thay đổi. Không tự commit, push, deploy, tạo cron hoặc Pre-deploy Command.

Chỉ dữ liệu/tài liệu không đóng gói vào JAR: không viết test Java cho từng GW, không cần chạy full test/build. **Ngoại lệ bắt buộc (08/12/2026):** bất cứ khi nào sửa file trong `backend/data/` được đóng gói vào JAR (xem `<resources>` trong `backend/pom.xml`: `fpl-2026/player-map.csv`, `fpl-2026/team-map.csv`, `match-lineups-2026-10-04/{clubs,players}.csv`), phải chạy `.\mvnw.cmd test` (hoặc ít nhất `.\mvnw.cmd -Dtest=FplMappingReaderTest test` với ánh xạ FPL) từ `backend/` trước khi báo xong để bắt sớm lỗi thiếu cột/sai định dạng. Nếu mã/schema được yêu cầu sửa, chạy kiểm tra/build đúng phạm vi một lần; mọi hạn chế chưa xử lý phải được báo thay vì lách bằng dữ liệu giả.

## Căn cứ trong repo và câu lệnh dùng cho vòng tiếp theo

Tài liệu được đối chiếu với [reader](../backend/src/main/java/com/premierhub/manualstats/ManualMatchStatsCsvReader.java), [importer thống kê](../backend/src/main/java/com/premierhub/manualstats/ManualMatchStatsImporter.java), [patch importer](../backend/src/main/java/com/premierhub/manualstats/ManualMatchStatsPatchImporter.java), [stats command](../backend/src/main/java/com/premierhub/manualstats/ManualMatchStatsCommand.java), [service tổng mùa](../backend/src/main/java/com/premierhub/manualstats/ManualSeasonStatsService.java), [season command](../backend/src/main/java/com/premierhub/manualstats/ManualSeasonStatsCommand.java), [lineup importer](../backend/src/main/java/com/premierhub/lineups/LineupBatchImporter.java), [lineup command](../backend/src/main/java/com/premierhub/lineups/LineupBatchCommand.java), [schema](../backend/src/main/resources/schema.sql), [cấu hình chung](../backend/src/main/resources/application.properties), [cấu hình prod](../backend/src/main/resources/application-prod.properties) và [MatchController](../backend/src/main/java/com/premierhub/web/MatchController.java).

football-data.org được xử lý bằng [FootballDataClient](../backend/src/main/java/com/premierhub/sync/FootballDataClient.java), [FootballDataBatch](../backend/src/main/java/com/premierhub/sync/FootballDataBatch.java), [FootballDataCommand](../backend/src/main/java/com/premierhub/sync/FootballDataCommand.java) và [FootballDataSync](../backend/src/main/java/com/premierhub/sync/FootballDataSync.java). Command sync ghi database và batch parser đòi 20 đội/380 fixture/20 dòng BXH của cả mùa; không đưa JSON chỉ một GW vào importer. Xác nhận mapping/provider và backup trước sync production; nếu không đủ dữ liệu hoặc mapping chưa rõ, báo blocker, không tự sửa fixture hay trạng thái. Đồng bộ không được tự thay deadline/rosterAsOf Fantasy.

Câu lệnh nhắn cho vòng tiếp theo:

> Tổng hợp GW N mùa 2026/27 theo docs/gameweek-data-workflow.md, tiếp tục checkpoint và hoàn thành các fixture FINISHED đã xác minh; báo trận pending và readiness, chưa công bố Fantasy.
