#!/usr/bin/env python3
# A simulated GNSS receiver for the Android emulator: a virtual Bluetooth Classic device (Google's Bumble) on the
# emulator's own virtual radio (netsim), with a serial port service that sends NMEA once a second. The app on the
# emulated phone pairs with it and connects as to a real one: nothing in the app knows it is simulated.
# Usage: receiver.py [transport]   control: one word a line on 127.0.0.1:7788: off | on | nofix | fix | pos
import asyncio
import json
import math
import sys
import time

from bumble import hci
from bumble.core import InvalidStateError, UUID
from bumble.device import Device, DeviceConfiguration
from bumble.rfcomm import Server, make_service_sdp_records
from bumble.transport import open_transport

NAME = "Test GNSS receiver"
LAT0, LON0, R, PERIOD_S = 51.477800, -0.001500, 200.0, 600.0


def sentence(body):
    c = 0
    for ch in body:
        c ^= ord(ch)
    return "$%s*%02X\r\n" % (body, c)


def dm(v, width, pos, neg):
    a = abs(v)
    d = int(a)
    return "%0*d%09.6f,%s" % (width, d, (a - d) * 60, pos if v >= 0 else neg)


def position(t):
    a = 2 * math.pi * (t % PERIOD_S) / PERIOD_S
    return (LAT0 + R * math.cos(a) / 111320.0,
            LON0 + R * math.sin(a) / (111320.0 * math.cos(math.radians(LAT0))),
            (math.degrees(a) + 90.0) % 360.0)


def epoch(t, fix):
    u = time.gmtime(t)
    hms, dmy = time.strftime("%H%M%S.00", u), time.strftime("%d%m%y", u)
    if not fix:
        return sentence("GPRMC,%s,V,,,,,,,%s,,,N" % (hms, dmy)) + sentence("GPGGA,%s,,,,,0,00,99.9,,M,,M,," % hms)
    lat, lon, course = position(t)
    ll = dm(lat, 2, "N", "S") + "," + dm(lon, 3, "E", "W")
    sats = [(5, 62, 45, 44), (12, 40, 120, 41), (15, 25, 200, 37), (18, 55, 300, 43)]
    kn = 2 * math.pi * R / PERIOD_S / 0.514444
    return (sentence("GPRMC,%s,A,%s,%.2f,%.1f,%s,,,A" % (hms, ll, kn, course, dmy))
            + sentence("GPGGA,%s,%s,1,04,0.9,45.0,M,45.4,M,," % (hms, ll))
            + sentence("GPGSA,A,3,05,12,15,18,,,,,,,,,1.6,0.9,1.3")
            + sentence("GPGSV,1,1,04," + ",".join("%02d,%02d,%03d,%02d" % s for s in sats)))


async def main():
    s = {"dlc": None, "fix": True, "on": True, "links": 0, "sent": 0, "conns": set()}
    async with await open_transport(sys.argv[1] if len(sys.argv) > 1 else "android-netsim") as (src, sink):
        cfg = DeviceConfiguration(name=NAME, address=hci.Address("F4:F5:F6:F7:F8:F9"), class_of_device=0x1F00,
                                  classic_enabled=True, le_enabled=False)
        dev = Device.from_config_with_hci(cfg, src, sink)

        def opened(dlc):
            s["dlc"] = dlc
            s["links"] += 1
            print("serial link %d open" % s["links"], flush=True)
            dlc.sink = lambda data: print("from the app: %d bytes" % len(data), flush=True)

        def connected(c):
            s["conns"].add(c)
            print("connected", c.peer_address, flush=True)

            def gone(reason):
                s["conns"].discard(c)
                s["dlc"] = None
                print("disconnected, reason", reason, flush=True)
            c.on("disconnection", gone)

        dev.on("connection", connected)
        channel = Server(dev).listen(opened)
        dev.sdp_service_records = {0x00010001: make_service_sdp_records(
            0x00010001, channel, UUID("00001101-0000-1000-8000-00805F9B34FB"))}
        await dev.power_on()
        await dev.set_discoverable(True)
        await dev.set_connectable(True)
        print("ready: %s %s channel %d" % (NAME, dev.public_address, channel), flush=True)

        async def control(reader, writer):
            word = (await reader.readline()).decode().strip()
            if word in ("off", "on"):
                s["on"] = word == "on"
                await dev.set_discoverable(s["on"])
                await dev.set_connectable(s["on"])
                if not s["on"]:
                    for c in list(s["conns"]):
                        await c.disconnect()
            elif word in ("fix", "nofix"):
                s["fix"] = word == "fix"
            lat, lon, _ = position(time.time())
            writer.write((json.dumps({"lat": lat, "lon": lon, "links": s["links"], "sent": s["sent"],
                                      "open": s["dlc"] is not None}) + "\n").encode())
            await writer.drain()
            writer.close()

        await asyncio.start_server(control, "127.0.0.1", 7788)
        while True:
            await asyncio.sleep(1 - time.time() % 1)
            if s["dlc"] is not None:
                try:
                    s["dlc"].write(epoch(int(time.time()), s["fix"]).encode())
                    s["sent"] += 1
                except InvalidStateError:  # the phone closed the channel, its link is still on its way down
                    s["dlc"] = None
                    print("serial link closed by the phone", flush=True)


asyncio.run(main())
