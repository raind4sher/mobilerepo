package dev.mish.player.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.mish.player.BackgroundMotion
import dev.mish.player.MishBaseTheme
import dev.mish.player.MishLayoutStyle
import dev.mish.player.MishTheme
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

// MARK: - App settings

class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("mish.settings", Context.MODE_PRIVATE)

    private var _setupComplete by mutableStateOf(prefs.getBoolean("setupComplete", false))
    var setupComplete: Boolean
        get() = _setupComplete
        set(v) { _setupComplete = v; prefs.edit().putBoolean("setupComplete", v).apply() }

    private var _baseTheme by mutableStateOf(
        runCatching { MishBaseTheme.valueOf(prefs.getString("baseTheme", "") ?: "") }.getOrDefault(MishBaseTheme.SMOKED)
    )
    var baseTheme: MishBaseTheme
        get() = _baseTheme
        set(v) { _baseTheme = v; prefs.edit().putString("baseTheme", v.name).apply() }

    private var _albumArtAccent by mutableStateOf(prefs.getBoolean("albumArtAccent", true))
    var albumArtAccent: Boolean
        get() = _albumArtAccent
        set(v) { _albumArtAccent = v; prefs.edit().putBoolean("albumArtAccent", v).apply() }

    private var _layout by mutableStateOf(
        runCatching { MishLayoutStyle.valueOf(prefs.getString("layout", "") ?: "") }.getOrDefault(MishLayoutStyle.CLASSIC)
    )
    var layout: MishLayoutStyle
        get() = _layout
        set(v) { _layout = v; prefs.edit().putString("layout", v.name).apply() }

    private var _albumBlurEnabled by mutableStateOf(prefs.getBoolean("albumBlurEnabled", true))
    var albumBlurEnabled: Boolean
        get() = _albumBlurEnabled
        set(v) { _albumBlurEnabled = v; prefs.edit().putBoolean("albumBlurEnabled", v).apply() }

    private var _albumBlurRadius by mutableStateOf(prefs.getFloat("albumBlurRadius", 55f))
    var albumBlurRadius: Float
        get() = _albumBlurRadius
        set(v) { _albumBlurRadius = v; prefs.edit().putFloat("albumBlurRadius", v).apply() }

    private var _specialArtistModes by mutableStateOf(prefs.getBoolean("specialArtistModes", true))
    var specialArtistModes: Boolean
        get() = _specialArtistModes
        set(v) { _specialArtistModes = v; prefs.edit().putBoolean("specialArtistModes", v).apply() }

    private var _smilePlusWallEnabled by mutableStateOf(prefs.getBoolean("smilePlusWallEnabled", true))
    var smilePlusWallEnabled: Boolean
        get() = _smilePlusWallEnabled
        set(v) { _smilePlusWallEnabled = v; prefs.edit().putBoolean("smilePlusWallEnabled", v).apply() }

    private var _autoMixEnabled by mutableStateOf(prefs.getBoolean("automixEnabled", false))
    var autoMixEnabled: Boolean
        get() = _autoMixEnabled
        set(v) { _autoMixEnabled = v; prefs.edit().putBoolean("automixEnabled", v).apply() }

    private var _autoMixStyle by mutableStateOf(
        dev.mish.player.TransitionStyle.from(prefs.getString("automixStyle", null))
    )
    var autoMixStyle: dev.mish.player.TransitionStyle
        get() = _autoMixStyle
        set(v) { _autoMixStyle = v; prefs.edit().putString("automixStyle", v.name).apply() }
}

// MARK: - Custom themes

class ThemeStore(context: Context) {
    private val prefs = context.getSharedPreferences("mish.themes", Context.MODE_PRIVATE)
    private val dir: File = File(context.filesDir, "themes").apply { mkdirs() }
    private val imageCache = HashMap<String, Bitmap>()

    var themes by mutableStateOf<List<MishTheme>>(emptyList())
        private set
    var activeThemeId by mutableStateOf<String?>(null)
        private set

    init {
        load()
    }

    val activeTheme: MishTheme
        get() = themes.firstOrNull { it.id == activeThemeId } ?: themes.firstOrNull() ?: MishTheme.starter()

    fun createTheme(): String {
        val theme = MishTheme(name = "My Theme ${themes.size + 1}")
        themes = themes + theme
        activeThemeId = theme.id
        persist()
        return theme.id
    }

    fun update(theme: MishTheme) {
        themes = themes.map { if (it.id == theme.id) theme else it }
        persist()
    }

    fun select(id: String) {
        if (themes.none { it.id == id }) return
        activeThemeId = id
        persist()
    }

    fun delete(id: String) {
        if (themes.size <= 1) return
        val victim = themes.firstOrNull { it.id == id }
        victim?.backgroundImageFilename?.let { name ->
            imageCache.remove(name)
            File(dir, name).delete()
        }
        themes = themes.filterNot { it.id == id }
        if (activeThemeId == id) activeThemeId = themes.firstOrNull()?.id
        persist()
    }

    fun backgroundImage(theme: MishTheme): Bitmap? {
        val name = theme.backgroundImageFilename ?: return null
        imageCache[name]?.let { return it }
        val file = File(dir, name)
        if (!file.exists()) return null
        val bmp = BitmapFactory.decodeFile(file.path) ?: return null
        imageCache[name] = bmp
        return bmp
    }

    fun setBackgroundImage(id: String, bytes: ByteArray) {
        val source = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return
        val scaled = scaleToFit(source, 2400)
        val filename = "$id-${UUID.randomUUID().toString().take(8)}.jpg"
        try {
            File(dir, filename).outputStream().use { out ->
                scaled.compress(Bitmap.CompressFormat.JPEG, 88, out)
            }
        } catch (_: Exception) { return }
        val old = themes.firstOrNull { it.id == id }?.backgroundImageFilename
        if (old != null) {
            imageCache.remove(old)
            File(dir, old).delete()
        }
        imageCache[filename] = scaled
        themes = themes.map { if (it.id == id) it.copy(backgroundImageFilename = filename) else it }
        persist()
    }

    fun clearBackgroundImage(id: String) {
        val old = themes.firstOrNull { it.id == id }?.backgroundImageFilename ?: return
        imageCache.remove(old)
        File(dir, old).delete()
        themes = themes.map { if (it.id == id) it.copy(backgroundImageFilename = null) else it }
        persist()
    }

    private fun scaleToFit(source: Bitmap, maxDim: Int): Bitmap {
        val longest = maxOf(source.width, source.height)
        if (longest <= maxDim) return source
        val ratio = maxDim.toFloat() / longest
        return Bitmap.createScaledBitmap(
            source,
            (source.width * ratio).toInt().coerceAtLeast(1),
            (source.height * ratio).toInt().coerceAtLeast(1),
            true
        )
    }

    private fun load() {
        val decoded = mutableListOf<MishTheme>()
        val raw = prefs.getString("themes", null)
        if (raw != null) {
            runCatching {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    decoded += MishTheme(
                        id = o.getString("id"),
                        name = o.optString("name", "Theme"),
                        accentHex = o.optLong("accentHex", 0xFFA6E3A1L),
                        mainHex = o.optLong("mainHex", 0xFFFFFFFFL),
                        backgroundHex = o.optLong("backgroundHex", 0xFF101014L),
                        overlayOpacity = o.optDouble("overlayOpacity", 0.48).toFloat(),
                        blurEnabled = o.optBoolean("blurEnabled", true),
                        blurRadius = o.optDouble("blurRadius", 55.0).toFloat(),
                        overridesAlbumArtBlur = o.optBoolean("overridesAlbumArtBlur", false),
                        backgroundImageFilename = if (o.isNull("backgroundImageFilename")) null else o.optString("backgroundImageFilename"),
                        motion = runCatching { BackgroundMotion.valueOf(o.optString("motion", "NONE")) }.getOrDefault(BackgroundMotion.NONE),
                    )
                }
            }
        }
        themes = decoded.ifEmpty { listOf(MishTheme.starter()) }
        val active = prefs.getString("activeThemeId", null)
        activeThemeId = themes.firstOrNull { it.id == active }?.id ?: themes.first().id
        persist()
    }

    private fun persist() {
        val arr = JSONArray()
        for (t in themes) {
            arr.put(JSONObject().apply {
                put("id", t.id)
                put("name", t.name)
                put("accentHex", t.accentHex)
                put("mainHex", t.mainHex)
                put("backgroundHex", t.backgroundHex)
                put("overlayOpacity", t.overlayOpacity.toDouble())
                put("blurEnabled", t.blurEnabled)
                put("blurRadius", t.blurRadius.toDouble())
                put("overridesAlbumArtBlur", t.overridesAlbumArtBlur)
                put("backgroundImageFilename", t.backgroundImageFilename ?: JSONObject.NULL)
                put("motion", t.motion.name)
            })
        }
        prefs.edit().putString("themes", arr.toString()).putString("activeThemeId", activeThemeId).apply()
    }
}

// MARK: - mishID profile (device only)

class ProfileStore(context: Context) {
    private val prefs = context.getSharedPreferences("mish.profile", Context.MODE_PRIVATE)
    private val avatarFile = File(context.filesDir, "mishID-avatar.jpg")

    private var _firstName by mutableStateOf(prefs.getString("firstName", "") ?: "")
    var firstName: String
        get() = _firstName
        set(v) { _firstName = v; prefs.edit().putString("firstName", v).apply() }

    private var _username by mutableStateOf(prefs.getString("username", "") ?: "")
    var username: String
        get() = _username
        set(v) { _username = v; prefs.edit().putString("username", v).apply() }

    private var _avatar by mutableStateOf(loadAvatar())
    var avatar: Bitmap?
        get() = _avatar
        set(v) { _avatar = v; persistAvatar(v) }

    val isSignedUp: Boolean
        get() = firstName.isNotBlank() && username.isNotBlank()

    private fun loadAvatar(): Bitmap? = if (avatarFile.exists()) BitmapFactory.decodeFile(avatarFile.path) else null

    private fun persistAvatar(bitmap: Bitmap?) {
        if (bitmap == null) { avatarFile.delete(); return }
        runCatching {
            avatarFile.outputStream().use { out -> bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out) }
        }
    }

    fun signOut() {
        firstName = ""
        username = ""
        avatar = null
    }

    companion object {
        fun cleanUsername(text: String): String =
            text.lowercase().filter { it.isLetterOrDigit() && it.code < 128 || it == '.' || it == '_' }

        fun downscaled(source: Bitmap, maxSide: Int = 600): Bitmap {
            val longest = maxOf(source.width, source.height)
            if (longest <= maxSide) return source
            val scale = maxSide.toFloat() / longest
            return Bitmap.createScaledBitmap(
                source,
                (source.width * scale).toInt().coerceAtLeast(1),
                (source.height * scale).toInt().coerceAtLeast(1),
                true
            )
        }
    }
}

// MARK: - Greeting

object MishGreeting {
    private val hiVariants = listOf("Hi", "Hio", "Hiu", "Hiou")

    fun text(name: String, hour: Int = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)): String {
        val clean = name.trim()
        if ((0 until 4).random() == 0) return "${hiVariants.random()}, $clean."
        return when (hour) {
            in 0..4, 23 -> "Up late, $clean?"
            in 5..11 -> "Morning, $clean."
            in 12..16 -> "Good afternoon, $clean."
            else -> "Evening, $clean."
        }
    }
}
