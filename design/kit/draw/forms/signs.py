"""Plain signs: arrows, close, minus, stop. Fat forms like the picked tick and back arrow."""
from core import *

# close: the plus, turned
ARM = 2.7
plus = lambda h, e, r=2.3, ri=1: poly([(12-h, 12-e, r), (12+h, 12-e, r), (12+h, 12-h, ri), (12+e, 12-h, r), (12+e, 12+h, r), (12+h, 12+h, ri), (12+h, 12+e, r), (12-h, 12+e, r), (12-h, 12+h, ri), (12-e, 12+h, r), (12-e, 12-h, r), (12-h, 12-h, ri)])
icon('close', [turn(plus(2.7, 10.6), 45)], 16.4, 7.2)
icon('minus', [rect(A0, 8.9, A1, 15.1, 3.05)], 13.6, 10.6)

left = fat([(14.9, 4.9), (7.8, 12), (14.9, 19.1)], 2.6, 2.1, .9)
icon('chevron-left', [left], 17.4, 6.4, phase=-.6)
icon('chevron-right', [flip(left)], 17.4, 6.4, phase=.6)
down = fat([(4.9, 8.6), (12, 15.7), (19.1, 8.6)], 2.6, 2.1, .9)
icon('chevron-down', [down], 15.9, 8.6)
icon('chevron-up', [flipv(down)], 15.6, 8.8)

# a chevron with a second one behind it as a line: jump a page
jump = fat([(4.9, 11.4), (12, 17.3), (19.1, 11.4)], 2.4, 2, .9)
icon('jump-down', [jump], 17.6, 11.6, line='M5.6 3.4L12 8.6L18.4 3.4')
icon('jump-up', [flipv(jump)], 11.4, 6.2, line='M5.6 20.6L12 15.4L18.4 20.6')

# arrows with a stem: move something, go somewhere
H = 2.5
def arrow():                                                # pointing up
    return poly([(12, 1.7, 1.6), (20.9, 10.9, 1.3), (12+H+.5, 10.9, .7), (12+H+.5, A1, 2.1), (12-H-.5, A1, 2.1), (12-H-.5, 10.9, .7), (3.1, 10.9, 1.3)])
up = arrow()
icon('arrow-up', [up], 17.2, 7.8)
icon('arrow-down', [flipv(up)], 15.6, 7)
right = turn(up, 90)
icon('arrow-right', [right], 15.2, 9.2)
icon('arrow-left', [flip(right)], 15.2, 9.2)
icon('stop', [rect(3.6, 3.6, 20.4, 20.4, 4.4)], 16.8, 7)
