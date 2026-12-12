package net.jkos.tonearm.lessons

/**
 * What the phone and the watch say to each other over the Wear Data Layer. One place, so the two
 * sides cannot drift: both modules depend on this one.
 *
 * Phone to watch (DataClient items, which survive either side restarting):
 *   /sylibos/pack/<course>      the course pack, as an Asset, with its ETag
 *   /sylibos/state/<course>     the server's facet states for that course, ALL of them, as an
 *                               Asset: a course's states pass a DataItem's 100 KB, and an item
 *                               only keeps its newest version, so a changes-only item could be
 *                               lost if two arrived while the watch was away
 *   /sylibos/settings           nudge windows, lesson size, new per day, time zone
 * Watch to phone (MessageClient, acknowledged; the watch keeps an answer until it is):
 *   /sylibos/reviews            a batch of answers, JSON
 *   /sylibos/reviews/ack        the phone's reply: the ids it has stored
 *   /sylibos/sync               ask the phone to sync now (the watch's "refresh")
 */
object Wire {
    const val PACK_PREFIX = "/sylibos/pack/"
    const val STATE_PREFIX = "/sylibos/state/"
    const val SETTINGS = "/sylibos/settings"
    const val REVIEWS = "/sylibos/reviews"
    const val REVIEWS_ACK = "/sylibos/reviews/ack"
    const val SYNC = "/sylibos/sync"

    const val KEY_ASSET = "pack"
    const val KEY_ETAG = "etag"
    const val KEY_JSON = "json"
    const val KEY_AT = "at"

    /** Exercise kinds the watch can show. Typed, numeric and the rest need a keyboard. */
    val WATCH_KINDS = listOf("mcq", "ink", "speech", "tone", "flash", "order", "match")

    fun packPath(course: String) = PACK_PREFIX + course
    fun statePath(course: String) = STATE_PREFIX + course
    fun courseOf(path: String): String? = when {
        path.startsWith(PACK_PREFIX) -> path.removePrefix(PACK_PREFIX)
        path.startsWith(STATE_PREFIX) -> path.removePrefix(STATE_PREFIX)
        else -> null
    }?.takeIf { it.isNotEmpty() }
}
