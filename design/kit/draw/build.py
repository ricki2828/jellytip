#!/usr/bin/env python3
"""python3 design/kit/draw/build.py: forms/*.py -> ../icons/*.svg and ../dip.json. Run ../gen.py after it.
--check: exit 1 if a committed master is not what the forms draw."""
import glob, importlib, json, os, sys
H = os.path.dirname(os.path.abspath(__file__)); KIT = os.path.dirname(H); sys.path[:0] = [H, os.path.join(H, 'forms')]
import core
from spot import spot_form, spot_svg

def build():
    for f in sorted(glob.glob(os.path.join(H, 'forms', '*.py'))): importlib.import_module(os.path.basename(f)[:-3])
    names = sorted(core.ICONS); out = {}
    for n in names: out[f'icons/{n}.svg'] = core.icon_svg(n); out[f'icons/{n}.sm.svg'] = core.icon_svg(n, True)
    out['icons/spot.svg'] = spot_svg()
    forms = {k: v for n in names for k, v in core.motion(n).items()}; forms['spot'] = spot_form()
    out['dip.json'] = json.dumps({'wave': core.slab(core.BIG), 'wave_sm': core.slab(core.SMALL), 'forms': forms}, indent=1)+'\n'
    return out

if __name__ == '__main__':
    out = build(); old = {'icons/'+f for f in os.listdir(os.path.join(KIT, 'icons')) if f.endswith('.svg')} | {'dip.json'}
    read = lambda f: open(os.path.join(KIT, f)).read() if os.path.exists(os.path.join(KIT, f)) else None
    stale = [f for f in out if read(f) != out[f]]+sorted(old-set(out))
    if '--check' in sys.argv: print('\n'.join(stale) or 'masters: current'); sys.exit(bool(stale))
    for f in stale:
        if f in out: open(os.path.join(KIT, f), 'w').write(out[f])
        else: os.remove(os.path.join(KIT, f))
    print(len(core.ICONS), 'icons,', len(stale), 'files changed')
