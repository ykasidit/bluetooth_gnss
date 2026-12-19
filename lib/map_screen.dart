// The map: the receiver's position as a standard location puck (dot, accuracy circle, heading
// cone only when moving), the usual controls (zoom, follow, north up, layers), a scale bar and
// the OpenStreetMap attribution; a long press moves the position sent to other apps for a test.
// The full map is a page of its own, so it does no work while it is closed.
import 'dart:async';
import 'dart:math' as math;
import 'dart:ui' as ui;

import 'package:bluetooth_gnss/main.dart';
// ignore: deprecated_member_use -- pref and flutter_map still take package:flutter/material types; material_ui ones do not mix
import 'package:flutter/material.dart';
import 'package:flutter_map/flutter_map.dart';
import 'package:latlong2/latlong.dart';
import 'package:url_launcher/url_launcher.dart';

import 'app_theme.dart';
import 'banners.dart';
import 'connection_reach.dart';
import 'channels.dart';
import 'connect.dart';
import 'const.dart';
import 'gnss_view.dart';
import 'instrument.dart';
import 'mock_options.dart' show MockOptionsBanner;
import 'mock_options_logic.dart' show accuracyCircleNote, mapOffsetQuestion, oldPositionHint, prefMockSend, systemsNote;
import 'plot_logic.dart';
import 'plot_screen.dart';
import 'session_plot.dart';
import 'ui_logic.dart';
import 'l10n.dart';
import 'compass_map.dart';
import 'fix_badge.dart';
import 'map_layers.dart';
import 'map_base.dart';
import 'map_base_logic.dart' show prefMapLastView, lastViewText, lastViewOf;
import 'text_fit.dart';

final ValueNotifier<LatLng?> mapInternalDevPos = ValueNotifier(null);
final ValueNotifier<LatLng?> mapExternalDevPos = ValueNotifier(null);
final ValueNotifier<LatLng?> mapExternalDevPosOri = ValueNotifier(null);

/// Layers the person switched on in the map's layer sheet (kept for the run).
final ValueNotifier<bool> showSystemPositions = ValueNotifier(true);
final ValueNotifier<bool> showAccuracy = ValueNotifier(true);

/// OpenStreetMap's required credit, linked to its copyright page.
Widget osmAttribution() => SimpleAttributionLayer.singleLink(
      text: '\u00A9 OpenStreetMap contributors',
      onTap: () => launchUrl(Uri.parse('https://www.openstreetmap.org/copyright'), mode: LaunchMode.externalApplication),
    );

TileLayer osmTiles() => TileLayer(
      urlTemplate: 'https://tile.openstreetmap.org/{z}/{x}/{y}.png',
      userAgentPackageName: 'com.clearevo.bluetooth_gnss',
      // stock provider: a failed tile keeps the loaded tiles of other zooms on screen (L20-D1); its
      // address (z/x/y, a position) is masked where errors are logged (maskUrls, L19-D1)
    );

/// The receiver's puck: accuracy circle (metres), heading cone when moving, the dot.
List<Widget> puckLayers(BuildContext context, {bool withAccuracy = true}) {
  final cs = Theme.of(context).colorScheme;
  for (final k in const ["mock_location_set_accuracy", "mock_location_gnss_bearing", "speed_m_s"]) {
    paramMapSubscribe(k);
  }
  // the notifiers listened to, held here: connect() clears paramMap while these builders live
  final accN = paramMap["mock_location_set_accuracy"]!, brgN = paramMap["mock_location_gnss_bearing"]!, spdN = paramMap["speed_m_s"]!;
  return [
    ListenableBuilder(
      listenable: Listenable.merge([mapExternalDevPos, accN, showAccuracy, sendStateNotifier]),
      builder: (context, _) {
        final p = mapExternalDevPos.value;
        final acc = accN.value;
        if (p == null || !positionIsLive() || !withAccuracy || !showAccuracy.value || acc is! num || !acc.isFinite || acc <= 0) {
          return const SizedBox.shrink();
        }
        return CircleLayer(circles: [
          CircleMarker(
            point: p,
            radius: acc.toDouble().clamp(0.5, 5000),
            useRadiusInMeter: true,
            color: cs.primary.withValues(alpha: 0.15),
            borderColor: cs.primary.withValues(alpha: 0.6),
            borderStrokeWidth: 1,
          ),
        ]);
      },
    ),
    ListenableBuilder(
      listenable: Listenable.merge([mapExternalDevPos, brgN, spdN, sendStateNotifier]),
      builder: (context, _) {
        final p = mapExternalDevPos.value;
        if (p == null) {
          return const SizedBox.shrink();
        }
        // an old position: grey dot, no course cone (the main screen dims it the same way)
        final live = positionIsLive();
        final hd = live ? headingOf(brgN.value, spdN.value) : null;
        return MarkerLayer(markers: [
          Marker(
            point: p,
            width: 48,
            height: 48,
            rotate: false,
            child: Semantics(
              label: !live ? tr("Last known receiver position") : (hd == null ? tr("Receiver position") : tr("Receiver position, course {hd} degrees", {"hd": hd.round()})),
              child: CustomPaint(painter: PuckPainter(live ? cs.primary : Colors.grey.shade600, Colors.white, hd)),
            ),
          ),
        ]);
      },
    ),
  ];
}

/// The marker is old: the fix stopped, went void or is not taken by Android. "Waiting" (no event
/// yet this session) is not old: the marker is cleared at each session start. Waiting with an
/// age is a receiver that went silent after epochs without a fix (R28-A1): old.
bool positionIsLive() {
  final (s, age) = sendStateNotifier.value;
  return !const {SendState.stale, SendState.shownStale, SendState.noFix, SendState.notSent, SendState.noRmc}.contains(s) && !(s == SendState.waiting && age > 0);
}

/// Where a system's name sits beside its square, so names of points metres apart do not cover
/// each other: one side per system.
const _labelSide = {
  "GP": Alignment.centerRight, "GL": Alignment.centerLeft, "GA": Alignment.bottomCenter,
  "GB": Alignment.topCenter, "GQ": Alignment.topRight, "GI": Alignment.bottomLeft,
};

/// The name box beside a 10 px square at the centre of a 140x56 marker, on side [a], at least
/// 8 px clear of the square's centre lines it does not sit on.
Widget _systemLabel(Alignment a, String name) {
  final box = Container(
    color: Colors.black54,
    padding: const EdgeInsets.symmetric(horizontal: 3),
    child: Text(name, style: const TextStyle(fontSize: 10, color: Colors.white)),
  );
  const half = 70.0, clear = 8.0, vHalf = 28.0, vClear = 12.0;
  return Positioned(
    left: a.x > 0 ? half + clear : 0,
    right: a.x < 0 ? half + clear : 0,
    top: a.y > 0 ? vHalf + vClear : 0,
    bottom: a.y < 0 ? vHalf + vClear : 0,
    child: Align(
      alignment: Alignment(a.x == 0 ? 0 : -a.x, a.y == 0 ? 0 : -a.y),
      child: box,
    ),
  );
}

/// A blue dot with a white ring and, when [headingDeg] is set, a cone pointing that way
/// (degrees clockwise from north; the map's own rotation is applied by flutter_map).
class PuckPainter extends CustomPainter {
  final Color fill;
  final Color ring;
  final double? headingDeg;
  PuckPainter(this.fill, this.ring, this.headingDeg);

  @override
  void paint(Canvas canvas, Size size) {
    final c = size.center(Offset.zero);
    if (headingDeg != null) {
      canvas.save();
      canvas.translate(c.dx, c.dy);
      canvas.rotate(headingDeg! * 3.141592653589793 / 180);
      final cone = ui.Path()
        ..moveTo(0, -size.height / 2)
        ..lineTo(9, -4)
        ..lineTo(-9, -4)
        ..close();
      canvas.drawPath(cone, Paint()..color = fill);
      canvas.restore();
    }
    canvas.drawCircle(c, 9, Paint()..color = ring);
    canvas.drawCircle(c, 6.5, Paint()..color = fill);
  }

  @override
  bool shouldRepaint(PuckPainter o) => o.fill != fill || o.ring != ring || o.headingDeg != headingDeg;
}

/// Small squares at the positions the receiver sends per system (when it sends them).
Widget systemPositionsLayer(BuildContext context) {
  final sc = systemColors(context);
  return ListenableBuilder(
    listenable: Listenable.merge([posBySys, showSystemPositions]),
    builder: (context, _) {
      if (!showSystemPositions.value) {
        return const SizedBox.shrink();
      }
      final per = {for (final e in posBySys.value.entries) if (e.key != "GN") e.key: e.value};
      if (per.isEmpty) {
        return const SizedBox.shrink();
      }
      return MarkerLayer(markers: [
        for (final e in per.entries)
          Marker(
            point: e.value,
            width: 140,
            height: 56,
            rotate: true,
            child: Semantics(
              label: tr("{system} position", {"system": systemNames[e.key] ?? e.key}),
              child: Stack(children: [
                Center(
                  child: Container(width: 10, height: 10, decoration: BoxDecoration(color: sc.of(e.key), border: Border.all(color: Colors.white, width: 1.5))),
                ),
                _systemLabel(_labelSide[e.key] ?? Alignment.bottomRight, systemNames[e.key] ?? e.key),
              ]),
            ),
          ),
      ]);
    },
  );
}

/// Colour of the session track: drawn over light OSM tiles in both looks, with a white casing.
const trackColor = Color(0xFFC2185B);

/// The session's track (bounded, plot_logic.dart trackMax), a line per stretch without gaps.
Widget trackLayer() => ListenableBuilder(
      listenable: Listenable.merge([trackVersion, showTrack]),
      builder: (context, _) {
        if (!showTrack.value || sessionTrack.pts.length < 2) {
          return const SizedBox.shrink();
        }
        return PolylineLayer(polylines: [
          for (final seg in trackSegments(sessionTrack.pts))
            if (seg.length >= 2)
              Polyline(
                points: [for (final p in seg) LatLng(p.lat, p.lon)],
                color: trackColor,
                strokeWidth: 3,
                borderColor: Colors.white,
                borderStrokeWidth: 1.5,
              ),
        ]);
      },
    );

/// Points the person stored from the precision plot, numbered as in its list.
Widget storedPointsLayer() => ListenableBuilder(
      listenable: Listenable.merge([storedPoints, showStoredPoints]),
      builder: (context, _) {
        final l = storedPoints.value;
        if (!showStoredPoints.value || l.isEmpty) {
          return const SizedBox.shrink();
        }
        return MarkerLayer(markers: [
          for (final (i, p) in l.indexed)
            Marker(
              point: LatLng(p.lat, p.lon),
              width: 28,
              height: 28,
              rotate: true,
              child: Semantics(
                label: tr("Stored point {i}", {"i": i + 1}),
                child: Container(
                  alignment: Alignment.center,
                  decoration: BoxDecoration(color: Colors.black87, shape: BoxShape.circle, border: Border.all(color: Colors.white, width: 1.5)),
                  child: Text("${i + 1}", style: const TextStyle(fontSize: 11, color: Colors.white, fontWeight: FontWeight.bold)),
                ),
              ),
            ),
        ]);
      },
    );

/// The map card on the main screen: shows where the receiver is; tap opens the full map.
class MapPreviewSection extends StatelessWidget {
  const MapPreviewSection({super.key});
  @override
  Widget build(BuildContext context) {
    return SectionCard(
      title: tr("Map"),
      padding: EdgeInsets.zero,
      trailing: TextButton.icon(
        icon: const Icon(Icons.open_in_full, size: 18),
        label: Text(tr("Open map")),
        onPressed: () => openMap(context),
      ),
      child: SizedBox(
        height: 200,
        child: ValueListenableBuilder<LatLng?>(
          valueListenable: mapExternalDevPos,
          builder: (context, p, _) {
            if (p == null) {
              // not "No position yet": after a reconnect the session has a track (R33-A4)
              return Center(child: Text(tr("Waiting for the receiver's position"), style: instrumentText(context).label));
            }
            return Stack(children: [
              FlutterMap(
                key: const ValueKey("preview"),
                options: MapOptions(
                  initialCenter: p,
                  initialZoom: 16,
                  interactionOptions: const InteractionOptions(flags: InteractiveFlag.none),
                  onTap: (_, __) => openMap(context),
                ),
                children: [
                  baseTiles(),
                  trackLayer(),
                  ...puckLayers(context),
                  _FollowPreview(p),
                  baseAttribution(),
                ],
              ),
            ]);
          },
        ),
      ),
    );
  }
}

/// Keeps the preview centred on the receiver.
class _FollowPreview extends StatelessWidget {
  final LatLng p;
  const _FollowPreview(this.p);
  @override
  Widget build(BuildContext context) {
    final cam = MapCamera.maybeOf(context);
    final ctl = MapController.maybeOf(context);
    if (cam != null && ctl != null && cam.center != p) {
      WidgetsBinding.instance.addPostFrameCallback((_) {
        try {
          ctl.move(p, cam.zoom);
        } catch (_) {
          // the preview left the tree in between
        }
      });
    }
    return const SizedBox.shrink();
  }
}

Future<void> openMap(BuildContext context) =>
    Navigator.of(context).push(MaterialPageRoute<void>(builder: (_) => const MapPage(), settings: const RouteSettings(name: "MapPage")));

class MapPage extends StatelessWidget {
  const MapPage({super.key});
  @override
  Widget build(BuildContext context) {
    return Scaffold(appBar: AppBar(title: Text(tr("Map")), actions: const [FixBadge()]), body: const MapScreen());
  }
}

class MapScreen extends StatefulWidget {
  const MapScreen({super.key});

  @override
  MapScreenState createState() => MapScreenState();
}

class MapScreenState extends State<MapScreen> {
  final mapController = MapController();
  bool _placed = false;
  bool follow = true;
  double rotation = 0;

  @override
  void initState() {
    super.initState();
    mapExternalDevPos.addListener(_onPos);
    mapLayerFit.addListener(_onFit);
    storedPointsLoad(prefService);
    mapBaseLoad(prefService);
    if (mapLayerFit.value != null) {
      follow = false; // opened to show a layer (Recorded files, a shared file)
    }
  }

  @override
  void dispose() {
    try {
      // where the map was left: the next open without a receiver position starts there
      final c = mapController.camera;
      unawaited(Future.value(prefService.set(prefMapLastView, lastViewText(c.center.latitude, c.center.longitude, c.zoom))));
    } catch (_) {
      // never laid out
    }
    mapExternalDevPos.removeListener(_onPos);
    mapLayerFit.removeListener(_onFit);
    mapController.dispose();
    super.dispose();
  }

  // a layer was added: show its whole extent once, and stop following the receiver
  void _onFit() {
    final b = mapLayerFit.value;
    if (b == null || !mounted) {
      return;
    }
    if (follow) {
      setState(() => follow = false);
    }
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (!mounted || mapLayerFit.value != b) {
        return;
      }
      try {
        mapController.fitCamera(CameraFit.bounds(bounds: b, padding: const EdgeInsets.all(48), maxZoom: 18));
        mapLayerFit.value = null;
      } catch (_) {
        // not laid out yet: onMapReady fits it
      }
    });
  }

  void _onPos() {
    final p = mapExternalDevPos.value;
    if (p == null || !follow || !mounted) {
      return;
    }
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (!mounted) {
        return;
      }
      try {
        mapController.move(p, _placed ? mapController.camera.zoom : 18);
        if (!_placed) {
          _placed = true;
          if (demoSession.value.isEmpty) {
            // not from a DEMO replay: a recorded file is not where the person is
            final ref = "${p.latitude.toStringAsFixed(7)},${p.longitude.toStringAsFixed(7)}";
            prefService.set("ref_lat_lon", ref);
            // refresh the Settings field only: setLiveArgs() would replace the
            // offsets the session started with (Tasker config overrides)
            setLiveArgsTs.value = DateTime.timestamp();
          }
        }
      } catch (_) {
        // not laid out yet: the next position moves it
      }
    });
  }

  Future<void> _longPress(LatLng latlng) async {
    if (!isBtConnected.value) {
      return; // the marker is the last session's: an offset from it would shift the next one
    }
    try {
      final ori = mapExternalDevPosOri.value;
      if (ori == null) {
        return;
      }
      final latM = (latlng.latitude - ori.latitude) * latlonDegtoMetersMultiplier;
      // true metres east at the receiver's latitude, as the service applies it (offset_lon_deg)
      final lonM = (latlng.longitude - ori.longitude) * latlonDegtoMetersMultiplier * math.cos(ori.latitude * math.pi / 180);
      // what the offset moves in this session: other apps' position, only ours, or nothing (R11-A2)
      final question = mapOffsetQuestion(prefService.get(prefMockSend), offsetText(latM, lonM), demo: demoForBanners());
      if (question == null) {
        return;
      }
      final ok = await showDialog<bool>(
        context: context,
        builder: (context) => AlertDialog(
          title: Text(tr("Move the position for testing?")),
          scrollable: true, // a small landscape screen with large text: the whole text stays reachable
          content: Text(question),
          actions: [
            TextButton(onPressed: () => Navigator.pop(context, false), child: Text(tr("Cancel"))),
            FilledButton(onPressed: () => Navigator.pop(context, true), child: Text(tr("Move it"))),
          ],
        ),
      );
      if (ok != true || !isBtConnected.value) {
        return;
      }
      await prefService.set("mock_lat_offset_meters", latM.toString());
      await prefService.set("mock_lon_offset_meters", lonM.toString());
      await setLiveArgs();
      dlog("map: test offset set"); // no position in the trace
    } catch (e, st) {
      dlog("set new lat/lon offset exception: $e $st");
    }
  }

  Future<void> _layers() async {
    await showModalBottomSheet<void>(
      context: context,
      showDragHandle: true,
      builder: (context) => SafeArea(
        child: ListenableBuilder(
          listenable: Listenable.merge([showAccuracy, showSystemPositions, posBySys, showTrack, showStoredPoints, trackVersion, storedPoints, demoSession, sessionMock, setLiveArgsTs]),
          builder: (context, _) {
            final systems = posBySys.value.keys.where((k) => k != "GN").map((k) => systemNames[k] ?? k).toList();
            // scrolls: five rows do not fit under a 360 px tall landscape screen at text 1.5
            return SingleChildScrollView(child: Column(mainAxisSize: MainAxisSize.min, crossAxisAlignment: CrossAxisAlignment.stretch, children: [
              Padding(padding: const EdgeInsets.fromLTRB(16, 0, 16, 8), child: Text(tr("Map layers"), style: Theme.of(context).textTheme.titleMedium)),
              SwitchListTile(
                title: Text(tr("Accuracy circle")),
                subtitle: Text(accuracyCircleNote(sessionOrPref(prefMockSend), demo: demoForBanners())),
                value: showAccuracy.value,
                onChanged: (v) => showAccuracy.value = v,
              ),
              SwitchListTile(
                title: PhraseText(trPhrases("Positions by system")),
                subtitle: Text(systems.isEmpty
                    ? tr("This receiver sends one combined position. Some receivers also send GPS-only, GLONASS-only, ... positions; they appear here when it does.")
                    : systemsNote(systems.join(", "), sessionOrPref(prefMockSend), demo: demoForBanners())),
                value: showSystemPositions.value,
                onChanged: (v) => showSystemPositions.value = v,
              ),
              SwitchListTile(
                title: Text(tr("Track")),
                subtitle: Text(tr("This session's path: up to {trackMax} points, at most one a second; {pts} now. Kept in memory only.", {"trackMax": trackMax, "pts": sessionTrack.pts.length})),
                value: showTrack.value,
                onChanged: (v) => showTrack.value = v,
              ),
              Padding(
                padding: const EdgeInsets.symmetric(horizontal: 16),
                child: Wrap(spacing: 8, runSpacing: 4, children: [
                  OutlinedButton.icon(
                    icon: const Icon(Icons.delete_sweep_outlined),
                    label: Text(tr("Clear track")),
                    onPressed: sessionTrack.pts.isEmpty ? null : sessionTrackClear,
                  ),
                  OutlinedButton.icon(
                    icon: const Icon(Icons.scatter_plot_outlined),
                    label: Text(tr("Position scatter")),
                    onPressed: () {
                      Navigator.pop(context);
                      unawaited(openPlot(this.context));
                    },
                  ),
                ]),
              ),
              SwitchListTile(
                title: Text(tr("Stored points")),
                subtitle: Text(storedPoints.value.isEmpty
                    ? tr("None yet. Store the averaged position from the Position scatter page.")
                    : tr("{storedPoints} stored, numbered as in their list.", {"storedPoints": storedPoints.value.length})),
                value: showStoredPoints.value,
                onChanged: (v) => showStoredPoints.value = v,
              ),
              mapCompassTile(),
              const Divider(),
              const BaseMapSection(),
              const Divider(),
              const LayerFilesSection(),
              const SizedBox(height: 8),
            ]));
          },
        ),
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    final cs = Theme.of(context).colorScheme;
    Widget fab(String tip, IconData icon, VoidCallback onTap, {bool on = false}) => Padding(
          padding: const EdgeInsets.only(bottom: 8),
          child: FloatingActionButton.small(
            heroTag: tip,
            tooltip: tip,
            backgroundColor: on ? cs.primaryContainer : cs.surfaceContainerHighest,
            foregroundColor: on ? cs.onPrimaryContainer : cs.onSurface,
            elevation: 2, // a light shadow, as map apps' own buttons
            highlightElevation: 4,
            onPressed: onTap,
            child: Icon(icon),
          ),
        );
    final lastView = lastViewOf(prefService.get<Object>(prefMapLastView));
    return Stack(
      children: [
        FlutterMap(
          mapController: mapController,
          options: MapOptions(
            initialCenter: mapExternalDevPos.value ?? (lastView == null ? const LatLng(0, 0) : LatLng(lastView.$1, lastView.$2)),
            initialZoom: mapExternalDevPos.value != null ? 18 : (lastView?.$3 ?? 2),
            onLongPress: (_, latlng) => _longPress(latlng),
            onMapReady: () {
              _onPos();
              _onFit();
            },
            onPositionChanged: (camera, hasGesture) {
              if (hasGesture && follow) {
                setState(() => follow = false);
              }
              if (camera.rotation != rotation) {
                setState(() => rotation = camera.rotation);
              }
            },
          ),
          children: [
            baseTiles(),
            fileLayers(),
            trackLayer(),
            storedPointsLayer(),
            systemPositionsLayer(context),
            ...puckLayers(context),
            const Scalebar(alignment: Alignment.bottomLeft, padding: EdgeInsets.fromLTRB(12, 0, 0, 40)),
            baseAttribution(),
          ],
        ),
        // banner and hint in one column at the top: never over each other, the scale bar or the credit
        Positioned(
          top: 0,
          left: 0,
          right: 64,
          child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
            const OffsetBanner(),
            const MockOptionsBanner(),
            const DemoBanner(),
            // rotate() does not report through onPositionChanged: the turner tells the North up button
            CompassMapTurner(controller: mapController, onTurned: (r) => setState(() => rotation = r)),
            Padding(
              padding: const EdgeInsets.fromLTRB(8, 8, 0, 0),
              child: ListenableBuilder(
                listenable: Listenable.merge([isBtConnected, sendStateNotifier, mapExternalDevPos, demoSession, sessionMock]),
                builder: (context, _) => Container(
                  padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 4),
                  decoration: BoxDecoration(color: cs.surface.withValues(alpha: 0.85), borderRadius: BorderRadius.circular(4)),
                  child: Text(
                    !isBtConnected.value
                        ? tr("Not connected")
                        : (mapExternalDevPos.value == null
                            ? tr("Waiting for the receiver's position")
                            : (!positionIsLive()
                                ? oldPositionHint(sessionOrPref(prefMockSend), demo: demoForBanners(), notTaken: sendStateNotifier.value.$1 == SendState.notSent)
                                : (demoForBanners() == "local"
                                    ? tr("DEMO replay shown here only: a test offset does not move it")
                                    : tr("Long press the map to move the position for a test")))),
                    // whole, on as many lines as it needs: two lines cut its meaning at large text (R19-A2)
                    style: Theme.of(context).textTheme.bodySmall,
                  ),
                ),
              ),
            ),
          ]),
        ),
        Positioned(top: 12, right: 12, child: fab(tr("Map layers"), Icons.layers_outlined, _layers)),
        // left side, as map apps put their compass: never under the zoom column on a short screen
        if (rotation % 360 != 0)
          Positioned(
            bottom: 72,
            left: 12,
            child: fab(tr("North up"), Icons.navigation, () {
              mapCompassOff();
              mapController.rotate(0);
              setState(() => rotation = 0);
            }),
          ),
        Positioned(
          bottom: 72,
          right: 12,
          child: Column(children: [
            fab(tr("Zoom in"), Icons.add, () => mapController.move(mapController.camera.center, mapController.camera.zoom + 1)),
            fab(tr("Zoom out"), Icons.remove, () => mapController.move(mapController.camera.center, mapController.camera.zoom - 1)),
            fab(follow ? tr("Following the receiver") : tr("Follow the receiver"), follow ? Icons.my_location : Icons.location_searching, () {
              setState(() => follow = true);
              _onPos();
            }, on: follow),
          ]),
        ),
      ],
    );
  }
}
