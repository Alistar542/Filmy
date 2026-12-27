package app.filmy.data

import android.util.Xml
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.InputStream
import java.util.GregorianCalendar
import java.util.TimeZone
import java.util.zip.GZIPInputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.CacheControl
import okhttp3.Request
import org.xmlpull.v1.XmlPullParser

class Programme(val start: Long, val stop: Long, val title: String)

/** What a channel is showing and what follows; either can be unknown. */
class OnAir(val now: Programme? = null, val next: Programme? = null, val progress: Float = 0f)

/** Listings by [Channel.id]. */
class Guide(private val byChannel: Map<String, List<Programme>> = emptyMap()) {
    val isEmpty get() = byChannel.isEmpty()

    fun onAir(channel: Channel, at: Long): OnAir {
        val list = byChannel[channel.id] ?: return OnAir()
        val i = list.indexOfFirst { it.stop > at }
        if (i < 0) return OnAir()
        val first = list[i]
        if (first.start > at) return OnAir(next = first)
        return OnAir(first, list.getOrNull(i + 1), (at - first.start).toFloat() / (first.stop - first.start))
    }
}

/**
 * The TV guide, from free XMLTV files (no key needed). The first two sources and the matching rules are the
 * web app's (scripts/epg-plugin.js and src/api/epg.js). It is a bonus: any failure just means no listings.
 */
object GuideSource {
    // In order of preference: a channel's listings come from the first that has any.
    private val SOURCES = listOf("https://www.open-epg.com/files/india.xml.gz", "https://iptv-epg.org/files/epg-in.xml.gz")
    // Only for channels the sources above have nothing on, such as Kairali TV. It is matched on its own: it spells
    // many ids differently, and pooled with the others those names would count as two channels and match neither.
    private const val GAPS = "https://epgshare01.online/epgshare01/epg_ripper_IN4.xml.gz"
    private const val REFRESH = 12 * 3600_000L
    private const val AHEAD = 36 * 3600_000L

    private class Source(val listings: Map<String, List<Programme>>, val names: Map<String, String>)
    /** A source as read from its file: [stamp] is the file's date then, [at] when it was read. */
    private class Read(val source: Source, val stamp: Long, val at: Long)

    private val lock = Mutex()
    private val read = HashMap<Int, Read>()

    /**
     * The guide matched to these channels, getting fuller as it goes: first what was saved last time, which
     * takes no time to read, then again after each source. Downloaded files are kept in [dir] until replaced.
     */
    fun load(dir: File, channels: List<Channel>): Flow<Guide> = flow {
        if (channels.isEmpty()) return@flow
        val saved = File(dir, "guide-saved")
        val known = readSaved(saved).filterKeys { id -> channels.any { it.id == id } }
        if (known.isNotEmpty()) emit(Guide(known))
        lock.withLock {
            val context = currentCoroutineContext()
            val urls = SOURCES + GAPS
            var fresh = emptyMap<String, List<Programme>>()
            urls.forEachIndexed { i, url ->
                val file = File(dir, "guide-$i.xml.gz")
                val age = System.currentTimeMillis() - file.lastModified()
                var got: Source? = null
                if (!file.exists() || age !in 0..REFRESH) got = attempt { download(url, file) { context.ensureActive() } }
                val last = read[i]
                if (got == null && file.exists() && (last == null || last.stamp != file.lastModified() || System.currentTimeMillis() - last.at > REFRESH)) {
                    got = attempt { parse(file) { context.ensureActive() } }
                }
                if (got != null && got.listings.isNotEmpty()) read[i] = Read(got, file.lastModified(), System.currentTimeMillis())
                val now = matched(channels)
                if (now.size > fresh.size || i == urls.lastIndex) {
                    fresh = now
                    if (fresh.isNotEmpty()) emit(Guide(known + fresh))
                }
            }
            if (fresh.isNotEmpty()) attempt { save(saved, readSaved(saved) + fresh) }
        }
    }.flowOn(Dispatchers.IO)

    /** Listings for these channels from the sources read so far. */
    private fun matched(channels: List<Channel>): Map<String, List<Programme>> {
        val listings = HashMap<String, List<Programme>>()
        val names = HashMap<String, String>()
        // Later entries win, so the preferred source goes last.
        for (i in SOURCES.indices.reversed()) {
            val got = read[i]?.source ?: continue
            listings.putAll(got.listings)
            names.putAll(got.names)
        }
        val gaps = read[SOURCES.size]?.source
        val out = HashMap<String, List<Programme>>()
        listOfNotNull(Source(listings, names), gaps).forEach { source -> match(source, channels).forEach { (id, list) -> out.getOrPut(id) { list } } }
        return out
    }

    /** Channels already saved are kept, so that opening Live TV or Home doesn't drop the other's. */
    private fun save(file: File, guide: Map<String, List<Programme>>) {
        val now = System.currentTimeMillis()
        val current = guide.mapValues { (_, list) -> list.filter { it.stop > now } }.filterValues { it.isNotEmpty() }
        val part = File(file.path + ".part")
        DataOutputStream(part.outputStream().buffered()).use { out ->
            out.writeInt(current.size)
            current.forEach { (id, list) ->
                out.writeUTF(id)
                out.writeInt(list.size)
                list.forEach {
                    out.writeLong(it.start)
                    out.writeLong(it.stop)
                    out.writeUTF(it.title.take(300))
                }
            }
        }
        part.renameTo(file)
    }

    private fun readSaved(file: File): Map<String, List<Programme>> = attempt {
        DataInputStream(file.inputStream().buffered()).use { input ->
            List(input.readInt()) { input.readUTF() to List(input.readInt()) { Programme(input.readLong(), input.readLong(), input.readUTF()) } }.toMap()
        }
    } ?: emptyMap()

    private inline fun <T> attempt(block: () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    /** The new file's listings, or null when the last good file was left in place. */
    private suspend fun download(url: String, to: File, check: () -> Unit): Source? {
        val request = Request.Builder().url(url).cacheControl(CacheControl.Builder().noStore().build()).build()
        val part = File(to.path + ".part")
        try {
            Http.call(request).use { res ->
                val body = res.body
                if (!res.isSuccessful || body == null) return null
                part.outputStream().use { body.byteStream().copyTo(it) }
            }
            // Only a file with current listings replaces the last good one.
            val got = parse(part, check)
            return if (got.listings.isNotEmpty() && part.renameTo(to)) got else null
        } finally {
            part.delete()
        }
    }

    private fun open(file: File): InputStream {
        val input = file.inputStream().buffered()
        input.mark(2)
        val gzipped = input.read() == 0x1f && input.read() == 0x8b
        input.reset()
        return if (gzipped) GZIPInputStream(input).buffered() else input
    }

    // The files are tens of megabytes unpacked, so they are read as a stream, keeping only titles and times.
    private fun parse(file: File, check: () -> Unit): Source = open(file).use { input ->
        val xml = Xml.newPullParser()
        xml.setInput(input, null)
        val from = System.currentTimeMillis() - 3600_000L
        val to = from + 3600_000L + AHEAD
        val listings = HashMap<String, MutableList<Programme>>()
        val names = HashMap<String, String>()
        var channel: String? = null
        var start = 0L
        var stop = 0L
        var count = 0
        while (xml.next() != XmlPullParser.END_DOCUMENT) {
            if (xml.eventType != XmlPullParser.START_TAG) continue
            when (xml.name) {
                "channel" -> channel = xml.getAttributeValue(null, "id")?.lowercase()
                "display-name" -> channel?.let { id -> names[id] = xml.nextText().removePrefix("IN - ").replace(Regex("\\.in$", RegexOption.IGNORE_CASE), "").trim() }
                "programme" -> {
                    if (++count % 2000 == 0) check()
                    start = time(xml.getAttributeValue(null, "start"))
                    stop = time(xml.getAttributeValue(null, "stop"))
                    channel = xml.getAttributeValue(null, "channel")?.lowercase()
                }
                "title" -> {
                    val id = channel
                    if (id != null && stop > from && start < to) {
                        val title = xml.nextText().trim()
                        // Channels the site knows nothing about are padded with "No Data".
                        if (title.isNotEmpty() && title != "No Data") listings.getOrPut(id) { mutableListOf() } += Programme(start, stop, title)
                        // A second title for the same programme (another language) is ignored.
                        channel = null
                    }
                }
            }
        }
        listings.values.forEach { list -> list.sortBy { it.start } }
        Source(listings, names.filterKeys { it in listings })
    }

    private val utc = TimeZone.getTimeZone("UTC")

    /** "20261212003000 +0530" in milliseconds since 1970, or 0. */
    private fun time(stamp: String?): Long {
        if (stamp == null || stamp.length < 14) return 0
        fun number(from: Int, to: Int) = stamp.substring(from, to).toIntOrNull()
        val calendar = GregorianCalendar(utc)
        calendar.clear()
        calendar.set(
            number(0, 4) ?: return 0, (number(4, 6) ?: return 0) - 1, number(6, 8) ?: return 0,
            number(8, 10) ?: return 0, number(10, 12) ?: return 0, number(12, 14) ?: return 0,
        )
        val zone = stamp.substring(14).trim()
        val offset = if (zone.length == 5 && (zone[0] == '+' || zone[0] == '-')) {
            val minutes = (zone.substring(1, 3).toIntOrNull() ?: 0) * 60 + (zone.substring(3).toIntOrNull() ?: 0)
            (if (zone[0] == '-') -minutes else minutes) * 60_000L
        } else 0L
        return calendar.timeInMillis - offset
    }

    // The playlist and the guides don't always agree on ids ("HarvestTV.in" against "HarvestTV24x7.in"), so
    // channels are also matched by name: first in full, then without trailing words that don't tell them apart.
    private val filler = Regex("tv|hd|sd|channel|24[x×*/]7")
    private val word = Regex("[\\p{L}\\p{M}\\p{N}×*/]+")
    private val brackets = Regex("\\([^)]*\\)")
    private val allDay = Regex("24\\s*[x×*/]\\s*7")

    private fun words(name: String): List<String> = word.findAll(
        name.lowercase().replace("&", " and ").replace("+", " plus ").replace(brackets, " ").replace(allDay, " 24x7 "),
    ).map { it.value }.toList()

    private fun fullKey(name: String) = words(name).joinToString("")

    private fun shortKey(name: String): String {
        val list = words(name)
        var end = list.size
        while (end > 1 && filler.matches(list[end - 1])) end--
        return list.subList(0, end).joinToString("")
    }

    /** A name that fits two guide channels matches neither. */
    private fun match(source: Source, channels: List<Channel>): Map<String, List<Programme>> {
        fun index(key: (String) -> String) = HashMap<String, String?>().also { map ->
            source.names.forEach { (id, name) ->
                val k = key(name)
                map[k] = if (map.containsKey(k)) null else id
            }
        }
        val full = index(::fullKey)
        val short = index(::shortKey)
        val out = HashMap<String, List<Programme>>()
        channels.forEach { c ->
            val id = c.tvgId.substringBefore('@').lowercase()
            val found = if (id in source.listings) id else full[fullKey(c.name)] ?: short[shortKey(c.name)]
            source.listings[found]?.let { out[c.id] = it }
        }
        return out
    }
}
