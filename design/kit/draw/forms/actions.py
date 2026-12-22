"""Things you do to a title, a list, a photo or your account."""
from core import *
from player import ribbon, soft

icon('delete', [poly([(4.4, 6.6, .4), (19.6, 6.6, .4), (18.1, A1, 3), (5.9, A1, 3)])], 17.4, 9.6, line='M2.9 6.6L21.1 6.6M8.6 6.4C8.6 4 9.6 2.9 12 2.9C14.4 2.9 15.4 4 15.4 6.4')
icon('download', [rect(4.9, A0, 19.1, A1, 3.8)], 18.2, 6, detail='M12 6.6L12 14.2M8.7 11.1L12 14.4L15.3 11.1')
pencil = poly([(8.7, 1.2, 2.4), (15.3, 1.2, 2.4), (15.3, 16.4, 1.2), (12, 22.6, 1.3), (8.7, 16.4, 1.2)])
icon('edit', [turn(pencil, 45)], 16.4, 7.6, detail=open_path([turn([line((8.7, 6.2), (15.3, 6.2))], 45)[0]]), sm=dict(detail=''))
icon('share', [circle(6.4, 12, 3.5), circle(17.4, 6.4, 3.5), circle(17.4, 17.6, 3.5)], 18.2, 4.8, line='M9.7 10.3L14.2 8.1M9.7 13.7L14.2 15.9')
icon('recommend', [circle(15.4, 6.8, 3.9), poly([(9.1, 13.9, 5.4), (21.1, 13.9, 5.4), (21.1, A1, 2), (9.1, A1, 2)])], 18, 6.2, line='M2.9 10.4L7.9 10.4M5.4 7.4L8.4 10.4L5.4 13.4')
icon('send', [poly([(1.6, 10.2, 1.5), (22, 2, 1.8), (13.8, 22.4, 1.5), (10.4, 13.6, .9)])], 15.4, 7, line='M10.6 13.4L16 8')
box = rect(A0, 6.3, 17.7, A1, 4)
icon('open-external', [box], 17.4, 10, body=False, line='M10.4 6.3L6.9 6.3C4.7 6.3 2.9 8.1 2.9 10.3L2.9 17.1C2.9 19.3 4.7 21.1 6.9 21.1L13.7 21.1C15.9 21.1 17.7 19.3 17.7 17.1L17.7 13.6M11.4 12.6L20.8 3.2M14.9 2.9L21.1 2.9L21.1 9.1')
pin = poly([(7.2, 3.1, 1.7), (16.8, 3.1, 1.7), (15.6, 8.2, 1.4), (19.8, 14.8, 1.7), (4.2, 14.8, 1.7), (8.4, 8.2, 1.4)])
icon('pin', [turn(pin, 38)], 13.4, 6.6, line=open_path(turn([line((12, 14.8), (12, 21.8))], 38)))
icon('reminder', [circle(12, 13.1, 8)], 18.6, 8.4, line='M2.9 6.6L6.6 3.2M21.1 6.6L17.4 3.2', detail='M12 8.8L12 13.3L15 15')
icon('sign-out', [rect(A0, A0, 14.4, A1, 3.6)], 17.4, 7, body=False, line='M14.4 7.4L14.4 6.5C14.4 4.5 12.8 2.9 10.8 2.9L6.5 2.9C4.5 2.9 2.9 4.5 2.9 6.5L2.9 17.5C2.9 19.5 4.5 21.1 6.5 21.1L10.8 21.1C12.8 21.1 14.4 19.5 14.4 17.5L14.4 16.6M9 12L20.8 12M17.6 8.6L21.1 12L17.6 15.4')
icon('refresh', [ribbon(arc((12, 12.6), 6.6, math.radians(8), math.radians(272)), 1.9, 4, 6)], 17, 8)
icon('reset', [ribbon([line((9.6, 18.4), (13.6, 18.4))]+[(a, b, c, d) for a, b, c, d in reversed([tuple(reversed(s)) for s in arc((13.6, 13.2), 5.2, -math.pi/2, math.pi/2)])]+[line((13.6, 8), (9.4, 8))], 2.2, 5, 7.2)], 16.6, 7)

def meet(a, b):
    """upper crossing of two circles (x, y, r)"""
    d = math.hypot(b[0]-a[0], b[1]-a[1]); t = (d*d+a[2]**2-b[2]**2)/(2*d); h = math.sqrt(a[2]**2-t*t); u = ((b[0]-a[0])/d, (b[1]-a[1])/d)
    return min([(a[0]+u[0]*t-u[1]*h*s, a[1]+u[1]*t+u[0]*h*s) for s in (1, -1)], key=lambda p: p[1])
def cloud():
    l, t, r = (7.5, 14.8, 4.6), (12, 9.8, 5.9), (17, 15.3, 4.1); p, q = meet(l, t), meet(t, r)
    ang = lambda c, z: math.atan2(z[1]-c[1], z[0]-c[0]) % (2*math.pi); a = lambda c, x, y: arc(c[:2], c[2], x, y)
    A, B, C = a(l, math.pi/2, ang(l, p)), a(t, ang(t, p), ang(t, q)+2*math.pi*(ang(t, q) < ang(t, p))), a(r, ang(r, q)-2*math.pi, math.pi/2)
    return soft([(s, 0) for s in A[:-1]]+[(A[-1], .8)]+[(s, 0) for s in B[:-1]]+[(B[-1], .8)]+[(s, 0) for s in C]+[(line(C[-1][3], A[0][0]), 0)])
icon('cloud-load', [cloud()], 17.8, 7.4, detail='M12 8L12 14.8M9.2 12.2L12 15L14.8 12.2')
icon('cloud-save', [cloud()], 17.8, 7.4, detail='M12 8.2L12 15M9.2 10.8L12 8L14.8 10.8')
glass = poly([(5.2, A0, .8), (18.8, A0, .8), (18.8, 7.6, 2.6), (13.7, 12, 1.3), (18.8, 16.4, 2.6), (18.8, A1, .8), (5.2, A1, .8), (5.2, 16.4, 2.6), (10.3, 12, 1.3), (5.2, 7.6, 2.6)])
icon('pending', [glass], 17.4, 6.4, line='M3.4 2.9L20.6 2.9M3.4 21.1L20.6 21.1')
thumb = poly([(7.4, 20.6, 1.8), (7.4, 10.6, 1.6), (11.4, 2, 1.5), (15.8, 3, 2.3), (14.2, 8.8, 1), (21.6, 8.8, 2.7), (19.4, 20.6, 3.4)])
icon('like', [thumb], 16.4, 8, line='M3.3 10.8L3.3 20.2')
icon('dislike', [flipv(thumb)], 16.4, 6.4, line='M3.3 3.8L3.3 13.2')
eye = soft([(((2.4, 12), (4.2, 7.4), (7.8, 4.9), (12, 4.9)), 0), (((12, 4.9), (16.2, 4.9), (19.8, 7.4), (21.6, 12)), 1.6), (((21.6, 12), (19.8, 16.6), (16.2, 19.1), (12, 19.1)), 0), (((12, 19.1), (7.8, 19.1), (4.2, 16.6), (2.4, 12)), 1.6)])
icon('reveal', [eye], 16.8, 7.6, detail=path([circle(12, 12, 2.8)]))
icon('hide', [eye], 16.8, 7.6, detail=path([circle(12, 12, 2.8)]), line='M4 20.4L20 3.6', sm=dict(detail=''))
star = poly([(12+R*math.sin(i*math.pi/5), 12.9-R*math.cos(i*math.pi/5), r) for i in range(10) for R, r in [((11.2, 1.9), (5.6, 1.1))[i % 2]]])
icon('star', [star], 15.8, 8.6)
icon('skip-step', [circle(11, 16.7, 4.4)], 18.2, 14, line='M2.9 14.2C2.9 7.9 6 4 10.8 4C15.6 4 18.3 7.4 18.3 12.8M15.4 10.4L18.3 13.3L21.2 10.4')
