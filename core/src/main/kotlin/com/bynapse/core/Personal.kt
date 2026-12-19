package com.bynapse.core

data class PersonalResult(
    val answer: String,
    val changes: List<Change> = emptyList(),
    val evidence: List<String> = emptyList(),
)

/** Replay only explicit user actions. OCR and camera observations are never interpreted as commands. */
object Personal {
    private val aliases = mapOf(
        "key" to "keys", "chabi" to "keys", "chaabi" to "keys", "chabhi" to "keys", "chaabhi" to "keys",
        "चाबी" to "keys", "चाभी" to "keys", "चाबियां" to "keys", "चाबियाँ" to "keys",
        "mobile" to "phone", "cellphone" to "phone", "mobile phone" to "phone", "cell phone" to "phone",
        "smartphone" to "phone", "फोन" to "phone", "फ़ोन" to "phone", "मोबाइल" to "phone",
        "बटुआ" to "wallet", "batua" to "wallet", "वॉलेट" to "wallet", "वालेट" to "wallet",
        "लैपटॉप" to "laptop", "चार्जर" to "charger", "बैग" to "bag", "बोतल" to "bottle",
        "पासपोर्ट" to "passport", "चश्मा" to "glasses", "chashma" to "glasses",
        "earphone" to "earphones", "headphone" to "headphones", "airpod" to "earbuds", "airpods" to "earbuds",
        "specs" to "glasses", "spectacles" to "glasses", "purse" to "wallet",
    )
    private val space = Regex("""\s+""")
    private val determiner = Regex("^(?:my|the|a|an|mera|meri|mere|apna|apni|apne|मेरा|मेरी|मेरे|अपना|अपनी|अपने) ")
    fun canonical(item: String): String {
        val name = SpokenDigits.normalize(item).trim(' ', ',', '.', '?', '!', '।').replace(space, " ").replaceFirst(determiner, "")
        return aliases[name] ?: name
    }

    private data class Record(val change: Change, val id: String)
    private class State(events: List<Event>) {
        val places = linkedMapOf<String, Record>()
        val bag = linkedMapOf<String, Record>()
        init {
            for (event in events) {
                if (event.isPrivate || (event.kind != "object" && event.kind != "packing")) continue
                for (change in event.changes) {
                    val item = canonical(change.item)
                    val record = Record(change, event.id)
                    when (change.action) {
                        "place", "give", "clear" -> places[item] = record
                        "add" -> bag.putIfAbsent(item, record)
                        "pack", "unpack" -> bag[item] = record
                        "remove" -> bag.remove(item)
                        "reset" -> bag.clear()
                    }
                }
            }
        }
    }
    fun packing(events: List<Event>): Map<String, Boolean> =
        State(events).bag.mapValues { it.value.change.action == "pack" }

    private val separators = Regex("""\s*,\s*|\s+(?:and|aur|और|&)\s+""")
    private val known = aliases.values.toSet() + setOf("shoes", "socks", "headphones", "watch", "earbuds", "earphones", "umbrella")
    private fun items(text: String, state: State): List<String> =
        text.replace(Regex(""",\s*(?:and|aur|और) """), ",").split(separators).flatMap {
            val item = canonical(it)
            // Voice transcripts often omit every comma.
            val words = item.split(" ").map(::canonical)
            if (item !in state.bag && words.all { w -> w in known || w in state.bag }) words else listOf(item)
        }.filter(String::isNotBlank).distinct()

    private val prefix = Regex("^(?:(?:actually|no(?=[ ,]+(?:actually|i |maine |मैंने ))|sorry|please|keep in mind(?: that)?|bear in mind(?: that)?|don'?t forget(?: that)?|note(?: that)?|remember(?: that)?|yaad rakhna|yaad rakho|याद रखना|याद रखो|अब|ab)[ ,]+)+")
    private val possessive = Regex("^(?:my|mera|meri|mere|apna|apni|apne|मेरा|मेरी|मेरे|अपना|अपनी|अपने) ")
    private val reset = Regex("(?:(?:start|create|make) (?:a )?new|reset(?: my)?|clear(?: my)?) packing (?:check)?list|nayi packing list.*|नई पैकिंग लिस्ट.*")
    private const val LIST = "(?:(?:my|the) )?(?:packing (?:check)?list|checklist)"
    private const val HINDI_LIST = "(?:(?:meri|मेरी) )?(?:packing|पैकिंग) (?:list|लिस्ट|सूची)"
    private const val HINDI_ADD = "(?:add karo|add kar do|daal do|daalo|jod do|डालो|डाल दो|जोड़ो|जोड़ दो|ऐड करो|ऐड कर दो)"
    private val refusedAddition = Regex("(?:^| )(?:mat|nahi|nahin|मत|नहीं) $HINDI_ADD$")
    private val pending = Regex(
        "(?:tell me )?what(?:'s| is|s| items are| else is)? (?:still )?(?:left|remaining|pending|missing)(?: to pack| (?:on|in|from) $LIST)?|" +
        "(?:have i|did i) pack(?:ed)? (?:everything|it all)|what (?:else |all )?do i (?:still )?need to pack|" +
        "(?:(?:show|read|open|check|display)(?: me)? |what(?:'s| is|s) (?:in|on) )?$LIST|" +
        "$HINDI_LIST (?:dikhao|batao|दिखाओ|बताओ)|(?:packing |$HINDI_LIST mein )?(?:kya (?:baaki|baki|bachaa|bacha) hai|sab pack ho gaya)|" +
        "(?:पैकिंग |$HINDI_LIST में )?(?:क्या बाकी है|क्या बचा है|सब पैक हो गया)"
    )
    private val alreadyPacked = Regex("what (?:have i packed|did i pack)(?: already| so far)?|(?:show(?: me)?|list) (?:my |the )?packed items|maine kya (?:kya )?pack kiya(?: hai)?|मैंने क्या (?:क्या )?पैक किया(?: है)?")
    private val packCheck = Regex("(?:did i pack|have i packed|is|are) (.+?)(?: (?:already )?packed)?(?: yet)?")
    private val except = Regex("i (?:have )?packed (.+?)[,]? but (?:not|didn't pack|did not pack) (.+)")
    private val pluralItems = setOf("keys", "glasses", "socks", "shoes", "headphones", "earbuds", "earphones")
    private const val HINDI_SUBJECT = "(?:(?:maine|मैंने) )?(?:(?:meri|mera|mere|apna|apni|apne|मेरा|मेरी|मेरे|अपना|अपनी|अपने) )?"
    private const val PACK = "(?:pack|पैक)"
    private const val PACK_DONE = "$PACK (?:kar liya|kiya|hua|ho gaya|कर लिया|किया|हुआ|हो गया)(?: hai| है)?"
    private val hindiCheck = Regex("(?:kya|क्या) $HINDI_SUBJECT(.+?) $PACK_DONE")
    private val hindiCheckTail = Regex("$HINDI_SUBJECT(.+?) $PACK_DONE (?:kya|क्या)")
    private val queryByTone = listOf(
        Regex("i (?:have )?(?:packed|pack) (.+)"),
        Regex("(.+?) (?:is|are) packed"),
        Regex("$HINDI_SUBJECT(.+?) $PACK_DONE"),
    )
    private val bagRules = listOf(
        "unpack" to Regex("mark (.+?) (?:as )?(?:unpacked|pending|not packed)"),
        "pack" to Regex("mark (.+?) (?:as )?packed"),
        "add" to Regex("(?:add|include|put) (.+?) (?:to|in|on|into) $LIST"),
        "add" to Regex("$HINDI_LIST (?:mein|me|में) (.+?) (?:ko |को )?$HINDI_ADD"),
        "add" to Regex("(.+?) (?:ko |को )?$HINDI_LIST (?:mein|me|में) $HINDI_ADD"),
        "remove" to Regex("(?:remove|delete|take) (.+?) (?:off|from) (?:my |the )?(?:packing )?(?:check)?list"),
        "unpack" to Regex("(?:i (?:haven't|have not|hadn't|never|didn't|did not|havent|didnt) pack(?:ed)?|i (?:just )?unpacked|unpack) (.+?)(?: yet)?"),
        "unpack" to Regex("(?:i )?(?:took|removed) (.+?) (?:out|back out|out of my bag|from my bag)"),
        "unpack" to Regex("(?:i removed|remove) (.+)"),
        "unpack" to Regex(HINDI_SUBJECT + "(.+?) (?:wapas |vaapas |वापस )?(?:nika+l|निकाल)(?: liya| liye| li| diya| लिया| ली| दिए| दिया)?(?: hai| है)?"),
        "unpack" to Regex(HINDI_SUBJECT + "(.+?) (?:$PACK (?:nahi|nahin|नहीं)|(?:nahi|nahin|नहीं) $PACK)(?: kiya| kiye| किया| किए)?(?: hai| है)?"),
        "unpack" to Regex("(.+?) (?:(?:is|are) (?:not|still not)|isn't|aren't|not) packed(?: yet)?"),
        "pack" to Regex("(?:i(?:'ve| have| had)? (?:already |just )?packed|packed) (.+)"),
        "pack" to Regex("(.+?) (?:is |are )?(?:already )?packed"),
        "pack" to Regex(HINDI_SUBJECT + "(.+?) $PACK (?:kar (?:liya|li|liye|diya|di|diye)|kiya|kiye|ho gaya|कर (?:लिए|लिये|लिया|ली|दिया|दिए)|किया|हो गया)(?: hai| hain| है| हैं)?"),
        "add" to Regex("(?:i (?:still )?(?:need|have|want) to pack|pack|packing (?:check)?list[:,]?) (?!mein |me |scan |में )(.+)"),
        "add" to Regex("(?:(?:mujhe|मुझे) )?(.+?) $PACK (?:karna|karni|karne|करना|करनी|करने) (?:hai|hain|है|हैं)"),
    )

    private const val PREP = "(?:on the right side of|on the left side of|right side of|left side of|to the right of|to the left of|in front of|at the back of|on top of|next to|inside|into|in|under|underneath|on|at|beside|behind|near|by|above|below|with|between|outside|to)"
    private val reverse = Regex("what (?:did i (?:keep|leave|put|place)|is|was|have i kept) ($PREP .+)")
    private val find = Regex("(?:find|locate|look for|where can i find|where did i last (?:leave|put|keep)|where have i placed) (my .+)")
    private val where = Regex("(?:(?:i forgot |do you know |can you tell me |tell me |please tell me )*)?(?:where (?:is|are|was|were|did i (?:keep|put|leave|place|move)|have i (?:kept|put|left))|where's|wheres|who has|who did i give|where(?=(?: my| the) )) (.+?)(?: (?:is|are|was|were) (?:kept|placed|put|left|lying))?(?: to)?(?:[.,? ]+(?:can you tell me|tell me|please|buddy))*")
    private val hindiWhere = Regex(HINDI_SUBJECT + "(.+?) (?:kaha+n?|kidhar|कहां|कहाँ|किधर|kiske paas|किसके पास)(?: .*)?")
    private val give = Regex("i (?:gave|handed|lent|passed) (.+?) to (.+)")
    private val giveHindi = Regex(HINDI_SUBJECT + "(.+?) (.+?) (?:ko|को) (?:de di|de diya|diya|दी|दे दिया|दे दी)(?: hai| है)?")
    private val remove = Regex("(?:i (?:removed|picked up|took|lost|misplaced)|forget(?: the location of)?) (.+?)(?: from .+| back)?")
    private val relocation = Regex("i moved (.+?) from .+?(?: to (.+))?")
    private val negation = Regex("(?:(?:i (?:didn't|did not|never|haven't|have not) (?:keep|put|leave|kept|left|give|gave)) (.+?)|(.+?) (?:isn't|aren't|is not|are not|is no longer|are no longer)) ($PREP .+)")
    private val placed = Regex("(?:i (?:just |have )?(?:kept|put|left|placed|moved|stored|hid|dropped)|i'm keeping) (.+?) ($PREP .+)")
    private val located = Regex("(.+?) (?:is|are|was|were|lies) (?:now )?($PREP .+)")
    private val hindiPlace = Regex(HINDI_SUBJECT + "(.+?) (.+? (?:mein|me|main|par|pe|ke paas|ke neeche|ke niche|ke upar|ke andar|ke bahar|में|पर|के पास|के नीचे|के ऊपर|के अंदर|के बाहर)) (.*)")
    private val hindiVerb = Regex("(?:(?:nahi|nahin|नहीं) )?(?:(?:rakh|रख) )?(?:rakha|rakhi|rakhe|diya|di|diye|रखा|रखी|रखे|दिया|दी|दिए)?(?: ?(?:hai|hain|tha|thi|the|है|हैं|था|थी|थे))?")
    private val notItem = Regex("^(?:what|when|why|where|which|who|how|did|have|can|could|should|would|is|are|will|do|kya|क्या|i|we|you|it|they|there|no|not|never|don'?t|mat|मत|nahi|nahin|नहीं|if|अगर)(?: |$)")
    private val unspecific = setOf("them", "this", "these", "those", "everything", "all", "items", "all items", "sab", "sabhi", "inhe", "inko", "सभी", "सब", "इन्हें", "इनको")
    private val abstract = Regex("(?:^| )(?:meeting|appointment|birthday|flight|train|interview|weather|match|class|name|allergy|allergies|मीटिंग|मौसम|फ्लाइट|फ़्लाइट|उड़ान|जन्मदिन|ट्रेन|इंटरव्यू)(?: |$)")

    private val cue = Regex("""(?:^| )(?:pack|packed|packing|unpack|unpacked|पैक|पैकिंग|rakha|rakhi|rakhe|रखा|रखी|रखे|nikaal|nikal|निकाल|i (?:have |just )?(?:put|kept|left|placed|moved|gave|lent|handed|lost|misplaced|hid|removed)|where (?:is|are|was|were) my|who has my|where did i (?:keep|put|leave)|where's my)(?: |$)""")
    private val personalItem = Regex("""(?:^| )(?:my|mera|meri|mere|apni|apna|apne|मेरा|मेरी|मेरे|अपना|अपनी|अपने) (.+)""")
    private val position = Regex("""(?:^| )(?:is|are|was|were|lies) (?:now |not )?$PREP | (?:mein|me|par|pe|paas|neeche|upar|andar|में|पर|पास|नीचे|ऊपर|अंदर|कहाँ|कहां|kahan|kidhar)(?: |$)""")

    /** Fallback for malformed or mixed commands that still need to stay off the network. */
    fun isPersonal(text: String): Boolean {
        val s = SpokenDigits.tokens(text.replace("'", "").replace("’", "")).joinToString(" ")
        if (cue.containsMatchIn(s)) return true
        val subject = personalItem.find(s)?.groupValues?.get(1) ?: return false
        return position.containsMatchIn(subject) && !abstract.containsMatchIn(subject.substringBefore(" is ").substringBefore(" at "))
    }

    fun parse(text: String, events: List<Event>): PersonalResult? {
        val raw = SpokenCommand.body(text)
        val s = raw.replaceFirst(prefix, "")
        val question = text.trimEnd().endsWith("?") && !raw.startsWith("remember ")
        val state = State(events)
        val hindi = Language.of(text)
        fun say(en: String, hi: String, mixed: String) = when (hindi) {
            Language.ENGLISH -> en
            Language.HINDI -> hi
            Language.HINGLISH -> mixed
        }
        val unknown = say("I don't know.", "मुझे नहीं पता।", "Mujhe nahi pata.")
        fun answer(value: String, ids: List<String> = emptyList()) = PersonalResult(value, evidence = ids.distinct())
        fun location(item: String, record: Record): String {
            val value = record.change.value
            val verb = if (item in pluralItems) "are" else "is"
            return when (record.change.action) {
                "give" -> say("You gave your $item to $value.", "आपने $item $value को दिया था।", "Aapne $item $value ko diya tha.")
                else -> say("Your $item $verb $value.", "आपका $item $value है।", "Aapka $item $value hai.")
            }
        }

        reverse.matchEntire(s)?.let { match ->
            fun key(place: String) = place.replace(Regex(" (?:the|my|a) "), " ")
            val found = state.places.filterValues { it.change.action == "place" && key(it.change.value) == key(match.groupValues[1]) }
            if (found.isEmpty() && !s.contains(" i ") && !s.contains(" my ")) return null
            return if (found.isEmpty()) answer(unknown)
            else answer("You kept your ${found.keys.joinToString()} ${match.groupValues[1]}.", found.values.map { it.id })
        }
        (where.matchEntire(s) ?: hindiWhere.matchEntire(s) ?: find.matchEntire(s))?.let { match ->
            val rawItem = match.groupValues[1].replace(Regex("^(?:is|are|was|were|did i keep|i kept|it came) "), "").trim()
            val item = canonical(rawItem)
            if (abstract.containsMatchIn(item)) return null
            val lookup = state.places[item] ?: state.places[item + "s"] ?: state.places[item.removeSuffix("s")]
            if (lookup == null && item !in known && item !in state.bag &&
                !personalItem.containsMatchIn(s) && !s.contains(" i ") && !s.startsWith("maine ") && !s.startsWith("मैंने ")) return null
            if (lookup == null) {
                // If an unstructured note in history mentions this item, let local RAG answer from it.
                val root = item.removeSuffix("s")
                val inNotes = root.length >= 3 && events.any { !it.isPrivate && it.kind == "note" && root in it.text.lowercase() }
                return if (inNotes) null else answer(unknown)
            }
            val unsupported = lookup.change.action == "clear" ||
                (s.startsWith("who ") && lookup.change.action != "give" && !lookup.change.value.startsWith("with "))
            return answer(if (unsupported) unknown else location(item, lookup), listOf(lookup.id))
        }
        val bag = state.bag
        val asksPending = pending.matches(s)
        if (alreadyPacked.matches(s)) {
            val done = bag.filterValues { it.change.action == "pack" }
            if (done.isEmpty()) return answer(say("Nothing is marked packed.", "अभी कुछ भी पैक नहीं हुआ।", "Abhi kuch bhi pack nahi hua."))
            val names = done.keys.joinToString()
            return answer(say("You packed $names.", "आपने $names पैक किया।", "Aapne $names pack kiya."), done.values.map { it.id })
        }
        // Status questions must be considered before the similarly worded packing updates.
        val check = when {
            asksPending -> null
            s.endsWith(" packed") || s.endsWith(" packed yet") || s.startsWith("did i pack ") || s.startsWith("have i packed ") ->
                packCheck.matchEntire(s)
            else -> hindiCheck.matchEntire(s) ?: hindiCheckTail.matchEntire(s)
        } ?: if (question) queryByTone.firstNotNullOfOrNull { it.matchEntire(s) } else null
        if (check != null) {
            val item = canonical(check.groupValues[1])
            val record = bag[item] ?: return answer(unknown)
            val verb = if (item in pluralItems) "are" else "is"
            val status = if (record.change.action == "pack")
                say("Your $item $verb packed.", "$item पैक हो गया।", "$item pack ho gaya.")
            else say("Your $item $verb still pending.", "$item पैक करना बाकी है।", "$item pack karna baaki hai.")
            return answer(status, listOf(record.id))
        }
        // On-device dictation often loses the final "ed" or splits "unpack" into two words.
        // Never infer new items or destructive operations from these ambiguous forms.
        spokenStatus.matchEntire(s)?.let { match ->
            val names = items(match.groupValues[2], state)
            if (names.isNotEmpty() && names.all { it in bag }) {
                val unpack = match.groupValues[1].startsWith("on ") || match.groupValues[1].startsWith("un ")
                val action = if (unpack) "unpack" else "pack"
                val label = if (unpack) "Still to pack" else "Packed"
                return PersonalResult("$label: ${names.joinToString()}.", names.map { Change(it, action) },
                    names.map { bag.getValue(it).id }.distinct())
            }
        }
        if (reset.matches(s)) return PersonalResult(say("Started a new packing list.", "नई पैकिंग लिस्ट शुरू की।", "Nayi packing list shuru ki."), listOf(Change("", "reset")))
        if (asksPending) {
            if (bag.isEmpty()) return answer(say("Your packing list is empty.", "लिस्ट खाली है।", "List khaali hai."))
            val left = bag.filterValues { it.change.action != "pack" }.keys
            val ids = bag.values.map { it.id }.asReversed()
            if (left.isEmpty()) return answer(say("Everything is packed.", "सब पैक हो गया।", "Sab pack ho gaya."), ids)
            val names = left.joinToString()
            val plural = names in pluralItems
            val verb = if (plural) "are" else "is"
            val pronoun = if (plural) "them" else "it"
            val summary = say(if (left.size == 1) "Only your $names $verb left." else "Still to pack: $names.",
                "$names पैक करना बाकी है।", "$names pack karna baaki hai.")
            val linked = left.mapNotNull { item ->
                state.places[item]?.takeUnless { it.change.action == "clear" }?.let { item to it }
            }
            val details = linked.map { (item, record) ->
                if (left.size == 1 && record.change.action == "place" && hindi == Language.ENGLISH)
                    "You told me you kept $pronoun ${record.change.value}."
                else location(item, record)
            }
            return answer((listOf(summary) + details).joinToString(" "), linked.map { it.second.id } + ids)
        }
        except.matchEntire(s)?.let {
            val pending = items(it.groupValues[2], state)
            val packed = items(it.groupValues[1], state) - pending.toSet()
            val changes = packed.map { Change(it, "pack") } + pending.map { Change(it, "unpack") }
            return PersonalResult("Still to pack: ${pending.joinToString()}.", changes,
                changes.mapNotNull { change -> bag[change.item]?.id }.distinct())
        }
        if (refusedAddition.containsMatchIn(s)) return answer(say("Nothing added.", "कुछ नहीं जोड़ा।", "Kuch nahi joda."))
        for ((action, rule) in bagRules) {
            val match = rule.matchEntire(s) ?: continue
            val names = items(match.groupValues[1], state)
            if (action == "unpack" && !s.startsWith("mark ") && !s.contains("pack") && !s.contains("पैक") &&
                names.none { it in bag }) break
            if (names.isEmpty() || names.any { notItem.containsMatchIn(it) || it in unspecific }) return answer(unknown)
            val changed = names.filter {
                when (action) {
                    "add" -> it !in bag
                    "remove" -> it in bag
                    else -> true
                }
            }
            val ids = names.mapNotNull { bag[it]?.id }.distinct()
            if (changed.isEmpty()) return answer(if (action == "remove") "I couldn't find that on your packing list." else "Already on your packing list.", ids)
            val label = when (action) {
                "add" -> say("Added to packing list", "लिस्ट में जोड़ा", "List mein joda")
                "remove" -> say("Removed from packing list", "लिस्ट से हटाया", "List se hataya")
                "pack" -> say("Packed", "पैक हो गया", "Pack ho gaya")
                else -> say("Still to pack", "बाकी है", "Baaki hai")
            }
            return PersonalResult("$label: ${changed.joinToString()}.", changed.map { Change(it, action) }, ids)
        }
        if (question) return null
        fun save(name: String, action: String, value: String = ""): PersonalResult? {
            val item = canonical(name)
            if (item.isBlank() || notItem.containsMatchIn(item) || abstract.containsMatchIn(item)) return null
            val ids = listOfNotNull(state.places[item]?.id)
            val reply = if (action == "clear") say("I no longer know where your $item is.", "अब मुझे $item की जगह नहीं पता।", "Ab mujhe $item ki jagah nahi pata.")
                else say("I'll remember that.", "याद रख लिया।", "Yaad rakh liya.")
            return PersonalResult(reply, listOf(Change(item, action, value)), ids)
        }
        negation.matchEntire(s)?.let { return save(it.groupValues[1].ifEmpty { it.groupValues[2] }, "clear") }
        relocation.matchEntire(s)?.let {
            val (item, dest) = it.destructured
            return if (dest.isBlank()) save(item, "clear") else save(item, "place", "at $dest")
        }
        remove.matchEntire(s)?.let { return save(it.groupValues[1], "clear") }
        (give.matchEntire(s) ?: giveHindi.matchEntire(s))?.let {
            return save(it.groupValues[1], "give", it.groupValues[2].replaceFirstChar(Char::titlecase))
        }
        (placed.matchEntire(s) ?: located.matchEntire(s))?.let {
            if (!s.startsWith("i ") && !raw.startsWith("remember ") && !possessive.containsMatchIn(s) &&
                canonical(it.groupValues[1]) !in known && canonical(it.groupValues[1]) !in state.places) return null
            val place = it.groupValues[2].replaceFirst(Regex("^to "), "at ").replaceFirst(Regex("^into "), "in ")
            return save(it.groupValues[1], "place", place)
        }
        hindiPlace.matchEntire(s)?.let {
            val (name, place, verb) = it.destructured
            if (!hindiVerb.matches(verb)) return null
            if (verb.startsWith("nahi") || verb.startsWith("नहीं")) return save(name, "clear")
            return save(name, "place", place)
        }
        return null
    }

    private val spokenStatus = Regex("""i ((?:(?:on|un) )?pack(?:ed)?) (.+)""")
}
