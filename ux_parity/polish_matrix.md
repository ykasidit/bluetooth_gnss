# Polish matrix: the small touches (review-polish1, reviewer Fable, 2026-12-23)

Owner's ask: "see what the smaller touches apps like Gmail or WhatsApp use that make it stand out, like the fade shadow
of the button or of the panel ... small animations ... small shadows, rounding ... Take the best and make as failing
test", and, as the centre of it: "in Gmail, when I press the name of the sender, there's a small arrow down ... when I
press, that arrow turns around, a small animation to show it worked. Right now our app, when I press the expand some
section, whatever section, is instant ... normal users will feel it's not polished, cheap, too engineering ... not
overly done, just with taste". And for the Connecting screen: "something more subtle yet not system default ... feel
like from the manufacturer, not a custom app".

The checks are `panels/test/polish1_*_browser.mjs` (each: `node test/polish1_<topic>_browser.mjs`, exit 1 on any FAIL;
`POLISH_LOOK=light` runs the press / nav / overlay / form / expand checks in the light look; the surface check runs
both looks itself). They read behaviour: a tone, a rectangle, a frame, an animation's properties and length, a
picture of a pressed control; never a class name or a source line. Shared code: `panels/test/support/polish1.mjs`.

## What the sources say, and what they do not

- **Material 3** numbers are from Google's own token files, read on 2026-12-23:
  material-web `tokens/versions/v0_192/_md-sys-motion.scss` (durations 50 / 100 / 150 / 200 / 250 / 300 / 350 / 400 ms
  ...; standard `cubic-bezier(0.2, 0, 0, 1)`, standard-decelerate `(0, 0, 0, 1)`, standard-accelerate `(0.3, 0, 1, 1)`,
  emphasized-decelerate `(0.05, 0.7, 0.1, 1)`, emphasized-accelerate `(0.3, 0, 0.8, 0.15)`), `_md-sys-state.scss`
  (hover 8 %, focus 12 %, pressed 12 %, dragged 16 %), `_md-sys-shape.scss` (4, 8, 12, 16, 28 px, full),
  `elevation/internal/_elevation.scss` (level 1 = `0 1px 2px` black 30 % + `0 1px 3px 1px` black 15 %; level 2 =
  `0 1px 2px` 30 % + `0 2px 6px 2px` 15 %; level 3 = `0 1px 3px` 30 % + `0 4px 8px 3px` 15 %),
  `ripple/internal/ripple.ts` (grow 450 ms from the pointer, first size 0.2 of the surface, shortest show 225 ms,
  150 ms wait on touch so a scroll shows none), `_md-comp-switch.scss` (track 52 x 32, handle 16 / 24 / pressed 28),
  `_md-comp-top-app-bar-small.scss` (64 px; on scroll: surface-container, level 2), `_md-comp-navigation-drawer.scss`
  (360 px, corner-large-end, surface-container-low, level 1, indicator 56 px full), `_md-comp-dialog.scss` (corner 28,
  surface-container-high, level 3), `dialog/internal/animations.ts` (open: slide 50 px + parts fade, 500 ms; close
  150 ms; shade 32 %), `_md-comp-snackbar.scss` (48 / 68 px, inverse surface, level 3, corner 4),
  `_md-comp-list.scss` (56 / 72 / 88 px, 16 px side space, icon 24); material-color-utilities
  `typescript/dynamiccolor/color_spec_2021.ts` (dark: surface tone 6, containers 4 / 10 / 12 / 17 / 22; light: 98,
  100 / 96 / 94 / 92 / 90); material-components-android `docs/theming/Motion.md` (shared axis, fade through 300 ms;
  scrim #52000000) and `docs/components/LoadingIndicator.md` (Expressive loading indicator: for waits under five
  seconds, 38 px shape that morphs, optional 48 px container). All under github.com/material-components or
  github.com/material-foundation.
- **Android**: developer.android.com/design/ui/mobile/guides/patterns/predictive-back ("Motion specs": leaving screen
  100 % -> 90 %, entering 110 % -> 100 %, fade through at 35 %, interpolator (0.1, 0.1, 0, 1), 8 dp margin).
- **WhatsApp**: the 2024 redesign post, meta.com/design-at-meta/blog/whatsapp-user-interface-update: "increased the
  usage of neutral colors, enabling us to be more selective about where and how the green is used"; dark mode "higher
  contrast and deeper tones", "one shade darker"; icons "a rounded, outlined style"; "refreshed our illustrations and
  added animation". It gives no numbers.
- **Gmail**: workspaceupdates.googleblog.com/2021/09/material-you-for-android.html says Gmail took Material You
  (navigation bars, floating action buttons, Google Sans). No Google page describes the turning arrow beside a
  sender's name; that detail is the owner's own observation. Gmail is built with Material's components, so Material's
  numbers are used for it.
- **Google Maps, Photos, YouTube, Fitbit / Health pairing**: no official writing with numbers was found in this
  session. Nothing is claimed about them. Rows marked "own" are my judgement.
- No picture of another app is in the repo.

## The touches, by effect

| Id | Touch | What Material / Gmail / WhatsApp do (source above) | Ours today (measured) | Check |
|---|---|---|---|---|
| P01 | Every expander opens and closes with a short height + fade move; its arrow turns; what is below slides; a second tap wins; instant with "remove animations" | Gmail: the owner's observation (arrow turns). Material: state changes are animated, medium 250-300 ms, standard easing | 18 driven (10 folds, 7 info texts, 1 panel): the fold arrows turn in 150 ms; every body appears and vanishes in 1 frame, what is below jumps up to 960 px; an open (i) looks like a closed one | `polish1_expand_browser.mjs` |
| P02 | Every tap answers under the finger: the pressed layer starts at the touch point and spreads; a switch's handle grows while held; chosen curves, not the browser's "ease" | Ripple from the pointer, 12 % layer, switch handle 28 px pressed | filled / tonal button, chip, Settings row, menu row: the whole ground fades at once (150 ms, "ease"); a held switch shows nothing | `polish1_press_browser.mjs` |
| P03 | Depth: by tone in the dark look, by a soft two-layer shadow in the light one; a dialog and the menu are above the cards | Dark: surface 6, containers 10..22, dialog 17; shadows level 1 / 3. WhatsApp: deeper dark, higher contrast | navy: card L* 7.0 on ground 4.1 (2.9 apart); bar, menu, dialog have the card's colour; light: a card is darker than the ground, no shadow; the menu has one black blur (2 0 12 @50 %) | `polish1_surface_browser.mjs` |
| P04 | A page comes in and Back brings the earlier one in (fade through / short slide), transform + opacity, 100..300 ms | Android fade through 110 % -> 100 %; Material shared axis 300 ms | one frame swaps the screen | `polish1_nav_browser.mjs` |
| P05 | The menu slides in while its shade fades in, and back; open end rounded 16 px | Modal drawer: corner-large-end, shade 32 % | appears / vanishes in 1 frame; square; shade 50 % | `polish1_nav_browser.mjs` |
| P06 | The state card is the hero: a ground tinted by the real state, headline the largest words (>= 20 px) | Material container roles (own judgement that the state card is the one hero). WhatsApp: colour used selectively | one more card; headline 18 px | `polish1_surface_browser.mjs` |
| P07 | The bar is flat at the top and lifts when the page is scrolled under it | Top app bar: surface -> surface-container + level 2 on scroll | never changes | `polish1_surface_browser.mjs` |
| P08 | A dialog comes in (fade + small rise) with its shade; 28 px corners; Cancel is never held back | Dialog: slide + fade in, close 150 ms, shade 32 %, corner 28 | 1 frame; corner 24; shade 60 % | `polish1_overlay_browser.mjs`, `polish1_form_browser.mjs` |
| P09 | A pressed row lights from edge to edge of its card, content 16 px in | List item spans its container, 16 px side space, 56 px | Settings rows and fold cards' headings stop 16 px short on each side | `polish1_form_browser.mjs` |
| P10 | One type scale: at most 6 sizes, each 2 px or more from the next; a card's title larger than its rows | Type scale 11 / 12 / 14 / 16 / 22 / 24 (from memory of the spec) | 13, 15, 16, 18, 20, 24 px; 9 of 11 card titles have their rows' size | `polish1_form_browser.mjs` |
| P11 | One set of corners: 4, 8, 12, 16, 28 px or a full pill | Shape scale | 6 px (log, map), 24 px (dialog) off the scale | `polish1_form_browser.mjs` |
| P12 | The notice comes up and fades away; 48 px | Snackbar 48 px, level 3 | 1 frame in, 1 frame out; 45 px | `polish1_overlay_browser.mjs` |
| P13 | The connecting moment: the receiver's icon with a calm movement (loop >= 1.5 s, transform / opacity), still with "remove animations", never an amount; when the link comes up the state card's icon arrives with one short move | Expressive loading indicator replaces the turning ring for short unknown waits (own picture: no pairing screen spec found) | a turning ring, 1 s a turn, no icon; the connected screen is swapped in 1 frame | `polish1_connecting_browser.mjs` |
| P14 | Signature: a position pulse, one soft ring per NEW position while sending, at most two a second, never from a clock | own | none | `polish1_signature_browser.mjs` |
| K1 | With "remove animations" nothing slides, turns or grows | prefers-reduced-motion | FAIL today: the switch's handle and a fold's arrow still move (150 ms) | `polish1_signature_browser.mjs` |
| K2 | Connected, ten updates a second, no touch: nothing animates but the pulse | the app's own rule (values up to 20 a second for hours) | ok (keep) | `polish1_signature_browser.mjs` |
| K3 | A tap during a movement is taken at once (a row of an entering page; the page under a closing menu) | nothing may delay a tap | ok (keep) | `polish1_nav_browser.mjs` |
| K4 | Back during a movement ends on the right screen, whole and still | | ok (keep) | `polish1_nav_browser.mjs` |

## Limits, each with its reason

- 100..300 ms for any movement: the owner's "nothing over about 300 ms"; Material's medium set ends at 300 ms. The one
  exception is the link-up moment (P13), 400 ms, once per connection. Material's own dialog opening (500 ms) and ripple
  growth (450 ms, which delays nothing) are not copied as limits.
- 3 frames between two states: fewer is a jump on a 60 Hz screen (48 ms).
- Card 4 L* above the ground in navy: Material's smallest step is 4 (surface 6 to container-low 10); ours is 2.9.
- Shadow layers at most 30 % black and 16 px of blur: Material's key shadow is 30 %, its level 3 ambient blur 8 px.
- Pulse at most two a second: a 10 Hz receiver must not flicker; K2 counts it.

## Looked at and left out

- Bottom sheets in place of dialogs on phones: a larger change (Back, the keyboard, long lists) than a touch; the
  dialogs keep their place and get an entrance (P08).
- Tinted round grounds behind every row icon: more colour everywhere; WhatsApp's post argues the other way (colour
  used selectively). The one tinted ground is the state card's (P06).
- Skeleton screens / shimmer: the page's data comes in under 100 ms from the same process; a shimmer is a continuous
  animation for nothing.
- A number that counts or rolls when it changes: values change up to 20 times a second.
- Spring overshoot, shape-morphing buttons (Material 3 Expressive): CSS has no cheap spring on the WebView floor
  (Chromium 100); `cubic-bezier(0.05, 0.7, 0.1, 1)` is the decelerate curve used instead.
- backdrop-filter blur, parallax, a splash animation: cost on weak tablets, or they delay the first reading.
- Predictive-back preview (the page shrinking under the finger): the gesture's progress is not sent to the page;
  Back gets the page change of P04.
- Hiding the picture when the app is in the background: a WebView draws no frame then; not tested.
