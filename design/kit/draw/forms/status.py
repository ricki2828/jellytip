"""Notices and marks."""
from core import *
DISC = circle(12, 12, 9.1)
icon('info', [DISC], 18.4, 6.6, phase=2.5, detail='M12 11.4V16', dots=[(12, 7.9, 1.35)])
icon('warning', [poly([(12, .6, 3), (23.6, 21, 3), (.4, 21, 3)])], 19.2, 8.8, phase=2.5, detail='M12 8.6V12.6', dots=[(12, 16, 1.3)])
icon('not-interested', [DISC], 17.6, 7, detail='M5.6 5.6L18.4 18.4')
icon('remove', [DISC], 17.6, 7, detail='M7.8 12H16.2')
icon('unavailable', [rect(A0, 4.1, A1, 19.9, 4.2)], 17.8, 6.6, detail='M9.2 9.2L14.8 14.8M14.8 9.2L9.2 14.8')
icon('record', [DISC], 17.6, 7, dots=[(12, 12, 3.7)])
