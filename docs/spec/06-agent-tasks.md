# 06. Phiếu việc cho agent code

Cả nhóm dùng agent code (Claude Code, Codex, Cursor...). File này chia việc thành **phiếu**: mỗi phiếu giao cho một người, người đó dán phần **Prompt** vào agent của mình. Mỗi phiếu đủ nhỏ để agent làm xong trong một phiên và có tiêu chí "xong" rõ ràng để kiểm.

## 0. Chuẩn bị trước khi giao việc cho agent (Thiện làm, ngày 1 buổi sáng)

1. Commit hoặc stash phần đang dở ở backend (V12, sơ đồ tầng, khoảng 20 file) và web. Agent làm trên nhánh bẩn sẽ trộn lẫn thay đổi.
2. Mỗi repo đã có `AGENTS.md` (quy tắc chung + quy tắc riêng) và `CLAUDE.md` trỏ tới `AGENTS.md`.
3. Docs đã nằm trong repo backend ở `restosphere-be-springboot/docs/spec/` (bản gốc duy nhất). Các prompt dưới đây nhắc `docs/...` nghĩa là thư mục này; ở repo web/mobile thì đường dẫn là `../restosphere-be-springboot/docs/spec/`.
4. Làm phiếu **T0** trước (migration và cài đặt dùng chung), vì nhiều phiếu khác phụ thuộc.

## 1. Quy tắc khi dùng agent

- **Một phiếu một nhánh một PR.** Không giao hai phiếu cùng lúc cho một agent.
- Luôn bắt agent **đọc docs trước, nêu kế hoạch, rồi mới sửa**. Đọc kế hoạch, thấy sai thì dừng ngay.
- Agent **không được sửa file dùng chung** (bảng ở `04-ownership-git.md` mục 2). Nếu agent nói cần sửa, chuyển đề xuất cho Thiện.
- Agent phải **viết test tái hiện lỗi trước**, rồi mới sửa cho test xanh.
- Người giao việc **tự chạy lại** test và kịch bản thủ công trước khi mở PR. Không tin câu "đã xong" của agent.
- Không cho agent commit, push. Người làm tự commit sau khi xem diff.

## 2. Thứ tự và phụ thuộc

```
Ngày 1:  T0 (Thiện) ──► T1, T2, T3 (Thái)      T6 (Tâm)      T9 (Nghề)      T12, T13 (Công)
Ngày 2:  P-BE: T4 (Thái) ─┐                    T7 (Tâm)      T10 (Nghề)     T14 (Công)
                          ├──► T5 (Thái + Tâm)
Ngày 3:  T8 (Tâm) ────────┘                    T11 (Nghề)    T15 (Công)
Ngày 4:  Phiếu còn lại, sửa lỗi review
Ngày 5:  Chạy 6 kịch bản demo (SRS-reverse.md mục D), ghi lỗi
Ngày 6:  Sửa lỗi ngày 5, Thiện cập nhật docs theo code
Ngày 7:  Dự phòng, dữ liệu demo, tập trình bày. Không giao phiếu mới.
```

## 3. Mẫu prompt chung

Mọi phiếu dùng khung này, chỉ thay phần **Việc** và **Xong khi**:

```
Bạn làm việc trong repo <tên repo>. Trước khi sửa code:
1. Đọc AGENTS.md ở gốc repo.
2. Đọc các file docs: <danh sách>.
3. Đọc các file code: <danh sách>.
4. Viết kế hoạch ngắn: file nào sửa, test nào thêm. Dừng lại chờ tôi đồng ý.

Việc: <mô tả>

Ràng buộc:
- Chỉ sửa file trong phạm vi: <danh sách thư mục/file>. Cần sửa file khác thì dừng lại và báo.
- Viết test tích hợp tái hiện hành vi mới trước, sau đó mới sửa code.
- Không commit, không push.

Xong khi: <tiêu chí>
Cuối cùng chạy <lệnh test/lint> và báo kết quả thật.
```

## 4. Phiếu việc

### T0. Migration và cài đặt chung (Thiện)
- **Docs:** `05-preorder-design.md` mục 4 (P1), `03-business-rules.md` mục 2, 2b.
- **Code:** `entity/ReservationItem.java`, `entity/RestaurantSettings.java`, `db/migration/`, `dto/request/SystemSettingsRequest.java`, `dto/response/SystemSettingsResponse.java`, `service/impl/AdminSettingsServiceImpl.java`, `application-dev.yaml`.
- **Việc:** migration `V13__preorder_prep.sql`: thêm `status` (WAITING, PREPARING, READY, REJECTED, CANCELLED; mặc định WAITING), `chef_id`, `started_at`, `ready_at`, `rejection_reason`, `version` vào `reservation_items`; thêm `preorder_lead_minutes integer default 30 not null check (between 10 and 180)` vào `restaurant_settings`; đổi mặc định `deposit_rate_percent` thành 100 và cập nhật dòng đang có nếu đang là 50. Cập nhật entity, DTO cài đặt, service lưu cài đặt. Bật `spring.flyway.out-of-order: true` trong `application-dev.yaml`.
- **Xong khi:** app khởi động với DB cũ và DB mới; `GET/PUT /admin/settings` đọc và ghi được `preorderLeadMinutes` (10–180, ngoài khoảng báo 400); `./mvnw test` xanh.
- **Thêm (Công, web):** ô nhập "Thời gian bếp làm món đặt trước (phút)" ở `AdminSettingsPage.tsx`.

### T1. Hạn cọc theo nguồn đặt (Thái) — lỗi #5
- **Docs:** `03-business-rules.md` mục 2, `roles/receptionist.md` mục 3.2, `roles/cashier.md` mục 3.6.
- **Code:** `ReservationWorkflowImpl.java` (`requireDepositForPreorder`, `cancelUnpaidDeposits`, case `deposit-cash`), `ReservationRepository.findAwaitingCashDeposit`.
- **Việc:** web giữ 15 phút; điện thoại/tại quầy: hạn = sớm hơn trong hai mốc (tạo + 24 giờ) và (giờ hẹn − 2 giờ), nhưng ít nhất 15 phút từ lúc tạo; bấm `deposit-cash` thì gia hạn tới (lúc bấm + 30 phút) nếu mốc đó muộn hơn hạn hiện tại.
- **Xong khi:** test: đơn điện thoại hẹn 3 ngày sau không bị hủy sau 15 phút; đơn web vẫn bị hủy sau 15 phút; chuyển thu ngân thì đơn còn trong danh sách cọc chờ thu thêm 30 phút.

### T2. Tính lại cọc khi sửa, khóa bớt món sau xác nhận (Thái) — lỗi #6, P6
- **Docs:** `05-preorder-design.md` mục 3.6, `roles/receptionist.md` mục 3.5, 3.7b.
- **Code:** `ReservationWorkflowImpl.command` case `edit`, `replaceItems`, `requireDepositForPreorder`.
- **Việc:** đơn PENDING chưa trả cọc: sửa xong thì tính lại cọc và hạn cọc, hủy link payOS cũ nếu số tiền đổi. Đơn CONFIRMED: từ chối mọi thay đổi danh sách món đặt trước (thêm, bớt, đổi số lượng) với thông báo tiếng Việt nói rõ muốn gọi thêm thì gọi tại bàn; gửi lại đúng danh sách cũ thì chấp nhận và không đặt lại trạng thái bếp, giá lúc đặt; đổi giờ chỉ khi mọi món còn WAITING. Chỉ kiểm tra còn bán với món mới thêm.
- **Xong khi:** test cho cả 3 trường hợp; `./mvnw test` xanh.

### T3. Đơn PENDING quá giờ tự hủy (Thái) — lỗi #7
- **Docs:** `02-state-machines.md` mục 1 ([QUYẾT ĐỊNH MỚI]).
- **Code:** `ReservationWorkflowImpl.expireNoShows`.
- **Việc:** đơn PENDING có giờ hẹn + `noShowMinutes` đã qua thì hủy với lý do "Quá giờ chưa xác nhận", báo lễ tân. Đơn đang chờ cọc vẫn đi theo luồng hết hạn cọc.
- **Xong khi:** test: đơn PENDING không cọc quá giờ bị hủy, bàn không còn bị chặn sửa.

### T4. Bếp làm món đặt trước: API (Tâm) — P2, P5 phần bếp
- **Docs:** `05-preorder-design.md` toàn bộ, `roles/kitchen.md` mục 3.5b.
- **Code:** `KitchenServiceImpl`, `KitchenController`, `ReservationItemRepository`, `ServiceWorkflowImpl.notify`, `ReservationScheduler`.
- **Phụ thuộc:** T0.
- **Việc:** `GET /kitchen/preorders` (đơn CONFIRMED, giờ hẹn trong 3 giờ tới, kèm giờ bắt đầu làm); `POST /kitchen/preorders/items/start`, `/complete`, `/{id}/reject` (kiểm version, lý do 5–200 ký tự). Thông báo `PREORDER_READY`, `PREORDER_REJECTED` cho lễ tân (và quản lý khi từ chối). Scheduler gửi `PREORDER_FIRE` cho bếp một lần khi đến giờ bắt đầu làm; gửi `PREORDER_WAITING` khi món READY mà quá giờ hẹn + `holdMinutes` khách chưa check-in.
- **Xong khi:** test từng API và từng thông báo; không gửi `PREORDER_FIRE` hai lần.

### T5. Check-in chuyển món đặt trước thành món sẵn sàng (Thái + Tâm) — P4, P5 phần hủy
- **Docs:** `05-preorder-design.md` mục 3.4, 3.5; `02-state-machines.md` mục 1b và 4.
- **Code:** `ReservationWorkflowImpl.openSessionsOnAssignedTables`, `TableOpener`, `WaiterServiceImpl.accept`, `ReservationWorkflowImpl.command` (cancel, reject, no-show).
- **Phụ thuộc:** T0, T4.
- **Việc:** khi check-in, tạo Order SUBMITTED đợt 1 trên bàn đầu tiên, mỗi món đặt trước (trừ REJECTED/CANCELLED) thành OrderItem có trạng thái tương ứng (READY→READY, PREPARING→PREPARING, WAITING→SUBMITTED), giữ giá lúc đặt, gắn `preorder`. **Xóa** đoạn đưa món đặt trước vào giỏ nháp trong `accept`. Báo waiter của khu có N món sẵn sàng. Đơn bị hủy/từ chối/không đến: món WAITING → CANCELLED. Waiter không sửa được số lượng OrderItem có `preorder`.
- **Xong khi:** test check-in tạo đúng món và trạng thái; nhận bàn không còn tạo giỏ nháp; NO_SHOW hủy món WAITING; `./mvnw test` xanh (sửa các test cũ đang kiểm hành vi giỏ nháp).

### T6. Quy tắc ghép/tách bàn mới (Tâm)
- **Docs:** `02-state-machines.md` mục 7, `roles/waiter.md` mục 3.10, 3.11, `01-roles-permissions.md` mục 6.3.
- **Code:** `TableSessionServiceImpl`, `TableChangeRequestServiceImpl`, `TableChanges`, `TableSessionController`; mobile `store/workspace-api.ts` (Thiện duyệt).
- **Việc:** ghép: cả hai bàn đã có món tính tiền thì tạo yêu cầu chờ duyệt, ngược lại ghép ngay (cho WAITER). Tách: bàn gốc có món tính tiền thì chờ duyệt, ngược lại tách ngay. API trả về rõ "đã thực hiện" hay "đang chờ duyệt" để mobile hiển thị.
- **Xong khi:** test 4 trường hợp (ghép: 0/1/2 bàn có món; tách: có/không món).

### T7. Màn bếp chỉ tải đơn còn mở (Tâm) — lỗi #16
- **Code:** `KitchenServiceImpl.listOrders`, `OrderRepository.findAllWithTable`.
- **Việc:** chỉ lấy Order thuộc phiên chưa CLOSED, hoặc có món chưa SERVED/REJECTED/CANCELLED/VOIDED; trang lịch sử bếp lấy 24 giờ gần nhất.
- **Xong khi:** test: phiên đã đóng không xuất hiện ở bảng món. **[ĐÃ LÀM, T7]** Backend trả đơn của phiên chưa đóng, đơn còn món chưa xong, hoặc gửi trong 24 giờ gần nhất.

### T8. Màn bếp cột "Đặt trước" + mobile (Tâm, phần mobile lễ tân do Thái) — P3, P8
- **Phụ thuộc:** T4, T5.
- **Web bếp:** `pages/internal/kitchen/KitchenBoardPage.tsx`, `api/kitchen/`: cột "Đặt trước", đánh dấu đơn đã đến giờ làm, nút bắt đầu/xong/từ chối.
- **Mobile:** chi tiết đơn của lễ tân hiện trạng thái bếp từng món; waiter thấy món đặt trước READY để bưng, không có nút sửa số lượng.
- **Xong khi:** chạy kịch bản 1 trong `SRS-reverse.md` mục D: khách vào là món đã READY. **[ĐÃ LÀM, T8]** Web: tab "Đặt trước"; mobile lễ tân: trạng thái bếp từng món; backend: `reservations[].preorder[]` trả `status`, `rejectionReason`. Chưa chạy kịch bản trên thiết bị thật.

### T9. Mã thành viên dùng hai lần (Nghề) — lỗi #11
- **Code:** `CashierDiscountCodeServiceImpl`, `DiscountCodes`, `BillingWorkflowImpl.settle`.
- **Việc:** khi áp mã, chặn nếu mã đang nằm trên một bill OPEN khác của cùng thành viên; chặn nếu (đã dùng + đang nằm trên bill OPEN) ≥ `usageLimit`.
- **Xong khi:** test hai bill cùng thành viên: bill thứ hai bị từ chối lúc áp mã, không lỗi lúc thanh toán. **[ĐÃ LÀM, T9]**

### T10. UI thu ngân: xin duyệt giảm giá; chặn tự giảm (Nghề) — lỗi #2, #12
- **Đã chốt:** thu ngân **không tự giảm giá**. **Code BE:** chặn `PUT /cashier/bills/{id}/discount` (trả 403 hoặc xóa endpoint, sửa test cũ tương ứng); `request` (xin duyệt) từ chối khi bill đang có mã giảm giá. Bỏ ô hạn mức thu ngân trong `DiscountLimitsCard.tsx` (Công). **Web:** `api/billing/service.ts`, `pages/internal/billing/CashierBillPage.tsx`, `CashierTransactionPage.tsx`, `components/billing/`.
- **Việc:** nút "Xin giảm giá" (phần trăm/số tiền, lý do) luôn tạo yêu cầu cho quản lý. Điều chỉnh bill **không làm** (ghi ngoài phạm vi); xin hủy giao dịch tách ra phiếu T21. Chuyển khoản thủ công: **đã chốt không nhận**, không làm UI.
- **Xong khi:** gọi API tự giảm bị từ chối; mọi mức giảm đều tạo yêu cầu hiện ở màn duyệt của quản lý (sau T12); `npm run lint` và `npm run build` xanh. **[ĐÃ LÀM, T10]** Chưa kiểm tra màn duyệt của quản lý (T12).

### T11. Dòng "cọc dư cần hoàn" và khóa payOS (Nghề) — P7, lỗi #15
- **Code:** `BillingWorkflowImpl`, `CashierBillServiceImpl` (receipt), `PayosPaymentsImpl.reconcilePending`, `PayosScheduler`; web `CashierReceiptPage.tsx`.
- **Việc:** hóa đơn và phiếu in hiện "Cọc dư cần hoàn: X đ" khi cọc > tổng; báo quản lý. Đối soát payOS: gọi gateway **ngoài** khóa toàn nhà hàng, chỉ lấy khóa khi cập nhật DB; chu kỳ đọc từ cấu hình (mặc định 15 giây).
- **Xong khi:** test cọc dư; test đối soát không giữ khóa khi gateway chậm (gateway giả ngủ 2 giây, thao tác khác vẫn chạy). **[ĐÃ LÀM, T11]** Phạm vi đã chốt: mọi cọc lớn hơn tổng bill; thu ngân bắt buộc chọn hoàn tiền mặt hoặc khách tự nguyện để lại khi đóng bill; không hoàn qua payOS. Migration V14.

### T12. Màn duyệt quản lý tải mọi loại (Công) — lỗi #1
- **Web:** `api/manager/itemCancels.ts` (đổi tên thành `approvals.ts`), `pages/manager/ApprovalsPage.tsx`, `components/manager/ItemCancelRequests.tsx`.
- **Việc:** bỏ lọc `type=CANCEL_ITEM`; hiển thị MENU_STATUS, DISCOUNT, PAYMENT_VOID với nhãn tiếng Việt, số tiền, người gửi, lý do; nút duyệt/từ chối (từ chối bắt lý do). Không hiển thị loại CANCEL_ITEM, RESERVATION, BILL_ADJUSTMENT (không làm).
- **Xong khi:** bếp gửi yêu cầu đổi trạng thái món → quản lý thấy và duyệt được → món đổi trạng thái. **[ĐÃ LÀM, T12]** Web: `api/manager/approvals.ts`, `components/manager/ApprovalRequests.tsx`, tab "Yêu cầu" trên `ApprovalsPage`. Backend có test luồng `MenuStatusApprovalFlowTests`.

### T13. Màn sự cố cho quản lý (Công) — lỗi #3
- **Web:** trang mới `pages/manager/IncidentsPage.tsx`, thêm vào menu quản lý (route do Thiện duyệt), `api/manager/`.
- **Việc:** danh sách sự cố (lọc theo trạng thái, mức độ), chi tiết, đổi trạng thái OPEN → ACKNOWLEDGED → RESOLVED → CLOSED kèm cách xử lý; gọi `GET /manager/incidents`, `PATCH /manager/incidents/{id}`.
- **Xong khi:** bếp báo sự cố → quản lý thấy, xử lý → bếp nhận phản hồi. **[ĐÃ LÀM, T13]** Web: `IncidentsPage`, `api/manager/incidents.ts`. Backend: `RESOLVED → CLOSED` giữ người xử lý và cách xử lý, không mở lại sau `CLOSED`.

### T14. Cảnh báo đổi trạng thái món đang có trong đơn đặt trước (Công) — P9
- **Code:** `MenuServiceImpl` (đổi trạng thái), web `MenuItemPage.tsx`.
- **Việc:** khi chuyển món sang SOLD_OUT/DISCONTINUED mà món có trong đơn CONFIRMED sắp tới, API trả về số đơn bị ảnh hưởng; web hiện cảnh báo và hỏi xác nhận.
- **Xong khi:** test API trả đúng số đơn. **[ĐÃ LÀM, T14]** `GET /menu/items/{id}/preorder-impact` (quản lý) trả `{reservations}`: số đơn CONFIRMED chưa kết thúc còn món WAITING/PREPARING/READY. Web `api/manager/menuImpact.ts`: hỏi xác nhận ở `MenuItemPage` và nút Lưu trữ ở `MenuPage`. Không chặn đổi trạng thái, chỉ cảnh báo.

### T15. Báo cáo: định nghĩa doanh thu (Công) — lỗi #13
- **Code:** `ManagerReportServiceImpl`, web `ReportsPage.tsx`.
- **Việc:** "trung bình mỗi bill" chỉ tính tiền của bill đã PAID; hiển thị chú thích "doanh thu tính theo thời điểm nhận tiền".
- **Xong khi:** test bill trả một phần không làm lệch trung bình. **[ĐÃ LÀM, T15]** `ManagerReportServiceImpl.summary` chia tiền của bill PAID cho số bill PAID; `ReportsPage` có chú thích "tính theo thời điểm nhận tiền". Doanh thu tổng và cọc không đổi.

### T16. Dọn luồng "yêu cầu thanh toán" (Nghề BE + web, Tâm phần waiter)
- **Đã chốt:** waiter không có tính năng yêu cầu thanh toán, nên không có "trả yêu cầu".
- **Code:** `WaiterServiceImpl` (`requestPayment`, `withdrawPaymentRequest`), `WaiterOrderController`, `CashierRequestServiceImpl.returnPaymentRequest`, `CashierRequestController`, `BillingWorkflowImpl.reopenSessions`, `Bill.awaitingPayment`, `TableSession.Status`; web `CashierPosPage.tsx`, `api/billing/labels.ts`, `notificationPresentation.ts`; mobile `features/waiter/types.ts`.
- **Việc:** xóa lệnh và API trên; hủy giao dịch thì phiên về `OPEN` thay vì `PAYMENT_REQUESTED`; bỏ nút và nhãn ở web. **Giữ** giá trị `PAYMENT_REQUESTED` trong enum và CHECK của DB (không cần migration), chỉ ghi chú "không dùng". Sửa các test cũ đang dùng lệnh này.
- **Xong khi:** không còn chỗ nào gọi tới `request-payment`/`return-payment-request`; thu ngân thu tiền bình thường khi món đã bưng hết; `./mvnw test`, `npm run build` xanh. **[ĐÃ LÀM, T16]** Backend: xóa lệnh waiter, API return-payment-request, `Bill.awaitingPayment`; hủy giao dịch đưa phiên về `OPEN`; bill thu ngân chỉ `UNPAID`/`PAID`. Web: bỏ nút/hộp thoại trả yêu cầu, tab "Chờ thanh toán", đếm và âm báo bàn chờ thanh toán, nhãn thông báo. Mobile không có chỗ gọi nên không đổi (`features/waiter/types.ts` còn khai báo kiểu, xem việc treo). Hai API chuyển khoản thủ công (mục "Thêm") **chưa làm**.
- **Thêm (ưu tiên thấp):** chặn hoặc xóa 2 API chuyển khoản thủ công (`.../payments/manual-transfer`, `.../deposit/manual-transfer`) vì đã chốt không nhận. Nếu xóa thì sửa các test liên quan.

### T17. Nhận cả đơn đặt nhiều bàn một lần (Tâm) — [ĐÃ CHỐT]
- **Quy tắc đã chốt:** một nhóm ghép = một hóa đơn = một waiter; không chia người phụ trách trong nhóm (bàn ghép coi như một bàn). Sau khi khách về, mọi bàn cùng CLEANING rồi về AVAILABLE khi dọn. Nhận một bàn là nhận mọi bàn còn chờ của hóa đơn đó. Kiểm tra khu chỉ ở bàn đầu tiên của đơn.
- **Code:** `WaiterServiceImpl.accept`, `acceptTables`, `isFirstAccepted`; mobile `screens/table-detail-screen.tsx` (khối `actions`, biến `waiting`, `combined`), `screens/overview-screen.tsx`, `selectors.ts` (`awaitingAcceptance`).
- **Việc:** (1) backend: `accept` lấy mọi phiên cùng hóa đơn chưa có waiter rồi gán cùng một người, trong một giao dịch; lỗi ở bất kỳ bàn nào thì hủy cả nhóm. (2) mobile: luôn một nút "Nhận bàn" cho cả nhóm, kể cả khi đang xem một bàn; bỏ nhánh nhận lẻ. (3) giữ `accept-tables` để không vỡ app cũ hoặc xóa kèm test. Phần món đặt trước vẫn theo P4 (không còn bỏ vào giỏ).
- **Kiểm tra hiện trạng phần dọn bàn:** đã đúng (thanh toán đóng mọi phiên, mọi bàn CLEANING; mobile có `clean-tables`). Chỉ cần thêm test cho đơn 3 bàn: sau thanh toán cả 3 bàn CLEANING, dọn xong cả 3 về AVAILABLE.
- **Xong khi:** đơn 5 bàn chỉ cần một lần bấm, cả 5 phiên cùng waiter, `acceptedAt` giống nhau; hai waiter không nhận lẻ được; test cũ của `accept` sửa tương ứng; `./mvnw test`, `npx tsc --noEmit` xanh. **[ĐÃ LÀM, T17]** Backend: `WaiterServiceImpl.accept` nhận cả nhóm; test `GroupTableActionsIntegrationTests`, `MultiTableReservationTests` (đơn 5 bàn một lần nhận; đơn 3 bàn thanh toán rồi dọn về AVAILABLE). Mobile: `table-detail-screen.tsx` luôn một nút nhận cả nhóm; `accept-tables` giữ cho app cũ.

### T18. Xếp bàn không trùng khách đang ngồi (Thái) — lỗi #8, #9 [ĐỀ XUẤT, chưa ai phản đối]
- **Vấn đề:** tự xếp bàn cho đơn đặt chỉ xét các đơn đặt khác, bỏ qua khách vãng lai đang ngồi; mở bàn vãng lai chỉ chặn khi có đơn CONFIRMED, bỏ qua đơn PENDING đã gán bàn.
- **Code:** `ReservationWorkflowImpl` (tự xếp bàn, kiểm tra trùng), `TableOpener`, `WaiterServiceImpl` hoặc `WaiterTableServiceImpl` (mở bàn vãng lai).
- **Việc:** khi xếp bàn, coi bàn đang có phiên chưa CLOSED hoặc đang CLEANING là bận trong khoảng giờ hẹn; khi mở bàn vãng lai, chặn nếu có đơn PENDING hoặc CONFIRMED đã gán bàn đó sắp tới trong 120 + `bufferMinutes` phút (đã chốt giữ cửa sổ hiện có, không thu về `holdMinutes`). Viết test tái hiện trước.
- **Xong khi:** test: bàn có khách ngồi không được xếp cho đơn đến sau 10 phút; bàn gán cho đơn PENDING không mở vãng lai được; `./mvnw test` xanh. **[ĐÃ LÀM, T18]** `TableOccupancyConflictTests`; `ReservationWorkflowImpl.occupied/unavailable`, `WaiterTableServiceImpl.HOLDING` thêm PENDING.

### T19. Đổi mật khẩu — [ĐÃ CHỐT: KHÔNG LÀM giai đoạn này, chỉ giữ lại để sau]
- **Vấn đề:** nhân viên không tự đổi mật khẩu được; mật khẩu cấp sẵn dùng mãi.
- **Việc:** API `POST /api/v1/auth/change-password` (mật khẩu cũ, mật khẩu mới ≥ 8 ký tự, thu hồi refresh token cũ); màn đổi mật khẩu trong hồ sơ web và mobile. Auth là file chung nên Thiện xem lại trước khi gộp.
- **Xong khi:** đổi xong đăng nhập lại bằng mật khẩu mới được, mật khẩu cũ không; test tích hợp xanh.

### T20. Khóa quy tắc hủy món chưa làm (Tâm) — [ĐÃ CHỐT]
- **Quy tắc:** waiter chỉ hủy món `SUBMITTED`. Món `PREPARING` hoặc `READY` không hủy, waiter báo khách là nhà hàng đã làm nên không hủy được.
- **Code:** backend `WaiterServiceImpl.requestCancel` đã đúng. Cần xem mobile `features/waiter` (nút hủy món): chỉ hiện với món SUBMITTED, với món khác hiện dòng "Món đã làm, không hủy được".
- **Việc:** thêm test backend cho `PREPARING` và `READY` (nếu chưa có) và chỉnh nút hủy trên mobile.
- **Xong khi:** thử hủy món đang nấu bị từ chối với thông báo rõ; `./mvnw test` và `npx tsc --noEmit` xanh. **[ĐÃ LÀM, T20]** Backend: `WaiterQaReproTests.startedItemCannotBeCancelledByWaiter` kiểm PREPARING, READY, SERVED với thông báo 409 "Món đã làm, không hủy được. Hãy báo khách nhà hàng đã chế biến món này."; mobile: `service-ui.tsx` chỉ hiện nút Hủy với món SUBMITTED, món PREPARING/READY hiện "Món đã làm, không hủy được" (`cancelBlockedNote`).

### T21. Xin hủy giao dịch: UI thu ngân và duyệt (Nghề web + BE, Công phần màn duyệt) — [ĐÃ CHỐT]
- **Cách hiểu:** hủy giao dịch thu hóa đơn đã ghi nhận (PAYMENT_VOID); xem `roles/cashier.md` 3.8.
- **Code:** BE `CashierRequestServiceImpl` (void-requests), `ManagerApprovalServiceImpl`, `BillingWorkflowImpl.reopenSessions`; web `CashierTransactionPage.tsx`, `CashierTransactionsPage.tsx`, `api/billing/service.ts`, màn duyệt ở T12.
- **Việc:** nút "Xin hủy giao dịch" ở chi tiết giao dịch tiền mặt khi ca còn mở (lý do bắt buộc); quản lý duyệt ở màn duyệt (T12); khi duyệt thì bill mở lại, các phiên về `OPEN` (cùng sửa với T16), bàn về `OCCUPIED`. Bàn đã dọn xong thì hiện thông báo rõ "không hủy được, bàn đã dọn".
- **[ĐÃ CHỐT]** chỉ cho hủy giao dịch tiền mặt, không cho payOS.
- **Xong khi:** test: thu tiền mặt, xin hủy, duyệt, bill OPEN, thu lại thành công; hủy bàn đã dọn bị từ chối; `./mvnw test`, `npm run lint`, `npm run build` xanh. **[ĐÃ LÀM, T21]** Backend: `CashierRequestServiceImpl.requestVoid` chặn payOS; `BillingWorkflowImpl.reopenSessions` báo rõ khi bàn đã dọn; test `CashierRequestApiIntegrationTests`. Web: `VoidRequestForm` ở `CashierTransactionPage`, lệnh `request-void`, `voidRequestBlock`; test `billing-void-request.test.mjs`.

### T22. Lưu banner, trang nội dung, thông tin món lên server (Công BE + web) — [ĐÃ CHỐT hướng, ảnh dùng Cloudinary]
- **Hiện trạng:** hạ tầng upload ảnh Cloudinary **đã có** (`CloudinaryImageStorageServiceImpl`, API `POST /api/v1/menu/images` và `/api/v1/admin/restaurant/images/{kind}`); trang banner đã upload ảnh lên Cloudinary lấy URL. Nhưng danh sách banner, trang nội dung và thông tin món (nổi bật, nháp) vẫn lưu ở `localStorage` qua `createLocalStore` (`api/storefront/banners.ts`, `content.ts`, `menuMeta.ts`), nên đổi máy là mất và khách ngoài web không thấy.
- **Việc:** thêm bảng và API cho banner, trang nội dung, thông tin món (migration trong dải Flyway của Công); web thay `createLocalStore` bằng gọi API; trang công khai đọc từ API; giữ upload ảnh Cloudinary như cũ. Cần khóa Cloudinary trong biến môi trường của môi trường chạy demo.
- **Xong khi:** admin sửa banner ở máy A, mở máy B thấy ngay; xóa localStorage không mất dữ liệu; test tích hợp xanh. **[ĐÃ LÀM, T22]** Migration `V50__storefront_content.sql` (`storefront_banners`, `content_pages`, `menu_item_meta`). API: công khai `GET /storefront/banners|pages|pages/{slug}|menu-meta`; quản trị `/storefront/manage/...` (banner và cờ món: MANAGER; trang nội dung: ADMIN). Web: `createRemoteStore` thay `createLocalStore` (không còn dùng `localStorage`), `api/storefront/{banners,content,menuMeta}.ts` gọi API và có hàm đọc công khai. **Chưa làm:** nối giao diện khách (`components/sites/sea-crown`, đang dùng ảnh tĩnh) vào các hàm đọc công khai. Test `StorefrontContentApiIntegrationTests`, `storefront-remote.test.mjs`.

## 5. Ví dụ prompt hoàn chỉnh (phiếu T3)

```
Bạn làm việc trong repo restosphere-be-springboot. Trước khi sửa code:
1. Đọc AGENTS.md ở gốc repo.
2. Đọc `docs/spec/02-state-machines.md` mục 1 và `docs/spec/03-business-rules.md` mục 1.
3. Đọc src/main/java/com/vertex/restosphere/service/impl/ReservationWorkflowImpl.java (hàm expireNoShows, command case "cancel") và src/test/java/com/vertex/restosphere/DepositExpiryAndStatusTests.java.
4. Viết kế hoạch ngắn: file nào sửa, test nào thêm. Dừng lại chờ tôi đồng ý.

Việc: đơn đặt bàn ở trạng thái PENDING mà giờ hẹn + noShowMinutes đã qua thì hệ thống tự hủy, lý do "Quá giờ chưa xác nhận", gửi thông báo RESERVATION_CANCELLED cho lễ tân. Đơn PENDING đang chờ cọc vẫn xử lý theo luồng hết hạn cọc như cũ, không bị hủy hai lần.

Ràng buộc:
- Chỉ sửa ReservationWorkflowImpl.java và thêm test trong src/test. Cần sửa file khác thì dừng lại và báo.
- Viết test tái hiện trước: tạo đơn PENDING không cọc, giờ hẹn đã qua 31 phút, gọi expireNoShows, mong đợi CANCELLED.
- Không commit, không push.

Xong khi: test mới xanh; đơn CONFIRMED vẫn đi theo luồng NO_SHOW như cũ; ./mvnw test xanh. Báo kết quả test thật.
```
