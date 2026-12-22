package com.clearevo.bluetooth_gnss;

import java.io.File;

/** What the Flutter builds left in the cache folder and no screen uses any more: up to 1 GB of map tiles, shared copies. */
public class old_caches {
    static final String[] DIRS = {"fm_cache", "share_plus"};

    /** Removes them (file IO: not on the main thread); how many of the folders were there. */
    public static int remove(File cache) {
        int n = 0;
        for (String d : DIRS) {
            final File f = new File(cache, d);
            if (!f.isDirectory())
                continue;
            n++;
            delete(f);
        }
        return n;
    }

    static void delete(File f) {
        final File[] l = java.nio.file.Files.isSymbolicLink(f.toPath()) ? null : f.listFiles();
        if (l != null)
            for (File c : l)
                delete(c);
        if (!f.delete())
            f.deleteOnExit(); // the next start tries again
    }
}
