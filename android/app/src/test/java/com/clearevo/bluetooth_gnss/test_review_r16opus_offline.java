package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/**
 * Review round 16 (Opus) of batray_merge phase 7, offline maps, at f8ef3e4.
 *
 * R16-1 offline_map_logic.drop_tags (R14) ends a tag at the first '>' after its '<'. An HTML parser does not: a '>'
 * inside a quoted attribute value is part of the value (HTML tokenizer, attribute value (double- / single-quoted)
 * state), and a comment "<!-- ... -->" ends only at "-->". So a file's credit
 * `<a href="https://www.openstreetmap.org/copyright" title="a > b">OpenStreetMap</a>` is shown on the page as
 * `b">OpenStreetMap` - the rest of the markup leaks into the credit that a browser would show as "OpenStreetMap".
 * Minor: a '>' inside an attribute or a comment is legal but rare in a map's attribution.
 * Checked, no finding: url_error's R15 port rule (see the report).
 */
public class test_review_r16opus_offline {
    @Test
    public void r16_1_a_gt_inside_a_quoted_attribute_does_not_end_the_tag() {
        assertEquals("double-quoted", "OpenStreetMap", offline_map_logic.plain_text(
                "<a href=\"https://www.openstreetmap.org/copyright\" title=\"a > b\">OpenStreetMap</a>", 200));
        assertEquals("single-quoted", "OpenStreetMap", offline_map_logic.plain_text(
                "<a title='x>y'>OpenStreetMap</a>", 200));
        assertEquals("comment", "OpenStreetMap", offline_map_logic.plain_text(
                "<!-- a > b -->OpenStreetMap", 200));
        // still as before: plain tags
        assertEquals("OpenStreetMap", offline_map_logic.plain_text("<a href=\"x\">OpenStreetMap</a>", 200));
    }
}
