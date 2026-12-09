// Band names of NMEA 4.10 / 4.11 GSV signal IDs (the last GSV field), per system.
// Source: the NMEA 0183 4.11 signal ID tables as reproduced in receiver interface descriptions
// (u-blox ZED-F9P Interface Description UBX-18010854, "Signal identifiers", NMEA 4.11 column).
// An id not in these tables is shown as "S<id>" (its number), never guessed.
// Pure: no Flutter widgets, no IO.

const Map<String, Map<int, String>> _bands = {
  // GPS: 1 L1 C/A, 2 L1 P(Y), 3 L1 M, 4 L2 P(Y), 5 L2C-M, 6 L2C-L, 7 L5-I, 8 L5-Q
  "GP": {1: "L1", 2: "L1", 3: "L1", 4: "L2", 5: "L2", 6: "L2", 7: "L5", 8: "L5"},
  // GLONASS: 1 G1 C/A, 2 G1 P, 3 G2 C/A, 4 G2 P
  "GL": {1: "G1", 2: "G1", 3: "G2", 4: "G2"},
  // Galileo: 1 E5a, 2 E5b, 3 E5 a+b, 4 E6-A, 5 E6-BC, 6 L1-A, 7 L1-BC (E1)
  "GA": {1: "E5a", 2: "E5b", 3: "E5", 4: "E6", 5: "E6", 6: "E1", 7: "E1"},
  // BeiDou: 1 B1I, 2 B1Q, 3 B1C, 4 B1A, 5 B2-a, 6 B2-b, 7 B2 a+b, 8 B3I, 9 B3Q, A B3A, B B2I, C B2Q
  "GB": {1: "B1I", 2: "B1Q", 3: "B1C", 4: "B1A", 5: "B2a", 6: "B2b", 7: "B2", 8: "B3I", 9: "B3Q", 10: "B3A", 11: "B2I", 12: "B2Q"},
  // QZSS: 1 L1 C/A, 2 L1C (D), 3 L1C (P), 4 LIS, 5 L2C-M, 6 L2C-L, 7 L5-I, 8 L5-Q, 9 L6D, A L6E
  "GQ": {1: "L1", 2: "L1C", 3: "L1C", 4: "L1S", 5: "L2", 6: "L2", 7: "L5", 8: "L5", 9: "L6", 10: "L6"},
  // NavIC: 1 L5-SPS, 2 S-SPS, 3 L5-RS, 4 S-RS, 5 L1-SPS
  "GI": {1: "L5", 2: "S", 3: "L5", 4: "S", 5: "L1"},
};

/// "L1", "E5b", "B2a" ... for a system talker and signal ID; "S9" for an id the tables lack.
String signalName(String sys, int id) => _bands[sys]?[id] ?? "S${id.toRadixString(16).toUpperCase()}";

/// Band names present in a list of (system, signal id), in first-seen order, each once.
List<String> bandsPresent(Iterable<(String, int)> sigs) {
  final out = <String>[];
  for (final (sys, id) in sigs) {
    final n = signalName(sys, id);
    if (!out.contains(n)) {
      out.add(n);
    }
  }
  return out;
}

/// One level per band of a satellite, in first-seen order: two signals of one band (GPS L2C-M
/// and L2C-L, ids 5 and 6) are one bar with the stronger C/N0, so no two bars share a name.
List<(String, double)> bandLevels(String sys, List<(int, double)> sigs) {
  final out = <(String, double)>[];
  for (final (id, cn0) in sigs) {
    final n = signalName(sys, id);
    final i = out.indexWhere((e) => e.$1 == n);
    if (i < 0) {
      out.add((n, cn0));
    } else if (cn0 > out[i].$2) {
      out[i] = (n, cn0);
    }
  }
  return out;
}
