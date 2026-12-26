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
RIGHT, LEFT = 124, 123
hid = lambda e: Quartz.CGEventPost(Quartz.kCGHIDEventTap, e)
def flagged(flags):
    def where(e):
        Quartz.CGEventSetFlags(e, flags); hid(e)
    return where
COMMAND = Quartz.kCGEventFlagMaskCommand
post(RIGHT, hid); see("02-right")
post(LEFT, flagged(0)); see("03-left-flags-0")
mac.key("2", control=True); see("04-command-2-tester")
post(20, flagged(COMMAND)); see("05-command-3-flag-only")
def hold(code, flags):
    for c, down, f in ((55, True, flags), (code, True, flags), (code, False, flags), (55, False, 0)):
        e = Quartz.CGEventCreateKeyboardEvent(None, c, down); 
        if f is not None: Quartz.CGEventSetFlags(e, f)
        hid(e); time.sleep(.15)
hold(21, COMMAND); see("06-command-4-slow")
hold(23, COMMAND | 0x8); see("07-command-5-left-bit")
hold(22, None); see("08-command-6-no-flags")
sh("osascript -e 'tell application \"System Events\" to keystroke \"7\" using command down'"); see("09-osascript-command-7")
mac.front(None); see("10-title-click")
post(RIGHT, hid); see("11-right"); post(LEFT, hid); see("12-left")
hold(18, COMMAND | 0x8); see("13-command-1")
mac.kill()
print(words.read_text()[-600:])
