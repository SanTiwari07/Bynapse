package com.bynapse.core

/** A label seen in several frames is still one observation, never a count. */
fun visualLabels(frames: List<List<String>>): List<String> =
    frames.flatten().map { it.trim().lowercase() }.filter { it.isNotEmpty() && it != "???" }.distinct()
