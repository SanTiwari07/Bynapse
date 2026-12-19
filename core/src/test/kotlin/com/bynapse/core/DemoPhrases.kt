package com.bynapse.core

import java.io.File

/** Deterministic synthetic transcripts. Expectations are defined independently of the parsers. */
private data class Example(val family: String, val text: String, val expected: String)

private fun examples(): List<Example> {
    val rows = linkedMapOf<String, Example>()
    val en = listOf("", "Hey Buddy, ", "Please ", "Could you ")
    val mixed = listOf("", "Buddy, ", "Zara ", "Mere liye ")
    val hi = listOf("", "हे बडी, ", "कृपया ", "ज़रा ")
    fun add(family: String, command: String, expected: String, prefixes: List<String> = listOf("")) {
        for (prefix in prefixes) {
            val row = Example(family, prefix + command, expected)
            val previous = rows.putIfAbsent(row.text.lowercase(), row)
            check(previous == null || previous.expected == expected) { row }
        }
    }
    val numbers = ("one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen " +
        "sixteen seventeen eighteen nineteen twenty").split(" ") +
        "one two three four five six seven eight nine".split(" ").map { "twenty $it" } + "thirty"
    for (n in 1..30) {
        val spoken = numbers[n - 1]
        val unit = if (n == 1) "second" else "seconds"
        val time = "$n $unit"
        for (verb in listOf("record", "take", "make", "shoot", "capture", "start")) {
            for (text in listOf("$verb a $n second video", "$verb a $spoken-second clip", "$verb a video for $time",
                "$verb a $n-second recording", "$verb a video for $spoken $unit and list items")) {
                add("video", text, if ("list items" in text) "items:$n" else "video:$n", en.take(3))
            }
        }
        for (text in listOf("do $n second recording", "do recording of $time", "$time of recording",
            "$spoken second recording", "do a $spoken-second recording", "start recording for $time",
            "record this for $n" + "s", "recording for $spoken $unit", "record for $n sec")) {
            add("video", text, "video:$n", en)
        }
        for (text in listOf("recording kar $n second ka", "recording kar do $n second ki",
            "$n second ki recording kar do", "$n second ka video banao", "video bana do $n second ka",
            "video $n second ke liye record karo", "recording $n second ke liye chalu karo")) {
            add("video", text, "video:$n", mixed)
        }
        for (text in listOf("$n सेकंड का वीडियो बनाओ", "रिकॉर्डिंग कर दो $n सेकंड की",
            "$n सेकंड की रिकॉर्डिंग शुरू करो", "वीडियो रिकॉर्ड करो $n सेकेंड के लिए")) {
            add("video", text, "video:$n", hi)
        }
        for (text in listOf("don't record for $time", "how do I record a $n second clip",
            "did you do a $n second recording", "I said record a video for $time",
            "recording mat karna $n second ka", "$n सेकंड का वीडियो मत बनाओ")) {
            add("guard", text, "closed", en.take(2))
        }
    }
    for (text in listOf("recording cut the second ka", "recording kar das second ka",
        "दस सेकंड की रिकॉर्डिंग कर दो", "record for ten seconds")) add("video", text, "video:10")
    for (verb in listOf("click", "take", "capture", "snap", "shoot"))
        for (article in listOf("a", "the", "one", "this"))
            for (noun in listOf("photo", "picture", "pic", "snapshot"))
                for (tail in listOf("", " and find items", " for my packing list"))
                    add("photo", "$verb $article $noun$tail", if (tail.isEmpty()) "photo" else "items", en)
    for (text in listOf("click photo", "a photo cage", "photo kheech", "ek photo le lo", "photo click kar do",
        "ek tasveer kheench do", "mere saamne kya hai")) add("photo", text, "photo", mixed)
    for (noun in listOf("फोटो", "तस्वीर", "फ़ोटो"))
        for (verb in listOf("लो", "ले लो", "खींचो", "खींच दो", "क्लिक करो"))
            add("photo", "एक $noun $verb", "photo", hi)
    val searches = listOf("find", "search", "search for", "identify", "list", "show me",
        "detect", "recognize", "name", "describe", "spot", "scan")
    for (action in searches)
        for (target in listOf("items", "the items", "these objects", "all objects", "all the things", "things"))
            for (place in listOf("", " here", " in front of me", " around me", " on the table", " in view"))
                add("item search", "$action $target$place", "items", en)
    for (item in listOf("items", "objects", "samaan", "saaman"))
        for (verb in listOf("dhoondo", "dikhao", "batao", "search kar do", "find karo", "pehchano"))
            add("item search", "sab $item $verb", "items", mixed)
    for (item in listOf("आइटम", "सामान", "चीज़ें"))
        for (verb in listOf("ढूँढो", "दिखाओ", "बताओ", "सर्च करो", "खोजो"))
            add("item search", "सभी $item $verb", "items", hi)
    for (target in listOf("sign", "signboard", "poster", "board", "label", "menu", "notice", "text"))
        for (action in listOf("read this", "scan the", "read out the", "read me that", "read the"))
            for (tail in listOf("", " for me")) add("sign", "$action $target$tail", "sign", en)
    for (target in listOf("list", "packing list", "checklist", "packing checklist"))
        for (article in listOf("a", "this", "my", "the"))
            for (kind in listOf("", "written ", "handwritten ", "paper "))
                add("scan", "scan $article $kind$target", "scan", en)
    for (action in searches.take(8))
        for (target in listOf("items", "the items", "all objects", "all the things"))
            for (source in listOf("in my last photo", "in this video", "from my recording", "in the last picture"))
                add("saved media", "$action $target $source", "wallet", en)
    for (opening in listOf("what", "which items", "what objects", "which things", "what items"))
        for (verb in listOf("see", "find", "detect", "identify", "recognize"))
            add("follow-up", "$opening did you $verb?", "wallet", listOf("", "Hey Buddy, ", "Buddy, "))
    for (verb in searches.take(9))
        for (noun in listOf("items", "the items", "all objects", "all the things"))
            add("follow-up", "$verb $noun again", "wallet", en)
    for (text in listOf("kya dikha", "isme kya mila", "usme kya kya dikha", "isme kya kya mila"))
        add("follow-up", text, "wallet", listOf("", "Buddy, "))
    for (text in listOf("क्या दिखा", "इसमें क्या मिला", "उसमें क्या क्या दिखा", "इसमें क्या क्या मिला"))
        add("follow-up", text, "wallet", hi.take(2))
    for (target in listOf("it", "this", "the photo", "this video", "that clip", "the recording", "my picture", "the image")) {
        for (verb in listOf("keep", "save", "store", "remember", "just keep", "only save"))
            add("review", "$verb $target", "keep", en)
        for (verb in listOf("delete", "discard", "remove", "cancel", "trash"))
            add("review", "$verb $target", "discard", en)
    }
    for (target in listOf("ise", "isko", "ye photo", "ye video", "recording"))
        for (verb in listOf("save kar do", "save karo", "rakh lo", "delete kar do", "hata do"))
            add("review", "$target $verb", if (verb.startsWith("delete") || verb.startsWith("hata")) "discard" else "keep", mixed)
    for (target in listOf("इसे", "यह वीडियो", "ये फोटो", "इसको"))
        for (verb in listOf("सेव करो", "सेव कर दो", "रख लो", "हटा दो", "डिलीट कर दो"))
            add("review", "$target $verb", if (verb.startsWith("हटा") || verb.startsWith("डिलीट")) "discard" else "keep", hi)
    for (target in listOf("them", "all of them", "all the items", "all these objects", "the detected items", "everything", "these", "those"))
        for (verb in listOf("add", "include", "put"))
            for (list in listOf("my packing list", "the packing checklist", "my checklist"))
                add("add detected", "$verb $target to $list", "add", en)
    for (target in listOf("sab", "inhe", "inko", "saare items"))
        for (list in listOf("list mein", "packing list mein", "meri packing list mein"))
            for (verb in listOf("add karo", "add kar do", "daal do", "jod do"))
                add("add detected", "$target $list $verb", "add", mixed)
    val items = ("phone charger laptop wallet passport watch bottle umbrella camera notebook jacket book tablet " +
        "bag toothbrush towel adapter sweater pen scarf belt sunscreen comb cap medicine ticket suitcase").split(" ")
    for (item in items) {
        for (verb in listOf("add my $item to my packing list", "put $item on my checklist",
            "include $item in the packing list", "pack my $item", "add $item to my checklist"))
            add("packing", verb, "add:$item", en)
        for (verb in listOf("mark my $item as packed", "mark $item packed", "mark the $item as packed"))
            add("packing", verb, "pack:$item", en)
        for (verb in listOf("unpack my $item", "mark $item as pending", "mark my $item unpacked"))
            add("packing", verb, "unpack:$item", en)
        for (verb in listOf("packing list mein $item add kar do", "$item ko packing list mein daal do"))
            add("packing", verb, "add:$item", mixed)
        for (place in listOf("on the desk", "in the drawer", "under the bed", "inside my bag", "near the door", "next to the lamp"))
            for (verb in listOf("put", "left", "kept", "placed"))
                add("remember location", "remember I $verb my $item $place", "$item:$place", en.take(2))
        for (question in listOf("where is my $item", "where did I keep my $item", "find my $item",
            "locate my $item", "where can I find my $item", "where did I put my $item"))
            add("recall location", question, item, en)
        for (question in listOf("is my $item packed", "did I pack my $item", "have I packed the $item"))
            add("packing status", question, item, en.take(2))
    }
    for (n in 1..20) for (m in 2..9) {
        add("math", "calculate $n plus $m", (n + m).toString(), en.take(3))
        add("math", "what is $n times $m", (n * m).toString(), en.take(2))
    }
    for (action in listOf("show", "list", "open", "read"))
        for (name in listOf("my history", "my memories", "my saved memories"))
            add("history", "$action $name", "history", en)
    return rows.values.toList()
}

/** Fresh memory per case. Seed real evidence for follow-ups. A model call cannot pass as an action. */
private fun Example.checkMode(online: Boolean): String {
    val memory = Memory()
    val guard = EgressGuard(SecretVault())
    val gateway = CloudGateway(guard, CostMeter(), emptyMap())
    val assistant = Assistant(memory, guard, gateway, { _, _, _ -> error("model") }, { online })
    fun ask(input: String) = assistant.reply(input, "Voice") {}
    when (family) {
        "review" -> {
            check(guard.permitsReviewCommand(text))
            val choice = VideoCommand.decision(text)
            check(!VisualPacking.addRequest(text) && choice != null)
            return if (choice && VideoCommand.keepOnly(text)) "keep" else if (!choice) "discard" else "ambiguous"
        }
        "guard" -> {
            check(VideoCommand.seconds(text) == null && SceneCommand.capture(text) == null)
            check(Router.route(text) != Route.READ_SCENE)
            return "closed"
        }
        "saved media", "add detected", "follow-up" -> {
            val kind = if (text.contains("photo") || text.contains("picture")) "photo" else "video"
            assistant.focus(memory.record(kind.replaceFirstChar(Char::uppercase), "fixture", kind,
                labels = listOf("wallet"), media = "fixture"))
            if (family == "follow-up") memory.record("Photo", "another photo", "photo",
                labels = listOf("umbrella"), media = "other")
        }
        "recall location" -> ask("I left my $expected on the desk")
        "packing status" -> ask("I packed my $expected")
    }
    val result = ask(text)
    check(!result.usedCloud && gateway.log.isEmpty() && assistant.waitingQuestion == null)
    if (result.route == Route.READ_SCENE) {
        val mode = if (result.packingReview) "items" else result.capture ?: "sign"
        return if (result.capture == "video") "$mode:" + result.seconds else mode
    }
    if (result.route == Route.HISTORY) return "history"
    if (family == "math") return result.text.removePrefix("That's ").removeSuffix(".")
    check(result.route == Route.RECALL && result.evidence.isNotEmpty()) { result.route }
    val changes = memory.events().flatMap { it.changes }
    return when (family) {
        "packing" -> changes.single().run { "$action:$item" }
        "remember location" -> changes.single().run { check(action == "place"); "$item:$value" }
        "add detected" -> if (Personal.packing(memory.events()) == mapOf("wallet" to false)) "add" else "missing"
        "saved media", "follow-up" -> if ("wallet" in result.text && "umbrella" !in result.text &&
            changes.isEmpty()) "wallet" else "missing"
        "recall location" -> if ("$expected is on the desk" in result.text && changes.size == 1) expected else "missing"
        "packing status" -> if ("$expected is packed" in result.text && changes.size == 1) expected else "missing"
        else -> "unexpected recall"
    }
}

fun main() {
    val rows = examples()
    val file = File("evals/results/demo-phrases.tsv")
    file.parentFile.mkdirs()
    var errors = 0
    file.bufferedWriter().use { out ->
        out.appendLine("Category\tPhrase\tExpected\tOffline\tOnline")
        for ((family, group) in rows.groupBy { it.family }) {
            val before = errors
            for (row in group) {
                val results = listOf(false, true).map { mode ->
                    runCatching { row.checkMode(mode) }.getOrElse { it.message ?: it.javaClass.simpleName }
                }
                out.appendLine((listOf(family, row.text, row.expected) + results).joinToString("\t"))
                if (results.any { it != row.expected }) {
                    if (errors - before < 4) println("FAIL $row -> $results")
                    errors++
                }
            }
            println("$family " + (group.size - errors + before) + "/" + group.size)
        }
    }
    println(rows.size.toString() + " distinct synthetic phrases, two modes, $errors failed phrases. Report: $file")
    check(rows.size in 10_000..20_000 && errors == 0)
}
