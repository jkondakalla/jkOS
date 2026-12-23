package net.jkos.launcher

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.BatteryManager
import android.os.Build
import android.provider.CalendarContract
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.time.TimeRangeFilter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt

data class Event(val title: String, val begin: Long, val end: Long, val allDay: Boolean, val color: Int)
data class Day(val date: String, val code: Int, val hi: Int, val lo: Int)
enum class WeatherIssue { NeedsPermission, NoLocation, Failed }

/** One hour of the forecast: when it starts, its temperature in °F, its weather and the chance of rain. */
data class Hour(val at: Long, val f: Int, val code: Int, val rain: Int)
data class Weather(val tempF: Double, val code: Int, val days: List<Day>, val at: Long, val place: String, val hours: List<Hour> = emptyList())

/** Open-Meteo's hours: local times without a zone, so the reply's own offset makes them moments. An hour with a gap is left out. */
fun parseHours(j: JSONObject): List<Hour> {
    val h = j.optJSONObject("hourly") ?: return emptyList()
    val at = h.getJSONArray("time"); val f = h.getJSONArray("temperature_2m"); val c = h.getJSONArray("weather_code"); val r = h.optJSONArray("precipitation_probability")
    val off = java.time.ZoneOffset.ofTotalSeconds(j.optInt("utc_offset_seconds"))
    return (0 until at.length()).filter { !f.isNull(it) && !c.isNull(it) }.map {
        Hour(java.time.LocalDateTime.parse(at.getString(it)).toInstant(off).toEpochMilli(), f.getDouble(it).roundToInt(), c.getInt(it), r?.optInt(it, 0) ?: 0)
    }
}

/**
 * Everything Home shows that comes from outside the launcher. Each feed is cached in
 * SharedPreferences and loaded from that cache before the first frame, then refreshed in the
 * background. Home never waits on a provider, the network or Health Connect.
 */
class Feeds(private val ctx: Context) {
    private val sp = ctx.getSharedPreferences("feeds", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    var events by mutableStateOf<List<Event>>(emptyList()); private set
    var weather by mutableStateOf<Weather?>(null); private set
    var steps by mutableStateOf<Long?>(null); private set
    var calories by mutableStateOf<Int?>(null); private set
    var battery by mutableStateOf(-1); private set
    var charging by mutableStateOf(false); private set
    var alarm by mutableStateOf<Long?>(null); private set
    var dnd by mutableStateOf(false); private set
    var calendarDenied by mutableStateOf(false); private set
    /** Why there is no forecast to show; null while one is being fetched or is here. */
    var weatherIssue by mutableStateOf<WeatherIssue?>(null); private set

    /** The day, the clock or the time zone changed under us. */
    var onNewDay: () -> Unit = {}
    var onClockSet: () -> Unit = {}

    val healthPerms = setOf(
        HealthPermission.getReadPermission(StepsRecord::class),
        HealthPermission.getReadPermission(TotalCaloriesBurnedRecord::class),
    )

    init {
        runCatching { events = parseEvents(JSONArray(sp.getString("events", "[]"))).filter { it.end > System.currentTimeMillis() } }
        runCatching { sp.getString("weather", null)?.let { weather = parseWeather(JSONObject(it)) } }
        if (sp.getString("healthDay", "") == LocalDate.now().toString()) {
            steps = sp.getLong("steps", -1).takeIf { it >= 0 }
            calories = sp.getInt("calories", -1).takeIf { it >= 0 }
        }
        readDnd(); readAlarm()
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                Intent.ACTION_BATTERY_CHANGED -> readBattery(i)
                NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED -> readDnd()
                AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED -> readAlarm()
                Intent.ACTION_TIME_CHANGED -> onClockSet()
                Intent.ACTION_DATE_CHANGED, Intent.ACTION_TIMEZONE_CHANGED -> { newDay(); refresh(force = true); onNewDay() }
            }
        }
    }

    fun start() {
        val f = IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED)
            addAction(AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_DATE_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        // All system broadcasts: NOT_EXPORTED is correct and keeps other apps out.
        ctx.registerReceiver(receiver, f, Context.RECEIVER_NOT_EXPORTED)?.let { readBattery(it) }
    }

    private var watchingCalendar = false

    /** The provider refuses an observer without READ_CALENDAR (a SecurityException that kills
     *  onCreate on a fresh install), so watch only once it's granted; refreshCalendar retries. */
    private fun watchCalendar() {
        if (watchingCalendar) return
        watchingCalendar = runCatching {
            ctx.contentResolver.registerContentObserver(CalendarContract.Instances.CONTENT_URI, true,
                object : android.database.ContentObserver(android.os.Handler(android.os.Looper.getMainLooper())) {
                    override fun onChange(selfChange: Boolean) = refreshCalendar()
                })
        }.isSuccess
    }

    private var lastRefresh = 0L
    private var day = LocalDate.now()

    /** Yesterday's steps, calories and events never stand in for today's. */
    private fun newDay() {
        val d = LocalDate.now()
        if (d == day) return
        day = d
        steps = null; calories = null
        events = events.filter { it.end > System.currentTimeMillis() }
    }

    /** Called on every resume; cheap feeds always, the network only when stale. */
    fun refresh(force: Boolean = false, place: String = lastPlace) {
        lastPlace = place
        newDay()
        readDnd(); readAlarm()
        val now = System.currentTimeMillis()
        if (!force && now - lastRefresh < 20_000) return
        lastRefresh = now
        refreshCalendar()
        refreshHealth()
        val w = weather
        if (force || w == null || now - w.at > 30 * 60_000 || w.hours.isEmpty() || w.place != placeTag(place)) refreshWeather(place)
    }

    private var lastPlace = ""

    private fun has(p: String) = ctx.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    private fun readBattery(i: Intent) {
        val l = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val s = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        if (l >= 0) battery = (l * 100f / s).roundToInt()
        val st = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        charging = st == BatteryManager.BATTERY_STATUS_CHARGING || st == BatteryManager.BATTERY_STATUS_FULL
    }

    private fun readDnd() {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        dnd = nm.currentInterruptionFilter > NotificationManager.INTERRUPTION_FILTER_ALL
    }

    private fun readAlarm() {
        alarm = ctx.getSystemService(AlarmManager::class.java).nextAlarmClock?.triggerTime
    }

    // ── Calendar ─────────────────────────────────────────────────────────────

    fun refreshCalendar() {
        if (!has(Manifest.permission.READ_CALENDAR)) { calendarDenied = true; return }
        calendarDenied = false
        watchCalendar()
        scope.launch {
            val list = withContext(Dispatchers.IO) { runCatching { queryToday() }.getOrNull() } ?: return@launch
            events = list
            sp.edit().putString("events", JSONArray(list.map {
                JSONObject().put("t", it.title).put("b", it.begin).put("e", it.end).put("a", it.allDay).put("c", it.color)
            }).toString()).apply()
        }
    }

    private fun queryToday(): List<Event> {
        val z = ZoneId.systemDefault()
        val today = LocalDate.now()
        val start = today.atStartOfDay(z).toInstant().toEpochMilli()
        val end = today.plusDays(1).atStartOfDay(z).toInstant().toEpochMilli()
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon()
            .appendPath(start.toString()).appendPath(end.toString()).build()
        val cols = arrayOf(
            CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN, CalendarContract.Instances.END,
            CalendarContract.Instances.ALL_DAY, CalendarContract.Instances.DISPLAY_COLOR,
            CalendarContract.Instances.SELF_ATTENDEE_STATUS, CalendarContract.Instances.VISIBLE,
        )
        val out = ArrayList<Event>()
        ctx.contentResolver.query(uri, cols, null, null, CalendarContract.Instances.BEGIN + " ASC")?.use { c ->
            while (c.moveToNext()) {
                if (c.getInt(6) == 0) continue
                if (c.getInt(5) == CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED) continue
                val allDay = c.getInt(3) == 1
                var b = c.getLong(1); var e = c.getLong(2)
                if (!fallsOn(today, z, b, e, allDay)) continue
                if (allDay) { b = start; e = end }
                out += Event(c.getString(0) ?: "(untitled)", b, e, allDay, c.getInt(4))
            }
        }
        return out
    }

    private fun parseEvents(a: JSONArray) = (0 until a.length()).map {
        val o = a.getJSONObject(it)
        Event(o.getString("t"), o.getLong("b"), o.getLong("e"), o.getBoolean("a"), o.getInt("c"))
    }

    /** The longest free stretch left today, between now (or 8 am) and 10 pm. */
    fun longestBreak(now: Long): Long? {
        val z = ZoneId.systemDefault()
        val day = LocalDate.now()
        val winStart = maxOf(now, day.atTime(8, 0).atZone(z).toInstant().toEpochMilli())
        val winEnd = day.atTime(22, 0).atZone(z).toInstant().toEpochMilli()
        if (winEnd <= winStart) return null
        val busy = events.filter { !it.allDay && it.end > winStart && it.begin < winEnd }
            .map { maxOf(it.begin, winStart) to minOf(it.end, winEnd) }.sortedBy { it.first }
        var cursor = winStart; var best = 0L
        for ((b, e) in busy) {
            if (b > cursor) best = maxOf(best, b - cursor)
            cursor = maxOf(cursor, e)
        }
        return maxOf(best, winEnd - cursor)
    }

    // ── Weather (Open-Meteo: no key, no account) ─────────────────────────────

    private fun placeTag(place: String) = if (place.isBlank()) "auto" else place.substringBefore('|')

    fun refreshWeather(place: String) {
        weatherIssue = null
        scope.launch {
            var issue = WeatherIssue.Failed
            val w = withContext(Dispatchers.IO) {
                runCatching {
                    val (lat, lon) = if (place.isBlank()) locate() ?: run {
                        issue = if (has(Manifest.permission.ACCESS_COARSE_LOCATION)) WeatherIssue.NoLocation else WeatherIssue.NeedsPermission
                        return@runCatching null
                    }
                    else place.split('|').let { it[1].toDouble() to it[2].toDouble() }
                    fetchWeather(lat, lon, placeTag(place))
                }.getOrNull()
            }
            // A slower answer for a place that's no longer the chosen one is dropped.
            if (placeTag(lastPlace) != placeTag(place)) return@launch
            if (w == null) {
                weatherIssue = issue
                // Another place's forecast is wrong, not stale.
                if (weather?.place != placeTag(place)) weather = null
                return@launch
            }
            weather = w
            sp.edit().putString("weather", weatherJson(w).toString()).apply()
        }
    }

    @Suppress("MissingPermission")
    private fun locate(): Pair<Double, Double>? {
        if (!has(Manifest.permission.ACCESS_COARSE_LOCATION)) return null
        val lm = ctx.getSystemService(LocationManager::class.java)
        val best: Location? = lm.getProviders(true).mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
            .maxByOrNull { it.time }
        val loc = best ?: askWhere(lm)
            // Yesterday's town beats no forecast at all.
            ?: return sp.getString("lastWhere", null)?.split('|')?.let { it[0].toDouble() to it[1].toDouble() }
        // Two decimals (~1 km) is all a forecast needs; nothing finer leaves the phone.
        fun r(x: Double) = (x * 100).roundToInt() / 100.0
        return (r(loc.latitude) to r(loc.longitude)).also { sp.edit().putString("lastWhere", "${it.first}|${it.second}").apply() }
    }

    /** No app has asked lately, so nothing is remembered: ask each way the phone has, the cheapest first. */
    @Suppress("MissingPermission")
    private fun askWhere(lm: LocationManager): Location? {
        if (Build.VERSION.SDK_INT < 30) return null
        for (p in listOf("fused", LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)) {
            if (runCatching { lm.isProviderEnabled(p) }.getOrDefault(false).not()) continue
            val q = java.util.concurrent.ArrayBlockingQueue<java.util.Optional<Location>>(1)
            val stop = android.os.CancellationSignal()
            if (runCatching { lm.getCurrentLocation(p, stop, ctx.mainExecutor) { q.offer(java.util.Optional.ofNullable(it)) } }.isFailure) continue
            q.poll(12, java.util.concurrent.TimeUnit.SECONDS)?.orElse(null)?.let { return it }
            stop.cancel()
        }
        return null
    }

    private fun get(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 8000; c.readTimeout = 8000
        c.setRequestProperty("User-Agent", "jkLauncher")
        try { return c.inputStream.bufferedReader().readText() } finally { c.disconnect() }
    }

    private fun fetchWeather(lat: Double, lon: Double, tag: String): Weather {
        val j = JSONObject(get("https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
            "&current=temperature_2m,weather_code&daily=weather_code,temperature_2m_max,temperature_2m_min" +
            "&hourly=temperature_2m,weather_code,precipitation_probability" +
            "&temperature_unit=fahrenheit&timezone=auto&forecast_days=7"))
        val cur = j.getJSONObject("current")
        val d = j.getJSONObject("daily")
        val days = (0 until d.getJSONArray("time").length()).map {
            Day(d.getJSONArray("time").getString(it), d.getJSONArray("weather_code").getInt(it),
                d.getJSONArray("temperature_2m_max").getDouble(it).roundToInt(),
                d.getJSONArray("temperature_2m_min").getDouble(it).roundToInt())
        }
        return Weather(cur.getDouble("temperature_2m"), cur.getInt("weather_code"), days, System.currentTimeMillis(), tag, parseHours(j))
    }

    /** City search for a fixed weather location: "Name, Region|lat|lon" entries, or null if it couldn't be asked. */
    suspend fun searchPlaces(q: String): List<String>? = withContext(Dispatchers.IO) {
        runCatching {
            val j = JSONObject(get("https://geocoding-api.open-meteo.com/v1/search?count=6&name=" + URLEncoder.encode(q, "UTF-8")))
            val r = j.optJSONArray("results") ?: return@runCatching emptyList<String>()
            (0 until r.length()).map {
                val o = r.getJSONObject(it)
                val name = listOfNotNull(o.optString("name").takeIf { s -> s.isNotBlank() },
                    o.optString("admin1").takeIf { s -> s.isNotBlank() }, o.optString("country_code").takeIf { s -> s.isNotBlank() }).joinToString(", ")
                "$name|${o.getDouble("latitude")}|${o.getDouble("longitude")}"
            }
        }.getOrNull()
    }

    private fun weatherJson(w: Weather) = JSONObject().put("t", w.tempF).put("c", w.code).put("at", w.at).put("p", w.place)
        .put("d", JSONArray(w.days.map { JSONObject().put("d", it.date).put("c", it.code).put("h", it.hi).put("l", it.lo) }))
        .put("h", JSONArray(w.hours.map { JSONArray(listOf(it.at, it.f, it.code, it.rain)) }))

    private fun parseWeather(o: JSONObject): Weather {
        val a = o.getJSONArray("d")
        return Weather(o.getDouble("t"), o.getInt("c"), (0 until a.length()).map {
            val d = a.getJSONObject(it); Day(d.getString("d"), d.getInt("c"), d.getInt("h"), d.getInt("l"))
        }, o.getLong("at"), o.optString("p", "auto"), o.optJSONArray("h")?.let { h ->
            (0 until h.length()).map { h.getJSONArray(it).run { Hour(getLong(0), getInt(1), getInt(2), getInt(3)) } }
        }.orEmpty())
    }

    // ── Health Connect: steps and calories today ─────────────────────────────

    val healthAvailable: Boolean
        get() = HealthConnectClient.getSdkStatus(ctx) == HealthConnectClient.SDK_AVAILABLE

    var healthGranted by mutableStateOf(false); private set

    fun refreshHealth() {
        if (!healthAvailable) return
        scope.launch {
            runCatching {
                val client = HealthConnectClient.getOrCreate(ctx)
                val granted = client.permissionController.getGrantedPermissions()
                healthGranted = granted.containsAll(healthPerms)
                if (granted.isEmpty()) return@launch
                val z = ZoneId.systemDefault()
                val today = LocalDate.now()
                val start = today.atStartOfDay(z).toInstant()
                val metrics = buildSet {
                    if (HealthPermission.getReadPermission(StepsRecord::class) in granted) add(StepsRecord.COUNT_TOTAL)
                    if (HealthPermission.getReadPermission(TotalCaloriesBurnedRecord::class) in granted) add(TotalCaloriesBurnedRecord.ENERGY_TOTAL)
                }
                val r = client.aggregate(AggregateRequest(metrics, TimeRangeFilter.after(start)))
                // No record yet today is a zero, not the last number we saw.
                steps = if (StepsRecord.COUNT_TOTAL in metrics) r[StepsRecord.COUNT_TOTAL] ?: 0L else null
                calories = if (TotalCaloriesBurnedRecord.ENERGY_TOTAL in metrics)
                    r[TotalCaloriesBurnedRecord.ENERGY_TOTAL]?.inKilocalories?.roundToInt() ?: 0 else null
                sp.edit().putString("healthDay", today.toString())
                    .putLong("steps", steps ?: -1).putInt("calories", calories ?: -1).apply()
            }
        }
    }
}
