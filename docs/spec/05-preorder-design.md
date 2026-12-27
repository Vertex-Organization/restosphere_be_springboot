# 05. Thiết kế: món đặt trước

Trạng thái: **quy tắc đã chốt; thiết kế đã chốt hết mục 5; làm bản đầy đủ**. Đã làm: P1 (T0), P2 và phần `PREORDER_FIRE`/`PREORDER_WAITING` của P5 (T4), P4 và phần hủy của P5 (T5), P6 (T2), P3 và phần lễ tân của P8 (T8). P7 (T11), P9 (T14). Chưa làm: phần waiter của P8 (đợt 1 đã sẵn sàng khi check-in, mobile waiter chưa kiểm tra).

## 1. Quy tắc đã chốt

> **Món đặt trước không được xử lý như món gọi tại chỗ. Khách đặt trước thì khi đến nơi, món đã sẵn sàng.**

## 2. Code hiện tại khác quy tắc ở đâu

| Hiện tại | Hệ quả |
| --- | --- |
| Món đặt trước chỉ nằm ở `reservation_items`. Bếp không thấy gì trước khi khách đến. | Bếp không chuẩn bị trước được |
| Khi waiter nhận bàn, món đặt trước được bỏ vào **giỏ nháp** của waiter (`WaiterServiceImpl.accept`); waiter phải bấm gửi bếp. | Khách đến rồi bếp mới bắt đầu làm, chờ như khách vãng lai |
| Waiter sửa được số lượng món đặt trước trong giỏ, và cả phần tăng thêm vẫn giữ giá lúc đặt. | Tính sai tiền |
| Sửa đơn đặt không tính lại cọc (lỗi #6). | Cọc sai |
| Bỏ món đặt trước vì hết hàng thì cọc của món đó vẫn giữ. | Khách mất tiền vì lỗi của nhà hàng |

## 3. Luồng đề xuất **[CHỜ CHỐT]**

### 3.1 Điều kiện để món đặt trước vào bếp
- Chỉ đơn **CONFIRMED** (đã trả cọc nếu cần). Đơn PENDING thì bếp không làm.
- Món đặt trước luôn bắt buộc cọc. **[ĐÃ CHỐT]** Cọc món đặt trước mặc định **100% tiền món** (thay vì 50%), vì bếp làm món trước khi khách đến; khách không đến thì nhà hàng không mất tiền nguyên liệu. Tỷ lệ vẫn là cài đặt `depositRatePercent`, chỉ đổi mặc định.

### 3.2 Bếp thấy trước bao lâu, bắt đầu làm khi nào
- Thêm cài đặt **`preorderLeadMinutes`** (mặc định **30 phút**, **Admin cấu hình được** ở trang Cài đặt hệ thống, đề xuất khoảng 10–180 phút): thời gian bếp cần để làm xong món đặt trước. **[ĐÃ CHỐT: cấu hình được; ĐÃ LÀM ô nhập ở web Admin › Cài đặt › Đặt bàn, 10/12]**
- **Giờ bắt đầu làm** = giờ hẹn − `preorderLeadMinutes`.
- Màn bếp có thêm cột **"Đặt trước"**: hiện các đơn CONFIRMED có giờ hẹn trong **3 giờ tới**, sắp theo giờ bắt đầu làm. Mỗi đơn ghi mã đơn, tên khách, số khách, bàn đã gán, giờ hẹn, giờ bắt đầu làm, danh sách món.
- **[ĐÃ LÀM, T4: API và thông báo; màn bếp web là T8]** Đến giờ bắt đầu làm: bếp nhận thông báo `PREORDER_FIRE` ("Đến giờ làm món đặt trước: RS-...-005, bàn B5, 19:00").
- Bếp có thể bắt đầu sớm hơn nếu muốn. Không có nút tự đẩy món khi khách check-in, vì như vậy lại thành "khách đến mới làm".
- Đề xuất phụ (không bắt buộc cho 7 ngày): lễ tân bấm **"Khách báo đến trễ X phút"** để dời giờ bắt đầu làm, bếp nhận thông báo.

### 3.3 Trạng thái của món đặt trước trước khi có bàn
Lúc này chưa có phiên bàn nên chưa có `Order` thật. Món đặt trước có trạng thái riêng ngay trên `reservation_items`:

```
WAITING ──bếp bắt đầu──► PREPARING ──bếp xong──► READY
   │                         │
   └──────── REJECTED ◄──────┘   (bếp không làm được, có lý do)
   └──────── CANCELLED           (đơn bị hủy / không đến / khách bỏ trước giờ làm)
```

| Từ → Đến | Ai | Điều kiện | Thông báo |
| --- | --- | --- | --- |
| (mới) → WAITING | Khách, Lễ tân | Lúc tạo đơn | |
| WAITING → PREPARING | Bếp | Đơn CONFIRMED | |
| PREPARING → READY | Bếp | | Lễ tân (`PREORDER_READY`) |
| WAITING/PREPARING → REJECTED | Bếp | Lý do 5–200 ký tự | Lễ tân, Quản lý (`PREORDER_REJECTED`), lễ tân gọi báo khách |
| WAITING → CANCELLED | Hệ thống | Đơn CANCELLED / REJECTED / NO_SHOW | Bếp nếu món đã hiện trên cột "Đặt trước" |
| PREPARING/READY → (giữ nguyên) | Hệ thống | Đơn NO_SHOW: món coi như bỏ, cọc không hoàn bù chi phí | Bếp |

### 3.4 Khi khách đến (check-in) **[ĐÃ LÀM, T5]**
1. Lễ tân check-in như cũ.
2. Hệ thống tạo ngay một **Order đợt 1 (đặt trước)** trên **bàn đầu tiên** của đơn, đã ở trạng thái SUBMITTED, **không qua giỏ nháp của waiter**. Mỗi món đặt trước thành một `OrderItem` mang đúng trạng thái bếp: `READY → READY`, `PREPARING → PREPARING`, `WAITING → SUBMITTED`. Món REJECTED/CANCELLED không chuyển.
3. Giá món giữ đúng giá lúc đặt.
4. Thông báo waiter của khu: "Khách đặt đã đến bàn B5, có 4 món đặt trước **sẵn sàng**, bưng ngay".
5. Waiter **bất kỳ** bưng được (như món READY thường), kể cả trước khi có người nhận bàn. Sau đó waiter nhận bàn để phục vụ tiếp.
6. Món đặt trước **không sửa được số lượng** ở bàn. Khách muốn thêm thì gọi đợt mới, tính giá hiện tại.

### 3.5 Giữ món nóng, khách đến trễ, không đến
- Món READY mà quá giờ hẹn + `holdMinutes` (15) khách chưa check-in: bếp và lễ tân nhận `PREORDER_WAITING` ("món đặt trước đang chờ khách trễ"). Bếp tự quyết hâm lại khi khách đến; hệ thống không theo dõi nhiệt độ.
- Khách đến trễ nhưng trước NO_SHOW: check-in bình thường, món chuyển sang bàn như mục 3.4.
- Khách không đến (NO_SHOW sau `noShowMinutes`): món chưa làm → CANCELLED; món đã làm thì bỏ. Cọc không hoàn (đã có trong chính sách). **[ĐÃ LÀM, T5]** Áp dụng cả khi đơn bị hủy hoặc từ chối; bếp nhận `PREORDER_CANCELLED` nếu đơn đã lên màn bếp.

### 3.6 Hết món, sửa đơn, và cọc
- **Trước khi CONFIRMED (chưa trả cọc) [ĐÃ LÀM, T2]:** lễ tân sửa món tự do, **hệ thống tính lại cọc và hạn cọc** (lỗi #6). Nếu số tiền cọc đổi thì link payOS cũ bị hủy; hệ thống **không** tự tạo link mới, lễ tân bấm "tạo link thu cọc" lại. Xóa hết món thì không còn cọc. Đơn PENDING đã trả cọc thì giữ nguyên số cọc.
- **Sau khi CONFIRMED [ĐÃ CHỐT, T2]:** **không đổi danh sách món đặt trước qua lễ tân**: không thêm, không bớt, không đổi số lượng. Lễ tân vẫn gửi được form sửa nếu danh sách món giữ nguyên (dòng món, trạng thái bếp, giá lúc đặt không bị đặt lại); đổi danh sách thì bị từ chối với thông báo nói rõ muốn gọi thêm thì gọi tại bàn. Khách đổi ý thì báo tại bàn; món đã làm vẫn tính tiền.
  - **Thêm món đặt trước qua lễ tân** (đến trước giờ hẹn max(120 phút, `preorderLeadMinutes` + 30)): cọc yêu cầu tính lại theo toàn bộ món, khách cọc bổ sung phần còn thiếu, đơn vẫn CONFIRMED; quá hạn chưa trả thì món thêm vẫn làm và tính vào hóa đơn (`03-business-rules.md` mục 2).
  - **Gọi thêm tại bàn** sau khi khách đến: như món thường, không đụng cọc.
  - Đổi giờ hẹn: chỉ khi **mọi món đặt trước còn WAITING**; giờ bắt đầu làm dời theo. Đơn không có món đặt trước thì đổi giờ tự do.
- Khi sửa đơn, món đã có trên đơn mà sau đó hết hàng không làm lỗi việc sửa; chỉ món **mới thêm** (đơn PENDING) mới bị kiểm tra còn bán hay không.
- **Món đặt trước không làm được (bếp REJECTED, hoặc hết hàng) [ĐÃ CHỐT: hoàn phần cọc tương ứng]:** lỗi thuộc nhà hàng. Món không vào hóa đơn. Phần cọc của món đó:
  - Nếu hóa đơn đủ lớn thì tự trừ vào hóa đơn (cách hiện tại đã làm vì cọc gắn cả vào bill).
  - Nếu cọc lớn hơn hóa đơn thì hóa đơn hiện dòng **"Cọc dư cần hoàn: X đ"** **[ĐÃ LÀM, T11]**. Quy tắc này áp cho **mọi** trường hợp cọc lớn hơn tổng hóa đơn, không riêng món bị từ chối: khi đóng hóa đơn thu ngân bắt buộc chọn hoàn tiền mặt (trừ vào két ca) hoặc ghi nhận khách tự nguyện để lại; quản lý nhận `DEPOSIT_REFUND_DUE`; không hoàn qua payOS (`03-business-rules.md` mục 4a).
- Quản lý chuyển món sang SOLD_OUT/DISCONTINUED khi món đó đang có trong đơn đặt trước CONFIRMED: hiện cảnh báo số đơn bị ảnh hưởng **[ĐÃ LÀM, T14]**. Món đặt trước **vẫn được làm** (nguyên liệu đã giữ), trừ khi bếp chủ động từ chối.

### 3.7 Đơn nhiều bàn
Toàn bộ món đặt trước đi vào bàn đầu tiên (giữ như hiện tại). Waiter phân món ra các bàn khi bưng.

## 4. Việc code cần làm và ước lượng

| # | Việc | Phần | Người | Ước lượng |
| --- | --- | --- | --- | --- |
| P1 | Migration: thêm vào `reservation_items` các cột `status`, `chef_id`, `started_at`, `ready_at`, `rejection_reason`, `version`; thêm `preorder_lead_minutes` (mặc định 30, CHECK 10–180) vào `restaurant_settings`; thêm trường vào `SystemSettingsRequest/Response` và ô nhập ở `AdminSettingsPage` (Công làm phần web, +1 giờ); đổi mặc định `deposit_rate_percent` thành 100 (đã chốt; migration cũng cập nhật dòng cài đặt đang có nếu vẫn là 50) | BE | Thiện (file dùng chung) | 1 giờ |
| P2 | API bếp: `GET /kitchen/preorders` (đơn CONFIRMED trong 3 giờ tới), `POST /kitchen/preorders/items/start`, `/complete`, `/{id}/reject`; kiểm tra version | BE | Tâm | 3–4 giờ |
| P3 | Màn bếp: cột "Đặt trước" có giờ bắt đầu làm, nút bắt đầu/xong/từ chối, đánh dấu đơn đến giờ | Web | Tâm | 3–4 giờ |
| P4 | Check-in: tạo Order SUBMITTED từ món đặt trước kèm trạng thái bếp; **bỏ** đoạn đưa món vào giỏ nháp ở `WaiterServiceImpl.accept`; thông báo waiter có món sẵn sàng | BE | Thái (check-in) + Tâm (waiter) | 2–3 giờ |
| P5 | Scheduler: `PREORDER_FIRE` đúng giờ bắt đầu làm; `PREORDER_WAITING` khi khách trễ; NO_SHOW/hủy thì món WAITING → CANCELLED | BE | Thái | 1–2 giờ |
| P6 | Sửa đơn: tính lại cọc khi PENDING; khóa bớt món đặt trước khi đã CONFIRMED | BE + mobile lễ tân | Thái | 2 giờ |
| P7 | Món đặt trước bị từ chối: dòng "cọc dư cần hoàn" trên hóa đơn và phiếu in | BE + web thu ngân | Nghề | 2 giờ |
| P8 | Mobile: chi tiết đơn của lễ tân hiện trạng thái bếp từng món; waiter thấy món đặt trước là READY để bưng, không sửa số lượng | Mobile | Thái + Tâm | 2–3 giờ |
| P9 | Cảnh báo khi quản lý đổi trạng thái món đang có trong đơn đặt trước | BE + web | Công | 1 giờ |
| P10 | Test tích hợp: đúng giờ hiện ở bếp; check-in chuyển trạng thái; NO_SHOW hủy món; từ chối món tính cọc dư; sửa đơn tính lại cọc | BE | người làm từng phần | 3 giờ |

**Tổng:** khoảng 20–25 giờ công, tức 2–3 ngày nếu Thái và Tâm làm song song. Phù hợp nếu xếp vào ngày 1–3 trong lịch 7 ngày.

**Bản tối thiểu nếu thiếu thời gian (khoảng 1 ngày):** P1 (không cột `chef_id`, `version`), P2 + P3 chỉ có nút "xong", P4, P5 chỉ phần `PREORDER_FIRE`. Bỏ P7, P9; P6 chỉ tính lại cọc.

## 5. Cần nhóm chốt

1. ~~`preorderLeadMinutes` mặc định 30 phút?~~ **Đã chốt:** thời gian làm món cấu hình được, áp chung cho mọi món (`preorderLeadMinutes`, mặc định 30, từ 10 đến 180).
2. ~~Cọc món đặt trước mặc định 100%?~~ **Đã chốt:** 100%, Admin vẫn chỉnh được qua `depositRatePercent`.
3. ~~Sau khi CONFIRMED thì không cho bớt món đặt trước?~~ **Đã chốt:** không cho đổi danh sách món đặt trước (không thêm, không bớt, không đổi số lượng); muốn gọi thêm thì gọi tại bàn.
4. ~~Món đặt trước bị từ chối thì hoàn phần cọc tương ứng?~~ **Đã chốt:** có, trừ vào hóa đơn trước, phần dư hoàn cho khách.
5. ~~Làm bản đầy đủ hay bản tối thiểu?~~ **Đã chốt:** bản đầy đủ (P1–P10).
