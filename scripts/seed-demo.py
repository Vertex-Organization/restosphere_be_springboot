#!/usr/bin/env python3
"""Nap du lieu demo qua chinh API cua backend dang chay (chi dung cho database demo).

Chay backend bang scripts/demo-backend.ps1 roi chay:
    python scripts/seed-demo.py
Script chi chay tren database con trong (chua co nhan vien nao ngoai admin).
Muon lam lai: chay backend voi -Reset.
"""

import datetime
import json
import os
import sys
import urllib.error
import urllib.request
import uuid

BASE = os.environ.get("DEMO_API", "http://localhost:8080")
# Tai khoan demo, chi ton tai tren database demo.
PASSWORD = "Demo@123456"
ADMIN = "admin@restosphere.demo"
STAFF = [
    ("manager@restosphere.demo", "Trần Minh Quân", "MANAGER", "0901000001"),
    ("letan@restosphere.demo", "Lê Thu Trang", "RECEPTIONIST", "0901000002"),
    ("phucvu@restosphere.demo", "Nguyễn Văn Nam", "WAITER", "0901000003"),
    ("phucvu2@restosphere.demo", "Phạm Thu Hà", "WAITER", "0901000004"),
    ("bep@restosphere.demo", "Võ Đức Huy", "KITCHEN", "0901000005"),
    ("thungan@restosphere.demo", "Đỗ Ngọc Lan", "CASHIER", "0901000006"),
]
VIETNAM = datetime.timezone(datetime.timedelta(hours=7))


def call(method, path, body=None, token=None):
    data = None if body is None else json.dumps(body).encode()
    request = urllib.request.Request(BASE + path, method=method, data=data)
    request.add_header("Content-Type", "application/json")
    if token:
        request.add_header("Authorization", "Bearer " + token)
    try:
        with urllib.request.urlopen(request) as response:
            raw = response.read()
    except urllib.error.HTTPError as error:
        detail = error.read().decode("utf-8", "replace")
        raise SystemExit("LOI %s %s -> %s %s" % (method, path, error.code, detail[:500]))
    except urllib.error.URLError as error:
        raise SystemExit("Khong goi duoc %s (%s). Backend demo da chay chua?" % (BASE, error.reason))
    return json.loads(raw) if raw else None


def login(email):
    return call("POST", "/api/v1/auth/login", {"email": email, "password": PASSWORD})["accessToken"]


def command(token, **payload):
    return call("POST", "/api/v1/workspaces/staff/commands", payload, token)


def utc(moment):
    return moment.astimezone(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")


class Demo:
    def __init__(self):
        self.admin = login(ADMIN)
        if len(call("GET", "/api/v1/admin/employees", token=self.admin)) > 1:
            raise SystemExit("Database da co du lieu. Chay lai backend voi -Reset roi seed lai.")
        for email, name, role, phone in STAFF:
            call(
                "POST",
                "/api/v1/admin/employees",
                {"fullName": name, "email": email, "phone": phone, "role": role, "password": PASSWORD},
                self.admin,
            )
        self.manager = login("manager@restosphere.demo")
        self.reception = login("letan@restosphere.demo")
        self.waiter = login("phucvu@restosphere.demo")
        self.waiter2 = login("phucvu2@restosphere.demo")
        self.kitchen = login("bep@restosphere.demo")
        self.cashier = login("thungan@restosphere.demo")

    # Mat bang cho phep 6 / 6 / 12 ban moi khu, du lieu mau cu co nhieu hon.
    def tidy_floor(self):
        tables = {t["code"]: t for t in call("GET", "/api/v1/manager/tables", token=self.manager)}
        areas = call("GET", "/api/v1/areas", token=self.manager)
        for code in ("A07", "A08", "A09", "D01", "D02"):
            if code in tables:
                call("DELETE", "/api/v1/tables/" + tables.pop(code)["id"], token=self.manager)
        for area in areas:
            if area["name"].startswith("Khu D"):
                call("DELETE", "/api/v1/areas/" + area["id"], token=self.manager)
        for code, slot in (("A05", 4), ("A06", 5), ("B05", 4), ("B06", 5)):
            table = tables[code]
            call(
                "PATCH",
                "/api/v1/tables/%s/position" % table["id"],
                {"areaId": table["areaId"], "floorSlot": slot},
                self.manager,
            )
        self.tables = {t["code"]: t for t in call("GET", "/api/v1/manager/tables", token=self.manager)}
        items = call("GET", "/api/v1/menu/items")
        self.menu = {i["name"]: i for i in items}

    def table(self, code):
        return self.tables[code]["id"]

    def dish(self, name):
        return self.menu[name]["id"]

    def discount_code(self):
        now = datetime.datetime.now(VIETNAM)
        call(
            "POST",
            "/api/v1/manager/discount-codes",
            {
                "code": "DEMO10",
                "mode": "PERCENT",
                "value": 10,
                "minSubtotal": 200000,
                "maxDiscount": 200000,
                "startsAt": utc(now - datetime.timedelta(days=1)),
                "endsAt": utc(now + datetime.timedelta(days=60)),
                "usageLimit": 100,
            },
            self.manager,
        )

    def restaurant_profile(self):
        call(
            "PUT",
            "/api/v1/admin/restaurant",
            {
                "name": "The Sea's Crown",
                "description": "Nhà hàng hải sản (dữ liệu demo).",
                "address": "123 Đường Biển, TP. Hồ Chí Minh",
                "hotline": "0900 000 000",
                "email": "lienhe@restosphere.demo",
            },
            self.admin,
        )

    def open_shift(self):
        call("POST", "/api/v1/cashier/shifts/open", {"openingFloat": 2000000}, self.cashier)

    def open_table(self, code, guests, guest_name):
        result = call(
            "POST",
            "/api/v1/waiter/tables/open",
            {"tableIds": [self.table(code)], "guests": guests, "guestName": guest_name},
            self.waiter,
        )
        return result["opened"]["sessions"][0]["id"]

    def order(self, session, dishes):
        """dishes: [(ten mon, so luong)]; tra ve id cac mon vua gui bep."""
        before = {i["id"] for i in self.kitchen_items(session)}
        for name, quantity in dishes:
            state = command(self.waiter, type="add-draft", sessionId=session, menuItemId=self.dish(name))["data"]
            if quantity != 1:
                draft = [
                    d
                    for d in state["drafts"]
                    if d["sessionId"] == session and d["menuItemId"] == self.dish(name)
                ][-1]
                command(
                    self.waiter,
                    type="edit-draft",
                    sessionId=session,
                    draftId=draft["id"],
                    quantity=quantity,
                    note="",
                )
        command(self.waiter, type="submit", sessionId=session)
        return [i["id"] for i in self.kitchen_items(session) if i["id"] not in before]

    def kitchen_items(self, session):
        orders = call("GET", "/api/v1/kitchen/orders", token=self.kitchen)
        return [i for o in orders if o["sessionId"] == session for i in o["items"]]

    def cook(self, session, ids, step):
        refs = [{"id": i["id"], "version": i["version"]} for i in self.kitchen_items(session) if i["id"] in ids]
        call("POST", "/api/v1/kitchen/items/" + step, {"items": refs}, self.kitchen)

    def serve(self, session, ids):
        for item in ids:
            command(self.waiter, type="serve", sessionId=session, itemId=item)

    def cook_and_serve(self, session, ids):
        self.cook(session, ids, "start")
        self.cook(session, ids, "complete")
        self.serve(session, ids)

    def bill_of(self, session):
        bills = call("GET", "/api/v1/cashier/bills", token=self.cashier)
        return next(b for b in bills if b["sessionId"] == session)

    def pay_cash(self, session):
        bill = self.bill_of(session)
        call(
            "POST",
            "/api/v1/cashier/bills/%s/payments/cash" % bill["id"],
            {
                "billVersion": bill["version"],
                "amount": bill["outstanding"],
                "tendered": bill["outstanding"],
                "idempotencyKey": str(uuid.uuid4()),
            },
            self.cashier,
        )

    def history(self):
        """Hai hoa don da thanh toan de bao cao co so lieu."""
        for code, guests, name, dishes in (
            ("A01", 2, "Anh Bình", [("Cơm chiên hải sản", 2), ("Trà đào", 2)]),
            ("A02", 2, "Chị Mai", [("Lẩu Thái hải sản", 1), ("Bia tươi", 4)]),
        ):
            session = self.open_table(code, guests, name)
            self.cook_and_serve(session, self.order(session, dishes))
            self.pay_cash(session)
            command(self.waiter, type="clean", sessionId=session, confirmed=True)

    def live_tables(self):
        # B01: dang an, bep con mon cho lam va dang lam.
        session = self.open_table("B01", 4, "Gia đình anh Phúc")
        ids = self.order(session, [("Tôm nướng", 1), ("Mực hấp gừng", 1), ("Nước cam", 4)])
        self.cook_and_serve(session, ids[2:])
        self.cook(session, ids[:1], "start")
        # B02: da an xong, cho thu ngan tinh tien.
        session = self.open_table("B02", 3, "Anh Khoa")
        self.cook_and_serve(session, self.order(session, [("Bò lúc lắc", 1), ("Cơm chiên hải sản", 2), ("Nước suối", 3)]))

    def reservation(self, name, phone, start, guests, tables=(), preorder=()):
        area = next((t["areaId"] for t in self.tables.values() if t["code"] in tables[:1]), "")
        data = {
            "customer": {"name": name, "phone": phone},
            "startsAt": utc(start),
            "guests": guests,
            "areaId": area,
            "notes": "",
        }
        if tables:
            data["tableIds"] = [self.table(code) for code in tables]
        if preorder:
            data["preorder"] = [{"menuItemId": self.dish(n), "quantity": q} for n, q in preorder]
        return command(self.reception, type="create", input=data)["reservationId"]

    def pay_deposit_cash(self, reservation):
        command(self.reception, type="deposit-cash", id=reservation)
        due = call("GET", "/api/v1/cashier/deposits/pending", token=self.cashier)
        deposit = next(d for d in due if reservation in (d.get("id"), d.get("reservationId")))
        amount = deposit.get("amount", deposit.get("depositAmount"))
        call(
            "POST",
            "/api/v1/cashier/reservations/%s/deposit/cash" % reservation,
            {"tendered": amount, "idempotencyKey": str(uuid.uuid4())},
            self.cashier,
        )

    def reservations(self):
        now = datetime.datetime.now(VIETNAM).replace(second=0, microsecond=0)
        soon = now + datetime.timedelta(minutes=45)
        soon -= datetime.timedelta(minutes=soon.minute % 5)
        # 1) Sap den, da coc, co mon dat truoc: demo le tan check-in va bep lam truoc.
        first = self.reservation(
            "Nguyễn Hoàng Anh", "0912345678", soon, 4, ("B03",), [("Lẩu Thái hải sản", 1), ("Tôm sốt tỏi", 1)]
        )
        self.pay_deposit_cash(first)
        # 2) Doan dong, hai ban phong rieng, da xac nhan.
        tonight = soon + datetime.timedelta(hours=4)
        second = self.reservation("Công ty Sao Mai", "0987654321", tonight, 14, ("C01", "C04"))
        command(self.reception, type="confirm", id=second)
        # 3) Khach dat tren web cho toi mai, dang cho le tan xac nhan.
        tomorrow = (now + datetime.timedelta(days=1)).replace(hour=19, minute=0)
        call(
            "POST",
            "/api/v1/reservations",
            {
                "name": "Trần Bảo Ngọc",
                "phone": "0933222111",
                "email": "",
                "guests": 2,
                "areaId": "",
                "date": tomorrow.strftime("%Y-%m-%d"),
                "time": tomorrow.strftime("%H:%M"),
                "note": "Sinh nhật, xin bàn gần cửa sổ",
            },
        )
        return soon, tonight


def main():
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8")
    demo = Demo()
    print("Tai khoan: xong")
    demo.restaurant_profile()
    demo.tidy_floor()
    demo.discount_code()
    demo.open_shift()
    print("Mat bang, ma giam gia DEMO10, ca thu ngan: xong")
    demo.history()
    print("2 hoa don da thanh toan: xong")
    demo.live_tables()
    print("Ban B01 dang an, ban B02 cho tinh tien: xong")
    soon, tonight = demo.reservations()
    print("3 lich dat: %s (da coc, ban B03), %s (doan 14), toi mai 19:00 (web)"
          % (soon.strftime("%H:%M"), tonight.strftime("%H:%M")))
    print("\nMat khau chung: " + PASSWORD)
    for email, name, role, _ in [(ADMIN, "Administrator", "ADMIN", "")] + STAFF:
        print("  %-13s %s" % (role, email))


if __name__ == "__main__":
    main()
