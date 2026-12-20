package com.clearevo.bluetooth_gnss;

import org.jspecify.annotations.Nullable;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Set;

/**
 * The web screen's file calls over one folder (docs/web_pages.md "Shell services"): plain java.io on
 * a folder the caller resolved, so the JVM tests run them on a temp folder. Every call answers an
 * outcome (a value, or an error code from shell_logic); nothing here logs a name or a path.
 */
final class shell_files {
    private shell_files() {
    }

    /** One call's answer: `code` null = success with `value`. */
    static final class outcome {
        final @Nullable String code;
        final @Nullable String message;
        final @Nullable Object value;

        private outcome(@Nullable String code, @Nullable String message, @Nullable Object value) {
            this.code = code;
            this.message = message;
            this.value = value;
        }

        static outcome ok(@Nullable Object v) {
            return new outcome(null, null, v);
        }

        static outcome err(String code, @Nullable String message) {
            return new outcome(code, message, null);
        }
    }

    /** A refusal inside a call, turned into its outcome by the caller. */
    static final class refused extends Exception {
        final String code;

        refused(String code, String message) {
            super(message);
            this.code = code;
        }
    }

    /**
     * The file `name` names in `root`: the name checked, then its canonical path must sit directly
     * in the root's (a link that leads elsewhere is refused like "../x").
     */
    static File resolve(File root, @Nullable Object name) throws refused, IOException {
        final String why = shell_logic.name_error(name);
        if (why != null)
            throw new refused(shell_logic.E_BAD_NAME, why);
        final File f = new File(root, (String) name);
        try {
            f.toPath(); // a name the file system's encoding cannot hold (Android is UTF-8: never there)
        } catch (java.nio.file.InvalidPathException e) {
            throw new refused(shell_logic.E_BAD_NAME, "encoding");
        }
        final File parent = f.getCanonicalFile().getParentFile();
        if (parent == null || !parent.equals(root.getCanonicalFile()))
            throw new refused(shell_logic.E_BAD_NAME, "outside");
        return f;
    }

    /** [{name, bytes, mtime_ms}] of the regular files whose names a page can use, by name; a missing folder is empty. */
    static outcome list(File root) {
        final File[] fs = root.listFiles();
        final ArrayList<HashMap<String, Object>> l = new ArrayList<>();
        if (fs == null)
            return outcome.ok(l);
        Arrays.sort(fs, (a, b) -> a.getName().compareTo(b.getName()));
        for (File f : fs) {
            if (l.size() >= shell_logic.LIST_MAX)
                break;
            if (!f.isFile() || shell_logic.name_error(f.getName()) != null)
                continue;
            final HashMap<String, Object> m = new HashMap<>();
            m.put("name", f.getName());
            m.put("bytes", f.length());
            m.put("mtime_ms", f.lastModified());
            l.add(m);
        }
        return outcome.ok(l);
    }

    /** {b64, total}: up to `len` bytes from `offset` (READ_MAX at most), "" past the end. */
    static outcome read(File root, @Nullable Object name, @Nullable Object offset, @Nullable Object len) {
        final long off = shell_logic.count_of(offset), n = shell_logic.count_of(len);
        if (off < 0 || n < 0 || n > shell_logic.READ_MAX)
            return outcome.err(shell_logic.E_BAD_ARGS, off < 0 ? "offset" : "len");
        try {
            final File f = resolve(root, name);
            if (!f.isFile())
                return outcome.err(shell_logic.E_NOT_FOUND, "no_file");
            try (RandomAccessFile r = new RandomAccessFile(f, "r")) {
                final long total = r.length();
                final byte[] buf = new byte[shell_logic.read_len(off, n, total)];
                if (buf.length > 0) {
                    r.seek(off);
                    r.readFully(buf);
                }
                final HashMap<String, Object> m = new HashMap<>();
                m.put("b64", Base64.getEncoder().encodeToString(buf));
                m.put("total", total);
                return outcome.ok(m);
            }
        } catch (refused e) {
            return outcome.err(e.code, e.getMessage());
        } catch (IOException e) {
            return outcome.err(shell_logic.E_IO, e.getClass().getSimpleName());
        }
    }

    /** {bytes}: the file's size after the write; the folder is made when missing. */
    static outcome write(File root, @Nullable Object name, @Nullable Object b64, @Nullable Object append) {
        if (!(b64 instanceof String))
            return outcome.err(shell_logic.E_BAD_ARGS, "b64");
        if (append != null && !(append instanceof Boolean))
            return outcome.err(shell_logic.E_BAD_ARGS, "append");
        final boolean app = Boolean.TRUE.equals(append);
        final byte[] data;
        try {
            data = Base64.getDecoder().decode((String) b64);
        } catch (IllegalArgumentException e) {
            return outcome.err(shell_logic.E_BAD_ARGS, "b64");
        }
        try {
            if (!root.isDirectory() && !root.mkdirs() && !root.isDirectory())
                return outcome.err(shell_logic.E_IO, "no_folder");
            final File f = resolve(root, name);
            if (f.isDirectory())
                return outcome.err(shell_logic.E_EXISTS, "a_folder");
            final long after = shell_logic.size_after(f.isFile() ? f.length() : 0, data.length, app);
            if (after < 0)
                return outcome.err(shell_logic.E_TOO_BIG, "over_64_mib");
            try (FileOutputStream o = new FileOutputStream(f, app)) {
                o.write(data);
            }
            final HashMap<String, Object> m = new HashMap<>();
            m.put("bytes", f.length());
            return outcome.ok(m);
        } catch (refused e) {
            return outcome.err(e.code, e.getMessage());
        } catch (IOException e) {
            return outcome.err(shell_logic.E_IO, e.getClass().getSimpleName());
        }
    }

    /** true; a file being written (`busy`) is refused. */
    static outcome delete(File root, @Nullable Object name, Set<String> busy) {
        try {
            final File f = resolve(root, name);
            if (busy.contains(f.getName()))
                return outcome.err(shell_logic.E_FILE_OPEN, "being_written");
            if (!f.isFile())
                return outcome.err(shell_logic.E_NOT_FOUND, "no_file");
            if (!f.delete())
                return outcome.err(shell_logic.E_IO, "delete");
            return outcome.ok(true);
        } catch (refused e) {
            return outcome.err(e.code, e.getMessage());
        } catch (IOException e) {
            return outcome.err(shell_logic.E_IO, e.getClass().getSimpleName());
        }
    }

    /** true; refused when either name is being written or the target exists (never replaced). */
    static outcome rename(File root, @Nullable Object from, @Nullable Object to, Set<String> busy) {
        try {
            final File a = resolve(root, from), b = resolve(root, to);
            if (busy.contains(a.getName()) || busy.contains(b.getName()))
                return outcome.err(shell_logic.E_FILE_OPEN, "being_written");
            if (!a.isFile())
                return outcome.err(shell_logic.E_NOT_FOUND, "no_file");
            if (b.exists())
                return outcome.err(shell_logic.E_EXISTS, "target");
            try {
                Files.move(a.toPath(), b.toPath()); // no REPLACE_EXISTING: a target made meanwhile throws
            } catch (FileAlreadyExistsException e) {
                return outcome.err(shell_logic.E_EXISTS, "target");
            }
            return outcome.ok(true);
        } catch (refused e) {
            return outcome.err(e.code, e.getMessage());
        } catch (IOException e) {
            return outcome.err(shell_logic.E_IO, e.getClass().getSimpleName());
        }
    }

    /** The files a share names, resolved and present, in order; refused as a whole on the first bad one. */
    static List<File> share_list(List<File> roots, List<?> names) throws refused, IOException {
        final ArrayList<File> l = new ArrayList<>();
        for (int i = 0; i < names.size(); i++) {
            final File f = resolve(roots.get(i), names.get(i));
            if (!f.isFile())
                throw new refused(shell_logic.E_NOT_FOUND, "no_file");
            l.add(f);
        }
        return l;
    }
}
