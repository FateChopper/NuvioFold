#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Render Moonrise, an original seamless 12 s test clip. No external footage."""
import math
import subprocess
import sys

import numpy as np
from PIL import Image, ImageDraw

W, H, shore, fps = 1440, 720, 462, 24
rng = np.random.default_rng(41)
X, Y = np.meshgrid(np.arange(W, dtype='f'), np.arange(shore, dtype='f'))
pi = math.pi


def img(a):
    return Image.fromarray(a.clip(0, 255).astype('uint8'))


def noise(w, h):
    return np.asarray(Image.fromarray(rng.standard_normal((h, w)).astype('f')).resize(
        (W, shore), Image.Resampling.BICUBIC))


def color(t, low, high):
    return np.array(low, 'f') + t[..., None] * (np.array(high, 'f') - low)


def mist(x, y, dx, dy):
    return np.exp(-((X-x)/dx)**2 - ((Y-y)/dy)**2)


def skyline(points, roughness):
    v = np.interp(X[0], *zip(*points))
    for step in [32, 16, 8, 4, 2, 1]:
        a = np.arange(0, W+step, step)
        v += (
            np.interp(X[0], a, rng.normal(0, 1, len(a))) * roughness * step**.72)
    return v.astype('f')


def sky():
    gradients = [(0, (11, 21, 60)), (110, (47, 65, 126)), (212, (132, 104, 169)),
                 (300, (237, 135, 163)), (378, (255, 186, 136)), (461, (255, 218, 152))]
    s = np.stack([np.interp(Y, [p for p, _ in gradients], [v[j] for _, v in gradients])
                  for j in range(3)], axis=-1).astype('f')
    s += mist(889, 280, 310, 140)[..., None] * np.array([40, 35, 15])
    # Thin dust lane across the stars.
    vapor = noise(8, 9) + noise(35, 42) * .35 + noise(98, 78) * .14
    s += (np.exp(-((Y+.38*X-305)/96)**2) * (vapor+1))[..., None] * np.array([7,10,17])
    for i in range(1740):
        x, y = rng.integers([2, 2], [W-2, 208])
        pulse = rng.uniform(25, 208) * (1-y/215)**.7
        s[y, x] += pulse
        if i < 130:
            s[y-1:y+2, x-1:x+2] += pulse*.28
        if i < 16:
            s[y-2:y+3, x] += pulse*.44
            s[y, x-2:x+3] += pulse*.44
    r = np.hypot(X-926, Y-176)
    s += np.exp(-.5*(r/154)**2)[..., None] * np.array([36, 24, 11])
    s += np.exp(-np.maximum(r-64,0)/20)[..., None] * np.array([82, 58, 35])
    maria = (noise(40, 12)+noise(114, 58)*.5 + noise(240, 92)*.23).clip(-1, 2)
    moon = np.array([255, 248, 212])+(.32*(176-Y)-8*maria)[..., None]
    f = (64.3-r).clip(0, 1)[..., None]
    s = s*(1-f)+moon*f
    return img(s + noise(W, shore)[..., None]*.8)


def clouds():
    a = noise(12, 44) + .6*noise(24, 81) + .24*noise(57, 170) + .09*noise(120, 294)
    field = np.exp(-((Y - 207 - 27*np.cos(.004*X))/64)**2)
    op = (a-.35).clip(0, 1)*field*(np.minimum(X, W-X)/118).clip(0,1)
    v = np.gradient(a, axis=0)
    return img(np.dstack((color((.55-v*1.8).clip(0,1), [108,85,159], [255,178,171]), 126*op)))


def mountains():
    s = np.zeros((shore, W, 4), 'f')
    for shape, shade, rough in [
        ([(0,200),(606,314),(701,256),(832,331),(955,285),(1017,313),(1345,162)],(193,119,158),.82),
        ([(0,205),(415,199),(570,280),(676,265),(813,328),(982,384),(1151,198),(1250,265),(1362,213)],(111,89,150),.83),
        ([(0,241),(170,187),(246,266),(357,193),(391,209),(487,99),(536,169),(570,154),(667,298),(728,310),(801,381),(899,411),(981,394),(1151,325),(1238,254),(1301,298),(1425,140)],(46,59,115),1.05)
    ]:
        line = skyline(shape,rough)
        # Near ridges spread outward from their summits.
        z = Y-line[None,:]
        u = X+.35*z+noise(20,10)*6+noise(96,42)*1.8
        slope = np.zeros_like(X)
        for step in [1, 4, 10, 26]:
            slope += np.interp(u, X[0], np.gradient(line[::step]).repeat(step)[:W]/step).astype('f')*.32
        grain = noise(240,98) + noise(812,236)*.55
        slope += grain*.23 + noise(117,21)*.2
        sun = (slope*np.sign(907-X)).clip(0,1)
        snow = ((300-Y + grain*15 + noise(35,16)*17)/40 - .015*z).clip(0,1)
        rock = color(sun, shade, [168,99,146])
        snowcap = color(sun, [115,123,189], [255,196,168])
        face = rock*(1-snow[...,None])+snowcap*snow[...,None]
        fog = ((Y-214)/255).clip(0,1)[...,None]
        face = face*(1-fog)+np.array([253,155,163])*fog
        where = z >= 0
        s[where,:3] = face[where]
        s[where,3] = 255
    return img(s)


def pine(d, x, base, h, fill):
    r = h*.14
    d.rectangle((x-.012*h,base-h,x+.012*h,base),fill=fill)
    for i in range(8):
        t = i/8
        y = base-h*(1-.79*t)
        b = y+.21*h
        w = r*(.17+.83*t)*rng.uniform(.78,1.24)
        d.polygon([(x,y), (x-w,b), (x,b-h*.049), (x+w,b)],fill=fill)


def shorelines(mountains):
    d=ImageDraw.Draw(mountains)
    coast = [
        ([(0,241),(317,328),(750,421),(910,445),(1234,334),(1440,261)],(75,68,121),14),
        ([(0,276),(246,349),(445,377),(690,435),(860,456),(1120,403),(1241,364),(1440,305)],(40,52,97),25),
        ([(0,339),(138,369),(328,413),(559,441),(613,462),(957,463),(1182,427),(1440,366)],(17,36,69),44),
        ([(0,374),(126,409),(214,445),(398,445),(529,461),(561,469),(1088,485),(1196,449),(1440,408)],(9,22,43),88)
    ]
    for points, fill, h in coast:
        line = skyline(points,.29)
        d.polygon([(i,float(y)) for i,y in enumerate(line)]+[(W,shore),(0,shore)],fill=fill)
        for x in rng.integers(0,W,1200):
            size = rng.uniform(.15,1)*(abs(x-823)/844)**1.4*h+4
            if 308<x<520: size *= .34
            pine(d,x,line[x]+1,size,fill)
    # Windows of a shoreline lodge, with a reflected amber glow.
    d.rectangle((341,413,415,446),fill='#492c43')
    d.polygon([(341,414),(368,386),(396,414),(396,446),(341,446)], fill='#673741')
    d.rectangle((405,386,410,402), fill='#1a172e')
    d.polygon([(333,415),(368,381),(404,386),(429,417),(397,417),(368,388),(340,417)],fill='#141831')
    d.line([(333,415),(368,381),(404,386),(429,417)],fill='#ba7670',width=2)
    d.polygon([(350,418),(368,396),(386,418)],fill='#ffaf4d')
    for x in [351,364,377,399,408]:
        d.rectangle((x,421,x+8,440 if x<394 else 434),fill='#ffcc6c')
    d.line([(368,396),(368,419)],fill='#382234',width=2)
    for x, height in [(276,86),(309,60),(433,65),(465,47),(475,54),(502,35)]:
        pine(d,x,450,height,(11,22,43))
    out = np.array(mountains).astype('f')
    out[:,:,:3]+= mist(373,425,68,41)[...,None]*np.array([76,31,5])
    return img(out)


def film(path):
    bg=sky()
    cloud=clouds()
    land=shorelines(mountains())
    front=Image.new('RGBA',(W+80,H))
    trees=ImageDraw.Draw(front)
    for x in list(range(0,185,5))+list(range(W-80,W+80,5)):
        height = rng.uniform(.15,1)*338*(1-min(x,W+80-x)/240)+42
        pine(trees,x,H+18,height,(5,13,27))
    for x, h in [(68,411),(148,221),(W-21,191),(W+11,329)]:
        pine(trees,x,H+12,h,(4,10,23))
    # Animated ripples sample the actual rendered sky, shoreline, and cabin.
    lake=H-shore
    rows=np.arange(lake,dtype='f')[:,None]
    phase=rows*.21 + rng.normal(0,1.85,(lake,1))
    wave=rng.normal(0,1,(lake,1))*(1+rows*.018)
    bright=(.78-.34*rows/lake).astype('f')[:,:,None]
    j=np.arange(W)[None,:]
    ripples = np.asarray(Image.fromarray(rng.normal(0,1,(lake,67)).astype('f')).resize(
        (W,lake), Image.Resampling.BICUBIC))
    with subprocess.Popen(['ffmpeg','-v','error','-y','-f','rawvideo','-s',f'{W}x{H}',
          '-pix_fmt','rgb24','-r',str(fps),'-i','-','-an','-c:v','libx264','-pix_fmt',
          'yuv420p','-preset','veryfast','-crf','16','-threads','2','-movflags','+faststart',path],
          stdin=subprocess.PIPE) as enc:
        for frame in range(12*fps):
            theta=2*pi*frame/(12*fps)
            pan=math.sin(theta)
            view=bg.copy()
            view.paste(cloud,(int(28*pan),0),cloud)
            view.paste(land,(0,0),land)
            flock=ImageDraw.Draw(view)
            for i,(x,y) in enumerate([(0,0),(-30,12),(-19,-11),(-49,23),(-64,29)]):
                x+=772+int(pan*85)
                y+=218+int(18*math.cos(theta))
                tip=int(5*math.sin(theta*22+i*2))
                flock.line([(x-9,y-tip),(x-4,y-tip-1),(x,y+1),(x+5,y-tip-1),(x+9,y-tip)],fill='#242143',width=2)
            offset=(wave*np.sin(phase-theta*3)).astype('f')
            iy=(shore-1-rows*1.18+offset+ripples*(1+rows*.009)).astype('i').clip(0,shore-1)
            reflected=np.asarray(view)[iy,j,:].astype('f')
            reflected*=bright
            reflected+=(ripples*4+4)[:,:,None]
            screen=Image.new('RGB',(W,H))
            screen.paste(view)
            screen.paste(img(reflected),(0,shore))
            screen.paste(front,(round(-40+17*pan),0),front)
            enc.stdin.write(screen.tobytes())
        enc.stdin.close()
        if enc.wait(): raise SystemExit('Video encoder failed')


if __name__ == '__main__':
    film(sys.argv[1])
