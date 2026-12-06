// An animated drawing of the taps in the system settings, from a guide's menu labels.
// It is an illustration: other rows are grey bars, not invented labels, and the caption says
// the real screens may look different.
// ignore: deprecated_member_use -- pref and flutter_map still take package:flutter/material types; material_ui ones do not mix
import 'package:flutter/material.dart';

import 'oem_guides.dart';

/// One drawn screen: its title, the row to tap and how many times.
class WalkFrame {
  final String screen;
  final String target;
  final int taps;
  final bool picker; // the last step: a list of apps with Bluetooth GNSS chosen
  const WalkFrame(this.screen, this.target, this.taps, {this.picker = false});
}

/// The frames of one part of a guide (pure: a test checks them).
List<WalkFrame> walkFrames(OemGuide g, {required bool unlock}) {
  final path = unlock ? g.unlock : g.devopts;
  final out = <WalkFrame>[];
  var screen = "Home screen";
  for (final step in path) {
    out.add(WalkFrame(screen, step.label, step.taps));
    screen = step.label;
  }
  if (!unlock) {
    out.add(WalkFrame(screen, mockLabel, 1));
    out.add(WalkFrame(mockLabel, "Bluetooth GNSS", 1, picker: true));
  }
  return out;
}

String frameCaption(WalkFrame f) {
  if (f.picker) {
    return "Choose Bluetooth GNSS";
  }
  if (f.taps > 1) {
    return "Tap \"${f.target}\" ${f.taps} times";
  }
  return f.screen == "Home screen" ? "Open \"${f.target}\"" : "Tap \"${f.target}\"";
}

Future<void> showWalkthrough(BuildContext context, OemGuide g, {required bool unlock}) {
  return showDialog<void>(
    context: context,
    builder: (context) => Dialog(
      insetPadding: const EdgeInsets.all(16),
      child: WalkthroughPlayer(frames: walkFrames(g, unlock: unlock), title: unlock ? "Unlock Developer options" : "Choose the mock location app"),
    ),
  );
}

class WalkthroughPlayer extends StatefulWidget {
  final List<WalkFrame> frames;
  final String title;
  const WalkthroughPlayer({super.key, required this.frames, required this.title});
  @override
  State<WalkthroughPlayer> createState() => _WalkthroughPlayerState();
}

const _frameMs = 1800;
const _tapMs = 260;

class _WalkthroughPlayerState extends State<WalkthroughPlayer> with SingleTickerProviderStateMixin {
  late final AnimationController _c;
  late final List<int> _startMs; // frame start times; a multi-tap frame is longer

  @override
  void initState() {
    super.initState();
    var t = 0;
    _startMs = [];
    for (final f in widget.frames) {
      _startMs.add(t);
      t += _frameMs + (f.taps - 1) * _tapMs;
    }
    _c = AnimationController(vsync: this, duration: Duration(milliseconds: t + 1200));
    _c.forward();
  }

  @override
  void dispose() {
    _c.dispose();
    super.dispose();
  }

  (int, double) _at(double v) {
    final ms = (v * _c.duration!.inMilliseconds).round();
    var i = 0;
    while (i + 1 < _startMs.length && ms >= _startMs[i + 1]) {
      i++;
    }
    return (i, (ms - _startMs[i]).toDouble());
  }

  @override
  Widget build(BuildContext context) {
    final t = Theme.of(context).textTheme;
    return Padding(
      padding: const EdgeInsets.all(16),
      child: Column(
        mainAxisSize: MainAxisSize.min,
        children: [
          // scrolls on a short screen (phone held sideways); the buttons below stay on screen
          Flexible(
            child: SingleChildScrollView(
              child: Column(mainAxisSize: MainAxisSize.min, children: [
                Text(widget.title, style: t.titleLarge, textAlign: TextAlign.center),
                const SizedBox(height: 4),
                Text("Illustration - the screens on your phone may look different.",
                    style: t.bodySmall, textAlign: TextAlign.center),
                const SizedBox(height: 12),
                AnimatedBuilder(
                  animation: _c,
                  builder: (context, _) {
                    final (i, ms) = _at(_c.value);
                    final f = widget.frames[i];
                    return Column(children: [
                      _PhoneScreen(frame: f, ms: ms),
                      const SizedBox(height: 10),
                      Text("Step ${i + 1} of ${widget.frames.length}: ${frameCaption(f)}",
                          style: t.titleMedium, textAlign: TextAlign.center),
                    ]);
                  },
                ),
              ]),
            ),
          ),
          const SizedBox(height: 8),
          Row(mainAxisAlignment: MainAxisAlignment.center, children: [
            AnimatedBuilder(
              animation: _c,
              builder: (context, _) => IconButton(
                tooltip: _c.isAnimating ? "Pause" : "Play",
                icon: Icon(_c.isAnimating ? Icons.pause : Icons.play_arrow),
                onPressed: () {
                  if (_c.isAnimating) {
                    _c.stop();
                  } else if (_c.isCompleted) {
                    _c.forward(from: 0);
                  } else {
                    _c.forward();
                  }
                },
              ),
            ),
            IconButton(tooltip: "Replay", icon: const Icon(Icons.replay), onPressed: () => _c.forward(from: 0)),
            TextButton(onPressed: () => Navigator.of(context).pop(), child: const Text("Close")),
          ]),
        ],
      ),
    );
  }
}

class _PhoneScreen extends StatelessWidget {
  final WalkFrame frame;
  final double ms;
  const _PhoneScreen({required this.frame, required this.ms});

  @override
  Widget build(BuildContext context) {
    final cs = Theme.of(context).colorScheme;
    // the tap starts after 700 ms; each further tap _tapMs later
    final tapStart = 700.0;
    final tapsDone = ms < tapStart ? 0 : (((ms - tapStart) / _tapMs).floor() + 1).clamp(0, frame.taps);
    final ripple = ms >= tapStart && ms < tapStart + frame.taps * _tapMs;
    final rows = <Widget>[];
    const targetIndex = 3; // the row to tap sits among grey rows
    for (var r = 0; r < 6; r++) {
      if (r == targetIndex) {
        rows.add(Container(
          height: 40,
          margin: const EdgeInsets.symmetric(vertical: 3),
          padding: const EdgeInsets.symmetric(horizontal: 10),
          decoration: BoxDecoration(
            color: ripple ? cs.primaryContainer : cs.surfaceContainerHighest,
            borderRadius: BorderRadius.circular(8),
            border: Border.all(color: cs.primary, width: 2),
          ),
          child: Row(children: [
            if (frame.picker)
              Icon(tapsDone > 0 ? Icons.radio_button_checked : Icons.radio_button_unchecked, color: cs.primary, size: 20),
            if (frame.picker) const SizedBox(width: 8),
            Expanded(child: Text(frame.target, style: TextStyle(color: cs.onSurface, fontWeight: FontWeight.w600), overflow: TextOverflow.ellipsis)),
            if (ripple) Icon(Icons.touch_app, color: cs.primary),
          ]),
        ));
      } else {
        rows.add(Container(
          height: 40,
          margin: const EdgeInsets.symmetric(vertical: 3),
          padding: const EdgeInsets.symmetric(horizontal: 10),
          alignment: Alignment.centerLeft,
          child: Container(
            height: 10,
            width: 60.0 + (r * 37) % 90,
            decoration: BoxDecoration(color: cs.outlineVariant, borderRadius: BorderRadius.circular(5)),
          ),
        ));
      }
    }
    return Container(
      width: 260,
      padding: const EdgeInsets.all(10),
      decoration: BoxDecoration(
        color: cs.surface,
        borderRadius: BorderRadius.circular(22),
        border: Border.all(color: cs.outline, width: 3),
      ),
      child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
        Text(frame.screen, style: Theme.of(context).textTheme.titleMedium, overflow: TextOverflow.ellipsis),
        const SizedBox(height: 6),
        ...rows,
        SizedBox(
          height: 24,
          child: frame.taps > 1 && tapsDone > 0
              ? Center(child: Text("$tapsDone of ${frame.taps} taps", style: TextStyle(color: cs.primary)))
              : null,
        ),
      ]),
    );
  }
}
