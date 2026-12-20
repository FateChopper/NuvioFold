"""Builds the Nuvio Fold launch animation (Lottie JSON) from the mark geometry.

Motion (60 fps, 72 frames, like the upstream splash): the first frame matches the
static mark shown by the system splash. The right half folds shut against the hinge
(150 ms, ease-in), then swings back open (450 ms, ease-out) while the mark breathes
back to full size, the hinge glows, and the mark holds.

Geometry is in the mark's SVG units (nuvio_fold_mark.svg). The halves are the
mark's play-button shape clipped at the hinge; every clip edge crosses a straight
segment of the outline, so the halves stay exact cubic paths.
"""
import json

FPS, FRAMES, CANVAS = 60, 72, 1536
HINGE_X = 262
MARK_CENTER = (272, 227)
MARK_SCALE = 1118 / 350  # px per mark unit: mark (hinge included) 72.8% of the canvas, like the upstream splash
CLIP_LEFT, CLIP_RIGHT = 257, 267  # clip-path edges in the mark SVG

REST = (0.8, -0.1)  # right half at rest: matrix(0.8 -0.1 0 1) about the hinge
SHUT = (0.03, -0.32)  # folded flat against the hinge, tilted away
FOLD_END, OPEN_START, OPEN_END = 9, 12, 39  # frames
EASE_IN = ({"x": 0.4, "y": 0}, {"x": 1, "y": 1})
EASE_OUT = ({"x": 0.22, "y": 1}, {"x": 0.36, "y": 1})
LINEAR = ({"x": 0, "y": 0}, {"x": 1, "y": 1})

# Outline of the mark: (start, [(cp1, cp2, end) | (None, None, end), ...]) per closed subpath.
OUTER = ((150, 96), [((150, 70), (176, 56), (198, 69)), (None, None, (404, 188)),
                     ((434, 205), (434, 248), (404, 265)), (None, None, (198, 384)),
                     ((176, 397), (150, 383), (150, 357)), (None, None, (150, 96))])
INNER = ((214, 190), [((214, 178), (226, 171), (236, 177)), (None, None, (318, 224)),
                      ((328, 230), (328, 243), (318, 249)), (None, None, (236, 296)),
                      ((226, 302), (214, 295), (214, 283)), (None, None, (214, 190))])


def _vertices(subpath):
    """[(vertex, in-tangent, out-tangent)] of a closed subpath whose last segment returns to its start."""
    start, segments = subpath
    ends = [end for _, _, end in segments]
    starts = [start] + ends[:-1]
    vertices = []
    for i, v in enumerate(starts):
        cp1 = segments[i][0]
        cp2_in, end_in = segments[i - 1][1], ends[i - 1]
        vertices.append((v, (cp2_in[0] - end_in[0], cp2_in[1] - end_in[1]) if cp2_in else (0, 0),
                         (cp1[0] - v[0], cp1[1] - v[1]) if cp1 else (0, 0)))
    return vertices


def half(keep_left):
    """The mark's subpaths clipped to one side of the hinge.

    The clip edges only cross straight segments, so a crossing adds one corner vertex
    and every kept curve stays intact.
    """
    edge = CLIP_LEFT if keep_left else CLIP_RIGHT
    inside = (lambda p: p[0] < edge) if keep_left else (lambda p: p[0] > edge)
    halves = []
    for subpath in (OUTER, INNER):
        vertices, clipped = _vertices(subpath), []
        for i, (v, tin, tout) in enumerate(vertices):
            nxt = vertices[(i + 1) % len(vertices)][0]
            if inside(v):
                clipped.append((v, tin, tout))
            if inside(v) != inside(nxt):
                t = (edge - v[0]) / (nxt[0] - v[0])
                clipped.append(((edge, round(v[1] + t * (nxt[1] - v[1]), 2)), (0, 0), (0, 0)))
        halves.append(clipped)
    return halves


def _posed(points, pose):
    a, b = pose
    def point(p):
        return [round(HINGE_X + a * (p[0] - HINGE_X), 2), round(p[1] + b * (p[0] - HINGE_X), 2)]
    def vector(v):
        return [round(a * v[0], 2), round(v[1] + b * v[0], 2)]
    return {
        "i": [vector(i) for _, i, _ in points],
        "o": [vector(o) for _, _, o in points],
        "v": [point(v) for v, _, _ in points],
        "c": True,
    }


def _bbox():
    xs, ys, prev = [], [], OUTER[0]
    for cp1, cp2, end in OUTER[1]:
        for i in range(21):
            t = i / 20
            if cp1:
                pts = (prev, cp1, cp2, end)
                c = ((1 - t) ** 3, 3 * (1 - t) ** 2 * t, 3 * (1 - t) * t ** 2, t ** 3)
                xs.append(sum(k * p[0] for k, p in zip(c, pts)))
                ys.append(sum(k * p[1] for k, p in zip(c, pts)))
        xs.append(end[0])
        ys.append(end[1])
        prev = end
    return (min(xs), min(ys)), (max(xs), max(ys))


def _static(value):
    return {"a": 0, "k": value}


def _animated(keys):
    """keys: [(frame, value, easing or None for linear)]; easing applies to the segment leaving that key."""
    frames = []
    for n, (frame, value, easing) in enumerate(keys):
        key = {"t": frame, "s": value if isinstance(value, list) else [value]}
        if n < len(keys) - 1:
            key["o"], key["i"] = easing or LINEAR
        frames.append(key)
    return {"a": 1, "k": frames}


def _rgb(hex_color):
    return [round(int(hex_color[i:i + 2], 16) / 255, 4) for i in (1, 3, 5)]


def _gradient(colors, opacities=None):
    stops = [x for i, c in enumerate(colors) for x in [i / (len(colors) - 1), *_rgb(c)]]
    if opacities:
        stops += [x for i, o in enumerate(opacities) for x in (i / (len(opacities) - 1), o)]
    return {"p": len(colors), "k": _static(stops)}


def _transform(anchor=(0, 0), position=(0, 0), scale=_static([100, 100, 100]), opacity=_static(100)):
    return {"a": _static([*anchor, 0]), "p": _static([*position, 0]), "s": scale,
            "r": _static(0), "o": opacity}


def _layer(ind, name, shapes, ks=None, parent=1):
    layer = {"ddd": 0, "ind": ind, "ty": 4, "nm": name, "sr": 1, "ks": ks or _transform(),
             "ao": 0, "shapes": shapes, "ip": 0, "op": FRAMES, "st": 0, "bm": 0}
    if parent:
        layer["parent"] = parent
    return layer


def _keys(rest, moved):
    """Rest → moved (fold, ease-in) → hold → rest (open, ease-out)."""
    return [(0, rest, EASE_IN), (FOLD_END, moved, None), (OPEN_START, moved, EASE_OUT), (OPEN_END, rest, None)]


def build(left, right, glow):
    """left/right: three gradient stops (top-left → bottom-right); glow: hinge glow colour."""
    (x0, y0), (x1, y1) = _bbox()
    hinge_top, hinge_bottom = 52, 402

    left_shapes = [{"ty": "sh", "nm": "Outline", "ks": _static(_posed(p, (1, 0)))} for p in half(True)]
    left_shapes.append({"ty": "gf", "nm": "Gradient", "t": 1, "r": 2, "o": _static(100), "g": _gradient(left),
                        "s": _static([x0, y0]), "e": _static([x1, y1])})

    right_halves = half(False)
    right_shapes = [{"ty": "sh", "nm": "Outline", "ks": _animated(_keys(_posed(p, REST), _posed(p, SHUT)))}
                    for p in right_halves]

    def gradient_point(x, y, pose):
        return [round(HINGE_X + pose[0] * (x - HINGE_X), 2), round(y + pose[1] * (x - HINGE_X), 2)]

    right_shapes += [
        {"ty": "fl", "nm": "Shade", "r": 2, "c": _static([0.02, 0.02, 0.04, 1]),
         "o": _animated(_keys(0, 60))},
        {"ty": "gf", "nm": "Gradient", "t": 1, "r": 2, "o": _static(100), "g": _gradient(right),
         "s": _animated(_keys(gradient_point(x0, y0, REST), gradient_point(x0, y0, SHUT))),
         "e": _animated(_keys(gradient_point(x1, y1, REST), gradient_point(x1, y1, SHUT)))},
    ]

    hinge_center = [HINGE_X, (hinge_top + hinge_bottom) / 2]
    hinge = [
        {"ty": "rc", "nm": "Hinge", "d": 1, "p": _static(hinge_center), "s": _static([6, hinge_bottom - hinge_top]),
         "r": _static(3)},
        {"ty": "gf", "nm": "Highlight", "t": 1, "r": 1, "o": _static(100),
         "g": _gradient(["#FFFFFF", "#EFFCFF", "#FFFFFF"], [0, 1, 0]),
         "s": _static([HINGE_X, hinge_top]), "e": _static([HINGE_X, hinge_bottom])},
    ]
    glow_shapes = [
        {"ty": "el", "nm": "Glow", "d": 1, "p": _static(hinge_center), "s": _static([420, 420])},
        {"ty": "gf", "nm": "Glow", "t": 2, "r": 1, "o": _static(100), "g": _gradient([glow, glow, glow], [0.9, 0.35, 0]),
         "s": _static(hinge_center), "e": _static([hinge_center[0] + 210, hinge_center[1]]), "h": _static(0),
         "a": _static(0)},
    ]
    glow_ks = _transform(hinge_center, hinge_center, _static([18, 100, 100]),
                         _animated([(0, 0, None), (OPEN_END - 12, 0, EASE_OUT), (OPEN_END, 100, EASE_IN),
                                    (FRAMES - 6, 0, None)]))

    scale = round(MARK_SCALE * 100, 2)
    mark_scale = _animated(_keys([scale] * 2 + [100], [round(scale * 0.95, 2)] * 2 + [100]))
    mark = {"ddd": 0, "ind": 1, "ty": 3, "nm": "Mark", "sr": 1,
            "ks": _transform(MARK_CENTER, (CANVAS / 2, CANVAS / 2), mark_scale),
            "ao": 0, "ip": 0, "op": FRAMES, "st": 0, "bm": 0}

    return {
        "v": "5.12.2", "fr": FPS, "ip": 0, "op": FRAMES, "w": CANVAS, "h": CANVAS, "nm": "Nuvio Fold splash",
        "ddd": 0, "assets": [],
        "layers": [_layer(5, "Hinge glow", glow_shapes, glow_ks), _layer(4, "Hinge", hinge),
                   _layer(3, "Right half", right_shapes), _layer(2, "Left half", left_shapes), mark],
    }


def dumps(left, right, glow):
    return json.dumps(build(left, right, glow), separators=(",", ":"))
