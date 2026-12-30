package com.mikevols.star

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.AlarmClock
import android.provider.CalendarContract
import java.util.Calendar
import java.util.TimeZone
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
    private val onShowNote: (title: String, text: String) -> Unit,
    private val onTakePhoto: (purpose: String, note: String) -> Unit = { _, _ -> }
) {

    private val hidden = setOf("check_email", "read_email", "send_email")   // email turned off at Bone's request

    /** The tool list sent to the brain. */
    val definitions: JSONArray get() = JSONArray().also { out ->
        for (i in 0 until all.length()) all.getJSONObject(i).let { if (it.getString("name") !in hidden) out.put(it) }
    }

    private val all: JSONArray = JSONArray().apply {
        put(tool("check_email", "List recent emails. Checks every connected account unless one is named.",
            props("account" to str("Which account, by its name (e.g. 'work') or address. Leave out to check all accounts."),
                  "unread_only" to bool("Only unread emails. Default true."),
                  "count" to int("How many per account, default 5, max 15."))))
        put(tool("read_email", "Read the full text of one email from check_email.",
            props("id" to str("The id given by check_email.")), "id"))
        put(tool("send_email", "Send an email. Only call after Bone has heard what will be sent and said yes.",
            props("to" to str("A contact name or an email address."),
                  "subject" to str("Subject line."),
                  "body" to str("The email text."),
                  "account" to str("Which account to send from. Leave out for the default.")), "to", "subject", "body"))
        put(tool("read_texts", "Read recent text messages from the phone's inbox.",
            props("from" to str("Only texts from this contact name or number. Leave out for all."),
                  "count" to int("How many, default 5, max 20."))))
        put(tool("send_text", "Send a text message. Only call after Bone has heard what will be sent and said yes.",
            props("to" to str("A contact name or a phone number."),
                  "message" to str("The text to send.")), "to", "message"))
        put(tool("find_contact", "Look up a contact's phone numbers and email addresses.",
            props("name" to str("The contact's name.")), "name"))
        put(tool("save_note", "Create a note or replace a note's whole text. Use one note per job, e.g. 'Smith kitchen'.",
            props("title" to str("Note name."), "text" to str("Full note text. Put list items on separate lines.")), "title", "text"))
        put(tool("add_to_note", "Add lines to the end of a note, creating it if needed. Good for adding to a materials list. Write what he says; no prices unless he asked for pricing.",
            props("title" to str("Note name."), "text" to str("Line(s) to add.")), "title", "text"))
        put(tool("remove_from_note", "Remove a line from a note, e.g. a material that's no longer needed.",
            props("title" to str("Note name."), "line" to str("The line, or words from it, to remove.")), "title", "line"))
        put(tool("show_note", "Open a note on the screen so Bone can look at it, and return its text.",
            props("title" to str("Note name.")), "title"))
        put(tool("mark_paid", "Cross a line off a folder's list because it's been paid (or, on a materials or to-do list, got or done). Paid lines come out of the total. Set paid to false to put one back.",
            props("title" to str("Folder name."), "which" to str("The line's words or amount, like '125' or 'Monday'. '#2' means the second line. 'last' or 'all' work too."), "paid" to bool("true to cross off, false to undo. Default true.")), "title", "which"))
        put(tool("change_line", "Change one line in a folder's list, like fixing an amount or adding a day to it. The rest stays put.",
            props("title" to str("Folder name."), "which" to str("The line's words or amount now, or '#2' for the second line, or 'last'."), "new_text" to str("What the whole line should say.")), "title", "which", "new_text"))
        put(tool("make_spreadsheet", "Open a folder as a spreadsheet right here in Star, with what-for, amount and paid columns and a total he can add to by hand. Makes the folder if there isn't one. This is what he wants when he says spreadsheet. Only when he asks to email or send it somewhere, set send to true: that makes a file and opens the share menu.",
            props("title" to str("Folder name."), "send" to bool("true only if he asked to email, send or export it.")), "title"))
        put(tool("folder_total", "Turn a folder's running total on or off, or just get the total. The app does the adding and shows it under the list. Use 'on' when he wants a list added up, 'get' when he asks what it comes to.",
            props("title" to str("Folder name."), "do" to str("on, off or get")), "title", "do"))
        put(tool("list_notes", "List the names of all saved notes.", props()))
        put(tool("make_call", "Phone someone. Say who you're calling first; no need to ask permission unless the name is unclear.",
            props("to" to str("A contact name or a phone number.")), "to"))
        put(tool("set_alarm", "Set an alarm in the phone's clock app.",
            props("hour" to int("Hour, 0-23."), "minute" to int("Minute, 0-59."),
                  "label" to str("Optional label."),
                  "days" to str("Optional repeat days, e.g. 'mon,tue,wed,thu,fri'. Leave out for a one-time alarm.")), "hour", "minute"))
        put(tool("set_timer", "Start a countdown timer.",
            props("minutes" to int("Length in minutes."), "label" to str("Optional label.")), "minutes"))
        put(tool("list_events", "List what's on Bone's calendar.",
            props("from_date" to str("Start date YYYY-MM-DD. Leave out for today."),
                  "days" to int("How many days to cover, default 7."))))
        put(tool("add_event", "Put something on Bone's calendar. The phone will remind him before it starts.",
            props("title" to str("What it is."),
                  "start" to str("Local start time, YYYY-MM-DDTHH:MM. For an all-day item use just YYYY-MM-DD."),
                  "minutes" to int("How long, default 60."),
                  "location" to str("Optional place."),
                  "remind_minutes_before" to int("Minutes before to remind him, default 30.")), "title", "start"))
        put(tool("delete_event", "Remove an event from the calendar. Only after he confirms.",
            props("title" to str("Words from the event's title."), "date" to str("The event's date, YYYY-MM-DD.")), "title", "date"))
        put(tool("remind_me", "Remind Bone about something at a set time (a phone notification with sound).",
            props("when" to str("Local time, YYYY-MM-DDTHH:MM."), "what" to str("What to remind him about.")), "when", "what"))
        put(tool("web_search", "Look something up on the internet: news, weather, sports scores, prices, store hours, how-to, or any fact that may have changed or that you're not sure of.",
            props("query" to str("What to look up, as you'd type it into Google.")), "query"))
        put(tool("show_on_screen", "Pop something up on Bone's screen when he wants to see it: pictures, a map or directions, videos, search results, or a web page.",
            props("what" to str("What to show, e.g. 'pictures of a 1969 Camaro', 'Home Depot near me', or a web address."),
                  "kind" to str("One of: images, map, directions, videos, web, page. Use 'page' only for a web address.")), "what", "kind"))
        put(tool("take_photo", "Open the camera so Bone can snap a photo (a price tag, a part, a measurement, a receipt, the job site). If he wants the picture kept in a job folder, give the folder name in 'note' and it's saved there automatically (the folder is made if needed). For pricing, leave 'note' empty and you'll get the photo in his next message.",
            props("purpose" to str("What the photo is for, e.g. 'price for the Smith job'."),
                  "note" to str("Job folder to save it in, e.g. 'Smith job'. Empty if he only wants it priced or looked at.")), "purpose"))
        put(tool("delete_photos", "Delete photos from a job folder in Star. Confirm with Bone first unless it's just the last one.",
            props("title" to str("The job folder."), "which" to str("Photo numbers as shown on screen, e.g. '1,2,5', or 'last', or 'all'.")), "title", "which"))
        put(tool("move_photo", "Reorder photos in a job folder. 'Put 6 between 4 and 5' or 'put 6 after 4' means from 6 to 5. 'Put 2 after 4' means from 2 to 4 (moving a photo later shifts the ones it passes down). 'Put 6 before 2' means from 6 to 2. 'Make 3 first' means from 3 to 1.",
            props("title" to str("The job folder."), "from" to JSONObject().put("type", "integer").put("description", "The photo's current number."),
                  "to" to JSONObject().put("type", "integer").put("description", "The number it should become.")), "title", "from", "to"))
        put(tool("share_photos", "Shrink photos from a job folder to 25% size (small enough to email) and open the share menu so Bone can pick his email app. Use when he wants to email or send job pictures.",
            props("title" to str("The job folder."), "which" to str("Photo numbers as shown on screen, e.g. '1,3,4', or 'all'. Default 'all'.")), "title"))
        put(tool("add_photo_to_note", "Save the last photo Bone took into a job folder (made if needed). Use it when he says to put that picture in a job.",
            props("title" to str("The job folder, e.g. 'Smith job'.")), "title"))
        put(tool("remember", "Save a lasting fact about Bone (likes, people in his life, how he works, his preferences) so you know it in future chats. Use it on your own whenever he tells you something worth keeping.",
            props("fact" to str("The fact, as one short sentence.")), "fact"))
        put(tool("forget", "Forget something you remembered about Bone, when he asks or it's no longer true.",
            props("fact" to str("Words from the fact to forget.")), "fact"))
        put(tool("clear_notes", "Erase the written notes in a job folder but KEEP its photos. Use this when he says delete/clear the notes. To remove only certain lines use remove_from_note.",
            props("title" to str("The job folder.")), "title"))
        put(tool("delete_note", "Delete a WHOLE job folder: its notes AND all its photos. Only when he clearly says to delete the whole folder or job. Never for 'delete the notes' (use clear_notes) or 'delete the pictures' (use delete_photos). The first call only asks; it does the delete on a later turn after he says yes.",
            props("title" to str("The job folder.")), "title"))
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
            "mark_paid" -> markPaid(input.getString("title"), input.getString("which"), input.optBoolean("paid", true))
            "change_line" -> changeLine(input.getString("title"), input.getString("which"), input.getString("new_text"))
            "make_spreadsheet" -> makeSheet(input.getString("title"), input.optBoolean("send", false))
            "folder_total" -> folderTotal(input.getString("title"), input.optString("do", "get"))
            "list_notes" -> listNotes()
            "clear_notes" -> { val all = store.notes(); val key = store.findNoteKey(input.getString("title"))
                if (key == null) "No folder called '${input.getString("title")}'." else { all.put(key, ""); store.saveNotes(all); showNote(key)
                    "Erased the notes in '$key'. Its ${store.photosFor(key).size} photos are untouched." } }
            "delete_note" -> { val key = store.findNoteKey(input.getString("title"))
                if (key == null) "No folder called '${input.getString("title")}'."
                else if (pendingDelete == key && turn > pendingTurn) { pendingDelete = ""; deleteNote(key) }
                else { pendingDelete = key; pendingTurn = turn
                    "NOT deleted yet. Ask Bone: 'Delete the whole $key folder, notes and all ${store.photosFor(key).size} photos?' Only if he says yes, call delete_note again." } }
            "make_call" -> makeCall(input.getString("to"))
            "set_alarm" -> setAlarm(input.getInt("hour"), input.getInt("minute"), input.optString("label", ""), input.optString("days", ""))
            "set_timer" -> setTimer(input.getInt("minutes"), input.optString("label", ""))
            "list_events" -> listEvents(input.optString("from_date", ""), input.optInt("days", 7).coerceIn(1, 60))
            "add_event" -> addEvent(input.getString("title"), input.getString("start"), input.optInt("minutes", 60), input.optString("location", ""), input.optInt("remind_minutes_before", 30))
            "delete_event" -> deleteEvent(input.getString("title"), input.getString("date"))
            "remind_me" -> addEvent("Reminder: " + input.getString("what"), input.getString("when"), 15, "", 0).replace("Added", "Reminder set:")
            "web_search" -> webSearch(input.getString("query"))
            "take_photo" -> { val n = input.optString("note", ""); onTakePhoto(input.optString("purpose", ""), n)
                if (n.isNotBlank()) "The camera is opening. The camera keeps reopening after each shot so he can take as many as he wants; every one goes into the '$n' folder in Star and his phone's Pictures/Star folder. He presses back on the camera when he's done. Tell him that in one short sentence."
                else "The camera is open. Tell him to snap it; the photo comes in his next message." }
            "delete_photos" -> { val key = store.findNoteKey(input.getString("title"))
                if (key == null) "No folder called '${input.getString("title")}'." else {
                    val pics = store.photosFor(key)
                    if (pics.isEmpty()) "There are no photos in '$key'." else {
                        val gone = pickPhotos(pics, input.optString("which", "last"))
                        if (gone.isEmpty()) "Those numbers don't match. '$key' has photos 1 to ${pics.size}." else {
                        gone.forEach { store.removePhoto(key, it.name) }; showNote(key)
                        "Deleted ${gone.size} photo${if (gone.size == 1) "" else "s"} from '$key'. (Copies in his phone's Gallery stay until he deletes them there.)" } } } }
            "move_photo" -> { val key = store.findNoteKey(input.getString("title"))
                if (key == null) "No folder called '${input.getString("title")}'."
                else if (store.movePhoto(key, input.getInt("from"), input.getInt("to"))) { showNote(key); "Moved photo ${input.getInt("from")} to spot ${input.getInt("to")} in '$key'. The numbers on screen are updated." }
                else "'$key' only has photos 1 to ${store.photosFor(key).size}." }
            "share_photos" -> sharePhotos(input.getString("title"), input.optString("which", "all"))
            "add_photo_to_note" -> { val f = store.lastPhoto
                if (f.isBlank() || !java.io.File(store.photoDir, f).exists()) "There's no photo to save yet."
                else { val key = store.attachPhoto(input.getString("title"), f); showNote(key); "Saved the photo in the '$key' folder and opened it on screen." } }
            "show_on_screen" -> showOnScreen(input.getString("what"), input.optString("kind", "web"))
            "remember" -> { val f = input.getString("fact").trim(); store.memory = (store.memory + f).distinct().takeLast(150); "Remembered." }
            "forget" -> { val w = input.getString("fact").lowercase(); val before = store.memory
                val after = before.filterNot { w in it.lowercase() }; store.memory = after
                if (after.size == before.size) "Nothing matched that." else "Forgotten." }
            else -> "Unknown tool $name."
        }
    } catch (e: Exception) {
        "That didn't work: ${e.message ?: e.javaClass.simpleName}"
    }

    // ---------------- privacy ----------------
    private val moneyWords = listOf(
        "bank", "credit union", "federal credit", "chase", "wells fargo", "bank of america", "bofa", "capital one", "citi",
        "discover", "american express", "amex", "synchrony", "barclays", "us bank", "u.s. bank", "pnc", "truist", "regions",
        "td bank", "ally", "navy federal", "usaa", "sofi", "chime", "varo", "paypal", "venmo", "cash app", "cashapp", "zelle",
        "credit card", "card ending", "account ending", "overdraft", "fraud alert", "credit karma", "experian", "equifax", "transunion",
        "verification code", "security code", "one-time", "one time code", "passcode", "otp", "2fa", "login code", "sign-in code"
    )

    /** Words that only count when the sender is an automated one (alerts, no-reply, bank short codes). */
    private val weakWords = listOf("statement", "balance", "payment due", "autopay", "deposit", "withdrawal", "transaction", "minimum payment")
    private fun automated(sender: String?) = sender.orEmpty().lowercase().let { s ->
        listOf("noreply", "no-reply", "donotreply", "do-not-reply", "alerts", "alert@", "notify", "notification").any { it in s } ||
            s.filter { it.isDigit() }.length in 3..6 && s.none { it.isLetter() }
    }

    /** True for anything from a bank, card, payment app, or a security code. */
    private fun isPrivate(vararg parts: String?): Boolean {
        val s = parts.joinToString(" ") { it.orEmpty() }.lowercase()
        if (moneyWords.any { it in s }) return true
        if (parts.any { automated(it) } && weakWords.any { it in s }) return true
        return Regex("\\b\\d{4,8}\\b.{0,20}(code|pin)|(code|pin).{0,20}\\b\\d{4,8}\\b").containsMatchIn(s)
    }

    /** Hides long numbers (account and card numbers) in anything that leaves the phone. */
    private fun mask(s: String) = s.replace(Regex("(?:\\d[ -]?){8,}"), "[number hidden]")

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
            "No email accounts are connected yet. Bone can add them in Star's settings (long-press the mic)."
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
                        val addr = (m.from?.firstOrNull() as? InternetAddress)?.address
                        if (isPrivate(from, addr, m.subject)) out.append("- from $from: a bank, card or security email, kept private and not opened. He should read it himself.\n")
                        else out.append("- id ${a.email}|${uf.getUID(m)} | from $from | ${mask(m.subject ?: "(no subject)")} | ${m.sentDate?.let { fmt.format(it) } ?: ""}\n")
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
        if (isPrivate(from, m.subject)) { inbox.close(false); st.close(); return "That one's from a bank, card or security sender, so it stays private. He should read it himself." }
        val text = mask(textOf(m).replace(Regex("\\s+"), " ").take(3000))
        m.setFlag(Flags.Flag.SEEN, true)
        inbox.close(false); st.close()
        return "From: $from\nSubject: ${mask(m.subject ?: "")}\n\n$text"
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
                val who = nameFor(addr) ?: addr
                val body = c.getString(1) ?: ""
                val shortCode = addr.filter { it.isDigit() }.length in 3..6
                if (isPrivate(who, addr, body) || (shortCode && isPrivate(body))) out.append("- from $who (${fmt.format(Date(c.getLong(2)))}): a bank, card or security-code text, kept private. He should read it himself.\n")
                else out.append("- from $who (${fmt.format(Date(c.getLong(2)))}${if (c.getInt(3) == 0) ", unread" else ""}): ${mask(body)}\n")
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

    // ---------------- web search (Google Search through the free Gemini key) ----------------
    /** Web search through Claude (paid key): reliable, and it answers in words instead of opening a page. */
    private fun claudeSearch(query: String): String? {
        val now = java.text.SimpleDateFormat("EEEE, MMMM d, yyyy, h:mm a", java.util.Locale.US).format(java.util.Date())
        val body = JSONObject().put("model", "claude-haiku-5-5").put("max_tokens", 600)
            .put("tools", JSONArray().put(JSONObject().put("type", "web_search_20250305").put("name", "web_search").put("max_uses", 2)
                .put("user_location", JSONObject().put("type", "approximate").put("timezone", "America/Chicago").put("country", "US")
                    .apply { if (store.city.isNotBlank()) put("city", store.city); if (store.region.isNotBlank()) put("region", store.region) })))
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content",
                "Search the web and answer briefly and plainly, in a few spoken sentences, with the key facts and numbers. No links, no markdown. It is now $now, US Central time.${if (store.city.isNotBlank()) " The person is in " + store.city + (if (store.region.isNotBlank()) ", " + store.region else "") + "." else ""} Question: $query")))
        return try {
            val c = java.net.URL("https://api.anthropic.com/v1/messages").openConnection() as java.net.HttpURLConnection
            c.requestMethod = "POST"; c.connectTimeout = 15000; c.readTimeout = 45000; c.doOutput = true
            c.setRequestProperty("content-type", "application/json"); c.setRequestProperty("x-api-key", store.apiKey)
            c.setRequestProperty("anthropic-version", "2023-06-01")
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            if (c.responseCode !in 200..299) return null
            val content = JSONObject(c.inputStream.bufferedReader().readText()).getJSONArray("content")
            val sb = StringBuilder()
            for (i in 0 until content.length()) content.getJSONObject(i).let { if (it.optString("type") == "text") sb.append(it.getString("text")) }
            sb.toString().trim().ifBlank { null }
        } catch (e: Exception) { null }
    }

    private fun webSearch(query: String): String {
        if (store.apiKey.isNotBlank()) {
            claudeSearch(query)?.let { return "Search result (say the answer, don't open anything): $it" }
            if (store.geminiKey.isBlank()) return "The search didn't go through. Tell Bone in a few words and offer to try again or pull it up on screen."
        }
        if (store.geminiKey.isBlank()) return "Web search needs a key in settings."
        val models = (listOfNotNull(store.geminiModel) + listOf("gemini-3.5-flash-lite", "gemini-flash-lite-latest", "gemini-3.6-flash", "gemini-flash-latest")).distinct()
        val now = java.text.SimpleDateFormat("EEEE, MMMM d, yyyy, h:mm a", java.util.Locale.US).format(java.util.Date())
        val body = JSONObject()
            .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text",
                "Search the web and answer briefly and plainly, in a few sentences, with the key facts and numbers. It is now $now, US Central time. Question: $query")))))
            .put("tools", JSONArray().put(JSONObject().put("google_search", JSONObject())))
        var problem = "Search didn't work."
        var waited = false
        for (model in models + models.take(1)) {
            try {
                val c = java.net.URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent").openConnection() as java.net.HttpURLConnection
                c.requestMethod = "POST"; c.connectTimeout = 8000; c.readTimeout = 25000; c.doOutput = true
                c.setRequestProperty("content-type", "application/json")
                c.setRequestProperty("x-goog-api-key", store.geminiKey)
                c.outputStream.use { it.write(body.toString().toByteArray()) }
                val code = c.responseCode
                if (code !in 200..299) {
                    // 429 is usually just "too many asks this minute" on one model. Each model has its own
                    // allowance, so try the next one, and wait a moment once before giving up.
                    problem = "Search error $code."
                    if (code == 429 && !waited && model == models.last()) { waited = true; Thread.sleep(4000) }
                    continue
                }
                val cand = JSONObject(c.inputStream.bufferedReader().readText()).optJSONArray("candidates")?.optJSONObject(0) ?: continue
                val parts = cand.optJSONObject("content")?.optJSONArray("parts") ?: continue
                val text = (0 until parts.length()).mapNotNull { parts.getJSONObject(it).optString("text").takeIf { s -> s.isNotBlank() } }.joinToString(" ").trim()
                if (text.isBlank()) continue
                val sites = cand.optJSONObject("groundingMetadata")?.optJSONArray("groundingChunks")?.let { ch ->
                    (0 until ch.length()).mapNotNull { ch.getJSONObject(it).optJSONObject("web")?.let { w -> "${w.optString("title")}: ${w.optString("uri")}" } }.distinct().take(3)
                }.orEmpty()
                return text + if (sites.isNotEmpty()) "\n(Sources, which you can open with show_on_screen kind 'page': ${sites.joinToString(" | ")})" else ""
            } catch (e: java.net.SocketTimeoutException) { problem = "Search took too long." }
              catch (e: java.io.IOException) { return "I can't reach the internet right now." }
        }
        return "The search didn't go through ($problem). Tell Bone in a few words and offer to pull it up on screen. Don't open anything unless he says yes."
    }

    private fun showOnScreen(what: String, kind: String): String {
        val q = Uri.encode(what)
        val (uri, label) = when (kind.lowercase()) {
            "page" -> Uri.parse(if (what.startsWith("http")) what else "https://$what") to "the page"
            "images" -> Uri.parse("https://www.google.com/search?tbm=isch&q=$q") to "pictures"
            "map" -> Uri.parse("geo:0,0?q=$q") to "the map"
            "directions" -> Uri.parse("google.navigation:q=$q") to "directions"
            "videos" -> Uri.parse("https://www.youtube.com/results?search_query=$q") to "videos"
            else -> Uri.parse("https://www.google.com/search?q=$q") to "search results"
        }
        return try {
            ctx.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "Opened $label for '$what' on his screen. When he's done, he can come back to Star."
        } catch (e: Exception) {
            ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=$q")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "Opened a Google search for '$what'."
        }
    }

    // ---------------- calls, alarms, timers ----------------
    private fun isNumber(s: String) = s.any { it.isDigit() } && s.none { it.isLetter() }

    private fun makeCall(to: String): String {
        if (!has(Manifest.permission.CALL_PHONE)) return "I don't have permission to make calls. Allow Phone for Star in the phone's app settings."
        val number = if (isNumber(to)) to else contactNumbers(to).firstOrNull() ?: return "I couldn't find a number for '$to' in your contacts."
        ctx.startActivity(Intent(Intent.ACTION_CALL, Uri.parse("tel:" + Uri.encode(number))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return "Calling ${nameFor(number) ?: number}."
    }

    private fun setAlarm(hour: Int, minute: Int, label: String, days: String): String {
        val i = Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, hour).putExtra(AlarmClock.EXTRA_MINUTES, minute)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (label.isNotBlank()) i.putExtra(AlarmClock.EXTRA_MESSAGE, label)
        val map = mapOf("sun" to Calendar.SUNDAY, "mon" to Calendar.MONDAY, "tue" to Calendar.TUESDAY, "wed" to Calendar.WEDNESDAY,
            "thu" to Calendar.THURSDAY, "fri" to Calendar.FRIDAY, "sat" to Calendar.SATURDAY)
        val d = days.lowercase().split(",", " ").mapNotNull { map[it.trim().take(3)] }
        if (d.isNotEmpty()) i.putExtra(AlarmClock.EXTRA_DAYS, ArrayList(d))
        ctx.startActivity(i)
        return "Alarm set for %d:%02d %s.".format(if (hour % 12 == 0) 12 else hour % 12, minute, if (hour < 12) "AM" else "PM")
    }

    private fun setTimer(minutes: Int, label: String): String {
        val i = Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, minutes * 60)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (label.isNotBlank()) i.putExtra(AlarmClock.EXTRA_MESSAGE, label)
        ctx.startActivity(i)
        return "Timer started for $minutes minutes."
    }

    // ---------------- calendar ----------------
    private fun parseLocal(s: String): Pair<Long, Boolean> {
        val t = s.trim().replace(" ", "T")
        return if (t.length <= 10) {
            val f = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
            f.parse(t)!!.time to true
        } else SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.US).parse(t.take(16))!!.time to false
    }

    private fun calendarId(): Long? {
        var best: Long? = null
        ctx.contentResolver.query(CalendarContract.Calendars.CONTENT_URI,
            arrayOf(CalendarContract.Calendars._ID, CalendarContract.Calendars.IS_PRIMARY, CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL, CalendarContract.Calendars.VISIBLE),
            null, null, null)?.use { c ->
            while (c.moveToNext()) {
                if (c.getInt(2) < CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR || c.getInt(3) == 0) continue
                if (c.getInt(1) == 1) return c.getLong(0)
                if (best == null) best = c.getLong(0)
            }
        }
        return best
    }

    private fun listEvents(fromDate: String, days: Int): String {
        if (!has(Manifest.permission.READ_CALENDAR)) return "I don't have permission to see the calendar. Allow Calendar for Star in the phone's app settings."
        val start = if (fromDate.isBlank()) Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0) }.timeInMillis
            else SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(fromDate)!!.time
        val end = start + days * 86_400_000L
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also { android.content.ContentUris.appendId(it, start); android.content.ContentUris.appendId(it, end) }.build()
        val out = StringBuilder()
        val fmt = SimpleDateFormat("EEE MMM d, h:mm a", Locale.US); val dayFmt = SimpleDateFormat("EEE MMM d", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        ctx.contentResolver.query(uri, arrayOf(CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN, CalendarContract.Instances.ALL_DAY, CalendarContract.Instances.EVENT_LOCATION),
            null, null, "${CalendarContract.Instances.BEGIN} ASC")?.use { c ->
            while (c.moveToNext()) {
                val allDay = c.getInt(2) == 1
                out.append("- ${if (allDay) dayFmt.format(Date(c.getLong(1))) + " (all day)" else fmt.format(Date(c.getLong(1)))}: ${c.getString(0)}")
                c.getString(3)?.takeIf { it.isNotBlank() }?.let { out.append(" at $it") }
                out.append("\n")
            }
        }
        return if (out.isEmpty()) "Nothing on the calendar for those $days days." else out.toString().trim()
    }

    private fun addEvent(title: String, start: String, minutes: Int, location: String, remindBefore: Int): String {
        if (!has(Manifest.permission.WRITE_CALENDAR)) return "I don't have permission to change the calendar. Allow Calendar for Star in the phone's app settings."
        val cal = calendarId() ?: return "I couldn't find a calendar on the phone to add to. Make sure a Google or Samsung calendar is set up."
        val (begin, allDay) = parseLocal(start)
        val v = ContentValues().apply {
            put(CalendarContract.Events.CALENDAR_ID, cal)
            put(CalendarContract.Events.TITLE, title)
            put(CalendarContract.Events.DTSTART, begin)
            if (allDay) {
                put(CalendarContract.Events.ALL_DAY, 1); put(CalendarContract.Events.EVENT_TIMEZONE, "UTC")
                put(CalendarContract.Events.DTEND, begin + 86_400_000L)
            } else {
                put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getDefault().id)
                put(CalendarContract.Events.DTEND, begin + minutes.coerceAtLeast(1) * 60_000L)
            }
            if (location.isNotBlank()) put(CalendarContract.Events.EVENT_LOCATION, location)
            put(CalendarContract.Events.HAS_ALARM, 1)
        }
        val id = ctx.contentResolver.insert(CalendarContract.Events.CONTENT_URI, v)?.lastPathSegment?.toLongOrNull()
            ?: return "The calendar wouldn't take it."
        ctx.contentResolver.insert(CalendarContract.Reminders.CONTENT_URI, ContentValues().apply {
            put(CalendarContract.Reminders.EVENT_ID, id)
            put(CalendarContract.Reminders.MINUTES, if (allDay) maxOf(remindBefore, 0) + 0 else remindBefore.coerceAtLeast(0))
            put(CalendarContract.Reminders.METHOD, CalendarContract.Reminders.METHOD_ALERT)
        })
        val when_ = if (allDay) SimpleDateFormat("EEE MMM d", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(begin))
            else SimpleDateFormat("EEE MMM d, h:mm a", Locale.US).format(Date(begin))
        return "Added '$title' for $when_${if (remindBefore > 0 && !allDay) ", with a reminder $remindBefore minutes before" else ""}."
    }

    private fun deleteEvent(title: String, date: String): String {
        if (!has(Manifest.permission.WRITE_CALENDAR)) return "I don't have permission to change the calendar."
        val start = SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(date)!!.time - 43_200_000L
        val end = start + 86_400_000L + 86_400_000L
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also { android.content.ContentUris.appendId(it, start); android.content.ContentUris.appendId(it, end) }.build()
        var found: Pair<Long, String>? = null
        ctx.contentResolver.query(uri, arrayOf(CalendarContract.Instances.EVENT_ID, CalendarContract.Instances.TITLE), null, null, null)?.use { c ->
            while (c.moveToNext()) if (title.lowercase() in (c.getString(1) ?: "").lowercase()) { found = c.getLong(0) to c.getString(1); break }
        }
        val f = found ?: return "Couldn't find '$title' on $date."
        ctx.contentResolver.delete(android.content.ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, f.first), null, null)
        return "Removed '${f.second}'."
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
    @Synchronized private fun saveNote(title: String, text: String): String {
        val all = store.notes(); val key = store.findNoteKey(title) ?: title.trim()
        // Money lists are never rewritten whole: that's how an amount gets lost or changed.
        if (store.addsUp(key) && all.optString(key, "").isNotBlank())
            return "NOT saved. '$key' keeps a running total, so its lines can't be rewritten. Use add_to_note to add a line and remove_from_note to take one off. It reads:\n${all.getString(key)}${totalSays(key)}"
        val clean = if (store.addsUp(key)) noTotals(text) else text.trim()
        all.put(key, clean); store.saveNotes(all); onShowNote(key, clean)
        return "Saved note '$key'.${totalSays(key)}"
    }

    @Synchronized private fun addToNote(title: String, text: String): String {
        val all = store.notes(); val key = store.findNoteKey(title) ?: title.trim()
        val now = all.optString(key, "")
        val more = if (store.addsUp(key)) noTotals(text) else text.trim()
        if (more.isBlank()) { onShowNote(key, now); return "Nothing added: the app writes the total for '$key' itself.${totalSays(key)}" }
        val updated = if (now.isBlank()) more else now + "\n" + more
        all.put(key, updated); store.saveNotes(all); onShowNote(key, updated)
        return "Added to '$key'. It now reads:\n$updated${totalSays(key)}"
    }

    private fun whichOne(key: String, lines: List<String>, hit: List<Int>, asked: String) =
        if (hit.isEmpty()) "Nothing changed: no line matches '$asked' in '$key'. It reads:\n${lines.joinToString("\n")}"
        else "Nothing changed: more than one line matches '$asked'. Ask which he means, then use its number: " + hit.joinToString("; ") { "#${it + 1} '${Totals.bare(lines[it])}'" }

    @Synchronized private fun markPaid(title: String, which: String, paid: Boolean): String {
        val all = store.notes(); val key = store.findNoteKey(title) ?: return "No folder called '$title'."
        val lines = all.getString(key).lines().filter { it.isNotBlank() }; val hit = Totals.find(lines, which, !paid)
        val every = Totals.bare(which).lowercase().let { it.startsWith("all") || it.startsWith("every") }
        if (hit.isEmpty() || (hit.size > 1 && !every)) return whichOne(key, lines, hit, which)
        val now = lines.mapIndexed { i, l -> if (i !in hit) l else if (paid) Totals.PAID + Totals.bare(l) else Totals.bare(l) }.joinToString("\n")
        all.put(key, now); store.saveNotes(all); onShowNote(key, now)
        return (if (paid) "Crossed off: " else "Put back: ") + hit.joinToString("; ") { Totals.bare(lines[it]) } + "." + totalSays(key)
    }

    @Synchronized private fun changeLine(title: String, which: String, text: String): String {
        val all = store.notes(); val key = store.findNoteKey(title) ?: return "No folder called '$title'."
        val lines = all.getString(key).lines().filter { it.isNotBlank() }; val hit = Totals.find(lines, which)
        if (hit.size != 1) return whichOne(key, lines, hit, which)
        val new = Totals.bare(text.replace("\n", " "))
        if (new.isBlank() || (store.addsUp(key) && Totals.isTotalLine(new))) return "Nothing changed: the app writes the total itself, so don't put 'total' on a line."
        val now = lines.mapIndexed { i, l -> if (i != hit[0]) l else if (Totals.isPaid(l)) Totals.PAID + new else new }.joinToString("\n")
        all.put(key, now); store.saveNotes(all); onShowNote(key, now)
        return "Changed '${Totals.bare(lines[hit[0]])}' to '$new'.${totalSays(key)}"
    }

    @Synchronized private fun makeSheet(title: String, sendIt: Boolean): String {
        if (!sendIt) {
            val all = store.notes(); val k = store.findNoteKey(title) ?: title.trim().also { all.put(it, ""); store.saveNotes(all) }
            store.setAddsUp(k, true); showNote(k)
            return "'$k' is open on his screen as a spreadsheet. He can type in it himself or tell you what to put.${totalSays(k)}"
        }
        val key = store.findNoteKey(title) ?: return "No folder called '$title'."
        val text = store.notes().optString(key, ""); if (text.isBlank()) return "'$key' has nothing in it to put in a spreadsheet."
        val dir = java.io.File(ctx.cacheDir, "share").apply { mkdirs() }
        val f = java.io.File(dir, key.replace(Regex("[^A-Za-z0-9]+"), "_").trim('_').ifBlank { "list" } + ".csv"); f.writeText("\uFEFF" + Totals.csv(text))
        val uri = androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
        val send = Intent(Intent.ACTION_SEND).setType("text/csv").putExtra(Intent.EXTRA_SUBJECT, key).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = android.content.ClipData.newUri(ctx.contentResolver, key, uri)
        ctx.startActivity(Intent.createChooser(send, "$key spreadsheet").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION))
        return "Made the '$key' spreadsheet and opened the share menu. He picks where it goes: Drive, email, Sheets."
    }

    private fun noTotals(text: String) = text.trim().lines().filterNot { Totals.isTotalLine(it) }.joinToString("\n")

    /** What the brain is told about a folder's total. Empty for folders that don't add up. */
    private fun totalSays(key: String): String {
        if (!store.addsUp(key)) return ""
        val lines = store.notes().optString(key, "").lines().filter { it.isNotBlank() }; val s = Totals.of(lines.joinToString("\n"))
        val odd = s.skipped + s.totalLines
        if (s.paidInFull) return "\n(✓ = paid.) PAID IN FULL: every line is paid, ${Totals.money(s.paidCents)} in all, and his screen says so. Tell him."
        return "\n(✓ = paid.) TOTAL still owed, added up by the app and already on his screen: ${Totals.money(s.cents)} from ${s.counted} unpaid line${if (s.counted == 1) "" else "s"}" +
            (if (s.paidCount > 0) ", with ${Totals.money(s.paidCents)} already paid" else "") + ". Tell him that total; don't add it up yourself or write it in the list." +
            (if (odd.isEmpty()) "" else " NOT counted, so mention it: ${odd.joinToString("; ") { "'" + lines[it] + "'" }}.")
    }

    @Synchronized private fun folderTotal(title: String, what: String): String {
        val key = store.findNoteKey(title) ?: return "No folder called '$title'."
        when (what.lowercase().trim()) { "on" -> store.setAddsUp(key, true); "off" -> store.setAddsUp(key, false) }
        showNote(key)
        return if (store.addsUp(key)) "'$key':${totalSays(key)}" else "'$key' has no running total. Turn it on if he wants one."
    }

    /** For the list screen: the total to show under these lines, and which lines didn't count. */
    fun totalFor(title: String, text: String): String {
        val on = store.addsUp(title); val s = Totals.of(text)
        return JSONObject().put("on", on).put("total", Totals.money(s.cents)).put("counted", s.counted)
            .put("paidInFull", s.paidInFull).put("paid", if (s.paidCount > 0) Totals.money(s.paidCents) else "")
            .put("skipped", JSONArray(s.skipped)).put("totalLines", JSONArray(s.totalLines)).toString()
    }
    /** For the list screen: a line's two columns, and what it comes to if it works out its own amount. */
    fun cells(line: String): String = Totals.split(line).let { (i, a) ->
        JSONObject().put("item", i).put("amt", a).put("calc", if (a.isEmpty()) Totals.amount(Totals.bare(line))?.let(Totals::money) ?: "" else "").toString() }
    fun flipTotal(title: String) = store.setAddsUp(title, !store.addsUp(title))

    @Synchronized private fun removeFromNote(title: String, line: String): String {
        val all = store.notes(); val key = store.findNoteKey(title) ?: return "No note called '$title'."
        val lines = all.getString(key).lines(); val l = line.lowercase()
        if (store.addsUp(key)) {        // money: only ever the one line he means
            val real = lines.filter { it.isNotBlank() }; val hit = Totals.find(real, line)
            if (hit.size != 1) return whichOne(key, real, hit, line)
            val left = real.filterIndexed { i, _ -> i != hit[0] }.joinToString("\n"); all.put(key, left); store.saveNotes(all); onShowNote(key, left)
            return "Removed '${Totals.bare(real[hit[0]])}'. '$key' now reads:\n$left${totalSays(key)}"
        }
        val keep = lines.filterNot { l in it.lowercase() }
        if (keep.size == lines.size) return "Couldn't find '$line' in '$key'."
        val updated = keep.joinToString("\n"); all.put(key, updated); store.saveNotes(all); onShowNote(key, updated)
        return "Removed it. '$key' now reads:\n$updated${totalSays(key)}"
    }

    /** Bone changed the list by hand on the screen. */
    @Synchronized fun handEdit(title: String, text: String) {
        val all = store.notes()
        if (all.has(title)) { all.put(title, text.trim()); store.saveNotes(all) }
    }

    fun showNoteNow(title: String) { showNote(title) }

    // A whole-folder delete needs Bone's yes in a later turn. Brain bumps `turn` each time he speaks.
    var turn = 0
    private var pendingDelete = ""
    private var pendingTurn = -1

    /** "1,2,5" / "1 2 and 5" / "last" / "all" -> those photos (numbers start at 1, as shown on screen). */
    private fun pickPhotos(pics: List<java.io.File>, which: String): List<java.io.File> {
        val w = which.lowercase().trim()
        if (w.isBlank() || w == "all" || w == "every") return pics
        if (w == "last" || w == "newest") return listOfNotNull(pics.lastOrNull())
        if (w == "first") return listOfNotNull(pics.firstOrNull())
        val nums = Regex("\\d+").findAll(w).map { it.value.toInt() }.toSet()
        return pics.filterIndexed { i, _ -> (i + 1) in nums }
    }

    /** Makes 25%-size copies (a quarter of the width and height) and opens Android's share menu for email. */
    fun sharePhotos(title: String, which: String): String {
        val key = store.findNoteKey(title) ?: return "No folder called '$title'."
        val pics = pickPhotos(store.photosFor(key), which)
        if (pics.isEmpty()) return "No photos to send from '$key'."
        val dir = java.io.File(ctx.cacheDir, "share").apply { deleteRecursively(); mkdirs() }
        val uris = ArrayList<Uri>()
        pics.forEachIndexed { i, f ->
            try {
                var bmp = android.graphics.BitmapFactory.decodeFile(f.absolutePath, android.graphics.BitmapFactory.Options().apply { inSampleSize = 4 }) ?: return@forEachIndexed
                val rot = try { when (androidx.exifinterface.media.ExifInterface(f.absolutePath).getAttributeInt(androidx.exifinterface.media.ExifInterface.TAG_ORIENTATION, 1)) { 6 -> 90f; 3 -> 180f; 8 -> 270f; else -> 0f } } catch (e: Exception) { 0f }
                if (rot != 0f) bmp = android.graphics.Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, android.graphics.Matrix().apply { postRotate(rot) }, true)
                val out = java.io.File(dir, "${key.replace(Regex("[^A-Za-z0-9]+"), "_")}_${i + 1}.jpg")
                out.outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, it) }
                uris += androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".files", out)
            } catch (e: Exception) {}
        }
        if (uris.isEmpty()) return "I couldn't shrink those photos."
        val send = Intent(if (uris.size == 1) Intent.ACTION_SEND else Intent.ACTION_SEND_MULTIPLE).setType("image/jpeg")
            .putExtra(Intent.EXTRA_SUBJECT, key).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (uris.size == 1) send.putExtra(Intent.EXTRA_STREAM, uris[0]) else send.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
        send.clipData = android.content.ClipData.newUri(ctx.contentResolver, "photos", uris[0]).apply { uris.drop(1).forEach { addItem(android.content.ClipData.Item(it)) } }
        ctx.startActivity(Intent.createChooser(send, "Send ${uris.size} photo${if (uris.size == 1) "" else "s"}").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION))
        return "Shrunk ${uris.size} photo${if (uris.size == 1) "" else "s"} to 25% and opened the share menu. He picks his email app from there."
    }

    private fun showNote(title: String): String {
        val key = store.findNoteKey(title) ?: return "No note called '$title'. Notes: ${store.notes().keys().asSequence().joinToString().ifBlank { "none yet" }}."
        val text = store.notes().getString(key); onShowNote(key, text)
        val n = store.photosFor(key).size
        return "Showing '$key' on screen" + (if (n > 0) " with $n photo${if (n == 1) "" else "s"}" else "") + ":\n$text${totalSays(key)}"
    }

    private fun listNotes(): String = store.notes().keys().asSequence().toList().let {
        if (it.isEmpty()) "No notes yet." else "Notes: ${it.joinToString { k -> val n = store.photosFor(k).size; if (n > 0) "$k ($n photos)" else k }}."
    }

    @Synchronized private fun deleteNote(title: String): String {
        val all = store.notes(); val key = store.findNoteKey(title) ?: return "No note called '$title'."
        all.remove(key); store.saveNotes(all); store.dropPhotos(key); store.setAddsUp(key, null); return "Deleted the '$key' folder and everything in it from Star. The copies in his phone's Gallery are untouched."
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
