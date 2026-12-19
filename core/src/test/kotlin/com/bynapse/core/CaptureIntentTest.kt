package com.bynapse.core

import org.junit.Assert.*
import org.junit.Test

class CaptureIntentTest {
    private val memory = Memory()
    private val guard = EgressGuard(SecretVault())
    private var online = false
    private var model: ((String) -> String)? = null
    private var briefing = ""
    private val assistant = Assistant(memory, guard, CloudGateway(guard, CostMeter(), emptyMap()),
        { system, prompt, onText ->
            briefing = system + prompt
            onText((model ?: error("Reached the language model: $prompt"))(prompt))
        }, { online })

    private fun ask(text: String): Reply {
        val spoken = mutableListOf<String>()
        val reply = assistant.reply(text, "Voice") { spoken += it }
        assertEquals(text, reply.text, spoken.joinToString(" "))
        return reply
    }

    private fun captures(kind: String, vararg phrases: String, seconds: Int = 10) {
        for (connected in listOf(false, true)) for (text in phrases) {
            online = connected
            val reply = ask(text)
            assertEquals(text, kind, reply.capture)
            assertEquals(text, Route.READ_SCENE, reply.route)
            if (kind != "photo") assertEquals(text, seconds, reply.seconds)
        }
        assertTrue(memory.events().isEmpty())
    }

    @Test fun noisyScreenRequestsStart() {
        // The first transcript is the one that failed on the S24 FE.
        captures("screen", "hey buddy 2 screen recording is not this going",
            "hey body do screen recording", "hay body do a screen recording", "hey buddy hey buddy do screen recording",
            "um so hey buddy do the screen recording now please", "screen recording", "screen recording please",
            "do screen according", "two screen recording", "due screen recording", "start screen record",
            "start the screen recorder", "i want you to do a screen recording", "can you start recording my phone screen",
            "okay it is working do a screen recording", "no do a screen recording", "do a screen recording of my phone", "record a video of my screen",
            "do screen recording he is not doing it", "please record the whole screen", "open screen recording",
            "screen recording karo", "screen record kar do", "screen ko record karo", "meri screen record karo",
            "स्क्रीन रिकॉर्डिंग करो", "स्क्रीन रिकॉर्ड कर दो", "स्क्रीन को रिकॉर्ड करो")
        captures("screen", "hey buddy 2 12 second screen recording", "do screen recording of 12 seconds is not this going",
            "hey body do a screen recording of twelve seconds okay", "screen recording 12 seconds",
            "12 second ki screen recording karo", "स्क्रीन रिकॉर्डिंग करो 12 सेकंड की", seconds = 12)
    }

    @Test fun noisyPhotoRequestsStart() {
        captures("photo", "hey body click a photo", "hey buddy click the photo is it working", "clicker photo",
            "click of photo", "klick a photo", "flick a photo", "photo", "a photo please", "one photo", "photo click",
            "now click a photo quickly", "let's click a photo", "i want to click a photo", "click my photo",
            "take one more photo".replace("more", "new"), "click photos", "take a selfie", "click a picture guys",
            "okay so now click a photo", "hey buddy hey buddy click a photo", "this is buddy click a photo", "open the camera",
            "camera kholo", "meri photo khicho", "photo khicho na", "ek photo nikalo", "फोटो खींचो", "मेरी फोटो खींचो", "फोटो क्लिक करो")
    }

    @Test fun noisyVideoAndVoiceRequestsStart() {
        captures("video", "hey body do a video", "do video", "take video of this room", "record", "start recording now guys",
            "hey buddy 2 recording is not this going", "video recording", "make a new video", "okay so now record a video",
            "i want to record a video", "video banao", "ek video banao jaldi", "वीडियो बनाओ", "record the scene")
        captures("video", "do video for 5 seconds is it working", "hey body 2 5 second recording", seconds = 5)
        captures("voice", "hey body do voice recording", "2 voice recording is not this going", "voice recording",
            "take a voice note", "do boys recording", "record audio please", "meri awaaz record karo",
            "voice recording karo", "वॉइस रिकॉर्डिंग करो")
        assertTrue(ask("2 voice recording and then play it back please").playBack)
    }

    @Test fun itemsAreStillIdentifiedThroughNoise() {
        val screen = ask("hey body 2 screen recording of twelve seconds and please identify all the items okay")
        assertEquals("screen", screen.capture)
        assertEquals(12, screen.seconds)
        assertTrue(screen.identifyItems)
        assertTrue(ask("klick a photo and find all the items").packingReview)
    }

    @Test fun unclearDurationsStillAsk() {
        for (text in listOf("2 screen recording for 31 seconds okay", "do screen recording of 1.5 seconds okay",
            "do screen recording 5 seconds or 8 seconds", "screen recording karo 2 minutes")) {
            val reply = ask(text)
            assertNull(text, reply.capture)
            assertTrue(text, "30" in reply.text)
        }
    }

    @Test fun refusalsAndAbilityQuestionsAreAnsweredByTheApp() {
        for (text in listOf("don't do a screen recording", "hey body do not click a photo", "stop recording",
            "cancel the screen recording", "do a screen recording no wait cancel", "photo mat khicho", "वीडियो मत बनाओ")) {
            val reply = ask(text)
            assertNull(text, reply.capture)
            assertTrue("$text: ${reply.text}", "won’t" in reply.text)
        }
        for (text in listOf("why can't you do a screen recording", "why are you not doing screen recording",
            "can't you click a photo", "are you able to do a voice recording", "can I record a video", "how do I record my screen",
            "you are not doing screen recording")) {
            val reply = ask(text)
            assertNull(text, reply.capture)
            assertTrue("$text: ${reply.text}", "I can do that" in reply.text)
        }
        assertTrue("screen recording" in ask("take a screenshot").text)
    }

    @Test fun ordinaryTalkDoesNotOpenTheCamera() {
        for (text in listOf("I took a photo of my dog yesterday", "I love taking pictures", "my friend made a video",
            "what is a good video game", "he will do a screen recording", "I said do a screen recording",
            "remind me to take a photo", "remember I took a photo of the bill", "draw a picture of a cat",
            "my screen recording was bad", "tell me a joke about photos", "did you click a photo", "who set the world record", "I heard him say record a video", "no record a video",
            "do you have a recording", "do video recordings use data", "how do I take a good photo of the moon",
            "why is the video blurry", "show my last photo", "delete the last recording", "my screen is broken", "voice calls are free")) {
            assertFalse(text, CaptureIntent.parse(text) is CaptureIntent.Start)
        }
    }

    @Test fun looseRequestsPlayTheLatestRecording() {
        val clip = memory.record("Screen", "Screen recording", "screen", media = "b")
        for (text in listOf("hey body play the screen recording you just made", "now play my recording for everyone")) {
            val reply = ask(text)
            assertTrue(text, reply.playBack)
            assertEquals(text, listOf(clip.id), reply.evidence)
        }
    }

    @Test fun theModelCannotDenyOrFakeACapture() {
        val lies = listOf(
            "I am sorry, but I cannot directly create a screen recording for you. You will need to use a separate screen recording application on your device.",
            "I am sorry, but I cannot create recordings. I can only provide you with text responses.",
            "I can't take photos.", "Unfortunately, I don't have a camera.", "You need a separate recording device for that.",
            "Sure, I'm recording your screen now.", "I have taken a photo for you.", "Main recording nahi kar sakta.",
            "मैं फोटो नहीं खींच सकता।")
        for (lie in lies) {
            model = { lie }
            val reply = ask("and what is the problem can you")
            assertFalse(lie, Capability.wrong(reply.text))
            assertTrue(reply.text, "click a photo" in reply.text)
        }
        for (truth in listOf("Paris is the capital of France.", "I can't give medical advice.", "He holds the world record.",
            "I am happy to help.", "The camera was invented in the 1800s.", "I don't know. You haven't told me that."))
            assertFalse(truth, Capability.wrong(truth))
        assertFalse(Capability.wrong(Capability.help(Language.ENGLISH)))
    }

    @Test fun oldRefusalsAreForgotten() {
        val refusal = "I am sorry, but I cannot create recordings."
        memory.load("""[{"qa":true,"u":"do it","b":"$refusal","at":1},{"qa":true,"u":"capital of France","b":"Paris.","at":2}]""")
        memory.recordQa("again", refusal)
        assertEquals(listOf("Paris."), memory.recentQa().map { it.buddy })
        model = { "Hello there." }
        ask("good morning")
        assertFalse(refusal in briefing)
    }
}
