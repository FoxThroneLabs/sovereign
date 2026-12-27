package com.sovereign.app

import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Arrangement

import androidx.compose.ui.res.stringResource
import android.graphics.BitmapFactory
import android.net.Uri
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

fun hexToColor(hex: String): Color = try {
    Color(android.graphics.Color.parseColor(if (hex.startsWith("#")) hex else "#$hex"))
} catch (e: Exception) {
    Color.Gray
}

data class UiPack(
    val name: String,
    val author: String,
    val background: String,
    val card: String,
    val accent: String,
    val secondary: String,
    val text: String,
    val muted: String,
    val radiusDp: Int,
    val navPill: Boolean,
    val serif: Boolean,
    val textScale: Float = 1.0f,
    val hiddenCards: Set<String> = emptySet()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("name", name)
        put("author", author)
        put("background", background)
        put("card", card)
        put("accent", accent)
        put("secondary", secondary)
        put("text", text)
        put("muted", muted)
        put("radius", radiusDp)
        put("navPill", navPill)
        put("serif", serif)
        put("textScale", textScale.toDouble())
        put("hiddenCards", JSONArray(hiddenCards.toList()))
    }

    fun toTokens(): SovereignThemeTokens {
        val accentColor = hexToColor(accent)
        return SovereignThemeTokens(
            id = "custom",
            backgroundFill = hexToColor(background),
            isGradientBackground = false,
            backgroundGradientColors = emptyList(),
            cardFill = hexToColor(card),
            cardBorder = hexToColor(text).copy(alpha = 0.22f),
            cardRadius = radiusDp.dp,
            accent = accentColor,
            secondaryAccent = hexToColor(secondary),
            primaryButtonGradient = null,
            buttonText = if (accentColor.luminance() > 0.55f) Color.Black else Color.White,
            headingText = accentColor,
            bodyText = hexToColor(text),
            mutedText = hexToColor(muted),
            navPill = navPill,
            overridesCustomBackground = true,
            isCutCorner = radiusDp == 0,
            isNightwirePanel = false
        )
    }

    companion object {
        fun fromJson(o: JSONObject): UiPack = UiPack(
            name = o.optString("name", "Unnamed Pack"),
            author = o.optString("author", ""),
            background = o.optString("background", "#14141C"),
            card = o.optString("card", "#1E1E28"),
            accent = o.optString("accent", "#F97316"),
            secondary = o.optString("secondary", "#38BDF8"),
            text = o.optString("text", "#FFFFFF"),
            muted = o.optString("muted", "#9A97A3"),
            radiusDp = o.optInt("radius", 16),
            navPill = o.optBoolean("navPill", false),
            serif = o.optBoolean("serif", false),
            textScale = o.optDouble("textScale", 1.0).toFloat(),
            hiddenCards = o.optJSONArray("hiddenCards")?.let { arr ->
                (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }.toSet()
            } ?: emptySet()
        )
    }
}

/** Home cards a layout pack can hide (main Home layout, SovereignHomeContent). */
val HOME_CARD_OPTIONS: List<Pair<String, String>> get() = listOf(
    "whats_new" to tr(R.string.wn_card),
    "system_status" to tr(R.string.lbl_system_status),
    "alpha_core" to tr(R.string.lbl_alpha_core),
    "spirit_link" to tr(R.string.lbl_spirit_link),
    "battery" to tr(R.string.battery),
    "community" to tr(R.string.lbl_community)
)

object CustomUiStore {
    private const val ACTIVE_KEY = "custom_ui_pack_json"
    private const val PACKS_KEY = "ui_packs_json"

    val defaultPack = UiPack("Starter", "Sovereign", "#14141C", "#1E1E28", "#F97316", "#38BDF8", "#FFFFFF", "#9A97A3", 16, false, false)

    val builtIns = listOf(
        UiPack("Midnight Grape", "Sovereign", "#150A24", "#221236", "#B388FF", "#FF8A80", "#F3EFFF", "#A79BC2", 20, true, false),
        UiPack("Forest Fox", "Sovereign", "#0C1710", "#16241A", "#E8A33D", "#7BC47F", "#EFF7EC", "#93AC97", 12, false, false),
        UiPack("Paper Light", "Sovereign", "#F2EDE3", "#FFFFFF", "#B3541E", "#2E6E6A", "#26221C", "#7A7264", 18, true, true)
    )

    var tokens by mutableStateOf(defaultPack.toTokens())
    var serif by mutableStateOf(false)
    var activePack by mutableStateOf(defaultPack)
    var textScale by mutableStateOf(1.0f)
    var hiddenHomeCards by mutableStateOf<Set<String>>(emptySet())

    fun load(context: Context) {
        val raw = context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE).getString(ACTIVE_KEY, null)
        if (!raw.isNullOrBlank()) {
            try {
                val pack = UiPack.fromJson(JSONObject(raw))
                activePack = pack
                tokens = pack.toTokens()
                serif = pack.serif
                textScale = pack.textScale
                hiddenHomeCards = pack.hiddenCards
            } catch (e: Exception) {
            }
        }
    }

    fun applyPack(context: Context, pack: UiPack) {
        context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE)
            .edit().putString(ACTIVE_KEY, pack.toJson().toString()).apply()
        activePack = pack
        tokens = pack.toTokens()
        serif = pack.serif
        textScale = pack.textScale
        hiddenHomeCards = pack.hiddenCards
    }

    fun savedPacks(context: Context): List<UiPack> {
        val raw = context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE).getString(PACKS_KEY, "") ?: ""
        if (raw.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            val out = mutableListOf<UiPack>()
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { out.add(UiPack.fromJson(it)) }
            }
            out
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun savePack(context: Context, pack: UiPack) {
        val packs = savedPacks(context).filter { it.name != pack.name }.toMutableList()
        packs.add(pack)
        val arr = JSONArray()
        packs.forEach { arr.put(it.toJson()) }
        context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE)
            .edit().putString(PACKS_KEY, arr.toString()).apply()
    }

    fun deletePack(context: Context, name: String) {
        val packs = savedPacks(context).filter { it.name != name }
        val arr = JSONArray()
        packs.forEach { arr.put(it.toJson()) }
        context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE)
            .edit().putString(PACKS_KEY, arr.toString()).apply()
    }
}

object GalleryStore {
    const val WORKER_BASE = "https://sovereign-worker.foxthronelabs.workers.dev"
    // The community gallery lives on its own worker so gallery changes never
    // touch the egg-hunt / beta / crash routes on sovereign-worker.
    const val GALLERY_BASE = "https://sovereign-gallery.foxthronelabs.workers.dev"
    private const val SHARING_KEY = "community_sharing"

    fun sharingOn(context: Context): Boolean =
        context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE)
            .getBoolean(SHARING_KEY, true)

    fun setSharing(context: Context, on: Boolean) {
        context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE)
            .edit().putBoolean(SHARING_KEY, on).apply()
    }

    fun installId(context: Context): String {
        val prefs = context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE)
        val existing = prefs.getString("install_id", "") ?: ""
        if (existing.isNotEmpty()) return existing
        // Never had one (fresh install, restore, or a build that never seeded
        // it): generate a stable id now and persist it, so worker calls that
        // require installId (egg-hunt /hunt/attempt, gallery) stop failing with
        // HTTP 400 "missing fields".
        val fresh = java.util.UUID.randomUUID().toString()
        prefs.edit().putString("install_id", fresh).apply()
        return fresh
    }
}

data class GalleryWallpaper(val id: String, val name: String, val author: String, val url: String)

object UiPackGallery {
    suspend fun fetchPacks(): List<UiPack> = withContext(Dispatchers.IO) {
        val conn = URL(GalleryStore.GALLERY_BASE + "/gallery/packs").openConnection() as HttpURLConnection
        conn.connectTimeout = 10000
        conn.readTimeout = 10000
        try {
            val text = conn.inputStream.bufferedReader().readText()
            val arr = JSONObject(text).optJSONArray("packs") ?: JSONArray()
            val out = mutableListOf<UiPack>()
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { out.add(UiPack.fromJson(it)) }
            }
            out
        } finally {
            conn.disconnect()
        }
    }

    suspend fun fetchWallpapers(): List<GalleryWallpaper> = withContext(Dispatchers.IO) {
        val conn = URL(GalleryStore.GALLERY_BASE + "/gallery/wallpapers").openConnection() as HttpURLConnection
        conn.connectTimeout = 10000
        conn.readTimeout = 10000
        try {
            val text = conn.inputStream.bufferedReader().readText()
            val arr = JSONObject(text).optJSONArray("wallpapers") ?: JSONArray()
            val out = mutableListOf<GalleryWallpaper>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                out.add(
                    GalleryWallpaper(
                        o.optString("id", ""),
                        o.optString("name", tr(R.string.cu_untitled)),
                        o.optString("author", ""),
                        o.optString("url", "")
                    )
                )
            }
            out
        } finally {
            conn.disconnect()
        }
    }

    suspend fun downloadBytes(urlStr: String): ByteArray = withContext(Dispatchers.IO) {
        val conn = URL(urlStr).openConnection() as HttpURLConnection
        conn.connectTimeout = 15000
        conn.readTimeout = 30000
        try {
            conn.inputStream.use { it.readBytes() }
        } finally {
            conn.disconnect()
        }
    }

    // Users are judges too: report a live gallery pic. The worker counts
    // one report per install; the mod team gets an alert with a Remove
    // button in the review channel.
    suspend fun reportWallpaper(context: Context, id: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val conn = URL(GalleryStore.GALLERY_BASE + "/gallery/report").openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.connectTimeout = 10000
            conn.readTimeout = 15000
            conn.setRequestProperty("Content-Type", "application/json")
            val body = JSONObject()
            body.put("id", id)
            body.put("installId", GalleryStore.installId(context))
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            conn.responseCode in 200..299
        } catch (e: Exception) {
            false
        }
    }

    suspend fun submitPack(context: Context, pack: UiPack): Boolean = withContext(Dispatchers.IO) {
        try {
            val conn = URL(GalleryStore.GALLERY_BASE + "/gallery/submit-pack").openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.connectTimeout = 10000
            conn.readTimeout = 15000
            conn.setRequestProperty("Content-Type", "application/json")
            val body = JSONObject()
            body.put("installId", GalleryStore.installId(context))
            body.put("pack", pack.toJson())
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            conn.responseCode in 200..299
        } catch (e: Exception) {
            false
        }
    }

    suspend fun submitWallpaper(
        context: Context,
        bytes: ByteArray,
        contentType: String,
        name: String,
        author: String
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            val conn = URL(GalleryStore.GALLERY_BASE + "/gallery/submit-wallpaper").openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.connectTimeout = 15000
            conn.readTimeout = 60000
            conn.setRequestProperty("Content-Type", contentType)
            conn.setRequestProperty("x-install-id", GalleryStore.installId(context))
            conn.setRequestProperty("x-name", name)
            conn.setRequestProperty("x-author", author)
            conn.outputStream.use { it.write(bytes) }
            conn.responseCode in 200..299
        } catch (e: Exception) {
            false
        }
    }
}

private val PALETTE = listOf(
    "#0B0B10", "#14141C", "#1E1E28", "#2A2A35", "#FFFFFF", "#F5F0E8", "#F97316", "#C2410C",
    "#C81E1E", "#C9A227", "#14FB6D", "#0F766E", "#38BDF8", "#A78BFA", "#FF8A5C", "#78716C"
)

@Composable
private fun ColorField(label: String, value: String, onPick: (String) -> Unit) {
    Text(label, color = Color.Gray, fontSize = 12.sp)
    Spacer(modifier = Modifier.height(4.dp))
    PALETTE.chunked(8).forEach { rowColors ->
        Row {
            rowColors.forEach { hex ->
                val selected = value.equals(hex, ignoreCase = true)
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .padding(2.dp)
                        .clip(CircleShape)
                        .background(hexToColor(hex))
                        .border(if (selected) 2.dp else 1.dp, if (selected) Color.White else Color.Gray, CircleShape)
                        .clickable { onPick(hex) }
                )
            }
        }
    }
    Spacer(modifier = Modifier.height(10.dp))
}

@Composable
fun CustomizeUiDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val start = CustomUiStore.activePack
    var name by remember { mutableStateOf(start.name) }
    var author by remember { mutableStateOf(start.author) }
    var background by remember { mutableStateOf(start.background) }
    var card by remember { mutableStateOf(start.card) }
    var accent by remember { mutableStateOf(start.accent) }
    var secondary by remember { mutableStateOf(start.secondary) }
    var textC by remember { mutableStateOf(start.text) }
    var muted by remember { mutableStateOf(start.muted) }
    var radius by remember { mutableStateOf(start.radiusDp) }
    var pill by remember { mutableStateOf(start.navPill) }
    var serif by remember { mutableStateOf(start.serif) }
    var textScale by remember { mutableStateOf(start.textScale) }
    var hiddenCards by remember { mutableStateOf(start.hiddenCards) }
    var packList by remember { mutableStateOf(CustomUiStore.savedPacks(context)) }
    var sharingOn by remember { mutableStateOf(GalleryStore.sharingOn(context)) }
    var galleryPacks by remember { mutableStateOf<List<UiPack>?>(null) }
    var galleryError by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(sharingOn) {
        if (sharingOn && galleryPacks == null && !galleryError) {
            try {
                galleryPacks = UiPackGallery.fetchPacks()
            } catch (e: Exception) {
                galleryError = true
            }
        }
    }

    fun wearPack(pack: UiPack) {
        CustomUiStore.applyPack(context, pack)
        context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE)
            .edit().putString("interface_style", "custom").apply()
        currentInterfaceStyle = "custom"
        Toast.makeText(context, context.getString(R.string.now_wearing) + pack.name, Toast.LENGTH_SHORT).show()
        onDismiss()
    }

    fun editorPack() = UiPack(
        name.ifBlank { "My UI" }, author, background, card, accent, secondary, textC, muted, radius, pill, serif,
        textScale, hiddenCards
    )

    fun loadIntoEditor(pack: UiPack) {
        name = pack.name
        author = pack.author
        background = pack.background
        card = pack.card
        accent = pack.accent
        secondary = pack.secondary
        textC = pack.text
        muted = pack.muted
        radius = pack.radiusDp
        pill = pack.navPill
        serif = pack.serif
        textScale = pack.textScale
        hiddenCards = pack.hiddenCards
    }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try {
                val jsonText = context.contentResolver.openInputStream(uri)?.bufferedReader()?.readText() ?: ""
                val pack = UiPack.fromJson(JSONObject(jsonText))
                CustomUiStore.savePack(context, pack)
                packList = CustomUiStore.savedPacks(context)
                loadIntoEditor(pack)
                Toast.makeText(context, context.getString(R.string.pack_imported) + pack.name, Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(context, context.getString(R.string.that_file_is_not_a_valid_ui_pack), Toast.LENGTH_SHORT).show()
            }
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(modifier = Modifier.fillMaxSize(), color = Color(0xFF14141C)) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp)
            ) {
                Text(stringResource(R.string.customize_your_ui), color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Text(
                    stringResource(R.string.your_colors_your_layout_save_it_as_a_pack_and_sh),
                    color = Color.Gray, fontSize = 12.sp
                )
                Spacer(modifier = Modifier.height(14.dp))

                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.pack_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Color(0xFFF97316),
                        unfocusedBorderColor = Color.Gray,
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White
                    )
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = author,
                    onValueChange = { author = it },
                    label = { Text(stringResource(R.string.author_optional)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Color(0xFFF97316),
                        unfocusedBorderColor = Color.Gray,
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White
                    )
                )
                Spacer(modifier = Modifier.height(14.dp))

                Text(stringResource(R.string.start_from_a_built_in_style), color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Text(
                    stringResource(R.string.load_any_style_sovereign_already_has_into_the_ed),
                    color = Color.Gray, fontSize = 11.sp
                )
                Spacer(modifier = Modifier.height(8.dp))
                builtInStylePacks().chunked(3).forEach { rowPacks ->
                    Row {
                        rowPacks.forEach { (styleName, pack) ->
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(Color(0xFF2A2A35))
                                    .clickable {
                                        loadIntoEditor(pack)
                                        Toast.makeText(context, context.getString(R.string.fmt_style_loaded, styleName), Toast.LENGTH_SHORT).show()
                                    }
                                    .padding(horizontal = 8.dp, vertical = 8.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(modifier = Modifier.size(10.dp).clip(CircleShape).background(hexToColor(pack.accent)))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(styleName, color = Color.White, fontSize = 11.sp, maxLines = 1)
                                }
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                        }
                        repeat(3 - rowPacks.size) {
                            Spacer(modifier = Modifier.weight(1f))
                            Spacer(modifier = Modifier.width(8.dp))
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                }
                Spacer(modifier = Modifier.height(6.dp))

                ColorField(tr(R.string.cu_background), background) { background = it }
                ColorField(tr(R.string.cu_cards), card) { card = it }
                ColorField(tr(R.string.accent), accent) { accent = it }
                ColorField(tr(R.string.cu_secondary_accent), secondary) { secondary = it }
                ColorField(tr(R.string.cu_text), textC) { textC = it }
                ColorField(tr(R.string.cu_muted_text), muted) { muted = it }

                Text(stringResource(R.string.card_corners), color = Color.Gray, fontSize = 12.sp)
                Spacer(modifier = Modifier.height(4.dp))
                Row {
                    listOf(0 to tr(R.string.cu_sharp), 8 to tr(R.string.cu_soft), 16 to tr(R.string.cu_round), 24 to tr(R.string.cu_pillowy)).forEach { (r, label) ->
                        val selected = radius == r
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (selected) Color(0xFFF97316) else Color(0xFF2A2A35))
                                .clickable { radius = r }
                                .padding(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            Text(label, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.pill_bottom_bar), color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Text(stringResource(R.string.floating_pill_navigation_instead_of_the_classic), color = Color.Gray, fontSize = 11.sp)
                    }
                    Switch(checked = pill, onCheckedChange = { pill = it })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.serif_sections), color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Text(stringResource(R.string.flat_editorial_sections_with_rules_like_newsprin), color = Color.Gray, fontSize = 11.sp)
                    }
                    Switch(checked = serif, onCheckedChange = { serif = it })
                }
                Spacer(modifier = Modifier.height(14.dp))

                Text(stringResource(R.string.layout), color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Text(
                    stringResource(R.string.text_size_applies_everywhere_in_the_app_card_hid),
                    color = Color.Gray, fontSize = 11.sp
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(stringResource(R.string.text_size), color = Color.Gray, fontSize = 12.sp)
                Spacer(modifier = Modifier.height(4.dp))
                Row {
                    listOf(0.9f to tr(R.string.cu_compact), 1.0f to tr(R.string.cu_normal), 1.15f to tr(R.string.cu_large), 1.3f to tr(R.string.cu_extra_large)).forEach { (scale, label) ->
                        val selected = textScale == scale
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (selected) Color(0xFFF97316) else Color(0xFF2A2A35))
                                .clickable { textScale = scale }
                                .padding(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            Text(label, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                Text(stringResource(R.string.home_cards_tap_to_hide_or_show), color = Color.Gray, fontSize = 12.sp)
                Spacer(modifier = Modifier.height(4.dp))
                HOME_CARD_OPTIONS.chunked(3).forEach { rowCards ->
                    Row {
                        rowCards.forEach { (id, label) ->
                            val hidden = id in hiddenCards
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (hidden) Color(0xFF2A2A35) else Color(0xFFF97316))
                                    .clickable {
                                        hiddenCards = if (hidden) hiddenCards - id else hiddenCards + id
                                    }
                                    .padding(horizontal = 8.dp, vertical = 8.dp)
                            ) {
                                Text(
                                    (if (hidden) (tr(R.string.auto_hidden) + " ") else "") + label,
                                    color = Color.White, fontSize = 11.sp, maxLines = 1
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                        }
                        repeat(3 - rowCards.size) {
                            Spacer(modifier = Modifier.weight(1f))
                            Spacer(modifier = Modifier.width(8.dp))
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                }
                Spacer(modifier = Modifier.height(6.dp))

                Text(stringResource(R.string.preview), color = Color.Gray, fontSize = 12.sp)
                Spacer(modifier = Modifier.height(4.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(hexToColor(background))
                        .padding(12.dp)
                ) {
                    Column {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(radius.dp))
                                .background(hexToColor(card))
                                .padding(12.dp)
                        ) {
                            Column {
                                Text(stringResource(R.string.sample_card), color = hexToColor(accent), fontSize = 15.sp, fontWeight = FontWeight.Bold)
                                Text(stringResource(R.string.body_text_in_your_colors), color = hexToColor(textC), fontSize = 12.sp)
                                Text(stringResource(R.string.muted_text_underneath), color = hexToColor(muted), fontSize = 11.sp)
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(hexToColor(accent))
                                .padding(horizontal = 14.dp, vertical = 7.dp)
                        ) {
                            Text(stringResource(R.string.button), color = if (hexToColor(accent).luminance() > 0.55f) Color.Black else Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
                Spacer(modifier = Modifier.height(16.dp))

                Button(
                    onClick = {
                        val pack = editorPack()
                        CustomUiStore.applyPack(context, pack)
                        CustomUiStore.savePack(context, pack)
                        context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE)
                            .edit().putString("interface_style", "custom").apply()
                        currentInterfaceStyle = "custom"
                        Toast.makeText(context, context.getString(R.string.your_ui_is_live), Toast.LENGTH_SHORT).show()
                        onDismiss()
                    },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFF97316))
                ) {
                    Text(stringResource(R.string.apply_my_ui), color = Color.White, fontWeight = FontWeight.Bold)
                }
                Spacer(modifier = Modifier.height(8.dp))
                FlowRow(verticalArrangement = Arrangement.spacedBy(6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = {
                        val cm = context.getSystemService(ClipboardManager::class.java)
                        cm?.setPrimaryClip(ClipData.newPlainText("Sovereign UI Pack", editorPack().toJson().toString()))
                        Toast.makeText(context, context.getString(R.string.pack_copied_paste_it_anywhere_to_share), Toast.LENGTH_SHORT).show()
                    }) { Text(stringResource(R.string.copy_pack), color = Color(0xFFF97316)) }
                    TextButton(onClick = { importLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) }) {
                        Text(stringResource(R.string.import_pack), color = Color(0xFFF97316))
                    }
                    TextButton(onClick = onDismiss) { Text(stringResource(R.string.close), color = Color.Gray) }
                }

                Spacer(modifier = Modifier.height(18.dp))
                Text(stringResource(R.string.community_packs), color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Text(stringResource(R.string.tap_use_to_wear_a_pack_long_press_a_pack_in_the), color = Color.Gray, fontSize = 11.sp)
                Spacer(modifier = Modifier.height(8.dp))
                (CustomUiStore.builtIns + packList).forEach { pack ->
                    FlowRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 5.dp),
                        itemVerticalAlignment = Alignment.CenterVertically, verticalArrangement = Arrangement.spacedBy(6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .background(hexToColor(pack.accent))
                                .border(4.dp, hexToColor(pack.background), CircleShape)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(pack.name, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            if (pack.author.isNotBlank()) {
                                Text(stringResource(R.string.by) + pack.author, color = Color.Gray, fontSize = 11.sp)
                            }
                        }
                        TextButton(onClick = { loadIntoEditor(pack) }) { Text(stringResource(R.string.remix), color = Color.Gray) }
                        TextButton(onClick = {
                            CustomUiStore.applyPack(context, pack)
                            context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE)
                                .edit().putString("interface_style", "custom").apply()
                            currentInterfaceStyle = "custom"
                            Toast.makeText(context, context.getString(R.string.now_wearing) + pack.name, Toast.LENGTH_SHORT).show()
                            onDismiss()
                        }) { Text(stringResource(R.string.use), color = Color(0xFFF97316), fontWeight = FontWeight.Bold) }
                        if (sharingOn && packList.any { it.name == pack.name }) {
                            TextButton(onClick = {
                                scope.launch {
                                    val sent = UiPackGallery.submitPack(context, pack)
                                    if (sent) {
                                        Toast.makeText(context, context.getString(R.string.shared_it_goes_live_after_a_quick_review), Toast.LENGTH_LONG).show()
                                    } else {
                                        val cm = context.getSystemService(ClipboardManager::class.java)
                                        cm?.setPrimaryClip(ClipData.newPlainText("Sovereign UI Pack", pack.toJson().toString()))
                                        Toast.makeText(context, context.getString(R.string.could_not_reach_the_gallery_pack_copied_instead), Toast.LENGTH_LONG).show()
                                    }
                                }
                            }) { Text(stringResource(R.string.share), color = Color(0xFF38BDF8)) }
                        }
                        if (packList.any { it.name == pack.name }) {
                            TextButton(onClick = {
                                CustomUiStore.deletePack(context, pack.name)
                                packList = CustomUiStore.savedPacks(context)
                            }) { Text(stringResource(R.string.delete), color = Color(0xFFC81E1E)) }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(18.dp))
                Text(stringResource(R.string.community_gallery), color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Text(stringResource(R.string.packs_other_makers_shared_checked_before_they_li), color = Color.Gray, fontSize = 11.sp)
                Spacer(modifier = Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.community_sharing), color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Text(stringResource(R.string.on_browse_the_gallery_and_share_your_packs_off_t), color = Color.Gray, fontSize = 11.sp)
                    }
                    Switch(checked = sharingOn, onCheckedChange = { v ->
                        sharingOn = v
                        GalleryStore.setSharing(context, v)
                    })
                }
                Spacer(modifier = Modifier.height(8.dp))
                if (!sharingOn) {
                    Text(stringResource(R.string.sharing_is_off_turn_it_on_to_see_packs_from_the), color = Color.Gray, fontSize = 12.sp)
                } else if (galleryError) {
                    Text(stringResource(R.string.could_not_load_the_gallery_check_your_connection), color = Color(0xFFF87171), fontSize = 12.sp)
                } else if (galleryPacks == null) {
                    Text(stringResource(R.string.loading_gallery), color = Color.Gray, fontSize = 12.sp)
                } else if (galleryPacks!!.isEmpty()) {
                    Text(stringResource(R.string.no_packs_in_the_gallery_yet_yours_could_be_the_f), color = Color.Gray, fontSize = 12.sp)
                } else {
                    galleryPacks!!.forEach { pack ->
                        FlowRow(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 5.dp),
                            itemVerticalAlignment = Alignment.CenterVertically, verticalArrangement = Arrangement.spacedBy(6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box(
                                modifier = Modifier
                                    .size(30.dp)
                                    .clip(CircleShape)
                                    .background(hexToColor(pack.accent))
                                    .border(4.dp, hexToColor(pack.background), CircleShape)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(pack.name, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                if (pack.author.isNotBlank()) {
                                    Text(stringResource(R.string.by) + pack.author, color = Color.Gray, fontSize = 11.sp)
                                }
                            }
                            if ((CustomUiStore.builtIns + packList).any { it.name == pack.name }) {
                                Text(stringResource(R.string.on_this_phone), color = Color.Gray, fontSize = 11.sp)
                                Spacer(modifier = Modifier.width(6.dp))
                                TextButton(onClick = { wearPack(pack) }) { Text(stringResource(R.string.use), color = Color(0xFFF97316), fontWeight = FontWeight.Bold) }
                            } else {
                                TextButton(onClick = {
                                    CustomUiStore.savePack(context, pack)
                                    packList = CustomUiStore.savedPacks(context)
                                    Toast.makeText(context, context.getString(R.string.saved) + pack.name + (" " + tr(R.string.auto_find_it_under_community_packs)), Toast.LENGTH_SHORT).show()
                                }) { Text(stringResource(R.string.get), color = Color(0xFF38BDF8), fontWeight = FontWeight.Bold) }
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(24.dp))
            }
        }
    }
}



// The community gallery gets its own full screen with a grid: the inline
// list inside the customize dialog would fill up fast as shares grow.
// Use + Report live on each tile.
@Composable
fun WallpaperGalleryScreen(
    wallpapers: List<GalleryWallpaper>,
    onWallpaperChanged: () -> Unit,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE) }
    var thumbs by remember { mutableStateOf<Map<String, androidx.compose.ui.graphics.ImageBitmap>>(emptyMap()) }
    var busy by remember { mutableStateOf(false) }
    var reportedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var confirmReportId by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(wallpapers) {
        wallpapers.forEach { wp ->
            scope.launch {
                try {
                    val bytes = UiPackGallery.downloadBytes(wp.url)
                    val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
                    val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                    if (bmp != null) {
                        thumbs = thumbs + (wp.id to bmp.asImageBitmap())
                    }
                } catch (e: Exception) {
                }
            }
        }
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(modifier = Modifier.fillMaxSize(), color = Color(0xFF0B0B10)) {
            Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onClose) {
                        Text(stringResource(R.string.back), color = Color(0xFFF97316), fontWeight = FontWeight.Bold)
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.wallpaper_gallery), color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    Spacer(modifier = Modifier.weight(1f))
                    Text(wallpapers.size.toString(), color = Color.Gray, fontSize = 13.sp)
                }
                Spacer(modifier = Modifier.height(10.dp))
                LazyVerticalGrid(
                    columns = GridCells.Fixed(2),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(wallpapers) { wp ->
                        Column {
                            val bmp = thumbs[wp.id]
                            if (bmp != null) {
                                Image(
                                    bitmap = bmp,
                                    contentDescription = wp.name,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .aspectRatio(9f / 16f)
                                        .clip(RoundedCornerShape(10.dp))
                                )
                            } else {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .aspectRatio(9f / 16f)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(Color(0xFF2A2A35))
                                )
                            }
                            Spacer(modifier = Modifier.height(5.dp))
                            Text(wp.name, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                            if (wp.author.isNotBlank()) {
                                Text(stringResource(R.string.by) + wp.author, color = Color.Gray, fontSize = 10.sp, maxLines = 1)
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                TextButton(enabled = !busy, onClick = {
                                    busy = true
                                    scope.launch {
                                        try {
                                            val bytes = UiPackGallery.downloadBytes(wp.url)
                                            val dir = File(context.filesDir, "wallpapers")
                                            dir.mkdirs()
                                            val safeId = wp.id.replace(Regex("[^A-Za-z0-9_-]"), "_")
                                            val file = File(dir, safeId + ".img")
                                            file.writeBytes(bytes)
                                            prefs.edit().putString("custom_wallpaper_uri_" + currentInterfaceStyle, Uri.fromFile(file).toString()).apply()
                                            onWallpaperChanged()
                                            Toast.makeText(context, context.getString(R.string.wallpaper_set) + wp.name, Toast.LENGTH_SHORT).show()
                                        } catch (e: Exception) {
                                            Toast.makeText(context, context.getString(R.string.could_not_download_that_wallpaper), Toast.LENGTH_SHORT).show()
                                        }
                                        busy = false
                                    }
                                }) { Text(stringResource(R.string.use), color = Color(0xFFF97316), fontWeight = FontWeight.Bold) }
                                if (reportedIds.contains(wp.id)) {
                                    Text(stringResource(R.string.reported_label), color = Color.Gray, fontSize = 12.sp)
                                } else {
                                    TextButton(enabled = !busy, onClick = {
                                        if (confirmReportId == wp.id) {
                                            confirmReportId = null
                                            scope.launch {
                                                val ok = UiPackGallery.reportWallpaper(context, wp.id)
                                                if (ok) {
                                                    reportedIds = reportedIds + wp.id
                                                    Toast.makeText(context, context.getString(R.string.report_sent), Toast.LENGTH_SHORT).show()
                                                } else {
                                                    Toast.makeText(context, context.getString(R.string.report_failed), Toast.LENGTH_SHORT).show()
                                                }
                                            }
                                        } else {
                                            confirmReportId = wp.id
                                        }
                                    }) {
                                        Text(
                                            if (confirmReportId == wp.id) stringResource(R.string.report_sure) else stringResource(R.string.report_label),
                                            color = Color(0xFFF87171),
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun WallpaperGallerySection(onWallpaperChanged: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE) }
    var sharingOn by remember { mutableStateOf(GalleryStore.sharingOn(context)) }
    var wallpapers by remember { mutableStateOf<List<GalleryWallpaper>?>(null) }
    var loadError by remember { mutableStateOf(false) }
    var wpName by remember { mutableStateOf("") }
    var wpAuthor by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var showGallery by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(sharingOn) {
        if (sharingOn && wallpapers == null && !loadError) {
            try {
                wallpapers = UiPackGallery.fetchWallpapers()
            } catch (e: Exception) {
                loadError = true
            }
        }
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Spacer(modifier = Modifier.height(14.dp))
        Text(stringResource(R.string.wallpaper_gallery), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        Text(
            stringResource(R.string.wallpapers_shared_by_the_community_checked_befor),
            color = Color.Gray, fontSize = 11.sp
        )
        Spacer(modifier = Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.community_sharing), color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Text(stringResource(R.string.on_browse_and_share_wallpapers_off_the_gallery_c), color = Color.Gray, fontSize = 11.sp)
            }
            Switch(checked = sharingOn, onCheckedChange = { v ->
                sharingOn = v
                GalleryStore.setSharing(context, v)
            })
        }
        Spacer(modifier = Modifier.height(8.dp))
        if (!sharingOn) {
            Text(stringResource(R.string.sharing_is_off_turn_it_on_to_see_community_wallp), color = Color.Gray, fontSize = 12.sp)
            return@Column
        }
        if (loadError) {
            Text(stringResource(R.string.could_not_load_the_wallpaper_gallery_check_your), color = Color(0xFFF87171), fontSize = 12.sp)
        } else if (wallpapers == null) {
            Text(stringResource(R.string.loading_gallery), color = Color.Gray, fontSize = 12.sp)
        } else if (wallpapers!!.isEmpty()) {
            Text(stringResource(R.string.no_wallpapers_in_the_gallery_yet_yours_could_be), color = Color.Gray, fontSize = 12.sp)
        } else {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xFF1E1E28))
                    .clickable { showGallery = true }
                    .padding(14.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("\uD83D\uDDBC", fontSize = 20.sp)
                    Spacer(modifier = Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.wallpaper_gallery), color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Text(stringResource(R.string.browse_gallery_hint), color = Color.Gray, fontSize = 11.sp)
                    }
                    Text(wallpapers!!.size.toString() + " \u203A", color = Color(0xFFF97316), fontSize = 16.sp, fontWeight = FontWeight.Bold)
                }
            }
            if (showGallery) {
                WallpaperGalleryScreen(
                    wallpapers = wallpapers!!,
                    onWallpaperChanged = onWallpaperChanged,
                    onClose = { showGallery = false }
                )
            }
        }
        Spacer(modifier = Modifier.height(10.dp))
        Text(stringResource(R.string.share_my_wallpaper), color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        Text(stringResource(R.string.shares_the_wallpaper_this_style_is_wearing_right), color = Color.Gray, fontSize = 11.sp)
        Spacer(modifier = Modifier.height(6.dp))
        OutlinedTextField(
            value = wpName,
            onValueChange = { wpName = it },
            label = { Text(stringResource(R.string.wallpaper_name)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = Color(0xFFF97316),
                unfocusedBorderColor = Color.Gray,
                focusedTextColor = Color.White,
                unfocusedTextColor = Color.White
            )
        )
        Spacer(modifier = Modifier.height(6.dp))
        OutlinedTextField(
            value = wpAuthor,
            onValueChange = { wpAuthor = it },
            label = { Text(stringResource(R.string.your_name)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = Color(0xFFF97316),
                unfocusedBorderColor = Color.Gray,
                focusedTextColor = Color.White,
                unfocusedTextColor = Color.White
            )
        )
        Spacer(modifier = Modifier.height(8.dp))
        Button(
            enabled = !busy,
            onClick = {
                val uriStr = prefs.getString("custom_wallpaper_uri_" + currentInterfaceStyle, null)
                if (uriStr.isNullOrBlank()) {
                    Toast.makeText(context, context.getString(R.string.pick_a_wallpaper_for_this_style_first_choose_abo), Toast.LENGTH_LONG).show()
                } else if (wpName.isBlank()) {
                    Toast.makeText(context, context.getString(R.string.give_your_wallpaper_a_name_first), Toast.LENGTH_SHORT).show()
                } else {
                    busy = true
                    scope.launch {
                        var ok = false
                        try {
                            val bytes = context.contentResolver.openInputStream(Uri.parse(uriStr))?.use { it.readBytes() }
                            if (bytes != null && bytes.isNotEmpty() && bytes.size <= 6 * 1024 * 1024) {
                                val ct = when {
                                    bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() -> "image/jpeg"
                                    bytes.size >= 2 && bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() -> "image/png"
                                    bytes.size >= 12 && String(bytes.sliceArray(0..3), Charsets.US_ASCII) == "RIFF" -> "image/webp"
                                    else -> "image/jpeg"
                                }
                                ok = UiPackGallery.submitWallpaper(context, bytes, ct, wpName.trim(), wpAuthor.trim())
                            }
                        } catch (e: Exception) {
                            ok = false
                        }
                        busy = false
                        if (ok) {
                            Toast.makeText(context, context.getString(R.string.shared_it_goes_live_after_a_quick_review), Toast.LENGTH_LONG).show()
                        } else {
                            Toast.makeText(context, context.getString(R.string.could_not_share_the_gallery_takes_shares_from_ac), Toast.LENGTH_LONG).show()
                        }
                    }
                }
            },
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A35))
        ) {
            Text(stringResource(R.string.share_my_wallpaper), color = Color(0xFF38BDF8), fontWeight = FontWeight.Bold)
        }
        Spacer(modifier = Modifier.height(8.dp))
    }
}
