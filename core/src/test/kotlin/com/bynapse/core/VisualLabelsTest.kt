package com.bynapse.core

import org.junit.Assert.assertEquals
import org.junit.Test

class VisualLabelsTest {
    @Test fun duplicateLabelsAcrossFrames() {
        assertEquals(listOf("bottle", "laptop"), visualLabels(listOf(
            listOf("bottle", "Bottle ", "???"), emptyList(), listOf("laptop", "bottle"), listOf("Laptop", "")
        )))
    }
}
