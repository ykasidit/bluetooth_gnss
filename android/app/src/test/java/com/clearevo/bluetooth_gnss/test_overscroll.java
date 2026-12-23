package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertTrue;

import java.io.File;

import org.junit.Test;

/** Owner's phone, 2026-12-23: a drag on a page that fits the screen got no answer and the app looked hung. */
public class test_overscroll {
    @Test
    public void the_end_of_a_page_answers_a_drag_also_when_the_page_fits_the_screen() throws Exception {
        final String m = test_phase8_no_flutter.read(new File(test_phase8_no_flutter.app(), "src/main/java/com/clearevo/bluetooth_gnss/MainActivity.java"));
        assertTrue(m.contains("w.setOverScrollMode(android.view.View.OVER_SCROLL_ALWAYS);"));
    }
}
