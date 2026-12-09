package com.clearevo.libbluetooth_gnss_service;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

// Experimental features (Dec 2026, WP13), pure: what the developer has not confirmed on a real
// device ships behind Settings > Experimental features, off by default. The same registry as
// lib/experimental.dart (test/experimental_test.dart compares them). Promoting a feature out of
// experimental = set its tested flag to true in both. built=false entries are reserved names.
// The switches are stored by experimental_store (the app sends them with set_experimental).
public final class experimental {
    private experimental() {
    }

    static final class feature {
        final String id, name, why;
        final boolean tested, built;

        feature(String id, String name, String why, boolean tested, boolean built) {
            this.id = id;
            this.name = name;
            this.why = why;
            this.tested = tested;
            this.built = built;
        }
    }

    public static final String BLE = "ble";
    public static final String USB = "usb";
    public static final String TCP = "tcp";
    public static final String UBLOX_BASE = "ublox_base";
    public static final String SEPTENTRIO = "septentrio";

    // one entry per line: the parity test reads this list and lib/experimental.dart's expFeatures
    static final feature[] FEATURES = {
        new feature("ble", "Bluetooth LE receivers", "Not yet tested by the developer with a real Bluetooth LE receiver: the scan, the connection, the receiver battery level and Qstarz receivers (they connect over Bluetooth LE).", false, true),
        new feature("usb", "USB receivers", "Not yet tested by the developer with a real USB receiver: standard CDC devices and the FTDI, CP210x, PL2303 and CH34x chips.", false, true),
        new feature("tcp", "Network (TCP) receivers", "Not yet tested by the developer with a real receiver or bridge that sends NMEA over a network.", false, true),
        new feature("ublox", "u-blox receiver settings", "Sends configuration commands to a u-blox receiver. Not yet tested by the developer on a real u-blox receiver.", false, true),
        new feature("racebox", "RaceBox receivers", "Planned, not built yet.", false, false),
        new feature("usb_radio", "Corrections from a USB serial radio", "Planned, not built yet.", false, false),
        new feature("serial_port", "Device serial ports", "Planned, not built yet.", false, false),
        new feature("out_udp_bt", "UDP and Bluetooth output", "Sends the receiver's NMEA sentences over UDP, and to a device that connects to this phone over Bluetooth (serial port). Not yet tested by the developer with real devices.", false, true),
        new feature("ntrip_server", "NTRIP server and local caster", "Sends the receiver's RTCM corrections to an NTRIP caster, or serves them to NTRIP clients from this phone. Not yet tested by the developer with a real base receiver or caster.", false, true),
        new feature("ublox_base", "u-blox base station setup", "Survey-in, a fixed base position, RTCM output, raw data (RAWX / SFRBX) and reading settings back on a u-blox receiver. Not yet tested by the developer on a real u-blox receiver.", false, true),
        new feature("septentrio", "Septentrio receiver setup", "Sends setup commands (rover, NMEA output, corrections input, RTCM output, base) to a Septentrio receiver. Not yet tested by the developer on a real Septentrio receiver.", false, true),
    };

    static feature find(String id) {
        if (id == null)
            return null;
        for (feature f : FEATURES)
            if (f.id.equals(id))
                return f;
        return null;
    }

    // not in the registry or confirmed: always; else only with the master and its own switch on
    public static boolean allowed(String id, boolean on, Set<String> ids) {
        final feature f = find(id);
        if (f == null || f.tested)
            return true;
        return on && ids != null && ids.contains(id);
    }

    // the experimental feature a receiver link needs, or null (Bluetooth Classic, DEMO)
    public static String feature_of(String source, boolean ble) {
        if (bluetooth_gnss_service.SOURCE_USB.equals(source))
            return USB;
        if (bluetooth_gnss_service.SOURCE_TCP.equals(source))
            return TCP;
        if (bluetooth_gnss_service.SOURCE_BT.equals(source) && ble)
            return BLE;
        return null;
    }

    // shown on screen as the end reason and in the notification; Dart has the same words
    public static String refusal_text(String id) {
        final feature f = find(id);
        return "Not connected: this receiver needs an experimental feature that is turned off (" + (f == null ? id : f.name)
                + "). Turn it on in Settings > Experimental features.";
    }

    // the stored list: known, built ids only (anything else is dropped)
    public static Set<String> parse_ids(String csv) {
        final Set<String> out = new LinkedHashSet<>();
        if (csv == null)
            return out;
        for (String s : csv.split(",")) {
            final feature f = find(s.trim());
            if (f != null && f.built)
                out.add(f.id);
        }
        return Collections.unmodifiableSet(out);
    }

    public static String ids_text(Set<String> ids) {
        return ids == null || ids.isEmpty() ? "none" : String.join(",", ids);
    }
}
