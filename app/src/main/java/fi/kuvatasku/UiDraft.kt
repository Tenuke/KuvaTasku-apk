package fi.kuvatasku

import android.content.Context
import android.os.Bundle
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** Large drafts stay private and survive process death; Binder carries only a key.
 * JSON is deliberately used instead of persisting Android Parcel representations.
 * Drafts are retained for recovery, independently of committed collection content. */
object UiDraft {
    private val owners = java.util.WeakHashMap<Context, String>()
    private fun file(context: Context, key: String): AtomicFile {
        require(UUID.fromString(key).toString() == key)
        return AtomicFile(File(File(context.filesDir, "ui-drafts").apply { mkdirs() }, key))
    }
    fun save(context: Context, state: Bundle, reuse: Boolean = true) {
        val key = state.getString("private_draft") ?: if (!reuse) UUID.randomUUID().toString() else synchronized(owners) { owners.getOrPut(context) { UUID.randomUUID().toString() } }
        val json = JSONObject()
        val keys = state.keySet().toList().filter { it != "private_draft" && !it.startsWith("android:") }
        keys.forEach { name ->
            @Suppress("DEPRECATION") val value = state.get(name)
            when (value) {
                is String, is Int, is Boolean -> json.put(name, value)
                is ArrayList<*> -> json.put(name, JSONArray(value))
                null -> json.put(name, JSONObject.NULL)
            }
        }
        val atomic = file(context, key)
        val stream = atomic.startWrite()
        try { stream.write(json.toString().toByteArray(Charsets.UTF_8)); atomic.finishWrite(stream) }
        catch (error: Throwable) { atomic.failWrite(stream); throw error }
        json.keys().forEach { state.remove(it) }
        state.putString("private_draft", key)
    }
    fun restore(context: Context, state: Bundle?): Bundle? {
        val key = state?.getString("private_draft") ?: return state
        synchronized(owners) { owners[context] = key }
        val json = JSONObject(file(context, key).openRead().bufferedReader().use { it.readText() })
        return Bundle(state).apply {
            json.keys().forEach { name -> when(val value = json.get(name)) {
                is String -> putString(name, value)
                is Int -> putInt(name, value)
                is Boolean -> putBoolean(name, value)
                is JSONArray -> if (name == "textIndices") putIntegerArrayList(name, ArrayList((0 until value.length()).map { value.getInt(it) }))
                    else putStringArrayList(name, ArrayList((0 until value.length()).map { value.getString(it) }))
            } }
        }
    }
}
