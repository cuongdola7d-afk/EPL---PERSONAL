# PremierHub / PrismaXI — hướng dẫn cộng tác

## Mục tiêu và bối cảnh hiện tại

PremierHub là dự án học Full-stack qua dữ liệu Premier League; PrismaXI là tên trên giao diện. Đã có web React, REST API/JDBC, tài khoản/session/Google, Fantasy nhiều người chơi, Đội hình tiêu biểu và minigame Đoán cầu thủ. Console Java/CSV vẫn được giữ cho học tập. Đội yêu thích, bình luận/cộng đồng và các mục tiêu khác trong lộ trình chưa được coi là đã triển khai.

Người học bắt đầu với Python, Java, OOP và SQL/MySQL cơ bản, học web/Spring Boot qua dự án. Giải thích bằng tiếng Việt, gắn lý thuyết trực tiếp với code và ví dụ nhỏ; không suy rằng lịch sử học tập là tiến độ sản phẩm hiện tại.

Đọc [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md) để chạy local, [docs/README.md](docs/README.md) để chọn hướng dẫn, [PROJECT_CONTEXT.md](PROJECT_CONTEXT.md) để nhận bàn giao luật/checkpoint. Ngữ cảnh kỹ thuật dưới đây đối chiếu code/config local ngày **10/11/2026**; production/Git cần đọc theo ngày và nguồn xác minh riêng.

## Công nghệ và đường chạy

- Java release 21, Maven 3.9.14 qua Maven Wrapper, Spring Boot 4.1.1 và JUnit Jupiter. Phân biệt JDK chạy Maven với release mục tiêu.
- Maven coordinates: `com.premierhub:premierhub-backend`, phiên bản `0.1.0-SNAPSHOT`.
- Web backend: Spring JDBC/JdbcTemplate, Security, Session JDBC và Google OIDC; H2 local, MySQL trên production. Không dùng JPA/Hibernate hiện tại.
- Frontend: React 19, Vite 8, JavaScript; test bằng Node test runner. Phiên bản chốt ở lockfile; không dùng React Router.
- Main web/JAR: `PremierHubApplication`. Console `App` đọc `backend/data/{clubs,players,matches}.csv` từ filesystem, không khởi động Spring/database.
- Ba bản sao CSV demo resource đã được bỏ ở đợt dọn 2. Hai CSV fallback đội hình từ `backend/data/match-lineups-2026-10-04/` vẫn được Maven/Docker đóng gói riêng.
- Chưa tự ý thêm framework, database hoặc dependency khi chưa giải thích nhu cầu và kế hoạch.

## Cấu trúc và tiến độ hiện hành

```text
/
├── README.md, AGENTS.md, PROJECT_CONTEXT.md
├── docs/README.md                     # mục lục; các tài liệu giữ nguyên vị trí
├── backend/
│   ├── pom.xml, mvnw, mvnw.cmd, .mvn/
│   ├── data/                         # CSV, nguồn, bằng chứng và checkpoint
│   ├── sql/, scripts/                # migration và công cụ vận hành
│   └── src/
│       ├── main/java/com/premierhub/
│       │   ├── App.java, PremierHubApplication.java
│       │   ├── config/, model/, csv/, repository/, service/, web/
│       │   ├── accounts/, fantasy/, minigame/, diagnostics/
│       │   └── clubs/, roster/, profiles/, positions/, manualstats/, lineups/, sync/, seed/
│       ├── main/resources/           # profiles, schema local/H2, snapshot JSON
│       └── test/                     # Java test và fixture CSV
├── frontend/
│   ├── package.json, package-lock.json, vite.config.js
│   └── src/                          # api, components, hooks, fantasy, minigame, utils
├── render.yaml
└── requests.http
```

Web đọc SQL qua query/repository/service/controller; không tải ba CSV demo một lần lúc khởi động như API giai đoạn đầu. `model`/CSV reader/in-memory service và `App` còn phục vụ demo/test, không tự xóa hoặc refactor chúng. `backend/target/` là output ignored nhưng có thể chứa H2/backup/helper cần giữ; kiểm trước `clean`, không commit output hoặc secret.

Các bài cũ trong [LEARNING_TASKS.md](docs/LEARNING_TASKS.md) đã hoàn thành. Không tự dành lại bài đã xong cho người học; vẫn giữ nguyên phần tự làm được giao rõ trong nhiệm vụ mới.

## Phạm vi quyền vận hành và cách đọc tài liệu

Yêu cầu “thu thập”/“Tổng hợp GW” bao gồm nhập production **phần đã xác minh**, sau kiểm đúng backend/database (TiDB Cloud Starter `defaultdb`) và thử thành công trên H2 theo workflow (backup TiDB chỉ bắt buộc trước thao tác nguy hiểm; xem quy tắc ngày 23/11/2026 và mốc cutover 15/12/2026 bên dưới). Tiếp tục đến tổng mùa, Đội hình tiêu biểu và readiness trong phạm vi được giao; không hỏi lại quyền riêng cho bước nhập đã được giao. Nếu người dùng giới hạn chỉ chuẩn bị/chưa nhập thì giữ giới hạn đó.

Mở GW, đổi deadline/roster/đội người chơi, công bố/tái công bố Fantasy và deploy là các phạm vi riêng; không suy quyền từ yêu cầu thu thập hoặc từ biên bản thao tác cũ. Không tự khởi chạy một vòng mới chỉ vì có mục việc tiếp theo. Quy tắc chi tiết đã chốt ở các khối bên dưới được giữ nguyên.

Tài liệu Hỗn hợp có cả checkpoint cũ và hướng dẫn còn dùng; đọc đúng mục/ngày và đối chiếu code, không phân loại theo tên/ngày đơn thuần. Code local không chứng minh đã deploy. Nếu gặp quy tắc mâu thuẫn chưa được giải quyết, báo rõ phần mâu thuẫn, không tự mở rộng quyền; tiếp tục các phần độc lập đã có căn cứ.

## Quy tắc code

- Viết code tương thích Java 21; phân biệt JDK đang chạy Maven với release mục tiêu trong POM.
- Dùng UTF-8, thụt lề Java 4 dấu cách và cách đặt dấu ngoặc nhất quán.
- Tên package viết thường dưới `com.premierhub`; lớp dùng PascalCase, phương thức và biến dùng camelCase, hằng số dùng UPPER_SNAKE_CASE.
- Dùng tên tiếng Anh có nghĩa cho định danh; ưu tiên lớp nhỏ, trách nhiệm rõ ràng và giải pháp dễ hiểu với người mới học web.
- Tách nghiệp vụ khỏi nhập/xuất console, đọc CSV và truy cập database khi các phần này được triển khai; không tạo sẵn kiến trúc phức tạp chưa cần thiết.
- Khi xử lý dữ liệu đầu vào, kiểm tra điều kiện hợp lệ và báo lỗi rõ ràng; không nuốt exception.
- Test dùng JUnit Jupiter, đặt trong `backend/src/test/java` với package tương ứng. Test hành vi có ý nghĩa và các trường hợp lỗi liên quan; tránh test chỉ khẳng định một hằng số.
- Không commit mật khẩu, thông tin kết nối bí mật, log hoặc đầu ra build.
- Giữ thay đổi đúng phạm vi; không ghi đè công việc đang có của người dùng.

## Cách cộng tác

1. Kiểm tra code, cấu hình và trạng thái Git liên quan trước khi đề xuất thay đổi.
2. Giải thích mục đích, lý thuyết cần biết, các file dự kiến sửa và cách kiểm tra trước khi sửa file. Với bước đã được người dùng giao rõ ràng, tiếp tục thực hiện sau phần giải thích; không hỏi lại quyền đã có.
3. Chia công việc thành bước nhỏ: Codex viết khung và phần khó, giao một số phần vừa sức để người học tự code với hướng dẫn và tiêu chí hoàn thành rõ ràng. Không tự hoàn thành phần đã dành cho người học trừ khi được yêu cầu.
4. Sau mỗi bước, giải thích thay đổi và chạy test phù hợp trước khi commit. Nếu không chạy được, nêu rõ nguyên nhân; không báo test thành công khi chưa kiểm chứng.
5. Xem diff và kết quả test trước commit; chỉ commit khi người dùng yêu cầu hoặc đã cho phép rõ ràng. Không tự push.
6. Báo cáo ngắn gọn phần đã làm, kết quả kiểm tra và bài thực hành tiếp theo.

## Quy trình thống kê trận mùa 2026/27

- Chỉ số mở rộng có từ GW1 (bổ sung ngày 21/11/2026); số liệu cơ bản GW1–GW10 vẫn theo StatMuse; từ GW11 số liệu cơ bản theo FPL. Rating từ SofaScore không đổi; chi tiết công cụ và luật ghép ở `docs/fpl-collection-2026.md`.
- Nhập đúng danh sách cầu thủ thực tế của mỗi fixture FINISHED; quy tắc cũ 40 dòng/trận, 400 dòng/vòng chỉ là giới hạn còn tồn tại trong service tổng mùa, không phải chuẩn dữ liệu để thêm cầu thủ hoặc dòng `DID_NOT_PLAY` giả.
- Sau nhập, kiểm tra/tái tính `appearances`, `minutes`, `goals`, `assists` của `player_season_stats` bằng cơ chế hiện có theo đúng phạm vi nó hỗ trợ; đọc lại MySQL và chạy lặp xác nhận `updated=0` khi có thể. Nếu giới hạn 40/400 hoặc yêu cầu vòng đủ 10 trận chặn dữ liệu thực tế, báo rõ tổng mùa chưa theo kịp và xử lý giới hạn chung bằng thay đổi mã được kiểm tra đúng phạm vi; không chạy SQL thủ công để lách kiểm tra.
- Chỉ số chưa xác minh giữ SQL `NULL`; `DID_NOT_PLAY` không cộng vào tổng. Không sửa dữ liệu mùa 2024/25.
- Cách chạy và quy tắc kiểm tra chi tiết ở `docs/player-season-stats-2026.md`.

## Quy trình Gameweek cố định cho PrismaXI

- Quyết định thường trực ngày 15/12/2026 (Cutover production Aiven → TiDB Cloud Starter):
  - **Database production hiện hành:** **TiDB Cloud Starter** (region **AWS Singapore**), database `defaultdb`. JDBC URL dạng `jdbc:mysql://<host>:4000/defaultdb`; backend dùng trust store hệ thống của JDK (`cacerts`) với `sslMode=VERIFY_IDENTITY`, không cần file CA riêng. Không ghi host, user hay mật khẩu vào tài liệu/repo; secrets nằm ngoài repo tại `D:\File Jva\PrismaXI-secrets\secrets\tidb-production.env`.
  - **Aiven đã hết đường lùi ngày 21/12/2026**; script backup Aiven và nhánh CA Aiven trong `docker-entrypoint.sh` đã gỡ khỏi repo ngày 23/12/2026. **Không dùng Aiven.** Trước mọi lệnh nhập GW (từ GW15 trở đi), phải nạp kết nối từ `D:\File Jva\PrismaXI-secrets\secrets\tidb-production.env` và kiểm tra `SELECT VERSION(), DATABASE()` trả về `TiDB` và `defaultdb` trước khi ghi.
  - **Hạn mức miễn phí TiDB Cloud Starter:** **5 GiB lưu trữ** và **50 triệu RU/tháng** (vượt hạn mức instance sẽ từ chối kết nối mới). Theo dõi mức dùng trong TiDB Cloud Console → chọn cluster → mục **"Capacity used this month"** (Overview / Usage).
  - **2 lưu ý bắt buộc của TiDB:** (1) biến `tidb_enable_check_constraint` phải được bật (`SET GLOBAL tidb_enable_check_constraint = ON`) để ép các ràng buộc `CHECK` (gồm OVR ≤ 910); (2) khi import dump từ MySQL vào TiDB phải đổi `_cp850'` thành `_utf8mb4'` trên **bản sao** của dump (không sửa dump gốc).
  - **Backup và H2 thử nghiệm:** khi cần backup production, **chỉ chạy** `backend/scripts/backup-tidb.ps1` (lưu dump ngoài repo tại `D:\File Jva\PrismaXI-secrets\backups\tidb\`). Khi cần H2 thử nghiệm, **chỉ chạy** `backend/scripts/h2-from-latest-backup.ps1` (tự lấy dump TiDB mới nhất). Xem [docs/backup-and-restore.md](docs/backup-and-restore.md).
- Quyết định thường trực ngày 08/12/2026:
  - **Kiểm tra bắt buộc sau khi sửa file dữ liệu đóng gói vào JAR:** sau khi sửa bất kỳ file nào trong `backend/data/` được đóng gói vào JAR (xem `<resources>` trong `backend/pom.xml`, hiện gồm `fpl-2026/player-map.csv`, `fpl-2026/team-map.csv`, `match-lineups-2026-10-04/{clubs,players}.csv`), **bắt buộc** chạy `.\mvnw.cmd test` (hoặc ít nhất `.\mvnw.cmd -Dtest=FplMappingReaderTest test` với file ánh xạ FPL) từ `backend/` trước khi báo xong.
- Quyết định thường trực ngày 25/11/2026:
  - Khi cần backup production: **chỉ chạy** `backend/scripts/backup-tidb.ps1` *(thay script backup Aiven cũ từ 15/12/2026)*. Khi cần H2 thử nghiệm: **chỉ chạy** `backend/scripts/h2-from-latest-backup.ps1`. **Không** tự viết script backup hoặc dựng H2 mới. Xem [docs/backup-and-restore.md](docs/backup-and-restore.md).
  - Nếu prompt ghi "người dùng đã backup lúc …" thì không backup lại.
  - **Quy tắc OVR mặc định khi EA FC 27 không có thẻ:** nguồn OVR bắt buộc là thẻ cơ bản chính thức trên EA SPORTS FC 27 (`ea.com/games/ea-sports-fc/ratings/...`), không lấy từ trang bên thứ ba (FUTBIN, SoFIFA…). Chỉ khi **EA FC 27 thật sự không có thẻ** (nếu chỉ chưa chắc danh tính thì vẫn giữ `NULL` và báo), áp dụng `fc27_overall = MAX(56, min OVR EA thật trong CLB)` — trong đó min CLB chỉ tính các cầu thủ có membership đang mở (`end_date IS NULL`) ở CLB đó trong mùa 2026 với `fc27_overall` lấy từ EA thật, **không tính các số ước tính/người dùng cung cấp** (kể cả Max Dowman `72` và các số mặc định). Mọi dòng dùng số mặc định phải ghi rõ `ước tính PremierHub: MAX(56, min OVR EA của <CLB> = X) = Y` trong `sources.md` và đánh dấu `estimated=true` để thay khi EA ra thẻ. Xem [docs/player-profiles-2026-import.md](docs/player-profiles-2026-import.md).
- Quyết định thường trực ngày 23/11/2026 & 24/11/2026:
  - **Chỉ nhập trận khi FPL đã chốt (`finished=true`):** trước khi nhập, luôn kiểm tra `fixtures/?event=N`. Trận nào mới `finished_provisional` thì **không nhập**, báo lại cho người dùng và chờ (trong lúc chờ, web đã có số liệu tạm từ job `FplProvisionalSync`). Luôn ghi trạng thái FPL lúc lấy vào `sources.md` và báo cáo.
  - **H2 thử nghiệm:** trước mỗi đợt nhập, phải tạo lại bản H2 local **từ dump TiDB mới nhất** (không dùng lại file H2 cũ) và chạy thử thành công 2 lượt trước khi ghi production.
  - **Backup TiDB:** **không bắt buộc** khi nhập dữ liệu vòng đấu thường (chỉ thêm dòng mới, importer idempotent, đã chạy thử thành công trên H2 mới). **Bắt buộc** trước thao tác nguy hiểm: đổi schema; xóa hoặc sửa hàng loạt dữ liệu đã có (ví dụ gộp ID trùng); nhập lại hoặc ghi đè dữ liệu cũ.
  - **Hồ sơ tối thiểu:** được **tự tạo, không cần hỏi** khi cầu thủ chưa có trong DB nếu đủ 4 điều kiện: (1) cầu thủ có trong ảnh đội hình SofaScore **và** có trên FPL; (2) đã kiểm tra không trùng người với hồ sơ cũ (tên, CLB cũ/mới, FPL element) — nghi trùng thì dừng và hỏi; (3) chỉ tạo thông tin tối thiểu (`players`, nhóm vị trí mùa trong `player_season_stats`, `manual_player_memberships`), **không** thêm OVR, vị trí Fantasy chi tiết, giá hay ảnh; (4) ghi vào `sources.md` của vòng và liệt kê trong báo cáo.
- Quyết định thường trực ngày 21/10/2026: cầu thủ Fantasy đã chốt được xác minh không có trong danh sách trận cuối nhận 0 điểm, bất kể chấn thương, treo giò, quyết định HLV hoặc chưa rõ lý do vắng mặt. Tự đối chiếu mọi lượt chọn với danh sách đầy đủ hai đội của fixture FINISHED, membership ngày trận và nhập `confirmed-not-registered.csv` với `NOT_REGISTERED` theo đúng fixture/player; không hỏi lại lý do vắng mặt. Giữ căn cứ chấn thương cũ; không tạo thống kê/DID_NOT_PLAY/rating giả. Thiếu dòng đơn thuần, nguồn chưa đủ, danh tính/membership mâu thuẫn hoặc trận chưa xong vẫn là pending. Khi người dùng gửi ảnh rating/danh sách cuối đủ 10 trận và yêu cầu thu thập, tự hoàn tất thu thập → thử H2 (backup nếu có thao tác nguy hiểm) → nhập dữ liệu/bằng chứng → đối chiếu mọi đội đã chốt → tổng mùa/Đội hình tiêu biểu → readiness; mục tiêu sẵn sàng để ADMIN công bố, không dừng sau nhập thống kê. Không tự công bố hoặc deploy.
- Quyết định thường trực bổ sung ngày 13/10/2026: khi yêu cầu “thu thập…”/“Tổng hợp GW…” đã có đủ dữ liệu được xác minh và nhập của cả 10 trận FINISHED, tự hoàn thành bước cập nhật/đối chiếu Đội hình tiêu biểu của GW đó, không chờ người dùng nhắc riêng. Đọc API và kiểm tra tab mặc định theo GW hiện tại, 11 ID/vị trí/rating và tổng; ghi kết quả trong checkpoint. Nếu còn thiếu vị trí hoặc API production chưa có mã cần thiết, báo rõ phần bị chặn, không coi bước này đã xong.
- Cầu thủ đã ra sân nhưng ảnh/bảng rating cuối do người dùng cung cấp xác nhận không được SofaScore chấm: mặc định tính 0 điểm Fantasy như người không ra sân. Quyết định này cho phép tự ghi căn cứ theo fixture/player_id vào `confirmed-unrated.csv` và nhập bằng chứng cùng batch, không hỏi xác nhận riêng lại từng người khi nguồn đã rõ. Vẫn giữ PLAYED, phút/thống kê thực tế và rating/fantasy_points thô NULL; không đổi thành DID_NOT_PLAY hoặc rating 0. Rating chưa cung cấp/ảnh thiếu hoặc không đọc được vẫn là dữ liệu đang chờ; không suy ngoại lệ từ NULL đơn thuần. Người không được chấm không tham gia chọn đội tiêu biểu bằng rating giả.

- Khi người dùng nhắn “Tổng hợp GW N mùa 2026/27”, “thu thập Gameweek…” hoặc tương đương, bắt buộc đọc và áp dụng [docs/gameweek-data-workflow.md](docs/gameweek-data-workflow.md), tiếp tục checkpoint; yêu cầu này cho phép hoàn thành và nhập production phần đã xác minh theo quy trình thường trực, không cần nhắc riêng từng lỗi.
- Xác định đủ 10 fixture từ API PremierHub, đối chiếu ID nội bộ với football-data.org; đồng bộ lịch, trạng thái, tỉ số, BXH bằng mã hiện có. Chỉ nhập thống kê cho fixture đã xác nhận `FINISHED` (và `finished=true` trên FPL từ GW11); fixture chưa đá/chưa xong ghi pending và không tự đổi thành `FINISHED`.
- Với hai đội mỗi fixture FINISHED, thu thập danh sách trận đầy đủ, 11 đá chính, dự bị vào sân/không vào sân, sơ đồ/vị trí, thống kê hiện hành; kiểm tra membership ngày trận và roster hiện tại, bổ sung khoảng có căn cứ bằng importer, không tạo khoảng một ngày hay chồng lấn. Ảnh Lineups người dùng gửi là nguồn hợp lệ, không bắt buộc hoặc bịa URL SofaScore; rating chỉ từ người dùng, PLAYED được xác nhận không chấm giữ rating/fantasy_points `NULL` và bằng chứng riêng.
- Sau khi xác minh đúng production TiDB (`defaultdb`, `SELECT VERSION()` có `TiDB`) của backend và chạy thử thành công trên H2 (chỉ bắt buộc backup TiDB ngoài Git trước thao tác nguy hiểm như đổi schema, xóa/sửa hàng loạt, nhập lại/ghi đè dữ liệu cũ), nhập thống kê, chỉ số mở rộng (`--premierhub.manual-extra-stats.enabled=true` từ GW11), đội hình/sơ đồ và bằng chứng CSV cuối/Fantasy; chạy importer lặp xác nhận không tạo trùng. Đối chiếu mọi cầu thủ của các đội Fantasy đã chốt với danh sách trận; người ngoài danh sách cuối đầy đủ được tính 0 riêng theo fixture/player_id, bất kể lý do vắng mặt, không tạo thống kê/rating giả hoặc suy rộng sang GW khác. Chỉ hỏi bổ sung khi nguồn/danh tính/membership thực sự chưa xác minh hoặc nghi trùng hồ sơ; không hỏi lại lý do vắng mặt.
- Kiểm tra tổng mùa, API tỉ số/lịch sử cầu thủ/sân 11v11 và readiness theo từng fixture/nguyên nhân. Chỉ báo cả GW hoàn tất khi đủ 10 trận và readiness đạt; ADMIN tự công bố Fantasy sau đó, Codex không công bố/tái công bố. Giữ mùa 2024/25, snapshot đội, deadline, rosterAsOf; không tự commit, push, deploy, tạo cron hoặc Pre-deploy Command. CSV thuần chỉ dùng nhập từng GW không cần test riêng từng trận/full suite; riêng khi sửa file trong `backend/data/` được đóng gói vào JAR (`fpl-2026/player-map.csv`, `team-map.csv`…) bắt buộc chạy `.\mvnw.cmd test` (hoặc ít nhất `FplMappingReaderTest`) trước khi báo xong.
- Sau nhập đủ dữ liệu GW, kiểm tra API Đội hình tiêu biểu `/api/fantasy/2026/team-of-week?gameweek={gw}` và tab tương ứng. Service đọc thống kê/rating đã nhập và vị trí hợp lệ để tính trực tiếp; không thu thập rating riêng hoặc nhập một bảng đội tiêu biểu. Tab mặc định theo GW đang hiển thị ở Vòng thi, hỗ trợ GW1–38 và vẫn cho chọn xem vòng cũ. Nếu thiếu rating/vị trí/trận thì báo độ phủ, không tự gán người/điểm để đủ 11. Xem `docs/team-of-week-2026.md`.

## Kế hoạch Fantasy có tài khoản — PrismaXI 2026/27

- Fantasy nhiều người chơi đã có tài khoản, đội đã chốt, readiness và luồng ADMIN công bố. Đọc [docs/fantasy-multiplayer-2026-plan.md](docs/fantasy-multiplayer-2026-plan.md) và [docs/fantasy-results-2026.md](docs/fantasy-results-2026.md) để giữ luật đã chốt. Quyền nhập dữ liệu GW đã xác minh theo quy trình trên không bao gồm mở GW mới, đổi đội/deadline/rosterAsOf hoặc công bố/tái công bố Fantasy.

## Lệnh chạy và kiểm tra

Từ `backend/`, dùng Maven Wrapper:

```powershell
.\mvnw.cmd spring-boot:run
.\mvnw.cmd test
.\mvnw.cmd package
```

`spring-boot:run` chạy web; `package` cũng chạy test. Nếu đã chạy test phù hợp riêng, `.\mvnw.cmd -DskipTests package` chỉ đóng gói và không được báo là một lượt test mới. Tránh `clean` khi chưa kiểm H2/backup/helper trong target. Kiểm môi trường để không dùng datasource/profile production khi chạy local/test.

Console Java/CSV từ `backend/`:

```powershell
.\mvnw.cmd compile
java -cp target/classes com.premierhub.App
```

Frontend từ `frontend/`:

```powershell
npm.cmd ci
npm.cmd run dev
npm.cmd test
npm.cmd run build
```

Chọn lệnh theo nhiệm vụ, không cần chạy mọi lệnh cho mỗi thay đổi. Các profile `auth-local`, `minigame-local`, yêu cầu JDK/Node và luồng proxy được hướng dẫn ở [hướng dẫn phát triển](docs/DEVELOPMENT.md#chạy-local); hướng dẫn chuyên sâu trong [mục lục local](docs/README.md#phát-triển-local). Thay đổi chỉ Markdown kiểm liên kết/đường dẫn/tính nhất quán và `git diff --check`, không cần chạy lại full test/build.

## Cách hiểu lộ trình học cũ

Phần dưới ghi hướng đi ban đầu, không phải danh sách tính năng còn thiếu hoặc quyền chuyển stack. Các bước CSV/API/React/database/tài khoản đã có nhiều phần triển khai; hiện dùng JDBC, không tự chuyển sang JPA/Hibernate theo một dòng lộ trình cũ. Ví dụ tìm tên từng giao cho người học đã hoàn thành; khi cần bài mới phải đọc nhiệm vụ mới.

## Đề xuất Sprint 0 ban đầu (lịch sử)

- Hoàn thiện README với mục tiêu, yêu cầu môi trường và lệnh chạy/test.
- Bổ sung ignore đầu ra Maven `target/`, xem xét file cấu hình IDE trước khi đưa vào Git và thống nhất môi trường Java.
- Đã bắt đầu nghiệp vụ với lớp `Club` (thay tên đề xuất `Team`) và test hành vi; phần tìm tên dành cho người học thực hành.
- Giải thích, chạy test và xem diff trước mỗi commit được cho phép.
- Sau nền tảng này mới tiến tới CSV, rồi database/web theo từng bước học. Đây là định hướng đề xuất, không phải các chức năng đã hoàn thành.

## Lộ trình người dùng đã chọn (lịch sử học tập)

1. Java và CSV: `Club`, `Player`, `Match`, `Standing`, đọc CSV, tìm kiếm/lọc, bảng xếp hạng, thống kê cầu thủ và unit test.
2. Spring Boot: REST API, controller/service/repository/DTO, JSON và Postman.
3. Frontend cơ bản: HTML/CSS/JavaScript, `fetch` và giao diện dữ liệu bóng đá.
4. Database: ERD, MySQL, JPA/Hibernate và chuyển dữ liệu CSV sang database.
5. Tài khoản và cộng đồng: đăng ký/đăng nhập, bảo vệ mật khẩu bằng hàm băm phù hợp, USER/ADMIN, đội yêu thích, bình luận và quản lý bình luận.
6. React và triển khai: chuyển frontend sang React, tách frontend/backend, Docker, testing và deploy.

Triển khai từng bài nhỏ theo cách cộng tác ở trên; không tự hoàn thành bài tập đã giao cho người học.
