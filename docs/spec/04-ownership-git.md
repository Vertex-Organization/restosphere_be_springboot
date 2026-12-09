# 04. Phân công module và quy tắc Git

Nhóm 5 người. **Thiện** là trưởng nhóm: giữ phần dùng chung, docs và việc merge. Bốn người còn lại mỗi người giữ **một luồng dọc**, tức là làm cả backend, web và mobile của luồng đó, để một lỗi nghiệp vụ chỉ cần một người sửa từ đầu đến cuối.

> Đây là **đề xuất ban đầu**. Thiện chỉnh tên người cho từng luồng theo thế mạnh của nhóm rồi chốt.

## 1. Bảng phân công

| Luồng | Người (đề xuất) | Backend (`restosphere-be-springboot/src/main/java/com/vertex/restosphere/`) | Web (`restophere-fe-web/src/`) | Mobile (`restosphere-fe-mobile/src/`) |
| --- | --- | --- | --- | --- |
| **0. Dùng chung + docs** | Thiện | `entity/`, `common/`, `config/`, `security/`, `exception/`, `mapper/`, `repository/` (chỉ thêm query, không đổi query người khác đang dùng), `service/impl/WorkspaceStoreImpl`, `RestaurantLockImpl`, `WorkspaceServiceImpl`, `WorkspaceSnapshotsImpl`, `ServiceWorkflowImpl`, `AuditRecorder`, `db/migration/`, `application*.yaml`, `pom.xml` | `api/client.ts`, `api/auth.ts`, `App.tsx`, `main.tsx`, `routes/`, `layouts/`, `components/shared/`, `index.css`, `package.json` | `app/_layout.tsx`, `app/login.tsx`, `app/index.tsx`, `store/`, `features/auth/`, `theme.ts`, `utils/`, `package.json` |
| **1. Đặt bàn + lễ tân** | Thái | `ReservationWorkflowImpl`, `ReservationMailer`, `ReservationScheduler`, `ReservationRuleServiceImpl`, `ClosedDayServiceImpl`, `ManagerReservationServiceImpl`, `TableOpener`, controller `Reservation*`, `AdminReservationRule*`, `AdminClosedDay*`, `ManagerReservation*`, `resources/mail/` | `components/sites/` (storefront), `api/storefront/`, `api/reservations/`, `components/reservations/`, `pages/internal/reservations/` | `app/reception/`, `features/reservations/` |
| **2. Waiter + bếp** | Tâm | `WaiterServiceImpl`, `WaiterTableServiceImpl`, `TableChanges`, `TableChangeRequestServiceImpl`, `TableChangeViewServiceImpl`, `TableSessionServiceImpl`, `PendingTableChanges`, `Kitchen*ServiceImpl`, controller `Waiter*`, `TableSession*`, `TableChange*`, `Kitchen*` | `api/kitchen/`, `components/kitchen/`, `hooks/kitchen/`, `pages/internal/kitchen/`, `api/tableChanges.ts`, `components/orders/`, `pages/internal/orders/` | `app/waiter/`, `features/waiter/`, `features/orders/`, `features/tables/`, `features/menu/` |
| **3. Thu ngân + payOS + giảm giá** | Nghề | `BillingWorkflowImpl`, `Cashier*ServiceImpl`, `Payos*`, `FakePayosGateway`, `PayosLinks`, `PayosScheduler`, `DiscountCodes`, controller `Cashier*`, `Payos*`, `DevPayos*` | `api/billing/`, `components/billing/`, `hooks/billing/`, `pages/internal/billing/` | `features/billing/` |
| **4. Quản lý/Admin + báo cáo** | Công | `Manager*ServiceImpl` (trừ `ManagerReservation`), `Admin*ServiceImpl` (trừ quy tắc đặt bàn, ngày nghỉ), `MenuServiceImpl`, `MenuImageServiceImpl`, `AreaServiceImpl`, `TableServiceImpl`, `CustomerServiceImpl`, `DiscountLimitServiceImpl`, `CloudinaryImageStorageServiceImpl`, controller tương ứng | `api/manager/`, `api/admin/`, `api/menu/`, `api/customers/`, `components/manager/`, `components/admin/`, `components/tables/`, `pages/manager/`, `pages/admin/`, `pages/internal/menu/`, `pages/internal/tables/` | `features/notifications/` |

Test: mỗi người sở hữu file test của luồng mình trong `src/test/java/com/vertex/restosphere/` (ví dụ Thái giữ `Reception*`, `Reservation*`, `Deposit*`, `MultiTableReservation*`; Nghề giữ `Cashier*`, `Payos*`, `EndToEndPaymentFlow*`).

### Việc 7 ngày theo luồng (từ báo cáo rà soát `SRS-reverse.md`)

| Người | Việc |
| --- | --- |
| Thiện | Commit phần đang dở (V12, sơ đồ tầng); bật `out-of-order` cho Flyway ở profile dev; dọn quyền không nhất quán (`01-roles-permissions.md` mục 6); chốt các mục **[CHỜ CHỐT]** |
| Thái | Hạn cọc theo nguồn đặt (#5); tính lại cọc khi sửa (#6); tự hủy đơn PENDING quá giờ (#7); tự xếp bàn bỏ qua bàn đang có khách (#8); hoàn cọc khi nhà hàng hủy (nếu chốt) |
| Tâm | Quy tắc ghép/tách mới (duyệt khi đã gọi món); nhận cả đơn nhiều bàn một lần (T17, đã chốt); màn bếp chỉ tải đơn còn mở (#16) |
| Nghề | UI thu ngân: chặn tự giảm giá, xin duyệt giảm giá, xin hủy giao dịch (#2, #12); mã thành viên dùng 2 lần (#11); khóa payOS (#15) |
| Công | Màn duyệt quản lý tải mọi loại (#1); màn sự cố cho quản lý (#3); báo cáo trung bình/bill (#13) |

## 2. File dùng chung: chỉ Thiện sửa

Người khác cần đổi các file dưới đây thì **mở issue hoặc nhắn Thiện**, kèm đoạn code đề xuất. Không tự sửa rồi đẩy lên.

- Toàn bộ `entity/` và `db/migration/` (đổi bảng ảnh hưởng mọi luồng).
- `common/enums/`, `common/util/Values.java`.
- `config/SecurityConfig.java` (thêm endpoint công khai), `application.yaml`, `application-dev.yaml`, `pom.xml`, `.env.example`.
- `WorkspaceServiceImpl` (danh sách lệnh lễ tân/waiter), `WorkspaceSnapshotsImpl` (dữ liệu màn mobile).
- Web: `api/client.ts`, `routes/`, `layouts/`, `App.tsx`, `package.json`, `package-lock.json`.
- Mobile: `store/workspace-api.ts`, `store/app-store.tsx`, `app/_layout.tsx`, `package.json`, `package-lock.json`, `app.json`.
- `docs/`, `AGENTS.md`, `README.md` của cả ba repo.

**Ngoại lệ được phép:** thêm một method mới vào repository hoặc một DTO mới trong luồng của mình thì không cần hỏi, miễn là không sửa method hay DTO có sẵn.

## 3. Nhánh và pull request

- `main` luôn chạy được. **Không ai push thẳng vào `main`**, kể cả Thiện.
- Tên nhánh: `<tên>/<luồng>-<việc>`, ví dụ `thai/reservation-deposit-window`, `nghe/cashier-discount-ui`.
- Mỗi PR chỉ làm một việc, nên dưới ~400 dòng thay đổi. Sửa một lỗi nghiệp vụ thì backend, web, mobile của lỗi đó có thể nằm chung một PR theo từng repo, cùng tên nhánh.
- Trước khi mở PR: `git pull --rebase origin main`; backend chạy `./mvnw test` (cần Docker); web chạy `npm run lint` và `npm run build`; mobile chạy `npx expo lint` và `npx tsc --noEmit`.
- Mô tả PR ghi: lỗi số mấy trong `SRS-reverse.md`, đã thử bằng kịch bản nào, có migration không.
- Duyệt: Thiện duyệt mọi PR có đụng file dùng chung hoặc migration. PR chỉ trong luồng của mình thì một người bất kỳ khác duyệt là đủ.
- Merge kiểu **squash**. Xóa nhánh sau khi merge.
- Commit message: `type(scope): nội dung`, ví dụ `fix(reservation): extend deposit window for phone bookings`. `type` gồm `feat`, `fix`, `refactor`, `test`, `docs`, `chore`.

## 4. Flyway: mỗi người một dải số

Hiện đã dùng `V1` đến `V12` (cùng seed dev `V1_1`). Không sửa migration đã có trên `main`.

| Người | Dải version |
| --- | --- |
| Thiện | V13 – V19 |
| Thái | V20 – V29 |
| Tâm | V30 – V39 |
| Nghề | V40 – V49 |
| Công | V50 – V59 |

Quy tắc:
1. Mỗi người chỉ đặt tên migration trong dải của mình, tăng dần, ví dụ `V20__reservation_deposit_due_by_source.sql`.
2. Vì PR merge không theo thứ tự số (ví dụ V40 của Nghề vào `main` trước V20 của Thái), Flyway sẽ báo lỗi trên DB đã chạy V40. Cách xử lý: bật `spring.flyway.out-of-order: true` **chỉ trong `application-dev.yaml`** (Thiện làm ở ngày 1). Môi trường demo cuối cùng thì tạo DB mới và chạy lại từ đầu.
3. Hết dải thì xin Thiện cấp thêm (V60 trở đi).
4. Migration đổi bảng của luồng khác phải được Thiện duyệt (xem mục 2).
5. Sau khi pull có migration mới: chỉ cần chạy app, Flyway tự nâng. Không drop DB mỗi lần chạy.

## 5. Quy tắc làm việc với AI agent

Áp dụng cho Claude, Codex, Cursor hay bất kỳ công cụ nào. Chi tiết trong `AGENTS.md`.
- Agent chỉ sửa file trong luồng của người đang dùng nó. Cần đổi file dùng chung thì dừng lại và báo.
- Agent không commit, không push nếu không được yêu cầu rõ ràng.
- Agent phải đọc `docs/spec/01` đến `docs/spec/03` (repo backend) trước khi sửa logic nghiệp vụ, và cập nhật docs nếu thay đổi quy tắc (gửi cho Thiện duyệt).
