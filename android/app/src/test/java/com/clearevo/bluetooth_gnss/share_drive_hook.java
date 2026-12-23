package com.clearevo.bluetooth_gnss;

import java.io.File;
import java.util.Map;

/** Test access to share_sender for test_share_live_drive (another package). */
public final class share_drive_hook {
    private share_drive_hook() {
    }

    public static void start(File dir, String host, int port, String name, Map<String, String> look) {
        share_sender.test_host = host;
        share_sender.test_port = port;
        share_sender.look = () -> look;
        share_store.update(dir, (s) -> share_store.with_consent(s, true));
        if (!share_sender.STARTED.equals(share_sender.start(dir, name)))
            throw new IllegalStateException("the share did not start");
    }

    public static String status(File dir) {
        return share_sender.status(dir).toString();
    }

    public static boolean end() throws InterruptedException {
        share_sender.stop("test end");
        final boolean ok = share_sender.await_end(5000);
        share_sender.test_host = null;
        return ok;
    }
}
