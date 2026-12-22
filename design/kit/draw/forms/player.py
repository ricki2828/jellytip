"""The player's controls, the queue and the photo viewer."""
from core import *

# ---------- ribbon: a curved line given width, with an arrowhead: the bent arrows are fat forms too
def soft(segs):
    """segs: [(cubic, radius of the corner at its end)] around a closed loop"""
    n = len(segs); cs = [s[0] for s in segs]; far = lambda a, b: math.hypot(a[0]-b[0], a[1]-b[1]); out = []
    for i, (c, r) in enumerate(segs):                       # trim both ends of every piece
        r0 = segs[i-1][1]; a, b = c[0], c[3]
        if r: t = solve(lambda t: far(at(cs[i], t), b)-r); c = split(c, t)[0]
        if r0: t = solve(lambda t: far(at(c, t), a)-r0); c = split(c, t)[1]
        out.append(c)
    res = []; k = .56
    for i, (c, r) in enumerate(segs):
        res.append(out[i])
        if r:
            p, a, b = c[3], out[i][3], out[(i+1) % n][0]
            res.append((a, (a[0]+(p[0]-a[0])*k, a[1]+(p[1]-a[1])*k), (b[0]+(p[0]-b[0])*k, b[1]+(p[1]-b[1])*k), b))
    return res
def beside(c, h):
    """a cubic moved sideways by h"""
    def nrm(a, b): d = math.hypot(b[0]-a[0], b[1]-a[1]); return (-(b[1]-a[1])/d*h, (b[0]-a[0])/d*h)
    out = []; rest = c
    for i in range(4):
        p, rest = split(rest, 1/(4-i)) if i < 3 else (rest, None)
        a, b = nrm(p[0], p[1]), nrm(p[2], p[3]); s, e = (p[0][0]+a[0], p[0][1]+a[1]), (p[3][0]+b[0], p[3][1]+b[1])
        k = math.hypot(e[0]-s[0], e[1]-s[1])/max(1e-6, math.hypot(p[3][0]-p[0][0], p[3][1]-p[0][1]))
        out.append((s, (s[0]+(p[1][0]-p[0][0])*k, s[1]+(p[1][1]-p[0][1])*k), (e[0]-(p[3][0]-p[2][0])*k, e[1]-(p[3][1]-p[2][1])*k), e))
    return out
def ribbon(mid, h, hw, hl, rc=1.4, rt=1.8, rn=.7):
    """mid: the middle line (cubics); h: half its width; hw, hl: half width and length of the arrowhead"""
    l = [s for c in mid for s in beside(c, h)]; r = [tuple(reversed(s)) for c in reversed(mid) for s in reversed(beside(c, -h))]
    e, q = mid[-1][3], mid[-1][2]; d = math.hypot(e[0]-q[0], e[1]-q[1]); u = ((e[0]-q[0])/d, (e[1]-q[1])/d); v = (-u[1], u[0])
    a, t, b = (e[0]+v[0]*hw, e[1]+v[1]*hw), (e[0]+u[0]*hl, e[1]+u[1]*hl), (e[0]-v[0]*hw, e[1]-v[1]*hw)
    return soft([(s, 0) for s in l[:-1]]+[(l[-1], rn), (line(l[-1][3], a), rc), (line(a, t), rt), (line(t, b), rc), (line(b, r[0][0]), rn)]
                +[(s, 0) for s in r[:-1]]+[(r[-1], h*.96), (line(r[-1][3], l[0][0]), h*.96)])
def mirrored(d):
    """line work (absolute M L C only) flipped left to right"""
    o, k = [], 0
    for w in d.replace('M', ' M ').replace('L', ' L ').replace('C', ' C ').split():
        if w in 'MLC': o.append(w); k = 0
        else: o.append(n2(24-float(w)) if k % 2 == 0 else w); k += 1
    return ' '.join(o)

# ---------- next, previous: play against a bar
tri = [poly([(2.9, 2.2, 2.4), (18.8, 12, 2.4), (2.9, 21.8, 2.4)])]
icon('next', tri, 15.8, 7.4, line='M20.6 4.4L20.6 19.6')
icon('previous', [flip(tri[0])], 15.8, 7.4, line='M3.4 4.4L3.4 19.6')

# ---------- the ring of the picked skips
def ring(back, r=8.2, cy=12.9):
    m = (lambda x: 24-x) if back else (lambda x: x); c = (12, cy); y = cy-r
    body = [tuple((m(p[0]), p[1]) for p in s) for s in arc(c, r, math.radians(-52), math.radians(270))]
    x = lambda v: n2(m(v)); return [circle(12, cy, r)], open_path(body)+f'M{x(12.2)} {n2(y-2.3)}L{x(15.2)} {n2(y)}L{x(12.2)} {n2(y+2.3)}'
AHEAD, AHEAD_SM = 'M8 9.8L11 12.7L8 15.6M13 9.8L16 12.7L13 15.6', 'M7.7 9.5L11 12.8L7.7 16.1M13 9.5L16.3 12.8L13 16.1'
for name, back in (('seek-forward', 0), ('seek-back', 1)):
    f = mirrored if back else (lambda d: d); (o, d), (o2, d2) = ring(back), ring(back, 9, 13)
    icon(name, o, 18.7, 8.6, line=d, detail=f(AHEAD), body=False, sm=dict(loops=o2, line=d2, detail=f(AHEAD_SM), rest=20, dip=8.4))
o, d = ring(1); o2, d2 = ring(1, 9, 13)
small_play = lambda x, y, s: path([[line(a, b) for a, b in zip(q, q[1:]+q[:1])] for q in [[(x, y-s), (x+s*1.6, y), (x, y+s)]]])
icon('restart', o, 18.7, 8.6, line=d, detail=small_play(10.7, 12.9, 2.3), detail_w=2.4, body=False, sm=dict(loops=o2, line=d2, detail=small_play(10.4, 13, 2.6), rest=20, dip=8.4))

# ---------- order
icon('repeat', [rect(A0, 6, A1, 18.4, 5.4)], 16.6, 8.4, body=False,
     line='M2.9 13L2.9 11.4C2.9 8.4 5.3 6 8.3 6L18.6 6M15.6 2.9L18.9 6L15.6 9.1M21.1 11.4L21.1 13C21.1 16 18.7 18.4 15.7 18.4L5.4 18.4M8.4 15.3L5.1 18.4L8.4 21.1')
icon('shuffle', [ribbon([((3, 17.8), (10.4, 17.8), (7.6, 7), (14.6, 7))], 2, 4.2, 6.7)], 16.8, 7.4,
     line='M2.9 6.2C4.7 6.2 5.9 6.5 6.9 7.1M14.4 17.4C15.3 17.8 16.4 18 17.6 18L20.6 18M17.9 15.2L20.8 18L17.9 20.8')

# ---------- what is heard, which copy, which source
icon('audio-track', [rect(A0, 12.6, 8.7, A1, 2.7), rect(15.3, 12.6, A1, A1, 2.7)], 18.6, 14.8, line=open_path(arc((12, 11.4), 8.2, math.pi*.97, math.pi*2.03)))
page = lambda x0, y0, x1, y1, c, r=2.6: poly([(x0, y0, r), (x1-c, y0, 1.1), (x1, y0+c, 1.1), (x1, y1, r), (x0, y1, r)])
icon('version', [page(A0, 7.1, 15.6, A1, 4.6)], 17.6, 10.4, line='M8 2.9L14.6 2.9C15.2 2.9 15.7 3.1 16.1 3.5L20 7.4C20.4 7.8 20.6 8.3 20.6 8.9L20.6 16.6')
swap = poly([(1.7, 16.2, 1.6), (9.6, 10.9, 1.3), (9.6, 13.9, .6), (A1, 13.9, 2.1), (A1, 18.5, 2.1), (9.6, 18.5, .6), (9.6, 21.5, 1.3)])
icon('switch-source', [swap], 17.4, 13.4, line='M3.4 5.8L20.8 5.8M17.6 2.9L20.8 5.8L17.6 8.7')

# ---------- the screen
C, B = 'M2.9 8.6L2.9 7.9C2.9 5.9 4.5 4.3 6.5 4.3L7.6 4.3', 'M2.9 15.4L2.9 16.1C2.9 18.1 4.5 19.7 6.5 19.7L7.6 19.7'
corners = C+mirrored(C)+B+mirrored(B)
icon('fullscreen', [rect(A0, 4.1, A1, 19.9, 4.2)], 18.2, 6.6, detail='M13.6 8H17.2V11.6M17 8.2L13.9 11.3M10.4 16H6.8V12.4M7 15.8L10.1 12.7',
     sm=dict(detail='M13.4 8.2H17V11.8M10.6 15.8H7V12.2', rest=18.4))
def sweep(a0, a1, r=9.1, w=2.9):
    """part of a turn about the middle, with an open arrowhead at its end (degrees)"""
    a0, a1 = math.radians(a0), math.radians(a1); e = (12+r*math.cos(a1), 12+r*math.sin(a1)); t = a1+(math.pi/2 if a1 > a0 else -math.pi/2)
    p = [(e[0]-w*math.cos(t+s), e[1]-w*math.sin(t+s)) for s in (.55, -.95)]
    return open_path(arc((12, 12), r, a0, a1))+f'M{P(p[0])}L{P(e)}L{P(p[1])}'
icon('rotate-screen', [turn(rect(8.2, 3.7, 15.8, 20.3, 2.5), 45)], 15.6, 7.8, line=sweep(188, 252)+sweep(8, 72),
     sm=dict(loops=[turn(rect(8.1, 4, 15.9, 20, 2.4), 45)], line=sweep(186, 250, 9.6, 2.7)+sweep(6, 70, 9.6, 2.7)))
icon('go-live', [rect(8.3, 8.7, A1, A1, 3.6)], 18.4, 11.2, line='M11.4 4.1L14.7 8.4L18 4.1', detail='M2.9 14.4H14.6M11.7 11.4L14.7 14.4L11.7 17.4')
Z = 'M9.2 10.4L14.8 10.4L9.2 16.4L14.8 16.4'
icon('sleep-timer', [circle(12, 13.4, 7.7)], 18.8, 9.1, line='M9.4 2.9L14.6 2.9', detail=Z)

# ---------- lists
icon('queue-add', [rect(A0, 13.9, A1, A1, 3.55)], 18.4, 15.8, line='M2.9 4L10.4 4M2.9 9.2L10.4 9.2M17.4 2.9L17.4 10.3M13.7 6.6L21.1 6.6')
icon('playlist', [poly([(11.4, 7.6, 2), (22.6, 14.4, 2), (11.4, 21.2, 2)])], 16.8, 11.2, line='M2.9 4.2L20.4 4.2M2.9 10.4L7.6 10.4M2.9 16.6L7.6 16.6')

# ---------- photos: the picked magnifier with a sign in it; a photo and the way it turns
for name, mark in (('zoom-in', 'M7.4 10.2L13.8 10.2M10.6 7L10.6 13.4'), ('zoom-out', 'M7.4 10.2L13.8 10.2')):
    icon(name, [circle(10.6, 10.6, 7.7)], 15.4, 6.6, line='M16.2 16.2L21.1 21.1', detail=mark, phase=-1.4)
TURN = 'M8.6 3.4C14.9 3.4 18.3 6.4 18.3 12.4M15.4 10L18.3 12.9L21.2 10'
photo = rect(A0, 8.7, 14.6, A1, 3)
icon('rotate-right', [photo], 17.4, 11, line=TURN, dots=[(6.9, 12.4, 1.2)])
icon('rotate-left', [flip(photo)], 17.4, 11, line=mirrored(TURN), dots=[(17.1, 12.4, 1.2)])
