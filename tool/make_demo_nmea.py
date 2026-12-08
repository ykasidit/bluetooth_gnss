#!/usr/bin/env python3
# Writes assets/demo/demo_track.nmea: the DEMO source's bundled file. Synthetic, made by this
# script (no receiver recorded it): a 200 m circle at the Greenwich meridian, 1 Hz, 10 minutes,
# RMC + GGA + GSA + GSV. The app replays it in a loop and labels it DEMO everywhere.
import math
import os
import sys

LAT0, LON0 = 51.477800, -0.001500
R = 200.0
EPOCHS = 600


def cks(body):
    c = 0
    for ch in body:
        c ^= ord(ch)
    return "$%s*%02X\r\n" % (body, c)


def dm(v, lat):
    a = abs(v)
    d = int(a)
    m = (a - d) * 60
    if lat:
        return "%02d%09.6f" % (d, m), "N" if v >= 0 else "S"
    return "%03d%09.6f" % (d, m), "E" if v >= 0 else "W"


def main(out):
    sats = [(5, 62, 45, 44), (12, 40, 120, 41), (15, 25, 200, 37), (18, 55, 300, 43),
            (20, 15, 30, 33), (24, 33, 250, 39), (25, 70, 160, 46), (29, 10, 90, 30)]
    lines = ["# DEMO track for Bluetooth GNSS, synthetic (tool/make_demo_nmea.py), not recorded by a receiver\r\n"]
    w = 2 * math.pi / EPOCHS
    speed = R * w
    for i in range(EPOCHS):
        a = w * i
        lat = LAT0 + (R * math.cos(a)) / 111320.0
        lon = LON0 + (R * math.sin(a)) / (111320.0 * math.cos(math.radians(LAT0)))
        course = (math.degrees(a) + 90.0) % 360.0
        t = "%02d%02d%02d.00" % (12 + i // 3600, (i // 60) % 60, i % 60)
        la, ns = dm(lat, True)
        lo, ew = dm(lon, False)
        lines.append(cks("GPRMC,%s,A,%s,%s,%s,%s,%.2f,%.1f,010126,,,A" % (t, la, ns, lo, ew, speed / 0.514444, course)))
        lines.append(cks("GPGGA,%s,%s,%s,%s,%s,1,08,0.9,45.0,M,45.4,M,," % (t, la, ns, lo, ew)))
        lines.append(cks("GPGSA,A,3,%s,,,,,1.6,0.9,1.3" % ",".join("%02d" % s[0] for s in sats)))
        for k in range(2):
            part = sats[k * 4:(k + 1) * 4]
            lines.append(cks("GPGSV,2,%d,08,%s" % (k + 1, ",".join("%02d,%02d,%03d,%02d" % s for s in part))))
    os.makedirs(os.path.dirname(out), exist_ok=True)
    with open(out, "w", newline="") as f:
        f.write("".join(lines))


if __name__ == "__main__":
    main(sys.argv[1] if len(sys.argv) > 1 else "assets/demo/demo_track.nmea")
