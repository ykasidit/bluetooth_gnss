// The stream chooser's map (WP19): a caster's streams placed by their sourcetable position, the
// position the distances are from, tap a stream to see it and choose it. Memory only: no stream,
// position or mountpoint is logged or stored here.
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_map/flutter_map.dart';
import 'package:latlong2/latlong.dart';

import 'l10n.dart';
import 'map_base.dart';
import 'ntrip_logic.dart';

class StreamMap extends StatefulWidget {
  final List<StreamRow> rows; // the search's result
  final (double, double)? ref;
  final ValueChanged<String> onChoose;
  final bool miles; // distances in miles (a feet unit is chosen)
  const StreamMap({super.key, required this.rows, required this.ref, required this.onChoose, this.miles = false});

  @override
  State<StreamMap> createState() => StreamMapState();
}

class StreamMapState extends State<StreamMap> {
  StreamRow? picked;

  @override
  Widget build(BuildContext context) {
    final cs = Theme.of(context).colorScheme;
    final placed = placedStreams(widget.rows);
    final b = streamBounds(placed, widget.ref);
    final ref = widget.ref;
    final MapOptions options;
    if (b == null) {
      options = const MapOptions(initialCenter: LatLng(0, 0), initialZoom: 1);
    } else if (b.$1 == b.$3 && b.$2 == b.$4) {
      options = MapOptions(initialCenter: LatLng(b.$1, b.$2), initialZoom: 9);
    } else {
      options = MapOptions(
        initialCameraFit: CameraFit.bounds(
          bounds: LatLngBounds(LatLng(b.$1, b.$2), LatLng(b.$3, b.$4)),
          padding: const EdgeInsets.all(48),
          maxZoom: 12,
        ),
      );
    }
    // offered only while the search lists it (R13-A8); kept, so it is back when listed again
    final was = picked;
    final p = was == null ? null : widget.rows.where((r) => r.mount == was.mount).firstOrNull;
    return Column(children: [
      Padding(
        padding: const EdgeInsets.fromLTRB(16, 4, 16, 4),
        child: Text(
          tr("{placed} of {rows} streams have a position", {"placed": placed.length, "rows": widget.rows.length}),
        ),
      ),
      Expanded(
        child: FlutterMap(
          key: const ValueKey("stream_map"),
          options: options,
          children: [
            baseTiles(),
            MarkerLayer(markers: [
              for (final r in placed)
                Marker(
                  point: LatLng(r.lat!, r.lon!),
                  width: 28,
                  height: 28,
                  child: GestureDetector(
                    key: ValueKey("stream_pin_${r.mount}"),
                    onTap: () => setState(() => picked = r),
                    child: Icon(Icons.cell_tower, size: 24, color: r.mount == p?.mount ? cs.error : cs.primary),
                  ),
                ),
              if (ref != null)
                Marker(
                  point: LatLng(ref.$1, ref.$2),
                  width: 24,
                  height: 24,
                  child: Tooltip(message: tr("Your position"), child: Icon(Icons.my_location, color: cs.tertiary)),
                ),
            ]),
            baseAttribution(),
          ],
        ),
      ),
      if (p != null)
        Material(
          elevation: 4,
          child: ListTile(
            key: const ValueKey("stream_map_picked"),
            title: Text(p.mount),
            subtitle: Text(streamDetail(p, miles: widget.miles)),
            trailing: FilledButton(
              key: const ValueKey("stream_map_choose"),
              onPressed: () => widget.onChoose(p.mount),
              child: Text(tr("Choose")),
            ),
          ),
        ),
    ]);
  }
}
