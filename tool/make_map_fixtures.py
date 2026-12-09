"""Writes the offline-map fixtures for test/map_files_test.dart (WP19).

  python3 tool/make_map_fixtures.py      (needs: pip install pmtiles; sqlite3 is in Python)

Every tile's bytes are "z/x/y|" (x/y in XYZ, top-left origin) plus pseudo-random padding, so a
wrong lookup or a missed TMS flip shows. MBTiles files use 1024-byte pages so the tile table and
its index need interior pages and the larger tiles overflow pages. PMTiles files are written by
the reference writer, out of order, so the directory needs leaf directories.
"""

import gzip
import os
import random
import sqlite3
import struct
import zlib

from pmtiles.tile import Compression, TileType, zxy_to_tileid
from pmtiles.writer import Writer

OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "test", "fixtures", "map")


def body(rng, z, x, y):
    b = f"{z}/{x}/{y}|".encode()
    if z == 3 and y == 0:
        return b + bytes(rng.randrange(256) for _ in range(3000))  # overflow pages
    return b + b"." * rng.randrange(0, 12)


def tiles(zmax, holes=()):
    rng = random.Random(1)
    out = {}
    for z in range(zmax + 1):
        for x in range(2**z):
            for y in range(2**z):
                if (z, x, y) in holes:
                    continue
                out[(z, x, y)] = body(rng, z, x, y)
    return out


def fresh(name):
    p = os.path.join(OUT, name)
    if os.path.exists(p):
        os.remove(p)
    db = sqlite3.connect(p)
    db.execute("PRAGMA page_size=1024")
    db.execute("PRAGMA journal_mode=DELETE")
    return db


def meta(db, fmt="png"):
    db.execute("CREATE TABLE metadata (name text, value text)")
    rows = [("name", "fixture"), ("format", fmt), ("minzoom", "0"), ("maxzoom", "5"),
            ("bounds", "-180,-85,180,85"), ("attribution", "Fixture credit")]
    db.executemany("INSERT INTO metadata VALUES (?,?)", rows)


def tms(z, y):
    return 2**z - 1 - y


def plain(name, gz=False, index=True, fmt="png"):
    db = fresh(name)
    meta(db, fmt)
    db.execute("CREATE TABLE tiles (zoom_level integer, tile_column integer, tile_row integer, tile_data blob)")
    if index:
        db.execute("CREATE UNIQUE INDEX tile_index on tiles (zoom_level, tile_column, tile_row)")
    items = sorted(tiles(5, holes={(4, 3, 3)}).items())
    random.Random(3).shuffle(items)
    for (z, x, y), b in items:
        db.execute("INSERT INTO tiles VALUES (?,?,?,?)", (z, x, tms(z, y), gzip.compress(b, mtime=0) if gz else b))
    db.commit()
    db.close()


def deduped(name):
    # the mbutil layout: map + images tables and a tiles view
    db = fresh(name)
    meta(db)
    db.execute("CREATE TABLE map (zoom_level INTEGER, tile_column INTEGER, tile_row INTEGER, tile_id TEXT)")
    db.execute("CREATE TABLE images (tile_data blob, tile_id text)")
    db.execute("CREATE UNIQUE INDEX map_index ON map (zoom_level, tile_column, tile_row)")
    db.execute("CREATE UNIQUE INDEX images_id ON images (tile_id)")
    db.execute("CREATE VIEW tiles AS SELECT map.zoom_level AS zoom_level, map.tile_column AS tile_column, "
               "map.tile_row AS tile_row, images.tile_data AS tile_data FROM map JOIN images ON images.tile_id = map.tile_id")
    seen = {}
    for (z, x, y), b in tiles(5, holes={(4, 3, 3)}).items():
        if z == 5 and x < 8:
            b = b"same"  # one image shared by many tiles
        tid = seen.get(b)
        if tid is None:
            tid = f"id{len(seen):05d}"
            seen[b] = tid
            db.execute("INSERT INTO images VALUES (?,?)", (b, tid))
        db.execute("INSERT INTO map VALUES (?,?,?,?)", (z, x, tms(z, y), tid))
    db.commit()
    db.close()


def autoindex(name):
    db = fresh(name)
    meta(db)
    db.execute("CREATE TABLE tiles (zoom_level integer, tile_column integer, tile_row integer, tile_data blob, "
               "UNIQUE (zoom_level, tile_column, tile_row))")
    for (z, x, y), b in tiles(3).items():
        db.execute("INSERT INTO tiles VALUES (?,?,?,?)", (z, x, tms(z, y), b))
    db.commit()
    db.close()


def pm(name, tile_type=TileType.PNG, gz_tiles=False, zmax=7):
    rng = random.Random(2)
    t = {}
    for (z, x, y), b in tiles(zmax, holes={(6, 10, 10)}).items():
        if z == 7 and x < 64 and y < 64:
            b = b"same"
        t[zxy_to_tileid(z, x, y)] = gzip.compress(b, mtime=0) if gz_tiles else b
    with open(os.path.join(OUT, name), "wb") as f:
        w = Writer(f)
        order = sorted(t)
        rng.shuffle(order)
        for tid in order:
            w.write_tile(tid, t[tid])
        w.finalize(
            {"tile_type": tile_type, "tile_compression": Compression.GZIP if gz_tiles else Compression.NONE,
             "min_zoom": 0, "max_zoom": zmax, "min_lon_e7": -1800000000, "min_lat_e7": -850000000,
             "max_lon_e7": 1800000000, "max_lat_e7": 850000000, "center_zoom": 0, "center_lon_e7": 0, "center_lat_e7": 0},
            {"attribution": "PM fixture credit", "name": "fixture"})


def png(rgb, size=4):
    """A real size x size RGB PNG of one colour (for the widget test that decodes tiles)."""
    def chunk(kind, data):
        c = kind + data
        return struct.pack(">I", len(data)) + c + struct.pack(">I", zlib.crc32(c) & 0xFFFFFFFF)
    raw = b"".join(b"\0" + bytes(rgb) * size for _ in range(size))
    ihdr = struct.pack(">IIBBBBB", size, size, 8, 2, 0, 0, 0)
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", ihdr) + chunk(b"IDAT", zlib.compress(raw, 9)) + chunk(b"IEND", b"")


def images(name):
    db = fresh(name)
    meta(db)
    db.execute("UPDATE metadata SET value='2' WHERE name='maxzoom'")
    db.execute("UPDATE metadata SET value='<a href=\"https://example.org\">&copy; Fixture imagery</a>' WHERE name='attribution'")
    db.execute("CREATE TABLE tiles (zoom_level integer, tile_column integer, tile_row integer, tile_data blob)")
    db.execute("CREATE UNIQUE INDEX tile_index on tiles (zoom_level, tile_column, tile_row)")
    for z in range(3):
        for x in range(2**z):
            for y in range(2**z):
                db.execute("INSERT INTO tiles VALUES (?,?,?,?)", (z, x, tms(z, y), png((40 * x, 40 * y, 60 * z))))
    db.commit()
    db.close()


os.makedirs(OUT, exist_ok=True)
images("png.mbtiles")
plain("plain.mbtiles")
plain("gzip.mbtiles", gz=True)
plain("noindex.mbtiles", index=False)
plain("vector.mbtiles", fmt="pbf")
deduped("deduped.mbtiles")
autoindex("autoindex.mbtiles")
pm("leaves.pmtiles", zmax=6)
pm("small_gzip.pmtiles", gz_tiles=True, zmax=4)
pm("vector.pmtiles", tile_type=TileType.MVT, zmax=2)
