"""Mock Hypixel API + NEU repo zip for end-to-end tests of the flipper core.

Usage: python3 mock_server.py PORT NEU_ITEMS_DIR
POST /add_listing  -> adds an underpriced AOTE BIN to page 0 (to test snipe alerts)
"""
import base64, gzip, io, json, os, struct, sys, time, zipfile
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlparse, parse_qs

# ---------------------------------------------------------------- NBT encoding (legacy item format)
def _s(v):
    b = v.encode('utf-8'); return struct.pack('>H', len(b)) + b

def tag(t, name, payload): return bytes([t]) + _s(name) + payload
def compound(items):  # items: list of encoded named tags
    return b''.join(items) + b'\x00'
def t_byte(n, v): return tag(1, n, struct.pack('>b', v))
def t_short(n, v): return tag(2, n, struct.pack('>h', v))
def t_int(n, v): return tag(3, n, struct.pack('>i', v))
def t_str(n, v): return tag(8, n, _s(v))
def t_comp(n, items): return tag(10, n, compound(items))
def t_list_comp(n, comps): return tag(9, n, bytes([10]) + struct.pack('>i', len(comps)) + b''.join(compound(c) for c in comps))

def item_bytes(sb_id, name, extra=None, count=1):
    ea = [t_str('id', sb_id)] + (extra or [])
    item = [t_short('id', 276), t_byte('Count', count),
            t_comp('tag', [t_comp('ExtraAttributes', ea), t_comp('display', [t_str('Name', name)])]),
            t_short('Damage', 0)]
    root = bytes([10]) + _s('') + compound([t_list_comp('i', [item])])
    return base64.b64encode(gzip.compress(root)).decode()

NOW = int(time.time() * 1000)
def auction(uid, sb_id, name, price, extra=None, bin_=True, tier='RARE', start_offset=-3600_000, count=1):
    return {"uuid": uid, "auctioneer": "x", "start": NOW + start_offset, "end": NOW + 86400_000,
            "item_name": name, "tier": tier, "starting_bid": price, "bin": bin_, "claimed": False,
            "item_bytes": item_bytes(sb_id, name, extra, count)}

def t_comp_inline(n, d):  # compound from a dict of int/str values
    return t_comp(n, [t_int(k, v) if isinstance(v, int) else t_str(k, v) for k, v in d.items()])

STARRED = [t_int('upgrade_level', 5), t_int('rarity_upgrades', 1)]  # recomb without enchants: not counted
LOADED = [t_int('upgrade_level', 5), t_int('rarity_upgrades', 1), t_int('hot_potato_count', 15),
          t_comp_inline('enchantments', {"sharpness": 6, "ultimate_wise": 5}),
          t_comp_inline('gems', {"COMBAT_0": "PERFECT", "COMBAT_0_gem": "SAPPHIRE"}), t_str('modifier', 'withered')]

# Rosetta's Boots with a recomb, a Renowned reforge (Dragon Horn), enchants and potato books: networth
# calculators put this near 15M; a buyer pays about what clean boots cost.
ROSETTA_LOADED = [t_int('rarity_upgrades', 1), t_str('modifier', 'renowned'), t_int('hot_potato_count', 10),
                  t_comp_inline('enchantments', {"protection": 5, "growth": 5})]

pet = lambda typ, tier: [t_str('petInfo', json.dumps({"type": typ, "tier": tier, "exp": 1.0}))]
book = lambda ench: [t_comp('enchantments', [t_int(k, v) for k, v in ench.items()])]

PAGE0 = [
    auction("a0000000000000000000000000000001", "ASPECT_OF_THE_END", "Aspect of the End", 300_000),
    auction("a0000000000000000000000000000002", "ASPECT_OF_THE_END", "Aspect of the End", 400_000),
    auction("a0000000000000000000000000000003", "ASPECT_OF_THE_END", "Aspect of the End", 410_000),
    auction("h0000000000000000000000000000001", "HYPERION", "Hyperion", 700_000_000, STARRED),
    auction("h0000000000000000000000000000002", "HYPERION", "Hyperion", 705_000_000, STARRED),
    auction("h0000000000000000000000000000004", "HYPERION", "Hyperion", 600_000_000),
    auction("h0000000000000000000000000000005", "HYPERION", "Withered Hyperion", 550_000_000, LOADED),
    auction("n0000000000000000000000000000001", "ASPECT_OF_THE_END", "Aspect of the End", 100_000, bin_=False),
]
PAGE1 = [
    auction("a0000000000000000000000000000004", "ASPECT_OF_THE_END", "Aspect of the End", 420_000),
    auction("a0000000000000000000000000000005", "ASPECT_OF_THE_END", "Aspect of the End", 450_000),
    auction("p0000000000000000000000000000001", "PET", "[Lvl 100] Ender Dragon", 800_000_000, pet("ENDER_DRAGON", "LEGENDARY"), tier='LEGENDARY'),
    auction("p0000000000000000000000000000002", "PET", "[Lvl 1] Ender Dragon", 500_000_000, pet("ENDER_DRAGON", "LEGENDARY"), tier='LEGENDARY'),
    auction("b0000000000000000000000000000001", "ENCHANTED_BOOK", "Enchanted Book", 2_000_000, book({"ultimate_wise": 5})),
    auction("b0000000000000000000000000000002", "ENCHANTED_BOOK", "Enchanted Book", 1_000, book({"sharpness": 1, "smite": 1})),
    auction("h0000000000000000000000000000003", "HYPERION", "Hyperion", 720_000_000, STARRED),
    auction("r0000000000000000000000000000001", "ROSETTA_BOOTS", "Rosetta's Boots", 150_000),
    auction("r0000000000000000000000000000002", "ROSETTA_BOOTS", "Rosetta's Boots", 160_000),
    auction("r0000000000000000000000000000003", "ROSETTA_BOOTS", "Rosetta's Boots", 170_000),
    auction("r0000000000000000000000000000004", "ROSETTA_BOOTS", "Rosetta's Boots", 200_000),
    auction("r0000000000000000000000000000005", "ROSETTA_BOOTS", "Renowned Rosetta's Boots", 2_000_000, ROSETTA_LOADED, tier='EPIC'),
]
ENDED = [
    {"auction_id": "a0000000000000000000000000000003", "seller": "x", "buyer": "y", "timestamp": NOW, "price": 410_000, "bin": True,
     "item_bytes": item_bytes("ASPECT_OF_THE_END", "Aspect of the End")},
]

def bz(order, offer, sell_week, buy_week):
    return {"sell_summary": [{"amount": 100, "pricePerUnit": order, "orders": 3}] if order else [],
            "buy_summary": [{"amount": 100, "pricePerUnit": offer, "orders": 4}] if offer else [],
            "quick_status": {"sellPrice": order, "buyPrice": offer, "sellMovingWeek": sell_week, "buyMovingWeek": buy_week,
                             "sellOrders": 12, "buyOrders": 34, "sellVolume": 1, "buyVolume": 1}}

BAZAAR = {"success": True, "lastUpdated": NOW, "products": {
    "DIAMOND": bz(8.0, 9.0, 2_000_000, 2_000_000),
    "ENCHANTED_DIAMOND": bz(1300, 1400, 500_000, 400_000),
    "ENCHANTED_DIAMOND_BLOCK": bz(200_000, 205_000, 50_000, 50_000),
    "REFINED_DIAMOND": bz(480_000, 500_000, 20_000, 20_000),
    "INK_SACK:3": bz(2.0, 3.0, 3_000_000, 3_000_000),
    "ENCHANTED_COCOA": bz(550, 600, 100_000, 100_000),
    "SAND": bz(5.0, 6.0, 1_000_000, 1_000_000),
    "MANIP": bz(10, 100, 1_000_000, 1_000_000),
    "DEAD": bz(100, 200, 50, 50),
    "NO_OFFERS": bz(100, None, 1_000_000, 1_000_000),
    # upgrade items (spreads too thin to flip after tax)
    "HOT_POTATO_BOOK": bz(80_000, 80_100, 100_000, 100_000),
    "FUMING_POTATO_BOOK": bz(1_200_000, 1_201_000, 50_000, 50_000),
    "RECOMBOBULATOR_3000": bz(7_000_000, 7_005_000, 20_000, 20_000),
    "ENCHANTMENT_SHARPNESS_6": bz(1_500_000, 1_501_000, 20_000, 20_000),
    "ESSENCE_WITHER": bz(2_000, 2_001, 1_000_000, 1_000_000),
    "PERFECT_SAPPHIRE_GEM": bz(12_000_000, 12_010_000, 20_000, 20_000),
    "WITHER_BLOOD": bz(2_000_000, 2_001_000, 20_000, 20_000),
    "DRAGON_HORN": bz(8_000_000, 8_010_000, 20_000, 20_000),
    "ENCHANTMENT_PROTECTION_5": bz(300_000, 301_000, 20_000, 20_000),
    "ENCHANTMENT_GROWTH_5": bz(300_000, 301_000, 20_000, 20_000),
}}
for k, v in BAZAAR["products"].items():
    v["product_id"] = k; v["quick_status"]["productId"] = k

ITEMS = {"success": True, "items": [
    {"id": "ENCHANTED_DIAMOND", "name": "Enchanted Diamond", "npc_sell_price": 1280},
    {"id": "INK_SACK:3", "name": "Cocoa Beans", "npc_sell_price": 3},
    {"id": "ASPECT_OF_THE_END", "name": "Aspect of the End", "npc_sell_price": 1},
    {"id": "SAND", "name": "Sand", "npc_sell_price": 1},
    {"id": "ROSETTA_BOOTS", "name": "Rosetta's Boots", "category": "BOOTS"},
    {"id": "HYPERION", "name": "Hyperion", "category": "SWORD",
     "upgrade_costs": [[{"type": "ESSENCE", "essence_type": "WITHER", "amount": 150}] for _ in range(5)]},
]}

def build_zip(items_dir):
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, 'w', zipfile.ZIP_DEFLATED) as z:
        z.writestr("NotEnoughUpdates-REPO-master/README.md", "x")
        for f in os.listdir(items_dir):
            z.write(os.path.join(items_dir, f), "NotEnoughUpdates-REPO-master/items/" + f)
        consts = os.path.join(items_dir, "..", "constants", "reforgestones.json")
        z.write(consts, "NotEnoughUpdates-REPO-master/constants/reforgestones.json")
    return buf.getvalue()

class H(BaseHTTPRequestHandler):
    def log_message(self, *a): pass
    def send(self, obj, ctype="application/json"):
        body = obj if isinstance(obj, bytes) else json.dumps(obj).encode()
        self.send_response(200); self.send_header("Content-Type", ctype); self.send_header("Content-Length", str(len(body)))
        self.end_headers(); self.wfile.write(body)
    def do_GET(self):
        u = urlparse(self.path); q = parse_qs(u.query)
        if u.path == "/v2/skyblock/bazaar": return self.send(BAZAAR)
        if u.path == "/v2/resources/skyblock/items": return self.send(ITEMS)
        if u.path == "/v2/skyblock/auctions_ended": return self.send({"success": True, "lastUpdated": NOW, "auctions": ENDED})
        if u.path == "/v2/resources/skyblock/election": return self.send({"success": True, "lastUpdated": NOW, "mayor": {"key": "fishing", "name": "Diana", "perks": []}, "current": {}})
        if u.path == "/v2/skyblock/auctions":
            p = int(q.get("page", ["0"])[0]); pages = [PAGE0, PAGE1]
            if p >= len(pages): self.send_response(404); self.end_headers(); return
            return self.send({"success": True, "page": p, "totalPages": len(pages), "totalAuctions": len(PAGE0) + len(PAGE1),
                              "lastUpdated": NOW, "auctions": pages[p]})
        if u.path == "/neu.zip": return self.send(ZIP, "application/zip")
        self.send_response(404); self.end_headers()
    def do_POST(self):
        if self.path == "/add_listing":
            PAGE0.insert(0, auction("a00000000000000000000000000000ff", "ASPECT_OF_THE_END", "Aspect of the End", 200_000,
                                    start_offset=int(time.time() * 1000) - NOW + 1000))
            return self.send({"ok": True})
        self.send_response(404); self.end_headers()

if __name__ == "__main__":
    port = int(sys.argv[1]); ZIP = build_zip(sys.argv[2])
    print("ready", len(ZIP), flush=True)
    ThreadingHTTPServer(("127.0.0.1", port), H).serve_forever()
