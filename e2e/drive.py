#!/usr/bin/env python3
"""Drives the installed app on the emulator through every screen, using adb + uiautomator.
Writes screenshots and report.txt to the output folder. Exit code 1 if the app crashed or a check failed."""
import os, re, subprocess, sys, time, urllib.request, xml.etree.ElementTree as ET

PKG = "com.elgamal.wifimanager"
OUT = sys.argv[1] if len(sys.argv) > 1 else "e2e-out"
MOCK = "http://127.0.0.1"
os.makedirs(OUT, exist_ok=True)
REPORT, FAILS = [], []
shot_n = [0]

def adb(*a, check=False, timeout=60):
    r = subprocess.run(["adb", *a], capture_output=True, text=True, timeout=timeout)
    return r.stdout

def sh(cmd, timeout=60): return adb("shell", cmd, timeout=timeout)

def log(msg):
    print(msg, flush=True); REPORT.append(msg)

def check(name, ok, detail=""):
    log(("PASS " if ok else "FAIL ") + name + (f" ({detail})" if detail else ""))
    if not ok: FAILS.append(name)
    return ok

def shot(name):
    shot_n[0] += 1
    fn = f"{OUT}/{shot_n[0]:03d}-{re.sub(r'[^A-Za-z0-9_-]+', '_', name)[:50]}.png"
    with open(fn, "wb") as f:
        f.write(subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True, timeout=30).stdout)

class Node:
    def __init__(self, e):
        self.text = e.get("text") or ""; self.desc = e.get("content-desc") or ""
        self.cls = e.get("class") or ""; self.clickable = e.get("clickable") == "true"
        self.enabled = e.get("enabled") == "true"; self.pkg = e.get("package") or ""
        b = [int(x) for x in re.findall(r"\d+", e.get("bounds") or "[0,0][0,0]")]
        self.b = b; self.x = (b[0] + b[2]) // 2; self.y = (b[1] + b[3]) // 2
        self.label = ""
    def __repr__(self): return f"<{self.cls.split('.')[-1]} '{self.label or self.text or self.desc}' {self.b}>"

def dump():
    for _ in range(3):
        sh("rm -f /sdcard/u.xml; uiautomator dump /sdcard/u.xml >/dev/null 2>&1")
        x = adb("exec-out", "cat", "/sdcard/u.xml")
        if x.strip().startswith("<?xml"):
            try:
                root = ET.fromstring(x)
            except ET.ParseError:
                time.sleep(1); continue
            nodes = []
            def walk(e, parent_label=""):
                n = Node(e)
                # A clickable Compose node usually has its words on a child.
                kids = list(e)
                n.label = n.text or n.desc or " ".join(filter(None, [(k.get("text") or k.get("content-desc") or "") for k in e.iter() if k is not e]))[:80]
                nodes.append(n)
                for k in kids: walk(k)
            walk(root)
            return nodes
        time.sleep(1)
    return []

def all_text(nodes): return " | ".join(n.text or n.desc for n in nodes if n.text or n.desc)

def find(words, nodes=None, clickable=None, cls=None):
    nodes = nodes if nodes is not None else dump()
    for w in words:
        for n in nodes:
            if cls and cls not in n.cls: continue
            hay = n.label if clickable else (n.text + " " + n.desc)
            if w and w in hay and (clickable is None or n.clickable == clickable):
                return n
    return None

def tap(n, wait=1.2):
    sh(f"input tap {n.x} {n.y}"); time.sleep(wait)

def tap_words(words, wait=1.2, tries=1):
    for _ in range(tries):
        n = find(words, clickable=True) or find(words)
        if n: tap(n, wait); return True
        time.sleep(1)
    return False

def back(wait=1.0): sh("input keyevent 4"); time.sleep(wait)

def scroll_down(): sh("input swipe 540 1700 540 700 400"); time.sleep(1)
def scroll_up(): sh("input swipe 540 600 540 1800 300"); time.sleep(0.6)
def scroll_top():
    for _ in range(6): scroll_up()

def type_into(n, text):
    tap(n, 0.6)
    sh("input keyevent KEYCODE_MOVE_END")
    sh("input keyevent " + " ".join(["KEYCODE_DEL"] * 40))
    sh("input text " + "'" + text.replace("'", "") + "'")
    time.sleep(0.5)

def hide_keyboard():
    if "mInputShown=true" in sh("dumpsys input_method | grep mInputShown"): back(0.6)

def focus_pkg():
    w = sh("dumpsys window | grep -E 'mCurrentFocus|mFocusedApp'")
    return PKG in w, w.strip()

def crashed():
    c = adb("logcat", "-d", "-b", "crash")
    return PKG in c and ("FATAL EXCEPTION" in c or "AndroidRuntime" in c), c

def anr():
    c = adb("logcat", "-d", "-s", "ActivityManager:E")
    return f"ANR in {PKG}" in c

def launch():
    sh(f"monkey -p {PKG} -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1"); time.sleep(4)

def ensure_app():
    ok, _ = focus_pkg()
    if not ok:
        back(); ok, _ = focus_pkg()
    if not ok:
        launch()

def mock(path):
    try: return urllib.request.urlopen(MOCK + path, timeout=5).read().decode()
    except Exception as e: return f"ERR {e}"

def other_anr_dialog():
    """Another app's "isn't responding" box (not ours): press Wait so it stops covering the screen."""
    nodes = dump()
    box = find(["isn't responding", "لا يستجيب"], nodes)
    if box and not any(w in box.text for w in ["My Router", "راوتري"]):
        log("  (closed another app's not-responding box: " + box.text[:60] + ")")
        w = find(["Wait", "انتظار"], nodes)
        if w: tap(w, 1.0)

def crash_gate(where):
    c, text = crashed()
    if c:
        check(f"no crash ({where})", False, text[-1500:])
        with open(f"{OUT}/crash.txt", "a") as f: f.write(f"--- {where}\n{text}\n")
        adb("logcat", "-b", "crash", "-c"); launch()
        return False
    other_anr_dialog()
    if anr() or find(["My Router isn't responding", "راوتري isn't responding", "راوتري لا يستجيب"], dump()):
        check(f"no ANR ({where})", False)
        am = adb("logcat", "-d", "-s", "ActivityManager:E")
        log("  ANR reason: " + " / ".join(l for l in am.splitlines() if "ANR" in l or "Reason" in l)[:600])
        f = sh("ls -t /data/anr/ 2>/dev/null").split()
        if f:
            tr = sh(f"cat /data/anr/{f[0]}", timeout=60)
            i = tr.find('"main"')
            log("  ANR main thread:\n" + (tr[i:i + 3500] if i >= 0 else tr[:1500]))
        tap_words(["Close app", "إغلاق التطبيق"], 1.5)
        adb("logcat", "-c"); launch(); return False
    return True

TABS = [("wifi", ["الواي فاي", "Wi-Fi"]), ("devices", ["الأجهزة", "Devices"]), ("speed", ["السرعة", "Speed"]),
        ("router", ["الراوتر", "Router"]), ("settings", ["الإعدادات", "Settings"])]
SKIP = ["حذف", "Delete", "خروج", "Sign out", "ضبط المصنع", "Factory reset", "English", "عربي", "اللغة", "Language",
        "افتح صفحة الراوتر في المتصفح", "Open router page in browser", "صوّر", "Scan router label", "من الصور", "From photos",
        "تحسين استهلاك البطارية", "battery"]

def tab(name):
    other_anr_dialog()
    words = dict(TABS)[name]
    for _ in range(3):
        nodes = dump()
        cand = [n for n in nodes if any(w == (n.text or n.desc) or w == n.label.strip() for w in words) and n.y > 1800]
        if not cand: cand = [n for n in nodes if any(w in n.label for w in words) and n.y > 1800]
        if cand: tap(cand[0], 1.5); return True
        back(); ensure_app()
    return False

def visible_signature(nodes): return tuple(sorted({(n.text or n.desc) for n in nodes if (n.text or n.desc)}))[:60]

def crawl(where, max_taps=40):
    """Tap every clickable thing on the current screen once (scrolling down), going back after each."""
    seen, taps = set(), 0
    for page in range(6):
        nodes = dump()
        base_sig = visible_signature(nodes)
        targets = [n for n in nodes if n.clickable and n.enabled and n.pkg == PKG and n.y < 2150 and n.b[3] - n.b[1] > 20]
        if page == 0:
            log(f"  {where}: {len(targets)} buttons on screen: " + ", ".join(t.label[:20] for t in targets)[:400])
            if not targets: log("    focus: " + focus_pkg()[1][:160] + " | screen: " + all_text(nodes)[:300])
        for t in targets:
            key = (t.label or t.cls) + f"@{page}"
            if key in seen or any(s in t.label for s in SKIP) or t.y > 2050: continue
            # tabs themselves are crawled separately
            if t.y > 2000 and any(w in t.label for _, ws in TABS for w in ws): continue
            seen.add(key); taps += 1
            tap(t, 1.5)
            if not crash_gate(f"{where}: tap '{t.label[:40]}'"): return taps
            inapp, w = focus_pkg()
            after = dump()
            if not inapp:
                log(f"  {where}: '{t.label[:40]}' left the app ({w[:80]})"); back(1.5); ensure_app()
            elif visible_signature(after) != base_sig:
                shot(f"{where}-{t.label[:30]}")
                hide_keyboard()
                # close dialogs/new screens; re-open our screen if we went too far
                back(1.2)
                if not focus_pkg()[0]: ensure_app()
                if visible_signature(dump())[:10] != base_sig[:10]:
                    pass
            if taps >= max_taps: return taps
        scroll_down()
        if visible_signature(dump()) == base_sig: break
    scroll_top()
    return taps

def wait_text(words, secs):
    end = time.time() + secs
    while time.time() < end:
        nodes = dump()
        hit = find(words, nodes)
        if hit: return hit, nodes
        time.sleep(2)
    return None, dump()

def router_signed_in(nodes):
    return find(["خروج", "Sign out", "الأجهزة المتصلة", "Connected devices", "شبكات الواي فاي", "Wi-Fi networks"], nodes) is not None

# ------------------------------------------------------------------ run
adb("logcat", "-c"); adb("logcat", "-b", "crash", "-c")
launch()
inapp, w = focus_pkg()
check("app opens", inapp, w[:120])
shot("start")
# permission or first-run dialogs
for _ in range(4):
    if not tap_words(["Allow", "السماح", "While using the app", "أثناء استخدام", "Only this time", "OK", "حسنًا", "مش دلوقتي"], 1.0): break
ensure_app()
crash_gate("start")

# 1) every tab opens and scrolls
for name, words in TABS:
    ok = tab(name)
    check(f"tab {name} opens", ok)
    time.sleep(2); shot(f"tab-{name}")
    for i in range(3):
        scroll_down(); shot(f"tab-{name}-scroll{i+1}")
    scroll_top()
    crash_gate(f"tab {name}")

# 2) router: add router, sign in through the hidden router page (3 page shapes + wrong password)
tab("router"); time.sleep(2)
nodes = dump()
fields = [n for n in nodes if "EditText" in n.cls]
log(f"router setup fields: {len(fields)}; screen: {all_text(nodes)[:300]}")
if find(["عنوان الراوتر", "Router address"], nodes):
    fields = [n for n in dump() if "EditText" in n.cls]
    addr = find(["عنوان الراوتر", "Router address"], fields) or (fields[1] if len(fields) > 1 else None)
    if addr: type_into(addr, "10.0.2.2"); hide_keyboard()
    tap_words(["اكتشف", "Detect"], 6)
    found, nodes = wait_text(["لقيت:", "Found:"], 15)
    check("router detect finds the ZTE H188A", found is not None and "H188A" in (found.text + found.desc), (found.text if found else all_text(nodes)[:200]))
    shot("router-detected")
    u = find(["اسم المستخدم", "Username"], [n for n in dump() if "EditText" in n.cls])
    if u: type_into(u, "admin"); hide_keyboard()
    for _ in range(3):
        if tap_words(["حفظ", "Save"], 2): break
        scroll_down()
    shot("router-saved")

def sign_in(password, expect_ok, label):
    scroll_top()
    nodes = dump()
    if router_signed_in(nodes):
        tap_words(["خروج", "Sign out"], 1)
        for _ in range(10):
            nodes = dump()
            if [n for n in nodes if "EditText" in n.cls]: break
            time.sleep(1)
        check(f"{label}: sign out shows the sign-in form", bool([n for n in nodes if "EditText" in n.cls]), all_text(nodes)[:300])
    eds = [n for n in nodes if "EditText" in n.cls]
    user = find(["اسم المستخدم", "Username"], eds) or (eds[0] if eds else None)
    pw = find(["كلمة سر الراوتر", "Router password"], eds) or (eds[1] if len(eds) > 1 else None)
    if not (user and pw):
        for _ in range(2):
            scroll_down(); eds = [n for n in dump() if "EditText" in n.cls]
            user = user or find(["اسم المستخدم", "Username"], eds); pw = pw or find(["كلمة سر الراوتر", "Router password"], eds)
    if not check(f"{label}: sign-in form shown", user is not None and pw is not None, all_text(nodes)[:200]): return False
    type_into(user, "admin"); type_into(pw, password); hide_keyboard()
    btn = None
    for _ in range(3):
        nodes = dump()
        btn = [n for n in nodes if n.clickable and n.label.strip() in ("دخول", "Sign in")]
        if btn: break
        scroll_down()
    if not check(f"{label}: sign-in button found", bool(btn)): return False
    t0 = time.time(); tap(btn[0], 2); shot(f"{label}-tapped")
    end = time.time() + 45; nodes = dump(); result = "timeout"
    while time.time() < end:
        nodes = dump()
        if router_signed_in(nodes): result = "signed-in"; break
        if find(["ما قبلش", "didn't accept"], nodes): result = "rejected"; break
        if find(["ما لقيتش فيها خانة", "no password box"], nodes): result = "noform"; break
        if find(["ما فتحتش جوه التطبيق", "didn't open inside"], nodes): result = "nopage"; break
        if not crash_gate(label): result = "crash"; break
        time.sleep(1.5)
    took = int(time.time() - t0)
    shot(f"{label}-{result}")
    log(f"  {label}: result={result} after {took}s; router log: " + " / ".join(mock('/__log').splitlines()[-6:]))
    if result != "signed-in": log(f"  screen: {all_text(nodes)[:400]}")
    if expect_ok: return check(f"{label}: signed in", result == "signed-in", result)
    return check(f"{label}: wrong password shows the router's message", result == "rejected" and find(["incorrect"], nodes) is not None, result)

tab("router"); time.sleep(1.5)
mock("/__mode?m=plain"); sign_in("wrong-pass-1", False, "login-wrong-password")
mock("/__mode?m=frames"); sign_in("Test-Pass-123", True, "login-frames")
mock("/__mode?m=plain"); sign_in("Test-Pass-123", True, "login-plain")
mock("/__mode?m=late"); ok_late = sign_in("Test-Pass-123", True, "login-late-form")

# 3) signed-in router screen: data shown, then every button
if ok_late:
    nodes = dump(); txt = all_text(nodes)
    for _ in range(8):
        scroll_down(); txt += " | " + all_text(dump())
    check("router shows model", "ZXHN H188A" in txt or "H188A" in txt)
    check("router shows Wi-Fi networks", "Test_Home" in txt)
    check("router shows devices", "Redmi-Note" in txt and "Living-TV" in txt)
    check("router shows WAN", "41.1.2.3" in txt)
    scroll_top(); shot("router-signed-in")
    # best settings scan
    for _ in range(4):
        if tap_words(["ظبط أحسن إعدادات", "Best settings"], 8): break
        scroll_down()
    shot("router-best-settings"); crash_gate("best settings"); scroll_top()
    # rename a device from the router list
    for _ in range(6):
        n = find(["Redmi-Note"])
        if n: break
        scroll_down()
    if n:
        tap(n, 1.5); shot("rename-dialog")
        eds = [e for e in dump() if "EditText" in e.cls]
        if eds:
            type_into(eds[0], "Mahmoud-Phone"); hide_keyboard()
            tap_words(["حفظ", "Save"], 2)
        scroll_top(); txt = all_text(dump())
        for _ in range(6): scroll_down(); txt += all_text(dump())
        check("device rename shows new name", "Mahmoud-Phone" in txt)
        scroll_top()
    # guest network with a timer
    for _ in range(6):
        g = find(["شبكة الضيوف", "Guest network"])
        if g: break
        scroll_down()
    if not g: log("  guest card: not found")
    if g:
        if not find(["افتح شبكة ضيوف", "Open guest network"]): log("  guest open button: not on screen: " + all_text(dump())[:300])
        if tap_words(["افتح شبكة ضيوف", "Open guest network"], 2):
            shot("guest-dialog"); crash_gate("guest dialog"); hide_keyboard()
            ok = False
            for _ in range(3):
                b = [x for x in dump() if x.clickable and x.label.strip() in ("افتح", "Open")]
                if b: tap(b[0], 4); ok = True; break
                scroll_down()
            shot("guest-started"); crash_gate("guest start")
            txt = all_text(dump())
            # with direct changes off, the app opens the router's own page for the user to press Apply
            check("guest network opens the router page to apply", ok and ("املا الخانات" in txt or "Fill in" in txt), txt[:200])
            back(2); ensure_app(); tab("router"); time.sleep(2)
            txt = ""
            for _ in range(8): txt += all_text(dump()); scroll_down()
            check("guest card shows the timer (page mode)", "بتتقفل لوحدها" in txt or "Turns off by itself" in txt, txt[-300:])
            ensure_app()
    scroll_top()
    # same again with "change settings directly from the app" on
    tab("settings"); time.sleep(1.5)
    sw = None
    for _ in range(6):
        sw = find(["تغيير الإعدادات مباشرة", "Change settings directly"])
        if sw: break
        scroll_down()
    if sw:
        row = [n for n in dump() if n.clickable and ("تغيير الإعدادات مباشرة" in n.label or "Change settings directly" in n.label)]
        tap(row[0] if row else sw, 1.5); shot("settings-direct-on")
        x = adb("exec-out", "sh", "-c", "uiautomator dump /sdcard/s.xml >/dev/null 2>&1; cat /sdcard/s.xml")
        import re as _re
        m = _re.search(r'text="تغيير الإعدادات مباشرة[^"]*"[^>]*', x) or _re.search(r'checked="true"', x)
        on = 'checked="true"' in x
        log(f"  direct-writes switch: row clickable={bool(row)}; a switch is on={on}")
    else:
        log("  direct-writes switch: not found")
    scroll_top(); tab("router"); time.sleep(1.5)
    if sign_in("Test-Pass-123", True, "login-direct-writes"):
        for _ in range(6):
            if find(["افتح شبكة ضيوف", "Open guest network", "اقفلها دلوقتي", "Turn off now"]): break
            scroll_down()
        # a guest network from the step before is still on: turn it off first, then open it again directly
        if tap_words(["اقفلها دلوقتي", "Turn off now"], 3):
            check("guest turn off now shows the open button again", find(["افتح شبكة ضيوف", "Open guest network"]) is not None)
        if tap_words(["افتح شبكة ضيوف", "Open guest network"], 2):
            b = [x for x in dump() if x.clickable and x.label.strip() in ("افتح", "Open")]
            if b: tap(b[0], 5)
            crash_gate("guest start direct")
            txt = ""
            for _ in range(3): txt += all_text(dump()); scroll_down()
            shot("guest-direct")
            wr = [l for l in mock('/__log').splitlines() if "write wlan_wlansssidconf" in l]
            check("guest network written to the router directly", bool(wr), " / ".join(wr[-2:]))
            check("guest card shows the timer", "بتتقفل لوحدها" in txt or "Turns off by itself" in txt, txt[:300])
        # best settings: scan and apply with the switch on
        scroll_top()
        for _ in range(6):
            if tap_words(["ظبط أحسن إعدادات", "Best settings"], 8): break
            scroll_down()
        shot("best-settings-direct"); crash_gate("best settings direct")
        log("  best settings screen: " + all_text(dump())[:500])
    scroll_top()
    crawl("router-signed-in", 30)
    crash_gate("router crawl")

# 4) other tabs: tap every button
for name in ["wifi", "devices", "speed", "settings"]:
    tab(name); time.sleep(1.5)
    n = crawl(name, 35)
    log(f"crawl {name}: tapped {n} things")
    crash_gate(f"crawl {name}")
    ensure_app()

# 5) devices tab: rename by IP
tab("devices"); time.sleep(2)
for _ in range(2):
    tap_words(["افحص", "Scan", "تحديث", "Refresh"], 8)
shot("devices-scanned")
first = [n for n in dump() if n.clickable and n.pkg == PKG and 400 < n.y < 1900 and n.b[3] - n.b[1] > 80]
if first:
    tap(first[0], 2); shot("device-detail"); crash_gate("device detail")
    if tap_words(["غيّر الاسم", "Rename", "الاسم"], 1.5):
        eds = [e for e in dump() if "EditText" in e.cls]
        if eds:
            type_into(eds[0], "Test-Device"); hide_keyboard(); tap_words(["حفظ", "Save"], 1.5)
    shot("device-renamed"); back(); ensure_app()

# 6) walk scan (where to put the router / access point)
tab("wifi"); time.sleep(1.5)
opened = False
for _ in range(6):
    if tap_words(["أحسن مكان للراوتر", "Best router spot"], 2): opened = True; break
    scroll_down()
shot("walk-open")
if check("walk scan opens", opened):
    tap_words(["ابدأ المسح", "Start scan"], 3); shot("walk-started")
    for i in range(3):
        sh("input swipe 540 1200 545 1205 100"); time.sleep(4); shot(f"walk-step{i}"); crash_gate("walk scan")
    tap_words(["خلّصت", "Done"], 4); shot("walk-done"); crash_gate("walk done")
    tap_words(["قارن بالمسح اللي قبله", "Compare with the previous scan"], 3); shot("walk-compare")
    crawl("walk", 15)
    back(); ensure_app()

# 7) random taps for 3000 events to catch crashes
adb("logcat", "-b", "crash", "-c")
mon = sh(f"monkey -p {PKG} --throttle 120 --pct-syskeys 0 --pct-appswitch 0 -s 4242 3000", timeout=900)
check("3000 random taps without a crash", "// CRASH" not in mon and "ANR" not in mon, mon[-600:].replace("\n", " "))
crash_gate("monkey")

# app's own crash file
last = sh(f"run-as {PKG} cat files/last_crash.txt 2>/dev/null")
check("no crash recorded by the app", not last.strip(), last[:500])

with open(f"{OUT}/report.txt", "w") as f:
    f.write("\n".join(REPORT) + f"\n\nFAILED: {len(FAILS)}\n" + "\n".join(FAILS) + "\n")
adb("logcat", "-d", "-v", "time", "*:W")
with open(f"{OUT}/logcat.txt", "w") as f:
    f.write(adb("logcat", "-d", "-v", "time", timeout=120))
with open(f"{OUT}/mock_router_log.txt", "w") as f:
    f.write(mock("/__log"))
print(f"FAILED: {len(FAILS)}", FAILS)
sys.exit(1 if FAILS else 0)
