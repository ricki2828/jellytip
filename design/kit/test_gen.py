#!/usr/bin/env python3
"""python3 -m unittest design/kit/test_gen.py : the validator, the conversions, and that the output is current."""
import contextlib
import io
import math
import os
import random
import sys
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import gen as g  # noqa: E402

LINE = '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">'
BARE = '<svg viewBox="0 0 24 24">'


def icon(body, head=LINE, name="thing"):
    return g.read_icon(name, head + body + "</svg>")


def committed():
    folder = os.path.join(g.KIT, "icons")
    icons = g.read_icons([(f, g._read(os.path.join(folder, f))) for f in os.listdir(folder) if f.endswith(".svg")])
    direction = g.read_direction(g._read(os.path.join(g.KIT, "direction.json")), icons)
    return icons, direction, g.read_dip(g._read(os.path.join(g.KIT, "dip.json")), icons)


def data(body, head=LINE):
    return [p["d"] for p in icon(body, head)["parts"]]


def sample(ops, n=400):
    """Points along a path, worked out independently of g.bounds."""
    pts, x, y, sx, sy = [], 0, 0, 0, 0
    for op in ops:
        if op[0] == "Z":
            x, y = sx, sy
            continue
        if op[0] in "CQ":
            p = [(x, y), *zip(op[1::2], op[2::2])]
            for i in range(n + 1):
                q = p
                while len(q) > 1:
                    q = [tuple(a + (b - a) * i / n for a, b in zip(u, v)) for u, v in zip(q, q[1:])]
                pts.append(q[0])
        x, y = op[-2:]
        pts.append((x, y))
        if op[0] == "M":
            sx, sy = x, y
    return pts


class Rejects(unittest.TestCase):
    def bad(self, body, why, head=LINE, name="thing"):
        with self.assertRaisesRegex(g.KitError, why):
            icon(body, head, name)

    def test_elements(self):
        for tag in ("mask", "clipPath", "filter", "linearGradient", "pattern", "text", "use", "ellipse", "polygon", "defs", "style", "title"):
            self.bad(f"<{tag}/>", f"<{tag}> is not allowed")
        self.bad("", "nothing drawn")
        self.bad("<g></g>", "nothing drawn")
        self.bad('hello<path class="a" d="M4 4L8 8"/>stray', "text inside")

    def test_attributes(self):
        for attr in ("id", "transform", "style", "stroke-dasharray", "fill-opacity", "mask", "clip-path", "filter"):
            self.bad(f'<path class="a" d="M4 4L8 8" {attr}="x"/>', f"{attr}' is not allowed on <path>")
        self.bad('<g transform="scale(2)"><path class="a" d="M4 4L8 8"/></g>', "'transform' is not allowed on <g>")
        self.bad('<g class="a"><path class="a" d="M4 4L8 8"/></g>', "'class' is not allowed on <g>")
        self.bad('<g opacity=".5"><path class="a" d="M4 4L8 8"/></g>', "'opacity' is not allowed on <g>")

    def test_part_names(self):
        for c in ("", 'class="a b"', 'class="Coat"', 'class="coat-1"', 'class="1a"'):
            self.bad(f'<path {c} d="M4 4L8 8"/>', "exactly one part name")

    def test_paint(self):
        self.bad('<path class="a" d="M4 4L8 8" stroke="#fff"/>', "only currentColor")
        self.bad('<path class="a" d="M4 4L8 8" fill="red"/>', "only currentColor")
        self.bad('<path class="a" d="M4 4L8 8" fill="currentColor"/>', "not both")
        self.bad('<path class="a" d="M4 4L8 8" stroke="none"/>', "not neither")
        self.bad('<path class="a" d="M4 4L8 8" stroke="currentColor"/>', "fill is not set", BARE)
        self.bad('<line class="a" x1="4" y1="4" x2="9" y2="9" fill="currentColor"/>', "no area", BARE)
        self.bad('<path class="a" d="M4 4L8 8" opacity="1.2"/>', "0 to 1")
        self.bad('<path class="a" d="M4 4L8 8" stroke-width="0"/>', "above 0")
        self.bad('<path class="a" d="M4 4L8 8" stroke-width="2px"/>', "plain number")
        self.bad('<path class="a" d="M4 4L8 8" stroke-linecap="arrow"/>', "stroke-linecap")

    def test_path_data(self):
        self.bad('<path class="a" d=""/>', "empty path")
        self.bad('<path class="a" d="L4 4"/>', "start with M")
        self.bad('<path class="a" d="M4 4L8"/>', "needs 2 numbers")
        self.bad('<path class="a" d="M4 4B8 8"/>', "unknown path command")
        self.bad('<path class="a" d="M4 4L8 8#"/>', "needs 2 numbers")
        self.bad('<path class="a" d="M4 4L8 8Z 3"/>', "unreadable")
        self.bad('<path class="a" d="M4 4A2 2 0 2 1 8 8"/>', "flags")
        self.bad('<path class="a" d="M4 4A2 2 0 1 1 4 4"/>', "two halves")
        self.bad('<path class="a" d="M4 4L8 8M12 12"/>', "no length")
        self.bad('<path class="a" d="M12 12h0"/>', "no length")

    def test_bounds(self):
        self.bad('<path class="a" d="M1.9 4L8 8"/>', "2-unit padding")
        self.bad('<circle class="a" cx="12" cy="12" r="10.1"/>', "2-unit padding")
        # end points and controls look fine, the curve itself does not
        self.bad('<path class="a" d="M4 4C4 -2 20 -2 20 4"/>', "2-unit padding")
        self.bad('<path class="a" d="M4 6A8 8 0 0 1 20 6"/>', "2-unit padding")
        self.bad('<path class="a" d="M2 4L8 8" stroke-width="5"/>', "stroke leaves")
        self.bad('<path class="a" d="M0 4L8 8"/>', "stroke leaves", LINE.replace("0 0 24 24", "0 0 60 40"))
        self.bad('<path class="a" d="M4 4L61 8"/>', "outside the viewBox", LINE.replace("0 0 24 24", "0 0 60 40"))

    def test_frame(self):
        self.bad('<path class="a" d="M4 4L8 8"/>', "viewBox", "<svg>")
        self.bad('<path class="a" d="M4 4L8 8"/>', "viewBox", '<svg viewBox="0 0 24">')
        self.bad('<path class="a" d="M4 4L8 8"/>', "not allowed on <svg>", '<svg viewBox="0 0 24 24" class="x">')
        for name in ("Play", "skip_back", "10s", "a--b", "all", "class"):
            self.bad('<path class="a" d="M4 4L8 8"/>', "file name", name=name)

    def test_every_bad_file_is_named(self):
        bad, ok = "<svg/>", LINE + '<path class="a" d="M4 4L8 8"/></svg>'
        with self.assertRaises(g.KitError) as e:
            g.read_icons([("b.svg", bad), ("a.svg", "<svg"), ("c.svg", ok), ("a-1.svg", ok), ("a1.svg", ok)])
        text = str(e.exception)
        for want in ("a.svg:", "b.svg:", "a1.svg: same Kotlin name as a-1.svg"):
            self.assertIn(want, text)
        self.assertNotIn("c.svg", text)


class Converts(unittest.TestCase):
    def test_line_circle_rect(self):
        self.assertEqual(data('<line class="a" x1="4" y1="5" x2="20" y2="5"/>'), ["M4 5L20 5"])
        self.assertEqual(data('<circle class="a" cx="12" cy="12" r="3"/>'), ["M15 12A3 3 0 0 1 9 12A3 3 0 0 1 15 12Z"])
        self.assertEqual(data('<rect class="a" x="4" y="5" width="16" height="10"/>'), ["M4 5L20 5L20 15L4 15Z"])
        self.assertEqual(
            data('<rect class="a" x="4" y="5" width="16" height="10" rx="2"/>'),
            ["M6 5L18 5A2 2 0 0 1 20 7L20 13A2 2 0 0 1 18 15L6 15A2 2 0 0 1 4 13L4 7A2 2 0 0 1 6 5Z"],
        )

    def test_rect_radius_is_capped_and_mirrored(self):
        pill = data('<rect class="a" x="4" y="8" width="16" height="6" ry="50"/>')[0]
        self.assertEqual(pill, "M12 8A8 3 0 0 1 20 11A8 3 0 0 1 12 14A8 3 0 0 1 4 11A8 3 0 0 1 12 8Z")

    def test_relative_and_shorthand(self):
        same = {
            "m4 4 4 0v4h-4z": "M4 4L8 4L8 8L4 8Z",
            "M4 4 8 4 8 8": "M4 4L8 4L8 8",
            "M4 12c1-2 3-2 4 0s3 2 4 0": "M4 12C5 10 7 10 8 12C9 14 11 14 12 12",
            "M4 12S7 10 8 12": "M4 12C4 12 7 10 8 12",
            "M4 12q2-2 4 0t4 0": "M4 12Q6 10 8 12Q10 14 12 12",
            "M4 12a2 2 0 014 0": "M4 12A2 2 0 0 1 8 12",
            "M4 12A0 2 0 0 1 8 12": "M4 12L8 12",
            "M4 4h4v4zl2 6": "M4 4L8 4L8 8ZM4 4L6 10",
            "M.5.5 1.5-1e0": "M0.5 0.5L1.5 -1",
        }
        for d, want in same.items():
            self.assertEqual(g.path_data(g.parse_path(d)), want, d)

    def test_every_contour_starts_with_its_own_move(self):
        d = data('<path class="a" d="M8 5v14m7-14v14"/>')[0]
        self.assertEqual(d, "M8 5L8 19M15 5L15 19")

    def test_inherits_from_svg_and_g(self):
        body = '<g stroke-width="1.5"><path class="a" d="M4 4L8 8"/></g><path class="b" d="M4 4L8 4L8 8Z" stroke="none" fill="currentColor" fill-rule="evenodd" opacity="0"/>'
        a, b = icon(body)["parts"]
        self.assertEqual((a["part"], a["stroke"], a["width"], a["cap"], a["alpha"]), ("a", True, 1.5, "round", 1))
        self.assertEqual((b["part"], b["stroke"], b["evenodd"], b["alpha"]), ("b", False, True, 0))

    def test_namespace_is_optional(self):
        body = '<path class="a" d="M4 4L8 8"/>'
        self.assertEqual(data(body), data(body, LINE.replace("<svg", '<svg xmlns="http://www.w3.org/2000/svg"')))


class Bounds(unittest.TestCase):
    def near(self, d, want):
        for a, b in zip(g.bounds(g.parse_path(d)), want):
            self.assertAlmostEqual(a, b, places=3, msg=d)

    def test_arcs(self):
        self.near("M4 12A8 8 0 0 1 20 12", (4, 4, 20, 12))
        self.near("M4 12A8 8 0 0 0 20 12", (4, 12, 20, 20))
        self.near("M12 4A8 8 0 0 1 20 12", (12, 4, 20, 12))
        self.near("M12 4A8 8 0 1 0 20 12", (4, 4, 20, 20))
        self.near("M4 12A1 1 0 0 1 20 12", (4, 4, 20, 12))  # too small a radius grows, as in SVG
        self.near("M12 4A4 8 0 0 1 12 20A4 8 0 0 1 12 4Z", (8, 4, 16, 20))
        self.near("M12 4A8 4 90 0 1 12 20A8 4 90 0 1 12 4Z", (8, 4, 16, 20))
        r = math.sqrt((8 * 8 + 4 * 4) / 2)  # half extent of an 8 x 4 ellipse turned 45 degrees
        k = 8 / math.sqrt(2)
        self.near(f"M{12 - k} {12 - k}A8 4 45 0 1 {12 + k} {12 + k}A8 4 45 0 1 {12 - k} {12 - k}Z", (12 - r, 12 - r, 12 + r, 12 + r))

    def test_curves_against_sampling(self):
        rnd = random.Random(7)
        for _ in range(60):
            p = [round(rnd.uniform(-10, 30), 2) for _ in range(12)]
            ops = [("M", *p[:2]), ("C", *p[2:8]), ("Q", *p[8:12])]
            pts = sample(ops)
            got = g.bounds(ops)
            want = (min(x for x, _ in pts), min(y for _, y in pts), max(x for x, _ in pts), max(y for _, y in pts))
            for a, b in zip(got, want):
                self.assertAlmostEqual(a, b, delta=0.01)


class Small(unittest.TestCase):
    A = LINE + '<path class="a" d="M4 4L8 8"/></svg>'
    B = LINE + '<path class="b" d="M4 4L9 9"/></svg>'

    def test_small_drawing_sits_inside_its_icon(self):
        icons = g.read_icons([("play.sm.svg", self.B), ("play.svg", self.A), ("stop.svg", self.A)])
        self.assertEqual([i["name"] for i in icons], ["play", "stop"])
        self.assertEqual(icons[0]["small"]["parts"][0]["d"], "M4 4L9 9")
        self.assertIsNone(icons[1]["small"])
        kt, ts = g.kotlin_icons(icons), g.ts_icons(icons)
        self.assertIn('small = JtIconData(\n                name = "play.sm",', kt)
        self.assertEqual(kt.count("val All: List<JtIconData> by lazy {\n        listOf(\n            Play,\n            Stop,\n"), 1)
        self.assertIn('small: {\n      viewBox: [0, 0, 24, 24],\n      parts: [\n        { part: "b"', ts)

    def test_small_drawing_needs_a_plain_icon(self):
        with self.assertRaisesRegex(g.KitError, "play.sm.svg: a small drawing without its plain one"):
            g.read_icons([("play.sm.svg", self.A), ("stop.svg", self.A)])
        wide = self.A.replace("0 0 24 24", "0 0 60 40")
        for a, b in ((wide, self.A), (self.A, wide)):
            with self.assertRaisesRegex(g.KitError, "only a 24-unit icon"):
                g.read_icons([("play.svg", a), ("play.sm.svg", b)])

    def test_small_drawing_may_reach_half_a_unit_further(self):
        near, over = (self.A.replace("M4 4", f"M4 {y}") for y in (1.5, 1.4))
        g.read_icons([("play.svg", self.A), ("play.sm.svg", near)])
        with self.assertRaisesRegex(g.KitError, "play.sm.svg: .*1.5-unit padding"):
            g.read_icons([("play.svg", self.A), ("play.sm.svg", over)])
        with self.assertRaisesRegex(g.KitError, "play.svg: .*2-unit padding"):
            g.read_icons([("play.svg", near)])


class Direction(unittest.TestCase):
    TEXT = '{"name":"x","on":{"coat":{"opacity":1,"accent":true}},"spot":{"coat":{"accent":true}},"dip":{},"press":{"ms":9,"at":[0,1],"scale":[1,1]}}'

    def icons(self):
        coat = LINE + '<path class="coat" d="M4 4L8 8" opacity="0"/></svg>'
        return g.read_icons([("a.svg", coat), ("a.sm.svg", coat), ("spot.svg", coat.replace("0 0 24 24", "0 0 60 40"))])

    def test_marks_parts(self):
        icons = self.icons()
        g.read_direction(self.TEXT, icons)
        kt, ts = g.kotlin_icons(icons), g.ts_icons(icons)
        self.assertEqual(kt.count("alpha = 0f, onAlpha = 1f, accent = JtAccent.WhenOn"), 2)
        self.assertEqual(kt.count("alpha = 0f, accent = JtAccent.Always"), 1)
        self.assertEqual(ts.count('alpha: 0, onAlpha: 1, accent: "on"'), 2)
        self.assertEqual(ts.count('alpha: 0, accent: "always"'), 1)

    def test_rejects(self):
        for a, b, why in (
            ('"on":{"coat"', '"on":{"goat"', "on.goat: no drawing"),
            ('"opacity":1', '"opacity":2', "opacity 0 to 1"),
            ('"opacity":1', '"colour":1', "opacity 0 to 1"),
            ('"at":[0,1]', '"at":[0,0.5]', "press"),
            ('"press"', '"push"', "want name"),
        ):
            with self.assertRaisesRegex(g.KitError, why):
                g.read_direction(self.TEXT.replace(a, b), self.icons())

    def test_moves(self):
        text = self.TEXT[:-1] + ',"moves":{"play":{"holdMs":90,"over":1.06,"at":[0,0.4,1],"y":[0,6,0],"riseEasing":[0.5,0,0.2,1]}}}'
        d = g.read_direction(text, self.icons())
        dip = {"lengths": [5, 7.2], "spots": {"spot": {"d": "M0 0", "slab": "M1 1", "dip": 43.52}}}
        kt, ts = g.kotlin_moves(d, dip), g.ts_moves(d, dip)
        for line in ("object Play {", "const val HOLD_MS = 90\n", "const val OVER = 1.06f", "val Y: FloatArray = floatArrayOf(0f, 6f, 0f)",
                     "val RiseEasing: CubicBezierEasing = CubicBezierEasing(0.5f, 0f, 0.2f, 1f)", '"spot" to JtSpotForm("M0 0", "M1 1", 43.52f)'):
            self.assertIn(line, kt)
        for line in ("holdMs: 90,", "y: [0, 6, 0],", 'riseEasing: "cubic-bezier(0.5, 0, 0.2, 1)"', '"spot": { d: "M0 0", slab: "M1 1", dip: 43.52 }'):
            self.assertIn(line, ts)
        for a, b in (("[0,0.4,1]", "[0,0.4,0.9]"), ("[0,6,0]", "[0,6]"), (",0.2,1]}", ",0.2]}")):
            with self.assertRaisesRegex(g.KitError, "moves.play"):
                g.read_direction(text.replace(a, b), self.icons())


class Dip(unittest.TestCase):
    def test_rejects(self):
        icons = Direction().icons()
        good = '{"wave":"M0 0H9V9Z","wave_sm":"M0 0H9V9Z","forms":{"a":{"d":"M4 4H8V8Z","rest":16,"dip":7,"phase":0}}}'
        self.assertEqual(g.read_dip(good, icons)["forms"]["a"]["d"], "M4 4L8 4L8 8Z")
        for a, b, why in (
            ('"a":', '"b":', "b: no such icon\\ndip.json: a: no form"),
            ('"rest":16', '"rest":6', "dip < rest"),
            ("M4 4H8", "M1 4H8", "padding"),
            ('"phase":0', '"faze":0', "phase"),
        ):
            with self.assertRaisesRegex(g.KitError, why):
                g.read_dip(good.replace(a, b), icons)

    def test_wavelength(self):
        """A shift by one length must give the same wave back."""
        dip = committed()[2]
        for key, length in zip(("wave", "small"), dip["lengths"]):
            pts = [p for p in sample(g.parse_path(dip[key]), 40) if abs(p[1]) < 2 and -10 < p[0] < 20]
            for x, y in (p for p in pts if p[0] < 5):
                self.assertLess(min(math.dist((x + length, y), q) for q in pts), 0.05, key)
        self.assertEqual(dip["lengths"], [5, 7.2])

    def test_the_wave_stops_exactly_where_the_static_coat_is_drawn(self):
        """At the end of a move the clipped wave is swapped for coat or coatrest. Every point of that coat's edge must
        lie on the form's outline or on the wave, or the swap would show."""
        icons, _, dip = committed()
        waves = {k: sample(g.parse_path(dip[k]), 40) for k in ("wave", "small")}
        for icon in (i for i in icons if i["box"] == g.GRID):
            for drawing, key, wave in ((icon, icon["name"], "wave"), (icon["small"], icon["name"] + ".sm", "small")):
                form = dip["forms"].get(key) or dip["forms"][icon["name"]]
                edge = [q for c in g.contours(g.parse_path(form["d"])) for q in dense(outline(c))]
                for part, y in (("coatrest", form["rest"]), ("coat", form["dip"])):
                    line = [(a + form["phase"], b + y) for a, b in waves[wave] if -1 < a + form["phase"] < 25]
                    for p in (p for p in drawing["parts"] if p["part"] == part):
                        off = max(
                            min(math.dist(q, r) for r in edge + line) for c in g.contours(g.parse_path(p["d"])) for q in outline(c)
                        )
                        self.assertLess(off, 0.12, f"{key} {part}")


def outline(ops):
    return sample(ops, 12) + ([sample(ops, 1)[0]] if ops[-1][0] == "Z" else [])


def dense(pts):
    out = []
    for a, b in zip(pts, pts[1:]):
        n = max(1, int(math.dist(a, b) / 0.1))
        out += [(a[0] + (b[0] - a[0]) * i / n, a[1] + (b[1] - a[1]) * i / n) for i in range(n + 1)]
    return out


class Output(unittest.TestCase):
    def test_target_detection(self):
        self.assertEqual(g.pick_targets("auto", lambda p: p == "web/src"), ["web"])
        self.assertEqual(g.pick_targets("auto", lambda p: p == g.TV_PKG), ["tv"])
        self.assertEqual(g.pick_targets("auto", lambda p: True), ["web"])  # the web branch also has an old TV app
        self.assertEqual(g.pick_targets("both", lambda p: False), ["tv", "web"])
        with self.assertRaises(g.KitError):
            g.pick_targets("auto", lambda p: False)

    def test_both_platforms_get_the_same_paths(self):
        body = '<circle class="dot" cx="12" cy="12" r="3"/><path class="coat" d="M4 4h4v4z" fill="currentColor" stroke="none" fill-rule="evenodd" opacity=".5"/>'
        icons = [icon(body, name="skip-10")]
        kt, ts = g.kotlin_icons(icons), g.ts_icons(icons)
        for p in icons[0]["parts"]:
            self.assertIn(p["d"], kt)
            self.assertIn(p["d"], ts)
        self.assertIn("val Skip10: JtIconData by lazy {", kt)
        self.assertIn('JtIconPart("coat", "M4 4L8 4L8 8Z", stroke = false, alpha = 0.5f, evenOdd = true)', kt)
        self.assertIn('{ part: "coat", d: "M4 4L8 4L8 8Z", stroke: false, alpha: 0.5, evenOdd: true }', ts)
        self.assertIn('"skip-10": {', ts)

    def test_tokens(self):
        good = '{"durations":{"focusDim":160},"easings":{"exit":[0.4,0,1,1]},"radii":{"sm":6},"reducedMotion":{"duration":0,"opacity":120}}'
        t = g.read_tokens(good)
        self.assertIn("const val FOCUS_DIM = 160", g.kotlin_tokens(t))
        self.assertIn("val Exit: CubicBezierEasing = CubicBezierEasing(0.4f, 0f, 1f, 1f)", g.kotlin_tokens(t))
        self.assertIn('exit: "cubic-bezier(0.4, 0, 1, 1)"', g.ts_tokens(t))
        css = g.css_tokens(t)
        self.assertIn("--jt-dur-focus-dim: 160ms;", css)
        reduced = css[css.index("@media") :]
        self.assertIn("--jt-dur-focus-dim: 0ms;", reduced)
        self.assertIn("--jt-fade-focus-dim: 120ms;", reduced)
        for a, b in (("160", "-1"), ("160", "1.5"), ("0.4,", "1.4,"), ('"sm"', '"S m"'), ('"radii"', '"radius"')):
            with self.assertRaises(g.KitError):
                g.read_tokens(good.replace(a, b))

    def test_committed_output_is_current(self):
        err = io.StringIO()
        with contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(err):
            self.assertEqual(g.main(["--check"]), 0, err.getvalue())


if __name__ == "__main__":
    unittest.main()
