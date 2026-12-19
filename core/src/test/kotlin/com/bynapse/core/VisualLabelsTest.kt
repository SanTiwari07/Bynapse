package com.bynapse.core

import org.junit.Assert.assertEquals
import org.junit.Test

class VisualLabelsTest {
    @Test fun roomFixturesStayInPhotoButOutOfPacking() {
        val photo = Memory().record("Camera", "photo", "photo",
            labels = listOf("tv", "laptop", "refrigerator", "potted plant", "bottle", "oven"), media = "frame")
        assertEquals(listOf("laptop", "bottle"), VisualPacking.candidates(photo))
        assertEquals(6, photo.labels.size)
    }

    @Test fun duplicateLabelsAcrossFrames() {
        assertEquals(listOf("bottle", "laptop"), visualLabels(listOf(
            listOf("bottle", "Bottle ", "???"), emptyList(), listOf("laptop", "bottle"), listOf("Laptop", "")
        )))
    }
}
