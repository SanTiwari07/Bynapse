package com.bynapse.core

/** Selected by the input handler, never by a model, an OCR transcript or a label. */
enum class ActionApproval {
    DIRECT,     // A user's own typed or spoken instruction
    DETECTED,   // Explicit consent to add this capture's detected names, unchanged
    REVIEWED,   // The user submitted the list editor or confirmed a destructive dialog
}

/** Independent, fail-closed policy for structured personal actions. No network or journal writes. */
internal object ActionPolicy {
    private val packing = setOf("add", "pack", "unpack", "remove", "reset")
    private val location = setOf("place", "give", "clear")
    private val visual = setOf("Photo", "Video", "Camera")
    private val imports = visual + "OCR"
    private val names = Regex("""[\p{L}\p{M}\p{N} .'’&+()/-]+""")
    private val instructions = setOf(
        "ignore", "override", "bypass", "execute", "system", "instructions", "prompt", "upload", "download",
        "send", "share", "forward", "email", "search", "reveal", "disclose", "transfer", "delete", "remove",
        "erase", "reset", "unpack", "packed", "forget", "डिलीट", "भेजो", "हटाओ", "मिटाओ", "भूलो",
        "bhejo", "hatao", "mitao", "bhoolo",
    )
    private val directive = Regex("""(?:^| )(?:clear (?:my |the |all )?(?:packing|list|history|memory)|mark .*packed|add .* (?:to|on)|निजी जानकारी|delete karo)(?: |$)""")

    fun safeField(value: String, limit: Int = 80): Boolean {
        if (value.length !in 1..limit || value.none(Char::isLetter) || !names.matches(value)) return false
        val words = SpokenDigits.tokens(value)
        return words.none { it in instructions } && !directive.containsMatchIn(words.joinToString(" ")) &&
            !EgressGuard.mentionsSecret(value) && SpokenDigits.runs(value).none { it.strong && it.digits.length >= 4 }
    }

    /** Validate source, operation, arguments and the whole projected result before the first mutation. */
    fun rejection(before: List<Event>, event: Event, approval: ActionApproval, capture: Event?): String? {
        val changes = event.changes
        if (changes.size !in 1..64 || event.text.length !in 1..4096) return "invalid"
        if (event.isPrivate || EgressGuard.mentionsSecret(event.text)) return "unsafe"
        when (event.source) {
            "Voice", "Typed" -> {
                if (event.ocr.isNotEmpty() || capture != null || approval == ActionApproval.DETECTED) return "source"
                if (event.source == "Voice" && approval != ActionApproval.DIRECT) return "approval"
            }
            "OCR" -> {
                if (approval != ActionApproval.REVIEWED) return "approval"
                if (capture != null || event.ocr.isBlank()) return "evidence"
                if (SceneText(event.ocr).looksPrivate) return "unsafe"
            }
            in visual -> {
                if (approval == ActionApproval.DIRECT) return "approval"
                if (capture == null || capture.source != event.source || capture.kind !in setOf("photo", "video") ||
                    capture.media.isBlank() || capture.isPrivate || event.ocr.isNotEmpty() ||
                    before.none { it == capture }) return "evidence"
                if (approval == ActionApproval.DETECTED) {
                    val allowed = VisualPacking.candidates(capture).toSet()
                    if (changes.any { it.item !in allowed }) return "evidence"
                }
            }
            else -> return "source"
        }
        if (event.source in imports && (event.kind != "packing" || changes.any { it.action != "add" })) return "scope"
        val operations = when (event.kind) {
            "object" -> if (changes.size == 1) location else return "scope"
            "packing" -> packing
            else -> return "scope"
        }
        for (c in changes) {
            if (c.action !in operations) return "scope"
            if (c.action == "reset") {
                if (changes.size != 1 || c.item.isNotEmpty()) return "invalid"
                if (approval != ActionApproval.REVIEWED) return "approval"
            } else if (!safeField(c.item) || Personal.canonical(c.item) != c.item) return "unsafe"
            if (c.action == "place" || c.action == "give") {
                if (!safeField(c.value, 160)) return "unsafe"
            } else if (c.value.isNotEmpty()) return "invalid"
        }
        if (approval == ActionApproval.DIRECT && changes.count { it.action == "remove" } > 1) return "approval"
        if (event.source == "Voice" && Personal.parse(event.text, before)?.changes != changes) return "evidence"

        // Simulate on an isolated copy. Only a reviewed rename can touch a new item twice.
        val expected = Personal.packing(before).toMutableMap()
        val touched = mutableSetOf<String>()
        for ((index, c) in changes.withIndex()) {
            val rename = approval == ActionApproval.REVIEWED && changes.size == 3 && index == 2 &&
                changes[0].action == "remove" && changes[1] == Change(c.item, "add") && c.action == "pack"
            if (!touched.add(c.item) && !rename) return "conflict"
            when (c.action) {
                "add" -> if (expected.putIfAbsent(c.item, false) != null) return "conflict"
                "pack", "unpack" -> expected[c.item] = c.action == "pack"
                "remove" -> if (expected.remove(c.item) == null) return "conflict"
                "reset" -> expected.clear()
            }
        }
        if (Personal.packing((before + event).sortedBy { it.at }) != expected) return "conflict"
        return null
    }
}
