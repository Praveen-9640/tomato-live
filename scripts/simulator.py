#!/usr/bin/env python3
"""Load and race simulator (standard library only). Needs EVAL_ENDPOINTS_ENABLED=true.
Exit code 0 only if every order is delivered with no duplicate assignment or capacity violation."""
import argparse, hashlib, hmac, json, os, random, statistics, sys, threading, time, uuid
import urllib.error, urllib.request
from concurrent.futures import ThreadPoolExecutor

p = argparse.ArgumentParser()
p.add_argument("--url", default="http://localhost:8080")
p.add_argument("--riders", type=int, default=100)
p.add_argument("--orders", type=int, default=300)
p.add_argument("--capacity", type=int, default=2)
p.add_argument("--timeout", type=int, default=300, help="seconds")
args = p.parse_args()

def secret():
    if os.getenv("PAYMENT_WEBHOOK_SECRET"):
        return os.environ["PAYMENT_WEBHOOK_SECRET"]
    if os.path.exists(".env"):
        for line in open(".env", encoding="utf-8"):
            if line.startswith("PAYMENT_WEBHOOK_SECRET="):
                return line.split("=", 1)[1].strip()
    sys.exit("Set PAYMENT_WEBHOOK_SECRET")

SECRET = secret()

def call(method, path, token=None, body=None, headers=None):
    data = body if isinstance(body, bytes) else None if body is None else json.dumps(body).encode()
    h = {"Content-Type": "application/json", **(headers or {})}
    if token:
        h["Authorization"] = "Bearer " + token
    try:
        with urllib.request.urlopen(urllib.request.Request(args.url + path, data, h, method=method), timeout=30) as r:
            text = r.read()
            return r.status, json.loads(text) if text else None
    except urllib.error.HTTPError as e:
        return e.code, None
    except OSError:
        return 0, None

def must(*a, **k):
    status, body = call(*a, **k)
    if status not in (200, 201, 204):
        raise RuntimeError(f"{a[0]} {a[1]} returned {status}")
    return body

center = {"lat": 16.5, "lng": 80.6}
actors = must("POST", "/api/eval/actors", body={"riders": args.riders, "restaurants": 10, "customers": 100,
                                              "near": center, "rider_capacity": args.capacity})
riders = {r["id"]: r for r in actors["riders"]}
positions = {i: [center["lat"] + random.uniform(-.008, .008), center["lng"] + random.uniform(-.008, .008)]
             for i in riders}
restaurants = actors["restaurants"]
menus = {r["id"]: must("GET", f"/api/restaurants/{r['id']}/menu", r["token"]) for r in restaurants}

lock = threading.Lock()
stop = threading.Event()
orders, ready_at, assigned, dispatch_times = {}, {}, {}, []
held = {i: 0 for i in riders}
delivered = set()
problems, errors = [], []

def ping():
    with ThreadPoolExecutor(20) as pool:
        def one(rider_id):
            pos = positions[rider_id]
            pos[0] += random.uniform(-.0002, .0002)
            pos[1] += random.uniform(-.0002, .0002)
            call("POST", f"/api/riders/{rider_id}/location", riders[rider_id]["token"],
                 {"lat": pos[0], "lng": pos[1]})
        while not stop.is_set():
            started = time.time()
            list(pool.map(one, riders))
            stop.wait(max(0, 5 - (time.time() - started)))

def place(n):
    try:
        restaurant, customer = random.choice(restaurants), random.choice(actors["customers"])
        item = random.choice(menus[restaurant["id"]])
        order = must("POST", "/api/orders", customer["token"],
                     {"restaurant_id": restaurant["id"], "items": [{"menu_item_id": item["id"], "quantity": 1}],
                      "delivery": center}, {"Idempotency-Key": str(uuid.uuid4())})
        body = json.dumps({"id": "evt_" + uuid.uuid4().hex, "type": "payment.succeeded",
                           "data": {"order_id": order["id"], "amount": order["total"]}}).encode()
        t = str(int(time.time()))
        sig = hmac.new(SECRET.encode(), t.encode() + b"." + body, hashlib.sha256).hexdigest()
        must("POST", "/api/payments/webhook", body=body, headers={"X-Signature": f"t={t},v1={sig}"})
        with lock:
            orders[order["id"]] = restaurant
            ready_at[order["id"]] = time.time()
        must("POST", f"/api/orders/{order['id']}/status", restaurant["token"], {"status": "READY"})
    except Exception as e:
        errors.append(f"order {n}: {e}")

def deliver(rider_id, order_id):
    token = riders[rider_id]["token"]
    time.sleep(random.uniform(1, 3))
    must("POST", f"/api/orders/{order_id}/status", token, {"status": "PICKED_UP"})
    time.sleep(random.uniform(1, 3))
    with lock:
        held[rider_id] -= 1  # before the server frees the slot, to avoid false alarms
    must("POST", f"/api/orders/{order_id}/status", token, {"status": "DELIVERED"})
    with lock:
        delivered.add(order_id)

def work(rider_id, deliveries):
    token = riders[rider_id]["token"]
    status, body = call("GET", f"/api/riders/{rider_id}/offers", token)
    for offer in (body or {}).get("offers", []):
        base = f"/api/riders/{rider_id}/offers/{offer['offer_id']}"
        if random.random() < .03:
            call("POST", base + "/reject", token)
            continue
        other = random.choice([i for i in riders if i != rider_id] or [rider_id])
        if other != rider_id:  # another rider tries to steal the offer
            s, _ = call("POST", f"/api/riders/{other}/offers/{offer['offer_id']}/accept", riders[other]["token"])
            if s == 200:
                problems.append("another rider accepted offer " + offer["offer_id"])
        with ThreadPoolExecutor(2) as pair:  # double-tap accept
            results = list(pair.map(lambda _: call("POST", base + "/accept", token)[0], range(2)))
        if 200 not in results:
            continue
        order_id = offer["order_id"]
        with lock:
            if order_id in assigned:
                if assigned[order_id] != rider_id:
                    problems.append("duplicate assignment of " + order_id)
                continue
            assigned[order_id] = rider_id
            held[rider_id] += 1
            if held[rider_id] > args.capacity:
                problems.append("capacity exceeded by " + rider_id)
            if order_id in ready_at:
                dispatch_times.append(time.time() - ready_at[order_id])
        deliveries.submit(deliver, rider_id, order_id)

started = time.time()
pinger = threading.Thread(target=ping, daemon=True)
pinger.start()
futures = []
with ThreadPoolExecutor(20) as placing, ThreadPoolExecutor(20) as polling, ThreadPoolExecutor(200) as deliveries:
    for n in range(args.orders):
        futures.append(placing.submit(place, n))
    class Tracked:
        items = []
        def submit(self, *a):
            self.items.append(deliveries.submit(*a))
    tracked = Tracked()
    while time.time() - started < args.timeout:
        list(polling.map(lambda r: work(r, tracked), riders))
        print(f"\rplaced {len(orders)}  assigned {len(assigned)}  delivered {len(delivered)}", end="", flush=True)
        if all(f.done() for f in futures) and len(delivered) >= len(orders):
            break
        time.sleep(.5)
stop.set()
errors += [f"delivery: {f.exception()}" for f in tracked.items if f.exception()]

print(f"\n\nElapsed            {time.time() - started:.1f}s")
print(f"Orders             {len(orders)}/{args.orders}")
print(f"Assigned           {len(assigned)}")
print(f"Delivered          {len(delivered)}")
if dispatch_times:
    ordered = sorted(dispatch_times)
    print(f"Ready to accepted  avg {statistics.mean(ordered):.2f}s  p95 {ordered[int(.95 * (len(ordered) - 1))]:.2f}s"
          f"  max {ordered[-1]:.2f}s  (includes waiting for free capacity)")
print(f"Violations         {len(problems)}")
print(f"Request errors     {len(errors)}")
for line in (problems + errors)[:20]:
    print("  -", line)
sys.exit(0 if len(delivered) == args.orders and not problems and not errors else 1)
