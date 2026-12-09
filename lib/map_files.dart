// Offline map files the person brings (WP19): MBTiles (an SQLite file) and PMTiles v3, raster
// tiles only, read in place a page / a directory at a time. Pure: every read goes through the
// [ByteRead] function given (a RandomAccessFile on a phone, a byte list in the tests), no
// Flutter, no clock. The house style for big files: index first, then only the bytes a tile
// needs (a 2 GB file opens reading a few KB).
//
// Sources: MBTiles 1.3 (github.com/mapbox/mbtiles-spec 1.3/spec.md: tiles table or view,
// TMS rows = 2^z - 1 - y, "format" metadata, pbf = vector, gzip for pbf); SQLite file format
// (sqlite.org/fileformat2.html: header, b-tree pages, cells, overflow, records); PMTiles v3
// (github.com/protomaps/PMTiles spec/v3/spec.md: 127-byte header, varint directories, Hilbert
// tile ids, leaf directories). The fixtures are written by Python's sqlite3 and the reference
// PMTiles writer (tool/make_map_fixtures.py).
import 'dart:convert';
import 'dart:io' show gzip;
import 'dart:typed_data';

/// Reads [length] bytes at [offset]; fewer bytes back = the file ends there.
typedef ByteRead = Future<Uint8List> Function(int offset, int length);

enum MapFileRefusal {
  notMapFile, // neither SQLite nor PMTiles
  vector, // vector tiles (pbf / MVT): need a style to draw, not offered
  unsupported, // a layout, compression or encoding this reader does not read
  noIndex, // MBTiles without an index on zoom, column, row: every tile would read the whole file
  corrupt, // a page, directory or offset that cannot be right
}

class MapFileError implements Exception {
  final MapFileRefusal why;
  final String detail; // for tests and a kind-only trace line; never a name, path or position
  const MapFileError(this.why, this.detail);
  @override
  String toString() => "MapFileError(${why.name}: $detail)";
}

Never _bad(String d) => throw MapFileError(MapFileRefusal.corrupt, d);

/// What a file says about itself: shown under the base map choice and used for its credit.
class MapFileInfo {
  final String kind; // "MBTiles" / "PMTiles"
  final String format; // png, jpg, webp, avif or "" when the file does not say
  final int minZoom, maxZoom;
  final List<double>? bounds; // west, south, east, north (degrees)
  final String attribution, name;
  const MapFileInfo(this.kind, this.format, this.minZoom, this.maxZoom, this.bounds, this.attribution, this.name);
}

/// An open file: its facts and the tile lookup (z/x/y as on the screen: XYZ, top-left origin).
/// A tile the file does not have is null.
class MapFile {
  final MapFileInfo info;
  final Future<Uint8List?> Function(int z, int x, int y) tile;
  const MapFile(this.info, this.tile);
}

/// Largest tile read (a raster tile is tens of KB; a damaged length must not allocate GBs).
const int tileBytesMax = 8 * 1024 * 1024;

/// Pages / directories kept per open file.
const int pageCacheMax = 256;
const int leafCacheMax = 64;

/// The kind of file from its first bytes: "mbtiles", "pmtiles" or null.
String? mapFileKind(List<int> head) {
  bool starts(String m) {
    if (head.length < m.length) return false;
    for (var i = 0; i < m.length; i++) {
      if (head[i] != m.codeUnitAt(i)) return false;
    }
    return true;
  }

  if (starts("SQLite format 3\u0000")) return "mbtiles";
  if (starts("PMTiles")) return "pmtiles";
  return null;
}

/// The row MBTiles stores for screen row [y] at zoom [z] (TMS: origin bottom-left).
int tmsRow(int z, int y) => (1 << z) - 1 - y;

/// Opens [size] bytes read through [read]; throws [MapFileError] for anything it will not show.
Future<MapFile> openMapFile(ByteRead read, int size) => _guard(() async {
      final head = await read(0, 127);
      final kind = mapFileKind(head);
      final MapFile f;
      if (kind == "mbtiles") {
        f = await _openMbtiles(read, size, head);
      } else if (kind == "pmtiles") {
        f = await _openPmtiles(read, size);
      } else {
        throw const MapFileError(MapFileRefusal.notMapFile, "neither MBTiles nor PMTiles");
      }
      return MapFile(f.info, (z, x, y) => _guard(() => f.tile(z, x, y)));
    });

/// A damaged file can send any offset anywhere: whatever a read of it throws is "corrupt".
Future<T> _guard<T>(Future<T> Function() f) async {
  try {
    return await f();
  } on MapFileError {
    rethrow;
  } on RangeError catch (e) {
    throw MapFileError(MapFileRefusal.corrupt, "range: ${e.runtimeType}");
  } on StateError catch (e) {
    throw MapFileError(MapFileRefusal.corrupt, "state: ${e.runtimeType}");
  } on FormatException catch (e) {
    throw MapFileError(MapFileRefusal.corrupt, "format: ${e.runtimeType}");
  } on ArgumentError catch (e) {
    throw MapFileError(MapFileRefusal.corrupt, "argument: ${e.runtimeType}");
  }
}

/// A tile's bytes as an image decoder wants them: gzip unwrapped (MBTiles allows it, PMTiles says
/// so in its header). Bounded: a tile that inflates past [tileBytesMax] is refused.
Uint8List _unwrap(Uint8List b, {bool gz = false}) {
  if (gz || (b.length > 2 && b[0] == 0x1f && b[1] == 0x8b)) {
    final List<int> out;
    try {
      out = gzip.decode(b);
    } catch (_) {
      _bad("a tile does not inflate");
    }
    if (out.length > tileBytesMax) _bad("a tile inflates past the limit");
    return Uint8List.fromList(out);
  }
  return b;
}

bool _isVectorBytes(Uint8List b) => !(_isPng(b) || _isJpeg(b) || _isWebp(b));
bool _isPng(Uint8List b) => b.length > 8 && b[0] == 0x89 && b[1] == 0x50 && b[2] == 0x4e && b[3] == 0x47;
bool _isJpeg(Uint8List b) => b.length > 3 && b[0] == 0xff && b[1] == 0xd8;
bool _isWebp(Uint8List b) => b.length > 12 && b[8] == 0x57 && b[9] == 0x45 && b[10] == 0x42 && b[11] == 0x50;

/// Small LRU on a map's insertion order.
V? _lruGet<K, V>(Map<K, V> m, K k) {
  final v = m.remove(k);
  if (v != null) m[k] = v;
  return v;
}

void _lruSet<K, V>(Map<K, V> m, K k, V v, int max) {
  m.remove(k);
  m[k] = v;
  while (m.length > max) {
    m.remove(m.keys.first);
  }
}

// ---------------------------------------------------------------- SQLite (read only)

class _Db {
  final ByteRead read;
  final int pageSize, usable, pages;
  final Map<int, Uint8List> cache = {};
  _Db(this.read, this.pageSize, this.usable, this.pages);
}

int _u16(Uint8List b, int o) => (b[o] << 8) | b[o + 1];
int _u32(Uint8List b, int o) => (b[o] << 24) | (b[o + 1] << 16) | (b[o + 2] << 8) | b[o + 3];

Future<Uint8List> _page(_Db d, int n) async {
  if (n < 1 || n > d.pages) _bad("page $n outside the file");
  final hit = _lruGet(d.cache, n);
  if (hit != null) return hit;
  final b = await d.read((n - 1) * d.pageSize, d.pageSize);
  if (b.length != d.pageSize) _bad("page $n cut short");
  _lruSet(d.cache, n, b, pageCacheMax);
  return b;
}

/// SQLite varint at [o]: (value, bytes used).
(int, int) _varint(Uint8List b, int o) {
  var v = 0;
  for (var i = 0; i < 8; i++) {
    if (o + i >= b.length) _bad("varint past the page");
    final c = b[o + i];
    v = (v << 7) | (c & 0x7f);
    if (c < 0x80) return (v, i + 1);
  }
  if (o + 8 >= b.length) _bad("varint past the page");
  return ((v << 8) | b[o + 8], 9);
}

/// A cell's whole payload, following its overflow chain.
Future<Uint8List> _payload(_Db d, Uint8List p, int at, int size, {required bool table}) async {
  if (size < 0 || size > tileBytesMax + 1024) _bad("payload size $size");
  final u = d.usable;
  final x = table ? u - 35 : ((u - 12) * 64 ~/ 255) - 23;
  if (size <= x) {
    if (at + size > p.length) _bad("payload past the page");
    return Uint8List.sublistView(p, at, at + size);
  }
  final m = ((u - 12) * 32 ~/ 255) - 23;
  final k = m + ((size - m) % (u - 4));
  final local = k <= x ? k : m;
  if (at + local + 4 > p.length) _bad("payload past the page");
  final out = Uint8List(size);
  out.setRange(0, local, p, at);
  var got = local;
  var next = _u32(p, at + local);
  var hops = 0;
  final maxHops = size ~/ (u - 4) + 2;
  while (got < size) {
    if (next == 0 || ++hops > maxHops) _bad("overflow chain broken");
    final o = await _page(d, next);
    final n = (size - got) < (u - 4) ? size - got : u - 4;
    out.setRange(got, got + n, o, 4);
    got += n;
    next = _u32(o, 0);
  }
  return out;
}

/// A record's values: null, int, double, String or Uint8List.
List<Object?> _record(Uint8List r) {
  final (hlen, n0) = _varint(r, 0);
  if (hlen > r.length || hlen < n0) _bad("record header");
  final types = <int>[];
  var o = n0;
  while (o < hlen) {
    final (t, n) = _varint(r, o);
    types.add(t);
    o += n;
  }
  final out = <Object?>[];
  var at = hlen;
  for (final t in types) {
    int len;
    if (t == 0 || t == 8 || t == 9) {
      len = 0;
    } else if (t >= 1 && t <= 6) {
      len = const [0, 1, 2, 3, 4, 6, 8][t];
    } else if (t == 7) {
      len = 8;
    } else if (t >= 12) {
      len = (t - 12) >> 1;
    } else {
      _bad("serial type $t");
    }
    if (at + len > r.length) _bad("record body");
    if (t == 0) {
      out.add(null);
    } else if (t == 8 || t == 9) {
      out.add(t - 8);
    } else if (t <= 6) {
      var v = 0;
      for (var i = 0; i < len; i++) {
        v = (v << 8) | r[at + i];
      }
      final bits = len * 8;
      if (bits < 64 && (v & (1 << (bits - 1))) != 0) v -= 1 << bits;
      out.add(v);
    } else if (t == 7) {
      out.add(ByteData.sublistView(r, at, at + 8).getFloat64(0));
    } else if (t.isEven) {
      out.add(Uint8List.sublistView(r, at, at + len));
    } else {
      out.add(utf8.decode(Uint8List.sublistView(r, at, at + len), allowMalformed: true));
    }
    at += len;
  }
  return out;
}

int _hdr(int n) => n == 1 ? 100 : 0;

int _rank(Object? v) => v == null ? 0 : (v is num ? 1 : (v is String ? 2 : 3));

int _cmp(Object? a, Object? b) {
  final ra = _rank(a), rb = _rank(b);
  if (ra != rb) return ra.compareTo(rb);
  if (a is num && b is num) return a.compareTo(b);
  final x = a is String ? utf8.encode(a) : (a is Uint8List ? a : const <int>[]);
  final y = b is String ? utf8.encode(b) : (b is Uint8List ? b : const <int>[]);
  for (var i = 0; i < x.length && i < y.length; i++) {
    if (x[i] != y[i]) return x[i].compareTo(y[i]);
  }
  return x.length.compareTo(y.length);
}

/// Compares an index entry's first fields with [key]: 0 = the entry starts with the key.
int _cmpPrefix(List<Object?> rec, List<Object?> key) {
  for (var i = 0; i < key.length; i++) {
    if (i >= rec.length) return -1;
    final c = _cmp(rec[i], key[i]);
    if (c != 0) return c;
  }
  return 0;
}

/// The row with [rowid] in the table b-tree at [root], or null.
Future<List<Object?>?> _rowById(_Db d, int root, int rowid) async {
  var n = root;
  for (var depth = 0; depth < 40; depth++) {
    final p = await _page(d, n);
    final h = _hdr(n);
    final type = p[h];
    final cells = _u16(p, h + 3);
    if (type == 13) {
      for (var i = 0; i < cells; i++) {
        var o = _u16(p, h + 8 + 2 * i);
        final (size, a) = _varint(p, o);
        o += a;
        final (id, b) = _varint(p, o);
        if (id == rowid) return _record(await _payload(d, p, o + b, size, table: true));
      }
      return null;
    }
    if (type != 5) _bad("table page type $type");
    var next = _u32(p, h + 8);
    for (var i = 0; i < cells; i++) {
      final o = _u16(p, h + 12 + 2 * i);
      final (key, _) = _varint(p, o + 4);
      if (rowid <= key) {
        next = _u32(p, o);
        break;
      }
    }
    n = next;
  }
  _bad("table deeper than 40 pages");
}

/// The first index entry starting with [key] in the index b-tree at [root], or null.
Future<List<Object?>?> _indexFind(_Db d, int root, List<Object?> key) async {
  var n = root;
  for (var depth = 0; depth < 40; depth++) {
    final p = await _page(d, n);
    final h = _hdr(n);
    final type = p[h];
    final cells = _u16(p, h + 3);
    if (type == 10) {
      for (var i = 0; i < cells; i++) {
        final o = _u16(p, h + 8 + 2 * i);
        final (size, a) = _varint(p, o);
        final rec = _record(await _payload(d, p, o + a, size, table: false));
        final c = _cmpPrefix(rec, key);
        if (c == 0) return rec;
        if (c > 0) return null;
      }
      return null;
    }
    if (type != 2) _bad("index page type $type");
    var next = _u32(p, h + 8);
    for (var i = 0; i < cells; i++) {
      final o = _u16(p, h + 12 + 2 * i);
      final (size, a) = _varint(p, o + 4);
      final rec = _record(await _payload(d, p, o + 4 + a, size, table: false));
      final c = _cmpPrefix(rec, key);
      if (c == 0) return rec;
      if (c > 0) {
        next = _u32(p, o);
        break;
      }
    }
    n = next;
  }
  _bad("index deeper than 40 pages");
}

/// Every row of a (small) table, at most [max]: the schema and the metadata table.
Future<List<List<Object?>>> _scan(_Db d, int root, int max) async {
  final out = <List<Object?>>[];
  final todo = <int>[root];
  var visited = 0;
  while (todo.isNotEmpty) {
    if (++visited > 4096 || out.length > max) _bad("table too large to list");
    final n = todo.removeLast();
    final p = await _page(d, n);
    final h = _hdr(n);
    final type = p[h];
    final cells = _u16(p, h + 3);
    if (type == 13) {
      for (var i = 0; i < cells; i++) {
        var o = _u16(p, h + 8 + 2 * i);
        final (size, a) = _varint(p, o);
        o += a;
        final (_, b) = _varint(p, o);
        out.add(_record(await _payload(d, p, o + b, size, table: true)));
      }
    } else if (type == 5) {
      todo.add(_u32(p, h + 8));
      for (var i = cells - 1; i >= 0; i--) {
        todo.add(_u32(p, _u16(p, h + 12 + 2 * i)));
      }
    } else {
      _bad("table page type $type");
    }
  }
  return out;
}

String _unquote(String s) {
  var t = s.trim();
  if (t.length >= 2 && ("\"'`".contains(t[0]) || t[0] == "[")) t = t.substring(1, t.length - 1);
  return t.toLowerCase();
}

/// The items of the outermost parenthesised list in [sql], split at top-level commas.
List<String> _parenItems(String sql) {
  final a = sql.indexOf("(");
  final b = sql.lastIndexOf(")");
  if (a < 0 || b <= a) return const [];
  final out = <String>[];
  var depth = 0, from = a + 1;
  for (var i = a + 1; i < b; i++) {
    final c = sql[i];
    if (c == "(") depth++;
    if (c == ")") depth--;
    if (c == "," && depth == 0) {
      out.add(sql.substring(from, i).trim());
      from = i + 1;
    }
  }
  out.add(sql.substring(from, b).trim());
  return out;
}

const _constraints = {"primary", "unique", "check", "foreign", "constraint"};

/// Column names of a CREATE TABLE, in order, lower case.
List<String> sqlTableColumns(String sql) => [
      for (final it in _parenItems(sql))
        if (it.isNotEmpty && !_constraints.contains(it.split(RegExp(r"[\s(]")).first.toLowerCase()))
          _unquote(it.split(RegExp(r"\s+")).first)
    ];

/// Column names of a CREATE INDEX, in order, lower case (collation and order words dropped).
List<String> sqlIndexColumns(String sql) => [for (final it in _parenItems(sql)) _unquote(it.split(RegExp(r"\s+")).first)];

/// Columns of a table's n-th UNIQUE / PRIMARY KEY table constraint (`sqlite_autoindex_<t>_<n>`).
List<String> _autoIndexColumns(String tableSql, int nth) {
  var seen = 0;
  for (final it in _parenItems(tableSql)) {
    final w = it.toLowerCase();
    if (w.startsWith("unique") || w.startsWith("primary") || w.startsWith("constraint")) {
      if (!(w.contains("unique") || w.contains("primary key"))) continue;
      if (++seen == nth) return [for (final c in _parenItems(it)) _unquote(c.split(RegExp(r"\s+")).first)];
    }
  }
  return const [];
}

class _Schema {
  final Map<String, (String type, int root, String sql)> byName;
  final List<(String name, String table, int root, String sql)> indexes;
  _Schema(this.byName, this.indexes);
}

/// The root page of an index on [table] whose first columns are [cols], or null.
int? _indexOn(_Schema s, String table, List<String> cols) {
  for (final ix in s.indexes) {
    if (ix.$2 != table) continue;
    var have = ix.$4.isEmpty ? const <String>[] : sqlIndexColumns(ix.$4);
    if (ix.$4.isEmpty && ix.$1.startsWith("sqlite_autoindex_$table" "_")) {
      final nth = int.tryParse(ix.$1.substring("sqlite_autoindex_$table".length + 1)) ?? 0;
      have = _autoIndexColumns(s.byName[table]?.$3 ?? "", nth);
    }
    if (have.length >= cols.length && List.generate(cols.length, (i) => have[i] == cols[i]).every((x) => x)) return ix.$3;
  }
  return null;
}

Future<MapFile> _openMbtiles(ByteRead read, int size, Uint8List head) async {
  final h = head.length >= 100 ? head : await read(0, 100);
  if (h.length < 100) _bad("header cut short");
  var pageSize = _u16(h, 16);
  if (pageSize == 1) pageSize = 65536;
  if (pageSize < 512 || pageSize > 65536 || (pageSize & (pageSize - 1)) != 0) _bad("page size $pageSize");
  final usable = pageSize - h[20];
  if (usable < 480) _bad("usable page size");
  final enc = _u32(h, 56);
  if (enc != 0 && enc != 1) throw MapFileError(MapFileRefusal.unsupported, "text encoding $enc");
  final pages = size ~/ pageSize;
  if (pages < 1) _bad("no pages");
  final d = _Db(read, pageSize, usable, pages);
  final byName = <String, (String, int, String)>{};
  final indexes = <(String, String, int, String)>[];
  for (final r in await _scan(d, 1, 2000)) {
    if (r.length < 5) continue;
    final type = "${r[0]}", name = "${r[1]}".toLowerCase(), tbl = "${r[2]}".toLowerCase();
    final root = r[3] is int ? r[3] as int : 0;
    final sql = r[4] is String ? r[4] as String : "";
    if (type == "index") {
      indexes.add((name, tbl, root, sql));
    } else {
      byName[name] = (type, root, sql);
    }
  }
  final s = _Schema(byName, indexes);
  final meta = <String, String>{};
  final m = byName["metadata"];
  if (m != null && m.$1 == "table") {
    final cols = sqlTableColumns(m.$3);
    final ni = cols.indexOf("name"), vi = cols.indexOf("value");
    if (ni >= 0 && vi >= 0) {
      for (final r in await _scan(d, m.$2, 4000)) {
        if (r.length > ni && r.length > vi && r[ni] is String && r[vi] != null) meta["${r[ni]}".toLowerCase()] = "${r[vi]}";
      }
    }
  }
  final fmt = (meta["format"] ?? "").toLowerCase().trim();
  if (fmt == "pbf" || fmt == "mvt") throw const MapFileError(MapFileRefusal.vector, "vector tiles");
  if (fmt.isNotEmpty && !const {"png", "jpg", "jpeg", "webp"}.contains(fmt)) {
    throw MapFileError(MapFileRefusal.unsupported, "format $fmt");
  }
  const zxy = ["zoom_level", "tile_column", "tile_row"];
  final t = byName["tiles"];
  if (t == null) throw const MapFileError(MapFileRefusal.unsupported, "no tiles table or view");
  Future<Uint8List?> Function(int z, int x, int row) find;
  if (t.$1 == "table") {
    final cols = sqlTableColumns(t.$3);
    final dataCol = cols.indexOf("tile_data");
    if (dataCol < 0 || !zxy.every(cols.contains)) throw const MapFileError(MapFileRefusal.unsupported, "tiles table columns");
    final ix = _indexOn(s, "tiles", zxy);
    if (ix == null) throw const MapFileError(MapFileRefusal.noIndex, "tiles has no index");
    find = (z, x, row) async {
      final e = await _indexFind(d, ix, [z, x, row]);
      if (e == null) return null;
      final rowid = e.last;
      if (rowid is! int) _bad("index entry without a rowid");
      final r = await _rowById(d, t.$2, rowid);
      final v = r != null && r.length > dataCol ? r[dataCol] : null;
      return v is Uint8List ? v : null;
    };
  } else if (t.$1 == "view") {
    // the deduplicating layout (mbutil, many tools): map(z, x, row, tile_id) + images(tile_data, tile_id)
    final mp = byName["map"], im = byName["images"];
    if (mp == null || im == null || mp.$1 != "table" || im.$1 != "table") {
      throw const MapFileError(MapFileRefusal.unsupported, "tiles view without map and images");
    }
    final mc = sqlTableColumns(mp.$3), ic = sqlTableColumns(im.$3);
    final mId = mc.indexOf("tile_id"), iId = ic.indexOf("tile_id"), iData = ic.indexOf("tile_data");
    if (mId < 0 || iId < 0 || iData < 0 || !zxy.every(mc.contains)) {
      throw const MapFileError(MapFileRefusal.unsupported, "map or images columns");
    }
    final mix = _indexOn(s, "map", zxy), iix = _indexOn(s, "images", ["tile_id"]);
    if (mix == null || iix == null) throw const MapFileError(MapFileRefusal.noIndex, "map or images has no index");
    find = (z, x, row) async {
      final e = await _indexFind(d, mix, [z, x, row]);
      if (e == null || e.last is! int) return null;
      final mr = await _rowById(d, mp.$2, e.last as int);
      if (mr == null || mr.length <= mId) return null;
      final ie = await _indexFind(d, iix, [mr[mId]]);
      if (ie == null || ie.last is! int) return null;
      final ir = await _rowById(d, im.$2, ie.last as int);
      final v = ir != null && ir.length > iData ? ir[iData] : null;
      return v is Uint8List ? v : null;
    };
  } else {
    throw const MapFileError(MapFileRefusal.unsupported, "tiles is neither a table nor a view");
  }
  final minZ = int.tryParse(meta["minzoom"] ?? "") ?? 0, maxZ = int.tryParse(meta["maxzoom"] ?? "") ?? 22;
  final info = MapFileInfo("MBTiles", fmt == "jpeg" ? "jpg" : fmt, minZ.clamp(0, 30), maxZ.clamp(0, 30),
      boundsOf(meta["bounds"]), (meta["attribution"] ?? "").trim(), (meta["name"] ?? "").trim());
  return MapFile(info, (z, x, y) async {
    if (z < 0 || z > 30 || x < 0 || y < 0 || x >= (1 << z) || y >= (1 << z)) return null;
    final b = await find(z, x, tmsRow(z, y));
    if (b == null) return null;
    if (b.length > tileBytesMax) _bad("tile too large");
    final out = _unwrap(b);
    if (fmt.isEmpty && _isVectorBytes(out)) throw const MapFileError(MapFileRefusal.vector, "tile is not an image");
    return out;
  });
}

/// "w,s,e,n" in degrees (MBTiles "bounds"), or null when it is not four sane numbers.
List<double>? boundsOf(String? s) {
  if (s == null) return null;
  final p = s.split(",").map((x) => double.tryParse(x.trim())).toList();
  if (p.length != 4 || p.any((v) => v == null || !v.isFinite)) return null;
  final b = [for (final v in p) v!];
  if (b[0] < -180 || b[2] > 180 || b[1] < -90 || b[3] > 90 || b[0] >= b[2] || b[1] >= b[3]) return null;
  return b;
}

// ---------------------------------------------------------------- PMTiles v3

/// Tile id of z/x/y: every tile of the lower zooms, then the Hilbert index at zoom z.
int pmTileId(int z, int x, int y) {
  if (z < 0 || z > 26) throw RangeError("zoom $z");
  final n = 1 << z;
  if (x < 0 || y < 0 || x >= n || y >= n) throw RangeError("tile $z/$x/$y");
  final acc = ((1 << (2 * z)) - 1) ~/ 3;
  var d = 0;
  for (var s = n >> 1; s >= 1; s >>= 1) {
    final rx = (x & s) > 0 ? 1 : 0;
    final ry = (y & s) > 0 ? 1 : 0;
    d += s * s * ((3 * rx) ^ ry);
    if (ry == 0) {
      if (rx == 1) {
        x = n - 1 - x;
        y = n - 1 - y;
      }
      final t = x;
      x = y;
      y = t;
    }
  }
  return acc + d;
}

class PmEntry {
  final int tileId, offset, length, runLength;
  const PmEntry(this.tileId, this.offset, this.length, this.runLength);
}

int _pmVarint(Uint8List b, List<int> p) {
  var v = 0, mul = 1;
  for (var i = 0; i < 10; i++) {
    if (p[0] >= b.length) _bad("directory ends inside a number");
    final c = b[p[0]++];
    v += (c & 0x7f) * mul;
    if (c < 0x80) return v;
    mul *= 128;
  }
  _bad("directory number too long");
}

/// A decompressed directory -> entries in tile id order.
List<PmEntry> pmDirectory(Uint8List b) {
  final p = [0];
  final n = _pmVarint(b, p);
  if (n > b.length) _bad("directory entry count larger than the directory");
  final ids = List<int>.filled(n, 0), runs = List<int>.filled(n, 0), lens = List<int>.filled(n, 0), offs = List<int>.filled(n, 0);
  var id = 0;
  for (var i = 0; i < n; i++) {
    id += _pmVarint(b, p);
    ids[i] = id;
  }
  for (var i = 0; i < n; i++) {
    runs[i] = _pmVarint(b, p);
  }
  for (var i = 0; i < n; i++) {
    lens[i] = _pmVarint(b, p);
  }
  for (var i = 0; i < n; i++) {
    final v = _pmVarint(b, p);
    if (v == 0 && i == 0) _bad("first directory offset is relative");
    offs[i] = v == 0 ? offs[i - 1] + lens[i - 1] : v - 1;
  }
  return [for (var i = 0; i < n; i++) PmEntry(ids[i], offs[i], lens[i], runs[i])];
}

/// The entry that holds [tileId] (a run of tiles, or a leaf with runLength 0), or null.
PmEntry? pmFind(List<PmEntry> e, int tileId) {
  var lo = 0, hi = e.length - 1;
  while (lo <= hi) {
    final k = (lo + hi) >> 1;
    final c = tileId - e[k].tileId;
    if (c > 0) {
      lo = k + 1;
    } else if (c < 0) {
      hi = k - 1;
    } else {
      return e[k];
    }
  }
  if (hi >= 0) {
    final x = e[hi];
    if (x.runLength == 0 || tileId - x.tileId < x.runLength) return x;
  }
  return null;
}

int _u64le(Uint8List b, int o) => ByteData.sublistView(b, o, o + 8).getUint64(0, Endian.little);
int _i32le(Uint8List b, int o) => ByteData.sublistView(b, o, o + 4).getInt32(0, Endian.little);

Uint8List _inflateDir(Uint8List b, int kind) {
  if (kind == 0 || kind == 1) return b;
  if (kind != 2) throw MapFileError(MapFileRefusal.unsupported, "directory compression $kind");
  try {
    final out = gzip.decode(b);
    if (out.length > 64 * 1024 * 1024) _bad("directory too large");
    return Uint8List.fromList(out);
  } on MapFileError {
    rethrow;
  } catch (_) {
    _bad("directory does not inflate");
  }
}

Future<MapFile> _openPmtiles(ByteRead read, int size) async {
  final h = await read(0, 127);
  if (h.length < 127) _bad("header cut short");
  if (h[7] != 3) throw MapFileError(MapFileRefusal.unsupported, "PMTiles version ${h[7]}");
  final rootOff = _u64le(h, 8), rootLen = _u64le(h, 16), metaOff = _u64le(h, 24), metaLen = _u64le(h, 32);
  final leafOff = _u64le(h, 40), leafLen = _u64le(h, 48), dataOff = _u64le(h, 56), dataLen = _u64le(h, 64);
  bool inFile(int o, int l) => o >= 0 && l >= 0 && o + l <= size;
  if (!inFile(rootOff, rootLen) || !inFile(metaOff, metaLen) || !inFile(leafOff, leafLen) || !inFile(dataOff, dataLen)) {
    _bad("a section is outside the file");
  }
  if (rootLen > 16384 - 127 && rootOff + rootLen > 16384) _bad("root directory outside the first 16 KB");
  final internal = h[97], tileComp = h[98], tileType = h[99];
  if (tileType == 1) throw const MapFileError(MapFileRefusal.vector, "vector tiles");
  const fmts = {2: "png", 3: "jpg", 4: "webp", 5: "avif"};
  final fmt = fmts[tileType];
  if (fmt == null) throw MapFileError(MapFileRefusal.unsupported, "tile type $tileType");
  if (tileComp > 2) throw MapFileError(MapFileRefusal.unsupported, "tile compression $tileComp");
  final root = pmDirectory(_inflateDir(await read(rootOff, rootLen), internal));
  var attribution = "", name = "";
  if (metaLen > 0 && metaLen <= 1024 * 1024) {
    try {
      final j = jsonDecode(utf8.decode(_inflateDir(await read(metaOff, metaLen), internal), allowMalformed: true));
      if (j is Map) {
        if (j["attribution"] is String) attribution = (j["attribution"] as String).trim();
        if (j["name"] is String) name = (j["name"] as String).trim();
      }
    } catch (_) {
      // metadata is optional: a damaged one only loses the credit line
    }
  }
  final b = [_i32le(h, 102) / 1e7, _i32le(h, 106) / 1e7, _i32le(h, 110) / 1e7, _i32le(h, 114) / 1e7];
  final leaves = <int, List<PmEntry>>{};
  final info = MapFileInfo("PMTiles", fmt, h[100], h[101], boundsOf(b.join(",")), attribution, name);
  return MapFile(info, (z, x, y) async {
    if (z < 0 || z > 26 || x < 0 || y < 0 || x >= (1 << z) || y >= (1 << z)) return null;
    final id = pmTileId(z, x, y);
    var dir = root;
    for (var depth = 0; depth < 4; depth++) {
      final e = pmFind(dir, id);
      if (e == null) return null;
      if (e.runLength > 0) {
        if (e.length > tileBytesMax || !inFile(dataOff + e.offset, e.length) || e.offset + e.length > dataLen) _bad("tile outside the data");
        final t = await read(dataOff + e.offset, e.length);
        if (t.length != e.length) _bad("tile cut short");
        return _unwrap(t, gz: tileComp == 2);
      }
      var l = _lruGet(leaves, e.offset);
      if (l == null) {
        if (e.offset + e.length > leafLen || e.length > 16 * 1024 * 1024) _bad("leaf outside the leaf section");
        l = pmDirectory(_inflateDir(await read(leafOff + e.offset, e.length), internal));
        _lruSet(leaves, e.offset, l, leafCacheMax);
      }
      dir = l;
    }
    _bad("directories nested deeper than 3 leaves");
  });
}
