package com.bynapse.core

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

data class Change(val item: String, val action: String, val value: String = "")

/** Immutable evidence. Only ordinary notes have a Fact representation eligible for model context. */
data class Event(
    val id: String, val at: Long, val source: String, val text: String, val kind: String,
    val changes: List<Change> = emptyList(), val labels: List<String> = emptyList(),
    val ocr: String = "", val media: String = "", val isPrivate: Boolean = false,
    val previous: String = "",
    val planId: String = "",
) {
    val isRecording get() = kind == "voice" || kind == "screen"
    fun date(zone: ZoneId) = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()

    internal fun json() = JSONObject().put("id", id).put("at", at).put("source", source)
        .put("text", text).put("kind", kind).put("previous", previous).put("planId", planId)
        .put("labels", JSONArray(labels)).put("ocr", ocr).put("media", media).put("private", isPrivate)
        .put("changes", JSONArray(changes.map {
            JSONObject().put("item", it.item).put("action", it.action).put("value", it.value)
        }))

    companion object {
        internal fun load(obj: JSONObject): Event {
            val changes = obj.getJSONArray("changes")
            val labels = obj.getJSONArray("labels")
            return Event(obj.getString("id"), obj.getLong("at"), obj.getString("source"), obj.getString("text"),
                obj.getString("kind"), List(changes.length()) {
                    val row = changes.getJSONObject(it)
                    Change(row.getString("item"), row.getString("action"), row.getString("value"))
                }, List(labels.length(), labels::getString), obj.getString("ocr"), obj.getString("media"),
                obj.getBoolean("private"), obj.optString("previous"), obj.optString("planId"))
        }
    }
}

fun Fact.event() = Event("note-$id", savedAtMs, source, text, "note", isPrivate = isPrivate, previous = previous)
internal fun newId() = UUID.randomUUID().toString()
