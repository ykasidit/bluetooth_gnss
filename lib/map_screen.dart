import 'package:bluetooth_gnss/main.dart';
// ignore: deprecated_member_use -- pref and flutter_map still take package:flutter/material types; material_ui ones do not mix
import 'package:flutter/material.dart';
import 'package:flutter_map/flutter_map.dart';
import 'package:latlong2/latlong.dart';

import 'channels.dart';
import 'connect.dart';
import 'banners.dart';
import 'const.dart';
import 'ui_logic.dart';

final ValueNotifier<LatLng?> mapInternalDevPos = ValueNotifier(null);
final ValueNotifier<LatLng?> mapExternalDevPos = ValueNotifier(null);
final ValueNotifier<LatLng?> mapExternalDevPosOri = ValueNotifier(null);

class MapScreen extends StatefulWidget {
  const MapScreen({super.key});

  @override
  MapScreenState createState() => MapScreenState();
}

class MapScreenState extends State<MapScreen> {
  final mapController = MapController();
  LatLng? lastMovedPos;
  bool follow = true;
  LatLng? tappedPosition;

  @override
  void dispose() {
    dlog("mapscreen dispose");
    super.dispose();
  }

  @override
  void initState() {
    super.initState();
  }

  @override
  Widget build(BuildContext context) {
    MapOptions mapOptions = MapOptions(
      keepAlive: true,
      initialCenter: LatLng(0, 0),
      initialZoom: 1,
      onLongPress: (tapPosition, latlng) async {
        if (!isBtConnected.value) {
          return; // the marker is the last session's: an offset from it would shift the next one
        }
        tappedPosition = latlng;
        try {
          LatLng? lastOriPos = mapExternalDevPosOri.value;
          if (lastOriPos != null) {
            double lat_offset_m =
                (tappedPosition!.latitude - lastOriPos.latitude) *
                    latlonDegtoMetersMultiplier;
            double lon_offset_m =
                (tappedPosition!.longitude - lastOriPos.longitude) *
                    latlonDegtoMetersMultiplier;
            if (!mounted) {
              return;
            }
            final ok = await showDialog<bool>(
              context: context,
              builder: (context) => AlertDialog(
                title: const Text("Move the position for testing?"),
                content: Text(
                    "Every app will get a position ${offsetText(lat_offset_m, lon_offset_m)} of the receiver, until you remove the offset. "
                    "Use this only to check that your map app follows."),
                actions: [
                  TextButton(onPressed: () => Navigator.pop(context, false), child: const Text("Cancel")),
                  FilledButton(onPressed: () => Navigator.pop(context, true), child: const Text("Move it")),
                ],
              ),
            );
            if (ok != true || !isBtConnected.value) {
              return;
            }
            await prefService.set("mock_lat_offset_meters", lat_offset_m.toString());
            await prefService.set("mock_lon_offset_meters", lon_offset_m.toString());
            await setLiveArgs();
            dlog("map: test offset set"); // no position in the trace
          }
        } catch (e, tr) {
          dlog("set new lat/lon offset exception: $e $tr");
        }
      },
      onPositionChanged: (position, hasGesture) {
        if (hasGesture && follow) {
          setState(() => follow = false); // the button shows it
        }
      },
    );

    return Stack(
      children: [
        FlutterMap(
          mapController: mapController,
          options: mapOptions,
          children: [
            TileLayer(
              urlTemplate: 'https://tile.openstreetmap.org/{z}/{x}/{y}.png',
              userAgentPackageName: 'com.clearevo.bluetooth_gnss',
            ),
            ValueListenableBuilder<LatLng?>(
              valueListenable: mapExternalDevPos,
              builder: (context, externalPos, _) {
                if (follow && externalPos != null) {
                  WidgetsBinding.instance.addPostFrameCallback((_) async {
                    double zoom =
                        lastMovedPos == null ? 18 : mapController.camera.zoom;
                    mapController.move(externalPos, zoom);
                    if (lastMovedPos == null) {
                      lastMovedPos = externalPos;
                      String ref_lat_lon =
                          "${externalPos.latitude.toStringAsFixed(7)},${externalPos.longitude.toStringAsFixed(7)}";
                      await prefService.set("ref_lat_lon", ref_lat_lon);
                      // refresh the Settings field only: setLiveArgs() would replace the
                      // offsets the session started with (Tasker config overrides)
                      setLiveArgsTs.value = DateTime.timestamp();
                    }
                  });
                }
                /*dlog(
                    "building new MarkerLayer for externalPos: $externalPos");*/
                return MarkerLayer(
                  markers: [
                    if (externalPos != null)
                      Marker(
                        point: externalPos,
                        width: 40,
                        height: 40,
                        child:
                            const Icon(Icons.location_on, color: Colors.blue),
                      ),
                  ],
                );
              },
            ),
            ValueListenableBuilder<LatLng?>(
              valueListenable: mapExternalDevPosOri,
              builder: (context, externalPos, _) {
                /*dlog(
                    "building new MarkerLayer for mapExternalDevPosOri: $mapExternalDevPosOri");*/
                return MarkerLayer(
                  markers: [
                    if (externalPos != null)
                      Marker(
                        point: externalPos,
                        width: 40,
                        height: 40,
                        child: const Icon(Icons.bluetooth_connected_rounded,
                            color: Colors.blue),
                      ),
                  ],
                );
              },
            ),
          ],
        ),

        const Positioned(top: 0, left: 0, right: 72, child: OffsetBanner()),
        // Top-right: controls
        Positioned(
          top: 16,
          right: 16,
          child: Column(
            children: [
              FloatingActionButton(
                mini: true,
                heroTag: 'followBtn',
                tooltip: 'Toggle Follow',
                onPressed: () {
                  setState(() {
                    follow = !follow;
                  });
                },
                child: Icon(follow ? Icons.gps_fixed : Icons.gps_not_fixed),
              ),
              const SizedBox(height: 10),
              FloatingActionButton(
                mini: true,
                heroTag: 'northBtn',
                tooltip: 'Reset Rotation',
                onPressed: () {
                  mapController.rotate(0);
                },
                child: const Icon(Icons.explore),
              ),
            ],
          ),
        ),

        // 🧾 Bottom-right: OSM Attribution
        Positioned(
          bottom: 4,
          right: 8,
          child: Container(
            padding: const EdgeInsets.symmetric(horizontal: 6, vertical: 4),
            color: Colors.white70,
            child: const Text(
              '© OpenStreetMap contributors',
              style: TextStyle(fontSize: 11, color: Colors.black87),
            ),
          ),
        ),

        // ℹ️ Bottom-left: Long tap info + tapped position
        Positioned(
          bottom: 4,
          left: 8,
          child: Container(
            padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 6),
            color: Colors.white70,
            child: DefaultTextStyle.merge(style: const TextStyle(color: Colors.black87), child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                ValueListenableBuilder<bool>(
                  valueListenable: isBtConnected,
                  builder: (context, connected, _) {
                    if (connected) {
                      return const Text(
                        'Connected - long tap to move the position for a test',
                        style: TextStyle(fontSize: 13),
                      );
                    } else {
                      lastMovedPos = null;
                      return const Text(
                        'Not connected',
                        style: TextStyle(fontSize: 13),
                      );
                    }
                  },
                ),
              ],
            )),
          ),
        ),
      ],
    );
  }
}
