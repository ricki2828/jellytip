"""Empty-state drawing: the ice block of the mark  as an outline: same body, flat stick, play sign and wave, one bite gone from the coat."""
from core import *
S = .76; X = lambda x: 100+(x-50)*S; Y = lambda y: 4+(y-18)*S       # the mark's own coordinates, scaled into the 200 x 120 box
DIP = Y(70)
def build():
    q = lambda p, c, e: (p, (p[0]+(c[0]-p[0])*2/3, p[1]+(c[1]-p[1])*2/3), (e[0]+(c[0]-e[0])*2/3, e[1]+(c[1]-e[1])*2/3), e)
    l, r, t, b, R = X(18), X(82), Y(18), Y(122), 30*S; k = R*(1-K); m = X(50)
    top = [line((l, DIP), (l, t+R)), ((l, t+R), (l, t+k), (l+k, t), (l+R, t)), line((l+R, t), (m+2.5, t))]
    z = [(m+2.5, t), (m+7.1, t+10.5), (m+14.7, t+17.2), (r, t+23)]; c = [(m-1.3, t+9.2), (m+5, t+19.7), (m+14.2, t+27.7)]
    bite = [q(z[i], c[i], z[i+1]) for i in range(3)]
    low = [line((r, t+23), (r, b-R)), ((r, b-R), (r, b-k), (r-k, b), (r-R, b)), line((r-R, b), (l+R, b)), ((l+R, b), (l+k, b), (l, b-k), (l, b-R)), line((l, b-R), (l, DIP))]
    return top+bite+low
def spot_parts():
    body = build(); w = Wave(32*S, 3.2, X(26)+16*S)
    fl = lambda l: [tuple((p[0], 120-p[1]) for p in c) for c in l]
    top = [fl(l) for l in coat(fl(body), 120-DIP, w)]
    edge = [tuple((p[0], -p[1]) for p in c) for c in w.cut(0, 40, 160)]
    return body, top, edge
def spot_svg():
    body, top, _ = spot_parts(); b, e = Y(122), 117
    stick = f'M{n2(100-7)} {n2(b)}V{n2(e-7)}A7 7 0 0 0 {n2(100+7)} {n2(e-7)}V{n2(b)}'
    play = path([poly([(X(42.5), Y(81.5), 1.6), (X(64), Y(96), 1.6), (X(42.5), Y(110.5), 1.6)])])
    return svg([('coat', 'fill', path(top)), ('stick', 3.5, stick), ('body', 3.5, path([body])), ('play', 'fill', play)], box='0 0 200 120')
def spot_form():
    body, _, edge = spot_parts()
    return {'d': path([body]), 'slab': 'M'+P(edge[0][0])+''.join('C'+' '.join(P(p) for p in c[1:]) for c in edge)+'V-90H40Z', 'dip': round(DIP, 2)}
