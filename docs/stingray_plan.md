# StingRay: plan (for the owner's review, 2026-12-25; reviewed by Fable against the code)

**2026-12-29 (owner): build it now, named BatRay ("BatRay Android app"), for a phone where Chrome fails almost daily.** S0-S2 are in `batray_app/`: its own Gradle
project (not a module of `android/`), id `com.clearevo.batray` (final only at a first Play upload), its own share room and link
(the page's old link is not taken over yet). Later: rules that act by themselves, as Home Assistant / ESPHome do, on this phone alone.

StingRay = the battery reader as an Android app. It reads the owner's two JK BMS packs over Bluetooth LE day and night
and publishes to BatRay's existing share link, so viewers keep the page and link they have. Owner (2026-12-25): "so I can
run 24/7 and monitor my 2 banks that are having issues right now"; "it should be able to share to the same battery link".

## How it is built

1. **Same repo, its own app module** (`android/stingray`, applicationId `com.clearevo.stingray`; the id is final after
   the first Play upload). It compiles a named list of shared files (log, crash question, raw format, socket, share crypto)
   from the GNSS app. A Gradle flavor would mean moving GNSS files, permissions and tests; a module leaves the GNSS app
   untouched, and the owner still gets one repo and shared code.
2. **Its own service**, foreground type `connectedDevice` (permission FOREGROUND_SERVICE_CONNECTED_DEVICE, and
   BLUETOOTH_CONNECT granted). No mock location. "Battery optimisation off" is a setup step: it is Android's documented
   exemption for starting again from the background. Started at boot.
3. **One supervised loop per pack**, a port of BatRay's rules from real logs of these packs (0x97, wait for 0x03, 0x96, ask
   again until cell frames come, no poll while they stream, 12 s silent = drop, back-off). Android side: one GATT
   operation at a time, `TRANSPORT_LE`, `autoConnect` false, `close()` at every end, callbacks only post to a queue, a
   generation per link, packs connected one after the other, a Bluetooth off / on receiver. Scan only in the picker
   (Android 11 and older ask for location to scan), then connect by the saved address.
4. **Raw bytes kept** as in the GNSS app, each pack its own channel.
5. **Port from BatRay's code (0.9.111), not from the notes**, which stop earlier.

## Sharing on the same link: rules

- **One reader at a time.** The relay closes the older reader's socket (code 4000) when a new one joins, and BatRay today
  reconnects whatever the code: two readers would throw each other out for ever. So: StingRay stops and says "another
  reader took the link" at 4000; BatRay gets the same rule.
- **Hand-over:** the room, publish token and key are only in the old reader's tab. BatRay gets a "Move to the StingRay
  app" button that hands them over AND stops its own share, resume and Bluetooth link (a JK BMS takes one phone).
  Going back to BatRay is the same step in reverse. The token is a secret: never in a log.
- **History numbers:** viewers drop a row whose number they already have. Until StingRay keeps history (S3) it sends live
  readings without rows: meters work, viewers' stored history has a gap. S3 takes over the numbering.
- Pack names stay the BMS's own names (history is stored by name). NaN / Infinity go out as null. `hello` and `packs`
  every 10 s, data at least every 3 s per pack. No relay change.

## Phases (each: work, Opus + Fable review with failing tests, fix, then the next)

| | The owner gets | Proven by |
|---|---|---|
| **S0 Module** | StingRay installs beside Bluetooth GNSS: empty screen, log, crash question, Exit | GNSS APK's manifest, tests and goldens the same before and after |
| **S1 Read both packs** | Service, picker, notification and a plain screen with both packs, raw files, starts at boot | A fake BMS in tests (refuses, hangs, goes silent, half frames), replays of the real logs, a simulated month, then a night on the real packs |
| **S2 Same link + alerts** | Watch from anywhere on the link in use now; alerts on the phone for no data, BMS alarm, low charge, cell spread, phone unplugged | A real viewer beside it; BatRay started on purpose: StingRay yields. **The urgent need is met here** |
| **S3 History** | Days stored on the phone; viewers' history fills again | A viewer with BatRay's older days loses nothing |
| **S4 Full screen** | BatRay's charts and pictures inside the app | One screen to keep, fed by the service; needs S3 |
| **S5 Play** | Privacy policy, store page, long run, release | As for Bluetooth GNSS |

Not in this plan: MantaRay, SleeperRay, other BMS makes, changing BMS settings, battery passport.

## Not proven yet

Two Bluetooth LE links at once on the owner's phone; a restart by Android after it ends the service (documented only
with battery optimisation off); BatRay's page inside a WebView (database and locks).

## Questions for the owner

1. What do the two banks do wrong? The first alerts watch for that.
2. Which phone will run it (model, Android version), always on charge and on Wi-Fi?
3. A gap in viewers' stored history between S2 and S3: acceptable? (Suggested: yes, live data matters first.)
4. GPL v2 like this app? (Suggested: yes.)
5. BatRay needs the small update above (Move button, yield at 4000). OK, although BatRay is parked?
