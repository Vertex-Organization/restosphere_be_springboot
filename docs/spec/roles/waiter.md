# WAITER (phục vụ)

## 1. Mục tiêu và phạm vi

Waiter phụ trách bàn từ lúc khách ngồi đến lúc dọn xong: mở bàn cho khách vãng lai, nhận bàn khách đặt, gọi món, bưng món, hủy món (chỉ món đã ra SERVED mới xin duyệt), đổi/ghép/tách bàn, báo thu ngân khi khách muốn thanh toán, dọn bàn.

Ngoài phạm vi: thu tiền, áp giảm giá, đặt bàn trước.

## 2. Màn hình và API

Giao diện: mobile `restosphere-fe-mobile/src/app/waiter/`. Phần lớn lệnh gửi qua `POST /workspaces/staff/commands`; một số có REST riêng.

| Màn hình | File | Lệnh / API |
| --- | --- | --- |
| Tổng quan | `(tabs)/overview.tsx` | `GET /workspaces/staff` |
| Bàn | `(tabs)/tables.tsx`, `tables/[id].tsx` | `GET /waiter/tables`, `accept`, `accept-tables` |
| Mở bàn vãng lai | `open-table.tsx` | `POST /waiter/tables/open` |
| Thực đơn, giỏ | `menu.tsx`, `catalog.tsx`, `cart.tsx` | `add-draft`, `edit-draft`, `remove-draft`, `submit` |
| Món đã xong | `(tabs)/ready.tsx` | `serve`, `serve-items` |
| Kết thúc bàn | `payment.tsx` (chỉ chuyển sang `finish.tsx`) | |
| Kết thúc / dọn bàn | `finish.tsx` | `clean`, `clean-tables` |
| Lịch sử | `history.tsx` | `GET /workspaces/staff` |
| Ghép / tách / đổi bàn | (trong chi tiết bàn) | `POST /table-sessions/{id}/merge-requests`, `/split-requests`, `/move`, `.../change-requests/{rid}/withdraw` |
| Thông báo | `notifications.tsx` | `read` |

Các lệnh khác: `request-cancel` (hủy món), `request-priority` (ưu tiên đơn).

**Giao diện danh sách bàn [ĐÃ LÀM 10/12]:** thẻ bàn hiện mã bàn một dòng (dài thì cắt "…"), huy hiệu "N bàn" khi ghép, chấm màu và chữ trạng thái (xanh lá đang phục vụ, vàng chờ tiếp nhận, đỏ chờ thanh toán, xám còn lại), viền trái mảnh theo màu trạng thái, một dòng số món chưa ra và tổng tiền, rồi các huy hiệu cảnh báo ("Chờ duyệt ghép/tách", "Chờ tiếp nhận", "Có món sẵn"). Trên danh sách có một nút bấm đổi qua lại "Của tôi/Tất cả" (giữ số đếm, [ĐÃ LÀM 15/12]) và hàng lọc nhanh theo trạng thái (Tất cả, Chờ tiếp nhận, Đang phục vụ, Chờ thanh toán) kèm số lượng. Màn gọi món **[ĐÃ LÀM 12/12]**: hàng icon cuộn ngang chỉ 6 nút lọc: Tất cả, Hải sản, Lẩu, Nước uống, Có cồn, Món khác (xếp nhóm theo tên món và tên danh mục, `features/menu/category-icon.ts`). Trong danh sách, món cùng nguyên liệu chính đứng chung dưới một tiêu đề nhỏ ("Cua", "Tôm", "Cá"...). Chạm vào món là thêm 1 phần (không còn nút "Thêm", không xổ chi tiết món); món đã có trong giỏ hiện nút "−", số lượng, nút "Xóa" (bỏ món khỏi giỏ, [ĐÃ LÀM 15/12]) và nút "Ghi chú" mở ngay hộp ghi chú của món đó, ghi chú đã lưu hiện dưới tên món. Nhận bàn hoặc mở bàn xong thì vào thẳng màn gọi món của bàn đó. Logic ở `tableTone`, `matchesTableFilter`, `tableCardSummary` (`features/waiter/selectors.ts`).

## 3. Luồng nghiệp vụ

### 3.1 Mở bàn khách vãng lai
**Điều kiện cho mỗi bàn chọn:** cùng khu với waiter (hoặc waiter không gán khu); bàn không tạm ngưng; bàn AVAILABLE, không có phiên mở; không có đơn PENDING, CONFIRMED hoặc ARRIVED đã gán bàn bắt đầu trong 120 + `bufferMinutes` phút tới **[ĐÃ LÀM, T18]**. Tổng ghế ≥ số khách; số khách ≥ số bàn; không chọn trùng bàn.
**Thao tác:** chọn bàn, nhập số khách, tên khách (không bắt buộc).
**Kết quả:** một hóa đơn mới chung cho các bàn; mỗi bàn một phiên `OPEN` do chính waiter này phụ trách; bàn `OCCUPIED`.
**⚠ CHƯA ĐÁP ỨNG (lỗi #9):** đơn đặt PENDING đã gán bàn không chặn mở bàn vãng lai.

### 3.2 Nhận bàn khách đặt (`accept`)
**Điều kiện:** phiên OPEN, chưa có người phụ trách; bàn trong khu của waiter (hoặc waiter không gán khu).
**Kết quả:** waiter thành người phụ trách.

**Một nhóm ghép = một hóa đơn = một waiter [ĐÃ CHỐT]:** bàn ghép là nhiều bàn kéo lại thành một bàn, nên không chia người phụ trách trong cùng nhóm. Đơn đặt nhiều bàn (ví dụ 20 khách, 5 bàn) chỉ có **một hóa đơn**, waiter bấm **một nút** "Nhận bàn" là nhận **tất cả bàn của hóa đơn đó**: một người phụ trách, mọi phiên cùng được gán. Kiểm tra khu chỉ áp cho **bàn đầu tiên** của đơn; các bàn còn lại đi theo. Muốn người khác phụ giúp thì dùng "Hỗ trợ bàn" (đã có), không đổi người phụ trách.
**[ĐÃ LÀM, T17]** `accept` nhận cả nhóm cùng hóa đơn trong một giao dịch: mọi phiên chưa có waiter cùng được gán một người, `acceptedAt` giống nhau; kiểm tra khu ở bàn đầu tiên của đơn, lỗi thì không bàn nào được nhận; waiter khác không nhận lẻ được bàn còn lại. Mobile luôn hiện một nút "Tiếp nhận cả N bàn" cho cả nhóm, kể cả khi đang xem một bàn. `accept-tables` giữ lại cho app cũ (từ chối cả danh sách nếu có bàn đã có người nhận).

**Món đặt trước [ĐÃ CHỐT]:** khi check-in, món đặt trước đã được bếp làm sẵn và được chuyển thẳng thành đợt gọi 1 trên bàn đầu tiên, ở trạng thái READY (hoặc PREPARING nếu bếp chưa xong). Waiter bất kỳ bưng ngay, kể cả trước khi có người nhận bàn. Waiter **không sửa số lượng** món đặt trước; khách muốn thêm thì gọi đợt mới, tính giá hiện tại. Chi tiết: `../05-preorder-design.md` mục 3.4.
**[ĐÃ LÀM, T5]** Món đặt trước không còn vào giỏ nháp. Check-in tạo sẵn đợt 1 trên bàn đầu tiên, món giữ trạng thái bếp (READY, PREPARING, hoặc SUBMITTED nếu bếp chưa làm) và giá lúc đặt; thông báo `RESERVATION_ARRIVED` ghi số món sẵn sàng. Waiter nào cũng bưng được món READY, kể cả trước khi có người nhận bàn. Nhận bàn không tạo thêm gì; đợt 1 chuyển sang tên waiter nhận bàn. Waiter không sửa số lượng món đặt trước (món đã gửi không sửa được); khách muốn thêm thì gọi đợt mới.

### 3.3 Gọi món
1. Thêm món vào **giỏ riêng** (`add-draft`): món phải AVAILABLE và danh mục đang hiện; số lượng mặc định 1.
2. Sửa số lượng (1–999, số nguyên) và ghi chú (`edit-draft`); chỉ sửa giỏ của mình.
3. Bỏ món khỏi giỏ (`remove-draft`). Món đặt trước phải chọn lý do: "Khách bỏ" hoặc "Hết món".
4. Gửi bếp (`submit`): mọi món trong giỏ phải còn bán; giá chốt theo thực đơn tại thời điểm gửi; tạo một **đợt gọi** có số thứ tự. Bếp nhận `NEW_ORDER`.

**Điều kiện chung để gọi món:** phiên OPEN, khách chưa rời, bàn đã có người phụ trách, hóa đơn chưa có thanh toán nào (ngoài cọc).
**Waiter khác hỗ trợ:** waiter bất kỳ gọi món được cho bàn đã có người phụ trách; người phụ trách nhận thông báo "Có người hỗ trợ bàn của bạn".
**Bàn ghép [ĐÃ CHỐT, ĐÃ LÀM]:** món gọi cho nhóm ghép thuộc về hóa đơn, không gắn với bàn. Màn chi tiết có một danh sách món chung (không tab/chip theo bàn) và một nút "Gọi món" không hỏi bàn. Lệnh `add-draft`/`edit-draft`/`remove-draft`/`submit` gửi `sessionId` của bất kỳ bàn nào trong nhóm, backend đưa vào bàn đại diện (giỏ và đợt gọi nằm ở đó). `serve`, `request-cancel`, `request-priority` nhận món/đơn của cả hóa đơn. Snapshot: đơn có `billId` và `tableCode` là bàn đại diện; giỏ có `billId`; hóa đơn có `representativeSessionId`, `representativeTableId`, `tableCount`.

### 3.4 Hủy món (`request-cancel`)
Chỉ trên bàn của mình, bắt buộc có lý do.
- **[ĐÃ CHỐT, ĐÃ LÀM 12/12, thay T20]** Món **chưa ra** (`SUBMITTED`, `PREPARING`, `READY`): hủy ngay, không cần duyệt (khách không cần nữa). Món sang `CANCELLED`, hóa đơn tính lại, bếp nhận `ITEM_CANCELLED`.
- Món **đã ra** (`SERVED`, ví dụ ăn rồi mới thấy lỗi): tạo yêu cầu `CANCEL_ITEM` chờ **thu ngân hoặc quản lý** duyệt; món giữ trạng thái tới khi duyệt. Duyệt thì món `CANCELLED` và bị trừ khỏi hóa đơn cuối; từ chối thì giữ nguyên. Waiter nhận `REQUEST_DECIDED`. Mobile: nút "Hủy món" cho mọi món còn tính tiền; với món đã ra nút xác nhận là "Gửi yêu cầu hủy".

### 3.5 Ưu tiên đơn (`request-priority`)
Đánh dấu một đợt gọi là ưu tiên kèm lý do; bếp nhận `PRIORITY`.

### 3.6 Bưng món (`serve`, `serve-items`)
Waiter **bất kỳ** bưng được món `READY` của bàn chưa đóng. Hệ thống ghi người bưng (`servedBy`). Món sang `SERVED`.

### 3.7 Thanh toán: waiter không gửi yêu cầu **[ĐÃ CHỐT]**
Waiter **không có** tính năng yêu cầu thanh toán. Khi khách muốn trả, khách ra quầy hoặc waiter báo miệng thu ngân. Thu ngân thu được ngay khi mọi món của hóa đơn đã bưng. Waiter chỉ cần bảo đảm đã bưng hết món (món còn chờ bếp thì thu ngân chưa thu được).
**[ĐÃ LÀM, T16]** Đã xóa lệnh `request-payment`, `withdraw-payment-request` khỏi backend; trạng thái `PAYMENT_REQUESTED` của phiên giữ trong enum, không dùng.

### 3.8 Dọn bàn (`clean`, `clean-tables`)
**Điều kiện:** phải xác nhận (`confirmed = true`); phiên đã CLOSED (hóa đơn đã thanh toán); bàn đang `CLEANING`; không có phiên mới hơn trên bàn.
**Kết quả:** bàn `AVAILABLE`; lễ tân nhận `TABLE_READY`.
**Bàn ghép sau khi khách về [ĐÃ CHỐT]:** thanh toán xong thì **mọi bàn của nhóm** cùng sang `CLEANING`; waiter dọn xong thì từng bàn về `AVAILABLE` ở đúng vị trí ban đầu (ghép chỉ là gộp hóa đơn, không đổi vị trí bàn). Code đã đúng: thanh toán đóng mọi phiên cùng lúc, và mobile có nút dọn cả nhóm `clean-tables` (`components/group-cleaning.tsx`). Chỗ cần lưu ý: (1) `clean-tables` chạy `clean` cho từng bàn, mỗi bàn tự kiểm tra, nên chưa có kiểm tra chung cho cả nhóm; (2) sau khi bàn về AVAILABLE, không còn dấu vết ghép trên giao diện (đúng ý), chỉ còn trong lịch sử hóa đơn.

### 3.9 Đổi bàn (`move`)
Không cần duyệt. Phiên chưa đóng, bàn của mình, bàn mới AVAILABLE và trống, không có yêu cầu ghép/tách đang chờ. Bàn cũ sang `CLEANING`.
**⚠ CHƯA ĐÁP ỨNG:** không kiểm tra bàn mới có đơn đặt sắp đến.

### 3.10 Ghép bàn
**Quy tắc đã chốt [12/12]:** waiter ghép ngay, không ai duyệt, kể cả khi cả hai bàn đã gọi món. Thu ngân nhận `TABLE_CHANGED`.
**Điều kiện chung:** hai phiên đều OPEN, đều do waiter này phụ trách, khác hóa đơn; cả hai hóa đơn chưa giảm giá, chưa có thanh toán (ngoài cọc), không có QR chờ, không có yêu cầu giảm giá chờ duyệt.
**Kết quả:** các bàn của hóa đơn nguồn chuyển sang hóa đơn đích; hóa đơn nguồn `VOIDED`; cọc vẫn được tính.
**Bàn đại diện [ĐÃ CHỐT, ĐÃ LÀM]:** nhóm ghép chỉ hiện "{bàn đại diện} · ghép N bàn", bấm mới xổ danh sách bàn. `merge-requests` và `merge` nhận thêm `representativeTableId` (tùy chọn, phải là bàn của nhóm sau ghép, sai thì 400); để trống thì backend chọn bàn đã có món, nếu không thì bàn đại diện đã chọn trước, nếu không thì bàn đầu tiên. Đổi sau bằng `POST /table-sessions/{id}/representative` `{tableId}`: chỉ waiter phụ trách (403), bàn phải thuộc nhóm (400), hóa đơn phải OPEN; giỏ chưa gửi chuyển theo bàn đại diện.
**[ĐÃ LÀM 12/12]** `POST /table-sessions/{id}/merge-requests` của waiter luôn ghép ngay: 200, `executed: true` kèm `billId`, `billCode`. `POST .../merge` cũng vậy. Luật chặn (giảm giá, đã thanh toán, QR chờ, bàn người khác) giữ nguyên.

### 3.11 Tách bàn
**Quy tắc đã chốt [12/12]:** waiter tách ngay, không ai duyệt. Thu ngân nhận `TABLE_CHANGED` (đường dẫn là hóa đơn mới).
**Điều kiện:** phiên OPEN của mình; bàn đích khác bàn gốc, AVAILABLE và trống; số khách chuyển sang từ 1 đến ít hơn số khách hiện tại; món chuyển phải đã gửi bếp và chưa bị hủy; số lượng tách ≤ số lượng món. Cùng điều kiện hóa đơn như ghép.
**Kết quả:** bàn mới có phiên và hóa đơn riêng; món được chuyển (hoặc tách số lượng); hai hóa đơn tính lại. Với hóa đơn ghép, món chuyển được chọn trong mọi món của hóa đơn, không chỉ món của bàn đang tách.
**[ĐÃ LÀM 12/12]** `POST /table-sessions/{id}/split-requests` luôn tách ngay: 200, `executed: true`, `billId` là hóa đơn mới. Mobile đã bỏ chữ "chờ duyệt", nút là "Ghép bàn" / "Tách bàn".

## 4. Quy tắc và ràng buộc
- Mỗi waiter có tối đa một giỏ nháp trên mỗi phiên (ràng buộc DB).
- Một bàn chỉ có một phiên mở (ràng buộc DB).
- Hành động trên bàn của người khác: chỉ gọi món, bưng món, dọn bàn; không hủy món, không ghép/tách/đổi.

## 5. Thông báo

| Nhận | Khi nào |
| --- | --- |
| `RESERVATION_ARRIVED` | Lễ tân check-in, chờ nhận bàn |
| `READY` | Bếp làm xong món |
| `ITEM_REJECTED` | Bếp từ chối món |
| `MENU_AVAILABILITY` | Món đổi trạng thái (hết / có lại) |
| `PAYMENT` | Hóa đơn đã thanh toán, bàn chờ dọn |
| `TABLE` | Có người hỗ trợ bàn của mình |
| `TABLE_CHANGE_DECIDED` | Yêu cầu ghép/tách được duyệt hoặc từ chối |

| Gửi | Đến |
| --- | --- |
| `NEW_ORDER`, `ITEM_CANCELLED`, `PRIORITY` | Bếp |
| `TABLE_CHANGE_REQUEST` | Thu ngân, Quản lý |
| `TABLE_READY` | Lễ tân |

## 6. Tương tác với vai trò khác
- **Lễ tân** check-in → Waiter nhận bàn.
- Waiter gửi món → **Bếp** làm → Waiter bưng.
- Waiter bưng hết món → **Thu ngân** thu tiền → Waiter dọn bàn → **Lễ tân** biết bàn trống.
- Waiter xin ghép/tách → **Thu ngân** hoặc **Quản lý** duyệt.

## 7. Chỗ code chưa đáp ứng

| # | Mô tả | Lỗi |
| --- | --- | --- |
| W1 | Backend đã áp quy tắc "chỉ duyệt khi đã gọi món" (T6); mobile chưa đọc `executed` nên vẫn báo "chờ duyệt" | Quyết định mới |
| W2 | Đơn đặt PENDING có bàn không chặn mở bàn vãng lai | #9 |
| W3 | Đổi bàn không kiểm tra đơn đặt sắp đến của bàn mới | |
| W4 | Ưu tiên đơn không kiểm tra phiên còn mở | Thấp |
| W5 | `WaiterOrderController` cho ADMIN nhưng service từ chối | #4 |
