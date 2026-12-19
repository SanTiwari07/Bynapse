package com.bynapse.core

import org.junit.Assert.*
import org.junit.Test

class SceneCommandTest {
    @Test fun explicitShutterRequests() {
        for (q in listOf(
            "click photo", "Click the photo.", "a photo cage", "Hey Buddy, photo kheech",
            "please take a picture for me", "do a photo", "ek photo khincho", "photo kheench do",
            "Zara photo click kar do", "तस्वीर खींचो", "प्लीज़ फ़ोटो ले लो", "मेरी फोटो क्लिक करो",
            "What can you see?", "What’s in front of me?", "Mere saamne kya hai?", "मेरे सामने क्या है?",
        )) {
            assertEquals(q, "photo", SceneCommand.capture(q))
            assertFalse(q, SceneCommand.wantsItems(q))
        }
    }

    @Test fun itemSearchIsVisualAndOffersReview() {
        for (q in listOf(
            "find items", "search items", "search for all the items", "scan these objects", "click photo find items",
            "identify objects here", "list all things in front of me", "What items do you see?",
            "Hey Buddy, click a photo and search for objects", "click photo and see what item is in front of me",
            "Photo khicho aur sab items batao", "samaan dhoondo", "items search kar do",
            "सारा सामान खोजो", "सभी आइटम ढूँढो", "फ़ोटो लो और पैकिंग के लिए सामान की लिस्ट बनाओ",
        )) {
            assertEquals(q, "photo", SceneCommand.capture(q))
            assertTrue(q, SceneCommand.wantsItems(q))
        }
        assertTrue(SceneCommand.wantsItems("do 10 seconds of recording and find items"))
    }

    @Test fun signReaderAndPackingScanAreDifferentActions() {
        for (q in listOf("Read this", "Read a sign", "What does this poster say?", "Scan this sign",
            "yeh kya likha hai", "ye sign padh do", "यह क्या लिखा है", "यह बोर्ड पढ़ दो", "यहाँ क्या लिखा है?"))
            assertEquals(q, "sign", SceneCommand.capture(q))
        for (q in listOf("Scan this written list", "scan my packing list", "packing list scan karo", "पैकिंग लिस्ट स्कैन कर दो"))
            assertEquals(q, "scan", SceneCommand.capture(q))
    }

    @Test fun noLaunchForReportsNegationHistoryOrOnlineSearch() {
        for (q in listOf(
            "Don't click a photo", "Photo mat lo", "फोटो नहीं लेना", "कृपया फोटो मत खींचो", "No, search items",
            "I said click photo", "Can I click a photo?", "How do I scan this sign?", "I heard him say read this",
            "What can you see in my last photo?", "list items in the previous recording", "find items in my photo",
            "Show my last picture", "photo cage prices", "What is a photo cage?", "find my keys",
            "search items online", "search for items in Bengaluru", "search for a camera", "read my packing list",
        )) assertNull(q, SceneCommand.capture(q))
    }
}
