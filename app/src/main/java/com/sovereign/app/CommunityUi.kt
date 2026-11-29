package com.sovereign.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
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
    val serif: Boolean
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
            serif = o.optBoolean("serif", false)
        )
    }
}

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

    fun load(context: Context) {
        val raw = context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE).getString(ACTIVE_KEY, null)
        if (!raw.isNullOrBlank()) {
            try {
                val pack = UiPack.fromJson(JSONObject(raw))
                activePack = pack
                tokens = pack.toTokens()
                serif = pack.serif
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
    var packList by remember { mutableStateOf(CustomUiStore.savedPacks(context)) }

    fun editorPack() = UiPack(
        name.ifBlank { "My UI" }, author, background, card, accent, secondary, textC, muted, radius, pill, serif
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
    }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try {
                val jsonText = context.contentResolver.openInputStream(uri)?.bufferedReader()?.readText() ?: ""
                val pack = UiPack.fromJson(JSONObject(jsonText))
                CustomUiStore.savePack(context, pack)
                packList = CustomUiStore.savedPacks(context)
                loadIntoEditor(pack)
                Toast.makeText(context, "Pack imported: " + pack.name, Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(context, "That file is not a valid UI pack.", Toast.LENGTH_SHORT).show()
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
                Text("Customize Your UI", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Text(
                    "Your colors, your layout. Save it as a pack and share the file with the community - a pack is just text, no code.",
                    color = Color.Gray, fontSize = 12.sp
                )
                Spacer(modifier = Modifier.height(14.dp))

                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Pack name") },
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
                    label = { Text("Author (optional)") },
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

                ColorField("Background", background) { background = it }
                ColorField("Cards", card) { card = it }
                ColorField("Accent", accent) { accent = it }
                ColorField("Secondary Accent", secondary) { secondary = it }
                ColorField("Text", textC) { textC = it }
                ColorField("Muted Text", muted) { muted = it }

                Text("Card Corners", color = Color.Gray, fontSize = 12.sp)
                Spacer(modifier = Modifier.height(4.dp))
                Row {
                    listOf(0 to "Sharp", 8 to "Soft", 16 to "Round", 24 to "Pillowy").forEach { (r, label) ->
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
                        Text("Pill Bottom Bar", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Text("Floating pill navigation instead of the classic bar.", color = Color.Gray, fontSize = 11.sp)
                    }
                    Switch(checked = pill, onCheckedChange = { pill = it })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Serif Sections", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Text("Flat editorial sections with rules, like Newsprint.", color = Color.Gray, fontSize = 11.sp)
                    }
                    Switch(checked = serif, onCheckedChange = { serif = it })
                }
                Spacer(modifier = Modifier.height(14.dp))

                Text("Preview", color = Color.Gray, fontSize = 12.sp)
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
                                Text("Sample Card", color = hexToColor(accent), fontSize = 15.sp, fontWeight = FontWeight.Bold)
                                Text("Body text in your colors.", color = hexToColor(textC), fontSize = 12.sp)
                                Text("Muted text underneath.", color = hexToColor(muted), fontSize = 11.sp)
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(hexToColor(accent))
                                .padding(horizontal = 14.dp, vertical = 7.dp)
                        ) {
                            Text("Button", color = if (hexToColor(accent).luminance() > 0.55f) Color.Black else Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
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
                        Toast.makeText(context, "Your UI is live.", Toast.LENGTH_SHORT).show()
                        onDismiss()
                    },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFF97316))
                ) {
                    Text("Apply My UI", color = Color.White, fontWeight = FontWeight.Bold)
                }
                Spacer(modifier = Modifier.height(8.dp))
                Row {
                    TextButton(onClick = {
                        val cm = context.getSystemService(ClipboardManager::class.java)
                        cm?.setPrimaryClip(ClipData.newPlainText("Sovereign UI Pack", editorPack().toJson().toString()))
                        Toast.makeText(context, "Pack copied - paste it anywhere to share.", Toast.LENGTH_SHORT).show()
                    }) { Text("Copy Pack", color = Color(0xFFF97316)) }
                    TextButton(onClick = { importLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) }) {
                        Text("Import Pack", color = Color(0xFFF97316))
                    }
                    TextButton(onClick = onDismiss) { Text("Close", color = Color.Gray) }
                }

                Spacer(modifier = Modifier.height(18.dp))
                Text("Community Packs", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Text("Tap Use to wear a pack. Long-press a pack in the editor above to remix it.", color = Color.Gray, fontSize = 11.sp)
                Spacer(modifier = Modifier.height(8.dp))
                (CustomUiStore.builtIns + packList).forEach { pack ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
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
                                Text("by " + pack.author, color = Color.Gray, fontSize = 11.sp)
                            }
                        }
                        TextButton(onClick = { loadIntoEditor(pack) }) { Text("Remix", color = Color.Gray) }
                        TextButton(onClick = {
                            CustomUiStore.applyPack(context, pack)
                            context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE)
                                .edit().putString("interface_style", "custom").apply()
                            currentInterfaceStyle = "custom"
                            Toast.makeText(context, "Now wearing: " + pack.name, Toast.LENGTH_SHORT).show()
                            onDismiss()
                        }) { Text("Use", color = Color(0xFFF97316), fontWeight = FontWeight.Bold) }
                        if (packList.any { it.name == pack.name }) {
                            TextButton(onClick = {
                                CustomUiStore.deletePack(context, pack.name)
                                packList = CustomUiStore.savedPacks(context)
                            }) { Text("Delete", color = Color(0xFFC81E1E)) }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(24.dp))
            }
        }
    }
}
