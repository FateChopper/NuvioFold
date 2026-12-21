# SPDX-License-Identifier: GPL-3.0-only
"""Capture unaltered Android frames. Assert advancing video and moving subtitles."""
import io
import re
from pathlib import Path
from subprocess import check_output
from time import monotonic, sleep
from xml.etree import ElementTree
from PIL import Image, ImageChops, ImageStat

def adb(*args):
    return check_output(['adb', *map(str, args)], timeout=48 if "screencap" in args else 14)

def frame(name):
    print('Reading', name)
    png = adb('exec-out','screencap','-p')
    im = Image.open(io.BytesIO(png)).convert('RGB')
    Path(f'output/{name}.png').write_bytes(png)
    w,h = im.size
    lum = im.convert('L')
    def white(a,b):
        return sum(lum.crop((0, int(h*a), w, int(h*b))).histogram()[190:])
    upper = im.crop((w//9,h//12,w-w//9, h*4//9))
    panel = lum.crop((0,h//2,w,h))
    print(name, w,h, 'video',round(ImageStat.Stat(upper).stddev[0],1),
          'bright pixels at band and center',white(.506,.627),white(.69,.81),
          'panel illumination',round(ImageStat.Stat(panel).mean[0],2))
    return im, upper

def ui(settle=False):
    try:
        adb('shell','uiautomator','dump','/sdcard/player.xml')
        root=ElementTree.fromstring(adb('exec-out','cat','/sdcard/player.xml'))
        labels=[n.get(k) for n in root.iter() for k in ('text','content-desc') if n.get(k)]
        print('Visible player labels', [s[:62] for s in labels][:26])
        # A fresh emulator can still be handling the initial display resize.
        # Only dismiss the Android launcher dialog on this disposable test device.
        if settle and any("Quickstep isn" in label for label in labels):
            for n in root.iter():
                if n.get("text") == "Close app" and n.get("package") == "android":
                    x,y,r,b=map(int,re.findall(r"\d+",n.get("bounds")))
                    adb("shell","input","tap",(x+r)//2,(y+b)//2)
                    sleep(4)
                    return ui()
        return labels
    except Exception as exc:
        print('Accessibility tree unavailable', type(exc).__name__)
        return []

# The very first launch may include shader and decoder initialization.
sleep(10)
ui(settle=True)
early,_ = frame('initial')
sleep(6)
labels=ui(settle=True)
before,scene1 = frame('before-wake')
assert adb('shell','pidof','com.nuviofold.mobile').strip()
w,h=before.size

def wake_panel():
    # The center of the lower panel is the actual play/pause target when
    # controls are already visible. Tap inside the empty 16 dp side gutter.
    adb('shell','input','tap',8,h*3//4)

wake_panel()
sleep(1.0)
controls,scene2=frame('controls')
ui()
sleep(7)
dim,scene3=frame('captions')
ui()
wake_panel()
sleep(1.2)
second,scene4=frame('second-wake')
sleep(8)
last,scene5=frame('after-dim')
assert all(s.size==scene1.size for s in (scene2,scene3,scene4,scene5))
motion=[sum(ImageStat.Stat(ImageChops.difference(a,b)).mean) for a,b in ((scene1,scene2),(scene2,scene3),(scene4,scene5))]
print('Playback frame deltas',motion)
assert min(motion)>0.05 and ImageStat.Stat(scene3).stddev[0]>15
def bright(im,start,end):
    return sum(im.convert('L').crop((0,int(start*h),w,int(end*h))).histogram()[190:])
assert bright(controls,.505,.627)>350, 'No subtitle above controls'
assert bright(controls,.65,.98)>800, 'Controls did not wake'
assert bright(dim,.69,.81)>600 and bright(dim,.50,.65)<100, 'Captions did not expand'
assert bright(last,.69,.81)>600 and bright(last,.82,.97)<100, 'The lower panel did not clear'
print('Verified decoded frames, subtitle band, wake, fade and full-pane text.')

# Exercise both real controls in the open tabletop panel. Use the accessibility
# coordinates in the current layout rather than hardcoding a player tap.
def switches():
    xml=ElementTree.fromstring(adb('exec-out','cat','/sdcard/player.xml'))
    out={}
    for node in xml.iter('node'):
        key=node.get('content-desc','').strip()
        if key in ('Larger tabletop subtitles','Lower tabletop subtitles'):
            l,t,r,b=map(int,re.findall(r'-?\d+',node.get('bounds')))
            if 0 <= l < r <= w and h//2 <= t < b <= h:
                out[key]=((l+r)//2,(t+b)//2)
    return out

wake_panel()
sleep(1)
ui()
buttons=switches()
assert len(buttons)==2, "Missing reading controls"
for key in ('Larger tabletop subtitles','Lower tabletop subtitles'):
    adb('shell','input','tap',*buttons[key])
    sleep(.45)
sleep(8)
large,_=frame('large')
assert bright(large,.815,.932)>900 and bright(large,.66,.788)<100, 'Lower caption position failed'
def text_height(im):
    box=im.convert('L').crop((0,int(.64*h),w,int(.95*h))).point(lambda v: 255 if v>=190 else 0).getbbox()
    assert box is not None
    return box[3]-box[1]
regular=max(text_height(dim),text_height(last))
enlarged=text_height(large)
print('Caption ink height in pixels',regular,enlarged)
assert enlarged>regular, 'Expanded caption was not enlarged'
print('Verified both reading controls during local playback.')

# Exercise the real panel after the legacy reading checks. Wake through the
# side gutter of the lower pane so a retry cannot inadvertently seek.
def panel_press(prefix):
    for _ in range(5):
        labels=ui()
        if labels:
            nodes=ElementTree.fromstring(adb('exec-out','cat','/sdcard/player.xml'))
            for node in nodes.iter('node'):
                label=node.get('content-desc','')
                if node.get('package')!='com.nuviofold.mobile' or not label.startswith(prefix):
                    continue
                l,t,r,b=map(int,re.findall(r'-?\d+',node.get('bounds')))
                if 0 <= l < r <= w and h//2 <= t < b <= h:
                    adb('shell','input','tap',(l+r)//2,(t+b)//2)
                    sleep(.55)
                    print('Pressed',label)
                    return
        if labels and not any(name in labels for name in ('Play', 'Pause', 'Playback position')):
            wake_panel()
        sleep(.4)
    raise AssertionError('Missing moment control '+prefix)

wake_panel()
sleep(.65)
panel_press('Pause')
def paused_time():
    for _ in range(4):
        labels=ui()
        stamps=[s for s in labels if re.fullmatch(r'\d+:\d\d',s)]
        if 'Play' in labels and stamps:
            mins,secs=map(int, stamps[0].split(':'))
            return mins*60+secs
        sleep(.6)
    raise AssertionError("Expected paused player with elapsed time")
def reserve_headroom(limit):
    # The bundled test movie ends at 144 s. Use real controls with the clock
    # paused so slow runners cannot drift into the end-of-stream overlay.
    current=paused_time()
    for _ in range(12):
        if current<=limit:
            break
        panel_press('Replay five seconds')
        new=paused_time()
        assert abs(new-(current-5))<=1, (current,new)
        current=new
    assert 5<=current<=limit, ('Insufficient clip headroom',current,limit)
    return current

panel_press('Open moments')
saved=reserve_headroom(108)
panel_press('Save moment')
frame('moments')
panel_press('Replay five seconds')
assert abs(paused_time()-(saved-5))<=1
panel_press('Skip thirty seconds')
after=paused_time()
assert abs(after-(saved+25))<=1, (saved,after)
panel_press('Play from moment')
assert abs(paused_time()-saved)<=1
panel_press('Return to previous position')
assert abs(paused_time()-after)<=1
panel_press('Edit moments')
panel_press('Remove moment')
assert 'Moments   0/4' in ui()
panel_press('Back to controls')
assert 'Open moments' in ui()
print('Verified exact replay, skip, save, recall, return, remove and close on the real player.')

# Capture bounds while paused. Avoid screenshots or tree dumps between
# starting playback and tapping the mark, since the controls can fade.
panel_press('Open moments')
mark=reserve_headroom(85)
panel_press('Save moment')
panel_press('Skip thirty seconds')
forward=paused_time()
assert abs(forward-(mark+30))<=1, (mark,forward)
labels=ui()
assert 'Play' in labels, labels
nodes=ElementTree.fromstring(adb('exec-out','cat','/sdcard/player.xml'))
def point_for(name):
    node=next(n for n in nodes.iter('node') if n.get('package')=='com.nuviofold.mobile'
              and n.get('content-desc','')==name)
    l,t,r,b=map(int,re.findall(r'-?\d+',node.get('bounds')))
    assert 0<=l<r<=w and h//2<=t<b<=h
    return ((l+r)//2,(t+b)//2)

scene=point_for(next(s for s in labels if s.startswith('Play from moment ')))
transport=point_for('Play')
adb('shell','input','tap',*transport)
sleep(1.2)
started=monotonic()
adb('shell','input','tap',*scene)
sleep(1.2)
labels=ui()
assert 'Pause' in labels and 'Return to previous position' in labels, labels
stamp=next(s for s in labels if re.fullmatch(r'\d+:\d\d',s))
m,s=map(int,stamp.split(':'))
elapsed=monotonic()-started
position=m*60+s
assert mark-1<=position<=mark+elapsed+1 and position<forward-5, (mark,stamp,forward,elapsed)
# Use the current Return bounds, since the row rearranges after a jump.
# Leave playback running throughout. The first tap can wake a faded panel.
nodes=ElementTree.fromstring(adb('exec-out','cat','/sdcard/player.xml'))
back=point_for('Return to previous position')
for attempt in range(3):
    adb('shell','input','tap',*back)
    jumped=monotonic()
    sleep(1.1)
    labels=ui()
    # Return swaps positions, so it remains visible after a successful jump.
    if 'Pause' in labels:
        times=[s for s in labels if re.fullmatch(r'\d+:\d\d',s)]
        if times:
            m,s=map(int,times[0].split(':'))
            if m*60+s>=forward-1:
                break
    if 'Pause' not in labels:
        wake_panel()
        sleep(.5)
assert 'Pause' in labels and 'Return to previous position' in labels, labels
restored_stamp=next(s for s in labels if re.fullmatch(r'\d+:\d\d',s))
m,s=map(int,restored_stamp.split(':'))
restored=m*60+s
assert forward-1<=restored<=forward+monotonic()-jumped+5, (forward,restored)
assert restored>position+10, (position,restored)
print('Verified moving recall and return',forward,'to',stamp,'returned to',restored)
