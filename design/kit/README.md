# jtkit: one icon and motion library for the TV and web apps

`design/kit/` holds the masters and is identical on the TV branch and the web branch. `gen.py` turns it into Kotlin and
TypeScript. The menus, the title pages, the Home buttons and the phone player use it so far. The drawings and the dip motion are the picked direction, Dip
(22-Dec-2026). `draw/` holds the forms the masters are made from: change those, run `draw/build.py`, then `gen.py`.

## Add, change or swap icons

1. Put `name.svg` in `design/kit/icons/` (lower-case words joined by `-`). Delete a file to drop an icon.
   `name.sm.svg` beside it is the same icon drawn for 18 px/dp and under; `JtIcon` picks it by size. It is optional.
2. `python3 design/kit/gen.py` checks every master, lists every fault, and writes this branch's generated files.
3. Commit the masters and the generated files, then copy `design/kit/` to the other branch and run it there.

`python3 design/kit/gen.py --check` exits 1 when a generated file is stale. Tests: `python3 -m unittest design/kit/test_gen.py`.
It writes for the web if `web/src` exists, otherwise for the TV (the web branch also carries an old TV app). In a
checkout that really holds both, pass `--target both`.

`skip-back` becomes `JtIcons.SkipBack` on TV and `"skip-back"` on web.

## The files

| File | What | Goes if another direction is picked |
|---|---|---|
| `icons/` | the masters | yes |
| `tokens.json` | durations, easings, radii | no |
| `direction.json` | which parts change when an icon is on, and the timings of every move | yes |
| `dip.json` | the wave, and per icon the outline its coat lives in and the wave's height at rest and dipped | yes |

`dip.json` is direction A's `motion.json`, unchanged. Small drawings always move with `wave_sm`; those that need their own
outline, heights or shift have a `name.sm` entry, the rest use their icon's. A test checks that every static coat ends
exactly where the wave stops. The `spot` entry drives its arrival.

## What a master may contain

- `<svg viewBox="0 0 24 24">`. Any other viewBox makes it a spot drawing.
- `path` (all SVG path commands), `circle`, `rect`, `line`, and `g` for grouping only.
- On each element: one `class` (its part name, `[a-z][a-z0-9]*`), and a fill or a stroke in `currentColor`, not both.
  Optional: `opacity`, `stroke-width`, `stroke-linecap`, `stroke-linejoin`, `fill-rule`. Paint and stroke attributes may
  sit on `<svg>` or `<g>` instead. `fill` must be stated somewhere, because SVG's default is black.
- Everything else is refused: masks, clips, filters, gradients, ids, transforms, style, text, other colours.
- Bounds, 24-unit icons: the geometry (for a stroke, its centre line) stays 2 units inside the edge, measured at the true
  extremes of curves and arcs, and the ink stays inside the viewBox. A `.sm` drawing may come to 1.5 units. Spot drawings: the ink stays inside the viewBox. A
  mitre tip sharper than a right angle is not measured.
- Strokes that cross belong in one `path`. Two elements that overlap show a darker patch in see-through ink.

## Parts and motion

A part name is what motion addresses, and a direction chooses its own (Dip: `coatrest`, `coat`, `body`, `line`, `detail`, `dot`). Several
elements may share one. A part may rest at `opacity="0"` and be shown by motion.

| Change to a part | TV, inside `JtIcon(icon) { part("coat") { ... } }` | Web, on `.jt-p-coat` |
|---|---|---|
| fade (replaces the master's opacity) | `alpha = 0.5f` | `opacity` |
| move, in grid units | `translateY = 12f` | `transform: translateY(12px)` |
| scale, about the middle by default | `scaleX`, `scaleY`, `pivotX`, `pivotY` | `transform: scale()`, `transform-origin` |
| recolour | `tint = Color.Red` | `fill` or `stroke` |
| draw a stroke on | `trim = 0.5f` | `jtTrim(0, 1)`, or `stroke-dasharray: 1 2` |

- `trim` starts every contour of a part together and measures against their total length, so a part with two equal contours
  is already complete at 0.5. For exact timing, or one after another, give each contour its own part.
- TV: read animated values inside the `parts` block. It runs while drawing, so the icon redraws without recomposing.
  A part name the drawing does not have changes nothing and gives no warning.
- Web: import `kit.css` once. Set the settled state first, then call `jtAnimate(el, frames, "focus")` towards it.
- A direction's motion is a set of small functions over these, kept beside the kit (`web/src/kit/`, `jellytip/kit/`).
  The generator and `JtIcon` do not change when the direction does.

## On and off

`JtIcon(JtIcons.Heart, on = inList)` / `<JtIcon name="heart" on={inList} />`. In the Dip set `coatrest` is hidden and
`coat` appears in the accent (#e2264d); every other part stays in the content colour. A spot drawing's coat is always
in the accent. Use an opaque colour: the coat runs under the outline, so see-through ink shows a seam. A dimmed tab is
#a1a09e, not 64% ink.

## Motion

Nothing loops, nothing queues, every move ends exactly on the static drawing, and a change during a move starts from where
the wave is. The timings live in `direction.json` (`dip`, `press`, `moves`); both platforms make the same plans from them
(TV `JtMovePlan.kt`, `JtPlayPlan.kt`; web `dip.ts`, `press.ts`, `play.ts`). On the phone, Play uses the Play moment (web `src/lib/playMoment.ts`); on the TV it is not switched on, its cost there is not measured.

### The coat of an icon

`JtDipIcon` is `JtIcon` whose changes move: `JtDipIcon(JtIcons.Heart, on = inList)`, `<JtDipIcon name="heart" on={inList} />`.

| Change | What plays | Reduced motion |
|---|---|---|
| off to on | the wave rises, 240 ms, in the accent | the coat fades in, 120 ms |
| the same with `turnOn` Get / `"get"` ("Get it") | the same in 340 ms | the same fade |
| the same with `turnOn` Listen / `"listen"` | up in 252 ms, then one whole wave goes by, 900 ms in all | the same fade |
| on to off | the wave falls, 240 ms, in ink | instant |
| on to off with `offAtOnce` (tabs, the rail: another item took over) | nothing, an instant swap | instant |
| the icon itself changes and is on (add to check) | the coat comes up from the bottom, 260 ms | instant |
| the icon itself changes and is off (play to pause) | the same to the resting line, 200 ms, in ink | instant |
| `focused` turns true (TV focus) | off: the coat comes up from the bottom, in ink; on: from 5 units below its line, in the accent; 200 ms | nothing |
| `ticks` goes up by one (skip 10 seconds) | up to the dipped line and back, 400 ms, in the accent | the dipped coat for 200 ms |

Several at once: the change of icon or of on plays. Losing focus plays nothing, and a coat on its way up gets there.

### Around the icon

| Move | TV | Web | Reduced motion |
|---|---|---|---|
| the pressed thing: 1, 0.96, 1.02, 1 over 240 ms | `val press = rememberJtPress()`, `Modifier.jtPress(press)`, `press.play()` | `jtPress(element)` | nothing |
| "Get it" badge: down 6, up 1, back, 340 ms, with `turnOn` Get | `rememberJtBadgeDip()`, `Modifier.jtBadgeDip(badge)`, `badge.play()` | `jtBadgeDip(element)` | nothing |
| a focused row's cream fill: whole on the first frame at .97 x .9, then 1.01 x 1.03, then 1, 180 ms | `Modifier.jtFocusFill(focused)` | `jtFocusFill(fill)`, as the fill appears | nothing |
| an empty-state drawing arrives: it fades in, then the coat runs down it, 0.8 s, once | `JtSpot()` | `<JtSpot />` | it is simply there |

The fill's easing runs over the whole 180 ms, as in the picked prototype, so it is at its largest after about 30 ms.

### The Play moment

A sheet of jelly rises over the whole surface with its wave edge leading while the play triangle grows from the button to the
middle; behind full cover the content is swapped; the sheet leaves upwards. 520 + 90 + 480 = 1090 ms.

- TV: `val play = rememberJtPlayMoment(plainCut)`, `JtPlayLayer(play)` over everything that changes, `play.play(iconBoundsInRoot) { swap }`.
  Hide the button's own play icon while `play.running`.
- Web: `const play = useJtPlayMoment(surfaceRef, { plainCut })`, `play.current?.play(iconElement, swap)`. It hides the icon itself.
- Keep it above what is swapped. The surface must be the positioned element the sheet covers.
- Each accepted play calls the swap exactly once and the sheet always goes: also when cancelled, when its screen goes away and
  when the swap throws. A press while the sheet is still rising is refused (false); once it has covered, a new press takes over
  from where the sheet is.
- **Going away on the way up still swaps.** If the screen unmounts (or leaves the composition) before the sheet has covered, the
  swap is called at that moment. A screen the user can back out of must therefore ignore it once it is gone, or Back would lead
  to the player.
- The sheet follows a surface that changes size, and the swap only ever happens behind full cover. When no frames are drawn the
  web gives up waiting, covers at once and swaps; the TV waits for its next frame.
- The wave keeps the logo's proportion on every screen: three and a half waves across, each eight times as long as it is high from
  its middle line. On the 960 x 540 dp TV that is 274 dp long, 34 dp to each side.
- The sheet is one flat-colour path moved by translation only. **What it costs on the Chromecast is not measured.** `plainCut`
  swaps in one frame with no sheet, as reduced motion does.

## Tokens (`tokens.json`)

| Kind | Values | TV | Web |
|---|---|---|---|
| duration, ms | press 80, micro 120, focusDim 160, focus 220, sheet 340, crossfade 480, moment 1100 | `JtDuration.FOCUS_DIM` | `--jt-dur-focus-dim`, `JT_DURATIONS` |
| easing | cinema (.22,1,.36,1), snappy (.2,0,0,1), exit (.4,0,1,1) | `JtEase.Cinema` | `--jt-ease-cinema`, `JT_EASINGS` |
| radius | sm 6, md 10, lg 14, xl 20 | `JtRadius.Md` | `--jt-radius-md`, `JT_RADII` |

`moment` is for the one big transition. Reduced motion: every duration becomes 0, except an opacity change, which takes
120 ms. `jtTween` and `jtAnimate` do this for you. In CSS, time movement with `--jt-dur-*` and opacity with
`--jt-fade-*`. On TV, Compose ends its own animations at once when the system animation scale is 0, so that fade is
instant in practice.

## Migration map (stub)

The 40 subjects used most today, both apps added together. "Kit name" is a proposal until the real masters land. Forms
are counts of places in source: FA is Font Awesome, XML is a drawable, text is a typed character. TV paths are under
`app/src/main/java/com/github/damontecres/wholphin/`, web paths under `web/src/`.

| Subject | Kit name | TV today | Web today |
|---|---|---|---|
| play | `play` | Material 18 + XML 6 + text 6 + FA 1 + FA raw 1 + FA kids 1, e.g. `jellytip/JellytipCinemaSheet.kt:138` | text 7 + SVG 3, e.g. `components/LiveMatchHero.tsx:195` |
| chevron-right | `chevron-right` | text 11, e.g. `jellytip/iptv/JellytipLiveHero.kt:327` | text 18, e.g. `components/ChannelsRow.tsx:284` |
| loading | none: a spinner, not a drawing | spinner 21, e.g. `jellytip/kids/KidsRulesLoading.kt:57` | CSS 8, e.g. `components/RecommendSheet.tsx:115` |
| close | `close` | text 3 + Material 2, e.g. `jellytip/JellytipCinemaSheet.kt:523` | text 14 + SVG 1, e.g. `components/BackArrow.tsx:20` |
| watched | `check` | text 5 + FA 4 + FA raw 1 + Material 1, e.g. `jellytip/JellytipCinemaSheet.kt:142` | text 9, e.g. `components/Card.tsx:163` |
| rating-star | `rating-star` | text 7 + Material 4, e.g. `jellytip/JellytipDetailsUi.kt:549` | text 8, e.g. `components/Reviews.tsx:16` |
| favourite | `heart` | FA 11 + FA kids 3 + text 2, e.g. `jellytip/cards/JellytipTile.kt:132` | not drawn |
| check | `check` | text 8 + Material 5, e.g. `jellytip/iptv/JellytipIptvTracks.kt:260` | text 1, e.g. `components/TrackMenu.tsx:121` |
| more | `more` | Material 5 + text 3 + FA 2, e.g. `jellytip/JellytipDetailsBlock.kt:471` | text 2 + SVG 2, e.g. `components/ContinueTile.tsx:116` |
| delete | `delete` | Material 12 + FA raw 1, e.g. `jellytip/JellytipCinemaSheet.kt:166` | not drawn |
| sport-favourite | `sport-favourite` | text 5, e.g. `jellytip/iptv/JellytipLiveHero.kt:415` | text 6, e.g. `components/OnNowStrip.tsx:120` |
| add | `add` | Material 5 + text 1, e.g. `jellytip/askchat/AskChatPage.kt:1020` | text 4, e.g. `components/ChatAnswer.tsx:244` |
| sort-direction | `sort-direction` | FA 8, e.g. `ui/components/SortByButton.kt:113` | text 2, e.g. `components/LibraryFilterBar.tsx:67` |
| chevron-left | `chevron-left` | text 3 + FA 1 + Material 1, e.g. `jellytip/iptv/JellytipLiveHero.kt:327` | text 4, e.g. `components/LiveMatchHero.tsx:215` |
| tune | `tune` | FA 7 + XML 2, e.g. `jellytip/iptv/JellytipIptvPlayOverlay.kt:284` | not drawn |
| fantasy | `fantasy` | vector 3 + emoji 1, e.g. `jellytip/iptv/JellytipLivePanel.kt:1020` | emoji 2 + SVG 2, e.g. `components/BroadcastToast.tsx:21` |
| go-to | `go-to` | Material 7 + FA raw 1, e.g. `jellytip/JellytipCinemaSheet.kt:167` | not drawn |
| download | `download` | FA 3, e.g. `ui/main/settings/HomeSettingsRowList.kt:114` | text 4, e.g. `components/DownloadButton.tsx:29` |
| follow | `follow` | FA 2 + text 2, e.g. `jellytip/iptv/JellytipSportSettingsPage.kt:194` | text 3, e.g. `components/FollowButton.tsx:37` |
| liked | `liked` | text 4, e.g. `jellytip/JellytipDetailsUi.kt:550` | text 3, e.g. `components/Reviews.tsx:114` |
| move-down | `move-down` | FA 5 + text 1, e.g. `jellytip/me/JellytipMePages.kt:527` | text 1, e.g. `components/HomeEdit.tsx:167` |
| move-up | `move-up` | FA 5 + text 1, e.g. `jellytip/me/JellytipMePages.kt:520` | text 1, e.g. `components/HomeEdit.tsx:147` |
| pause | `pause` | XML 6, e.g. `jellytip/iptv/JellytipIptvPlayOverlay.kt:269` | text 1, e.g. `screens/Player.tsx:960` |
| shuffle | `shuffle` | FA 6 + FA raw 1, e.g. `jellytip/JellytipCinemaSheet.kt:150` | not drawn |
| odds | `odds` | vector 3, e.g. `jellytip/iptv/JellytipLivePanel.kt:1020` | SVG 2 + emoji 1, e.g. `components/BroadcastToast.tsx:19` |
| subtitles | `subtitles` | FA raw 3 + XML 2 + FA 1, e.g. `jellytip/JellytipCinemaSheet.kt:152` | not drawn |
| chevron-down | `chevron-down` | Material 2 + FA 1 + Canvas 1, e.g. `jellytip/JellytipScrollHint.kt:83` | text 1, e.g. `components/TeamRemind.tsx:60` |
| movies | `movies` | FA kids 3 + FA 2, e.g. `jellytip/kids/KidsUi.kt:554` | not drawn |
| mylist-add | `add` | Material 2 + FA raw 1, e.g. `jellytip/JellytipCinemaSheet.kt:141` | text 1 + SVG 1, e.g. `screens/Details.tsx:519` |
| record | `record` | text 3, e.g. `jellytip/iptv/JellytipLiveHero.kt:388` | text 2, e.g. `components/StopRecordingSheet.tsx:43` |
| unread-dot | `unread-dot` | text 2, e.g. `jellytip/inbox/JellytipInboxPage.kt:290` | CSS 3, e.g. `components/Nav.tsx:165` |
| back | `back` | not drawn | text 2 + SVG 2, e.g. `components/BackArrow.tsx:10` |
| clear | `clear` | Material 4, e.g. `ui/components/FilterByButton.kt:118` | not drawn |
| info | `info` | FA raw 2 + text 1, e.g. `jellytip/JellytipCinemaSheet.kt:140` | SVG 1, e.g. `components/MatchInfo.tsx:34` |
| mic | `mic` | FA 3, e.g. `jellytip/askchat/AskChatPage.kt:1114` | SVG 1, e.g. `screens/Search.tsx:986` |
| mylist-on | `check` | Material 2, e.g. `jellytip/JellytipDetailsBlock.kt:449` | text 1 + SVG 1, e.g. `screens/Details.tsx:517` |
| reminder-set | `reminder-set` | text 2, e.g. `jellytip/iptv/JellytipTeamReminders.kt:107` | text 2, e.g. `components/TeamRemind.tsx:53` |
| remove | `remove` | FA raw 3 + FA 1, e.g. `jellytip/JellytipCinemaSheet.kt:155` | not drawn |
| reorder | `reorder` | text 2, e.g. `jellytip/journeys/JellytipJourneyMonograph.kt:827` | SVG 2, e.g. `screens/Journey.tsx:231` |
| search | `search` | Material 3 + FA kids 1, e.g. `jellytip/kids/KidsUi.kt:660` | not drawn |
