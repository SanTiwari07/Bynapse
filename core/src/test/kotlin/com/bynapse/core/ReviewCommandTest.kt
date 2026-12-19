package com.bynapse.core

import org.junit.Assert.*
import org.junit.Test

class ReviewCommandTest {
    @Test fun askingToKeepMediaDoesNotApproveAddingDetectedItems() {
        for (q in listOf("Save this video", "Hey Buddy, please keep only the picture",
            "Yes, just save the recording", "Sirf recording save kar do", "Isko rakh lo",
            "हाँ, इसे सेव कर दो", "बस यह फ़ोटो रख लो")) {
            assertEquals(q, true, VideoCommand.decision(q))
            assertTrue(q, VideoCommand.keepOnly(q))
            assertFalse(q, VisualPacking.addRequest(q))
        }
        for (q in listOf("Yes", "Okay", "Haan", "जी हाँ")) {
            assertEquals(q, true, VideoCommand.decision(q))
            assertFalse(q, VideoCommand.keepOnly(q))
        }
        for (q in listOf("Discard this clip", "Please delete the recording", "Ye video hata do",
            "इस फोटो को डिलीट कर दो", "यह वीडियो हटा दो")) {
            assertEquals(q, false, VideoCommand.decision(q))
            assertFalse(q, VisualPacking.addRequest(q))
        }
    }

    @Test fun explicitAdditionAndMixedRequests() {
        for (q in listOf("Add the detected items", "Yes, keep it and add them to my checklist",
            "Please include all of these objects in my packing list", "Sab list mein add kar do",
            "Inko meri packing list mein daal do", "जी हाँ, इन्हें लिस्ट में जोड़ दो",
            "सारे आइटम पैकिंग लिस्ट में ऐड कर दो")) {
            assertTrue(q, VisualPacking.addRequest(q))
            assertNull(q, VideoCommand.decision(q))
        }
        for (q in listOf("Yes, don't add them", "Hey Buddy, can I add those items?", "No, save the clip",
            "Keep this and discard it", "Add the items except my phone", "Yes, search for these items",
            "Yes, delete my booking", "Save this password", "Isko delete mat karo", "इन्हें मत जोड़ो")) {
            assertFalse(q, VisualPacking.addRequest(q))
            assertNull(q, VideoCommand.decision(q))
        }
    }

    @Test fun searchAndRecallDoNotMakeAReviewDecision() {
        for (q in listOf("Find items", "Hey Buddy, search for all the items",
            "Hey Buddy can you name the object that you show in video", "Find item", "Find an item",
            "What object did you see?", "What all did you see?", "Name the objects you saw",
            "Find the items in it", "What did you see in it?",
            "Search items", "Identify all visible objects", "Kya dikha", "सभी आइटम ढूँढो",
            "What did you detect?", "Meri last recording dikhao", "मेरी पिछली रिकॉर्डिंग में क्या था?",
            "Which items did you find in that video?", "What's in it?")) {
            assertTrue(q, VisualPacking.asksForList(q))
            assertFalse(q, VisualPacking.addRequest(q))
            assertNull(q, VideoCommand.decision(q))
        }
        for (q in listOf("Take a picture and search items", "Record for 5 seconds and find objects",
            "Photo lo aur saare items dhundo", "फोटो लो और सारा सामान खोजो")) {
            assertTrue(q, VisualPacking.requested(q))
        }
        for (q in listOf("Do a recording for 10 seconds", "Search for restaurants", "Find my keys",
            "Click photo", "Show me my packing list", "Recording kar das second ka")) {
            assertFalse(q, VisualPacking.asksForList(q))
        }
    }
}
