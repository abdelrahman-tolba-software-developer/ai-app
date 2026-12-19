package com.bonsai.chat.agent.platform

import android.Manifest
import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.CalendarContract
import android.provider.ContactsContract
import com.bonsai.chat.platform.AndroidBootstrap
import com.bonsai.chat.platform.ForegroundActivity
import java.util.TimeZone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Android binding for the agent platform seam.
 *
 * The Maps and Contacts capabilities are implemented here; every other
 * capability still answers through [AbsentPlatformIntegrations], which is a
 * truthful "not implemented on this platform" rather than a stub that pretends.
 *
 * The Calendar read capability is implemented here too: a `READ_CALENDAR` query
 * over the provider's `Instances` view, asked for at first need and defended on
 * every read, so a date-range question is answered from the device calendar
 * with no network. The calendar write capabilities (create, update, delete) are
 * implemented over the provider's `Events` table under the separate
 * `WRITE_CALENDAR` permission, asked for at first need through its own launcher
 * so a read never triggers a write dialog; a read-back by reference is what lets
 * the write tools report VERIFIED rather than merely COMPLETED.
 *
 * The Maps hand-off is an `ACTION_VIEW` intent on the `geo:` scheme, which is
 * what the platform's own maps application answers. Package visibility (Android
 * 11+) means the app must declare the intent in `<queries>` or the resolve
 * probe below reads as "nothing installed" — the manifest entry lives in
 * `androidApp/src/main/AndroidManifest.xml`.
 *
 * Nothing here can observe what the user does inside Maps afterwards, which is
 * why the Maps tools declare themselves unverifiable and the step settles
 * `LAUNCHED` + `UNVERIFIABLE`.
 *
 * The Contacts capability reads the `ContactsContract` provider and nothing
 * else: it is read-only, so it settles COMPLETED — the read is its own
 * evidence. Matching is literal — the provider's own `LIKE` comparison on the
 * display name, with `%` and `_` in the query escaped so even they match
 * literally — and the `READ_CONTACTS` runtime permission is checked before
 * every read and asked for, once, at first need (ADR 0005).
 */
actual fun platformIntegrations(): PlatformIntegrations = AndroidPlatformIntegrations

object AndroidPlatformIntegrations : PlatformIntegrations by AbsentPlatformIntegrations {

    override suspend fun isTargetAppInstalled(target: TargetApp): Boolean = when (target) {
        TargetApp.MAPS -> canResolve(geoIntent())
        // The dialler is a system capability: an ACTION_DIAL on the tel: scheme
        // is what the platform's own phone application answers.
        TargetApp.DIALER -> canResolve(Intent(Intent.ACTION_DIAL, Uri.parse("tel:")))
        // WhatsApp is probed by package presence, because a wa.me VIEW intent
        // would also resolve to a browser and read as "installed" when it is not.
        TargetApp.WHATSAPP -> whatsappPackage() != null
        // Nothing else is implemented yet; the absent answer is the truthful one.
        else -> false
    }

    private suspend fun launchIntent(intent: Intent): Boolean = withContext(Dispatchers.Main) {
        val activity = ForegroundActivity.current() ?: return@withContext false
        runCatching { activity.startActivity(intent) }.isSuccess
    }

    override suspend fun openApp(app: String): Boolean {
        val context = appContext() ?: return false
        val intent = when (app) {
            "whatsapp" -> whatsappPackage()?.let { context.packageManager.getLaunchIntentForPackage(it) }
            "maps" -> Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0"))
            "phone" -> Intent(Intent.ACTION_DIAL)
            "messages" -> Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MESSAGING)
            "mail" -> Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_EMAIL)
            "calendar" -> Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALENDAR)
            else -> null
        } ?: return false
        return launchIntent(intent)
    }

    override suspend fun composeSms(recipient: String, message: String): Boolean = launchIntent(
        Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(recipient)))
            .putExtra("sms_body", message),
    )

    override suspend fun composeEmail(to: String, subject: String, body: String): Boolean = launchIntent(
        Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:" + Uri.encode(to) +
            "?subject=" + Uri.encode(subject) + "&body=" + Uri.encode(body))),
    )

    override suspend fun openMapsNavigation(destination: String): Boolean {
        val trimmed = destination.trim()
        if (trimmed.isEmpty()) return false
        // A directions URL rather than a bare geo search: the maps application
        // opens on a route to the destination. startActivity needs no package
        // visibility entry — only the resolve probe in isTargetAppInstalled does,
        // and that reuses the declared geo intent.
        val uri = Uri.parse("https://www.google.com/maps/dir/?api=1&destination=" + Uri.encode(trimmed))
        return startView(uri)
    }

    override suspend fun openDialer(number: String, placeCall: Boolean): Boolean {
        val trimmed = number.trim()
        if (trimmed.isEmpty()) return false
        // Direct placement is defended here as well as by the caller: without
        // CALL_PHONE an ACTION_CALL throws SecurityException, which runCatching
        // turns into a truthful false rather than a crash. The default path is
        // ACTION_DIAL, which needs no permission and places no call.
        if (placeCall && !isPermissionGranted(PlatformPermission.CALL)) return false
        val action = if (placeCall) Intent.ACTION_CALL else Intent.ACTION_DIAL
        // The number is model text that arrives already resolved, but it still
        // becomes a URI: unencoded, a value carrying `?` would hand the dialler
        // parameters of the caller's choosing (a `duration`, a second number).
        // Uri.encode escapes to the unreserved set, and the dialler reads the
        // decoded scheme-specific part, so "+1 (555) 010" survives as itself.
        val intent = Intent(action, Uri.parse("tel:" + Uri.encode(trimmed)))
        val activity: Activity? = ForegroundActivity.current()
        val context: Context = activity ?: appContext() ?: return false
        if (activity == null) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return withContext(Dispatchers.Main) {
            runCatching { context.startActivity(intent) }.isSuccess
        }
    }

    override suspend fun openWhatsAppChat(number: String, prefilledText: String): Boolean {
        // wa.me wants the number as digits with no leading +, spaces or dashes.
        val digits = number.filter { it.isDigit() }
        if (digits.isEmpty()) return false
        // Prepare and hand off only: the chat opens with the text ready in the
        // composer for the user to review and send. Nothing here can send, and
        // nothing after the hand-off can be read back.
        val pkg = whatsappPackage() ?: return false
        val uri = Uri.parse("https://wa.me/$digits?text=" + Uri.encode(prefilledText))
        val intent = Intent(Intent.ACTION_VIEW, uri).setPackage(pkg)
        val activity: Activity? = ForegroundActivity.current()
        val context: Context = activity ?: appContext() ?: return false
        if (activity == null) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return withContext(Dispatchers.Main) {
            runCatching { context.startActivity(intent) }.isSuccess
        }
    }

    override suspend fun openMapsSearch(query: String): Boolean {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return false

        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(trimmed)))
        val activity: Activity? = ForegroundActivity.current()
        // Without a resumed Activity the application context can still start the
        // hand-off, but only as its own task.
        val context: Context = activity ?: appContext() ?: return false
        if (activity == null) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        return withContext(Dispatchers.Main) {
            runCatching { context.startActivity(intent) }.isSuccess
        }
    }

    /**
     * Reads contacts whose display name contains [query], literally.
     *
     * The caller — the lookup tool — checks the permission first; this method
     * additionally defends it, because a `SecurityException` from the provider
     * must never escape as anything but a truthful empty read. Candidates are
     * capped: the numbered pick list is a question a human can answer, not a
     * dump of the address book.
     */
    override suspend fun lookupContacts(query: String): List<ContactCandidate> {
        val trimmed = query.trim()
        val context = appContext() ?: return emptyList()
        if (trimmed.isEmpty()) return emptyList()
        return withContext(Dispatchers.IO) {
            runCatching { queryContacts(context, trimmed) }.getOrDefault(emptyList())
        }
    }

    /**
     * Reads the events whose start falls inside `[fromEpochMs, toEpochMs)` from
     * the calendar provider.
     *
     * The caller — the calendar read tool — checks `READ_CALENDAR` first; this
     * method additionally defends it, because a `SecurityException` from the
     * provider must never escape as anything but a truthful empty read. The
     * query expands recurring events through `Instances`, then keeps only those
     * whose start is inside the range, which is exactly the seam's contract.
     * Events are capped: the answer is a list a human can read, not a dump of
     * the whole calendar.
     */
    override suspend fun readCalendarEvents(fromEpochMs: Long, toEpochMs: Long): List<CalendarEvent> {
        if (toEpochMs <= fromEpochMs) return emptyList()
        val context = appContext() ?: return emptyList()
        if (!isPermissionGranted(PlatformPermission.CALENDAR)) return emptyList()
        return withContext(Dispatchers.IO) {
            runCatching { queryInstances(context, fromEpochMs, toEpochMs) }.getOrDefault(emptyList())
        }
    }

    /**
     * Writes a new event to the calendar provider and returns the reference it
     * assigned, or null when the platform refused (no permission, no writable
     * calendar, or a provider error).
     *
     * The caller — the create tool — checks `WRITE_CALENDAR` first; this method
     * additionally defends it, because a `SecurityException` from the provider
     * must never escape as anything but a truthful refused write. The reference
     * this returns is the write acknowledgement alone: it is the create tool that
     * re-reads by this reference and only a matching read-back settles VERIFIED.
     */
    override suspend fun createCalendarEvent(draft: CalendarEventDraft): CalendarEventRef? {
        val context = appContext() ?: return null
        if (!isPermissionGranted(PlatformPermission.CALENDAR_WRITE)) return null
        return withContext(Dispatchers.IO) {
            runCatching { insertEvent(context, draft) }.getOrNull()
        }
    }

    /**
     * Read-back by reference over the `Events` table.
     *
     * Honours the seam's contract exactly: the event when a row exists, null when
     * the query succeeded and found none, and a thrown error when the read could
     * not be performed at all (no context, no `READ_CALENDAR`, or a provider
     * `SecurityException`). Throwing on a permission the caller lacks is what
     * stops a delete from reporting a *verified absence* it was never allowed to
     * confirm — a null here means genuinely gone, never merely unreadable.
     */
    override suspend fun readCalendarEvent(ref: CalendarEventRef): CalendarEvent? {
        val context = appContext()
            ?: throw IllegalStateException("no application context to read the calendar")
        if (!isPermissionGranted(PlatformPermission.CALENDAR)) {
            throw SecurityException("READ_CALENDAR is not granted, so the event cannot be read back")
        }
        val eventId = ref.id.toLongOrNull() ?: return null
        return withContext(Dispatchers.IO) { queryEvent(context, eventId) }
    }

    /**
     * Applies [draft] to the event behind [ref]. True only when the provider
     * updated a row; false when it refused, the event was not found, or the write
     * permission is not held. The update tool re-reads by [ref] afterwards, so
     * this acknowledgement alone never settles VERIFIED.
     */
    override suspend fun updateCalendarEvent(ref: CalendarEventRef, draft: CalendarEventDraft): Boolean {
        val context = appContext() ?: return false
        if (!isPermissionGranted(PlatformPermission.CALENDAR_WRITE)) return false
        val eventId = ref.id.toLongOrNull() ?: return false
        return withContext(Dispatchers.IO) {
            runCatching {
                val values = ContentValues().apply {
                    put(CalendarContract.Events.TITLE, draft.title)
                    put(CalendarContract.Events.DTSTART, draft.startEpochMs)
                    put(CalendarContract.Events.DTEND, draft.endEpochMs)
                }
                context.contentResolver.update(
                    CalendarContract.Events.CONTENT_URI,
                    values,
                    "${CalendarContract.Events._ID} = ?",
                    arrayOf(eventId.toString()),
                ) > 0
            }.getOrDefault(false)
        }
    }

    /**
     * Removes the event behind [ref]. True only when the provider deleted a row;
     * false when it refused, the event was not found, or the write permission is
     * not held. The delete tool confirms absence by re-reading [ref] afterwards,
     * so this acknowledgement alone never settles VERIFIED.
     */
    override suspend fun deleteCalendarEvent(ref: CalendarEventRef): Boolean {
        val context = appContext() ?: return false
        if (!isPermissionGranted(PlatformPermission.CALENDAR_WRITE)) return false
        val eventId = ref.id.toLongOrNull() ?: return false
        return withContext(Dispatchers.IO) {
            runCatching {
                context.contentResolver.delete(
                    CalendarContract.Events.CONTENT_URI,
                    "${CalendarContract.Events._ID} = ?",
                    arrayOf(eventId.toString()),
                ) > 0
            }.getOrDefault(false)
        }
    }

    override suspend fun isPermissionGranted(permission: PlatformPermission): Boolean {
        val context = appContext() ?: return false
        val name = when (permission) {
            PlatformPermission.CONTACTS -> Manifest.permission.READ_CONTACTS
            // A calendar read needs only READ_CALENDAR; the write tickets' create,
            // update and delete tools check CALENDAR_WRITE, mapped to the
            // separate WRITE_CALENDAR runtime permission below.
            PlatformPermission.CALENDAR -> Manifest.permission.READ_CALENDAR
            PlatformPermission.CALENDAR_WRITE -> Manifest.permission.WRITE_CALENDAR
            // Direct call placement is the only path that needs CALL_PHONE; the
            // default dialler hand-off (ACTION_DIAL) needs nothing.
            PlatformPermission.CALL -> Manifest.permission.CALL_PHONE
            // Nothing else is implemented yet; the absent answer is the truthful one.
            else -> return false
        }
        return runCatching {
            context.checkSelfPermission(name) == PackageManager.PERMISSION_GRANTED &&
                (permission != PlatformPermission.CALENDAR_WRITE ||
                    context.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED)
        }.getOrDefault(false)
    }

    /**
     * Asks for [permission] at first need and waits for the answer.
     *
     * The Android dialog is asynchronous, so the wait is handed to
     * [PermissionRequest]: the launcher `MainActivity` installs runs the system
     * dialog, and this returns what the user actually chose. A grant obtained here
     * lets the *same* turn read or write, which is what the caller's declared
     * `consentWaitMs` budget is for. With no Activity alive there is no launcher,
     * and the answer is a truthful false.
     */
    override suspend fun requestPermission(permission: PlatformPermission): Boolean {
        if (isPermissionGranted(permission)) return true
        return when (permission) {
            PlatformPermission.CONTACTS -> AndroidContactsPermission.request.request()
            PlatformPermission.CALENDAR -> AndroidCalendarPermission.request.request()
            PlatformPermission.CALENDAR_WRITE -> AndroidCalendarWritePermission.request.request()
            else -> false
        }
    }

    private fun queryContacts(context: Context, query: String): List<ContactCandidate> {
        val projection = arrayOf(
            ContactsContract.Contacts._ID,
            ContactsContract.Contacts.DISPLAY_NAME_PRIMARY,
        )
        val like = "%${escapeLike(query)}%"
        val candidates = mutableListOf<ContactCandidate>()
        context.contentResolver.query(
            ContactsContract.Contacts.CONTENT_URI,
            projection,
            "${ContactsContract.Contacts.DISPLAY_NAME_PRIMARY} LIKE ? ESCAPE '\\'",
            arrayOf(like),
            ContactsContract.Contacts.DISPLAY_NAME_PRIMARY,
        )?.use { cursor ->
            val idColumn = cursor.getColumnIndex(ContactsContract.Contacts._ID)
            val nameColumn = cursor.getColumnIndex(ContactsContract.Contacts.DISPLAY_NAME_PRIMARY)
            while (cursor.moveToNext() && candidates.size < MAX_CANDIDATES) {
                val id = cursor.getString(idColumn) ?: continue
                val displayName = cursor.getString(nameColumn) ?: continue
                if (displayName.isBlank()) continue
                val (phones, postal) = contactDetails(context, id)
                val emails = mutableListOf<String>()
                context.contentResolver.query(
                    ContactsContract.CommonDataKinds.Email.CONTENT_URI,
                    arrayOf(ContactsContract.CommonDataKinds.Email.ADDRESS),
                    "${ContactsContract.CommonDataKinds.Email.CONTACT_ID} = ?", arrayOf(id), null,
                )?.use { emailCursor ->
                    while (emailCursor.moveToNext()) {
                        emailCursor.getString(0)?.takeIf { it.isNotBlank() }?.let(emails::add)
                    }
                }
                candidates += ContactCandidate(id, displayName, phones, postal, emails.distinct())
            }
        }
        return candidates
    }

    /** The phone numbers and one postal address for a single contact id. */
    private fun contactDetails(context: Context, contactId: String): Pair<List<String>, String?> {
        val phones = mutableListOf<String>()
        var postal: String? = null
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.NUMBER,
            ContactsContract.CommonDataKinds.StructuredPostal.FORMATTED_ADDRESS,
            ContactsContract.Data.MIMETYPE,
        )
        context.contentResolver.query(
            ContactsContract.Data.CONTENT_URI,
            projection,
            "${ContactsContract.Data.CONTACT_ID} = ?",
            arrayOf(contactId),
            null,
        )?.use { cursor ->
            val numberColumn = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
            val addressColumn =
                cursor.getColumnIndex(ContactsContract.CommonDataKinds.StructuredPostal.FORMATTED_ADDRESS)
            val mimeColumn = cursor.getColumnIndex(ContactsContract.Data.MIMETYPE)
            while (cursor.moveToNext()) {
                when (cursor.getString(mimeColumn)) {
                    ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE -> {
                        val number = cursor.getString(numberColumn)
                        // The provider may return the number column as null for
                        // a non-phone row; getString on a null cell answers null.
                        if (!number.isNullOrBlank()) phones += number
                    }
                    ContactsContract.CommonDataKinds.StructuredPostal.CONTENT_ITEM_TYPE ->
                        if (postal == null) {
                            postal = cursor.getString(addressColumn)?.takeIf { it.isNotBlank() }
                        }
                }
            }
        }
        return phones to postal
    }

    /** Escapes the provider's `LIKE` wildcards so the query stays literal. */
    private fun escapeLike(query: String): String = query
        .replace("\\", "\\\\")
        .replace("%", "\\%")
        .replace("_", "\\_")

    /**
     * The events whose start falls inside `[from, to)`, read through the
     * `Instances` view so recurring events are expanded over the range. The
     * view returns every instance that overlaps the range, so the start is
     * re-checked against the half-open bounds to honour the seam's contract
     * exactly. Ordered by start; capped at [MAX_EVENTS].
     */
    private fun queryInstances(context: Context, from: Long, to: Long): List<CalendarEvent> {
        val projection = arrayOf(
            CalendarContract.Instances.EVENT_ID,
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
        )
        val events = mutableListOf<CalendarEvent>()
        CalendarContract.Instances.query(context.contentResolver, projection, from, to)?.use { cursor ->
            val idColumn = cursor.getColumnIndex(CalendarContract.Instances.EVENT_ID)
            val titleColumn = cursor.getColumnIndex(CalendarContract.Instances.TITLE)
            val beginColumn = cursor.getColumnIndex(CalendarContract.Instances.BEGIN)
            val endColumn = cursor.getColumnIndex(CalendarContract.Instances.END)
            while (cursor.moveToNext() && events.size < MAX_EVENTS) {
                val begin = cursor.getLong(beginColumn)
                // Keep only instances whose start is inside the half-open range.
                if (begin < from || begin >= to) continue
                val id = cursor.getLong(idColumn).toString()
                val title = cursor.getString(titleColumn).orEmpty()
                val end = cursor.getLong(endColumn)
                events += CalendarEvent(CalendarEventRef(id), title, begin, end)
            }
        }
        return events
    }

    /**
     * Inserts one event into the first writable calendar and returns the
     * reference the provider assigned. A device with no writable calendar — or a
     * provider that refuses the insert — yields null, which the create tool
     * reports as a refused write rather than a success. `EVENT_TIMEZONE` is set
     * because the provider requires it for a non-recurring event.
     */
    private fun insertEvent(context: Context, draft: CalendarEventDraft): CalendarEventRef? {
        val calendarId = writableCalendarId(context) ?: return null
        val values = ContentValues().apply {
            put(CalendarContract.Events.CALENDAR_ID, calendarId)
            put(CalendarContract.Events.TITLE, draft.title)
            put(CalendarContract.Events.DTSTART, draft.startEpochMs)
            put(CalendarContract.Events.DTEND, draft.endEpochMs)
            put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getDefault().id)
        }
        val uri = context.contentResolver.insert(CalendarContract.Events.CONTENT_URI, values) ?: return null
        val id = uri.lastPathSegment?.toLongOrNull() ?: return null
        return CalendarEventRef(id.toString())
    }

    /**
     * The id of the first calendar that can be written to, or null when there is
     * none. Read-only calendars (`CAL_ACCESS_READ` or below) are skipped; picking
     * the first writable one is the honest minimum given writable-calendar
     * selection differs across providers and accounts.
     */
    private fun writableCalendarId(context: Context): Long? {
        val projection = arrayOf(
            CalendarContract.Calendars._ID,
            CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL,
        )
        context.contentResolver.query(
            CalendarContract.Calendars.CONTENT_URI,
            projection,
            null,
            null,
            null,
        )?.use { cursor ->
            val idColumn = cursor.getColumnIndex(CalendarContract.Calendars._ID)
            val accessColumn = cursor.getColumnIndex(CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL)
            while (cursor.moveToNext()) {
                val access = if (accessColumn >= 0) cursor.getInt(accessColumn) else Int.MAX_VALUE
                if (access <= CalendarContract.Calendars.CAL_ACCESS_READ) continue
                val id = if (idColumn >= 0) cursor.getLong(idColumn) else -1L
                if (id > 0) return id
            }
        }
        return null
    }

    /**
     * Reads one event by its provider id, or null when the query succeeds and
     * finds no row. A provider `SecurityException` is deliberately *not* caught
     * here, so it propagates and the seam reports a failed read-back rather than
     * a confirmed absence — the distinction the delete tool's VERIFIED outcome
     * depends on.
     */
    private fun queryEvent(context: Context, eventId: Long): CalendarEvent? {
        val projection = arrayOf(
            CalendarContract.Events._ID,
            CalendarContract.Events.TITLE,
            CalendarContract.Events.DTSTART,
            CalendarContract.Events.DTEND,
        )
        context.contentResolver.query(
            CalendarContract.Events.CONTENT_URI,
            projection,
            "${CalendarContract.Events._ID} = ?",
            arrayOf(eventId.toString()),
            null,
        )?.use { cursor ->
            if (!cursor.moveToFirst()) return null
            val id = cursor.getLong(cursor.getColumnIndex(CalendarContract.Events._ID))
            val title = cursor.getString(cursor.getColumnIndex(CalendarContract.Events.TITLE)).orEmpty()
            val begin = cursor.getLong(cursor.getColumnIndex(CalendarContract.Events.DTSTART))
            val endColumn = cursor.getColumnIndex(CalendarContract.Events.DTEND)
            val end = if (endColumn >= 0) cursor.getLong(endColumn) else begin
            return CalendarEvent(CalendarEventRef(id.toString()), title, begin, end)
        }
        return null
    }

    private fun geoIntent(): Intent = Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0"))

    /**
     * Starts an ACTION_VIEW hand-off for [uri] from the foreground Activity when
     * one is alive, or from the application context as its own task. True only
     * when the system accepted the start.
     */
    private suspend fun startView(uri: Uri): Boolean {
        val intent = Intent(Intent.ACTION_VIEW, uri)
        val activity: Activity? = ForegroundActivity.current()
        val context: Context = activity ?: appContext() ?: return false
        if (activity == null) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return withContext(Dispatchers.Main) {
            runCatching { context.startActivity(intent) }.isSuccess
        }
    }

    /**
     * The installed WhatsApp package, or null when neither the consumer nor the
     * business edition is present. Probed by package rather than by intent
     * resolution so a browser that answers wa.me never reads as WhatsApp. The
     * `<queries>` package entries in the manifest make both visible under
     * Android 11+ package visibility.
     */
    private fun whatsappPackage(): String? {
        val pm = appContext()?.packageManager ?: return null
        return WHATSAPP_PACKAGES.firstOrNull { pkg ->
            runCatching { pm.getPackageInfo(pkg, 0) }.isSuccess
        }
    }

    private fun canResolve(intent: Intent): Boolean {
        val context = appContext() ?: return false
        return runCatching { context.packageManager.resolveActivity(intent, 0) != null }
            .getOrDefault(false)
    }

    /** The application context, or null before the entry point has initialised it. */
    private fun appContext(): Context? =
        runCatching { AndroidBootstrap.appContext }.getOrNull()

    /** The most candidates one lookup may park: a list a human can answer. */
    private const val MAX_CANDIDATES = 10

    /** The most events one range read returns: a list a human can read. */
    private const val MAX_EVENTS = 50

    /** The consumer and business editions of WhatsApp, either of which can open a chat. */
    private val WHATSAPP_PACKAGES = listOf("com.whatsapp", "com.whatsapp.w4b")
}
