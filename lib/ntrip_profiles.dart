// Saved corrections sources (WP1 NTRIP parity, Dec 2026): pure data and rules, no Flutter, no IO.
// The flat ntrip_* prefs are the ACTIVE profile (what the service and Tasker read, unchanged);
// the list in `ntrip_profiles` (JSON) keeps every saved one, passwords included, like ntrip_pass.
import 'dart:convert';
import 'l10n.dart';

const profilesKey = 'ntrip_profiles';
const activeKey = 'ntrip_profile_active';

/// Profile field -> the flat pref (and the service's connect arg) it mirrors.
const Map<String, String> profilePrefs = {
  'type': 'ntrip_type',
  'host': 'ntrip_host',
  'port': 'ntrip_port',
  'tls': 'ntrip_tls',
  'version': 'ntrip_version',
  'user': 'ntrip_user',
  'pass': 'ntrip_pass',
  'mount': 'ntrip_mountpoint',
  'gga': 'ntrip_gga',
  'gga_src': 'ntrip_gga_src',
  'gga_pos': 'ntrip_gga_pos',
  'gga_every': 'ntrip_gga_every',
};

const typeNtrip = 'ntrip', typeTcp = 'tcp';
const versions = ['auto', '1', '2'];
Map<String, String> get versionLabels => {'auto': tr("Automatic (2.0, else 1.0)"), '1': 'NTRIP 1.0', '2': 'NTRIP 2.0'};
const ggaSources = ['receiver', 'fixed', 'phone'];
Map<String, String> get ggaSourceLabels =>
    {'receiver': tr("The receiver's position"), 'fixed': tr("A position I type"), 'phone': tr("The phone's position")};
const ggaIntervals = [1, 5, 10, 29];
const profilesMax = 50;
const nameMax = 40;

class NtripProfile {
  final int id;
  final String name, type, host, port, version, user, pass, mount, ggaSrc, ggaPos;
  final bool tls, gga;
  final int ggaEvery;

  const NtripProfile({
    required this.id,
    this.name = '',
    this.type = typeNtrip,
    this.host = '',
    this.port = '2101',
    this.tls = false,
    this.version = 'auto',
    this.user = '',
    this.pass = '',
    this.mount = '',
    this.gga = true,
    this.ggaSrc = 'receiver',
    this.ggaPos = '',
    this.ggaEvery = 29,
  });

  NtripProfile copyWith({int? id, String? name, String? type, String? host, String? port, bool? tls, String? version,
          String? user, String? pass, String? mount, bool? gga, String? ggaSrc, String? ggaPos, int? ggaEvery}) =>
      NtripProfile(
        id: id ?? this.id,
        name: name ?? this.name,
        type: type ?? this.type,
        host: host ?? this.host,
        port: port ?? this.port,
        tls: tls ?? this.tls,
        version: version ?? this.version,
        user: user ?? this.user,
        pass: pass ?? this.pass,
        mount: mount ?? this.mount,
        gga: gga ?? this.gga,
        ggaSrc: ggaSrc ?? this.ggaSrc,
        ggaPos: ggaPos ?? this.ggaPos,
        ggaEvery: ggaEvery ?? this.ggaEvery,
      );

  Map<String, Object> toJson() => {
        'id': id,
        'name': name,
        'type': type,
        'host': host,
        'port': port,
        'tls': tls,
        'version': version,
        'user': user,
        'pass': pass,
        'mount': mount,
        'gga': gga,
        'gga_src': ggaSrc,
        'gga_pos': ggaPos,
        'gga_every': ggaEvery,
      };

  /// Values from storage or another app: anything unknown falls back, never throws.
  static NtripProfile? fromJson(Object? j) {
    if (j is! Map) {
      return null;
    }
    final id = j['id'];
    if (id is! int) {
      return null;
    }
    String s(String k, String d) => j[k] is String ? j[k] as String : d;
    bool b(String k, bool d) => j[k] is bool ? j[k] as bool : d;
    return NtripProfile(
      id: id,
      name: cutName(s('name', '')),
      type: s('type', typeNtrip) == typeTcp ? typeTcp : typeNtrip,
      host: s('host', '').trim(),
      port: s('port', '2101').trim(),
      tls: b('tls', false),
      version: versions.contains(s('version', 'auto')) ? s('version', 'auto') : 'auto',
      user: s('user', ''),
      pass: s('pass', ''),
      mount: s('mount', ''),
      gga: b('gga', true),
      ggaSrc: ggaSources.contains(s('gga_src', 'receiver')) ? s('gga_src', 'receiver') : 'receiver',
      ggaPos: s('gga_pos', ''),
      ggaEvery: everyOf(j['gga_every']),
    );
  }

  @override
  bool operator ==(Object other) => other is NtripProfile && jsonEncode(other.toJson()) == jsonEncode(toJson());
  @override
  int get hashCode => jsonEncode(toJson()).hashCode;
}

String cutName(String n) {
  final t = n.trim().replaceAll(RegExp(r'\s+'), ' ');
  return t.length > nameMax ? t.substring(0, nameMax) : t;
}

int everyOf(Object? v) {
  final n = v is int ? v : int.tryParse('${v ?? ''}'.trim());
  return n != null && ggaIntervals.contains(n) ? n : 29;
}

/// "lat,lon" with both in range, else null.
(double, double)? posOf(String s) {
  final p = s.split(',');
  if (p.length != 2) {
    return null;
  }
  final lat = double.tryParse(p[0].trim()), lon = double.tryParse(p[1].trim());
  if (lat == null || lon == null || !lat.isFinite || !lon.isFinite || lat.abs() > 90 || lon.abs() > 180) {
    return null;
  }
  return (lat, lon);
}

/// What the screen calls a profile: its name, else its host.
String profileLabel(NtripProfile p) {
  if (p.name.isNotEmpty) {
    return p.name;
  }
  if (p.host.isEmpty) {
    return tr("Caster {id}", {"id": p.id});
  }
  return p.type == typeTcp ? '${p.host}:${p.port}' : (p.mount.isEmpty ? p.host : '${p.host} / ${p.mount}');
}

/// A saved list from storage: bad entries are skipped, ids made unique, at most [profilesMax].
List<NtripProfile> parseProfiles(String? json) {
  if (json == null || json.isEmpty) {
    return const [];
  }
  Object? v;
  try {
    v = jsonDecode(json);
  } catch (_) {
    return const [];
  }
  if (v is! List) {
    return const [];
  }
  final out = <NtripProfile>[];
  final ids = <int>{};
  for (final e in v) {
    final p = NtripProfile.fromJson(e);
    if (p != null && ids.add(p.id)) {
      out.add(p);
    }
    if (out.length >= profilesMax) {
      break;
    }
  }
  return out;
}

String encodeProfiles(List<NtripProfile> l) => jsonEncode([for (final p in l) p.toJson()]);

int nextId(List<NtripProfile> l) => l.fold<int>(0, (m, p) => p.id > m ? p.id : m) + 1;

/// The active profile as the flat prefs hold it.
NtripProfile profileFromPrefs(Object? Function(String) get, {required int id, String name = ''}) {
  String s(String k, String d) {
    final v = get(profilePrefs[k]!);
    return v == null ? d : v.toString();
  }

  final b = get(profilePrefs['tls']!), g = get(profilePrefs['gga']!);
  final port = s('port', '2101').trim();
  return NtripProfile(
    id: id,
    name: name,
    type: s('type', typeNtrip) == typeTcp ? typeTcp : typeNtrip,
    host: s('host', '').trim(),
    port: port,
    tls: b is bool ? b : port == '443',
    version: versions.contains(s('version', '1')) ? s('version', '1') : '1',
    user: s('user', ''),
    pass: s('pass', ''),
    mount: s('mount', ''),
    gga: g is bool ? g : true,
    ggaSrc: ggaSources.contains(s('gga_src', 'receiver')) ? s('gga_src', 'receiver') : 'receiver',
    ggaPos: s('gga_pos', ''),
    ggaEvery: everyOf(get(profilePrefs['gga_every']!)),
  );
}

/// The flat prefs that make [p] the active profile.
Map<String, Object> prefsOfProfile(NtripProfile p) => {
      'ntrip_type': p.type,
      'ntrip_host': p.host,
      'ntrip_port': p.port,
      'ntrip_tls': p.tls,
      'ntrip_version': p.version,
      'ntrip_user': p.user,
      'ntrip_pass': p.pass,
      'ntrip_mountpoint': p.mount,
      'ntrip_gga': p.gga,
      'ntrip_gga_src': p.ggaSrc,
      'ntrip_gga_pos': p.ggaPos,
      'ntrip_gga_every': '${p.ggaEvery}',
    };

/// First start with profiles: the single caster set up before becomes profile 1, unchanged
/// (NTRIP 1.0 as it was sent, TLS only on 443, GGA from the receiver every 29 s).
/// Returns null when profiles exist already.
(List<NtripProfile>, int)? migrateProfiles(Object? Function(String) get) {
  if (get(profilesKey) != null) {
    return null;
  }
  final p = profileFromPrefs(get, id: 1);
  return ([p], 1);
}

/// The connect args the service reads for the active profile (Tasker overrides these).
Map<String, Object?> ntripArgs(Object? Function(String) get) {
  final p = profileFromPrefs(get, id: 0);
  return {
    'ntrip_host': p.host,
    'ntrip_port': p.port,
    'ntrip_mountpoint': p.mount,
    'ntrip_user': p.user,
    'ntrip_pass': p.pass,
    'ntrip_type': p.type,
    'ntrip_tls': '${p.tls}',
    'ntrip_version': p.version,
    'ntrip_gga': '${p.gga}',
    'ntrip_gga_src': p.ggaSrc,
    'ntrip_gga_pos': _posArg(p.ggaPos),
    'ntrip_gga_every': '${p.ggaEvery}',
  };
}

/// The typed position as the service reads it (Java ntrip_cfg.pos_of trims only up to U+0020:
/// a no-break or full-width space the field accepts made it send no GGA at all, R11-B2).
String _posArg(String typed) {
  final pos = posOf(typed);
  return pos == null ? typed : '${pos.$1},${pos.$2}';
}

/// A caster or source port as the service reads it (Java ntrip_cfg.port_of: Integer.parseInt,
/// 1..65535), or null. Decimal digits only: int.tryParse alone takes "0x835" (R11-B1).
int? ntripPortOf(String s) {
  final t = s.trim();
  final n = _decimal.hasMatch(t) ? int.tryParse(t) : null;
  return n != null && n >= 1 && n <= 65535 ? n : null;
}

final RegExp _decimal = RegExp(r'^[+-]?[0-9]+$');

/// Set up enough to try: host and port, and a stream for a caster.
bool profileReady(NtripProfile p) {
  if (p.host.trim().isEmpty || ntripPortOf(p.port) == null) {
    return false;
  }
  return p.type == typeTcp || p.mount.trim().isNotEmpty;
}

List<NtripProfile> replaceProfile(List<NtripProfile> l, NtripProfile p) => [for (final x in l) x.id == p.id ? p : x];

/// A copy named "NAME (copy)", or null when the list is full.
(List<NtripProfile>, NtripProfile)? copyProfile(List<NtripProfile> l, NtripProfile p) {
  if (l.length >= profilesMax) {
    return null;
  }
  final c = p.copyWith(id: nextId(l), name: cutName('${profileLabel(p)} (copy)'));
  return ([...l, c], c);
}

(List<NtripProfile>, NtripProfile)? addProfile(List<NtripProfile> l, NtripProfile p) {
  if (l.length >= profilesMax) {
    return null;
  }
  final c = p.copyWith(id: nextId(l));
  return ([...l, c], c);
}

/// The last profile is never deleted: the active one must exist. Returns the list and the
/// profile active afterwards, or null.
(List<NtripProfile>, NtripProfile)? deleteProfile(List<NtripProfile> l, int id, int activeId) {
  if (l.length <= 1 || !l.any((p) => p.id == id)) {
    return null;
  }
  final rest = [for (final p in l) if (p.id != id) p];
  final active = rest.firstWhere((p) => p.id == activeId, orElse: () => rest.first);
  return (rest, active);
}

// ---- ntrip:// links (import from a QR code or a pasted link, export the same)

/// `ntrip://[user[:pass]@]host[:port][/mount]` (RFC 3986 percent-encoding in user, pass and
/// mount). Our own query keys, read by this app only: tls=1, version=1|2|auto, name=...
/// `tcp://host:port` is a raw TCP corrections source. Null when it is not such a link.
NtripProfile? parseNtripUrl(String s) {
  final t = s.trim();
  if (t.length > 2000) {
    return null;
  }
  final low = t.toLowerCase();
  final tcp = low.startsWith('tcp://');
  if (!tcp && !low.startsWith('ntrip://')) {
    return null;
  }
  final u = Uri.tryParse(t);
  if (u == null || u.host.isEmpty) {
    return null;
  }
  String dec(String x) {
    try {
      return Uri.decodeComponent(x);
    } catch (_) {
      return x;
    }
  }

  final ui = u.userInfo;
  final colon = ui.indexOf(':');
  final user = dec(colon < 0 ? ui : ui.substring(0, colon));
  final pass = colon < 0 ? '' : dec(ui.substring(colon + 1));
  // read from the text: Uri drops ":0" as the default port of an unknown scheme
  final typed = RegExp(r'^[a-zA-Z]+://(?:[^@/?#]*@)?(?:\[[^\]]*\]|[^:/?#]*)(?::(\d*))?').firstMatch(t)?.group(1);
  final port = typed == null ? (tcp ? 0 : 2101) : (int.tryParse(typed) ?? 0);
  if (port < 1 || port > 65535) {
    return null;
  }
  final Map<String, String> q;
  final String mount;
  try {
    // both decode percent escapes and throw on bytes that are not UTF-8 (%FF)
    q = u.queryParameters;
    mount = u.pathSegments.where((x) => x.isNotEmpty).join('/');
  } on FormatException {
    return null;
  }
  if (tcp && mount.isNotEmpty) {
    return null;
  }
  final v = q['version'];
  return NtripProfile(
    id: 0,
    name: cutName(q['name'] ?? ''),
    type: tcp ? typeTcp : typeNtrip,
    host: u.host, // an IPv6 literal without its brackets, as typed in Settings
    port: '$port',
    // 443 means TLS unless the link says no (R11-A4)
    tls: q['tls'] == '1' || q['tls'] == 'true' || (port == 443 && q['tls'] != '0' && q['tls'] != 'false'),
    version: versions.contains(v) ? v! : 'auto',
    user: tcp ? '' : user,
    pass: tcp ? '' : pass,
    mount: mount,
  );
}

/// The link for [p]; the password only when the person confirmed it ([withPassword]).
String ntripUrlOf(NtripProfile p, {bool withPassword = false}) {
  String enc(String x) => Uri.encodeComponent(x);
  final host = p.host.contains(':') && !p.host.startsWith('[') ? '[${p.host}]' : p.host;
  // tls=0 only where the reader would otherwise take TLS from the port
  final tls = p.tls ? 'tls=1' : (p.port.trim() == '443' ? 'tls=0' : null);
  if (p.type == typeTcp) {
    // TLS and the name go with a raw stream too: the service uses TLS for it (R11-A4)
    final q = <String>[if (tls != null) tls, if (p.name.isNotEmpty) 'name=${enc(p.name)}'];
    return 'tcp://$host:${p.port}${q.isEmpty ? '' : '?${q.join('&')}'}';
  }
  final cred = p.user.isEmpty ? '' : (withPassword && p.pass.isNotEmpty ? '${enc(p.user)}:${enc(p.pass)}@' : '${enc(p.user)}@');
  final q = <String>[
    if (tls != null) tls,
    if (p.version != 'auto') 'version=${p.version}',
    if (p.name.isNotEmpty) 'name=${enc(p.name)}',
  ];
  final mount = p.mount.split('/').map(enc).join('/');
  return 'ntrip://$cred$host:${p.port}/$mount${q.isEmpty ? '' : '?${q.join('&')}'}';
}
