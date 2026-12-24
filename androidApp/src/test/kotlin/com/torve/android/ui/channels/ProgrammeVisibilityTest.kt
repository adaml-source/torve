package com.torve.android.ui.channels

import org.junit.Assert.*
import org.junit.Test

class ProgrammeVisibilityTest {
    @Test fun labelSpaceUsesOnlyTheIntersectionWithTheViewport() {
        assertEquals(300, programmeFragmentWidth(-800, 1400, 300))
        assertEquals(24, programmeFragmentWidth(-376, 400, 300))
        assertEquals(24, programmeFragmentWidth(276, 400, 300))
        assertEquals(0, programmeFragmentWidth(301, 500, 300))
    }
}
