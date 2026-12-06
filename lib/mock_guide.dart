// "Let Android use your receiver": unlock Developer options, then choose Bluetooth GNSS as
// the mock location app, with the menu path for this phone's maker, buttons into the
// settings pages, the maker's guide and videos, and a web search when the phone is not known.
import 'dart:async';

// ignore: deprecated_member_use -- pref and flutter_map still take package:flutter/material types; material_ui ones do not mix
import 'package:flutter/material.dart';

import 'app_theme.dart';
import 'package:url_launcher/url_launcher.dart';

import 'channels.dart';
import 'connect.dart';
import 'oem_guides.dart';

class MockGuideScreen extends StatefulWidget {
  const MockGuideScreen({super.key});
  @override
  State<MockGuideScreen> createState() => _MockGuideScreenState();
}

class _MockGuideScreenState extends State<MockGuideScreen> {
  DeviceFacts _facts = const DeviceFacts();
  OemGuide _guide = genericGuide;
  bool _detected = false;
  bool _devOn = false;
  bool _mockOn = false;
  Timer? _timer;
  bool _disposed = false;

  @override
  void initState() {
    super.initState();
    unawaited(_load());
  }

  @override
  void dispose() {
    _disposed = true;
    _timer?.cancel();
    super.dispose();
  }

  Future<void> _load() async {
    try {
      final m = await methodChannel.invokeMethod<Map<dynamic, dynamic>>('device_info');
      _facts = DeviceFacts.fromMap(m);
    } catch (e) {
      dlog("device_info failed: $e");
    }
    if (_disposed) {
      return;
    }
    final id = detectFamilyId(_facts);
    dlog("mock guide: family $id"); // the family only, no model in the trace
    setState(() {
      _guide = guideById(id);
      _detected = id != "generic";
    });
    await _poll();
  }

  // one poll at a time, re-armed after it ends (never a periodic timer around an await)
  Future<void> _poll() async {
    bool dev = false, mock = false;
    try {
      dev = (await methodChannel.invokeMethod<bool>('dev_options_enabled')) ?? false;
    } catch (e) {
      // unknown: the steps stay as they are
    }
    mock = await isMockLocationEnabled();
    if (_disposed) {
      return;
    }
    if (dev != _devOn || mock != _mockOn) {
      setState(() {
        _devOn = dev || mock; // choosing the app needs Developer options
        _mockOn = mock;
      });
    }
    _timer = Timer(const Duration(seconds: 2), () => unawaited(_poll()));
  }

  Future<void> _search() => _launch(searchUrl(_facts), "search");

  /// Opens [url] in another app; when no app takes it the person is told and given the address.
  Future<void> _launch(String url, String what) async {
    bool ok;
    try {
      ok = await launchUrl(Uri.parse(url), mode: LaunchMode.externalApplication);
    } catch (e) {
      ok = false;
    }
    dlog("mock guide: open $what ${ok ? "ok" : "failed"}"); // no URL in the trace
    if (ok || !mounted) {
      return;
    }
    ScaffoldMessenger.of(context)
      ..removeCurrentSnackBar() // the newest tap's address, not a queued one
      ..showSnackBar(SnackBar(
        duration: const Duration(seconds: 20),
        showCloseIcon: true,
        content: SelectableText("No app on this phone opened the link. Open it on another device: $url"),
      ));
  }

  @override
  Widget build(BuildContext context) {
    final t = Theme.of(context).textTheme;
    final cs = Theme.of(context).colorScheme;
    return Scaffold(
      appBar: AppBar(title: const Text("Let Android use your receiver")),
      body: ListView(
        padding: const EdgeInsets.all(12),
        children: [
          Text(
            "Android takes positions from another app only when you choose that app in Developer options. "
            "This is done once per phone, and only you can do it: no app can change this setting itself.",
            style: t.bodyLarge,
          ),
          const SizedBox(height: 8),
          Card(
            child: ListTile(
              leading: const Icon(Icons.smartphone),
              title: Text(_facts.displayName.isEmpty ? "This phone" : _facts.displayName),
              subtitle: Text(_detected ? "Steps for ${_guide.name}" : "Steps for most Android phones"),
              trailing: TextButton(onPressed: _chooseOther, child: const Text("Other phone")),
            ),
          ),
          _step(
            context,
            n: 1,
            done: _devOn,
            title: "Unlock Developer options",
            doneText: "Developer options are on.",
            body: "${_guide.unlockText}.\nAndroid may ask for your PIN. A message then says Developer options are on.",
            extra: _extras(context, 1),
            buttons: [
              FilledButton(onPressed: () => openSystem('open_device_info_settings'), child: const Text("Open About phone")),
            ],
          ),
          _step(
            context,
            n: 2,
            done: _mockOn,
            title: "Choose Bluetooth GNSS",
            doneText: "Bluetooth GNSS is the mock location app.",
            body: "${_guide.devoptsText} > $mockLabel > Bluetooth GNSS.\n${mockWhere(_facts.sdk)}",
            extra: _extras(context, 2),
            buttons: [
              FilledButton(
                  onPressed: _devOn ? () => openSystem('open_phone_developer_settings') : null,
                  child: const Text("Open Developer options")),
            ],
          ),
          Card(
            color: _mockOn ? statusColors(context).okContainer : cs.surfaceContainerHighest,
            child: ListTile(
              leading: Icon(_mockOn ? Icons.check_circle : Icons.hourglass_empty,
                  color: _mockOn ? statusColors(context).onOkContainer : cs.onSurface),
              title: Text(
                _mockOn ? "Done. Go back and connect." : "Waiting for you to choose Bluetooth GNSS...",
                style: TextStyle(color: _mockOn ? statusColors(context).onOkContainer : cs.onSurface),
              ),
              trailing: _mockOn ? FilledButton(onPressed: () => Navigator.of(context).pop(), child: const Text("Back")) : null,
            ),
          ),
          for (final n in [..._guide.alsoTry, ..._guide.notes])
            Padding(padding: const EdgeInsets.fromLTRB(4, 8, 4, 0), child: Text("• $n", style: t.bodyMedium)),
          if (_guide.ja.isNotEmpty) Padding(padding: const EdgeInsets.fromLTRB(4, 8, 4, 0), child: Text(_guide.ja, style: t.bodyMedium)),
          Padding(
            padding: const EdgeInsets.fromLTRB(4, 8, 4, 0),
            child: Text(
                _guide.fromMaker
                    ? "These steps are from the maker's own help pages. Your phone's version may differ."
                    : "These steps could not be confirmed on the maker's own pages. If your phone differs, search the web below.",
                style: t.bodySmall),
          ),
          const SizedBox(height: 12),
          OutlinedButton.icon(
            icon: const Icon(Icons.search),
            onPressed: _search,
            label: Text(_facts.displayName.isEmpty
                ? "Steps look different? Search the web"
                : "Steps look different? Search the web for ${_facts.displayName}"),
          ),
          const SizedBox(height: 4),
          Text("Opens your browser with a search for this phone's model.", style: t.bodySmall),
        ],
      ),
    );
  }

  Widget _step(BuildContext context,
      {required int n,
      required bool done,
      required String title,
      required String doneText,
      required String body,
      required List<Widget> buttons,
      List<Widget> extra = const []}) {
    final t = Theme.of(context).textTheme;
    return Card(
      child: Padding(
        padding: const EdgeInsets.all(14),
        child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
          Row(children: [
            Icon(done ? Icons.check_circle : Icons.circle_outlined,
                color: done ? statusColors(context).ok : Theme.of(context).colorScheme.outline),
            const SizedBox(width: 8),
            Expanded(child: Text("$n. $title", style: t.titleMedium)),
          ]),
          const SizedBox(height: 6),
          if (done)
            Text(doneText, style: t.bodyMedium)
          else ...[
            Text(body, style: t.bodyLarge),
            const SizedBox(height: 8),
            Wrap(spacing: 8, runSpacing: 4, children: buttons),
            ...extra,
          ],
        ]),
      ),
    );
  }

  /// Real screenshots, then the maker's guide and videos, for one step.
  List<Widget> _extras(BuildContext context, int step) {
    final t = Theme.of(context).textTheme;
    final shots = _guide.shotsFor(step);
    final links = _guide.linksFor(step);
    return [
      for (final x in shots) ...[
        const SizedBox(height: 10),
        ClipRRect(
          borderRadius: BorderRadius.circular(6),
          child: Image.asset(x.asset, fit: BoxFit.fitWidth, semanticLabel: x.caption),
        ),
        Text(x.caption, style: t.bodySmall),
        Text(x.credit, style: t.labelSmall),
      ],
      if (links.isNotEmpty) ...[
        const SizedBox(height: 10),
        for (final l in links)
          Padding(
            padding: const EdgeInsets.only(top: 4),
            child: OutlinedButton.icon(
              icon: Icon(l.kind == LinkKind.video ? Icons.smart_display_outlined : Icons.menu_book_outlined),
              style: OutlinedButton.styleFrom(alignment: Alignment.centerLeft, minimumSize: const Size.fromHeight(44)),
              onPressed: () => unawaited(_open(l)),
              label: Text("${l.kind == LinkKind.video ? "Video" : "Guide"}: ${l.title} (${l.by})"),
            ),
          ),
        Text("Opens outside the app.", style: t.bodySmall),
      ],
    ];
  }

  Future<void> _open(GuideLink l) => _launch(l.url, l.kind.name);

  Future<void> _chooseOther() async {
    final id = await showModalBottomSheet<String>(
      context: context,
      showDragHandle: true,
      builder: (context) => SafeArea(
        child: ListView(shrinkWrap: true, children: [
          for (final g in oemGuides) ListTile(title: Text(g.name), onTap: () => Navigator.pop(context, g.id)),
        ]),
      ),
    );
    if (id != null && mounted) {
      setState(() {
        _guide = guideById(id);
        _detected = id != "generic";
      });
    }
  }
}
