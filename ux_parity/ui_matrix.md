# UX item matrix: simplicity, intuitiveness, niceness (review-ui1, 2026-12-22)

Owner's ask: "there's no icons unlike the last release ... now it feels like a terminal cli", and "review ux ui simplicity
intuitiveness niceness to use item matrix as failing tests against 3 top similar apps and badelflex app and ublox u
center pc and phone apps".

The checks are `panels/test/ui_matrix_browser.mjs` (`node test/ui_matrix_browser.mjs`, about 15 s, exit 1 on any FAIL;
`UI_ONLY=S10,I01` for some rows, `UI_KEEP=1` for the rows that pass today and must keep passing). Result on this
branch: 44 rows, 9 pass (keep), 35 fail. Each check reads what a person sees or does (geometry, computed style,
names, visible text, taps); the ids in its `ANCHORS` table only find the region to measure.

## How to read the columns

- **GC** GPS Connector, **SW** SW Maps, **LF** Lefebure NTRIP Client, **BE** Bad Elf Flex (Android and iOS store
  pictures), **UA** u-center Android (user guide UBX-15017010, figures 2-7), **UP** u-center PC (user guide
  UBX-13005250 R18, section 5, pages 16-26). A cell says only what those pictures or guide pages show. **n.s.** = not
  seen in the pictures I had (it is not a claim that the app lacks it).
- **M3** = Google's Material Design 3 guidance, written from memory and not re-read in this session; no picture of a
  Google app or of WhatsApp was among the references, so nothing is claimed about a specific Google app or WhatsApp.
- **Ours** = measured by the check on this branch (EN and JA, 360x640, 412x900, 1280x800). **Target** = what the check
  asks for. A limit with a number has its reason under "Limits".
- Not judged from pictures and left out: speed, reliability, anything behind a tap the store pictures do not show.

## Simplicity

| Row | Item | GC | SW | LF | BE | UA | UP | M3 | Ours | Target |
|---|---|---|---|---|---|---|---|---|---|---|
| S01 | First run: one main action stands out | n.s. | n.s. | one light button (Disconnect) on a black screen | n.s. | n.s. | n.s. | one filled button per screen for the main action | FAIL: 0 filled buttons; Connect, Allow, Open app settings and "Choose the area..." are equal outlines | exactly 1 filled button in the first screen |
| S02 | First run is short | n.s. | n.s. | n.s. | n.s. | n.s. | n.s. | n.s. | FAIL: 106 words (EN), 313 characters (JA) | EN <= 70 words, JA <= 180 characters; the rest behind "Why?" |
| S03 | First run: the big button does the next step | n.s. | n.s. | n.s. | n.s. | n.s. | n.s. | n.s. | FAIL: "Connect" under "Allow Nearby devices to continue." is switched off; the step is the smaller "Allow" below | the main button asks for the permission (1 tap) |
| S04 | A paired receiver connects in 2 taps | n.s. | n.s. | one Connect / Disconnect button on the main screen | n.s. | n.s. | n.s. | n.s. | ok: 2 taps (Connect, the receiver) | keep <= 2 |
| S05 | Title bar is one line | one line + a small second line (source) | one line + a small second line (project) | one line | one line | one line | n.s. (window title) | one line in a small top bar | FAIL at 412 px EN and 360 px JA: "Bluetooth / GNSS" on two lines; at 360 px EN the badge and Disconnect wrap to a second row instead | one line |
| S06 | Content starts right under one bar | bar about 60 px of an 800 px picture | same | same | same | n.s. | n.s. | small top app bar 64 dp | FAIL: the status card starts at 104 px (412) / 160 px (360 EN): title row, then a "Connected" row, then the card | first card within 72 px |
| S07 | Help under a row: a line or two | n.s. | n.s. | one line under each settings row | at most 3 lines (L-BAND note); one line under rows | n.s. | n.s. | list item: at most 3 lines in all | FAIL: up to 12 lines (GSV request, 360 px), 8 (permissions), 6 (open an app), 5 (compass bearing, walk-away test) | <= 3 lines; the full, true text one tap away |
| S08 | Rows that only say "-" | every tile has a value | n.s. ("N/A" in the two status cells without a fix) | n.s. | every row of Details has a value | n.s. | n.s. | n.s. | FAIL: 18 "-" rows / tiles for a receiver with position, speed, satellites (heights, DOPs, accuracies, 6 corrections rows) | <= 3 on the main screen (unknown rows folded or left out) |
| S09 | Main screen length | 1 screen per tab | 1 screen (map) | 1 screen | 1 screen, 5 rows, each opens a page | 1 screen per view | windows | n.s. | FAIL: 4.4 screens at 412x900 | <= 3 screens with folds closed |
| S10 | A pushed page has one title bar | back arrow + title in the one bar | n.s. | one bar ("Receiver Settings") | back arrow + centred title, one bar | n.s. | n.s. | one top bar: back, title, actions | FAIL: app bar + "Connected" row + page bar; the page title ends at 138 px (194 at 360 EN); two h1 | one title, ending within 64 px |
| S11 | The menu shows whole | n.s. | n.s. | 6 rows | n.s. (menu button seen, not the menu) | n.s. | menus of 6-25 rows | n.s. | FAIL: 19 rows, scrolls by 47 px at 412x900 (147 px on the tablet) | no scrolling at 412x900 and 1280x800 |
| S12 | Settings hub length | n.s. | n.s. | 6 rows, under 1 screen | n.s. | n.s. | n.s. | n.s. | FAIL: 2.4 screens at 412x900 (receiver options and their help are on the hub) | <= 2 screens |

## Intuitiveness

| Row | Item | GC | SW | LF | BE | UA | UP | M3 | Ours | Target |
|---|---|---|---|---|---|---|---|---|---|---|
| I01 | Back is a drawn arrow | arrow | n.s. | n.s. | arrow (Android), "< Back" (iOS) | n.s. | n.s. | arrow icon | FAIL: the typed character "<" in a box (name "Back" / "戻る" is there) | svg icon >= 18 px, name kept |
| I02 | Menu button is a drawn icon | n.s. (gear icon for settings) | overflow icon | gear icon | three-line icon | n.s. | n.s. | icon | FAIL: the typed character U+2630 | svg icon, name kept |
| I03 | Menu rows start with an icon | n.s. | n.s. | yes, every row of the settings hub | n.s. | n.s. | icons beside some menu rows (tables 4-10) | drawer rows may carry a leading icon | FAIL: 19 of 19 rows are words only | every row |
| I04 | List rows start with an icon (receiver picker, Settings) | n.s. (radio list of USB vendors) | n.s. | yes (hub); none on the receiver sub page | chevron rows; device card has a picture of the receiver | n.s. | n.s. | leading icon optional | FAIL: picker 4 of 4, Settings 12 of 12 rows words only | every full-width row |
| I05 | Glance tiles carry an icon | yes: satellite, target, mountain, compass above the numbers | icons in the status strip | no (words: "RTK:8") | no (coloured headings and pills) | dials | n.s. | n.s. | FAIL: 6 of 6 tiles are label + number | an icon in each tile |
| I06 | Buttons carry an icon with their word | Save, Pause, Baudrate: icon above word; tabs: icon + word | icon-only buttons on the map; text button "Export" | words only (Disconnect) | n.s. | n.s. | toolbar icons, each with a tooltip | icon + label allowed, not required | FAIL: 7 of 7 buttons in the first screen are words in a box | icon + word on the first screen's buttons |
| I07 | On/off is drawn as a switch | n.s. | tick boxes for layer lists | square tick boxes at the right | switches | n.s. | tick marks in menus | switch for on/off, tick box for picking from a list | FAIL: a 28x28 px tick box ("Send positions to Android") | wider than tall, 1.5:1 or more |
| I08 | Rows that open a page end in a chevron | n.s. | n.s. | none | drawn chevrons | n.s. | n.s. | n.s. | FAIL: typed ">" (10 rows) and "+" / "-" on folds | drawn |
| I09 | Setup steps: state by shape + word | n.s. | n.s. | n.s. | green ticks down the NTRIP status chain, an icon per step | n.s. | n.s. | n.s. | FAIL: 5 of 5 steps are a word in a box ("done", "to do", "not yet") | a drawn mark (tick, ring) beside the word |
| I10 | Status: colour + shape + words | D-GPS tile: icon + word + accuracy | "INVALID" word in the strip | "RTK:8" words | pill: colour + shape + words (RTK (FIXED) 0.8cm; CONNECTED IN USE) | n.s. | status bar with small coloured icons | n.s. | FAIL: a 4 px coloured edge + words, no icon | an icon in the status card |
| I11 | Fix badge: word, name, contrast | word in a tile | word | word | pill | n.s. | n.s. | 4.5:1 text | ok: the word "RTK FIX", a name for TalkBack, >= 4.5:1 | keep |
| I12 | A switched-off button looks off | "Baudrate" greyed out | n.s. | n.s. | "Use L-BAND" greyed out | n.s. | greyed menu rows (figures 11-13) | disabled = lower emphasis | FAIL: the switched-off Connect of the first run looks the same as the live one | a visible difference |
| I13 | Satellites: systems told apart | a flag + name per row; green tick = in use | n.s. | n.s. | one colour per system in the sky plot and bars; pale = not used; "8 / 11" counts | colour = state (green used, cyan available, blue not used, red none), legend in the guide | Satellite Level / Position views (not pictured) | n.s. | FAIL: one blue for GPS, GLONASS, Galileo, BeiDou (filled = used, outline = not; counts per system are shown) | 3 or more colours for 4 systems, used / not used kept |
| I15 | Corrections (NTRIP) at a glance | n.s. | n.s. | byte bar + "NTRIP: Connected to caster" log line | one row: Connected, 20.7 Kb, 0:57, pill; page: 5-step chain with ticks | n.s. | NTRIP client state in the status bar | n.s. | FAIL: switched off it is still a 349 px card of 11 rows, 6 of them "-" | <= 120 px while off |
| I16 | Log: lines in the upper half | terminal fills the screen; 3 buttons under it | n.s. | log lines on the main screen | n.s. | console fills the screen | console windows | n.s. | FAIL: lines start at 558 px of 900, at 670 px of 640 (below the first screen): help, search, 7 buttons above | start within the upper half |
| I17 | Log: line size | about 14-15 px of a 450 px wide picture | n.s. | large (about a third of the title size) | n.s. | small | n.s. | smallest type role 11 sp | FAIL: 11 px | >= 12 px |
| I18 | Map controls are drawn icons | n.s. | drawn icons (locate, search, ruler, +, -, rotate, full screen), filled round edit button | n.s. | n.s. | n.s. (gestures only) | toolbar icons | n.s. | FAIL: typed "U+2630", a down arrow, "+", "-", a ring (each has a name) | svg icons |
| I21 | Everything tappable is 48 px | n.s. | n.s. | n.s. | n.s. | n.s. | n.s. | 48 dp | FAIL: every dropdown and text field is 44 px; the map credit is 24-30 px; buttons are 48 | 48 px |
| I22 | Nothing cut off or scrolling sideways | "in..." column head cut; NMEA lines end in "..." | n.s. | n.s. | n.s. | console lines cut at the edge | n.s. | n.s. | ok | keep |
| I23 | A button answers a press | n.s. (still pictures) | n.s. | n.s. | n.s. | n.s. | n.s. | state layer / ripple on press | FAIL: nothing changes while held | any visible change within 150 ms |
| I24 | Every control has a name | n.s. | n.s. | n.s. | n.s. | n.s. | tooltip on every toolbar button | content description on icon buttons | ok | keep |

## Niceness

| Row | Item | GC | SW | LF | BE | UA | UP | M3 | Ours | Target |
|---|---|---|---|---|---|---|---|---|---|---|
| N03 | Text keeps off the screen edge | about 16 px | about 16 px | about 0 px (log text at the edge) | about 12-16 px | n.s. | n.s. | 16 dp margins on a phone | FAIL: the "Connected" row at 12 px | >= 16 px |
| N04 | Smallest text | "dB" unit about 10 px | "POINT (Drawn)" about 10 px | n.s. | satellite numbers about 10 px | small console text | small | 11 sp | FAIL: 9 px "BETA" tags, 10 px bar labels (60 of them) | >= 11 px |
| N05 | Glance numbers are large | speed about 80 px; tile numbers about 24 px | n.s. | about 36 px | headings about 26 px, values 18-22 px | dial numerals | n.s. | headline small 24 sp | FAIL: 20 px | >= 24 px |
| N06 | Text contrast 4.5:1, both looks | n.s. | n.s. | n.s. | n.s. | n.s. | n.s. | 4.5:1 | ok (navy and light) | keep |
| N07 | Numbers do not jitter | n.s. | n.s. | n.s. | n.s. | n.s. | n.s. | n.s. | ok (tabular figures) | keep |
| N08 | Fix, accuracy, satellites in the first screen at 360x640 | yes | fix word and accuracy in the strip | yes | yes | n.s. | n.s. | n.s. | ok | keep |
| N09 | Japanese: no English buttons or headings | n.s. (a German picture: translated) | n.s. | n.s. | n.s. | n.s. | n.s. | n.s. | ok | keep |
| N10 | Tablet: label and value stay together | n.s. | n.s. | n.s. | n.s. | n.s. | n.s. | body no wider than about 840 dp, or two panes | FAIL: 789 px between "Latitude" and its value at 1280x800 (95 such rows) | <= 480 px apart |
| N14 | No typed character stands in for an icon | none seen | none seen | none seen | none seen | none seen | none seen | n.s. | FAIL (the same finds as I01, I02, I08, I18) | none |
| K00 | The drive raises no page error | | | | | | | | ok | keep |

Rows judged but without a check (no evidence in the pictures, or an owner decision):

- Two "Disconnect" buttons are in the first connected screen (title bar and status card). The references show one
  (LF). It is the owner's earlier decision (global rules, section 10), so it is a question for him, not a FAIL.
- The word "Connected" is said three times in the first screen (state row, "Connected to Garmin GLO 2", the green
  card). One would do.
- Empty states (Recorded files): no reference picture shows one; no check.
- Sky plot labels overlap where satellites are close (BE's do too).

## Limits and their reasons

| Limit | Value | Reason |
|---|---|---|
| Title ends / first card starts | 64 / 72 px | M3 small top app bar is 64 dp; 8 px of air under it. GC, SW, BE show a bar of that order |
| Help under a row | 3 lines | M3's tallest list item is three lines; BE's longest note is 3 lines. Longer true text stays, behind one tap |
| First-run words | 70 EN / 180 JA characters | reviewer's limit, not from a guide: about 20 s of reading; today's 106 words push step 2 below the first screen at 360x640 |
| "-" rows | 3 | reviewer's limit: BE and GC show a value in every row they draw; three allows the glance tiles of a plain receiver |
| Main screen / Settings hub | 3 / 2 screens at 412x900 | reviewer's limit: every reference main view is one screen; ours is one scrolling screen by the owner's rule, so status, sky, map = three |
| Filled main button | 3:1 against what it lies on | WCAG 2.1 1.4.11 (non-text contrast) |
| Text contrast | 4.5:1 | WCAG 2.1 1.4.3; the standing rule |
| Tap target | 48 px | the standing rule (M3: 48 dp) |
| Smallest text / log text | 11 / 12 px | M3's smallest type role is 11 sp; a log is read for minutes, so one step up |
| Glance numbers | 24 px | M3 headline small; GC and LF draw them larger still |
| Edge margin | 16 px | M3 compact layout margin |
| Icon | 18 px (14 in a chip) | smallest size at which M3 draws an icon inside a button |
| Switch | 1.5:1 wide to tall | M3's switch is 52x32 dp; BE's is about 2:1 |
| System colours | 3 for 4 systems | BE uses one per system; three lets two share when a look runs out of 4.5:1 colours |
| Label to value on a tablet | 480 px | reviewer's limit: beyond about half an 840 dp pane the eye loses the row |
| Corrections card while off | 120 px | a heading, one line, one button |
| Taps to connect | 2 | what the screen does today |

## The 25 wordiest texts on screen, and a shorter wording that stays true

Lengths are English characters at 360 px. "Behind a tap" = the cut sentences stay, under "More" / "Why?" on that row.
The Japanese is my wording, machine-assisted and not read by a native speaker.

| # | Where | Now (start) | Chars | Shorter EN | Shorter JA |
|---|---|---|---|---|---|
| 1 | Settings, GSV request | "Once per connection, when positions arrive without a satellite list..." | 485 | Asks the receiver once per connection to send its satellite list. Never sends a save or reset command. (rest behind a tap) | 接続ごとに 1 回、衛星の一覧を送るよう受信機に要求します。保存やリセットのコマンドは送りません。 |
| 2 | First run, permissions | "Nearby devices: to talk to a Bluetooth receiver. Location: Android requires it..." | 319 | Nearby devices: to reach the receiver. Location: Android requires it to give positions to apps. Notifications: optional. (the sentence on when the phone's own position is read: behind "Why?") | 付近のデバイス: 受信機との通信用。位置情報: 他のアプリに位置を渡すために Android が求めます。通知: 任意。 |
| 3 | Settings, MediaTek row | "Its one command sets the whole sentence list..." | 283 | Sets the whole sentence list: may turn on GLL, VTG, ZDA. (rest behind a tap) | センテンス一覧をまとめて設定します。GLL、VTG、ZDA もオンになることがあります。 |
| 4 | Outputs, NMEA over TCP | "The receiver's own NMEA sentences, as they arrive, for apps that read NMEA over TCP..." | 256 | The receiver's NMEA sentences as they arrive. No test offset, no UBX or RTCM. | 受信機の NMEA センテンスをそのまま送ります。テスト用オフセットなし、UBX・RTCM は送りません。 |
| 5 | Experimental, intro | "These features have not been tested by the developer on real devices..." | 242 | Not tested by the developer on real devices. They may not work. Reports welcome: Menu > Report an issue. | 開発者が実機でテストしていない機能です。動かないことがあります。報告はメニュー > 問題を報告 から。 |
| 6 | Share live, how long | "How long it is kept: the relay keeps the newest message..." | 234 | Kept: the newest message, with no time limit, until you tap Stop. If the phone drops first, the last position stays. | 保存: 最新のメッセージを期限なしで保持します (停止をタップするまで)。先に接続が切れると最後の位置が残ります。 |
| 7 | Sent to Android, compass | "Below 5.4 km/h the receiver's course is not sent. With this on..." | 211 | Under 5.4 km/h, send the phone's compass bearing. Right only with the phone fixed facing forward. | 5.4 km/h 未満ではスマートフォンのコンパスの方位を送ります。前向きに固定しているときだけ正確です。 |
| 8 | Settings, open an app | "None. Opens the app you choose once, when a connection you started comes up..." | 207 | None. Opens once when your connection comes up. (the Android limit behind a tap) | なし。自分で始めた接続がつながったとき 1 回開きます。 |
| 9 | Experimental, RaceBox | "Not yet tested by the developer with a real RaceBox Mini or Micro..." | 201 | Not tested on a real RaceBox. Needs Bluetooth LE receivers on too. | 実機の RaceBox では未テスト。Bluetooth LE 受信機もオンにしてください。 |
| 10 | Log, intro | "The app's steps, as they happen: connecting, the receiver's data, settings, errors..." | 195 | The app's steps. Stays on this phone unless you tap Report. | アプリの動作の記録です。「報告」をタップしない限りこの端末の外に出ません。 |
| 11 | Main, walk-away test | "Open your map app. Leave this phone or tablet where it is and walk away..." | 192 | Leave this phone here and walk off with the receiver: the map app's position must follow you. | この端末を置いたまま受信機を持って歩いてください。地図アプリの位置がついてくれば正常です。 |
| 12 | Outputs, NTRIP server | "Experimental, not yet tested by the developer with a real base receiver or caster..." | 187 | Experimental, not tested with a real base or caster. Set the receiver up as a base first. | 試験的機能。実際のベース局やキャスターでは未テスト。先に受信機をベース局に設定してください。 |
| 13 | Alarms, accuracy note | "Accuracy is the one sent to other apps (GST, else u-blox PUBX, else DOP x...)" | 182 | Accuracy = the one sent to apps. Correction age = the receiver's own, else time since the last data. | 精度 = アプリに送る値。補正の経過時間 = 受信機の値、なければ最後のデータからの時間。 |
| 14 | Settings, SiRF row | "Asks for GSV only. A SiRF receiver keeps it after power-off..." | 181 | GSV only. The receiver keeps it after power-off. (source behind a tap) | GSV のみ。受信機は電源を切っても設定を保持します。 |
| 15 | Experimental, UBX only | "Not yet tested by the developer with a real receiver set to send only u-blox binary..." | 181 | Not tested on a real receiver: position from NAV-PVT while no NMEA RMC arrives. | 実機では未テスト: NMEA の RMC が届かない間、NAV-PVT から位置を作ります。 |
| 16 | Sent to Android, altitude | "Ellipsoidal (WGS84). Android's convention. Sent when the receiver reports its geoid separation..." | 179 | Ellipsoidal (WGS84), Android's convention. Without a geoid separation: mean sea level. | 楕円体高 (WGS84、Android の規約)。ジオイド高がなければ平均海面の高さ。 |
| 17 | Experimental, u-blox base | "Survey-in, a fixed base position, RTCM output, raw data..." | 177 | Base set-up, RTCM and raw output, read-back. Not tested on a real u-blox receiver. | ベース局の設定、RTCM・生データ出力、設定の読み出し。実機の u-blox では未テスト。 |
| 18 | Experimental, NTRIP server | "Sends the receiver's RTCM corrections to an NTRIP caster, or serves them..." | 175 | Sends the receiver's RTCM to a caster or to NTRIP clients. Not tested with a real base or caster. | 受信機の RTCM をキャスターや NTRIP クライアントに送ります。実機では未テスト。 |
| 19 | Experimental, Bluetooth LE | "Not yet tested by the developer with a real Bluetooth LE receiver: the scan..." | 174 | Not tested on a real Bluetooth LE receiver (includes Qstarz). | 実機の Bluetooth LE 受信機では未テスト (Qstarz を含む)。 |
| 20 | Recording, quality gate | "A position that misses a check below is left out of the CSV, GPX, GeoJSON and KML files..." | 170 | Positions that miss a check are left out of CSV, GPX, GeoJSON, KML. Raw and NMEA files keep all. | 条件を満たさない位置は CSV・GPX・GeoJSON・KML に入れません。生データと NMEA はすべて残します。 |
| 21 | Outputs, Bluetooth | "A paired device (a PC, a data logger) connects to this phone's Bluetooth serial port..." | 169 | Paired devices read the sentences over Bluetooth serial. Up to 8. Anyone paired can connect. | ペアリング済みのデバイスが Bluetooth シリアルで読み取ります。8 台まで。ペアリング済みなら誰でも接続できます。 |
| 22 | Main, Trip note | "From this session's positions, kept in memory only. Movement within the accuracy..." | 161 | This session only, in memory. Movement inside the accuracy and gaps over 5 s are not counted. | このセッションのみ、メモリ内。精度の範囲内の動きと 5 秒を超える途切れは数えません。 |
| 23 | Share live, what | "What is shared: everything this screen shows - your position, its accuracy..." | 161 | Shared about once a second: position, accuracy, speed, satellites, receiver state. | およそ 1 秒ごとに共有: 位置、精度、速度、衛星、受信機の状態。 |
| 24 | Alarms, intro | "Checked every second while a session runs, also with this app in the background..." | 131 | Checked every second while connected, also in the background. | 接続中は毎秒チェックします (バックグラウンドでも)。 |
| 25 | Picker, DEMO row | "Replays a recorded track, labelled DEMO. Not sent to other apps unless you turn that on in Settings." | 99 | Replays a recorded track. Not sent to other apps. | 記録したトラックを再生します。他のアプリには送りません。 |

Kept whole on purpose (safety or truth, short enough already): the mock-location "Why?" text (already behind a tap),
"Anyone paired with this phone can connect", every "not tested by the developer" (shortened, never removed), the
no-password warning of the network output.

Text 5 note: the cut sentence "Each one moves out of this list once it is confirmed on a real device" is a promise
about the future; leaving it out loses nothing a person needs today.

## Top 10 gaps, in the order a person feels them

1. No icons anywhere: menu (19 rows), Settings (12), picker, tiles, buttons, Back "<", menu, map "+ -" (I01-I06, I08, I18, N14).
2. Nothing looks like the main action, and nothing answers a press; a switched-off button looks live (S01, I23, I12).
3. First run: the big button is dead, and 106 words stand before the one thing to do (S03, S02, S07).
4. Three stacked bars on every page: content starts at 104-194 px (S06, S10, S05).
5. Walls of "-": 18 empty rows, a 349 px Corrections card while corrections are off (S08, I15).
6. Paragraphs under settings rows, up to 12 lines (S07; the 25 texts above).
7. The main screen is 4.4 screens long and the menu scrolls (S09, S11, S12).
8. Satellites of four systems in one blue; 10 px bar labels (I13, N04).
9. Tick boxes where a switch is meant; numbers of the glance tiles at 20 px (I07, N05).
10. Log: the lines start below the first screen at 360x640, at 11 px; tablet rows stretch 789 px (I16, I17, N10).

## Round 2 (review-ui2, 2026-12-22): how the redesign feels, and what it broke

Reviewer's second pass over the redesigned screen (commits cef8061, 79c9d6d): every page looked at as pictures at
360x640 (EN, JA), 412x900 (navy, light), 1280x800 and text size 1.5, the main screen in its states (ready, last end,
connecting, connected with a corrections stream, stale, no fix, alarm, DEMO), dialogs, empty states, keyboard order.
One failing check per row, `panels/test/review_ui2_*_browser.mjs` (each `node test/<name>`, under 20 s, exit 1 on a
FAIL; shared answers in `test/support/review_ui2.mjs`). The 44 rows of round 1 all pass on this branch. Reference
columns as above; **M3** again from memory. "Ours" is what the check measured.

| Row | Item | Reference | Ours | Target | Check |
|---|---|---|---|---|---|
| R2-01 | The open menu keeps the focus | M3 modal navigation drawer: the scrim blocks what is behind, focus returns to the opener. No open menu among the pictures (n.s.) | Tab (and a screen reader's next) leaves the last menu row for the dimmed screen: Menu, then Disconnect; nothing is inert or hidden from a screen reader; after Escape the focus stays behind, not on the menu button | focus stays in the menu; the screen behind is inert; closing returns the focus to the menu button | `review_ui2_menu_focus_browser.mjs` |
| R2-02 | Help says what the screen does | n.s. (no help page among the pictures); the standing rule: public text is true | Help step 3: the big button is "Connect to" / "Choose receiver and connect" and a to-do step has "its own button". Since round 1 the big button reads "Show me how" / "Open app settings" / "Allow" / "Turn on" and the Mock location and blocked Permissions steps have no button | Help and the Setup list agree (EN and JA) | `review_ui2_help_steps_browser.mjs` |
| R2-03 | An opened info text stays open | M3: a disclosure keeps its state (from memory); our own "Why?" stays open over the 2 s check; references n.s. | Settings: the text behind an info button closes when its own switch, or another switch of the card, is flipped (the section is drawn again; only folded groups are kept) | stays open until the person closes it or leaves the page | `review_ui2_info_redraw_browser.mjs` |
| R2-04 | The map credit takes only the room of its words | SW: "(c) OpenStreetMap contributors" as small text in the map's corner, its controls clear of it; GC n.s.; M3's 48 dp is for a control with free room | the credit link is a 48 px high button over the map's lower right (172 px wide for the shortest credit, up to 80 % of the map): 28 px of map above the words do not pan or long-press, a tap there opens a web page, and it covers the lowest 4 px of "follow" at 360x640 | the map is the map up to the credit's words; "follow" is whole | `review_ui2_map_credit_browser.mjs` |
| R2-05 | A dialog's buttons stay in sight | M3 dialog: title and actions fixed, the content scrolls. GC's "USB Vendor" chooser: title, list and its button in one view (a short list) | the app chooser (30 apps here) scrolls as one piece: OK and Cancel are 1200 px below, the title scrolls away | title and buttons in sight at any scroll position | `review_ui2_dialog_buttons_browser.mjs` |
| R2-06 | A menu that does not fit looks cut | M3: a list that goes on shows it (a cut row, a scroll bar). No open menu among the pictures (n.s.) | 360x640: ends exactly under "Share live", Settings starts at the screen's last pixel (5 rows unseen). 1280x800: ends under Help (2 unseen). No row is cut, nothing says it scrolls | every row shows, or the edge cuts a row's words | `review_ui2_menu_cut_browser.mjs` |
| R2-07 | A greyed-out row says why | M3: a disabled item is explained or left out (from memory); references n.s. | not connected: Position, Signal levels, Sky view, Trip, Map, Corrections are greyed out in the menu (6 of 18 rows) with no word why (EN, JA) | left out, or the menu says they work while connected | `review_ui2_menu_disabled_browser.mjs` |
| R2-08 | Tablet columns close up | n.s. (no tablet picture); reviewer's judgement | with a receiver that is not a u-blox, Corrections stands alone beside an empty half; Receiver details / Sent to Android start a new row (the empty u-blox card keeps its grid place) | a card that shows nothing takes no room | `review_ui2_tablet_gap_browser.mjs` |
| R2-09 | A settings page opens with a line or two | round 1's own limit (3 lines: BE's longest note, LF's settings rows are one line); Log and Receiver data were shortened | Output to other apps: 6 lines before the first switch and 5-line notes between them; Alarms: a 5-line note | <= 3 lines standing, the rest one tap away ("not yet tested" stays, short or behind the tap) | `review_ui2_intro_length_browser.mjs` |
| R2-10 | Corrections off leads to its settings | BE: the NTRIP row of the first screen opens its configuration (one tap); LF: the gear on the first screen, then NTRIP Settings (two); round 1's own target "a heading, one line, one button" | the card is "State: Off" with nothing to tap; the way is Menu > Settings > scroll > Use RTK corrections | one tap on the card opens the corrections settings | `review_ui2_corr_off_browser.mjs` |

### Looked at and found fine (no row)

- The big button's next step (permissions, blocked permissions, Bluetooth off, mock, receiver, ready; USB / network /
  DEMO sources skip the Bluetooth step; one tap at a time; the label and the step are read from the same list at the
  tap). Only the Help text lags behind it (R2-02).
- Icon-only buttons all have a name (hidden words and a tooltip); toggles say pressed; switches are native checkboxes
  with role switch; no control under 48 px; nothing runs off the screen at text 1.5 on any page (EN, JA).
- Trip / Position / Satellite table / Receiver details folds stay open over view updates; Settings' reconnect rows
  appear when Reconnect is turned on and the focus stays on the switch.
- States: stale and no fix dim the tiles and keep the badge true; the alarm card stands first with one filled
  Silence; DEMO is named in the headline; the light look reads well; empty states say what to do.
- Texts behind an info button: none is the only place of a warning that was a warning before (the experimental
  page's "not yet tested" stands in its opening line; each feature's own sentence is one tap away).

### Seen, not made a row (small, or the owner's call)

- Text 1.5: the title bar is three lines ("Bluetooth / GNSS / Connected") beside the badge; a glance value breaks
  before its unit ("0.020 / m"); longitude's "E" stands alone on a second line.
- The Trip reset is now an icon alone (a turning arrow) that clears the figures at one tap, no question asked.
- Recorded files, while empty, shows a lone refresh icon above the text.
- Disconnect is left under the status, Record / Recorded files right under theirs; Offline maps' button sits
  mid-row on a tablet.
- Log: Copy / Share selection are greyed out until lines are selected; only their names say "selection".
- Share live "Before you share" and Report an issue keep their whole text (what leaves the phone): left as is.

## Round 3 (review-ui3, 2026-12-22): the round 2 fixes re-read, and the screens round 2 left out

Two jobs. (1) The round 2 fixes as an adversary: the inert screen behind the menu (a page change, a dialog, a turn
to a wide screen and the link dropping while the menu is open), the menu's upper padding, opened info texts over a
redraw on every settings page, the dialogs (app chooser, DEMO warning, a text field, the map layers sheet at 360x640,
640x360, 360x300 and text 1.5, EN and JA), the map credit. (2) What round 2 listed as not checked: JA at text 1.5 on
all 21 pages, the stream chooser (list and map), both QR pages, the u-blox card and base station, the Septentrio
page, the offline map panel, the layers sheet, Recorded files with files (its menu, a selection), the Corrections
card with a live stream, with a reason and with a USB radio, the Connecting screen. Checks:
`panels/test/review_ui3_*_browser.mjs`, one per row, each failing for the reason it states. References as before
(r1 / r2 pictures); **n.s.** where they show nothing.

| Row | Item | Reference | Ours | Target | Check |
|---|---|---|---|---|---|
| R3-01 | The open menu does not move under the finger | M3: a menu does not change while it is open (from memory); references n.s. | the section rows come and go with the link while the menu is open: the link drops, six rows vanish, Settings jumps from 641 px to 353 px (412x900); the focus on a section row is lost to nothing (the screen behind is inert) | the rows shown when the menu opened stay until it closes; the focus stays in the menu | `review_ui3_menu_jump_browser.mjs` |
| R3-02 | A dialog without text has no hole | GC's chooser: title, rows, button, no empty band | round 2's least height of the dialog body (96 px) also holds for an empty body: Recorded files > More shows the file name, 120 px of nothing, then five buttons | the body is as high as what is in it | `review_ui3_dialog_empty_browser.mjs` |
| R3-03 | Corrections while the stream is down | BE: NTRIP status as steps with ticks, the NTRIP row opens its configuration; LF: the state in large letters on its first screen | the card says why and (RTK check) "Check the caster, stream and login in Settings", with nothing to tap (round 2's Set up is on the off card only); six rows say only "-" | one tap to the corrections settings from the card in every state; at most 3 "-" rows (S08) | `review_ui3_corr_down_browser.mjs` |
| R3-04 | Main screen length with a u-blox receiver set up | UA, UP: configuration on its own view, away from status; round 1's S09 (3 screens) | with "u-blox receiver settings" and "base station setup" on and a ZED-F9P: 5.3 screens at 412x900, the u-blox card alone 2.6 (all open: port, rate, six On / Off pairs, save, file, survey-in, fixed position, outputs) | 3 screens with folds closed: the card's groups fold, or set-up gets a page | `review_ui3_ublox_length_browser.mjs` |
| R3-05 | The set-up screens follow the standing rules | the standing rules (48 px; 4 lines standing, `ui_texts_browser.mjs`) | 44 px: the Septentrio page's two choices and three position fields, the u-blox base station's six fields; the Septentrio page opens with 6 lines at 360 px | 48 px; at most 4 lines, the rest one tap away ("not yet tested" stays in the short part) | `review_ui3_exp_pages_browser.mjs` |
| R3-06 | Tick boxes and radio buttons wear the dark look | BE, LF on dark: n.s.; M3 dark theme: an empty box is an outline | an unticked box (Recorded files) and an unchosen radio button (every pick list) are the browser's light ones: pure white inside, the brightest things on the navy screen | dark inside with a light edge in the dark look | `review_ui3_checkbox_look_browser.mjs` |

### Round 2 fixes: read again and found right

- Menu: Tab stays in it; the screen behind is inert and is released on Escape, a scrim tap, a row, a turn to >= 900 px
  (the menu then stands beside the screen); a dialog that opens over the open menu works and the menu is as it was
  after it; the upper padding (8 to 56 px, so that a row's words meet the lower edge) is set when the menu opens, on a
  resize and when rows change, never while scrolling; it reads as a normal top margin at 360x640, 640x360 and on a
  tablet. A page that changes under the open menu (a track file opened from another app) leaves the menu open over
  the new page: as before the fix.
- Info texts stay open over a redraw on Settings, Output to other apps, Sent to Android and the experimental list
  (flip a switch, change a choice). One exception, small: the experimental page's own opening text closes when the
  master switch is flipped.
- Dialogs: title and buttons in sight, the body scrolls, a focused text field is in sight, in all five sizes tried;
  full-screen dialogs (stream chooser, corrections share) unchanged. Only the empty body is new (R3-02).
- Map credit: the map is map above the words; the words still open the page by tap and by keyboard (the target is
  the words' 19 px: the price of the fix, accepted here).
- Help, the Set up button, the tablet gap, the shorter openings: as fixed.

### Looked at in this round and found fine

- JA at text 1.5: no page of the 21 runs off the screen, no control under 48 px outside R3-05, dialogs fit.
- Stream chooser: 28 streams with long names wrap inside their rows; the map view says how many have a position;
  both QR pages keep the code whole with its quiet zone; Share live says "Sharing live - 2 viewers" above Stop.
- Corrections card with a live stream and with a USB radio: values in every row but the receiver's two.
- Recorded files: sizes, kinds, a selection bar with named icons; Connecting: name, advice, Cancel.

### Seen, not made a row

- The stream chooser's title ("Choose a stream:") shares its bar with "Show on a map" and breaks in two lines at
  360 px; in Japanese at text 1.5 it breaks inside a word.
- A recorded file's name breaks after a hyphen of its time stamp ("...01-02-" / "03_track.gpx").
- The file menu is five equal buttons with Cancel first and Delete last; a list of named rows would read faster.
- The corrections profile card shows six equal buttons (New, Copy, Rename, Delete, Import link, Share).

## Round 4 (review-ui4, 2026-12-22): the round 3 fixes re-read, and the last states left out

Attacked: the corrections card's button in every state (off, live, down with a reason, USB radio) and its dropped "-"
rows; the folded u-blox card (closed by default, a send with its confirmation, the result line, typed base station
fields and open folds over a redraw and over ten view updates); the menu while the link drops (rows stay, a tap on a
row of a section that is gone only closes the menu, rows are right at the next opening); empty dialog bodies; 48 px
fields; the Septentrio opening line and reply line; `color-scheme` in both looks (every field, choice, tick box and
dialog on 21 pages: text against its background, no page under 4.5:1); file names. Sizes: 360x640 EN navy, 360x640 JA
light at text 1.5, 1280x800 EN / JA light. New states: a running offline download, the Connecting screen with the
shell's link message ("Connecting..." in the bar), the u-blox and Septentrio confirmation dialogs.

| Row | Item | Reference | Ours | Target | Check |
|---|---|---|---|---|---|
| R4-01 | A download that starts is seen to start | the standing rule of the page reviews: an answer appears where the person looks; references n.s. (no download among the pictures) | Full-screen map > Offline maps at 360x640: "Download the area on the map" is the last thing on the screen; after the tap only its greying shows - Cancel (648 px), the progress bar (713) and "Downloading: 1.0 MB of 4.0 MB" (731) are under the edge (640). Fine at 1280x800 | progress and Cancel on the screen after the tap (scrolled into view, or above the button) | `review_ui4_offline_progress_browser.mjs` |

Everything else attacked in this round held: no other row.

### Seen, not made a row

- After a u-blox or Septentrio send is confirmed, the keyboard focus is on nothing (the button that opened the dialog
  was drawn again while it was open); a screen reader starts from the top. Older than the redesign.
- The corrections card's "Settings" with a USB radio opens Settings at its top; the radio's rows are further down.

## Round 5 (review-ui5, 2026-12-22): the round 4 fix, and one walk as a first-time user

The walk: first run, Allow, Turn on, Choose receiver and connect, the picker, Show me how, the guide, Connect,
Connecting, connected, the menu, the full map, the log, Settings, Disconnect, at 412x900 EN and 360x640 JA. Every
step's big button did what it said, one call each, no page ran off the screen.

| Row | Item | Reference | Ours | Target | Check |
|---|---|---|---|---|---|
| R5-01 | The guide keeps its text off the edge | N03 (16 px; M3 compact margin) | the mock location guide's opening paragraph and the notes under its steps start at the screen's first pixel (0 px), EN and JA; its cards stand 28 px in. No other page fails N03 | 16 px | `review_ui5_guide_edge_browser.mjs` |
| R5-02 | A running download is in sight however its panel is reached | round 4's own rule (R4-01) | fixed where a download begins with the panel open (typing is not pulled away, a second download scrolls again). At 360x640 the panel still shows only the greyed-out button when it is opened from the main screen's "Choose area" while a download runs, or opened after a download began with it closed: Cancel 668 px, bar 733, words 751 of 640 | progress and Cancel on the screen when the panel shows with a download running | `review_ui5_offline_reopen_browser.mjs` |
