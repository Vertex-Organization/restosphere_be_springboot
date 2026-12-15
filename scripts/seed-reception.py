#!/usr/bin/env python3
"""Nap du lieu luong le tan (moi trang thai dat ban, ban, thong bao) qua API backend dev dang chay.

    python scripts/seed-reception.py           # them du lieu
    python scripts/seed-reception.py --reset   # xoa du lieu van hanh cu roi nap lai

Chi dung cho DB dev. Cac ca tre / khong den / qua han coc duoc lui gio thang trong DB,
scheduler (moi phut) se xu ly tiep nen doi 1-2 phut sau khi chay.
"""

import datetime
import json
import os
import subprocess
import sys
import urllib.error
import urllib.request
import uuid

BASE = os.environ.get("API", "http://localhost:8080")
CONTAINER = os.environ.get("PG_CONTAINER", "restosphere-postgres-1")
PASSWORD = "123456"
ADMIN = ("admin@gmail.com", PASSWORD)
STAFF = [
    ("letan@gmail.com", "Lễ Tân", "RECEPTIONIST", "0123456789"),
    ("phucvu@gmail.com", "Phục Vụ", "WAITER", "0900000002"),
    ("bep@gmail.com", "Đầu Bếp", "KITCHEN", "0900000003"),
    ("thungan@gmail.com", "Thu Ngân", "CASHIER", "0900000004"),
]
VN = datetime.timezone(datetime.timedelta(hours=7))


def call(method, path, body=None, token=None, ok_fail=False):
    data = None if body is None else json.dumps(body).encode()
    req = urllib.request.Request(BASE + path, method=method, data=data)
    req.add_header("Content-Type", "application/json")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    try:
        with urllib.request.urlopen(req) as res:
            raw = res.read()
    except urllib.error.HTTPError as e:
        detail = e.read().decode("utf-8", "replace")[:400]
        if ok_fail:
            print("   (bo qua) %s %s -> %s %s" % (method, path, e.code, detail))
            return None
        raise SystemExit("LOI %s %s -> %s %s" % (method, path, e.code, detail))
    return json.loads(raw) if raw else None


def login(email):
    return call("POST", "/api/v1/auth/login", {"email": email, "password": PASSWORD})["accessToken"]


def sql(statement):
    subprocess.run(
        ["docker", "exec", "-i", CONTAINER, "sh", "-c", 'psql -q -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"'],
        input=statement.encode(),
        check=True,
    )


def utc(t):
    return t.astimezone(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")


def reset():
    sql(
        "truncate reservations, reservation_items, reservation_tables, table_sessions, orders,"
        " order_items, bills, payments, notifications, notification_reads, audit_logs,"
        " cashier_shifts, approval_requests, incidents, discount_code_redemptions cascade;"
        " update restaurant_tables set status='AVAILABLE';"
        " update restaurant_settings set revision=revision+1;"
    )
    print("Da xoa du lieu van hanh cu.")


class Seed:
    def __init__(self):
        admin = call("POST", "/api/v1/auth/login", {"email": ADMIN[0], "password": ADMIN[1]})["accessToken"]
        have = {e["email"] for e in call("GET", "/api/v1/admin/employees", token=admin)}
        for email, name, role, phone in STAFF:
            if email not in have:
                call("POST", "/api/v1/admin/employees",
                     {"fullName": name, "email": email, "phone": phone, "role": role, "password": PASSWORD}, admin)
        self.rec, self.waiter, self.kitchen, self.cashier = (login(s[0]) for s in STAFF)
        state = self.state()
        self.tables = {t["code"]: t["id"] for t in state["tables"]}
        self.areas = {a["name"][:5]: a["id"] for a in state["areas"]}
        self.menu = {m["name"]: m["id"] for m in call("GET", "/api/v1/menu/items")}
        if not any(s.get("closedAt") is None for s in call("GET", "/api/v1/cashier/shifts", token=self.cashier, ok_fail=True) or []):
            call("POST", "/api/v1/cashier/shifts/open", {"openingFloat": 2000000}, self.cashier, ok_fail=True)
        self.now = datetime.datetime.now(VN).replace(second=0, microsecond=0)
        self.now += datetime.timedelta(minutes=5 - self.now.minute % 5)
        self.d1 = (self.now + datetime.timedelta(days=1)).replace(hour=0, minute=0)
        self.d2 = self.d1 + datetime.timedelta(days=1)

    def state(self):
        return call("GET", "/api/v1/workspaces/staff", token=self.rec)

    def cmd(self, token, **payload):
        return call("POST", "/api/v1/workspaces/staff/commands", payload, token)

    def at(self, minutes):
        return self.now + datetime.timedelta(minutes=minutes)

    def day(self, base, hour, minute=0):
        return base.replace(hour=hour, minute=minute)

    def create(self, name, phone, start, guests, tables=(), preorder=(), counter=False, area="", **extra):
        data = {"customer": {"name": name, "phone": phone}, "startsAt": utc(start), "guests": guests,
                "areaId": area, "notes": extra.get("notes", ""), "email": extra.get("email", ""),
                "occasion": extra.get("occasion", ""), "specialRequests": extra.get("special", "")}
        if tables:
            data["tableIds"] = [self.tables[c] for c in tables]
        if preorder:
            data["preorder"] = [{"menuItemId": self.menu[n], "quantity": q} for n, q in preorder]
        if counter:
            data["counter"] = True
        return self.cmd(self.rec, type="create", input=data)["reservationId"]

    def web(self, name, phone, start, guests, items=(), note="", email=""):
        body = {"name": name, "phone": phone, "email": email, "guests": guests, "areaId": "",
                "date": start.strftime("%Y-%m-%d"), "time": start.strftime("%H:%M"), "note": note,
                "items": [{"dishId": self.menu[n], "quantity": q} for n, q in items]}
        res = call("POST", "/api/v1/reservations", body, ok_fail=True)
        return res and res["code"]

    def id_of(self, code):
        return next(r["id"] for r in self.state()["reservations"] if r["code"] == code)

    def pay_deposit(self, rid):
        self.cmd(self.rec, type="deposit-cash", id=rid)
        due = call("GET", "/api/v1/cashier/deposits/pending", token=self.cashier)
        amount = next(d["amount"] for d in due if d["reservationId"] == rid)
        call("POST", "/api/v1/cashier/reservations/%s/deposit/cash" % rid,
             {"tendered": amount, "idempotencyKey": str(uuid.uuid4())}, self.cashier)

    def session_of(self, rid=None, table=None):
        for s in self.state()["tableSessions"]:
            if (rid and s["reservationId"] == rid) or (table and s["tableId"] == self.tables[table]):
                if s.get("closedAt") is None:
                    return s["id"]
        raise SystemExit("Khong tim thay phien ban")

    def close_bill(self, session):
        bill = next(b for b in call("GET", "/api/v1/cashier/bills", token=self.cashier) if b["sessionId"] == session)
        call("POST", "/api/v1/cashier/bills/%s/close-zero" % bill["id"], {}, self.cashier)

    def shift(self, rid, minutes_ago):
        sql("update reservations set starts_at=now()-interval '%d minutes', ends_at=now()+interval '%d minutes'"
            " where id='%s';" % (minutes_ago, 120 - minutes_ago, rid))

    def run(self):
        P = [("Lẩu Thái hải sản", 1), ("Tôm sốt tỏi", 1), ("Mực hấp gừng", 1), ("Nước cam", 4)]
        small = [("Cơm chiên hải sản", 2), ("Trà đào", 2)]
        out = []

        # --- Ban (so do) ---
        call("PATCH", "/api/v1/tables/%s/status" % self.tables["A06"], {"status": "OUT_OF_SERVICE"}, self.rec)
        call("POST", "/api/v1/waiter/tables/open",
             {"tableIds": [self.tables["A04"]], "guests": 2, "guestName": "Khách vãng lai"}, self.waiter)
        call("POST", "/api/v1/waiter/tables/open",
             {"tableIds": [self.tables["A03"]], "guests": 2, "guestName": "Khách vãng lai đã trả"}, self.waiter)
        self.close_bill(self.session_of(table="A03"))
        out.append("Ban A04 OCCUPIED (vang lai), A03 CLEANING (cho don), A06 OUT_OF_SERVICE, khu D dang dong")

        # --- Hom nay ---
        r = self.create("Phạm Gia Huy", "0911000001", self.at(20), 2, ("A01",), notes="Khách quen")
        self.cmd(self.rec, type="confirm", id=r)
        self.cmd(self.rec, type="check-in", id=r, actualGuests=2)
        self.cmd(self.waiter, type="accept", sessionId=self.session_of(rid=r))
        out.append("SEATED: Pham Gia Huy, ban A01, phuc vu da nhan ban")

        r = self.create("Lê Minh Châu", "0911000002", self.at(15), 2, ("A02",))
        self.cmd(self.rec, type="confirm", id=r)
        self.cmd(self.rec, type="check-in", id=r, actualGuests=2)
        s = self.session_of(rid=r)
        self.cmd(self.waiter, type="accept", sessionId=s)
        self.close_bill(s)
        self.cmd(self.waiter, type="clean", sessionId=s, confirmed=True)
        out.append("COMPLETED: Le Minh Chau, ban A02 da don xong (thong bao TABLE_READY)")

        r = self.create("Trần Thu Hà", "0911000003", self.at(30), 4, ("B01",), email="thuha@example.com",
                        occasion="Kỷ niệm ngày cưới", special="Xin bàn yên tĩnh, có nến")
        self.cmd(self.rec, type="confirm", id=r)
        out.append("CONFIRMED check-in duoc ngay: Tran Thu Ha, B01, +30 phut (co dip dac biet, yeu cau)")

        r = self.create("Nguyễn Hoàng Anh", "0911000004", self.at(50), 4, ("B03",), P)
        self.pay_deposit(r)
        items = {i["name"]: i for p in call("GET", "/api/v1/kitchen/preorders", token=self.kitchen)
                 if p["id"] == r for i in p["items"]}
        ref = lambda n: {"id": items[n]["id"], "version": items[n]["version"]}
        call("POST", "/api/v1/kitchen/preorders/items/start", {"items": [ref("Lẩu Thái hải sản"), ref("Tôm sốt tỏi")]}, self.kitchen)
        items = {i["name"]: i for p in call("GET", "/api/v1/kitchen/preorders", token=self.kitchen)
                 if p["id"] == r for i in p["items"]}
        call("POST", "/api/v1/kitchen/preorders/items/complete", {"items": [ref("Tôm sốt tỏi")]}, self.kitchen)
        call("POST", "/api/v1/kitchen/preorders/items/%s/reject" % items["Mực hấp gừng"]["id"],
             {"version": items["Mực hấp gừng"]["version"], "reason": "Hết mực tươi hôm nay"}, self.kitchen)
        out.append("CONFIRMED da coc + mon dat truoc 4 trang thai (READY/PREPARING/REJECTED/WAITING): Nguyen Hoang Anh, B03, +50 phut")

        r = self.create("Võ Thanh Tùng", "0911000005", self.at(60), 4, ("B02",))
        self.cmd(self.rec, type="confirm", id=r)
        self.shift(r, 16)
        out.append("Khach tre 16 phut -> he thong nha ban B02 (HOLD_EXPIRED), sau 14 phut nua thanh NO_SHOW: Vo Thanh Tung")

        r = self.create("Đặng Quốc Bảo", "0911000006", self.at(70), 6, ("B05",))
        self.cmd(self.rec, type="confirm", id=r)
        self.shift(r, 40)
        out.append("NO_SHOW (he thong tu danh dau, AUTO_NO_SHOW): Dang Quoc Bao")

        self.create("Bùi Thị Lan", "0911000007", self.at(25), 2)
        out.append("PENDING sap den chua ban -> he thong tu xep ban (TABLE_AUTO_ASSIGNED): Bui Thi Lan, +25 phut")

        r = self.create("Hồ Văn Nam", "0911000008", self.at(80), 2)
        self.shift(r, 40)
        out.append("PENDING qua gio chua xac nhan -> tu HUY 'Qua gio chua xac nhan': Ho Van Nam")

        r = self.create("Mai Phương", "0911000009", self.day(self.d1, 20), 2, preorder=small)
        sql("update reservations set deposit_due_at=now()-interval '1 minute' where id='%s';" % r)
        out.append("PENDING qua han coc -> tu HUY (DEPOSIT_EXPIRED): Mai Phuong")

        # --- Ngay mai ---
        self.web("Trần Bảo Ngọc", "0922000001", self.day(self.d1, 19), 2,
                 note="Sinh nhật, xin bàn gần cửa sổ", email="baongoc@example.com")
        out.append("WEB PENDING khong coc, cho xac nhan/tu choi: Tran Bao Ngoc (NEW_WEB_RESERVATION)")

        if self.web("Lý Gia Kiệt", "0922000002", self.day(self.d1, 20), 4, items=P[:2]):
            out.append("WEB PENDING cho coc payOS (co mon dat truoc): Ly Gia Kiet")

        r = self.create("Ngô Thị Hạnh", "0922000003", self.day(self.d1, 13), 3, preorder=small)
        self.cmd(self.rec, type="deposit-cash", id=r)
        out.append("PENDING da chuyen thu ngan thu coc tien mat (thu ngan chua thu): Ngo Thi Hanh")

        r = self.create("Phan Đức Long", "0922000004", self.day(self.d1, 12), 4, ("A07",), P[:2])
        self.pay_deposit(r)
        out.append("CONFIRMED da coc tien mat, ban A07: Phan Duc Long")

        r = self.create("Đỗ Khánh Linh", "0922000005", self.day(self.d1, 18), 3, ("A08",))
        self.cmd(self.rec, type="confirm", id=r)
        self.cmd(self.rec, type="edit", id=r, input={
            "customer": {"name": "Đỗ Khánh Linh", "phone": "0922000005"},
            "startsAt": utc(self.day(self.d1, 18, 30)), "guests": 4, "areaId": "",
            "notes": "Đổi sang 18:30, thêm 1 khách", "tableIds": [self.tables["A08"]]})
        out.append("CONFIRMED ngay mai, da sua (lich su co dong 'sua'), check-in bi chan vi qua som: Do Khanh Linh")

        r = self.create("Công ty Sao Mai", "0922000006", self.day(self.d1, 19), 22, area=self.areas["Khu C"],
                        notes="Tiệc công ty")
        self.cmd(self.rec, type="confirm", id=r)
        out.append("CONFIRMED doan 22 khach, tu ghep ban khu C (TABLES_COMBINED): Cong ty Sao Mai")

        r = self.create("Vũ Hoàng Yến", "0922000007", self.day(self.d1, 21), 2)
        self.cmd(self.rec, type="reject", id=r, reason="Nhà hàng kín chỗ khung giờ này")
        out.append("REJECTED: Vu Hoang Yen")

        r = self.create("Lâm Chí Thanh", "0922000008", self.day(self.d1, 11), 4, ("B04",), P[:2])
        self.pay_deposit(r)
        self.cmd(self.rec, type="cancel", id=r, reason="Khách gọi báo bận việc")
        out.append("CANCELLED boi le tan, da coc -> lich su 'Khong hoan coc': Lam Chi Thanh")

        code = self.web("Tạ Minh Khoa", "0922000009", self.day(self.d1, 17), 2)
        if code:
            call("POST", "/api/v1/reservations/cancel", {"code": code, "phone": "0922000009", "reason": "Đổi kế hoạch"})
            out.append("CANCELLED boi khach qua web (RESERVATION_CANCELLED): Ta Minh Khoa")

        # --- Ngay kia ---
        self.create("Châu Ngọc Trâm", "0933000001", self.day(self.d2, 19), 4, preorder=P[:3])
        out.append("PHONE PENDING cho coc, da tu tao link payOS: Chau Ngoc Tram")

        self.create("Quách Tuấn", "0933000002", self.day(self.d2, 12), 2, preorder=small, counter=True)
        out.append("TAI QUAY (WALK_IN) PENDING cho coc, chua co link: Quach Tuan")

        self.create("Hoàng Mỹ Duyên", "0933000003", self.day(self.d2, 18), 6, ("B04",))
        out.append("PENDING khong coc, da chon san ban B04: Hoang My Duyen")

        self.create("Kiều Anh Dũng", "0933000004", self.day(self.d2, 20), 5, area=self.areas["Khu B"],
                    notes="Muốn ngồi ngoài trời")
        out.append("PENDING khong coc, chon khu B, chua co ban (can gan ban): Kieu Anh Dung")

        print("\n".join(" - " + line for line in out))
        print("\nTai khoan (mat khau %s): %s" % (PASSWORD, ", ".join(s[0] for s in STAFF)))
        print("Doi 1-2 phut de scheduler xu ly cac ca tre / qua han / tu xep ban.")


if __name__ == "__main__":
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8")
    if "--reset" in sys.argv:
        reset()
    Seed().run()
