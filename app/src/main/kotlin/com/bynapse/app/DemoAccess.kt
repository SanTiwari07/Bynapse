package com.bynapse.app

import android.content.Context
import com.bynapse.core.CloudKind
import com.bynapse.core.DemoBudget
import com.bynapse.core.NotSentException
import org.json.JSONObject

/** No credentials in BuildConfig, resources, external storage, or the chat journal. */
internal class DemoAccess(context: Context) {
    private val file = MemoryFile(context, "demo-access.enc")

    private fun read() = if (BuildConfig.DEBUG) file.read()?.let(::JSONObject) else null
    private fun JSONObject.budget() = DemoBudget(getLong("start"), getInt("gemini"), getInt("live"), getInt("search"))
    private fun JSONObject.save(b: DemoBudget) {
        file.write(put("start", b.startMs).put("gemini", b.gemini).put("live", b.live).put("search", b.search).toString())
    }

    fun configured(): Set<String> = synchronized(lock) {
        runCatching {
            val current = read() ?: return emptySet()
            if (!current.budget().active(System.currentTimeMillis())) {
                clear()
                return emptySet()
            }
            names.filterTo(mutableSetOf()) { current.has(it) }
        }.getOrDefault(emptySet())
    }

    // Serialize all Buddy instances and persist the reservation before releasing the key.
    fun take(name: String, kind: CloudKind): String = synchronized(lock) {
        runCatching {
            val current = read() ?: return@runCatching null
            val budget = current.budget()
            val now = System.currentTimeMillis()
            if (!budget.active(now)) { clear(); return@runCatching null }
            val next = budget.reserve(kind, now) ?: return@runCatching null
            val key = current.getString(name)
            current.save(next)
            key
        }.getOrNull() ?: throw NotSentException("Demo credentials unavailable or limit reached")
    }

    fun install(keys: JSONObject) = synchronized(lock) {
        check(BuildConfig.DEBUG)
        val now = System.currentTimeMillis()
        val existing = read()?.budget()
        val clean = JSONObject()
        for (name in names) if (keys.has(name)) {
            val value = keys.getString(name)
            require(value.length in 8..512 && value.all { it.code in 33..126 })
            clean.put(name, value)
        }
        require(clean.length() > 0)
        clean.save(existing?.takeIf { it.active(now) } ?: DemoBudget(now))
    }

    fun clear() = synchronized(lock) {
        check(BuildConfig.DEBUG)
        // Keep only the counters until this window ends, including across re-provisioning.
        val previous = read()?.budget() ?: return@synchronized
        JSONObject().save(previous)
    }

    companion object {
        private val lock = Any()
        val names = listOf("GEMINI_API_KEY", "SERPER_API_KEY", "ZENSERP_API_KEY", "BRAVE_API_KEY")
    }
}
