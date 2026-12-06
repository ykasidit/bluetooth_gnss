package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

// UX1 review: "blocked" is decided from the dialog's answer, not by the 2 s poll.
public class test_perm_blocked {
    @Test
    public void granted_is_never_blocked() {
        assertFalse(Util.perm_blocked(false, true, false, 10));
    }

    @Test
    public void first_refusal_is_not_blocked() {
        assertFalse(Util.perm_blocked(true, false, true, 4000));
    }

    @Test
    public void first_dialog_dismissed_without_a_choice_is_not_blocked() {
        assertFalse(Util.perm_blocked(true, false, false, 4000));
    }

    @Test
    public void second_refusal_is_blocked() {
        assertTrue(Util.perm_blocked(true, true, false, 3000));
    }

    @Test
    public void answered_at_once_without_a_dialog_is_blocked() {
        assertTrue(Util.perm_blocked(true, false, false, 20));
    }
}
