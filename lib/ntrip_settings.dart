// Corrections settings (WP1 NTRIP parity, Dec 2026): saved profiles, the source type, TLS, the
// NTRIP version, what GGA goes to the caster, the stream chooser with search, and import /
// export of a profile as an ntrip:// link or QR code. Logic is in ntrip_profiles.dart and
// ntrip_logic.dart; this file is the shell (prefs, dialogs).
import 'dart:async';
import 'dart:math' as math;

// ignore: deprecated_member_use -- pref and flutter_map still take package:flutter/material types; material_ui ones do not mix
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:pref/pref.dart';

import 'coord_format.dart' show isFeetUnit, lenUnitOf;
import 'package:qr/qr.dart';
import 'package:share_plus/share_plus.dart';

import 'channels.dart';
import 'connect.dart' show ntripImport;
import 'corrections_view.dart' show activeProfile;
import 'ntrip_logic.dart';
import 'ntrip_profiles.dart';
import 'stream_map.dart';
import 'utils_ui.dart' show toastTr;
import 'l10n.dart';
import 'text_fit.dart';

/// Bumped when a profile is switched or imported: the Settings fields are rebuilt with it
/// (PrefText reads its pref only once).
final ValueNotifier<int> ntripFieldsGen = ValueNotifier(0);

/// Profiles on first start (see migrateProfiles). Someone who had a stream set keeps NTRIP 1.0,
/// which is what was sent before; a new setup starts on Automatic.
Future<void> ensureProfiles(BasePrefService p) async {
  final m = migrateProfiles(p.get);
  if (m == null) {
    return;
  }
  final had = (p.get('ntrip_mountpoint') ?? '').toString().isNotEmpty;
  var first = m.$1.first;
  if (p.get('ntrip_version') == null) {
    first = first.copyWith(version: had ? '1' : 'auto');
  }
  await _write(p, [first], first);
}

Future<void> _write(BasePrefService p, List<NtripProfile> l, NtripProfile active) async {
  for (final e in prefsOfProfile(active).entries) {
    await p.set(e.key, e.value);
  }
  await p.set(activeKey, active.id);
  await p.set(profilesKey, encodeProfiles(l));
}

/// Beside the active profile's name: which of the saved ones it is (R14-A8: it said "1 of N"
/// for every profile).
String profileCountText(int at, int n) => n < 2 ? '' : (at > 0 ? tr("  ({i} of {n} saved)", {"i": at, "n": n}) : tr("  ({n} saved)", {"n": n}));

List<NtripProfile> _saved(BasePrefService p) => parseProfiles(p.get(profilesKey) as String?);

/// The edits made in Settings (flat prefs) written into the active profile.
Future<List<NtripProfile>> saveActive(BasePrefService p) async {
  final a = activeProfile(p);
  var l = _saved(p);
  if (l.any((x) => x.id == a.id)) {
    l = replaceProfile(l, a);
  } else {
    // an active id the list does not have: added once, and the id follows it (R12-B2: left as it
    // was, every call added one more copy)
    final added = addProfile(l, a);
    if (added != null) {
      l = added.$1;
      await p.set(activeKey, added.$2.id);
    }
  }
  await p.set(profilesKey, encodeProfiles(l));
  return l;
}

Future<void> _activate(BasePrefService p, List<NtripProfile> l, NtripProfile x) async {
  await _write(p, l, x);
  dlog("corrections: profile ${x.id} of ${l.length} active (${x.type})");
  ntripFieldsGen.value++;
}

/// The profile row: which one is active, and New / Copy / Rename / Delete / Import / Share.
class NtripProfileBar extends StatelessWidget {
  const NtripProfileBar({super.key});

  Future<void> _choose(BuildContext context) async {
    final p = PrefService.of(context, listen: false);
    final l = await saveActive(p);
    if (!context.mounted) {
      return;
    }
    final cur = activeProfile(p).id;
    final x = await showDialog<NtripProfile>(
      context: context,
      builder: (context) => SimpleDialog(title: PhraseText(trPhrases("Corrections profile")), children: [
        for (final e in l)
          SimpleDialogOption(
            onPressed: () => Navigator.pop(context, e),
            child: Row(children: [
              Icon(e.id == cur ? Icons.radio_button_checked : Icons.radio_button_unchecked, size: 20),
              const SizedBox(width: 12),
              Expanded(child: Text(profileLabel(e))),
            ]),
          ),
      ]),
    );
    if (x != null && x.id != cur) {
      await _activate(p, l, x);
    }
  }

  Future<String?> _askName(BuildContext context, String title, String initial) {
    final c = TextEditingController(text: initial);
    return showDialog<String>(
      context: context,
      builder: (context) => AlertDialog(
        title: PhraseText(shownPhrases(title)),
        content: TextField(
            controller: c, autofocus: true, maxLength: nameMax, decoration: InputDecoration(labelText: tr("Name"))),
        actions: [
          TextButton(onPressed: () => Navigator.pop(context), child: Text(tr("Cancel"))),
          TextButton(onPressed: () => Navigator.pop(context, c.text), child: const Text('OK')),
        ],
      ),
    );
  }

  Future<void> _add(BuildContext context, {required bool copy}) async {
    final p = PrefService.of(context, listen: false);
    final l = await saveActive(p);
    if (!context.mounted) {
      return;
    }
    final a = activeProfile(p);
    final r = copy
        ? copyProfile(l, a)
        : addProfile(l, NtripProfile(id: 0, name: tr("Caster {l}", {"l": nextId(l)}), host: '', port: '2101'));
    if (r == null) {
      await toastTr("At most {profilesMax} profiles", {"profilesMax": profilesMax});
      return;
    }
    await _activate(p, r.$1, r.$2);
  }

  Future<void> _rename(BuildContext context) async {
    final p = PrefService.of(context, listen: false);
    final l = await saveActive(p);
    if (!context.mounted) {
      return;
    }
    final a = l.firstWhere((x) => x.id == activeProfile(p).id);
    final n = await _askName(context, tr("Rename profile"), a.name);
    if (n == null) {
      return;
    }
    final r = a.copyWith(name: cutName(n));
    await _write(p, replaceProfile(l, r), r);
    ntripFieldsGen.value++;
  }

  Future<void> _delete(BuildContext context) async {
    final p = PrefService.of(context, listen: false);
    final l = await saveActive(p);
    if (!context.mounted) {
      return;
    }
    final a = activeProfile(p);
    if (l.length <= 1) {
      await toastTr("The last profile cannot be deleted");
      return;
    }
    final ok = await showDialog<bool>(
      context: context,
      builder: (context) => AlertDialog(
        title: Text(tr("Delete profile?")),
        scrollable: true, // a small landscape screen with large text: the whole text stays reachable
        content: Text(tr("\"{a}\" and its saved password are removed from this phone.", {"a": profileLabel(a)})),
        actions: [
          TextButton(onPressed: () => Navigator.pop(context, false), child: Text(tr("Cancel"))),
          TextButton(onPressed: () => Navigator.pop(context, true), child: Text(tr("Delete"))),
        ],
      ),
    );
    if (ok != true) {
      return;
    }
    final r = deleteProfile(l, a.id, a.id);
    if (r != null) {
      await _activate(p, r.$1, r.$2);
    }
  }

  @override
  Widget build(BuildContext context) {
    return ValueListenableBuilder<int>(
      valueListenable: ntripFieldsGen,
      builder: (context, gen, child) {
        final p = PrefService.of(context);
        final a = activeProfile(p);
        final saved = _saved(p);
        final n = saved.length;
        final at = saved.indexWhere((x) => x.id == a.id) + 1; // 0: not saved yet
        return Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
          ListTile(
            title: Text(tr("Profile")),
            subtitle: Text('${profileLabel(a)}${profileCountText(at, n)}'),
            trailing: TextButton(onPressed: () => _choose(context), child: Text(tr("Change"))),
            onTap: () => _choose(context),
          ),
          Padding(
            padding: const EdgeInsets.symmetric(horizontal: 12),
            child: Wrap(spacing: 8, runSpacing: 4, children: [
              OutlinedButton(onPressed: () => _add(context, copy: false), child: Text(tr("New"))),
              OutlinedButton(onPressed: () => _add(context, copy: true), child: Text(tr("Copy"))),
              OutlinedButton(onPressed: () => _rename(context), child: Text(tr("Rename"))),
              OutlinedButton(onPressed: () => _delete(context), child: Text(tr("Delete"))),
              OutlinedButton(onPressed: () => pasteImport(context), child: Text(tr("Import link"))),
              OutlinedButton(onPressed: () => showExport(context), child: Text(tr("Share"))),
            ]),
          ),
        ]);
      },
    );
  }
}

/// Type, TLS and version: above the caster fields.
List<Widget> ntripSourceFields(BuildContext context, VoidCallback changed) {
  final tcp = activeProfile(PrefService.of(context)).type == typeTcp;
  return [
    PrefDropdown<String>(
      title: Text(tr("Source type")),
      pref: 'ntrip_type',
      items: [
        DropdownMenuItem(value: typeNtrip, child: choiceText(tr("NTRIP caster"))),
        DropdownMenuItem(value: typeTcp, child: choiceText(tr("TCP stream (no login)"))),
      ],
      onChange: (_) => changed(),
    ),
    PrefSwitch(
      title: Text(tr("Secure connection (TLS)")),
      subtitle: Text(tr("Only if the caster offers TLS on this port")),
      pref: 'ntrip_tls',
    ),
    if (!tcp)
      PrefDropdown<String>(
        title: Text(tr("NTRIP version")),
        pref: 'ntrip_version',
        items: [for (final v in versions) DropdownMenuItem(value: v, child: choiceText(versionLabels[v]!))],
      ),
  ];
}

/// What position goes to the caster, and how often.
List<Widget> ntripGgaFields(BuildContext context, VoidCallback changed) {
  final p = PrefService.of(context);
  final on = p.get('ntrip_gga') as bool? ?? true;
  final fixed = (p.get('ntrip_gga_src') ?? 'receiver') == 'fixed';
  final phone = (p.get('ntrip_gga_src') ?? 'receiver') == 'phone';
  return [
    PrefSwitch(
      title: Text(tr("Send a position to the caster (GGA)")),
      subtitle: Text(tr("Network (VRS) streams need it; a single base usually does not")),
      pref: 'ntrip_gga',
      onChange: (_) => changed(),
    ),
    if (on) ...[
      PrefDropdown<String>(
        title: Text(tr("Position sent")),
        pref: 'ntrip_gga_src',
        items: [for (final s in ggaSources) DropdownMenuItem(value: s, child: choiceText(ggaSourceLabels[s]!))],
        onChange: (_) => changed(),
      ),
      if (phone)
        ListTile(
          key: const ValueKey('ntrip_gga_phone_help'),
          subtitle: Text(phoneGgaHelp()),
        ),
      if (fixed)
        PrefText(
          label: tr("Position to send (lat, lon)"),
          pref: 'ntrip_gga_pos',
          hintText: tr("Example: 13.7563, 100.5018"),
          keyboardType: const TextInputType.numberWithOptions(decimal: true, signed: true),
          validator: (t) => posOf(t ?? '') == null ? tr("Latitude, longitude in degrees") : null,
        ),
      PrefDropdown<String>(
        title: Text(tr("Send every")),
        pref: 'ntrip_gga_every',
        items: [for (final s in ggaIntervals) DropdownMenuItem(value: '$s', child: choiceText('$s s'))],
      ),
    ],
  ];
}

/// What "The phone's own position" sends, and when it cannot (Java phone_fix).
String phoneGgaHelp() => tr(
    "The phone's own GPS or network location, for a caster that needs a position before the receiver has a fix. Positions this app itself sends to Android are never used: while Send positions to Android is on, the phone's location is then the receiver's, so this choice usually has nothing to send. A phone position older than 10 min is not sent.");

/// Save the corrections stream beside the receiver data while recording (WP14).
Widget ntripRecField() => PrefSwitch(
      title: Text(tr("Save corrections data while recording")),
      subtitle: Text(tr("The RTCM bytes from the caster go to a _rtcm.bin file beside the recording, under the same space limit.")),
      pref: 'ntrip_rec',
    );

/// The where for the distance column: this session's receiver position, else the reference.
(double, double)? streamRef(BasePrefService p, (double, double)? receiver) =>
    receiver ?? posOf((p.get('ref_lat_lon') ?? '').toString());

/// The caster's streams with a search box, as a list or on a map; returns the chosen mountpoint.
Future<String?> showStreamChooser(BuildContext context, List<StreamRow> rows, {(double, double)? ref}) {
  // full screen: a landscape phone at large text has no room for a list inside a dialog
  return showDialog<String>(context: context, builder: (context) => StreamChooser(rows: rows, streamRef: ref));
}

class StreamChooser extends StatefulWidget {
  final List<StreamRow> rows;
  final (double, double)? streamRef;
  const StreamChooser({super.key, required this.rows, this.streamRef});

  @override
  State<StreamChooser> createState() => StreamChooserState();
}

class StreamChooserState extends State<StreamChooser> {
  final ctl = TextEditingController(); // the search text survives switching between list and map
  bool onMap = false;

  @override
  void dispose() {
    ctl.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final rows = widget.rows;
    final shown = filterStreams(rows, ctl.text);
    // no PrefService above in a bare test host: km
    final miles = isFeetUnit(lenUnitOf(context.dependOnInheritedWidgetOfExactType<PrefService>()?.service.get('len_unit')));
    // the words go above the field: a label or hint is cut where it does not fit (R14-A15)
    final search = Padding(
      padding: const EdgeInsets.fromLTRB(16, 8, 16, 0),
      child: Column(mainAxisSize: MainAxisSize.min, crossAxisAlignment: CrossAxisAlignment.start, children: [
        Text(tr("Search name, place, format, systems"), key: const ValueKey('stream_search_words'), style: Theme.of(context).textTheme.bodySmall),
        TextField(
          key: const ValueKey('stream_search'),
          controller: ctl,
          decoration: const InputDecoration(prefixIcon: Icon(Icons.search), isDense: true),
          onChanged: (_) => setState(() {}),
        ),
      ]),
    );
    return Dialog.fullscreen(
      child: Scaffold(
        appBar: AppBar(
          leading: IconButton(icon: const Icon(Icons.close), tooltip: tr("Cancel"), onPressed: () => Navigator.pop(context)),
          title: WrapTitle(trPhrases("Choose a stream:")), // whole at 360 px with large text (R14-A15)
          actions: [
            IconButton(
              key: const ValueKey('stream_view_toggle'),
              icon: Icon(onMap ? Icons.list : Icons.map_outlined),
              tooltip: onMap ? tr("Show as a list") : tr("Show on a map"),
              onPressed: () => setState(() => onMap = !onMap),
            ),
          ],
        ),
        body: onMap
            ? Column(children: [
                search,
                Expanded(
                    child: StreamMap(rows: shown, ref: widget.streamRef, miles: miles, onChoose: (m) => Navigator.pop(context, m))),
              ])
            : CustomScrollView(slivers: [
                SliverToBoxAdapter(child: search),
                SliverToBoxAdapter(
                  child: Padding(
                    padding: const EdgeInsets.fromLTRB(16, 8, 16, 4),
                    child: Text(tr("{shown} of {rows} streams", {"shown": shown.length, "rows": rows.length})),
                  ),
                ),
                SliverList.builder(
                  itemCount: shown.length,
                  itemBuilder: (context, i) => ListTile(
                    title: Text(shown[i].mount),
                    subtitle: Text(streamDetail(shown[i], miles: miles)),
                    onTap: () => Navigator.pop(context, shown[i].mount),
                  ),
                ),
              ]),
      ),
    );
  }
}

// ---- import and export

/// Asks before a link becomes a profile: what it holds is shown first (the password only as "set").
Future<bool> confirmImport(BuildContext context, String link) async {
  final x = parseNtripUrl(link);
  if (x == null) {
    await toastTr("Not a corrections link (ntrip://... or tcp://...)");
    return false;
  }
  if (!context.mounted) {
    return false;
  }
  final ok = await showDialog<bool>(
    context: context,
    builder: (context) => AlertDialog(
      title: Text(tr("Add this corrections profile?")),
      content: SingleChildScrollView(
        child: Text([
          if (x.name.isNotEmpty) tr("Name: {name}", {"name": x.name}),
          '${x.type == typeTcp ? tr("TCP stream") : tr("Caster")}: ${x.host}:${x.port}${x.tls ? ' (TLS)' : ''}',
          if (x.type == typeNtrip) tr("Stream: {mount}", {"mount": x.mount.isEmpty ? tr("(choose later)") : x.mount}),
          if (x.user.isNotEmpty) tr("User: {user}", {"user": x.user}),
          if (x.pass.isNotEmpty) tr("Password: included"),
          '',
          tr("It becomes the active profile. Only add links from people you trust."),
        ].join('\n')),
      ),
      actions: [
        TextButton(onPressed: () => Navigator.pop(context, false), child: Text(tr("Cancel"))),
        TextButton(onPressed: () => Navigator.pop(context, true), child: Text(tr("Add"))),
      ],
    ),
  );
  if (ok != true || !context.mounted) {
    return false;
  }
  final p = PrefService.of(context, listen: false);
  final l = await saveActive(p);
  final r = addProfile(l, x);
  if (r == null) {
    await toastTr("At most {profilesMax} profiles", {"profilesMax": profilesMax});
    return false;
  }
  await _activate(p, r.$1, r.$2);
  await toastTr("Profile added");
  return true;
}

Future<void> pasteImport(BuildContext context) async {
  String clip = '';
  try {
    clip = (await Clipboard.getData(Clipboard.kTextPlain))?.text ?? '';
  } catch (_) {}
  if (!context.mounted) {
    return;
  }
  final c = TextEditingController(text: parseNtripUrl(clip) != null ? clip.trim() : '');
  final link = await showDialog<String>(
    context: context,
    builder: (context) => AlertDialog(
      title: Text(tr("Import a corrections link")),
      content: TextField(
        controller: c,
        autofocus: true,
        decoration: const InputDecoration(labelText: 'ntrip://user@host:2101/STREAM'),
      ),
      actions: [
        TextButton(onPressed: () => Navigator.pop(context), child: Text(tr("Cancel"))),
        TextButton(onPressed: () => Navigator.pop(context, c.text), child: Text(tr("Next"))),
      ],
    ),
  );
  if (link != null && context.mounted) {
    await confirmImport(context, link);
  }
}

/// The active profile as a link and QR code; the password only after the person confirms.
Future<void> showExport(BuildContext context) async {
  final p = PrefService.of(context, listen: false);
  final l = await saveActive(p);
  final a = l.firstWhere((x) => x.id == activeProfile(p).id, orElse: () => activeProfile(p));
  if (!context.mounted) {
    return;
  }
  // a link the import would refuse (no host, a bad port) is not offered (R14-A9)
  if (parseNtripUrl(ntripUrlOf(a)) == null) {
    await showDialog<void>(
      context: context,
      builder: (context) => AlertDialog(
        key: const ValueKey('export_nothing'),
        scrollable: true,
        content: Text(tr("Nothing to share yet: enter the caster host and port first.")),
        actions: [TextButton(onPressed: () => Navigator.pop(context), child: Text(tr("Close")))],
      ),
    );
    return;
  }
  await showDialog<void>(
    context: context,
    builder: (context) {
      var withPass = false;
      return StatefulBuilder(builder: (context, set) {
        final link = ntripUrlOf(a, withPassword: withPass);
        final details = <Widget>[
          SelectableText(link, key: const ValueKey('export_link')),
          if (a.pass.isNotEmpty)
            CheckboxListTile(
              contentPadding: EdgeInsets.zero,
              title: Text(tr("Include the password")),
              value: withPass,
              onChanged: (v) async {
                if (v != true) {
                  set(() => withPass = false);
                  return;
                }
                final ok = await showDialog<bool>(
                  context: context,
                  builder: (context) => AlertDialog(
                    title: Text(tr("Include the password?")),
                    scrollable: true, // a small landscape screen with large text: the whole text stays reachable
                    content: Text(tr("Anyone who sees this link or QR code can use your caster account.")),
                    actions: [
                      TextButton(onPressed: () => Navigator.pop(context, false), child: Text(tr("Cancel"))),
                      TextButton(onPressed: () => Navigator.pop(context, true), child: Text(tr("Include"))),
                    ],
                  ),
                );
                if (ok == true && context.mounted) {
                  set(() => withPass = true);
                }
              },
            ),
          Text(tr("Scan it with a phone camera: this app opens and asks before it adds the profile.")),
          const SizedBox(height: 8),
          Wrap(spacing: 8, runSpacing: 4, children: [
            OutlinedButton(
                onPressed: () async {
                  await Clipboard.setData(ClipboardData(text: link));
                  await toastTr("Link copied");
                },
                child: Text(tr("Copy link"))),
            OutlinedButton(onPressed: () async => await Share.share(link), child: Text(tr("Share link"))),
          ]),
        ];
        // Full screen, the code always whole in view: a landscape phone at large text had it cut.
        return Dialog.fullscreen(
          child: Scaffold(
            appBar: AppBar(
              leading:
                  IconButton(icon: const Icon(Icons.close), tooltip: tr("Close"), onPressed: () => Navigator.pop(context)),
              title: WrapTitle([tr("Share \"{a}\"", {"a": profileLabel(a)})]), // R17-A4: was cut with an ellipsis
            ),
            body: LayoutBuilder(builder: (context, c) {
              final wide = c.maxWidth > c.maxHeight;
              final side = (wide ? math.min(c.maxHeight - 24, c.maxWidth / 2) : math.min(c.maxWidth - 24, 320.0))
                  .clamp(120.0, 400.0);
              final qr = SizedBox.square(dimension: side, child: QrView(link));
              if (wide) {
                return Row(crossAxisAlignment: CrossAxisAlignment.start, children: [
                  Padding(padding: const EdgeInsets.all(12), child: qr),
                  Expanded(
                      child: SingleChildScrollView(
                          padding: const EdgeInsets.fromLTRB(0, 12, 12, 12),
                          child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: details))),
                ]);
              }
              return SingleChildScrollView(
                  padding: const EdgeInsets.all(12),
                  child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
                    Center(child: qr),
                    const SizedBox(height: 8),
                    ...details,
                  ]));
            }),
          ),
        );
      });
    },
  );
}

/// Quiet zone in modules around a QR code (ISO/IEC 18004 asks for 4).
const qrQuiet = 4;

/// A QR code drawn from the qr package's modules (BSD-3).
class QrView extends StatelessWidget {
  final String data;
  const QrView(this.data, {super.key});
  @override
  Widget build(BuildContext context) {
    QrImage? img;
    try {
      img = QrImage(QrCode.fromData(data: data, errorCorrectLevel: QrErrorCorrectLevel.M));
    } catch (_) {
      img = null; // longer than a QR code holds
    }
    if (img == null) {
      return Center(child: Text(tr("Too long for a QR code: use Share")));
    }
    return CustomPaint(painter: _QrPainter(img));
  }
}

class _QrPainter extends CustomPainter {
  final QrImage img;
  _QrPainter(this.img);
  @override
  void paint(Canvas canvas, Size size) {
    final n = img.moduleCount;
    final cell = size.shortestSide / (n + 2 * qrQuiet);
    canvas.drawRect(Offset.zero & Size.square(size.shortestSide), Paint()..color = Colors.white);
    final paint = Paint()..color = Colors.black;
    for (var r = 0; r < n; r++) {
      for (var c = 0; c < n; c++) {
        if (img.isDark(r, c)) {
          canvas.drawRect(Rect.fromLTWH((c + qrQuiet) * cell, (r + qrQuiet) * cell, cell + 0.5, cell + 0.5), paint);
        }
      }
    }
  }

  @override
  bool shouldRepaint(_QrPainter old) => old.img != img;
}

/// Shows the import question for a link another app opened us with (a scanned QR code).
class NtripImportListener extends StatefulWidget {
  final Widget child;
  const NtripImportListener({super.key, required this.child});
  @override
  State<NtripImportListener> createState() => _NtripImportListenerState();
}

class _NtripImportListenerState extends State<NtripImportListener> {
  bool _asking = false;

  @override
  void initState() {
    super.initState();
    ntripImport.addListener(_on);
  }

  @override
  void dispose() {
    ntripImport.removeListener(_on);
    super.dispose();
  }

  void _on() {
    final link = ntripImport.value;
    if (link == null || _asking) {
      return;
    }
    _asking = true;
    WidgetsBinding.instance.addPostFrameCallback((_) async {
      ntripImport.value = null;
      try {
        if (mounted) {
          await confirmImport(context, link);
        }
      } finally {
        _asking = false; // a failed import must not block every later link
      }
      if (mounted) {
        _on(); // a link that came while this one was asked about
      }
    });
    WidgetsBinding.instance.ensureVisualUpdate(); // an idle screen draws no frame of its own
  }

  @override
  Widget build(BuildContext context) => widget.child;
}
