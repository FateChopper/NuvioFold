import os, pathlib, subprocess, sys, tempfile, time, urllib.request
sys.path.insert(0, str(pathlib.Path(__file__).parent / "testers"))
import check, desktop, Quartz, AppKit
from ApplicationServices import AXIsProcessTrusted

out = pathlib.Path(sys.argv[1]); out.mkdir(exist_ok=True)
sh = lambda c: print("$", c, "\n", subprocess.run(c, shell=True, capture_output=True, text=True, timeout=40), flush=True)
print("trusted", AXIsProcessTrusted(), "post", Quartz.CGPreflightPostEventAccess(), flush=True)
sh("csrutil status")
for db in ("/Library/Application Support/com.apple.TCC/TCC.db", os.path.expanduser("~/Library/Application Support/com.apple.TCC/TCC.db")):
    sh(f"sudo sqlite3 '{db}' \"select service,client,auth_value from access where service in ('kTCCServiceAccessibility','kTCCServicePostEvent','kTCCServiceListenEvent')\"")
tester = check.Tester("look", str(out / "t")); mac = desktop.Mac(); folder = tempfile.mkdtemp()
mac.install(tester, check.fetch(tester, "macos", folder), folder)
home = pathlib.Path(folder, "home"); home.mkdir(); (home / "nuvio-max.json").write_text('{"settings":{"moving":false}}')
log, words = out / "log", out / "words"; words.touch()
last = None
def see(name):
    global last
    time.sleep(2); image = mac.screen(); image.convert("RGB").resize((800, 500)).save(out / f"{name}.jpg")
    front = AppKit.NSWorkspace.sharedWorkspace().frontmostApplication()
    print(name, "changed", None if last is None else round(check.changed(last, image), 4), "| front:", front and front.localizedName(), flush=True); last = image
def post(code, where):
    for down in (True, False):
        event = Quartz.CGEventCreateKeyboardEvent(None, code, down); where(event); time.sleep(.05)
def click(x, y):
    for kind in (Quartz.kCGEventMouseMoved, Quartz.kCGEventLeftMouseDown, Quartz.kCGEventLeftMouseUp):
        Quartz.CGEventPost(Quartz.kCGHIDEventTap, Quartz.CGEventCreateMouseEvent(None, kind, (x, y), Quartz.kCGMouseButtonLeft)); time.sleep(.1)
process = mac.launch(home, log, words)
check.until(lambda: mac.bounds(), 60, "no window"); time.sleep(18)
print("bounds", mac.bounds(), flush=True)
see("00"); see("01-still")
RIGHT = 124
post(RIGHT, lambda e: Quartz.CGEventPost(Quartz.kCGHIDEventTap, e)); see("02-hid")
post(RIGHT, lambda e: Quartz.CGEventPost(Quartz.kCGSessionEventTap, e)); see("03-session")
post(RIGHT, lambda e: Quartz.CGEventPostToPid(mac.pid(), e)); see("04-pid")
sh("osascript -e 'tell application \"System Events\" to key code 124'"); see("05-osascript")
sh("osascript -e 'tell application \"System Events\" to get {name, frontmost, focused of window 1} of (first process whose frontmost is true)'")
mac.front(None); see("06-title-click"); post(RIGHT, lambda e: Quartz.CGEventPost(Quartz.kCGHIDEventTap, e)); see("07-hid-again")
place = mac.bounds(); click(place["X"] + place["Width"] * .5, place["Y"] + place["Height"] * .25); see("08-body-click")
post(RIGHT, lambda e: Quartz.CGEventPost(Quartz.kCGHIDEventTap, e)); see("09-hid-after-body")
post(RIGHT, lambda e: Quartz.CGEventPostToPid(mac.pid(), e)); see("10-pid-after-body")
click(place["X"] + place["Width"] * .82, place["Y"] + place["Height"] * .55); see("11-card-click")
mac.kill()
print(words.read_text()[-600:])
