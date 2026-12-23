"""The geometry every Dip icon is made from. A form is drawn once as an outline; its coat is that same form cut by ONE wave
(same length, height and phase everywhere, a crest on the centre line x = 12). Curves are cut exactly, so an icon needs no
clip or mask. The icons themselves are in forms/; build.py writes the masters."""
import math
K = .5523
A0, A1 = 2.9, 21.1                                          # the live area for the centre of a 1.75 line

# ---------- curves: a form is a list of closed loops, a loop is a list of cubics (p0,p1,p2,p3)
def line(a, b): return (a, (a[0]+(b[0]-a[0])/3, a[1]+(b[1]-a[1])/3), (a[0]+2*(b[0]-a[0])/3, a[1]+2*(b[1]-a[1])/3), b)
def poly(pts):
    """closed polygon with a true circular radius on each corner: (x, y, r)"""
    n, cs = len(pts), []
    for i in range(n):
        p, a, b = pts[i], pts[i-1], pts[(i+1) % n]
        u = (a[0]-p[0], a[1]-p[1]); v = (b[0]-p[0], b[1]-p[1]); lu, lv = math.hypot(*u), math.hypot(*v)
        u = (u[0]/lu, u[1]/lu); v = (v[0]/lv, v[1]/lv)
        th = math.acos(max(-1, min(1, u[0]*v[0]+u[1]*v[1]))); r = p[2]; t = r/math.tan(th/2)
        s, e = (p[0]+u[0]*t, p[1]+u[1]*t), (p[0]+v[0]*t, p[1]+v[1]*t)
        k = 4/3*math.tan((math.pi-th)/4)*r
        cs.append((s, (s[0]-u[0]*k, s[1]-u[1]*k), (e[0]-v[0]*k, e[1]-v[1]*k), e))
    out = []
    for i in range(n):
        out.append(cs[i]); a, b = cs[i][3], cs[(i+1) % n][0]
        if math.hypot(a[0]-b[0], a[1]-b[1]) > .01: out.append(line(a, b))
    return out
def rect(x0, y0, x1, y1, r, tl=None, tr=None, br=None, bl=None):
    g = lambda v: r if v is None else v
    return poly([(x0, y0, g(tl)), (x1, y0, g(tr)), (x1, y1, g(br)), (x0, y1, g(bl))])
def curve(start, *cs):
    out, p = [], start
    for c in cs:
        if len(c) == 2: out.append(line(p, c)); p = c
        else: q = [(c[0], c[1]), (c[2], c[3]), (c[4], c[5])]; out.append((p, *q)); p = q[2]
    if math.hypot(p[0]-start[0], p[1]-start[1]) > .01: out.append(line(p, start))
    return out
def arc(c, r, a0, a1):
    n = max(1, math.ceil(abs(a1-a0)/(math.pi/2)-1e-6)); d = (a1-a0)/n; k = 4/3*math.tan(d/4)*r; o = []
    P = lambda t: (c[0]+r*math.cos(t), c[1]+r*math.sin(t))
    for i in range(n):
        t0, t1 = a0+i*d, a0+(i+1)*d; p, q = P(t0), P(t1)
        o.append((p, (p[0]-k*math.sin(t0), p[1]+k*math.cos(t0)), (q[0]+k*math.sin(t1), q[1]-k*math.cos(t1)), q))
    return o
def at(c, t):
    u = 1-t; return tuple(u**3*c[0][i]+3*u*u*t*c[1][i]+3*u*t*t*c[2][i]+t**3*c[3][i] for i in (0, 1))
def split(c, t):
    m = lambda a, b: (a[0]+(b[0]-a[0])*t, a[1]+(b[1]-a[1])*t)
    a, b, d = m(c[0], c[1]), m(c[1], c[2]), m(c[2], c[3]); e, f = m(a, b), m(b, d); g = m(e, f)
    return (c[0], a, e, g), (g, f, d, c[3])

# ---------- the wave
class Wave:
    def __init__(s, lam, amp, c=12): s.l, s.a, s.c = lam, amp, c      # c: where a crest sits
    def segs(s, L, x0, x1):
        h = s.l/2; i = math.floor((x0-s.c)/h); o = []
        while s.c+i*h < x1:
            xa, xb = s.c+i*h, s.c+(i+1)*h; ya, yb = (L-s.a, L+s.a) if i % 2 == 0 else (L+s.a, L-s.a)
            o.append(((xa, ya), (xa+h*.3642, ya), (xb-h*.3642, yb), (xb, yb))); i += 1
        return o
    def y(s, L, x): return L-s.a*math.cos(2*math.pi*(x-s.c)/s.l)
    def cut(s, L, x0, x1):
        """the wave from x0 to x1 (either direction)"""
        lo, hi = min(x0, x1), max(x0, x1); o = []
        for c in s.segs(L, lo, hi):
            if c[3][0] <= lo+1e-6 or c[0][0] >= hi-1e-6: continue
            if c[0][0] < lo: c = split(c, solve(lambda t: at(c, t)[0]-lo))[1]
            if c[3][0] > hi: c = split(c, solve(lambda t: at(c, t)[0]-hi))[0]
            o.append(c)
        return o if x0 < x1 else [tuple(reversed(c)) for c in reversed(o)]
def solve(f, a=0., b=1.):
    fa = f(a)
    for _ in range(50):
        m = (a+b)/2; fm = f(m)
        if (fm > 0) == (fa > 0): a, fa = m, fm
        else: b = m
    return (a+b)/2

def coat(loop, L, w):
    """the part of the loop below the wave at level L"""
    pieces = []
    for c in loop:                                             # split wherever the outline crosses the wave
        f = lambda t: (lambda p: p[1]-w.y(L, p[0]))(at(c, t)); n = 60; cuts = []
        for i in range(n):
            if (f(i/n) > 0) != (f((i+1)/n) > 0): cuts.append(solve(f, i/n, (i+1)/n))
        last, rest = 0, c
        for t in cuts:
            a, rest = split(rest, (t-last)/(1-last)); pieces.append(a); last = t
        pieces.append(rest)
    below = [(lambda p: p[1] > w.y(L, p[0]))(at(c, .5)) for c in pieces]
    if all(below): return [loop]
    if not any(below): return []
    k = next(i for i in range(len(pieces)) if below[i] and not below[i-1]); pieces = pieces[k:]+pieces[:k]; below = below[k:]+below[:k]
    runs, cur = [], None
    for c, b in zip(pieces, below):
        if b: cur = (cur or [])+[c]
        elif cur: runs.append(cur); cur = None
    if cur: runs.append(cur)
    xs = sorted([r[0][0][0] for r in runs]+[r[-1][3][0] for r in runs]); mate = {}
    for i in range(0, len(xs), 2): mate[xs[i]], mate[xs[i+1]] = xs[i+1], xs[i]
    loops, left = [], runs[:]
    while left:
        r = left.pop(0); start = r[0][0][0]; o = list(r); x = r[-1][3][0]
        while True:
            y = mate[x]; o += w.cut(L, x, y)
            if abs(y-start) < 1e-9: break
            nxt = next(q for q in left if abs(q[0][0][0]-y) < 1e-9); left.remove(nxt); o += nxt; x = nxt[-1][3][0]
        loops.append(o)
    return [o for o in loops if len(loops) == 1 or max(c[0][0] for c in o)-min(c[0][0] for c in o) > 2.5]   # no slivers

n2 = lambda v: ('%.2f' % v).rstrip('0').rstrip('.').replace('-0.', '-.') if abs(v) > .004 else '0'
P = lambda p: n2(p[0])+' '+n2(p[1])
def straight(c):
    d = lambda p: abs((c[3][0]-c[0][0])*(c[0][1]-p[1])-(c[0][0]-p[0])*(c[3][1]-c[0][1]))
    return d(c[1]) < 1e-3 and d(c[2]) < 1e-3
def path(loops, close=True):
    s = ''
    for l in loops:
        s += 'M'+P(l[0][0])
        for c in l: s += 'L'+P(c[3]) if straight(c) else 'C'+' '.join(P(p) for p in c[1:])
        s += 'Z' if close else ''
    return s

def tick(h, a, b, c, re, ri):
    """fat tick: the stroke a-b-c given width 2h"""
    def off(p, q, s): d = math.hypot(q[0]-p[0], q[1]-p[1]); return (-(q[1]-p[1])/d*h*s, (q[0]-p[0])/d*h*s)
    def meet(s):
        o1, o2 = off(a, b, s), off(b, c, s); p1, p2 = (a[0]+o1[0], a[1]+o1[1]), (c[0]+o2[0], c[1]+o2[1])
        d1, d2 = (b[0]-a[0], b[1]-a[1]), (b[0]-c[0], b[1]-c[1]); D = d1[0]*d2[1]-d1[1]*d2[0]
        t = ((p2[0]-p1[0])*d2[1]-(p2[1]-p1[1])*d2[0])/D; return (p1[0]+d1[0]*t, p1[1]+d1[1]*t), p1, p2
    lo, a1, c1 = meet(1); hi, a2, c2 = meet(-1)
    return poly([(*a1, re), (*lo, 2.6), (*c1, re), (*c2, re), (*hi, ri), (*a2, re)])

def fat(pts, h, re=2, ri=.9):
    """an open line of straight runs given width 2h: every sign (tick, chevron, minus) is a fat form, so it can hold a coat"""
    def side(s):
        o = []
        for i, p in enumerate(pts):
            n = []
            for a, b in ((i-1, i), (i, i+1)):
                if a < 0 or b >= len(pts): continue
                d = math.hypot(pts[b][0]-pts[a][0], pts[b][1]-pts[a][1]); n.append((-(pts[b][1]-pts[a][1])/d*s, (pts[b][0]-pts[a][0])/d*s))
            if len(n) == 1: o.append((p[0]+n[0][0]*h, p[1]+n[0][1]*h, re)); continue
            m = (n[0][0]+n[1][0], n[0][1]+n[1][1]); k = 2/(m[0]**2+m[1]**2)
            turn = (n[0][0]*n[1][1]-n[0][1]*n[1][0])*s
            o.append((p[0]+m[0]*k*h, p[1]+m[1]*k*h, ri if turn > 0 else max(re, 2.4)))
        return o
    return poly(side(1)+side(-1)[::-1])
def circle(cx, cy, r): return arc((cx, cy), r, 0, 2*math.pi)
def turn(loop, deg, c=(12, 12)):
    a = math.radians(deg); f = lambda p: (c[0]+(p[0]-c[0])*math.cos(a)-(p[1]-c[1])*math.sin(a), c[1]+(p[0]-c[0])*math.sin(a)+(p[1]-c[1])*math.cos(a))
    return [tuple(f(p) for p in s) for s in loop]
def flip(loop, x=12): return [tuple((2*x-p[0], p[1]) for p in s) for s in loop]
def flipv(loop, y=12): return [tuple((p[0], 2*y-p[1]) for p in s) for s in loop]
def move(loop, dx, dy): return [tuple((p[0]+dx, p[1]+dy) for p in s) for s in loop]
def open_path(loop): return path([loop], close=False)       # for line work made with arc() or curve()

# ---------- an icon
BIG, SMALL = Wave(5, .8), Wave(7.2, 1.2)                    # 20 px and up; 18 px and under
ICONS = {}
def icon(name, loops, rest, dip, line='', detail='', dots=(), phase=0, body=True, detail_w=None, sm=None):
    """loops: the closed form(s) the coat lives in, outlined at 1.75. line: other line work (path data). detail: line work over
    the coat. dots: filled circles (x, y, r) over it. rest, dip: the wave's y when off and on. phase: shifts the wave sideways.
    sm: whatever is different in the small drawing, by the same names (it already gets a 2.0 line and the longer wave)."""
    if name in ICONS: raise ValueError(f'{name} is drawn twice')
    ICONS[name] = dict(loops=loops, rest=rest, dip=dip, line=line, detail=detail, dots=dots, phase=phase, body=body, detail_w=detail_w, sm=sm or {})
def drawing(name, small):
    d = ICONS[name]; return {**d, **d['sm']} if small else d
def parts(name, small):
    """[(class, 'fill' or line width, path data)]: one class per element, in painting order"""
    d = drawing(name, small); w = SMALL if small else BIG; sw = 2 if small else 1.75; w = Wave(w.l, w.a, 12+d['phase']*w.l/5)
    c = lambda L: path([o for l in d['loops'] for o in coat(l, L, w)])
    o = [('coatrest', 'fill', c(d['rest'])), ('coat', 'fill', c(d['dip']))]
    if d['body']: o.append(('body', sw, path(d['loops'])))
    if d['line']: o.append(('line', sw, d['line']))
    if d['detail']: o.append(('detail', d['detail_w'] or sw, d['detail']))
    return o
def svg(ps, extra='', box='0 0 24 24'):
    s = f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="{box}" fill="none" stroke-linecap="round" stroke-linejoin="round">'
    for c, k, d in ps:
        s += f'<path class="{c}" fill="currentColor"{" opacity=" + chr(34) + "0" + chr(34) if c == "coat" and box == "0 0 24 24" else ""} d="{d}"/>' if k == 'fill' else f'<path class="{c}" stroke="currentColor" stroke-width="{k}" d="{d}"/>'
    return s+extra+'</svg>\n'
def icon_svg(name, small=False):
    return svg(parts(name, small), ''.join(f'<circle class="dot" fill="currentColor" cx="{n2(x)}" cy="{n2(y)}" r="{n2(r)}"/>' for x, y, r in drawing(name, small)['dots']))
def motion(name):
    """dip.json entries: the outline the coat moves inside, and the wave's two heights"""
    o = {}
    for key, small in ((name, False), (name+'.sm', True)):
        d = drawing(name, small)
        if small and not d['phase'] and not {'loops', 'rest', 'dip'} & set(d['sm']): continue
        o[key] = {'d': path(d['loops']), 'rest': d['rest'], 'dip': d['dip'], 'phase': round(d['phase']*SMALL.l/BIG.l, 3) if small else d['phase']}
    return o
def slab(w):
    e = w.cut(0, -18, 42); return 'M'+P(e[0][0])+''.join('C'+' '.join(P(p) for p in c[1:]) for c in e)+'V60H-18Z'
