package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.clearevo.libbluetooth_gnss_service.Log;

import org.junit.Test;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import javax.xml.parsers.DocumentBuilderFactory;

/**
 * Final review round 6 (Opus), F3: the backup rules keep the maps and the geoid model out "because over 25 MB Android
 * backs up nothing at all", but the largest files the app writes are still in: the trace (always on, up to
 * Log.MAX_TRACE_FILE_SIZE_MB = 100 MB) and every recording (no size limit by default) are in getExternalFilesDir()
 * (Log.getLogsDir), which Auto Backup includes (domain "external", developer.android.com "Back up user data with Auto
 * Backup"). So the settings of anyone with 25 MB of trace or recordings are not backed up.
 */
public class test_review_final6_opus {

    static final long QUOTA_BYTES = 25_000_000L; // Auto Backup, per app

    static Element root(String name) throws Exception {
        File f = new File("src/main/res/xml/" + name);
        if (!f.isFile())
            f = new File("app/src/main/res/xml/" + name);
        return DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(f).getDocumentElement();
    }

    static boolean covers(Element rule, String domain, String file) {
        if (!rule.getAttribute("domain").equals(domain))
            return false;
        final String p = rule.getAttribute("path");
        return p.isEmpty() || p.equals(".") || p.equals("./") || p.equals("/") || file.equals(p) || file.startsWith(p.endsWith("/") ? p : p + "/");
    }

    /** Whether Android backs `file` of `domain` up under these rules: an exclude wins; with any include only those. */
    static boolean backed_up(Element rules, String domain, String file) {
        final List<Element> in = new ArrayList<>(), ex = new ArrayList<>();
        final NodeList l = rules.getChildNodes();
        for (int i = 0; i < l.getLength(); i++) {
            final Node n = l.item(i);
            if (n instanceof Element e)
                (e.getNodeName().equals("include") ? in : ex).add(e);
        }
        for (Element e : ex)
            if (covers(e, domain, file))
                return false;
        if (in.isEmpty())
            return true;
        for (Element e : in)
            if (covers(e, domain, file))
                return true;
        return false;
    }

    @Test
    public void f3_the_trace_and_the_recordings_stay_out_of_the_cloud_backup() throws Exception {
        final File external = new File("/ext"), internal = new File("/int");
        final Element old = root("backup_rules.xml");
        final Element cloud = (Element) root("data_extraction_rules.xml").getElementsByTagName("cloud-backup").item(0);
        // premises: the rules read as Android reads them, the settings are in, the last fix's folders are out
        for (Element r : new Element[]{old, cloud}) {
            assertTrue(backed_up(r, "sharedpref", "FlutterSharedPreferences.xml"));
            assertFalse(backed_up(r, "file", "maps/map_1.pmtiles"));
            assertFalse(backed_up(r, "file", "share.json"));
        }
        assertEquals("the trace and the recordings are written to external files", external, Log_dir(external, internal));
        assertTrue("the trace alone can pass the quota", Log.MAX_TRACE_FILE_SIZE_BYTES > QUOTA_BYTES);

        final StringBuilder in = new StringBuilder();
        for (String f : new String[]{"app_trace.txt", "2026-12-07_10-00-00_rx.txt", "2026-12-07_10-00-00_location.csv"}) {
            if (backed_up(old, "external", f))
                in.append(" backup_rules.xml:").append(f);
            if (backed_up(cloud, "external", f))
                in.append(" cloud-backup:").append(f);
        }
        assertEquals("files that take the backup over 25 MB, so that no setting is backed up", "", in.toString());
    }

    // Log.logs_dir_or_fallback is package-private there
    static File Log_dir(File external, File internal) throws Exception {
        final java.lang.reflect.Method m = Log.class.getDeclaredMethod("logs_dir_or_fallback", File.class, File.class);
        m.setAccessible(true);
        return (File) m.invoke(null, external, internal);
    }
}
