package com.mikevols.star

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.ContactsContract
import android.provider.Telephony
import android.telephony.SmsManager
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.Properties
import javax.mail.Authenticator
import javax.mail.Flags
import javax.mail.Folder
import javax.mail.Message
import javax.mail.Multipart
import javax.mail.Part
import javax.mail.PasswordAuthentication
import javax.mail.Session
import javax.mail.Transport
import javax.mail.UIDFolder
import javax.mail.internet.InternetAddress
import javax.mail.internet.MimeMessage
import javax.mail.search.FlagTerm

/**
 * Everything Star can actually do on the phone. Each tool takes the JSON input Claude
 * sends and returns plain text that goes back to Claude.
 * onShowNote is called when a note should appear on screen.
 */
class Tools(
    private val ctx: Context,
    private val store: Store,
    private val onShowNote: (title: String, text: String) -> Unit
) {

    /** The tool list sent to Claude. */
    val definitions: JSONArray = JSONArray().apply {
        put(tool("check_email", "List recent emails. Checks every connected account unless one is named.",
            props("account" to str("Which account, by its name (e.g. 'work') or address. Leave out to check all accounts."),
                  "unread_only" to bool("Only unread emails. Default true."),
                  "count" to int("How many per account, default 5, max 15."))))
        put(tool("read_email", "Read the full text of one email from check_email.",
            props("id" to str("The id given by check_email.")), "id"))
        put(tool("send_email", "Send an email. Only call after Capitan has heard what will be sent and said yes.",
            props("to" to str("A contact name or an email address."),
                  "subject" to str("Subject line."),
                  "body" to str("The email text."),
                  "account" to str("Which account to send from. Leave out for the default.")), "to", "subject", "body"))
        put(tool("read_texts", "Read recent text messages from the phone's inbox.",
            props("from" to str("Only texts from this contact name or number. Leave out for all."),
                  "count" to int("How many, default 5, max 20."))))
        put(tool("send_text", "Send a text message. Only call after Capitan has heard what will be sent and said yes.",
            props("to" to str("A contact name or a phone number."),
                  "message" to str("The text to send.")), "to", "message"))
        put(tool("find_contact", "Look up a contact's phone numbers and email addresses.",
            props("name" to str("The contact's name.")), "name"))
        put(tool("save_note", "Create a note or replace a note's whole text. Use one note per job, e.g. 'Smith kitchen'.",
            props("title" to str("Note name."), "text" to str("Full note text. Put list items on separate lines.")), "title", "text"))
        put(tool("add_to_note", "Add lines to the end of a note, creating it if needed. Good for adding to a materials list.",
            props("title" to str("Note name."), "text" to str("Line(s) to add.")), "title", "text"))
        put(tool("remove_from_note", "Remove a line from a note, e.g. a material that's no longer needed.",
            props("title" to str("Note name."), "line" to str("The line, or words from it, to remove.")), "title", "line"))
        put(tool("show_note", "Open a note on the screen so Capitan can look at it, and return its text.",
            props("title" to str("Note name.")), "title"))
        put(tool("list_notes", "List the names of all saved notes.", props()))
        put(tool("remember", "Save a lasting fact about Capitan (likes, people in his life, how he works, his preferences) so you know it in future chats. Use it on your own whenever he tells you something worth keeping.",
            props("fact" to str("The fact, as one short sentence.")), "fact"))
        put(tool("forget", "Forget something you remembered about Capitan, when he asks or it's no longer true.",
            props("fact" to str("Words from the fact to forget.")), "fact"))
        put(tool("delete_note", "Delete a note. Only after Capitan has confirmed.",
            props("title" to str("Note name.")), "title"))
    }

    fun run(name: String, input: JSONObject): String = try {
        when (name) {
            "check_email" -> checkEmail(input.optString("account", ""), input.optBoolean("unread_only", true), input.optInt("count", 5).coerceIn(1, 15))
            "read_email" -> readEmail(input.getString("id"))
            "send_email" -> sendEmail(input.getString("to"), input.getString("subject"), input.getString("body"), input.optString("account", ""))
            "read_texts" -> readTexts(input.optString("from", ""), input.optInt("count", 5).coerceIn(1, 20))
            "send_text" -> sendText(input.getString("to"), input.getString("message"))
            "find_contact" -> findContact(input.getString("name"))
            "save_note" -> saveNote(input.getString("title"), input.getString("text"))
            "add_to_note" -> addToNote(input.getString("title"), input.getString("text"))
            "remove_from_note" -> removeFromNote(input.getString("title"), input.getString("line"))
            "show_note" -> showNote(input.getString("title"))
            "list_notes" -> listNotes()
            "delete_note" -> deleteNote(input.getString("title"))
            "remember" -> { val f = input.getString("fact").trim(); store.memory = (store.memory + f).distinct().takeLast(150); "Remembered." }
            "forget" -> { val w = input.getString("fact").lowercase(); val before = store.memory
                val after = before.filterNot { w in it.lowercase() }; store.memory = after
                if (after.size == before.size) "Nothing matched that." else "Forgotten." }
            else -> "Unknown tool $name."
        }
    } catch (e: Exception) {
        "That didn't work: ${e.message ?: e.javaClass.simpleName}"
    }

    // ---------------- email ----------------
    private fun session(a: MailAccount): Session {
        val p = Properties().apply {
            put("mail.store.protocol", "imaps")
            put("mail.imaps.host", a.imapHost); put("mail.imaps.port", a.imapPort.toString())
            put("mail.imaps.timeout", "20000"); put("mail.imaps.connectiontimeout", "15000")
            put("mail.smtp.host", a.smtpHost); put("mail.smtp.port", a.smtpPort.toString())
            put("mail.smtp.auth", "true")
            put("mail.smtp.timeout", "20000"); put("mail.smtp.connectiontimeout", "15000")
            if (a.smtpSsl) put("mail.smtp.ssl.enable", "true") else put("mail.smtp.starttls.enable", "true")
        }
        return Session.getInstance(p, object : Authenticator() {
            override fun getPasswordAuthentication() = PasswordAuthentication(a.email, a.password)
        })
    }

    private fun checkEmail(account: String, unreadOnly: Boolean, count: Int): String {
        val accounts = if (account.isBlank()) store.accounts else listOfNotNull(store.findAccount(account))
        if (accounts.isEmpty()) return if (store.accounts.isEmpty())
            "No email accounts are connected yet. Capitan can add them in Star's settings (long-press the mic)."
            else "No account matches '$account'. Connected: ${store.accounts.joinToString { it.label }}."
        val out = StringBuilder()
        val fmt = SimpleDateFormat("EEE MMM d, h:mm a", Locale.US)
        for (a in accounts) {
            try {
                val st = session(a).getStore("imaps"); st.connect(a.imapHost, a.email, a.password)
                val inbox = st.getFolder("INBOX"); inbox.open(Folder.READ_ONLY)
                val msgs: Array<Message> = if (unreadOnly) inbox.search(FlagTerm(Flags(Flags.Flag.SEEN), false)) else {
                    val n = inbox.messageCount; if (n == 0) emptyArray() else inbox.getMessages(maxOf(1, n - count + 1), n)
                }
                val recent = msgs.takeLast(count).reversed()
                out.append("${a.label} (${a.email}): ")
                if (recent.isEmpty()) out.append(if (unreadOnly) "no unread emails.\n" else "inbox is empty.\n")
                else {
                    out.append(if (unreadOnly) "${msgs.size} unread.\n" else "\n")
                    val uf = inbox as UIDFolder
                    for (m in recent) {
                        val from = (m.from?.firstOrNull() as? InternetAddress)?.let { it.personal ?: it.address } ?: "unknown"
                        out.append("- id ${a.email}|${uf.getUID(m)} | from $from | ${m.subject ?: "(no subject)"} | ${m.sentDate?.let { fmt.format(it) } ?: ""}\n")
                    }
                }
                inbox.close(false); st.close()
            } catch (e: Exception) {
                out.append("${a.label}: couldn't connect (${e.message}). The app password may be wrong.\n")
            }
        }
        return out.toString().trim()
    }

    private fun readEmail(id: String): String {
        val (email, uidStr) = id.split("|").let { if (it.size == 2) it[0] to it[1] else return "Bad email id." }
        val a = store.accounts.firstOrNull { it.email == email } ?: return "That account isn't connected anymore."
        val st = session(a).getStore("imaps"); st.connect(a.imapHost, a.email, a.password)
        val inbox = st.getFolder("INBOX"); inbox.open(Folder.READ_WRITE)
        val m = (inbox as UIDFolder).getMessageByUID(uidStr.toLong()) ?: run { st.close(); return "Couldn't find that email." }
        val from = (m.from?.firstOrNull() as? InternetAddress)?.let { "${it.personal ?: ""} <${it.address}>" } ?: "unknown"
        val text = textOf(m).replace(Regex("\\s+"), " ").take(3000)
        m.setFlag(Flags.Flag.SEEN, true)
        inbox.close(false); st.close()
        return "From: $from\nSubject: ${m.subject}\n\n$text"
    }

    private fun textOf(p: Part): String {
        if (p.isMimeType("text/plain")) return p.content.toString()
        if (p.isMimeType("text/html")) return p.content.toString().replace(Regex("<[^>]+>"), " ").replace("&nbsp;", " ")
        if (p.isMimeType("multipart/*")) {
            val mp = p.content as Multipart
            for (i in 0 until mp.count) if (mp.getBodyPart(i).isMimeType("text/plain")) return mp.getBodyPart(i).content.toString()
            for (i in 0 until mp.count) { val t = textOf(mp.getBodyPart(i)); if (t.isNotBlank()) return t }
        }
        return ""
    }

    private fun sendEmail(to: String, subject: String, body: String, account: String): String {
        val a = store.findAccount(account) ?: return "No email account is connected yet. Add one in Star's settings."
        val address = if ("@" in to) to else contactEmails(to).firstOrNull()
            ?: return "I couldn't find an email address for '$to' in your contacts."
        val msg = MimeMessage(session(a)).apply {
            setFrom(InternetAddress(a.email))
            setRecipients(Message.RecipientType.TO, InternetAddress.parse(address))
            setSubject(subject); setText(body); sentDate = Date()
        }
        Transport.send(msg)
        return "Sent to $address from ${a.label} (${a.email})."
    }

    // ---------------- texts ----------------
    private fun has(p: String) = ctx.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    private fun readTexts(from: String, count: Int): String {
        if (!has(Manifest.permission.READ_SMS)) return "I don't have permission to read texts. Allow SMS for Star in the phone's app settings."
        val numbers = if (from.isBlank()) emptyList() else if (from.any { it.isDigit() } && from.none { it.isLetter() }) listOf(from) else contactNumbers(from)
        if (from.isNotBlank() && numbers.isEmpty()) return "I couldn't find '$from' in your contacts."
        val out = StringBuilder(); var n = 0
        val fmt = SimpleDateFormat("EEE h:mm a", Locale.US)
        ctx.contentResolver.query(Telephony.Sms.Inbox.CONTENT_URI, arrayOf("address", "body", "date", "read"), null, null, "date DESC")?.use { c ->
            while (c.moveToNext() && n < count) {
                val addr = c.getString(0) ?: ""
                if (numbers.isNotEmpty() && numbers.none { sameNumber(it, addr) }) continue
                out.append("- from ${nameFor(addr) ?: addr} (${fmt.format(Date(c.getLong(2)))}${if (c.getInt(3) == 0) ", unread" else ""}): ${c.getString(1)}\n")
                n++
            }
        }
        return if (n == 0) "No texts found." else out.toString().trim()
    }

    private fun sendText(to: String, message: String): String {
        if (!has(Manifest.permission.SEND_SMS)) return "I don't have permission to send texts. Allow SMS for Star in the phone's app settings."
        val number = if (to.any { it.isDigit() } && to.none { it.isLetter() }) to else contactNumbers(to).firstOrNull()
            ?: return "I couldn't find a number for '$to' in your contacts."
        @Suppress("DEPRECATION")
        val sms = SmsManager.getDefault()
        sms.sendMultipartTextMessage(number, null, sms.divideMessage(message), null, null)
        return "Text sent to ${nameFor(number) ?: number}."
    }

    // ---------------- contacts ----------------
    private fun contactNumbers(name: String): List<String> {
        if (!has(Manifest.permission.READ_CONTACTS)) return emptyList()
        val out = mutableListOf<String>()
        ctx.contentResolver.query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER, ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME),
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?", arrayOf("%$name%"), null)?.use { c ->
            while (c.moveToNext()) c.getString(0)?.let { out += it }
        }
        return out.distinct()
    }

    private fun contactEmails(name: String): List<String> {
        if (!has(Manifest.permission.READ_CONTACTS)) return emptyList()
        val out = mutableListOf<String>()
        ctx.contentResolver.query(ContactsContract.CommonDataKinds.Email.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Email.ADDRESS),
            "${ContactsContract.Contacts.DISPLAY_NAME} LIKE ?", arrayOf("%$name%"), null)?.use { c ->
            while (c.moveToNext()) c.getString(0)?.let { out += it }
        }
        return out.distinct()
    }

    private fun nameFor(number: String): String? {
        if (!has(Manifest.permission.READ_CONTACTS) || number.isBlank()) return null
        val uri = android.net.Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, android.net.Uri.encode(number))
        return try { ctx.contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } } catch (e: Exception) { null }
    }

    private fun sameNumber(a: String, b: String): Boolean {
        val x = a.filter { it.isDigit() }.takeLast(10); val y = b.filter { it.isDigit() }.takeLast(10)
        return x.isNotEmpty() && x == y
    }

    private fun findContact(name: String): String {
        if (!has(Manifest.permission.READ_CONTACTS)) return "I don't have permission to see contacts. Allow Contacts for Star in the phone's app settings."
        val nums = contactNumbers(name); val mails = contactEmails(name)
        if (nums.isEmpty() && mails.isEmpty()) return "No contact matching '$name'."
        return "Numbers: ${nums.joinToString().ifBlank { "none" }}. Emails: ${mails.joinToString().ifBlank { "none" }}."
    }

    // ---------------- notes ----------------
    private fun saveNote(title: String, text: String): String {
        val all = store.notes(); val key = store.findNoteKey(title) ?: title.trim()
        all.put(key, text.trim()); store.saveNotes(all); onShowNote(key, text.trim())
        return "Saved note '$key'."
    }

    private fun addToNote(title: String, text: String): String {
        val all = store.notes(); val key = store.findNoteKey(title) ?: title.trim()
        val now = all.optString(key, "")
        val updated = if (now.isBlank()) text.trim() else now + "\n" + text.trim()
        all.put(key, updated); store.saveNotes(all); onShowNote(key, updated)
        return "Added to '$key'. It now reads:\n$updated"
    }

    private fun removeFromNote(title: String, line: String): String {
        val all = store.notes(); val key = store.findNoteKey(title) ?: return "No note called '$title'."
        val lines = all.getString(key).lines(); val l = line.lowercase()
        val keep = lines.filterNot { l in it.lowercase() }
        if (keep.size == lines.size) return "Couldn't find '$line' in '$key'."
        val updated = keep.joinToString("\n"); all.put(key, updated); store.saveNotes(all); onShowNote(key, updated)
        return "Removed it. '$key' now reads:\n$updated"
    }

    private fun showNote(title: String): String {
        val key = store.findNoteKey(title) ?: return "No note called '$title'. Notes: ${store.notes().keys().asSequence().joinToString().ifBlank { "none yet" }}."
        val text = store.notes().getString(key); onShowNote(key, text)
        return "Showing '$key' on screen:\n$text"
    }

    private fun listNotes(): String = store.notes().keys().asSequence().toList().let {
        if (it.isEmpty()) "No notes yet." else "Notes: ${it.joinToString()}."
    }

    private fun deleteNote(title: String): String {
        val all = store.notes(); val key = store.findNoteKey(title) ?: return "No note called '$title'."
        all.remove(key); store.saveNotes(all); return "Deleted '$key'."
    }

    // ---------------- helpers for building tool schemas ----------------
    private fun tool(name: String, desc: String, properties: JSONObject, vararg required: String) = JSONObject()
        .put("name", name).put("description", desc)
        .put("input_schema", JSONObject().put("type", "object").put("properties", properties).put("required", JSONArray(required.toList())))
    private fun props(vararg p: Pair<String, JSONObject>) = JSONObject().apply { p.forEach { put(it.first, it.second) } }
    private fun str(d: String) = JSONObject().put("type", "string").put("description", d)
    private fun int(d: String) = JSONObject().put("type", "integer").put("description", d)
    private fun bool(d: String) = JSONObject().put("type", "boolean").put("description", d)
}
