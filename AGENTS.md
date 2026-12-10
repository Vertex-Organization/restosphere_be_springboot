# AGENTS.md - restosphere-be-springboot

Backend RestoSphere: Java 21, Spring Boot, PostgreSQL, Flyway, JWT. Đọc file này trước khi sửa code.

## Dự án

RestoSphere là hệ thống quản lý nhà hàng, đồ án tốt nghiệp của nhóm 5 người, gồm ba repo đặt cạnh nhau:
- `restosphere-be-springboot` (repo này): API `/api/v1/...`, cơ sở dữ liệu, migration.
- `restophere-fe-web`: React 19 + Vite + TypeScript. Storefront cho khách, quản lý, admin, bếp, thu ngân.
- `restosphere-fe-mobile`: Expo/React Native. Lễ tân và waiter.

## Đọc docs theo thứ tự

Tài liệu nghiệp vụ nằm ở `docs/spec/` của repo này. Đây là **bản gốc duy nhất**; repo web và mobile trỏ về đây.
1. `docs/spec/01-roles-permissions.md`: ai được làm gì, ai duyệt.
2. `docs/spec/02-state-machines.md`: trạng thái và bước chuyển hợp lệ.
3. `docs/spec/03-business-rules.md`: con số, công thức tiền, key cài đặt.
4. `docs/spec/04-ownership-git.md`: ai sở hữu file nào, quy tắc nhánh, dải số Flyway.
5. `docs/spec/roles/<vai-trò>.md`: đặc tả màn hình, API và luồng của vai trò đang sửa.
6. `docs/spec/SRS-reverse.md`: danh sách lỗi đã biết. `05-preorder-design.md`, `06-agent-tasks.md`, `07-ra-soat-lan-2.md` khi phiếu việc nhắc tới.

Tài liệu API cũ: `docs/API_RECEPTION_WAITER_FLOW.md`, `docs/QUY_TRINH_SU_CO.md`.

Đọc `docs/spec/progress.md` đầu phiên (phiếu nào xong, quyết định đã chốt, việc treo) và cập nhật nó cuối mỗi phiếu.

Code mâu thuẫn với docs thì **dừng lại và hỏi**, không tự chọn một bên. Dòng ghi **[CHỜ CHỐT]** là chưa được duyệt, không tự triển khai. Sửa quy tắc thì cập nhật docs trong cùng PR.

## Phạm vi sửa

- Chỉ sửa file thuộc luồng của người đang làm việc (bảng mục 1 trong `docs/spec/04-ownership-git.md`).
- File dùng chung chỉ trưởng nhóm (Thiện) sửa: `entity/`, `db/migration/`, `common/enums/`, `common/util/Values.java`, `config/SecurityConfig.java`, `application*.yaml`, `pom.xml`, `.env.example`, `WorkspaceServiceImpl`, `WorkspaceSnapshotsImpl`, `docs/`, `AGENTS.md`, `README.md`. Cần đổi thì đề xuất đoạn code và dừng lại.
- **Không tự đổi enum** (`common/enums/`): enum dùng chung cho cả web và mobile.
- **Không sửa migration Flyway đã có** (`V1` đến `V12` và mọi file đã lên `develop`/`main`). Migration mới dùng đúng dải số của người đang làm (mục 4 trong `04-ownership-git.md`) và phải được Thiện duyệt.
- Ngoại lệ: thêm method mới vào repository hoặc DTO mới trong luồng của mình thì được, miễn không sửa cái có sẵn.

## Quy ước code

- Mọi thao tác ghi gọi `restaurantLock.acquire()` (hoặc `db.lock()`) trước khi đọc dữ liệu để kiểm tra.
- Lỗi nghiệp vụ trả `ApiException` (409 xung đột trạng thái, 400 dữ liệu sai, 403 sai quyền), thông báo bằng tiếng Việt cho người dùng cuối.
- Thao tác lên bill hoặc món phải kiểm tra `version`. Thanh toán phải có `idempotencyKey`.
- Tiền là `BigDecimal` đồng nguyên, làm tròn bằng `Values.whole`.
- Quyền: `@PreAuthorize` ở controller là nguồn sự thật; `currentUser.require(...)` trong service phải khớp.
- Thêm lệnh cho lễ tân/waiter qua workspace thì thêm vào danh sách trong `WorkspaceServiceImpl` (file dùng chung).
- Đổi trạng thái thì cập nhật `docs/spec/02-state-machines.md` trong cùng PR.
- Giữ hợp đồng API: đổi tên/kiểu field thì báo người làm web và mobile.

## Chạy và kiểm tra

- Chạy app: `./mvnw spring-boot:run` (Windows: `mvnw.cmd spring-boot:run`), cần `.env` theo `README.md` và Docker.
- Test: `./mvnw test` (cần Docker cho Testcontainers). Một lớp: `./mvnw test -Dtest=ManagerTableApiIntegrationTests`.
- Sửa lỗi nghiệp vụ thì thêm test tích hợp tái hiện lỗi trước, rồi sửa cho xanh. Không nới điều kiện hay xóa test để pass.
- Báo rõ lệnh đã chạy, kết quả và phần chưa kiểm tra.

## Git và nhánh

- `main` chỉ dành cho release, không push thẳng. Tạo nhánh từ `develop`, mở PR vào `develop`.
- Tên nhánh `<tên>/<luồng>-<việc>`, ví dụ `thai/reservation-deposit-window`. Mỗi PR một việc, nên dưới ~400 dòng.
- Commit `type(scope): nội dung` bằng tiếng Anh; `type` gồm `feat`, `fix`, `refactor`, `test`, `docs`, `chore`. Không thêm dòng `Co-Authored-By` hay tên công cụ AI vào commit.
- PR ghi: lỗi số mấy trong `SRS-reverse.md`, đã thử bằng kịch bản nào, có migration không. PR đụng file dùng chung hoặc migration cần Thiện duyệt. Merge kiểu squash.
- Agent chỉ commit hoặc push khi được yêu cầu rõ ràng; không force-push, không đổi lịch sử, không xóa file hay đổi staging của người khác, không chạy `git rm --cached` khi chưa được đồng ý.

## Bí mật

- Không đọc, in hay sửa `.env`. Không commit token, khóa, mật khẩu. `.env.example` chỉ chứa giá trị mẫu an toàn.
