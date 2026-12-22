"""Library, menu and list icons."""
from core import *
from samples import ring

FRAME = rect(A0, 4.1, A1, 19.9, 4.2)
icon('movies', [rect(A0, 4.1, A1, 19.9, 3.8)], 17.4, 7, detail='M8.5 4.1V19.9M15.5 4.1V19.9', dots=[(x, y, .95) for x in (5.7, 18.3) for y in (8.4, 12, 15.6)],
     sm=dict(dots=[(x, y, 1.1) for x in (5.6, 18.4) for y in (9.4, 14.6)]))
icon('shows', [rect(A0, 3.4, A1, 17, 3.9)], 15.2, 5.7, phase=2.5, line='M8 20.9H16', detail='M10.3 7.3L14.6 10L10.3 12.7Z', sm=dict(rest=15.6))
icon('collections', [rect(A0, 8.9, A1, A1, 3.9)], 17.6, 11.6, line='M5.5 5.9H18.5M8.3 2.9H15.7', sm=dict(loops=[rect(3, 8.2, 21, 21, 3.9)], line='M6.4 4.2H17.6'))
icon('channels', [rect(6.6, A0, 17.4, A1, 4.6)], 19, 7, detail=path([circle(12, 8.2, 2.2)]), dots=[(10, 13.2, 1.05), (14, 13.2, 1.05), (10, 16.2, 1.05), (14, 16.2, 1.05)],
     sm=dict(dots=[(12, 14.4, 1.4)]))
icon('music', [circle(8.3, 16.7, 4.4)], 17.6, 14, line='M12.7 16.7V2.9C13.3 6.4 19 6.4 18.6 11.6')
icon('instant-mix', [circle(7.3, 16.9, 4.2)], 17.8, 14.2, line='M11.5 16.9V4.4C12 6.8 14.6 7.4 15.8 9.2', detail=path([poly([(18.4, 11.7, .4), (19.4, 14.1, .7), (21.8, 15.1, .4), (19.4, 16.1, .7), (18.4, 18.5, .4), (17.4, 16.1, .7), (15, 15.1, .4), (17.4, 14.1, .7)])]))
icon('album', [circle(12, 12, 9.1)], 17.6, 7, detail=path([circle(12, 12, 2.7)]))
BARREL = poly([(5.2, 3.4, 1.9), (9.9, 3.4, 1.9), (10.7, 20.6, 3.4), (2.6, 20.6, 3.6)])
icon('discover', [BARREL, flip(BARREL)], 16.2, 7, line='M10.3 10.6H13.7')
icon('home-videos', [rect(A0, 6.1, 15.1, 17.9, 3.8), poly([(15.9, 12, .9), (21.6, 6.6, 1.5), (21.6, 17.4, 1.5)])], 15.6, 8.6)
icon('movie-night', [poly([(3.9, 10, 1.6), (20.1, 10, 1.6), (17.9, A1, 2.6), (6.1, A1, 2.6)])], 17.8, 12.6, detail='M9.5 10.4L10.2 20.8M14.5 10.4L13.8 20.8',
     line='M4.9 9.6C3.2 7.2 5 4.5 7.6 5.1C8.4 2.6 12 2.1 13.2 4.3C15.8 3 18.4 4.9 17.9 7C19.6 7.3 20 8.6 19.1 9.6', sm=dict(detail=''))
icon('recordings', [rect(A0, 5, A1, 19, 3.8)], 16.6, 7.6, detail=path([circle(8.1, 11.4, 2.3), circle(15.9, 11.4, 2.3)])+'M8.1 13.7H15.9', sm=dict(detail=path([circle(7.9, 11.8, 2), circle(16.1, 11.8, 2)])))
icon('upcoming', [rect(A0, 5, A1, A1, 4.2)], 17.6, 12.8, line='M2.9 10H21.1M7.8 2.9V6.6M16.2 2.9V6.6')
disc, d, ar = ring(1); disc2, d2, ar2 = ring(1, 9, 13)
icon('catch-up', disc, 17.6, 8.6, line=d+ar, detail='M12 8.7V13.2L15 15.2', body=False, sm=dict(loops=disc2, line=d2+ar2, detail='M12 8.6V13.4L15.4 15.6', rest=18.6, dip=8.4))
icon('random', [rect(3.3, 3.3, 20.7, 20.7, 4.8)], 18.4, 6.4, phase=2.5, dots=[(7.9, 7.7, 1.5), (12, 11.3, 1.5), (16.1, 14.9, 1.5)])
icon('folder', [poly([(A0, 4.3, 2.6), (9.4, 4.3, 1.8), (11.8, 7.4, 1.2), (A1, 7.4, 3), (A1, 20, 3.4), (A0, 20, 3.4)])], 16.8, 9.8)
icon('image', [FRAME], 17.8, 6.6, detail='M5.7 16L9.7 11.4L13 15L15.1 12.8L18.3 16', dots=[(15.8, 8.6, 1.5)])
def ticket(y0, y1, x0=A0, x1=A1):
    m = (y0+y1)/2; n = 2.4
    return poly([(x0, y0, 2), (x1, y0, 2), (x1, m-n, .5), (x1-n+.3, m, 1.6), (x1, m+n, .5), (x1, y1, 2), (x0, y1, 2), (x0, m+n, .5), (x0+n-.3, m, 1.6), (x0, m-n, .5)])
TWO = 'M9.3 9.3C9.7 7.9 10.7 7.2 12 7.2C13.6 7.2 14.8 8.2 14.8 9.6C14.8 11.9 9.6 13.2 9.3 15.9H14.9'
icon('double-feature', [ticket(4.1, 19.9)], 18.4, 6.8, phase=2.5, detail=TWO)
icon('person', [circle(12, 7.1, 4.2), poly([(3.7, 13.9, 6), (20.3, 13.9, 6), (20.3, A1, 2.2), (3.7, A1, 2.2)])], 18, 6.4)
def gear(n=8, R=9.7, r=6.9, tw=.40, bw=.62):
    p = []
    for i in range(n):
        a = 2*math.pi*i/n-math.pi/2; s = 2*math.pi/n
        for rad, off, k in ((r, -bw/2, .8), (R, -tw/2, 1.2), (R, tw/2, 1.2), (r, bw/2, .8)): p.append((12+rad*math.cos(a+off*s), 12+rad*math.sin(a+off*s), k))
    return poly(p)
icon('settings', [gear()], 17.2, 7, detail=path([circle(12, 12, 2.8)]))
icon('tune', [circle(15.7, 6.7, 3.6), circle(8.3, 17.3, 3.6)], 18.2, 5.2, line='M2.9 6.7H12.1M19.3 6.7H21.1M2.9 17.3H4.7M11.9 17.3H21.1')
icon('filter', [poly([(2, 3.5, 2.3), (22, 3.5, 2.3), (14.9, 12.2, 1.6), (14.9, 18.4, 1.6), (9.1, 22.6, 1.4), (9.1, 12.2, 1.6)])], 15.4, 6.4)
A = poly([(7.6, 1.9, 1.3), (13.1, 8.9, 1.1), (10.1, 8.9, .6), (10.1, A1, 1.9), (5.1, A1, 1.9), (5.1, 8.9, .6), (2.1, 8.9, 1.1)])
icon('sort-up', [A], 17.4, 7.6, line='M16 5.4H16.9M16 12H19M16 18.6H21.1')
icon('sort-down', [flipv(A)], 15.8, 6.6, line='M16 5.4H21.1M16 12H19M16 18.6H16.9')
icon('reorder', [rect(7.7, A0, 16.3, A1, 3)], 17.4, 6.8, line='M4.9 9L2.3 12L4.9 15M19.1 9L21.7 12L19.1 15')
