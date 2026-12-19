package app.monolauncher

import android.app.Application
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.SystemClock
import android.provider.MediaStore
import android.text.format.DateFormat
import android.util.Base64
import android.view.View
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.Normalizer
import java.time.LocalDateTime

data class RawApp(val key: String, val packageName: String, val label: String)

data class AppInfo(
    val key: String,          // ComponentName.flattenToString()
    val packageName: String,
    val label: String,        // a megjelenített név (átnevezéssel együtt)
    val original: String,     // a rendszer szerinti név
    val sortKey: String,      // ékezet nélküli, kisbetűs név
    val letter: Char,         // A–Z, vagy '#'
)

data class FavGroup(val name: String, val keys: List<String>)
data class UsageStat(val count: Int, val last: Long)
data class PendingOpen(val key: String, val label: String, val from: Rect?)
data class ScrollRequest(val letter: Char, val id: Int)

enum class Screen { HOME, ALL }

private val diacritics = Regex("\\p{InCombiningDiacriticalMarks}+")

fun normalize(s: String): String =
    Normalizer.normalize(s, Normalizer.Form.NFD).replace(diacritics, "").lowercase()

class LauncherViewModel(private val app: Application) : AndroidViewModel(app) {

    private val prefs = app.getSharedPreferences("launcher", Context.MODE_PRIVATE)
    private val wallpaperFile = File(app.filesDir, "wallpaper.jpg")
    private fun rotatingFile(i: Int) = File(app.filesDir, "wp_$i.jpg")

    // ---------- UI állapot ----------
    var raw by mutableStateOf<List<RawApp>>(emptyList())
        private set
    var apps by mutableStateOf<List<AppInfo>>(emptyList())
        private set
    var screen by mutableStateOf(Screen.HOME)
    var searchOpen by mutableStateOf(false)
    var settingsOpen by mutableStateOf(false)
    var menuApp by mutableStateOf<AppInfo?>(null)
    var renameApp by mutableStateOf<AppInfo?>(null)
    var pending by mutableStateOf<PendingOpen?>(null)
    var groupsOpen by mutableStateOf(false)
    var railTouch by mutableStateOf<Char?>(null)
    var activeLetter by mutableStateOf<Char?>(null)
    var scrollRequest by mutableStateOf<ScrollRequest?>(null)
    private var requestCounter = 0

    /** Igaz, amíg egy alkalmazás nyílik: a launcher ilyenkor finoman hátrébb húzódik. */
    var launching by mutableStateOf(false)

    // ---------- Mono Performance ----------
    var perfUnlocked by mutableStateOf(false)
        private set
    var showFps by mutableStateOf(false)
        private set
    var showMem by mutableStateOf(false)
        private set
    var showTemp by mutableStateOf(false)
        private set
    var perfOpen by mutableStateOf(false)
    var lastTestResult by mutableStateOf<String?>(null)
    var startupMs by mutableLongStateOf(-1L)
    var appListMs by mutableLongStateOf(0L)

    // ---------- Beállítások ----------
    var clockStyle by mutableIntStateOf(0)      // 0 nagy, 1 egysoros, 2 két soros, 3 körvonal, 4 analóg
        private set
    var clockWeight by mutableIntStateOf(200)
        private set
    var clockSize by mutableFloatStateOf(84f)
        private set
    var use24h by mutableStateOf(true)
        private set
    var showDate by mutableStateOf(true)
        private set
    var showBattery by mutableStateOf(true)
        private set
    var monoIcons by mutableStateOf(true)
        private set
    var tintIcons by mutableStateOf(false)
        private set
    var accentIndex by mutableIntStateOf(0)
        private set
    var fontIndex by mutableIntStateOf(0)
        private set
    var sortMode by mutableIntStateOf(0)        // 0 ábécé, 1 legutóbbi, 2 gyakori
        private set
    var focusMode by mutableStateOf(false)
        private set
    var showDots by mutableStateOf(false)
        private set
    var doubleTapLock by mutableStateOf(false)
        private set
    var swipeLeftApp by mutableStateOf<String?>(null)
        private set
    var swipeRightApp by mutableStateOf<String?>(null)
        private set

    var wallpaper by mutableStateOf<ImageBitmap?>(null)
        private set
    var wallpaperDim by mutableFloatStateOf(0.45f)
        private set
    /** 0 = beépített alapháttér, 1 = saját kép, 2 = nincs (fekete), 3 = váltakozó naponta, 4 = váltakozó napszak szerint. */
    var wallpaperMode by mutableIntStateOf(0)
        private set
    var wallpaperCount = 0
        private set
    private var loadedRotation = -1

    var groups by mutableStateOf(listOf(FavGroup("Kedvencek", emptyList())))
        private set
    var currentGroup by mutableIntStateOf(0)
        private set
    var hidden by mutableStateOf<Set<String>>(emptySet())
        private set
    var focusApps by mutableStateOf<Set<String>>(emptySet())
        private set
    var delayedApps by mutableStateOf<Set<String>>(emptySet())
        private set
    var aliases by mutableStateOf<Map<String, String>>(emptyMap())
        private set
    var usage by mutableStateOf<Map<String, UsageStat>>(emptyMap())
        private set

    val accentColor: Color get() = ACCENTS[accentIndex.coerceIn(0, ACCENTS.lastIndex)]

    // ---------- Származtatott listák ----------
    val visibleApps: List<AppInfo> by derivedStateOf {
        apps.filter { it.key !in hidden && !(focusMode && it.key in focusApps) }
    }
    val listApps: List<AppInfo> by derivedStateOf {
        when (sortMode) {
            1 -> visibleApps.sortedByDescending { usage[it.key]?.last ?: 0L }
            2 -> visibleApps.sortedWith(
                compareByDescending<AppInfo> { usage[it.key]?.count ?: 0 }.thenBy { it.sortKey }
            )
            else -> visibleApps
        }
    }
    val favorites: List<String> get() = groups.getOrNull(currentGroup)?.keys ?: emptyList()
    val favoriteApps: List<AppInfo> by derivedStateOf {
        val map = visibleApps.associateBy { it.key }
        (groups.getOrNull(currentGroup)?.keys ?: emptyList()).mapNotNull { map[it] }
    }
    val letters: List<Char> by derivedStateOf {
        if (sortMode != 0) emptyList() else visibleApps.map { it.letter }.distinct()
    }

    // ---------- Betöltés ----------
    private fun loadAll() {
        perfUnlocked = prefs.getBoolean("perfUnlocked", false)
        showFps = prefs.getBoolean("showFps", false)
        showMem = prefs.getBoolean("showMem", false)
        showTemp = prefs.getBoolean("showTemp", false)

        clockStyle = prefs.getInt("clockStyle", 0)
        clockWeight = prefs.getInt("clockWeight", 200)
        clockSize = prefs.getFloat("clockSize", 84f)
        use24h = prefs.getBoolean("use24h", DateFormat.is24HourFormat(app))
        showDate = prefs.getBoolean("showDate", true)
        showBattery = prefs.getBoolean("showBattery", true)
        monoIcons = prefs.getBoolean("monoIcons", true)
        tintIcons = prefs.getBoolean("tintIcons", false)
        accentIndex = prefs.getInt("accentIndex", 0)
        fontIndex = prefs.getInt("fontIndex", 0)
        sortMode = prefs.getInt("sortMode", 0)
        focusMode = prefs.getBoolean("focusMode", false)
        showDots = prefs.getBoolean("showDots", false)
        doubleTapLock = prefs.getBoolean("doubleTapLock", false)
        swipeLeftApp = prefs.getString("swipeLeft", null)
        swipeRightApp = prefs.getString("swipeRight", null)

        wallpaperDim = prefs.getFloat("wallpaperDim", 0.45f)
        wallpaperMode = prefs.getInt("wallpaperMode", 0)
        wallpaperCount = prefs.getInt("wallpaperCount", 0)

        hidden = readList("hidden").toSet()
        focusApps = readList("focusApps").toSet()
        delayedApps = readList("delayedApps").toSet()
        aliases = readAliases()
        usage = readUsage()
        groups = readGroups()
        currentGroup = prefs.getInt("currentGroup", 0).coerceIn(0, groups.lastIndex)
    }

    private fun readList(name: String): List<String> =
        prefs.getString(name, "")?.split("\n")?.filter { it.isNotBlank() } ?: emptyList()

    private fun readAliases(): Map<String, String> =
        (prefs.getString("aliases", "") ?: "").lineSequence().mapNotNull { line ->
            val i = line.indexOf('\t')
            if (i > 0) line.substring(0, i) to line.substring(i + 1) else null
        }.toMap()

    private fun readUsage(): Map<String, UsageStat> =
        (prefs.getString("usage", "") ?: "").lineSequence().mapNotNull { line ->
            val p = line.split("\t")
            val c = p.getOrNull(1)?.toIntOrNull()
            val t = p.getOrNull(2)?.toLongOrNull()
            if (p.size == 3 && c != null && t != null) p[0] to UsageStat(c, t) else null
        }.toMap()

    private fun readGroups(): List<FavGroup> {
        val s = prefs.getString("groups", null)
        val parsed = if (s != null) {
            s.split("\n").filter { it.isNotBlank() }.map { line ->
                val p = line.split("\t")
                FavGroup(p[0], p.drop(1).filter { it.isNotBlank() })
            }
        } else {
            listOf(FavGroup("Kedvencek", readList("favorites")))   // régi verzióból átvétel
        }
        return parsed.ifEmpty { listOf(FavGroup("Kedvencek", emptyList())) }
    }

    private fun saveGroups() {
        val text = groups.joinToString("\n") { g ->
            g.name.replace("\t", " ").replace("\n", " ") + "\t" + g.keys.joinToString("\t")
        }
        prefs.edit {
            putString("groups", text)
            putInt("currentGroup", currentGroup)
        }
    }

    // ---------- Alkalmazások betöltése ----------
    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            reload()
        }
    }

    fun reload() {
        viewModelScope.launch {
            val t0 = SystemClock.elapsedRealtime()
            val list = withContext(Dispatchers.Default) {
                val pm = app.packageManager
                val query = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                pm.queryIntentActivities(query, PackageManager.ResolveInfoFlags.of(0))
                    .filter { it.activityInfo.packageName != app.packageName }
                    .map { ri ->
                        val cn = ComponentName(ri.activityInfo.packageName, ri.activityInfo.name)
                        RawApp(cn.flattenToString(), cn.packageName, ri.loadLabel(pm).toString())
                    }
                    .distinctBy { it.key }
            }
            IconLoader.clear()
            raw = list
            rebuildApps()
            appListMs = SystemClock.elapsedRealtime() - t0
            applyDefaultFavorites()
            preloadIcons()
        }
    }

    private fun rebuildApps() {
        apps = raw.map { r ->
            val label = aliases[r.key]?.takeIf { it.isNotBlank() } ?: r.label
            val sort = normalize(label)
            val first = sort.firstOrNull()
            val letter = if (first != null && first.isLetter()) first.uppercaseChar() else '#'
            AppInfo(r.key, r.packageName, label, r.label, sort, letter)
        }.sortedWith(compareBy<AppInfo>({ it.letter == '#' }, { it.sortKey }))
    }

    /** Az összes ikon előre betöltése a háttérben, hogy görgetéskor ne villogjanak. */
    private fun preloadIcons() {
        val mono = monoIcons
        val keys = apps.map { it.key }
        viewModelScope.launch(Dispatchers.Default) {
            keys.forEach { IconLoader.load(app, it, mono) }
        }
    }

    /**
     * Első indításkor (üres kedvencek mellett) az alapértelmezett kedvencek beállítása név alapján.
     * Ami nincs telepítve, azt kihagyja. Később a kedvenceid megmaradnak, nem íródnak felül.
     */
    private fun applyDefaultFavorites() {
        if (apps.isEmpty() || prefs.getBoolean("favoritesInit", false)) return
        if (groups.all { it.keys.isEmpty() }) {
            val wanted = listOf(
                setOf("brave"),
                setOf("telefon", "phone"),
                setOf("messages", "uzenetek"),
                setOf("terkep", "maps"),
                setOf("tiktok lite"),
                setOf("messenger"),
                setOf("lite"),
                setOf("slovnaft move"),
                setOf("instagram"),
                setOf("vub banking"),
            )
            val picked = wanted.mapNotNull { names -> raw.firstOrNull { normalize(it.label) in names }?.key }.distinct()
            groups = listOf(FavGroup(groups.first().name, picked))
            saveGroups()
        }
        prefs.edit { putBoolean("favoritesInit", true) }
    }

    init {
        loadAll()
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        }
        ContextCompat.registerReceiver(app, packageReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        reload()
        loadWallpaper()
    }

    override fun onCleared() {
        runCatching { app.unregisterReceiver(packageReceiver) }
        super.onCleared()
    }

    // ---------- Háttérkép ----------
    private fun rotationIndex(mode: Int, count: Int): Int {
        if (count <= 0) return 0
        val now = LocalDateTime.now()
        return if (mode == 3) {
            now.dayOfYear % count
        } else {
            val slot = when (now.hour) {
                in 6..11 -> 0
                in 12..17 -> 1
                in 18..22 -> 2
                else -> 3
            }
            slot % count
        }
    }

    private fun loadWallpaper() {
        viewModelScope.launch {
            val mode = wallpaperMode
            val count = wallpaperCount
            val idx = if (mode == 3 || mode == 4) rotationIndex(mode, count) else -1
            loadedRotation = idx
            wallpaper = withContext(Dispatchers.IO) {
                when (mode) {
                    0 -> BitmapFactory.decodeResource(app.resources, R.drawable.default_wallpaper)?.asImageBitmap()
                    1 -> if (wallpaperFile.exists()) {
                        BitmapFactory.decodeFile(wallpaperFile.absolutePath)?.asImageBitmap()
                    } else null
                    3, 4 -> {
                        val f = rotatingFile(idx)
                        if (count > 0 && f.exists()) BitmapFactory.decodeFile(f.absolutePath)?.asImageBitmap() else null
                    }
                    else -> null
                }
            }
        }
    }

    /** Váltakozó háttérnél a nap/napszak változásakor új képet tölt be. */
    fun refreshWallpaper() {
        if ((wallpaperMode == 3 || wallpaperMode == 4) && rotationIndex(wallpaperMode, wallpaperCount) != loadedRotation) {
            loadWallpaper()
        }
    }

    /** Kép lekicsinyítve a saját tárhelyre másolása – nincs szükség engedélyre. */
    private fun importImage(uri: Uri, out: File): Boolean = try {
        val source = ImageDecoder.createSource(app.contentResolver, uri)
        val bmp = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val w = info.size.width
            val h = info.size.height
            val s = minOf(1f, 1800f / maxOf(w, h))
            decoder.setTargetSize((w * s).toInt().coerceAtLeast(1), (h * s).toInt().coerceAtLeast(1))
        }
        out.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        true
    } catch (e: Exception) {
        false
    }

    fun setWallpaper(uri: Uri) {
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) { importImage(uri, wallpaperFile) }
            if (ok) {
                wallpaperMode = 1
                prefs.edit { putInt("wallpaperMode", 1) }
                loadWallpaper()
            }
        }
    }

    /** Több kép: napi (vagy napszak szerinti) váltakozó háttér. */
    fun setWallpapers(uris: List<Uri>) {
        if (uris.size == 1) {
            setWallpaper(uris.first())
            return
        }
        viewModelScope.launch {
            val n = withContext(Dispatchers.IO) {
                app.filesDir.listFiles()?.filter { it.name.startsWith("wp_") }?.forEach { it.delete() }
                var c = 0
                uris.take(10).forEach { if (importImage(it, rotatingFile(c))) c++ }
                c
            }
            if (n > 0) {
                wallpaperCount = n
                wallpaperMode = if (wallpaperMode == 4) 4 else 3
                prefs.edit {
                    putInt("wallpaperCount", n)
                    putInt("wallpaperMode", wallpaperMode)
                }
                loadWallpaper()
            }
        }
    }

    fun setRotation(byTimeOfDay: Boolean) {
        wallpaperMode = if (byTimeOfDay) 4 else 3
        prefs.edit { putInt("wallpaperMode", wallpaperMode) }
        loadWallpaper()
    }

    /** Tiszta fekete háttér. */
    fun clearWallpaper() {
        wallpaper = null
        wallpaperMode = 2
        prefs.edit { putInt("wallpaperMode", 2) }
    }

    /** Vissza a beépített alaphátterre. */
    fun resetWallpaper() {
        wallpaperMode = 0
        prefs.edit { putInt("wallpaperMode", 0) }
        loadWallpaper()
    }

    fun updateWallpaperDim(v: Float) { wallpaperDim = v }
    fun commitWallpaperDim() { prefs.edit { putFloat("wallpaperDim", wallpaperDim) } }

    // ---------- Navigáció ----------
    fun goHome() {
        screen = Screen.HOME
        searchOpen = false
        settingsOpen = false
        perfOpen = false
        menuApp = null
        renameApp = null
        pending = null
        railTouch = null
    }

    fun requestLetter(letter: Char) {
        scrollRequest = ScrollRequest(letter, requestCounter++)
    }

    // ---------- Indítás ----------
    private fun labelOf(key: String): String = apps.firstOrNull { it.key == key }?.label ?: ""

    /** Késleltetett appnál először a várakozó képernyő jelenik meg. */
    fun open(ctx: Context, view: View, key: String, from: Rect?) {
        if (key in delayedApps && pending == null) {
            pending = PendingOpen(key, labelOf(key), from)
            return
        }
        openNow(ctx, view, key, from)
    }

    fun openNow(ctx: Context, view: View, key: String, from: Rect?) {
        recordLaunch(key)
        if (ctx.launchApp(key, view, from)) launching = true
    }

    fun swipe(ctx: Context, left: Boolean) {
        val key = if (left) swipeLeftApp else swipeRightApp
        if (key != null) {
            recordLaunch(key)
            ctx.launchApp(key)
        } else {
            val action = if (left) MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA else Intent.ACTION_DIAL
            ctx.safeStart(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    private fun recordLaunch(key: String) {
        val cur = usage[key]
        usage = usage + (key to UsageStat((cur?.count ?: 0) + 1, System.currentTimeMillis()))
        val text = usage.entries.joinToString("\n") { "${it.key}\t${it.value.count}\t${it.value.last}" }
        prefs.edit { putString("usage", text) }
    }

    // ---------- Kedvencek és csoportok ----------
    fun isInGroup(key: String, index: Int): Boolean = groups.getOrNull(index)?.keys?.contains(key) == true

    fun toggleFavorite(key: String, index: Int = currentGroup) {
        groups = groups.mapIndexed { i, g ->
            if (i != index) g
            else if (key in g.keys) g.copy(keys = g.keys - key) else g.copy(keys = g.keys + key)
        }
        saveGroups()
    }

    fun moveFavoriteUp(key: String) {
        groups = groups.mapIndexed { gi, g ->
            val i = g.keys.indexOf(key)
            if (gi != currentGroup || i <= 0) g
            else {
                val m = g.keys.toMutableList()
                m[i] = m[i - 1]
                m[i - 1] = key
                g.copy(keys = m)
            }
        }
        saveGroups()
    }

    fun selectGroup(i: Int) {
        currentGroup = i.coerceIn(0, groups.lastIndex)
        saveGroups()
    }

    fun addGroup(name: String) {
        if (groups.size >= 4 || name.isBlank()) return
        groups = groups + FavGroup(name.trim(), emptyList())
        currentGroup = groups.lastIndex
        saveGroups()
    }

    fun renameGroup(i: Int, name: String) {
        if (name.isBlank()) return
        groups = groups.mapIndexed { gi, g -> if (gi == i) g.copy(name = name.trim()) else g }
        saveGroups()
    }

    fun deleteGroup(i: Int) {
        if (groups.size <= 1) return
        groups = groups.filterIndexed { gi, _ -> gi != i }
        currentGroup = currentGroup.coerceIn(0, groups.lastIndex)
        saveGroups()
    }

    // ---------- Rejtett / fókusz / késleltetett / átnevezés ----------
    fun hide(key: String) {
        hidden = hidden + key
        groups = groups.map { it.copy(keys = it.keys - key) }
        prefs.edit { putString("hidden", hidden.joinToString("\n")) }
        saveGroups()
    }

    fun unhide(key: String) {
        hidden = hidden - key
        prefs.edit { putString("hidden", hidden.joinToString("\n")) }
    }

    fun toggleFocusApp(key: String) {
        focusApps = if (key in focusApps) focusApps - key else focusApps + key
        prefs.edit { putString("focusApps", focusApps.joinToString("\n")) }
    }

    fun toggleDelayed(key: String) {
        delayedApps = if (key in delayedApps) delayedApps - key else delayedApps + key
        prefs.edit { putString("delayedApps", delayedApps.joinToString("\n")) }
    }

    /** Üres névvel visszaáll az eredeti név. */
    fun setAlias(key: String, name: String) {
        val clean = name.trim().replace("\t", " ").replace("\n", " ")
        aliases = if (clean.isEmpty()) aliases - key else aliases + (key to clean)
        prefs.edit { putString("aliases", aliases.entries.joinToString("\n") { "${it.key}\t${it.value}" }) }
        rebuildApps()
    }

    // ---------- Mono Performance ----------
    fun unlockPerf() { perfUnlocked = true; prefs.edit { putBoolean("perfUnlocked", true) } }
    fun lockPerf() {
        perfUnlocked = false; showFps = false; showMem = false; showTemp = false
        prefs.edit {
            putBoolean("perfUnlocked", false)
            putBoolean("showFps", false); putBoolean("showMem", false); putBoolean("showTemp", false)
        }
    }
    fun updateShowFps(v: Boolean) { showFps = v; prefs.edit { putBoolean("showFps", v) } }
    fun updateShowMem(v: Boolean) { showMem = v; prefs.edit { putBoolean("showMem", v) } }
    fun updateShowTemp(v: Boolean) { showTemp = v; prefs.edit { putBoolean("showTemp", v) } }

    // ---------- Beállítás-módosítók ----------
    fun updateClockStyle(v: Int) { clockStyle = v; prefs.edit { putInt("clockStyle", v) } }
    fun updateClockWeight(v: Int) { clockWeight = v; prefs.edit { putInt("clockWeight", v) } }
    fun updateClockSize(v: Float) { clockSize = v }
    fun commitClockSize() { prefs.edit { putFloat("clockSize", clockSize) } }
    fun updateUse24h(v: Boolean) { use24h = v; prefs.edit { putBoolean("use24h", v) } }
    fun updateShowDate(v: Boolean) { showDate = v; prefs.edit { putBoolean("showDate", v) } }
    fun updateShowBattery(v: Boolean) { showBattery = v; prefs.edit { putBoolean("showBattery", v) } }
    fun updateMonoIcons(v: Boolean) {
        monoIcons = v
        prefs.edit { putBoolean("monoIcons", v) }
        preloadIcons()
    }
    fun updateTintIcons(v: Boolean) { tintIcons = v; prefs.edit { putBoolean("tintIcons", v) } }
    fun updateAccent(v: Int) { accentIndex = v; prefs.edit { putInt("accentIndex", v) } }
    fun updateFont(v: Int) { fontIndex = v; prefs.edit { putInt("fontIndex", v) } }
    fun updateSortMode(v: Int) { sortMode = v; prefs.edit { putInt("sortMode", v) } }
    fun updateFocusMode(v: Boolean) { focusMode = v; prefs.edit { putBoolean("focusMode", v) } }
    fun updateShowDots(v: Boolean) { showDots = v; prefs.edit { putBoolean("showDots", v) } }
    fun updateDoubleTapLock(v: Boolean) { doubleTapLock = v; prefs.edit { putBoolean("doubleTapLock", v) } }
    fun updateSwipeLeft(key: String?) { swipeLeftApp = key; prefs.edit { putString("swipeLeft", key) } }
    fun updateSwipeRight(key: String?) { swipeRightApp = key; prefs.edit { putString("swipeRight", key) } }

    // ---------- Mentés és visszaállítás ----------
    private fun isBackupFile(name: String) =
        !name.contains('/') && (name == "wallpaper.jpg" || (name.startsWith("wp_") && name.endsWith(".jpg")))

    private fun buildBackup(): String {
        val arr = JSONArray()
        for ((k, v) in prefs.all) {
            val o = JSONObject().put("n", k)
            when (v) {
                is Boolean -> o.put("t", "b").put("v", v)
                is Int -> o.put("t", "i").put("v", v)
                is Long -> o.put("t", "l").put("v", v)
                is Float -> o.put("t", "f").put("v", v.toDouble())
                is String -> o.put("t", "s").put("v", v)
                else -> continue
            }
            arr.put(o)
        }
        val files = JSONObject()
        app.filesDir.listFiles()?.filter { isBackupFile(it.name) }?.forEach {
            files.put(it.name, Base64.encodeToString(it.readBytes(), Base64.NO_WRAP))
        }
        return JSONObject().put("version", 1).put("prefs", arr).put("files", files).toString()
    }

    private fun restoreBackup(json: String): Boolean = try {
        val root = JSONObject(json)
        val arr = root.getJSONArray("prefs")
        val files = root.optJSONObject("files")
        app.filesDir.listFiles()?.filter { isBackupFile(it.name) }?.forEach { it.delete() }
        files?.keys()?.forEach { name ->
            if (isBackupFile(name)) {
                File(app.filesDir, name).writeBytes(Base64.decode(files.getString(name), Base64.DEFAULT))
            }
        }
        prefs.edit {
            clear()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val n = o.getString("n")
                when (o.getString("t")) {
                    "b" -> putBoolean(n, o.getBoolean("v"))
                    "i" -> putInt(n, o.getInt("v"))
                    "l" -> putLong(n, o.getLong("v"))
                    "f" -> putFloat(n, o.getDouble("v").toFloat())
                    "s" -> putString(n, o.getString("v"))
                }
            }
        }
        true
    } catch (e: Exception) {
        false
    }

    fun exportTo(uri: Uri, done: (Boolean) -> Unit) {
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                try {
                    app.contentResolver.openOutputStream(uri, "wt")?.use {
                        it.write(buildBackup().toByteArray(Charsets.UTF_8))
                    } != null
                } catch (e: Exception) {
                    false
                }
            }
            done(ok)
        }
    }

    fun importFrom(uri: Uri, done: (Boolean) -> Unit) {
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                try {
                    val text = app.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
                    text != null && restoreBackup(text)
                } catch (e: Exception) {
                    false
                }
            }
            if (ok) {
                loadAll()
                rebuildApps()
                loadWallpaper()
            }
            done(ok)
        }
    }
}
