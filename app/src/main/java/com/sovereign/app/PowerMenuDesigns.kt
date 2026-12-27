package com.sovereign.app

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * PowerMenuDesigns — the design family for the system power menu.
 *
 * Six named colour presets and the Designs tab where the user picks one. The pick
 * is stored in sovereign_prefs ("power_menu_preset") and colours the Foxgate, both
 * the Home one and the power-button one (PowerMenuActivity). No pick (or "Use my
 * app colours") keeps the app's own accent colours.
 */
data class PowerMenuPreset(
    val id: String,
    val name: String,
    val effectLine: Int,
    val background: Color,
    val accent: Color,
    val secondary: Color,
    val ring: Color,
    // Its own moving background (FoxgateEffects.kt), so no two designs look alike.
    val effect: FoxgateEffect,
    // Ring layout: round buttons around the fox.
    val wheel: Boolean = false
)

object PowerMenuPresets {
    val ALL: List<PowerMenuPreset> = listOf(
        PowerMenuPreset(
            id = "kitsune",
            effect = FoxgateEffect.SAKURA,
            name = "Kitsune",
            effectLine = R.string.pmd_kitsune,
            background = Color(0xFF0B0B10),
            accent = Color(0xFFD92338),
            secondary = Color(0xFFF2A7C3),
            ring = Color(0xFFE8B34B),
            wheel = true
        ),
        PowerMenuPreset(
            id = "vulpine_pink",
            effect = FoxgateEffect.SPARKLE,
            name = "Vulpine Pink",
            effectLine = R.string.pmd_vulpine,
            background = Color(0xFF17101A),
            accent = Color(0xFFFF69B4),
            secondary = Color(0xFFFFB3D9),
            ring = Color(0xFFFF69B4),
            wheel = true
        ),
        PowerMenuPreset(
            id = "throne_room",
            effect = FoxgateEffect.EMBERS,
            name = "Throne Room",
            effectLine = R.string.pmd_throne,
            background = Color(0xFF0C0C0E),
            accent = Color(0xFFF97316),
            secondary = Color(0xFFE8B34B),
            ring = Color(0xFFE8B34B)
        ),
        PowerMenuPreset(
            id = "midnight_den",
            effect = FoxgateEffect.SMOKE,
            name = "Midnight Den",
            effectLine = R.string.pmd_midnight,
            background = Color(0xFF060607),
            accent = Color(0xFFC75B21),
            secondary = Color(0xFF6B4A2F),
            ring = Color(0xFF8A3B12)
        ),
        PowerMenuPreset(
            id = "first_light",
            effect = FoxgateEffect.RAYS,
            name = "First Light",
            effectLine = R.string.pmd_first_light,
            background = Color(0xFFF5EEE1),
            accent = Color(0xFFD97706),
            secondary = Color(0xFFF2B880),
            ring = Color(0xFFE8A33D)
        ),
        PowerMenuPreset(
            id = "aurora",
            effect = FoxgateEffect.AURORA,
            name = "Aurora",
            effectLine = R.string.pmd_aurora,
            background = Color(0xFF071018),
            accent = Color(0xFF2DD4BF),
            secondary = Color(0xFF4ADE80),
            ring = Color(0xFF2DD4BF)
        )
    )

    const val DEFAULT_ID = "kitsune"

    fun byId(id: String?): PowerMenuPreset =
        ALL.firstOrNull { it.id == id } ?: ALL.first { it.id == DEFAULT_ID }

    /** The design the user picked, or null to keep the app's own colours. */
    fun chosen(context: Context): PowerMenuPreset? {
        val id = context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE)
            .getString("power_menu_preset", null)
        return ALL.firstOrNull { it.id == id }
    }
}

@Composable
fun PowerMenuDesignsScreen() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE) }
    var selectedId by remember { mutableStateOf(prefs.getString("power_menu_preset", null)) }
    var layoutPick by remember { mutableStateOf(prefs.getString("power_menu_layout", null)) }
    val effectiveLayoutId = layoutPick
        ?: if (PowerMenuPresets.ALL.firstOrNull { it.id == selectedId }?.wheel == true) "radial" else "list"
    val cardFill = currentTheme().cardFill

    fun choose(id: String?) {
        selectedId = id
        prefs.edit().apply { if (id == null) remove("power_menu_preset") else putString("power_menu_preset", id) }.apply()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        Text(
            text = tr(R.string.pmd_title),
            color = Color.White,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = tr(R.string.pmd_sub),
            color = Color.Gray,
            fontSize = 12.sp
        )
        Spacer(modifier = Modifier.height(14.dp))
        FoxVolumeCard(selectedId)
        Spacer(modifier = Modifier.height(14.dp))

        PowerMenuPresets.ALL.forEach { preset ->
            val isSelected = preset.id == selectedId
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(cardFill)
                    .border(
                        width = if (isSelected) 2.dp else 1.dp,
                        color = if (isSelected) preset.accent else preset.accent.copy(alpha = 0.25f),
                        shape = RoundedCornerShape(16.dp)
                    )
                    .clickable { choose(preset.id) }
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Mini preview: this design's own effect, moving, under a sketch of its
                // layout (the ring, or the list of buttons).
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(preset.background),
                    contentAlignment = Alignment.Center
                ) {
                    FoxgateAmbient(
                        effect = preset.effect, accent = preset.accent, secondary = preset.secondary,
                        ring = preset.ring, particleScale = 0.32f, modifier = Modifier.matchParentSize()
                    )
                    if (!preset.wheel) Canvas(modifier = Modifier.size(64.dp)) {
                        val barW = size.width * 0.62f
                        val barH = 6.dp.toPx()
                        val gap = 4.5.dp.toPx()
                        val top = size.height / 2f - (4 * barH + 3 * gap) / 2f + 6.dp.toPx()
                        drawCircle(preset.accent, radius = 5.dp.toPx(), center = Offset(size.width / 2f, top - 9.dp.toPx()))
                        for (i in 0 until 4) {
                            drawRoundRect(
                                color = if (i % 2 == 0) preset.accent.copy(alpha = 0.9f) else preset.secondary.copy(alpha = 0.9f),
                                topLeft = Offset((size.width - barW) / 2f, top + i * (barH + gap)),
                                size = androidx.compose.ui.geometry.Size(barW, barH),
                                cornerRadius = androidx.compose.ui.geometry.CornerRadius(barH / 2f)
                            )
                        }
                    } else Canvas(modifier = Modifier.size(64.dp)) {
                        val center = Offset(size.width / 2f, size.height / 2f)
                        val orbit = size.width / 2f - 7.dp.toPx()
                        drawCircle(
                            color = preset.ring,
                            radius = orbit,
                            center = center,
                            style = Stroke(width = 2.dp.toPx())
                        )
                        for (i in 0 until 7) {
                            val angle = Math.toRadians((i * (360.0 / 7.0)) - 90.0)
                            val dot = Offset(
                                center.x + (orbit * kotlin.math.cos(angle)).toFloat(),
                                center.y + (orbit * kotlin.math.sin(angle)).toFloat()
                            )
                            drawCircle(
                                color = if (i % 2 == 0) preset.accent else preset.secondary,
                                radius = 4.5.dp.toPx(),
                                center = dot
                            )
                        }
                        drawCircle(color = preset.accent, radius = 8.dp.toPx(), center = center)
                        drawCircle(color = preset.background, radius = 3.5.dp.toPx(), center = center)
                    }
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = preset.name,
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = tr(preset.effectLine),
                        color = Color.Gray,
                        fontSize = 12.sp
                    )
                }
                if (isSelected) {
                    Box(
                        modifier = Modifier
                            .background(preset.accent, CircleShape)
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    ) {
                        Text(
                            text = tr(R.string.pmd_active),
                            color = Color.White,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
        }


        Spacer(modifier = Modifier.height(18.dp))
        Text(
            text = "Menu layout",
            color = Color.White,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = "The shape of the Foxgate menu. The design above picks the colours and effects; the layout picks where the buttons sit.",
            color = Color.Gray,
            fontSize = 12.sp
        )
        Spacer(modifier = Modifier.height(10.dp))

        PowerMenuLayouts.FAMILIES.forEach { family ->
            Text(
                text = family,
                color = currentTheme().accent,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(6.dp))
            PowerMenuLayouts.ALL.filter { it.family == family }.forEach { layout ->
                val isActive = layout.id == effectiveLayoutId
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(cardFill)
                        .border(
                            width = if (isActive) 2.dp else 1.dp,
                            color = if (isActive) currentTheme().accent else currentTheme().accent.copy(alpha = 0.25f),
                            shape = RoundedCornerShape(16.dp)
                        )
                        .clickable {
                            layoutPick = layout.id
                            prefs.edit().putString("power_menu_layout", layout.id).apply()
                        }
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0xFF0B0B10)),
                        contentAlignment = Alignment.Center
                    ) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val spots = PowerMenuLayouts.positions(layout.id, 7)
                            spots.forEach { s ->
                                drawCircle(
                                    color = Color(0xFFE8B34B),
                                    radius = 3.dp.toPx(),
                                    center = Offset((0.12f + 0.76f * s.x) * size.width, (0.12f + 0.76f * s.y) * size.height)
                                )
                            }
                            val fox = PowerMenuLayouts.foxAnchor(layout.id)
                            drawCircle(
                                color = Color.White.copy(alpha = 0.85f),
                                radius = 2.dp.toPx(),
                                center = Offset((0.12f + 0.76f * fox.first) * size.width, (0.12f + 0.76f * fox.second) * size.height)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = layout.name,
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f)
                    )
                    if (isActive) {
                        Box(
                            modifier = Modifier
                                .background(currentTheme().accent, CircleShape)
                                .padding(horizontal = 8.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = tr(R.string.pmd_active),
                                color = Color.White,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
            }
            Spacer(modifier = Modifier.height(6.dp))
        }
        if (layoutPick != null) {
            TextButton(onClick = {
                layoutPick = null
                prefs.edit().remove("power_menu_layout").apply()
            }) {
                Text("Let the design choose the layout", color = currentTheme().accent)
            }
        }

        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = tr(R.string.pmd_footer),
            color = Color.Gray,
            fontSize = 11.sp
        )
        if (selectedId != null) {
            TextButton(onClick = { choose(null) }) {
                Text(tr(R.string.pmd_use_app), color = currentTheme().accent)
            }
        }
        Spacer(modifier = Modifier.height(24.dp))
    }
}
