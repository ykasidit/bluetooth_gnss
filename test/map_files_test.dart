// WP19 offline maps: the MBTiles (SQLite) and PMTiles v3 readers over the fixtures written by
// Python's sqlite3 and the reference PMTiles writer (tool/make_map_fixtures.py). Every tile's
// bytes are "z/x/y|..." in screen (XYZ) numbering, so a wrong lookup or a missed TMS flip shows.
import 'dart:convert';
import 'dart:io';
import 'dart:math';
import 'dart:typed_data';

import 'package:bluetooth_gnss/map_files.dart';
import 'package:flutter_test/flutter_test.dart';

Uint8List fixture(String name) => File("test/fixtures/map/$name").readAsBytesSync();

ByteRead memRead(Uint8List b, {List<int>? log}) => (o, l) async {
      log?.add(l);
      if (o < 0 || o >= b.length) return Uint8List(0);
      return Uint8List.sublistView(b, o, min(o + l, b.length));
    };

Future<MapFile> open(Uint8List b, {List<int>? log}) => openMapFile(memRead(b, log: log), b.length);

String head(Uint8List? t) => t == null ? "null" : latin1.decode(t.sublist(0, t.indexOf(0x7c) + 1));

Future<void> expectAll(MapFile f, int zmax, Set<(int, int, int)> holes, {Uint8List? Function(int, int, int)? same}) async {
  for (var z = 0; z <= zmax; z++) {
    for (var x = 0; x < (1 << z); x++) {
      for (var y = 0; y < (1 << z); y++) {
        final t = await f.tile(z, x, y);
        if (holes.contains((z, x, y))) {
          expect(t, isNull, reason: "$z/$x/$y is a hole");
          continue;
        }
        final s = same?.call(z, x, y);
        if (s != null) {
          expect(t, s, reason: "$z/$x/$y shared image");
        } else {
          expect(head(t), "$z/$x/$y|", reason: "$z/$x/$y");
        }
      }
    }
  }
}

Future<MapFileRefusal> refusal(Future<Object?> f) async {
  try {
    await f;
  } on MapFileError catch (e) {
    return e.why;
  }
  fail("no refusal");
}

void main() {
  test('kind from the first bytes, TMS row flip, PMTiles ids', () {
    expect(mapFileKind(utf8.encode("SQLite format 3\u0000rest")), "mbtiles");
    expect(mapFileKind(utf8.encode("PMTiles\u0003")), "pmtiles");
    expect(mapFileKind(utf8.encode("SQLite format 2\u0000")), isNull);
    expect(mapFileKind(const []), isNull);
    expect(tmsRow(0, 0), 0);
    expect(tmsRow(3, 0), 7);
    expect(tmsRow(3, 7), 0);
    // the spec's examples: 0/0/0 = 0, 1/0/0 = 1, 1/0/1 = 2, 1/1/1 = 3, 1/1/0 = 4
    expect([pmTileId(0, 0, 0), pmTileId(1, 0, 0), pmTileId(1, 0, 1), pmTileId(1, 1, 1), pmTileId(1, 1, 0)], [0, 1, 2, 3, 4]);
    expect(pmTileId(2, 0, 0), 5);
    expect(() => pmTileId(1, 2, 0), throwsRangeError);
    expect(() => pmTileId(27, 0, 0), throwsRangeError);
  });

  test('SQL column lists from the schema', () {
    expect(sqlTableColumns("CREATE TABLE tiles (zoom_level integer, tile_column integer, tile_row integer, tile_data blob)"),
        ["zoom_level", "tile_column", "tile_row", "tile_data"]);
    expect(sqlTableColumns('CREATE TABLE "t" ("a" INT, [b] TEXT, c, UNIQUE (a, b), PRIMARY KEY(c))'), ["a", "b", "c"]);
    expect(sqlIndexColumns("CREATE UNIQUE INDEX i on tiles (zoom_level ASC, tile_column, tile_row COLLATE BINARY)"),
        ["zoom_level", "tile_column", "tile_row"]);
    expect(boundsOf("-180,-85,180,85"), [-180, -85, 180, 85]);
    expect(boundsOf("1,2,3"), isNull);
    expect(boundsOf("10,0,5,1"), isNull, reason: "west east of east");
    expect(boundsOf("a,b,c,d"), isNull);
  });

  test('MBTiles: every tile of a tiles table with an index, TMS rows flipped, overflow pages, metadata', () async {
    final f = await open(fixture("plain.mbtiles"));
    expect(f.info.kind, "MBTiles");
    expect(f.info.format, "png");
    expect(f.info.attribution, "Fixture credit");
    expect(f.info.maxZoom, 5);
    expect(f.info.bounds, [-180, -85, 180, 85]);
    await expectAll(f, 5, {(4, 3, 3)});
    final big = await f.tile(3, 2, 0);
    expect(big!.length, greaterThan(3000), reason: "premise: a tile on overflow pages");
    expect(await f.tile(6, 0, 0), isNull, reason: "beyond the file's zooms");
    expect(await f.tile(2, 4, 0), isNull, reason: "outside the zoom's grid");
    expect(await f.tile(-1, 0, 0), isNull);
  });

  test('MBTiles: a tile reads a few pages, not the file', () async {
    final log = <int>[];
    final b = fixture("plain.mbtiles");
    final f = await open(b, log: log);
    log.clear();
    await f.tile(5, 17, 9);
    final read = log.fold<int>(0, (a, n) => a + n);
    expect(read, lessThan(16 * 1024), reason: "read $read of ${b.length} bytes");
  });

  test('MBTiles: gzip tiles, the map/images view, a UNIQUE constraint autoindex', () async {
    await expectAll(await open(fixture("gzip.mbtiles")), 5, {(4, 3, 3)});
    final same = Uint8List.fromList(utf8.encode("same"));
    await expectAll(await open(fixture("deduped.mbtiles")), 5, {(4, 3, 3)}, same: (z, x, y) => z == 5 && x < 8 ? same : null);
    await expectAll(await open(fixture("autoindex.mbtiles")), 3, {});
  });

  test('MBTiles refused: vector tiles, no index, not a map file, cut short, garbage', () async {
    expect(await refusal(open(fixture("vector.mbtiles"))), MapFileRefusal.vector);
    expect(await refusal(open(fixture("noindex.mbtiles"))), MapFileRefusal.noIndex);
    expect(await refusal(open(Uint8List.fromList(utf8.encode("<gpx></gpx>" * 20)))), MapFileRefusal.notMapFile);
    expect(await refusal(open(Uint8List(0))), MapFileRefusal.notMapFile);
    final b = fixture("plain.mbtiles");
    expect(await refusal(open(Uint8List.sublistView(b, 0, 600))), MapFileRefusal.corrupt);
    final badPage = Uint8List.fromList(b)..setRange(16, 18, [0x03, 0x00]);
    expect(await refusal(open(badPage)), MapFileRefusal.corrupt, reason: "page size 768 is not a power of two");
    final utf16 = Uint8List.fromList(b)..setRange(56, 60, [0, 0, 0, 2]);
    expect(await refusal(open(utf16)), MapFileRefusal.unsupported);
  });

  test('MBTiles: a file cut after it was opened throws corrupt for the tiles past the cut', () async {
    final b = fixture("plain.mbtiles");
    var cut = b.length;
    final f = await openMapFile((o, l) async => Uint8List.sublistView(b, min(o, cut), min(o + l, cut)), b.length);
    cut = 20 * 1024;
    var refused = 0;
    for (var x = 0; x < 32; x++) {
      try {
        await f.tile(5, x, 3);
      } on MapFileError catch (e) {
        expect(e.why, MapFileRefusal.corrupt);
        refused++;
      }
    }
    expect(refused, greaterThan(0));
  });

  test('PMTiles: every tile through leaf directories, runs of one shared tile, holes, metadata', () async {
    final f = await open(fixture("leaves.pmtiles"));
    expect(f.info.kind, "PMTiles");
    expect(f.info.format, "png");
    expect(f.info.attribution, "PM fixture credit");
    expect(f.info.maxZoom, 6);
    await expectAll(f, 6, {(6, 10, 10)});
    expect(await f.tile(7, 0, 0), isNull);
  });

  test('PMTiles: gzip-compressed tiles are unwrapped', () async {
    await expectAll(await open(fixture("small_gzip.pmtiles")), 4, {});
  });

  test('PMTiles refused: vector, other version, section outside the file, relative first offset', () async {
    expect(await refusal(open(fixture("vector.pmtiles"))), MapFileRefusal.vector);
    final b = fixture("leaves.pmtiles");
    expect(await refusal(open(Uint8List.fromList(b)..[7] = 2)), MapFileRefusal.unsupported);
    final far = Uint8List.fromList(b);
    ByteData.sublistView(far).setUint64(56, b.length + 10, Endian.little);
    expect(await refusal(open(far)), MapFileRefusal.corrupt);
    expect(await refusal(open(Uint8List.sublistView(b, 0, 100))), MapFileRefusal.corrupt);
    final brotli = Uint8List.fromList(b)..[97] = 3;
    expect(await refusal(open(brotli)), MapFileRefusal.unsupported);
    // a directory whose first offset is "the one before plus its length"
    expect(() => pmDirectory(Uint8List.fromList([1, 0, 1, 4, 0])), throwsA(isA<MapFileError>()));
    expect(() => pmDirectory(Uint8List.fromList([200, 1])), throwsA(isA<MapFileError>()), reason: "count larger than the bytes");
    expect(() => pmDirectory(Uint8List.fromList([2, 1])), throwsA(isA<MapFileError>()), reason: "ends inside");
  });

  test('pmFind: exact, inside a run, past a run, a leaf covers what follows', () {
    const e = [PmEntry(0, 0, 10, 1), PmEntry(5, 10, 10, 3), PmEntry(20, 0, 50, 0)];
    expect(pmFind(e, 0)!.tileId, 0);
    expect(pmFind(e, 1), isNull);
    expect(pmFind(e, 7)!.tileId, 5);
    expect(pmFind(e, 8), isNull);
    expect(pmFind(e, 99)!.tileId, 20);
  });

  // a damaged file must end in "corrupt" or a wrong image, never in a crash of another kind or a hang
  test('damaged files: 400 random byte changes each never throw anything but MapFileError', () async {
    final rng = Random(7);
    for (final name in ["plain.mbtiles", "deduped.mbtiles", "leaves.pmtiles", "small_gzip.pmtiles"]) {
      final orig = fixture(name);
      var errors = 0, opened = 0;
      for (var i = 0; i < 400; i++) {
        final b = Uint8List.fromList(orig);
        for (var k = 0; k < 1 + rng.nextInt(8); k++) {
          b[rng.nextInt(name.endsWith("pmtiles") ? min(b.length, 20000) : b.length)] = rng.nextInt(256);
        }
        MapFile? f;
        try {
          f = await open(b);
          opened++;
        } on MapFileError {
          errors++;
        }
        try {
          for (var t = 0; t < 6; t++) {
            final z = rng.nextInt(6);
            await f?.tile(z, rng.nextInt(1 << z), rng.nextInt(1 << z));
          }
        } on MapFileError {
          // a damaged page under one tile: that tile is refused
        }
      }
      expect(opened + errors, 400);
      expect(opened, greaterThan(0), reason: name);
    }
  });
}
