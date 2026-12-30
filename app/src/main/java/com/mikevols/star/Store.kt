package com.mikevols.star

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** One email account Star can read from and send from. */
data class MailAccount(
    val label: String,       // what you call it: "work", "personal"
    val email: String,
    val password: String,    // an app password, not the normal sign-in password
    val imapHost: String, val imapPort: Int,
    val smtpHost: String, val smtpPort: Int, val smtpSsl: Boolean,
    val isDefault: Boolean
) {
    fun toJson(): JSONObject = JSONObject()
        .put("label", label).put("email", email).put("password", password)
        .put("imapHost", imapHost).put("imapPort", imapPort)
        .put("smtpHost", smtpHost).put("smtpPort", smtpPort).put("smtpSsl", smtpSsl)
        .put("isDefault", isDefault)

    companion object {
        fun fromJson(o: JSONObject) = MailAccount(
            o.getString("label"), o.getString("email"), o.getString("password"),
            o.getString("imapHost"), o.getInt("imapPort"),
            o.getString("smtpHost"), o.getInt("smtpPort"), o.getBoolean("smtpSsl"),
            o.optBoolean("isDefault")
        )

        /** Server settings for the common providers. */
        fun preset(provider: String): Triple<Pair<String, Int>, Pair<String, Int>, Boolean>? = when (provider) {
            "gmail" -> Triple("imap.gmail.com" to 993, "smtp.gmail.com" to 465, true)
            "yahoo" -> Triple("imap.mail.yahoo.com" to 993, "smtp.mail.yahoo.com" to 465, true)
            "icloud" -> Triple("imap.mail.me.com" to 993, "smtp.mail.me.com" to 587, false)
            "outlook" -> Triple("outlook.office365.com" to 993, "smtp.office365.com" to 587, false)
            "aol" -> Triple("imap.aol.com" to 993, "smtp.aol.com" to 465, true)
            else -> null
        }
    }
}

/** What Star starts out knowing, from the chats where she was designed. */
val SEED = listOf(
    "His name is Mike and he goes by Bone, so call him Bone. (His Xbox handle is Bon Capitan.)",
    "He lives in the US Central time zone.",
    "His phone is a Samsung Galaxy Note 20 and his computer is a Chromebook.",
    "He works jobs (trade work) and keeps a materials list for each job.",
    "He likes Irish things: Celtic skulls, the Irish flag, green, white and orange.",
    "He has a project called Siopa Studios.",
    "He likes things short and to the point, and gets annoyed by long explanations.",
    "He named you Star because it's one easy word to say."
)

/** Settings and secrets, kept encrypted on the phone. Notes live in a plain file. */
class Store(private val ctx: Context) {

    private val prefs: SharedPreferences by lazy {
        try {
            val key = MasterKey.Builder(ctx).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
            EncryptedSharedPreferences.create(
                ctx, "star_secure", key,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        } catch (e: Exception) {
            ctx.getSharedPreferences("star_fallback", Context.MODE_PRIVATE)
        }
    }

    var apiKey: String
        get() = prefs.getString("key", "").orEmpty()
        set(v) = prefs.edit().putString("key", v.trim()).apply()

    /** Where Bone is, worked out from the phone (city level only), e.g. "Springfield, Missouri". */
    var city: String
        get() = prefs.getString("city", "").orEmpty().ifBlank { "Crestview" }   // Bone's home town until the phone says otherwise
        set(v) = prefs.edit().putString("city", v).apply()
    var region: String
        get() = prefs.getString("region", "").orEmpty().ifBlank { "Florida" }
        set(v) = prefs.edit().putString("region", v).apply()

    var falKey: String
        get() = prefs.getString("fal", "").orEmpty()
        set(v) = prefs.edit().putString("fal", v.trim()).apply()

    var studioVoice: String
        get() = prefs.getString("studioVoice", "Ashley (en)") ?: "Ashley (en)"
        set(v) = prefs.edit().putString("studioVoice", v).apply()

    var geminiKey: String
        get() = prefs.getString("gemini", "").orEmpty()
        set(v) = prefs.edit().putString("gemini", v.trim()).apply()

    var geminiModel: String?
        get() = prefs.getString("geminiModel", null)
        set(v) = prefs.edit().putString("geminiModel", v).apply()

    /** The switch in settings: Google's live voice does the hearing, thinking and talking. */
    var live: Boolean
        get() = prefs.getBoolean("live", false)
        set(v) = prefs.edit().putBoolean("live", v).apply()

    var liveVoice: String
        get() = prefs.getString("liveVoice", "Sulafat") ?: "Sulafat"
        set(v) = prefs.edit().putString("liveVoice", v).apply()

    /** "natural" = Google's AI voice (free key), "phone" = the phone's built-in voice. */
    var voiceMode: String
        get() = prefs.getString("voiceMode", "natural") ?: "natural"
        set(v) = prefs.edit().putString("voiceMode", v).apply()

    var naturalVoice: String
        get() = prefs.getString("naturalVoice", "Algenib") ?: "Algenib"
        set(v) = prefs.edit().putString("naturalVoice", v).apply()

    var voice: String?
        get() = prefs.getString("voice", null)
        set(v) = prefs.edit().putString("voice", v).apply()

    var accounts: List<MailAccount>
        get() {
            val arr = JSONArray(prefs.getString("accounts", "[]"))
            return (0 until arr.length()).map { MailAccount.fromJson(arr.getJSONObject(it)) }
        }
        set(list) {
            val arr = JSONArray(); list.forEach { arr.put(it.toJson()) }
            prefs.edit().putString("accounts", arr.toString()).apply()
        }

    fun findAccount(name: String?): MailAccount? {
        val all = accounts
        if (all.isEmpty()) return null
        if (name.isNullOrBlank()) return all.firstOrNull { it.isDefault } ?: all.first()
        val n = name.lowercase()
        return all.firstOrNull { it.label.lowercase() == n || it.email.lowercase() == n }
            ?: all.firstOrNull { n in it.label.lowercase() || n in it.email.lowercase() || it.label.lowercase() in n }
    }

    // ----- what Star knows about him -----
    var memory: List<String>
        get() {
            val raw = prefs.getString("memory", null) ?: return SEED
            val arr = JSONArray(raw)
            return (0 until arr.length()).map { arr.getString(it) }.map {
                if ("call him Capitan" in it) "His name is Mike and he goes by Bone, so call him Bone. (His Xbox handle is Bon Capitan.)" else it
            }
        }
        set(list) = prefs.edit().putString("memory", JSONArray(list).toString()).apply()

    // ----- notes -----
    private val notesFile get() = File(ctx.filesDir, "notes.json")

    fun notes(): JSONObject {
        val o = try { JSONObject(notesFile.readText()) } catch (e: Exception) { JSONObject() }
        // One-time cleanup Bone asked for: take the prices and totals out of the job folders, keep the items.
        val flag = File(ctx.filesDir, "prices_removed")
        if (!flag.exists()) {
            val priced = Regex("""^(.*?),?\s*\$[\d.,]+\s*(each|ea)?\s*[x×]\s*(\d+)\s*=\s*\$[\d.,]+\s*$""", RegexOption.IGNORE_CASE)
            for (k in o.keys().asSequence().toList()) {
                val lines = o.getString(k).lines().filterNot { it.trim().matches(Regex("""(?i)^(running\s+)?total:?\s*\$.*""")) }
                    .map { l -> priced.find(l.trim())?.let { "${it.groupValues[1].trim()} x ${it.groupValues[3]}" } ?: l }
                o.put(k, lines.joinToString("\n").trim())
            }
            try { notesFile.writeText(o.toString()) } catch (e: Exception) {}
            flag.writeText("1")
        }
        return o
    }

    fun saveNotes(o: JSONObject) = notesFile.writeText(o.toString())

    // ----- folders that add themselves up -----
    private val totalsFile get() = File(ctx.filesDir, "totals.json")
    private fun totals(): JSONObject = try { JSONObject(totalsFile.readText()) } catch (e: Exception) { JSONObject() }
    fun addsUp(key: String): Boolean = totals().let { if (it.has(key)) it.optBoolean(key) else Totals.byName(key) }
    fun setAddsUp(key: String, on: Boolean?) { totalsFile.writeText(totals().apply { if (on == null) remove(key) else put(key, on) }.toString()) }

    // ----- photos kept in job folders -----
    val photoDir: File get() = File(ctx.filesDir, "photos").apply { mkdirs() }
    private val photosFile get() = File(ctx.filesDir, "photos.json")
    fun notePhotos(): JSONObject = try { JSONObject(photosFile.readText()) } catch (e: Exception) { JSONObject() }
    fun photosFor(key: String): List<File> = notePhotos().optJSONArray(key)?.let { a -> (0 until a.length()).map { File(photoDir, a.getString(it)) }.filter { it.exists() } }.orEmpty()
    var lastPhoto: String
        get() = try { File(ctx.filesDir, "lastphoto.txt").readText() } catch (e: Exception) { "" }
        set(v) { File(ctx.filesDir, "lastphoto.txt").writeText(v) }

    /** Puts a photo (file name inside photoDir) into a job folder, making the folder if it doesn't exist. Returns the folder name. */
    fun attachPhoto(title: String, fileName: String): String {
        val all = notes(); val key = findNoteKey(title) ?: title.trim()
        if (!all.has(key)) { all.put(key, ""); saveNotes(all) }
        val p = notePhotos(); val a = p.optJSONArray(key) ?: JSONArray()
        var dup = false; for (i in 0 until a.length()) if (a.getString(i) == fileName) dup = true
        if (!dup) a.put(fileName)
        p.put(key, a); photosFile.writeText(p.toString())
        return key
    }

    /** Removes one photo from a job folder and deletes it from Star. */
    fun removePhoto(key: String, fileName: String): Boolean {
        val p = notePhotos(); val a = p.optJSONArray(key) ?: return false
        val keep = JSONArray(); var found = false
        for (i in 0 until a.length()) if (a.getString(i) == fileName) found = true else keep.put(a.getString(i))
        if (!found) return false
        p.put(key, keep); photosFile.writeText(p.toString()); File(photoDir, fileName).delete(); File(photoDir, "thumb_$fileName").delete(); return true
    }

    /** Moves photo number `from` so it ends up at position `to` (both start at 1). */
    fun movePhoto(key: String, from: Int, to: Int): Boolean {
        val p = notePhotos(); val a = p.optJSONArray(key) ?: return false
        val list = (0 until a.length()).map { a.getString(it) }.toMutableList()
        if (from !in 1..list.size) return false
        val item = list.removeAt(from - 1)
        list.add((to - 1).coerceIn(0, list.size), item)
        p.put(key, JSONArray(list)); photosFile.writeText(p.toString()); return true
    }

    fun dropPhotos(key: String) {
        val p = notePhotos(); p.optJSONArray(key)?.let { a -> for (i in 0 until a.length()) { File(photoDir, a.getString(i)).delete(); File(photoDir, "thumb_" + a.getString(i)).delete() } }
        p.remove(key); photosFile.writeText(p.toString())
    }

    /** Finds a note by a loose name match ("smith" finds "Smith kitchen"). */
    fun findNoteKey(title: String): String? {
        val all = notes(); val t = title.trim().lowercase()
        val keys = all.keys().asSequence().toList()
        return keys.firstOrNull { it.lowercase() == t }
            ?: keys.firstOrNull { t in it.lowercase() || it.lowercase() in t }
    }
}
