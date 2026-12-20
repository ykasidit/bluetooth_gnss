package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/**
 * Review round 14 (Opus) of batray_merge phase 7, offline maps, at ed6751c.
 *
 * R14-1 offline_map_logic.drop_tags (R13S-1) takes every '<' as the start of a tag and, with no '>' after it, drops
 * the rest of the text. The regex it replaced (`<[^>]*>`) left such a '<' and the text after it as written, and an
 * HTML parser (the attribution is HTML) reads a '<' not followed by a letter, '/', '!' or '?' as text. So a credit
 * with a plain "<" before its copyright line ("Elevation < 1 m ... (c) OpenStreetMap contributors") now loses the
 * credit: the page shows "Offline map" or a cut credit for data that names its source (r14_1b: a regression of
 * R13S-1; the old regex kept that text).
 *
 * R14-2 (older than R13S-1: the regex did the same) a plain '<' followed later by a real tag drops everything up to
 * that tag's '>': "Depth < 10 m shown, &copy; <a ...>OpenStreetMap" loses "< 10 m shown, (c)". Same rule as R14-1:
 * a '<' starts a tag only when a letter, '/', '!' or '?' follows it.
 */
public class test_review_r14opus_offline {
    @Test
    public void r14_2_a_plain_less_than_sign_before_a_tag_keeps_the_text_between() {
        final String a = "Heights &lt;1 m: none. Depth < 10 m shown, &copy; <a href=\"https://www.openstreetmap.org/copyright\">OpenStreetMap contributors</a>";
        assertEquals("Heights <1 m: none. Depth < 10 m shown, \u00a9 OpenStreetMap contributors",
                offline_map_logic.plain_text(a, 200));
    }

    @Test
    public void r14_1b_an_unclosed_less_than_sign_alone_keeps_the_text_after_it() {
        // as the regex before R13S-1 did: nothing that is no tag is dropped
        assertEquals("Data < 2024 \u00a9 OpenStreetMap contributors",
                offline_map_logic.plain_text("Data < 2024 &copy; OpenStreetMap contributors", 200));
    }
}
