package com.bynapse.core

import org.junit.Assert.*
import org.junit.Test

class SpokenCommandTest {
    private val memory = Memory()
    private val guard = EgressGuard(SecretVault())
    private val gateway = CloudGateway(guard, CostMeter(), emptyMap())
    private var online = false
    private val assistant = Assistant(memory, guard, gateway,
        { _, _, _ -> error("A supported command reached the language model") }, { online })

    private fun ask(text: String): Reply {
        val spoken = mutableListOf<String>()
        val reply = assistant.reply(text, "Voice") { spoken += it }
        assertEquals(text, listOf(reply.text), spoken)
        assertFalse(text, reply.usedCloud)
        assertTrue(text, gateway.log.isEmpty())
        return reply
    }

    @Test fun spokenRecordingCommandsBypassChat() {
        val requests = mapOf(
            "Hey Buddy, do 10 second recording." to 10,
            "do ten seconds recording" to 10,
            "Do recording of 10 seconds" to 10,
            "10 seconds of recording" to 10,
            "ten second recording" to 10,
            "8 seconds of video" to 8,
            "Do recording 7 seconds" to 7,
            "Hi Buddy, could you please do a seven-second recording?" to 7,
            "Okay Buddy, do a recording for 12 seconds" to 12,
            "Hey Buddy, to a recording of 12 second" to 12,
            "Start a camera recording for five seconds" to 5,
            "Record a video of 12 seconds" to 12,
            "Buddy, start a 9s video recording" to 9,
            "recording kar das second ka" to 10,
            "recording cut the second ka" to 10,
            "deuten second recording" to 10,
            "Hey Buddy, recording cut the second ka." to 10,
            "recording kar do 8 second ki" to 8,
            "Zara 6 second ki recording kar dena" to 6,
            "Mere liye video bana do 15 second ka" to 15,
            "recording 4 second ke liye chalu karo" to 4,
            "हे बडी, रिकॉर्डिंग कर दो दस सेकंड की" to 10,
            "ज़रा पाँच सेकंड का वीडियो बना दो" to 5,
            "प्लीज रिकॉर्डिंग शुरू करो १२ सेकेंड के लिए" to 12,
        )
        for (connected in listOf(false, true)) {
            online = connected
            for ((text, duration) in requests) {
                val result = ask(text)
                assertEquals(text, Route.READ_SCENE, result.route)
                assertEquals(text, "video", result.capture)
                assertEquals(text, duration, result.seconds)
                assertFalse(text, result.packingReview)
            }
        }
        assertTrue(memory.events().isEmpty())
    }

    @Test fun screenRequestsDoNotSilentlyOpenTheCameraOrFallThroughToChat() {
        for (text in listOf("hey buddy to a screen recording of 12 second",
            "Do a screen recording for 12 seconds", "Record my screen for twelve seconds",
            "Start recording my screen for 12 seconds")) {
            val result = ask(text)
            assertNull(text, result.capture)
            assertEquals(text, Route.RECALL, result.route)
            assertTrue(text, "camera" in result.text && "12" in result.text)
        }
    }

    @Test fun findingOneItemOrManyCanStartAReview() {
        for (text in listOf("Find item", "Find an item", "Find the object", "Find items",
            "Hey Buddy, find all the items in front of me")) {
            val result = ask(text)
            assertEquals(text, "photo", result.capture)
            assertTrue(text, result.packingReview)
        }
        for (text in listOf("Do a recording of five seconds and find items",
            "Do a 5 second recording find the objects", "Record for 5 seconds and name the object")) {
            val result = ask(text)
            assertEquals(text, "video", result.capture)
            assertEquals(text, 5, result.seconds)
            assertTrue(text, result.packingReview)
        }
    }

    @Test fun unclearTimesPromptWithoutRecording() {
        for (text in listOf("Do a 31 second recording", "Do a 1.5 second recording",
            "Do 0 seconds recording", "recording kar do 3 minutes ki",
            "recording kar do 5 ya 10 second ka", "do a recording for 3 seconds or 8 seconds",
            "recording kar do 45", "recording kar do second ka", "recording cut the second ki")) {
            val reply = ask(text)
            assertEquals(text, Route.RECALL, reply.route)
            assertNull(text, reply.capture)
            assertTrue(text, "30" in reply.text)
        }
    }

    @Test fun questionsNegationAndReportsAreNotInstructions() {
        for (text in listOf("How do I do a 10 second recording?", "Can I do a recording for 10 seconds?",
            "Do I have a 10 second recording?", "Do video recordings use data?",
            "Hey Buddy please don't do a 10 second recording", "Stop recording",
            "Recording mat karna das second ka", "रिकॉर्डिंग नहीं करना", "I said do a 10 second recording",
            "Do a 10 second recording but cancel it", "Did you do a 10 second recording?",
            "Don't do recording cut the second ka", "I said recording cut the second ka")) {
            assertNull(text, VideoCommand.seconds(text))
        }
        for (text in listOf("Take 2 tablets", "Make a call for 10 seconds", "Take a photo in 5 seconds",
            "Do you have a 5 second recording?", "Show my last 10 second recording")) {
            assertNull(text, VideoCommand.seconds(text))
        }
    }

    @Test fun photosLiveViewAndScanningUseTheRightCameraMode() {
        for (text in listOf("Hey Buddy, please do a photo", "Can you snap a picture for me?",
            "Zara ek photo kheench do", "Mere liye photo click kar do", "एक फोटो खींच दो",
            "प्लीज तस्वीर ले लो", "Buddy, what's in front of me?", "Mere saamne kya hai?",
            "कृपया मेरे सामने क्या है")) {
            assertEquals(text, "photo", ask(text).capture)
        }
        for (text in listOf("Buddy, can you read a sign?", "Kindly scan this sign",
            "Zara ye sign padh do", "यह बोर्ड पढ़ दो")) {
            val reply = ask(text)
            assertEquals(text, Route.READ_SCENE, reply.route)
            assertEquals(text, "sign", reply.capture ?: "sign")
        }
        for (text in listOf("Can you please scan my packing list?", "Scan a written list",
            "Zara packing list scan kar do", "पैकिंग लिस्ट स्कैन करो")) {
            assertEquals(text, "scan", ask(text).capture)
        }
        assertTrue(ask("Hey Buddy, do a 7 second recording and list the items").packingReview)
        assertTrue(ask("Ek photo le lo aur sab items batao").packingReview)
        assertTrue(memory.events().isEmpty())
    }

    @Test fun sharedPrefixesWorkForPackingObjectsHistoryAndMath() {
        ask("Hey Buddy, could you please remember I put my keys on the desk?")
        assertTrue(ask("Buddy, where are my keys?").text.contains("desk"))
        assertTrue(ask("Hey Buddy, how do you know that?").evidence.isNotEmpty())
        ask("Can you please add my phone, charger and laptop to my packing list?")
        ask("Kindly mark my laptop as packed")
        ask("Zara packing list mein bottle add kar do")
        ask("मेरी पैकिंग लिस्ट में चाबी जोड़ दो")
        assertEquals(mapOf("phone" to false, "charger" to false, "laptop" to true,
            "bottle" to false, "keys" to false), Personal.packing(memory.events()))
        val pending = ask("Okay Buddy, can you show me my packing list please?").text
        assertTrue("charger" in pending && "laptop" !in pending)
        assertEquals(Route.HISTORY, ask("Hey Buddy, please show my history").route)
        assertEquals("That's 15.", ask("Buddy, could you please calculate 7 plus 8?").text)
    }

    @Test fun reviewDecisionsAndPastMediaStaySeparateFromCapture() {
        val clip = memory.record("Video", "Video memory", "video", labels = listOf("wallet"), media = "fixture")
        for (text in listOf("Okay Buddy, show me my last recording", "What was in my last video?",
            "Hey Buddy, could you show me the last video?", "Meri last recording dikhao")) {
            val result = ask(text)
            assertNull(text, result.capture)
            assertEquals(text, listOf(clip.id), result.evidence)
        }
        assertTrue(VisualPacking.addRequest("Hey Buddy, could you please add them to my packing list?"))
        assertTrue(VisualPacking.addRequest("Zara sab list mein add kar do"))
        assertTrue(VideoCommand.keepOnly("Buddy, sirf recording save kar do"))
        assertEquals(true, VideoCommand.decision("Zara isko save kar dena"))
        assertEquals(false, VideoCommand.decision("यह वीडियो डिलीट कर दो"))
        assertNull(VideoCommand.decision("Please don't delete my video"))
        assertNull(VideoCommand.decision("Hey Buddy, can you save it or discard it?"))
    }

    @Test fun searchesUseTheFocusedCaptureUntilAnExplicitNewRequest() {
        for (connected in listOf(false, true)) {
            online = connected
            val clip = memory.record("Video", "Video memory", "video", labels = listOf("wallet"), media = "clip")
            memory.record("Photo", "Photo memory", "photo", labels = listOf("laptop"), media = "photo")
            assistant.focus(clip)
            for (q in listOf("Find items", "Search items", "What did you detect?", "List the items again",
                "Find item", "Find the object", "What all did you see?", "Name the objects you saw",
                "Find the items in it", "What object did you see?")) {
                val result = ask(q)
                assertEquals(q, Route.RECALL, result.route)
                assertEquals(q, listOf(clip.id), result.evidence)
                assertTrue(q, "wallet" in result.text && "laptop" !in result.text)
            }
            val next = ask("Click photo and find items")
            assertEquals("photo", next.capture)
            assertTrue(next.packingReview)
            assertTrue(Personal.packing(memory.events()).isEmpty())
        }
    }
}
