package com.bonsai.chat.agent.platform

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.Contacts.CNAuthorizationStatus
import platform.Contacts.CNAuthorizationStatusAuthorized
import platform.Contacts.CNAuthorizationStatusLimited
import platform.Contacts.CNAuthorizationStatusNotDetermined
import platform.Contacts.CNContact
import platform.Contacts.CNContactEmailAddressesKey
import platform.Contacts.CNContactFamilyNameKey
import platform.Contacts.CNContactGivenNameKey
import platform.Contacts.CNContactIdentifierKey
import platform.Contacts.CNContactPhoneNumbersKey
import platform.Contacts.CNContactPostalAddressesKey
import platform.Contacts.CNContactStore
import platform.Contacts.CNEntityType
import platform.Contacts.CNEntityType.CNEntityTypeContacts
import platform.Contacts.CNLabeledValue
import platform.Contacts.CNPhoneNumber
import platform.Contacts.CNPostalAddress
import platform.EventKit.EKAuthorizationStatus
import platform.EventKit.EKAuthorizationStatusFullAccess
import platform.EventKit.EKAuthorizationStatusNotDetermined
import platform.EventKit.EKEntityType
import platform.EventKit.EKEntityType.EKEntityTypeEvent
import platform.EventKit.EKEvent
import platform.EventKit.EKEventStore
import platform.EventKit.EKSpan
import platform.Foundation.NSCompoundPredicate
import platform.Foundation.NSDate
import platform.Foundation.NSPredicate
import platform.Foundation.NSString
import platform.Foundation.NSThread
import platform.Foundation.NSURL
import platform.Foundation.NSURLComponents
import platform.Foundation.dateWithTimeIntervalSince1970
import platform.Foundation.timeIntervalSince1970
import platform.MessageUI.MFMessageComposeViewController
import platform.MessageUI.MFMessageComposeViewControllerDelegateProtocol
import platform.MessageUI.MessageComposeResult
import platform.darwin.NSObject
import platform.UIKit.UIApplication
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue
import kotlin.coroutines.resume

/**
 * iOS binding for the agent platform seam.
 *
 * The Maps, Contacts and Calendar read capabilities are implemented here;
 * every other capability still answers through [AbsentPlatformIntegrations],
 * which is a truthful "not implemented on this platform" rather than a stub
 * that pretends.
 *
 * The hand-off is `http://maps.apple.com/?q=…`, which iOS routes to the Maps
 * application. `canOpenURL` on the `maps:` scheme is the capability probe, and
 * iOS refuses it entirely unless the scheme is declared in
 * `LSApplicationQueriesSchemes` — that entry lives in
 * `iosApp/iosApp/Info.plist`.
 *
 * Both calls touch `UIApplication` and must therefore run on the main queue;
 * the work is marshalled there rather than assumed. Nothing here can observe
 * what the user does inside Maps afterwards, which is why the Maps tools
 * declare themselves unverifiable and the step settles `LAUNCHED` +
 * `UNVERIFIABLE`.
 *
 * The Contacts capability reads the Contacts framework and nothing else:
 * read-only, so it settles COMPLETED. Matching is a literal, case-insensitive
 * `NSPredicate` on the given or family name — never a transliteration — and
 * access is asked for, once, at the moment the lookup tool first needs it
 * (ADR 0005); the usage description lives in `NSContactsUsageDescription`.
 *
 * The Calendar read capability reads EventKit and nothing else: read-only, so
 * it settles COMPLETED — the read is its own evidence. It requests **full**
 * access, never the write-only level, because a level that cannot read cannot
 * answer a date-range question; only `EKAuthorizationStatusFullAccess` counts
 * as granted, so a write-only, denied or restricted status is an honest denial
 * rather than an empty range. Access is asked for, once, at the moment the read
 * tool first needs it (ADR 0005); the usage description lives in
 * `NSCalendarsFullAccessUsageDescription`. The calendar write capabilities
 * (create, update, delete) write through the same EventKit store under that same
 * full access — never a narrowed write-only level — and each is verified by
 * reading the event back by identifier.
 */
@OptIn(ExperimentalForeignApi::class)
actual fun platformIntegrations(): PlatformIntegrations = IosPlatformIntegrations

@OptIn(ExperimentalForeignApi::class)
object IosPlatformIntegrations : PlatformIntegrations by AbsentPlatformIntegrations {

    override suspend fun isTargetAppInstalled(target: TargetApp): Boolean = when (target) {
        TargetApp.MAPS -> runCatching { onMain { canOpen(MAPS_SCHEME) } }.getOrDefault(false)
        // The dialler is the Phone application, which answers the tel: scheme.
        TargetApp.DIALER -> runCatching { onMain { canOpen(TEL_SCHEME) } }.getOrDefault(false)
        // WhatsApp answers its own whatsapp: scheme; canOpenURL is refused for it
        // unless the scheme is declared in LSApplicationQueriesSchemes.
        TargetApp.WHATSAPP -> runCatching { onMain { canOpen(WHATSAPP_SCHEME) } }.getOrDefault(false)
        // Nothing else is implemented yet; the absent answer is the truthful one.
        else -> false
    }

    override suspend fun openApp(app: String): Boolean {
        val scheme = when (app) {
            "whatsapp" -> "whatsapp://"
            "maps" -> "maps://"
            "calendar" -> "calshow://"
            "phone" -> "tel://"
            "messages" -> "sms:"
            "mail" -> "mailto:"
            else -> return false
        }
        val url = NSURL(string = scheme) ?: return false
        return openOnMain(url)
    }

    private val messageDelegate = object : NSObject(), MFMessageComposeViewControllerDelegateProtocol {
        override fun messageComposeViewController(
            controller: MFMessageComposeViewController,
            didFinishWithResult: MessageComposeResult,
        ) {
            controller.dismissViewControllerAnimated(true, null)
        }
    }

    override suspend fun composeSms(recipient: String, message: String): Boolean = onMain {
        if (!MFMessageComposeViewController.canSendText()) return@onMain false
        var presenter = UIApplication.sharedApplication.keyWindow?.rootViewController ?: return@onMain false
        while (presenter.presentedViewController != null) presenter = presenter.presentedViewController!!
        val composer = MFMessageComposeViewController()
        composer.recipients = listOf(recipient)
        composer.body = message
        composer.messageComposeDelegate = messageDelegate
        presenter.presentViewController(composer, true, null)
        true
    }

    /**
     * The Mail hand-off.
     *
     * The subject and body go through [QueryEncoding] rather than
     * `queryItems`, because a body is the one value here that regularly carries
     * `&` and `=` — and an unescaped `&` in a mailto query is read as another
     * header, which is how "here are the details & let me know" ends up setting
     * the subject line the user never approved.
     */
    override suspend fun composeEmail(to: String, subject: String, body: String): Boolean {
        val components = NSURLComponents()
        components.scheme = "mailto"
        components.path = to
        components.percentEncodedQuery = QueryEncoding.query(
            listOf("subject" to subject, "body" to body),
        )
        return components.URL?.let { openOnMain(it) } ?: false
    }

    override suspend fun openMapsNavigation(destination: String): Boolean {
        val trimmed = destination.trim()
        if (trimmed.isEmpty()) return false
        val url = mapsNavigationUrl(trimmed) ?: return false
        return runCatching { openOnMain(url) }.getOrDefault(false)
    }

    /**
     * Opens the Phone application with [number] ready.
     *
     * iOS offers no fill-only dialler and no silent placement: a `tel:` URL
     * always routes through the system's own "Call?" confirmation, so the
     * [placeCall] flag cannot bypass a user action here the way ACTION_CALL can
     * on Android. Both paths therefore use `tel:` and the user still confirms on
     * the device; the flag is honoured as far as the platform allows and never
     * faked. Whether a call connected can never be read back.
     */
    override suspend fun openDialer(number: String, placeCall: Boolean): Boolean {
        val trimmed = number.trim()
        if (trimmed.isEmpty()) return false
        if (!runCatching { onMain { canOpen(TEL_SCHEME) } }.getOrDefault(false)) return false
        // A tel: URL carries only digits and a leading +; anything else is not a
        // diallable number and would need no encoding once filtered out.
        val telNumber = trimmed.filter { it.isDigit() || it == '+' }
        if (telNumber.isEmpty()) return false
        val url = NSURL(string = "tel://$telNumber") ?: return false
        return runCatching { openOnMain(url) }.getOrDefault(false)
    }

    /**
     * Opens a WhatsApp chat with [prefilledText] ready in the composer.
     *
     * Prepare and hand off only: the `whatsapp://send` URL opens the chat for
     * the user to review and send. The number goes in as digits with no leading
     * `+`, which is the form WhatsApp's own URL scheme expects. Nothing here can
     * send, and nothing after the hand-off can be read back.
     */
    override suspend fun openWhatsAppChat(number: String, prefilledText: String): Boolean {
        val digits = number.filter { it.isDigit() }
        if (digits.isEmpty()) return false
        if (!runCatching { onMain { canOpen(WHATSAPP_SCHEME) } }.getOrDefault(false)) return false
        val url = whatsappUrl(digits, prefilledText) ?: return false
        return runCatching { openOnMain(url) }.getOrDefault(false)
    }

    override suspend fun openMapsSearch(query: String): Boolean {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return false
        val url = mapsUrl(trimmed) ?: return false
        return runCatching { openOnMain(url) }.getOrDefault(false)
    }

    /**
     * Reads contacts whose given or family name matches [query] literally.
     * No transliteration and no fuzzy matching, so an Arabic name never
     * resolves to a Latin spelling and the caller sees an honest empty list.
     * Candidates are capped: the numbered pick list is a question a human can
     * answer, not a dump of the address book.
     */
    override suspend fun lookupContacts(query: String): List<ContactCandidate> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return emptyList()
        return runCatching { fetchContacts(trimmed) }.getOrDefault(emptyList())
    }

    /**
     * Reads the events whose start falls inside `[fromEpochMs, toEpochMs)` from
     * EventKit.
     *
     * The caller — the calendar read tool — checks full access first; this
     * method additionally defends it, because a fetch without access must never
     * escape as anything but a truthful empty read. EventKit's own predicate
     * spans the range, then each start is re-checked against the half-open
     * bounds to honour the seam's contract exactly. Events are capped: the
     * answer is a list a human can read, not a dump of the whole calendar.
     */
    override suspend fun readCalendarEvents(fromEpochMs: Long, toEpochMs: Long): List<CalendarEvent> {
        if (toEpochMs <= fromEpochMs) return emptyList()
        if (calendarAuthorization() != EKAuthorizationStatusFullAccess) return emptyList()
        return runCatching { fetchEvents(fromEpochMs, toEpochMs) }.getOrDefault(emptyList())
    }

    /**
     * Writes a new event to EventKit and returns the identifier it assigned, or
     * null when access is not full or the store refused the save.
     *
     * Full access is required — the settled decision is never to narrow iOS to a
     * write-only level, and the read-back the create tool performs needs to read
     * anyway. The identifier returned is the write acknowledgement alone: it is
     * the create tool that re-reads by it and only a matching read-back settles
     * VERIFIED.
     */
    override suspend fun createCalendarEvent(draft: CalendarEventDraft): CalendarEventRef? {
        if (calendarAuthorization() != EKAuthorizationStatusFullAccess) return null
        return runCatching {
            val store = EKEventStore()
            val event = EKEvent.eventWithEventStore(store)
            event.title = draft.title
            event.startDate = NSDate.dateWithTimeIntervalSince1970(draft.startEpochMs / 1000.0)
            event.endDate = NSDate.dateWithTimeIntervalSince1970(draft.endEpochMs / 1000.0)
            event.calendar = store.defaultCalendarForNewEvents
            val saved = store.saveEvent(event, EKSpan.EKSpanThisEvent, true, null)
            if (!saved) return@runCatching null
            event.eventIdentifier?.let(::CalendarEventRef)
        }.getOrNull()
    }

    /**
     * Read-back by identifier.
     *
     * Honours the seam's contract exactly: the event when EventKit finds it, null
     * when it is genuinely gone, and a thrown error when access is not full and
     * so the read could not be performed at all. Throwing on missing access is
     * what stops a delete from reporting a *verified absence* it was never
     * allowed to confirm — a null here means gone, never merely unreadable.
     */
    override suspend fun readCalendarEvent(ref: CalendarEventRef): CalendarEvent? {
        if (calendarAuthorization() != EKAuthorizationStatusFullAccess) {
            throw IllegalStateException("full EventKit access is not granted, so the event cannot be read back")
        }
        val store = EKEventStore()
        val event = store.eventWithIdentifier(ref.id) ?: return null
        return mapEvent(event)
    }

    /**
     * Applies [draft] to the event behind [ref]. True only when EventKit found
     * the event and accepted the save; false when access is not full, the event
     * is gone, or the store refused. The update tool re-reads afterwards, so this
     * acknowledgement alone never settles VERIFIED.
     */
    override suspend fun updateCalendarEvent(ref: CalendarEventRef, draft: CalendarEventDraft): Boolean {
        if (calendarAuthorization() != EKAuthorizationStatusFullAccess) return false
        return runCatching {
            val store = EKEventStore()
            val event = store.eventWithIdentifier(ref.id) ?: return@runCatching false
            event.title = draft.title
            event.startDate = NSDate.dateWithTimeIntervalSince1970(draft.startEpochMs / 1000.0)
            event.endDate = NSDate.dateWithTimeIntervalSince1970(draft.endEpochMs / 1000.0)
            store.saveEvent(event, EKSpan.EKSpanThisEvent, true, null)
        }.getOrDefault(false)
    }

    /**
     * Removes the event behind [ref]. True only when EventKit found the event and
     * accepted the removal; false when access is not full, the event is gone, or
     * the store refused. The delete tool confirms absence by re-reading [ref]
     * afterwards, so this acknowledgement alone never settles VERIFIED.
     */
    override suspend fun deleteCalendarEvent(ref: CalendarEventRef): Boolean {
        if (calendarAuthorization() != EKAuthorizationStatusFullAccess) return false
        return runCatching {
            val store = EKEventStore()
            val event = store.eventWithIdentifier(ref.id) ?: return@runCatching false
            store.removeEvent(event, EKSpan.EKSpanThisEvent, true, null)
        }.getOrDefault(false)
    }

    override suspend fun isPermissionGranted(permission: PlatformPermission): Boolean =
        when (permission) {
            PlatformPermission.CONTACTS -> contactsAuthorization() == CNAuthorizationStatusAuthorized ||
                contactsAuthorization() == CNAuthorizationStatusLimited
            // Only full access can read events back. A write-only, denied or
            // restricted status is treated as not granted, so the read tool
            // reports an honest denial rather than an empty range.
            PlatformPermission.CALENDAR -> calendarAuthorization() == EKAuthorizationStatusFullAccess
            // A calendar write needs the same full access: the settled decision is
            // never to narrow iOS to a write-only level, and every write is
            // verified by reading it back, which full access is what allows.
            PlatformPermission.CALENDAR_WRITE -> calendarAuthorization() == EKAuthorizationStatusFullAccess
            // iOS has no runtime call permission: a tel: hand-off is gated by the
            // system's own "Call?" confirmation instead, so there is no OS consent
            // to hold or lack. Reporting granted keeps the tool's permission check
            // honest — it is not a substitute for the standing Grant the direct
            // path still requires, and the user still confirms on the device.
            PlatformPermission.CALL -> true
            // Nothing else is implemented yet; the absent answer is the truthful one.
            else -> false
        }

    /**
     * Asks for access at first need. Unlike Android, iOS answers the dialog
     * through a completion handler, so this suspends until the user decides and
     * the same turn can go on to read when access is granted. A status that is
     * already decided is never re-asked — iOS would not show a dialog anyway —
     * and anything unimplemented falls through to the truthful absent answer.
     *
     * The calendar path requests **full** access, never the write-only level:
     * a level that cannot read cannot answer a date-range question, so the
     * grant the read tool needs is `EKAuthorizationStatusFullAccess`.
     */
    override suspend fun requestPermission(permission: PlatformPermission): Boolean {
        if (isPermissionGranted(permission)) return true
        return when (permission) {
            PlatformPermission.CONTACTS ->
                if (contactsAuthorization() != CNAuthorizationStatusNotDetermined) {
                    false
                } else {
                    suspendCancellableCoroutine { continuation ->
                        CNContactStore().requestAccessForEntityType(ENTITY_CONTACTS) { granted, _ ->
                            continuation.resume(granted)
                        }
                    }
                }

            // The calendar read and write paths both request full access — never
            // the write-only level — so a create, update or delete asks for the
            // same grant the read does, and one dialog covers both.
            PlatformPermission.CALENDAR, PlatformPermission.CALENDAR_WRITE ->
                if (calendarAuthorization() != EKAuthorizationStatusNotDetermined) {
                    false
                } else {
                    suspendCancellableCoroutine { continuation ->
                        EKEventStore().requestFullAccessToEventsWithCompletion { granted, _ ->
                            continuation.resume(granted)
                        }
                    }
                }

            // Nothing else is implemented yet; the absent answer is the truthful one.
            else -> false
        }
    }

    private fun contactsAuthorization(): CNAuthorizationStatus =
        CNContactStore.authorizationStatusForEntityType(ENTITY_CONTACTS)

    private fun calendarAuthorization(): EKAuthorizationStatus =
        EKEventStore.authorizationStatusForEntityType(ENTITY_EVENT)

    private fun fetchContacts(query: String): List<ContactCandidate> {
        val store = CNContactStore()
        val matches = store.unifiedContactsMatchingPredicate(
            namePredicate(query),
            keysToFetch = listOf(
                CNContactIdentifierKey,
                CNContactGivenNameKey,
                CNContactFamilyNameKey,
                CNContactPhoneNumbersKey,
                CNContactPostalAddressesKey,
                CNContactEmailAddressesKey,
            ),
            error = null,
        ) ?: return emptyList()
        return matches
            .filterIsInstance<CNContact>()
            .take(MAX_CANDIDATES)
            .mapNotNull { contact -> candidateOf(contact) }
    }

    /**
     * A literal name match on the given or family name, case-insensitive —
     * the same comparison the framework's own matching-name predicate makes.
     * The query goes in as a `%@` argument, never into the format string, so
     * it can contain no predicate syntax of its own.
     */
    private fun namePredicate(query: String): NSPredicate {
        // A `%@` variadic argument must be an NSString, not a Kotlin String.
        val arg: NSString = query as NSString
        return NSCompoundPredicate.orPredicateWithSubpredicates(
            listOf(
                NSPredicate.predicateWithFormat("givenName BEGINSWITH[cd] %@", arg),
                NSPredicate.predicateWithFormat("familyName BEGINSWITH[cd] %@", arg),
                NSPredicate.predicateWithFormat("givenName CONTAINS[cd] %@", arg),
                NSPredicate.predicateWithFormat("familyName CONTAINS[cd] %@", arg),
            ),
        )
    }

    private fun candidateOf(contact: CNContact): ContactCandidate? {
        val displayName = listOf(contact.givenName, contact.familyName)
            .filter { it.isNotBlank() }
            .joinToString(" ")
        if (displayName.isBlank()) return null
        val phones = (contact.phoneNumbers ?: emptyList<Any?>())
            .filterIsInstance<CNLabeledValue>()
            .mapNotNull { labeled -> (labeled.value as? CNPhoneNumber)?.stringValue }
            .filter { it.isNotBlank() }
        val postal = (contact.postalAddresses ?: emptyList<Any?>())
            .filterIsInstance<CNLabeledValue>()
            .firstNotNullOfOrNull { labeled ->
                (labeled.value as? CNPostalAddress)?.let { address ->
                    listOf(address.street, address.city, address.postalCode)
                        .filter { it.isNotBlank() }
                        .joinToString(", ")
                        .takeIf { it.isNotEmpty() }
                }
            }
        return ContactCandidate(
            id = contact.identifier,
            displayName = displayName,
            phoneNumbers = phones,
            postalAddress = postal,
            emailAddresses = contact.emailAddresses.filterIsInstance<CNLabeledValue>()
                .mapNotNull { it.value as? String }.filter { it.isNotBlank() },
        )
    }

    /**
     * The events whose start falls inside `[from, to)`, read through EventKit's
     * own range predicate. The predicate returns every event that overlaps the
     * range, so each start is re-checked against the half-open bounds to honour
     * the seam's contract exactly. Ordered by start; capped at [MAX_EVENTS].
     */
    private fun fetchEvents(fromEpochMs: Long, toEpochMs: Long): List<CalendarEvent> {
        val store = EKEventStore()
        val predicate = store.predicateForEventsWithStartDate(
            startDate = NSDate.dateWithTimeIntervalSince1970(fromEpochMs / 1000.0),
            endDate = NSDate.dateWithTimeIntervalSince1970(toEpochMs / 1000.0),
            calendars = null,
        )
        val matches = store.eventsMatchingPredicate(predicate)
        return matches
            .filterIsInstance<EKEvent>()
            .mapNotNull { event -> eventOf(event, fromEpochMs, toEpochMs) }
            .sortedBy { it.startEpochMs }
            .take(MAX_EVENTS)
    }

    /**
     * Maps one EventKit event to the shared shape, keeping only those whose
     * start is inside the half-open range `[from, to)`. The dates are read as
     * seconds since the epoch and scaled to the milliseconds the seam speaks.
     */
    private fun eventOf(event: EKEvent, fromEpochMs: Long, toEpochMs: Long): CalendarEvent? {
        val id = event.eventIdentifier ?: return null
        val startDate = event.startDate ?: return null
        val endDate = event.endDate ?: return null
        val startEpochMs = (startDate.timeIntervalSince1970 * 1000.0).toLong()
        if (startEpochMs < fromEpochMs || startEpochMs >= toEpochMs) return null
        val endEpochMs = (endDate.timeIntervalSince1970 * 1000.0).toLong()
        return CalendarEvent(
            ref = CalendarEventRef(id),
            title = event.title.orEmpty(),
            startEpochMs = startEpochMs,
            endEpochMs = endEpochMs,
        )
    }

    /**
     * Maps one EventKit event to the shared shape with no range filtering, for a
     * read-back by identifier. The dates are read as seconds since the epoch and
     * scaled to the milliseconds the seam speaks. A missing identifier or date
     * yields null, which the caller treats as an event it could not read.
     */
    private fun mapEvent(event: EKEvent): CalendarEvent? {
        val id = event.eventIdentifier ?: return null
        val startDate = event.startDate ?: return null
        val endDate = event.endDate ?: return null
        return CalendarEvent(
            ref = CalendarEventRef(id),
            title = event.title.orEmpty(),
            startEpochMs = (startDate.timeIntervalSince1970 * 1000.0).toLong(),
            endEpochMs = (endDate.timeIntervalSince1970 * 1000.0).toLong(),
        )
    }

    /** True when some application on this device answers [scheme]. */
    private fun canOpen(scheme: String): Boolean {
        val url = NSURL(string = scheme) ?: return false
        return UIApplication.sharedApplication.canOpenURL(url)
    }

    /**
     * Opens [url] and reports only whether the system accepted the hand-off.
     *
     * `UIApplication.openURL` is main-queue-only, and its completion handler is
     * what carries the answer back, so the call itself is marshalled to the main
     * queue and the suspension resumes from the handler. Marshalling the
     * suspending call through a non-suspending lambda is not possible, which is
     * why this path dispatches rather than reusing [onMain].
     */
    private suspend fun openOnMain(url: NSURL): Boolean = suspendCancellableCoroutine { continuation ->
        dispatch_async(dispatch_get_main_queue()) {
            UIApplication.sharedApplication.openURL(url, emptyMap<Any?, Any?>()) { opened ->
                continuation.resume(opened)
            }
        }
    }

    /**
     * The Maps search URL. The query is encoded by [QueryEncoding] rather than
     * by `NSURLComponents`, so a search for `coffee & tea` stays one search.
     */
    private fun mapsUrl(query: String): NSURL? {
        val components = NSURLComponents(string = MAPS_SEARCH_BASE) ?: return null
        components.percentEncodedQuery = QueryEncoding.query(listOf("q" to query))
        return components.URL
    }

    /**
     * The Apple Maps navigation URL. `daddr` sets the route's end point and
     * `dirflg=d` asks for driving directions, which is what turns a bare map
     * into a navigation hand-off. The destination is model text, so it goes
     * through [QueryEncoding] and cannot append a parameter of its own.
     */
    private fun mapsNavigationUrl(destination: String): NSURL? {
        val components = NSURLComponents(string = MAPS_SEARCH_BASE) ?: return null
        components.percentEncodedQuery = QueryEncoding.query(
            listOf("daddr" to destination, "dirflg" to "d"),
        )
        return components.URL
    }

    /**
     * The WhatsApp chat URL. The prefilled text is user-approved text that may
     * contain anything, so [QueryEncoding] keeps it one value — a message with
     * `&` or `=` in it stays the message the card showed.
     */
    private fun whatsappUrl(digits: String, text: String): NSURL? {
        val components = NSURLComponents(string = WHATSAPP_SEND_BASE) ?: return null
        components.percentEncodedQuery = QueryEncoding.query(
            listOf("phone" to digits, "text" to text),
        )
        return components.URL
    }

    /** Runs [block] on the main queue, awaiting it when this is not the main thread. */
    private suspend fun <T> onMain(block: () -> T): T {
        if (NSThread.isMainThread) return block()
        return suspendCancellableCoroutine { continuation ->
            dispatch_async(dispatch_get_main_queue()) {
                continuation.resume(block())
            }
        }
    }

    private const val MAPS_SCHEME = "maps://"
    private const val MAPS_SEARCH_BASE = "http://maps.apple.com/"

    /** The Phone application's scheme, probed before a dial hand-off. */
    private const val TEL_SCHEME = "tel://"

    /** WhatsApp's own scheme, probed before a chat hand-off; both must be declared
     * in `LSApplicationQueriesSchemes` or `canOpenURL` is refused outright. */
    private const val WHATSAPP_SCHEME = "whatsapp://"
    private const val WHATSAPP_SEND_BASE = "whatsapp://send"

    /** The most candidates one lookup may park: a list a human can answer. */
    private const val MAX_CANDIDATES = 10

    /** The most events one range read returns: a list a human can read. */
    private const val MAX_EVENTS = 50

    /** The only entity type the Contacts framework grants access to. */
    private val ENTITY_CONTACTS: CNEntityType = CNEntityTypeContacts

    /** The only entity type the calendar read cares about: events. */
    private val ENTITY_EVENT: EKEntityType = EKEntityTypeEvent
}
