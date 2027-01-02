package com.sovereign.app

import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.ui.res.stringResource
import com.sovereign.app.shizuku.Stage3Shizuku
import android.os.Build
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import android.view.MotionEvent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import kotlin.math.roundToInt
import android.content.Context
import android.net.Uri
import android.os.BatteryManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.os.Bundle
import androidx.lifecycle.lifecycleScope
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.Canvas
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button as M3Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card as M3Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.LinearProgressIndicator
import org.json.JSONArray
import org.json.JSONObject
import androidx.compose.material3.TextButton
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.foundation.border
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text as M3Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import android.graphics.BitmapFactory
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import android.content.Intent
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.compose.material3.IconButton
import androidx.compose.runtime.DisposableEffect
import java.util.Locale
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.runtime.mutableFloatStateOf

var sovereignAccent by mutableStateOf(Color(0xFFF97316))

enum class InterfaceStyle(val id: String) { CLASSIC("classic"), AURORA("aurora"), CITADEL("citadel"), CITADEL_SECURE_CODE("citadel_secure_code"), AWAKENED("awakened"), STANDARD("standard"), NIGHTWIRE("nightwire"), GREEN_TERMINAL("greenterminal"), CREST("crest"), TACTICAL("tactical"), NETRUNNER("netrunner"), SUNSET("sunset"), PRISM("prism"), DAYLIGHT("daylight"), NEWSPRINT("newsprint"), CLARITY("clarity"), CUSTOM("custom") }
data class SovereignThemeTokens(
    val id: String, val backgroundFill: Color?, val isGradientBackground: Boolean, val backgroundGradientColors: List<Color>,
    val cardFill: Color, val cardBorder: Color?, val cardRadius: androidx.compose.ui.unit.Dp, val accent: Color,
    val secondaryAccent: Color, val primaryButtonGradient: androidx.compose.ui.graphics.Brush?, val buttonText: Color,
    val headingText: Color, val bodyText: Color, val mutedText: Color, val navPill: Boolean, val overridesCustomBackground: Boolean,
    val isCutCorner: Boolean = false, val isNightwirePanel: Boolean = false, val bigType: Boolean = false
)
val ClassicTheme = SovereignThemeTokens("classic", null, false, emptyList(), Color(0xFF1A1A24), null, 12.dp, Color(0xFFF97316), Color(0xFFF97316), null, Color.White, Color(0xFFF97316), Color.White, Color.Gray, false, false, false)
val AuroraTheme = SovereignThemeTokens("aurora", null, true, listOf(Color(0xFF0D1030), Color(0xFF131A3A), Color(0xFF0A0E24)), Color.White.copy(alpha=0.055f), Color.White.copy(alpha=0.10f), 18.dp, Color(0xFF22D3EE), Color(0xFFA78BFA), androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(Color(0xFF22D3EE), Color(0xFFA78BFA))), Color(0xFF0B1026), Color(0xFFA5B4FC), Color(0xFFE0E7FF), Color(0xFFC7D2FE), true, true, false)
val CitadelTheme = SovereignThemeTokens("citadel", Color(0xFF0D0B09), false, emptyList(), Color(0xFF161310), Color(0xFF2A2417), 10.dp, Color(0xFFC9A227), Color(0xFFC9A227), null, Color.White, Color(0xFFF5EDD8), Color.White, Color(0xFFA5936A), false, true, false)
val SecureCodeTheme = SovereignThemeTokens("citadel_secure_code", Color(0xFF1A1A1D), false, emptyList(), Color(0xFF4E4E50), Color(0xFF74747A), 8.dp, Color(0xFF950740), Color(0xFF950740), null, Color.White, Color(0xFFF5F5F4), Color(0xFFF5F5F4), Color(0xFFA8A8AD), false, true, false)
val SecureCodeOledTheme = SovereignThemeTokens("citadel_secure_code", Color(0xFF101013), false, emptyList(), Color(0xFF232327), Color(0xFF3A3A3E), 8.dp, Color(0xFF66201A), Color(0xFF66201A), null, Color.White, Color(0xFFF5F5F4), Color(0xFFF5F5F4), Color(0xFFA8A8AD), false, true, false)
val AwakenedTheme = SovereignThemeTokens("awakened", null, true, listOf(Color(0xFF101B3D), Color(0xFF03040A)), Color(0xFF131E3D).copy(alpha = 0.85f), Color(0xFF60A5FA).copy(alpha = 0.35f), 14.dp, Color(0xFF38BDF8), Color(0xFFA78BFA), androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(Color(0xFF38BDF8), Color(0xFFA78BFA))), Color.White, Color(0xFF7DD3FC), Color(0xFFE0F2FE), Color(0xFF7D8DB0), false, true, true)
val StandardTheme = SovereignThemeTokens("standard", Color(0xFF121216), false, emptyList(), Color(0xFF1D1D23), Color(0xFF26262E), 16.dp, Color(0xFFFF7A1A), Color(0xFFFF7A1A), null, Color.White, Color(0xFFE8E6E3), Color(0xFFE8E6E3), Color(0xFF9A97A3), false, true, false)
val NightwireTheme = SovereignThemeTokens("nightwire", Color(0xFF05060A), false, emptyList(), Color(0xFF0B0E14).copy(alpha = 0.92f), Color(0xFF00F0FF).copy(alpha = 0.40f), 0.dp, Color(0xFFFF2A6D), Color(0xFF00F0FF), null, Color.White, Color(0xFFE8F6FF), Color(0xFFE8F6FF), Color(0xFF8FB8C4), false, true, false, true)
val GreenTerminalTheme = SovereignThemeTokens("greenterminal", Color(0xFF000000), false, emptyList(), Color(0xFF102217), Color(0xFF39714D), 0.dp, Color(0xFF14FB6D), Color(0xFF50DA8D), null, Color.Black, Color(0xFF14FB6D), Color(0xFFE8FFF2), Color(0xFF7FA88C), false, true, false, false)
val CrestTheme = SovereignThemeTokens("crest", null, true, listOf(Color(0xFF07090F), Color(0xFF0A0E18), Color(0xFF05070D)), Color(0xFF101319).copy(alpha = 0.92f), Color(0xFF8A7A52).copy(alpha = 0.55f), 10.dp, Color(0xFFD4AF37), Color(0xFF22D3EE), null, Color.White, Color(0xFFE9CF87), Color(0xFFF0E7D3), Color(0xFF8A7A52), false, true, false)
val TacticalTheme = SovereignThemeTokens("tactical", Color(0xFF000000), false, emptyList(), Color(0xFF160404), Color(0xFF5A1512), 2.dp, Color(0xFFFF3131), Color(0xFFFF6B6B), null, Color.White, Color(0xFFFFC9C9), Color(0xFFF3E2E2), Color(0xFFC0534F), false, true, false)
val NetrunnerTheme = SovereignThemeTokens("netrunner", Color(0xFF000000), false, emptyList(), Color(0xFF061014), Color(0xFF00E5FF).copy(alpha = 0.40f), 6.dp, Color(0xFFD8E021), Color(0xFF00E5FF), null, Color.Black, Color(0xFFD8E021), Color(0xFFE8F6FF), Color(0xFF5E8A99), false, true, false)
val SunsetTheme = SovereignThemeTokens("sunset", null, true, listOf(Color(0xFF0B0620), Color(0xFF140A2E), Color(0xFF07040F)), Color(0xFF1B1430).copy(alpha = 0.92f), Color(0xFFFF8A5C).copy(alpha = 0.35f), 18.dp, Color(0xFFFF7A59), Color(0xFFA855F7), null, Color.White, Color(0xFFFFC4A8), Color(0xFFF5EEFF), Color(0xFFB08FB8), true, true, false)
val PrismTheme = SovereignThemeTokens("prism", null, true, listOf(Color(0xFF020208), Color(0xFF050514), Color(0xFF02020A)), Color.White.copy(alpha = 0.05f), Color(0xFF22D3EE).copy(alpha = 0.35f), 16.dp, Color(0xFF22D3EE), Color(0xFFA855F7), null, Color.White, Color(0xFFCFFAFE), Color(0xFFE0F2FE), Color(0xFF7D8DB0), true, true, false)

val DaylightTheme = SovereignThemeTokens("daylight", Color(0xFFF5F0E8), false, emptyList(), Color(0xFFFFFFFF), Color(0xFFE2D9C8), 20.dp, Color(0xFFC2410C), Color(0xFF0F766E), null, Color.White, Color(0xFF9A3412), Color(0xFF292524), Color(0xFF78716C), true, true, false)

val NewsprintTheme = SovereignThemeTokens("newsprint", Color(0xFFFBF9F4), false, emptyList(), Color(0xFFFBF9F4), Color(0xFF1C1917), 0.dp, Color(0xFFC81E1E), Color(0xFF1C1917), null, Color.White, Color(0xFF1C1917), Color(0xFF292524), Color(0xFF78716C), false, true, false)

val ClarityTheme = SovereignThemeTokens("clarity", Color(0xFF000000), false, emptyList(), Color(0xFF0A0A0A), Color(0xFFFFFFFF), 0.dp, Color(0xFFFFD600), Color(0xFFFFFFFF), null, Color.Black, Color(0xFFFFD600), Color.White, Color(0xFFD9D9D9), true, true, false, false, true)

/**
 * This theme's card surface made fully opaque: translucent card fills
 * (Aurora and Prism sit near 5% alpha) are composited over the page
 * background they would actually be read against. Surfaces that must
 * never show what sits behind them - modal dialogs, the update
 * banner - use this instead of cardFill directly.
 */
fun SovereignThemeTokens.opaqueCardFill(): Color {
    if (cardFill.alpha >= 0.99f) return cardFill
    val bg = backgroundFill ?: backgroundGradientColors.lastOrNull()
        ?: backgroundGradientColors.firstOrNull() ?: Color(0xFF0B0E1A)
    val a = cardFill.alpha
    return Color(
        red = cardFill.red * a + bg.red * (1f - a),
        green = cardFill.green * a + bg.green * (1f - a),
        blue = cardFill.blue * a + bg.blue * (1f - a)
    )
}

var currentInterfaceStyle by mutableStateOf("classic")
var isOledProtect by mutableStateOf(false)
/**
 * The Material color scheme for the current Sovereign style, derived from
 * the style's own tokens. SovereignApp wraps its UI in a MaterialTheme
 * carrying this scheme so Material components that rely on default colors
 * (buttons, menus, text fields, switches, dialogs) follow the SELECTED
 * style instead of the stock boilerplate theme MainActivity installs -
 * that leak is what made Daylight render pale stock containers with
 * white text and dark default text on black cards.
 */
fun sovereignColorScheme(theme: SovereignThemeTokens): androidx.compose.material3.ColorScheme {
    val lightBase = theme.id == "daylight" || theme.id == "newsprint"
    val base = if (lightBase) androidx.compose.material3.lightColorScheme() else androidx.compose.material3.darkColorScheme()
    return base.copy(
        primary = theme.accent,
        onPrimary = theme.buttonText,
        primaryContainer = theme.accent,
        onPrimaryContainer = theme.buttonText,
        secondary = theme.secondaryAccent,
        onSecondary = theme.buttonText,
        background = theme.backgroundFill ?: base.background,
        onBackground = theme.bodyText,
        surface = theme.cardFill,
        onSurface = theme.bodyText,
        surfaceVariant = theme.cardFill,
        onSurfaceVariant = theme.mutedText,
        outline = theme.cardBorder ?: theme.mutedText
    )
}

fun currentTheme(): SovereignThemeTokens {
    val base = when (currentInterfaceStyle) {
        "aurora" -> AuroraTheme
        "citadel" -> CitadelTheme
        "citadel_secure_code" -> if (isOledProtect) SecureCodeOledTheme else SecureCodeTheme
        "awakened" -> AwakenedTheme
        "standard" -> StandardTheme
        "nightwire" -> NightwireTheme
        "greenterminal" -> GreenTerminalTheme
        "crest" -> CrestTheme
        "tactical" -> TacticalTheme
        "netrunner" -> NetrunnerTheme
        "sunset" -> SunsetTheme
        "prism" -> PrismTheme
        "daylight" -> DaylightTheme
        "newsprint" -> NewsprintTheme
        "clarity" -> ClarityTheme
        "custom" -> CustomUiStore.tokens
        else -> ClassicTheme.copy(accent = sovereignAccent, secondaryAccent = sovereignAccent, headingText = sovereignAccent)
    }
    return base.withReadableHeading()
}

/**
 * Titles are drawn in headingText, which custom packs and the Classic
 * accent picker both take straight from the accent color. A blue
 * accent on blue cards made every title vanish (founder's custom blue
 * pack, reported Dec 1). Guard: if the heading color sits too close
 * to the card surface it will be read on, swap in whichever of the
 * theme's own body text, white or black reads best against that
 * surface. Built-in styles pass untouched - their headings already
 * contrast - so this only fires where a title would be invisible.
 */
private fun SovereignThemeTokens.withReadableHeading(): SovereignThemeTokens {
    val bg = backgroundFill ?: backgroundGradientColors.firstOrNull() ?: Color(0xFF121218)
    val surface = if (cardFill.alpha >= 0.99f) cardFill else Color(
        red = cardFill.red * cardFill.alpha + bg.red * (1f - cardFill.alpha),
        green = cardFill.green * cardFill.alpha + bg.green * (1f - cardFill.alpha),
        blue = cardFill.blue * cardFill.alpha + bg.blue * (1f - cardFill.alpha)
    )
    fun contrast(a: Color, b: Color): Float {
        val la = a.luminance()
        val lb = b.luminance()
        return (maxOf(la, lb) + 0.05f) / (minOf(la, lb) + 0.05f)
    }
    if (contrast(headingText, surface) >= 3f) return this
    val best = listOf(bodyText, Color.White, Color.Black)
        .maxByOrNull { contrast(it, surface) } ?: bodyText
    return if (best == headingText) this else copy(headingText = best)
}

/** "#RRGGBB" for an opaque snapshot of this color. */
fun Color.toHexString(): String {
    val r = (red * 255).toInt().coerceIn(0, 255)
    val g = (green * 255).toInt().coerceIn(0, 255)
    val b = (blue * 255).toInt().coerceIn(0, 255)
    return "#%02X%02X%02X".format(r, g, b)
}

/**
 * A built-in style expressed as an editable UiPack, so the Custom UI
 * editor can start from any style Sovereign already ships. Translucent
 * card fills are composited over the style's background (packs store
 * opaque hex); gradient backgrounds contribute their first color.
 */
fun SovereignThemeTokens.toUiPack(styleName: String): UiPack {
    val bg = backgroundFill ?: backgroundGradientColors.firstOrNull() ?: Color(0xFF121218)
    val cardOpaque = if (cardFill.alpha >= 0.99f) {
        cardFill
    } else {
        Color(
            red = cardFill.red * cardFill.alpha + bg.red * (1f - cardFill.alpha),
            green = cardFill.green * cardFill.alpha + bg.green * (1f - cardFill.alpha),
            blue = cardFill.blue * cardFill.alpha + bg.blue * (1f - cardFill.alpha)
        )
    }
    return UiPack(
        name = "$styleName Remix",
        author = "Sovereign",
        background = bg.toHexString(),
        card = cardOpaque.toHexString(),
        accent = accent.toHexString(),
        secondary = secondaryAccent.toHexString(),
        text = bodyText.toHexString(),
        muted = mutedText.toHexString(),
        radiusDp = cardRadius.value.toInt(),
        navPill = navPill,
        serif = id == "newsprint"
    )
}

/** Every built-in style (except Custom itself) as an editor-ready pack. */
fun builtInStylePacks(): List<Pair<String, UiPack>> = listOf(
    "Classic" to ClassicTheme,
    "Aurora" to AuroraTheme,
    "Citadel" to CitadelTheme,
    "Citadel Secure Code" to SecureCodeTheme,
    "Awakened" to AwakenedTheme,
    "Standard" to StandardTheme,
    "Nightwire" to NightwireTheme,
    "Green Terminal" to GreenTerminalTheme,
    "Crest" to CrestTheme,
    "Tactical" to TacticalTheme,
    "Netrunner" to NetrunnerTheme,
    "Sunset" to SunsetTheme,
    "Prism" to PrismTheme,
    "Daylight" to DaylightTheme,
    "Newsprint" to NewsprintTheme,
    "Clarity" to ClarityTheme
).map { (name, tokens) -> name to tokens.toUiPack(name) }

@Composable
fun Card(modifier: Modifier = Modifier, shape: androidx.compose.ui.graphics.Shape = if (currentTheme().isCutCorner) CutCornerShape(currentTheme().cardRadius) else RoundedCornerShape(currentTheme().cardRadius), colors: androidx.compose.material3.CardColors = CardDefaults.cardColors(containerColor = currentTheme().cardFill), elevation: androidx.compose.material3.CardElevation = CardDefaults.cardElevation(), border: androidx.compose.foundation.BorderStroke? = currentTheme().cardBorder?.let { androidx.compose.foundation.BorderStroke(if (currentTheme().bigType) 2.dp else 1.dp, it) }, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    if (currentInterfaceStyle == "citadel_secure_code") {
        SecureCodeCard(modifier = modifier, contentPadding = PaddingValues(16.dp)) {
            Column {
                content()
            }
        }
    } else {
        val theme = currentTheme()
        val isClassicCard = colors == CardDefaults.cardColors(containerColor = Color(0xFF1A1A24)) || colors == CardDefaults.cardColors(containerColor = Color(0xFF1D1D23))
        val finalColors = if (isClassicCard) CardDefaults.cardColors(containerColor = theme.cardFill) else colors
        val defaultShape = if (isClassicCard) (if (theme.isCutCorner) CutCornerShape(theme.cardRadius) else RoundedCornerShape(theme.cardRadius)) else shape
        val finalShape = if (theme.isNightwirePanel) CutCornerShape(bottomEnd = 8.dp) else defaultShape

        if (theme.isNightwirePanel) {
            M3Card(
                modifier = modifier,
                shape = finalShape,
                colors = finalColors,
                elevation = elevation,
                border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF00F0FF).copy(alpha = 0.40f))
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .drawBehind {
                            drawLine(
                                color = Color(0xFFFF2A6D),
                                start = androidx.compose.ui.geometry.Offset(1.5.dp.toPx(), 0f),
                                end = androidx.compose.ui.geometry.Offset(1.5.dp.toPx(), size.height),
                                strokeWidth = 3.dp.toPx()
                            )
                        }
                        .padding(start = 4.dp)
                ) {
                    Column {
                        content()
                    }
                }
            }
        } else {
            M3Card(modifier = modifier, shape = finalShape, colors = finalColors, elevation = elevation, border = border, content = content)
        }
    }
}

@Composable
fun Button(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, shape: androidx.compose.ui.graphics.Shape = if (currentTheme().isCutCorner) CutCornerShape(14.dp) else androidx.compose.material3.ButtonDefaults.shape, colors: androidx.compose.material3.ButtonColors = androidx.compose.material3.ButtonDefaults.buttonColors(), elevation: androidx.compose.material3.ButtonElevation? = androidx.compose.material3.ButtonDefaults.buttonElevation(), border: androidx.compose.foundation.BorderStroke? = null, contentPadding: androidx.compose.foundation.layout.PaddingValues = androidx.compose.material3.ButtonDefaults.ContentPadding, interactionSource: androidx.compose.foundation.interaction.MutableInteractionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    val isPrimary = colors == androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = sovereignAccent, contentColor = Color.White) || colors == androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = Color(0xFFF97316), contentColor = Color.White) || colors == androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = sovereignAccent, disabledContainerColor = Color(0xFF2A2A35), contentColor = Color.White, disabledContentColor = Color.Gray) || colors == androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = Color(0xFFF97316), disabledContainerColor = Color(0xFF2A2A35), contentColor = Color.White, disabledContentColor = Color.Gray)
    val theme = currentTheme()
    val finalColors = if (isPrimary) {
        if (theme.primaryButtonGradient != null) androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = Color.Transparent, contentColor = theme.buttonText, disabledContainerColor = Color(0xFF2A2A35), disabledContentColor = Color.Gray)
        else androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = theme.accent, contentColor = theme.buttonText, disabledContainerColor = Color(0xFF2A2A35), disabledContentColor = Color.Gray)
    } else colors
    val finalMod = if (isPrimary && theme.primaryButtonGradient != null && enabled) modifier.background(theme.primaryButtonGradient, shape) else modifier
    M3Button(onClick, finalMod, enabled, shape, finalColors, elevation, border, contentPadding, interactionSource, content)
}

@Composable
fun Text(text: String, modifier: Modifier = Modifier, color: Color = Color.Unspecified, fontSize: androidx.compose.ui.unit.TextUnit = androidx.compose.ui.unit.TextUnit.Unspecified, fontStyle: androidx.compose.ui.text.font.FontStyle? = null, fontWeight: androidx.compose.ui.text.font.FontWeight? = null, fontFamily: androidx.compose.ui.text.font.FontFamily? = null, letterSpacing: androidx.compose.ui.unit.TextUnit = androidx.compose.ui.unit.TextUnit.Unspecified, textDecoration: androidx.compose.ui.text.style.TextDecoration? = null, textAlign: androidx.compose.ui.text.style.TextAlign? = null, lineHeight: androidx.compose.ui.unit.TextUnit = androidx.compose.ui.unit.TextUnit.Unspecified, overflow: androidx.compose.ui.text.style.TextOverflow = androidx.compose.ui.text.style.TextOverflow.Clip, softWrap: Boolean = true, maxLines: Int = Int.MAX_VALUE, minLines: Int = 1, onTextLayout: (androidx.compose.ui.text.TextLayoutResult) -> Unit = {}, style: androidx.compose.ui.text.TextStyle = androidx.compose.material3.LocalTextStyle.current) {
    val theme = currentTheme()
    val finalColor = when (color) {
        sovereignAccent -> theme.headingText
        Color.Gray, Color(0xFF9CA3AF) -> theme.mutedText
        Color.White -> theme.bodyText
        else -> color
    }
    val scaledFontSize = when {
        !theme.bigType -> fontSize
        fontSize.type == androidx.compose.ui.unit.TextUnitType.Sp -> fontSize * 1.3f
        style.fontSize.type == androidx.compose.ui.unit.TextUnitType.Sp -> style.fontSize * 1.3f
        else -> 20.sp
    }
    val scaledLineHeight = if (theme.bigType && lineHeight.type == androidx.compose.ui.unit.TextUnitType.Sp) lineHeight * 1.3f else lineHeight
    M3Text(text = text, modifier = modifier, color = finalColor, fontSize = scaledFontSize, fontStyle = fontStyle, fontWeight = fontWeight, fontFamily = fontFamily, letterSpacing = letterSpacing, textDecoration = textDecoration, textAlign = textAlign, lineHeight = scaledLineHeight, overflow = overflow, softWrap = softWrap, maxLines = maxLines, minLines = minLines, onTextLayout = onTextLayout, style = style)
}

fun loadBitmapFromUri(context: Context, uriString: String?): ImageBitmap? {
    if (uriString.isNullOrBlank()) return null
    return try {
        val uri = Uri.parse(uriString)
        context.contentResolver.openInputStream(uri)?.use { inputStream ->
            BitmapFactory.decodeStream(inputStream)?.asImageBitmap()
        }
    } catch (e: Exception) {
        null
    }
}

object RootShell {

    /**
     * Command execution, graduated (Phase 3 step 4 + Foxlink lane):
     * commands no longer spawn a `su` process from the app — under
     * SELinux an app can neither find nor execute one. They run through
     * SovereignSu, which asks sovereignd over its token-locked socket
     * to run them as root.
     *
     * When sovereignd cannot answer (unrooted phone, daemon down), the
     * command falls back to the Foxlink lane and runs as the adb shell
     * user — the shell tier: reads and shell-writable settings work,
     * root-only operations fail with the shell's own permission errors.
     * The lane only answers when a verified session is live (or a
     * reconnect from the paired endpoint succeeds); otherwise the
     * original daemon error stands. Public API and error-string
     * contract unchanged: failures still come back as "Error: <word>".
     *
     * Service-manager denial fallback: some binder services (deviceidle,
     * thermalservice, …) are looked up by name, and sovereignd's confined
     * SELinux domain lacks the service_manager { find } grant for them, so
     * `dumpsys <svc>` run as root comes back as "Can't find service: <svc>".
     * The Foxlink shell user HAS that find permission, so when the daemon
     * ran the command but produced that exact denial, retry on the shell
     * lane and take its answer when the lane itself succeeds. (The native
     * fix is to grant sovereignd the find; this keeps the read working on
     * any image, and on an unrooted phone the daemonError path already uses
     * the lane.)
     */

    // The servicemanager-denial signature dumpsys/cmd print when a named
    // binder lookup is refused. Scoped exactly so ordinary output never trips it.
    private const val SVC_DENIAL = "Can't find service:"

    private suspend fun laneRetry(command: String, rootOut: String): String {
        if (!rootOut.contains(SVC_DENIAL)) return rootOut
        val lane = FoxlinkLane.execute(command) ?: return rootOut
        return if (lane.exitCode == 0 && !lane.output.contains(SVC_DENIAL)) lane.output.trim()
        else rootOut
    }

    suspend fun execute(command: String): String = withContext(Dispatchers.IO) {
        val r = SovereignSu.execShell(command)
        if (r.daemonError != null) {
            // Daemon can't answer -> try a foreign provider's root (Magisk/
            // KernelSU/APatch) before dropping to the shell-tier Foxlink lane.
            val foreign = ForeignRoot.execute(command)
            if (foreign != null) {
                return@withContext if (foreign.exitCode != 0)
                    "Error: exit ${foreign.exitCode}: ${foreign.output.trim()}"
                else foreign.output.trim()
            }
            val lane = FoxlinkLane.execute(command)
            when {
                lane == null -> "Error: ${r.daemonError}"
                lane.exitCode != 0 -> "Error: exit ${lane.exitCode}: ${lane.output.trim()}"
                else -> lane.output.trim()
            }
        } else if (!r.ok) {
            // The daemon ran the command and it FAILED (nonzero exit,
            // signal, timeout). Until v54 this returned the stdout -
            // usually empty - so callers read failure as success.
            // Honor the contract: failures come back as "Error: ...",
            // with stderr kept in the string so existing contains()
            // checks ("No such file", "Permission denied") still match.
            val errText = r.stderrText.trim()
            if (errText.isNotEmpty()) "Error: exit ${r.exitCode ?: "signal"}: $errText"
            else "Error: exit ${r.exitCode ?: "signal"}"
        } else {
            laneRetry(command, r.stdoutText.trim())
        }
    }

    suspend fun executeWithErr(command: String): String = withContext(Dispatchers.IO) {
        val r = SovereignSu.execShell(command)
        if (r.daemonError != null) {
            val foreign = ForeignRoot.execute(command)
            if (foreign != null) {
                return@withContext if (foreign.exitCode != 0)
                    "Error: exit ${foreign.exitCode}: ${foreign.output.trim()}"
                else foreign.output.trim()
            }
            // The ADB shell protocol merges stderr into the lane output,
            // so the lane result already carries both streams.
            val lane = FoxlinkLane.execute(command)
            when {
                lane == null -> "Error: ${r.daemonError}"
                lane.exitCode != 0 -> "Error: exit ${lane.exitCode}: ${lane.output.trim()}"
                else -> lane.output.trim()
            }
        } else {
            val merged = listOf(r.stdoutText.trim(), r.stderrText.trim())
                .filter { it.isNotEmpty() }
                .joinToString(separator = "\n")
            if (!r.ok) {
                if (merged.isNotEmpty()) "Error: exit ${r.exitCode ?: "signal"}: $merged"
                else "Error: exit ${r.exitCode ?: "signal"}"
            } else {
                laneRetry(command, merged)
            }
        }
    }

    suspend fun isRooted(): Boolean = withContext(Dispatchers.IO) {
        SovereignSu.isRoot() || ForeignRoot.isRooted()
    }
}

/** True when the systemless hosts module is present. Blocking; call from IO. */
// Real CPU temperature: sysfs thermal zones are SELinux-blocked on this
// device, but the thermal HAL reports live sensor values through
// dumpsys thermalservice. CPU clusters are mType=0 in the HAL section;
// the honest single number is the hottest cluster. Null when unreadable.
// NOTE (2026-11-22, proven on-device): sovereignd's SELinux domain cannot
// find the thermalservice in the service manager ("Can't find service:
// thermalservice"), so this returns null until a future daemon policy
// grants the lookup. Callers show an honest dash, never a fake number.
suspend fun readCpuTempC(): Int? {
    val out = RootShell.execute("dumpsys thermalservice")
    if (out.isBlank() || out.startsWith("Error")) return null
    val hal = out.substringAfter("Current temperatures from HAL:", out)
    val re = Regex("""mValue=([0-9]+(?:\.[0-9]+)?),\s*mType=0,""")
    val temps = re.findAll(hal).mapNotNull { it.groupValues[1].toFloatOrNull() }.toList()
    return temps.maxOrNull()?.toInt()
}

/**
 * True when ad blocking has somewhere to write: Magisk's own hosts module, or
 * Sovereign's systemless hosts (turned on here when the root engine can run its
 * boot script; see SystemlessHosts.kt). Blocking; call from IO.
 */
suspend fun adBlockModuleExists(): Boolean = SystemlessHosts.adTarget() != null

private fun downloadAdBlockList(): java.io.File {
    // java.io.tmpdir is this app's own cache folder on Android: no storage permission needed.
    val tmp = java.io.File.createTempFile("adblock", ".hosts")
    val url = java.net.URL("https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts")
    val connection = url.openConnection() as java.net.HttpURLConnection
    connection.connectTimeout = 15000
    connection.readTimeout = 15000
    connection.inputStream.use { input -> tmp.outputStream().use { output -> input.copyTo(output) } }
    tmp.setReadable(true, false)
    return tmp
}

/**
 * Downloads the StevenBlack hosts list and puts it in place. Sovereign's
 * systemless hosts keeps the ROM's own entries and adds the list after them
 * (live at once); Magisk's hosts module gets the list as before. Blocking; call
 * from IO. Returns true on success.
 */
suspend fun installAdBlockHosts(): Boolean {
    return try {
        val target = SystemlessHosts.adTarget() ?: return false
        val tmp = downloadAdBlockList()
        try {
            if (target == "ours") {
                SystemlessHosts.writeAds(tmp.absolutePath)
            } else {
                val cp = RootShell.execute(
                    "mkdir -p ${HostsCore.MAGISK_MODULE}/system/etc && cp ${SovBind.q(tmp.absolutePath)} ${HostsCore.MAGISK_MODULE}/system/etc/hosts"
                )
                !cp.startsWith("Error")
            }
        } finally {
            tmp.delete()
        }
    } catch (e: Exception) {
        e.printStackTrace()
        false
    }
}

/**
 * Ad block off. Sovereign's systemless hosts goes back to exactly the ROM's own
 * entries; Magisk's hosts module gets the minimal localhost file as before.
 * Blocking; call from IO.
 */
suspend fun clearAdBlockHosts(): Boolean {
    return try {
        when (SystemlessHosts.adTarget()) {
            "ours" -> SystemlessHosts.clearAds()
            "module" -> {
                val cp = RootShell.execute(
                    "mkdir -p ${HostsCore.MAGISK_MODULE}/system/etc && printf '127.0.0.1 localhost\\n::1 ip6-localhost\\n' > ${HostsCore.MAGISK_MODULE}/system/etc/hosts && echo ok"
                )
                cp.trim().endsWith("ok")
            }
            else -> false
        }
    } catch (e: Exception) {
        false
    }
}

suspend fun applyChargeLimitToggle(context: Context, isOn: Boolean) {
    val prefs = context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE)
    ChargeLimit.set(context, if (isOn) prefs.getInt("charge_limit", 85) else 100)
}


fun getBatteryLevel(context: Context): Int {
    val batteryManager = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
    return batteryManager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
}

fun isCharging(context: Context): Boolean {
    val batteryManager = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
    return batteryManager.isCharging
}

fun getBatteryForecast(context: Context): String {
    val bm = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
    if (bm.isCharging) {
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            val ms = try { bm.computeChargeTimeRemaining() } catch (e: Exception) { -1L }
            if (ms > 0) {
                val totalMin = ms / 60000
                return tr(R.string.sv_h_m_to_full, totalMin / 60, totalMin % 60)
            }
        }
        val levelPct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val chargeUahC = bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
        val currentUaC = bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_AVERAGE)
        if (levelPct in 1..99 && chargeUahC > 0 && currentUaC > 10000) {
            val remainingUah = chargeUahC * (100 - levelPct) / levelPct
            val totalMin = remainingUah * 60 / currentUaC
            if (totalMin in 1..(60 * 24)) return tr(R.string.sv_h_m_to_full, totalMin / 60, totalMin % 60)
        }
        return tr(R.string.sai2_charging)
    }
    val sticky = context.registerReceiver(null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))
    val plugged = (sticky?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
    if (plugged) return tr(R.string.sv_on_charger_holding)
    val chargeUah = bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
    val currentUa = bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_AVERAGE)
    if (chargeUah <= 0 || currentUa == Long.MIN_VALUE) return "—"
    val drainUa = kotlin.math.abs(currentUa)
    if (drainUa < 10000) return "—"
    val totalMin = chargeUah * 60 / drainUa
    if (totalMin <= 0 || totalMin > 60 * 72) return "—"
    return "≈ ${totalMin / 60}h ${totalMin % 60}m left"
}

fun getChargingState(context: Context): Pair<String, Boolean> {
    val bm = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
    val sticky = context.registerReceiver(null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))
    val plugged = sticky?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
    if (plugged == 0) return "Unplugged" to false
    val status = sticky?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
    if (status == BatteryManager.BATTERY_STATUS_FULL) return "Fully charged" to true
    val currentUa = bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_AVERAGE)
    val flowingIn = status == BatteryManager.BATTERY_STATUS_CHARGING || currentUa > 50000
    if (!flowingIn) return "On charger · not charging" to false
    var watts: Double? = null
    if (android.os.Build.VERSION.SDK_INT >= 34) {
        val maxUa = sticky?.getIntExtra("max_charging_current", -1) ?: -1
        val maxUv = sticky?.getIntExtra("max_charging_voltage", -1) ?: -1
        if (maxUa > 0 && maxUv > 0) watts = maxUa.toDouble() * maxUv.toDouble() / 1_000_000_000_000.0
    }
    if (watts == null) {
        val voltageMv = sticky?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1) ?: -1
        if (voltageMv > 0 && currentUa > 50000) watts = voltageMv / 1000.0 * (currentUa / 1_000_000.0)
    }
    val w = watts
    return if (w != null) {
        val label = if (w >= 7.5) tr(R.string.sv_charging_rapidly) else tr(R.string.sv_charging_slowly)
        "$label · ~${w.roundToInt()}W" to true
    } else {
        "Charging" to true
    }
}

fun getFrozenState(context: Context): Triple<Int, Int, String> {
    val pm = context.packageManager
    var installed = 0
    var frozen = 0
    for (pkg in SAFE_BLOATWARE_LIST) {
        try {
            val info = pm.getApplicationInfo(pkg, 0)
            installed++
            if (!info.enabled) frozen++
        } catch (e: Exception) { }
    }
    val label = when {
        installed == 0 -> "No targets"
        frozen == installed -> "ON"
        frozen > 0 -> "Partial"
        else -> "OFF"
    }
    return Triple(frozen, installed, label)
}

// Round 6: ask the daemon. The app domain is refused the selinuxfs status
// read outright (proven on-device 2026-10-28: "getenforce: Couldn't get
// enforcing status: Permission denied"); sovereignd holds the Stage A.17
// grant, so getenforce goes through RootShell like every other status read.
suspend fun getSelinuxMode(): String {
    val res = RootShell.execute("getenforce")
    return if (res.isNotBlank() && !res.startsWith("Error")) {
        res.replaceFirstChar { it.uppercase() }
    } else {
        "Unknown"
    }
}

// Round 14: ids owned by sovereignd's Module Engine on this device.
// Populated by getInstalledModules(); the Modules screens route
// toggles for these ids through the engine, never the flag files
// of a foreign tree.
val sovereignEngineModuleIds = java.util.Collections.synchronizedSet(mutableSetOf<String>())

suspend fun getInstalledModules(): List<Pair<String, Boolean>> {
    try {
        if (!RootShell.isRooted()) return emptyList()
        val modules = mutableListOf<Pair<String, Boolean>>()
        // Module Engine first (SOVEREINED): the daemon ledger is the
        // truth for Sovereign's own modules. Foreign modules are
        // merged in below it — they keep working under their own
        // root and the engine never claims them.
        val engineModules = withContext(Dispatchers.IO) { ModuleEngine.list() }
        if (engineModules != null) {
            sovereignEngineModuleIds.clear()
            sovereignEngineModuleIds.addAll(engineModules.map { it.id })
            for (em in engineModules) {
                if (em.onDisk) modules.add(em.id to em.enabled)
            }
        }
        val listOutput = RootShell.execute("ls /data/adb/modules")
        if (listOutput.isBlank() || listOutput.startsWith("Error")) {
            return modules
        }
        val names = listOutput.lines().map { it.trim() }.filter { it.isNotEmpty() }
        for (name in names) {
            if (name in sovereignEngineModuleIds) continue
            val checkOutput = RootShell.execute("test ! -f /data/adb/modules/$name/disable && echo enabled || echo disabled")
            val isEnabled = checkOutput.trim() == "enabled"
            modules.add(name to isEnabled)
        }
        return modules
    } catch (e: Exception) {
        return emptyList()
    }
}

val SOVEREIGN_WORKER_URL = "https://sovereign-worker.foxthronelabs.workers.dev"

val SAFE_BLOATWARE_LIST = setOf(
    "com.google.android.apps.docs",
    "com.google.android.music",
    "com.google.android.videos",
    "com.android.chrome",
    "com.google.android.apps.photos",
    "com.google.android.youtube",
    "com.google.android.apps.maps",
    "com.google.android.apps.subscriptions.red",
    "com.google.android.feedback",
    "com.google.android.printservice.recommendation",
    "com.google.android.gm",
    "com.google.android.apps.tachyon",
    "com.google.android.talk",
    "com.google.android.partnersetup",
    "com.google.android.deskclock",
    "com.google.android.apps.wellbeing",
    "com.google.android.calendar",
    "com.google.android.contacts"
)

suspend fun fetchPatrons(): List<String>? = withContext(Dispatchers.IO) {
    try {
        val conn = java.net.URL("$SOVEREIGN_WORKER_URL/wall").openConnection()
                as java.net.HttpURLConnection
        conn.requestMethod = "GET"
        conn.connectTimeout = 10000
        conn.readTimeout = 10000
        if (conn.responseCode != 200) return@withContext null
        val json = org.json.JSONObject(conn.inputStream.bufferedReader().readText())
        conn.disconnect()
        val arr = json.optJSONArray("patrons") ?: return@withContext emptyList()
        val names = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            val n = arr.optString(i)
            if (n.isNotBlank()) names.add(n)
        }
        names
    } catch (e: Exception) {
        null
    }
}

fun saveWallCache(context: Context, names: List<String>) {
    try {
        val json = org.json.JSONObject()
        json.put("patrons", org.json.JSONArray(names))
        json.put("updatedAt", System.currentTimeMillis())
        java.io.File(context.filesDir, "wall.json").writeText(json.toString())
    } catch (e: Exception) { }
}

fun loadWallCache(context: Context): List<String>? {
    try {
        val f = java.io.File(context.filesDir, "wall.json")
        if (!f.exists()) return null
        val arr = org.json.JSONObject(f.readText()).optJSONArray("patrons") ?: return null
        val names = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            val n = arr.optString(i)
            if (n.isNotBlank()) names.add(n)
        }
        return names
    } catch (e: Exception) { return null }
}

suspend fun getCpuInfo(): Map<String, String> = withContext(Dispatchers.IO) {
    try {
        if (!RootShell.isRooted()) return@withContext emptyMap()
        val bigFreqStr = RootShell.execute("cat /sys/devices/system/cpu/cpu4/cpufreq/cpuinfo_max_freq")
        val littleFreqStr = RootShell.execute("cat /sys/devices/system/cpu/cpu0/cpufreq/cpuinfo_max_freq")
        val governor = RootShell.execute("cat /sys/devices/system/cpu/cpu4/cpufreq/scaling_governor")

        if (bigFreqStr.isBlank() || bigFreqStr.startsWith("Error") ||
            littleFreqStr.isBlank() || littleFreqStr.startsWith("Error") ||
            governor.isBlank() || governor.startsWith("Error")) {
            return@withContext emptyMap()
        }

        val bigKhz = bigFreqStr.trim().toLongOrNull() ?: return@withContext emptyMap()
        val littleKhz = littleFreqStr.trim().toLongOrNull() ?: return@withContext emptyMap()

        val bigGhz = String.format(java.util.Locale.US, "%.2f GHz", bigKhz / 1000000.0)
        val littleGhz = String.format(java.util.Locale.US, "%.2f GHz", littleKhz / 1000000.0)

        mapOf(
            "bigMax" to bigGhz,
            "littleMax" to littleGhz,
            "governor" to governor.trim()
        )
    } catch (e: Exception) {
        emptyMap()
    }
}

suspend fun checkForUpdates(): String {
    // The check runs against Sovereign's own ROM catalog (roms.json in the
    // sovereign-roms repo) - the same source the ROM Hub below lists from.
    // It used to scrape Google's factory-images page; when that page's
    // markup shifted, the scrape found nothing and reported "Check failed"
    // on phones that were fully up to date. "Check failed" now means the
    // catalog itself could not be reached.
    val roms = RomRepositoryClient.fetchRomsForDevice(android.os.Build.DEVICE)
    if (roms.isEmpty()) return tr(R.string.vh_check_failed)
    fun buildKey(build: String): Pair<Long, Long> {
        // Pixel build IDs carry their release date: CP4A.261105.040.A1
        // -> (261105, 40). Compare date first, then the increment.
        val m = Regex("""^[A-Z0-9]{4}\.(\d{6})\.(\d{3})""").find(build.uppercase())
        return if (m != null) {
            (m.groupValues[1].toLongOrNull() ?: 0L) to (m.groupValues[2].toLongOrNull() ?: 0L)
        } else {
            0L to 0L
        }
    }
    val currentKey = buildKey(android.os.Build.ID)
    val hasNewer = roms.any { rom ->
        val k = buildKey(rom.build)
        k.first > currentKey.first || (k.first == currentKey.first && k.second > currentKey.second)
    }
    return if (hasNewer) "Update available" else "Up to date"
}

/**
 * Opens the running ROM's own updater. Android's system-update action is
 * what custom ROMs (LineageOS Updater and its forks) answer; the LineageOS
 * Updater app is tried by package next, then the general Settings screen.
 */
fun openRomUpdater(context: Context, rom: RomDetect.Rom) {
    val attempts = listOf(
        { Intent("android.settings.SYSTEM_UPDATE_SETTINGS") },
        { context.packageManager.getLaunchIntentForPackage("org.lineageos.updater") },
        { Intent(android.provider.Settings.ACTION_SETTINGS) },
    )
    for (make in attempts) {
        val intent = make() ?: continue
        try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        } catch (_: Exception) {
        }
    }
    android.widget.Toast.makeText(context, tr(R.string.rom_updater_not_found, rom.name), android.widget.Toast.LENGTH_LONG).show()
}

suspend fun detectCustomRom(): RomDetect.Rom? = withContext(Dispatchers.IO) {
    RomDetect.detectRunning()
}

fun appSignerFingerprint(context: Context): String {
    return try {
        val pm = context.packageManager
        val certBytes: ByteArray? = if (android.os.Build.VERSION.SDK_INT >= 28) {
            val pi = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            pi.signingInfo?.apkContentsSigners?.firstOrNull()?.toByteArray()
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES).signatures?.firstOrNull()?.toByteArray()
        }
        if (certBytes == null) {
            "Unavailable"
        } else {
            java.security.MessageDigest.getInstance("SHA-256").digest(certBytes)
                .joinToString(":") { b -> "%02X".format(b) }
        }
    } catch (e: Exception) {
        "Unavailable"
    }
}

fun formatCompactCount(count: Int): String {
    return when {
        count < 0 -> "0"
        count < 1000 -> count.toString()
        count < 1000000 -> {
            val k = count / 1000.0
            if (count % 1000 == 0) {
                "${count / 1000}K"
            } else {
                String.format(java.util.Locale.US, "%.1fK", k)
            }
        }
        else -> {
            val m = count / 1000000.0
            if (count % 1000000 == 0) {
                "${count / 1000000}M"
            } else {
                String.format(java.util.Locale.US, "%.1fM", m)
            }
        }
    }
}

data class CommunityStats(
    val stars: Int,
    val downloads: Int,
    val contributors: Int
)

fun getCachedCommunityStats(context: Context): CommunityStats? {
    val prefs = context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE)
    if (!prefs.getBoolean("community_has_cache", false)) return null
    return CommunityStats(
        stars = prefs.getInt("community_stars", 0),
        downloads = prefs.getInt("community_downloads", 0),
        contributors = prefs.getInt("community_contributors", 0)
    )
}

suspend fun fetchCommunityStats(context: Context): CommunityStats? = withContext(Dispatchers.IO) {
    try {
        val repos = listOf(
            "FoxThroneLabs/sovereign",
            "FoxThroneLabs/sovereign-releases"
        )

        var totalStars = 0
        var totalDownloads = 0
        val uniqueContributors = mutableSetOf<String>()

        for (repo in repos) {
            try {
                val url = java.net.URL("https://api.github.com/repos/$repo")
                val conn = url.openConnection() as java.net.HttpURLConnection
                conn.requestMethod = "GET"
                conn.setRequestProperty("User-Agent", "SovereignApp")
                conn.connectTimeout = 8000
                conn.readTimeout = 8000

                if (conn.responseCode == 200) {
                    val body = conn.inputStream.bufferedReader().readText()
                    val json = org.json.JSONObject(body)
                    totalStars += json.optInt("stargazers_count", 0)
                }
                conn.disconnect()
            } catch (e: Exception) {}

            try {
                val url = java.net.URL("https://api.github.com/repos/$repo/releases?per_page=100")
                val conn = url.openConnection() as java.net.HttpURLConnection
                conn.requestMethod = "GET"
                conn.setRequestProperty("User-Agent", "SovereignApp")
                conn.connectTimeout = 8000
                conn.readTimeout = 8000

                if (conn.responseCode == 200) {
                    val body = conn.inputStream.bufferedReader().readText()
                    val releases = org.json.JSONArray(body)
                    for (i in 0 until releases.length()) {
                        val release = releases.optJSONObject(i) ?: continue
                        val assets = release.optJSONArray("assets") ?: continue
                        for (j in 0 until assets.length()) {
                            val asset = assets.optJSONObject(j) ?: continue
                            totalDownloads += asset.optInt("download_count", 0)
                        }
                    }
                }
                conn.disconnect()
            } catch (e: Exception) {}

            try {
                val url = java.net.URL("https://api.github.com/repos/$repo/contributors?per_page=100")
                val conn = url.openConnection() as java.net.HttpURLConnection
                conn.requestMethod = "GET"
                conn.setRequestProperty("User-Agent", "SovereignApp")
                conn.connectTimeout = 8000
                conn.readTimeout = 8000

                if (conn.responseCode == 200) {
                    val body = conn.inputStream.bufferedReader().readText()
                    val contributors = org.json.JSONArray(body)
                    for (i in 0 until contributors.length()) {
                        val contrib = contributors.optJSONObject(i) ?: continue
                        val login = contrib.optString("login")
                        if (login.isNotBlank()) {
                            uniqueContributors.add(login)
                        }
                    }
                }
                conn.disconnect()
            } catch (e: Exception) {}
        }

        val stats = CommunityStats(
            stars = totalStars,
            downloads = totalDownloads,
            contributors = uniqueContributors.size
        )

        val prefs = context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE)
        prefs.edit()
            .putInt("community_stars", stats.stars)
            .putInt("community_downloads", stats.downloads)
            .putInt("community_contributors", stats.contributors)
            .putBoolean("community_has_cache", true)
            .putLong("community_last_fetch", System.currentTimeMillis())
            .apply()

        stats
    } catch (e: Exception) {
        null
    }
}

object CrashReporter {
    private const val MAX_REPORTS = 5

    fun getInstallId(context: Context): String {
        val prefs = context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE)
        var installId = prefs.getString("install_id", null)
        if (installId.isNullOrBlank()) {
            installId = java.util.UUID.randomUUID().toString()
            prefs.edit().putString("install_id", installId).apply()
        }
        return installId
    }

    fun scrubStack(stack: String): String {
        var result = stack
        // 1. API Keys / Tokens
        result = result.replace(Regex("sk-[a-zA-Z0-9_-]{16,}"), "<redacted_key>")
        result = result.replace(Regex("AIza[a-zA-Z0-9_-]{16,}"), "<redacted_key>")
        result = result.replace(Regex("Bearer\\s+[a-zA-Z0-9_.-]+"), "Bearer <redacted_token>")
        result = result.replace(Regex("[a-fA-F0-9]{32,}"), "<redacted_token>")
        result = result.replace(Regex("[a-zA-Z0-9+/=]{40,}"), "<redacted_token>")
        // 2. Paths
        result = result.replace(Regex("/data/user/[^\\s:<\"]+"), "<path>")
        result = result.replace(Regex("/storage/[^\\s:<\"]+"), "<path>")
        // 3. Email addresses
        result = result.replace(Regex("[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\\.[a-zA-Z]{2,}"), "<email>")
        return if (result.length > 6000) result.substring(0, 6000) else result
    }

    fun installHandler(context: Context) {
        val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
        if (defaultHandler is SovereignUncaughtExceptionHandler) return

        Thread.setDefaultUncaughtExceptionHandler(
            SovereignUncaughtExceptionHandler(context.applicationContext, defaultHandler)
        )
    }

    private class SovereignUncaughtExceptionHandler(
        private val context: Context,
        private val defaultHandler: Thread.UncaughtExceptionHandler?
    ) : Thread.UncaughtExceptionHandler {
        override fun uncaughtException(thread: Thread, throwable: Throwable) {
            try {
                val sw = java.io.StringWriter()
                val pw = java.io.PrintWriter(sw)
                throwable.printStackTrace(pw)
                val rawStack = sw.toString()
                val scrubbedStack = scrubStack(rawStack)

                saveCrashReportSync(context, "crash", scrubbedStack)
            } catch (e: Exception) {
                // Ignore errors during crash saving
            } finally {
                defaultHandler?.uncaughtException(thread, throwable)
            }
        }
    }

    fun saveCrashReportSync(context: Context, type: String, stack: String): java.io.File {
        val dir = java.io.File(context.filesDir, "crash-reports")
        if (!dir.exists()) {
            dir.mkdirs()
        }

        val json = JSONObject().apply {
            put("type", type)
            put("installId", getInstallId(context))
            put("appVersion", "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            put("android", "${android.os.Build.VERSION.SDK_INT} (${android.os.Build.VERSION.RELEASE})")
            put("device", android.os.Build.DEVICE)
            put("time", System.currentTimeMillis())
            put("stack", stack)
        }

        val reportFile = java.io.File(dir, "report_${System.currentTimeMillis()}_${java.util.UUID.randomUUID().toString().take(8)}.json")
        reportFile.writeText(json.toString(), Charsets.UTF_8)

        enforceQueueLimit(dir)

        return reportFile
    }

    private fun enforceQueueLimit(dir: java.io.File) {
        val files = dir.listFiles { _, name -> name.endsWith(".json") }?.sortedBy { it.lastModified() } ?: return
        if (files.size > MAX_REPORTS) {
            val toDeleteCount = files.size - MAX_REPORTS
            for (i in 0 until toDeleteCount) {
                files[i].delete()
            }
        }
    }

    fun getQueuedReports(context: Context): List<java.io.File> {
        val dir = java.io.File(context.filesDir, "crash-reports")
        if (!dir.exists()) return emptyList()
        return dir.listFiles { _, name -> name.endsWith(".json") }?.sortedBy { it.lastModified() } ?: emptyList()
    }

    fun deleteAllQueuedReports(context: Context) {
        val reports = getQueuedReports(context)
        reports.forEach { it.delete() }
    }

    suspend fun sendReport(jsonContent: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val url = java.net.URL("$SOVEREIGN_WORKER_URL/crash")
            val conn = url.openConnection() as java.net.HttpURLConnection
            conn.requestMethod = "POST"
            conn.setRequestProperty("Content-Type", "application/json")
            conn.connectTimeout = 10000
            conn.readTimeout = 10000
            conn.doOutput = true

            conn.outputStream.use { os ->
                os.write(jsonContent.toByteArray(Charsets.UTF_8))
            }

            val code = conn.responseCode
            conn.disconnect()
            code in 200..299
        } catch (e: Exception) {
            false
        }
    }

    suspend fun sendAllQueuedReports(context: Context) = withContext(Dispatchers.IO) {
        val reports = getQueuedReports(context)
        reports.forEach { file ->
            try {
                val jsonStr = file.readText(Charsets.UTF_8)
                val success = sendReport(jsonStr)
                if (success) {
                    file.delete()
                }
            } catch (e: Exception) {
                // Keep file queued for next launch on failure
            }
        }
    }
}

class MainActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) {
        // Locale first, then auto-translation for languages we don't ship.
        val wrapped = AutoTranslate.wrap(LocaleHelper.wrap(newBase))
        L10n.set(wrapped)   // tr() follows the in-app language choice
        super.attachBaseContext(wrapped)
    }

    var uiVisible by mutableStateOf(true)
    var lastTouchMs = System.currentTimeMillis()
    var windowHasFocus by mutableStateOf(true)

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        windowHasFocus = hasFocus
        if (hasFocus) {
            lastTouchMs = System.currentTimeMillis()
        }
    }

    override fun dispatchTouchEvent(ev: MotionEvent?): Boolean {
        if (ev?.action == MotionEvent.ACTION_DOWN) {
            lastTouchMs = System.currentTimeMillis()
            uiVisible = true
        }
        return super.dispatchTouchEvent(ev)
    }

    private var grantPollJob: kotlinx.coroutines.Job? = null

    override fun onResume() {
        super.onResume()
        grantPollJob?.cancel()
        grantPollJob = lifecycleScope.launch(Dispatchers.IO) {
            try {
                val pending = SovereignSu.pendingGrants()
                if (pending.isNotEmpty()) {
                    val oldest = pending.maxByOrNull { it.ageSecs }!!
                    withContext(Dispatchers.Main) {
                        val intent = Intent(this@MainActivity, GrantPromptActivity::class.java).apply {
                            putExtra("sovereign_grant_id", oldest.id)
                        }
                        startActivity(intent)
                    }
                }
            } catch (e: Exception) {
                // ignore
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        CrashReporter.installHandler(applicationContext)
        super.onCreate(savedInstanceState)
        AppSettings.leftovers(this)
        loadSavedLook(applicationContext)
        val prefs = getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE)
        if (getSharedPreferences("sovereign_prefs", MODE_PRIVATE).getBoolean("sage_alerts_enabled", true)) {
            SageAlerts.schedule(applicationContext)
        }
        StorageForecast.schedule(applicationContext)
        StorageForecast.recordSnapshot(applicationContext)
        if (ModuleUpdates.notifyOn(applicationContext)) ModuleUpdates.schedule(applicationContext)
        if (savedInstanceState == null) lifecycleScope.launch { PrivateDns.finishInterrupted(applicationContext) }
        captureWidgetIntent(intent)
        Stage3Shizuku.onAppLaunch(applicationContext)
        // Arm the Magisk su-request watcher on launch (no-op off the Magisk
        // backend). Also re-armed at boot by SuAccessReceiver, so the user never
        // has to open a particular screen for apps to get the root prompt.
        SuAccess.ensureSetup(applicationContext)
        // Bootloop Guard for whichever engine runs this phone: installs the boot
        // script guard on KernelSU/APatch, refreshes the Magisk snapshot.
        EngineBootGuard.refreshInBackground(applicationContext)
        isOledProtect = prefs.getBoolean("oled_protect", false)
        enableEdgeToEdge()
        captureOtpAuthIntent(intent)
        setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, baseDensity.fontScale * CustomUiStore.textScale)
            ) {
                FoxVolumeSync(remember { PowerMenuPresets.chosen(this)?.id })
                SovereignIslandSync()
                SovereignApp()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        captureOtpAuthIntent(intent)
        captureWidgetIntent(intent)
    }

    // Home-screen widgets (Nov 30, 2026): a widget tap lands here with a
    // target extra; raise the matching flag and SovereignApp / the Boost
    // Sage card act on it.
    private fun captureWidgetIntent(intent: Intent?) {
        when (intent?.getStringExtra("sovereign_widget_target")) {
            "vault" -> WidgetLaunch.vaultRequested = true
            "sage" -> WidgetLaunch.sageRequested = true
        }
        // Bootloop recovery notification tap -> jump to the Throne tab, where
        // the RescueRecoveryCard offers the Re-enable button.
        if (intent?.getStringExtra("sovereign_open") == "recovery") {
            TabMemory.toTop(this, "throne")   // the card is the first thing there
            RecoveryLaunch.requested = true
        }
    }

    // Native-camera door: an otpauth:// link (the user scanned a 2FA QR
    // code with the phone's own camera app and picked Sovereign) is
    // parked in OtpAuthInbox; SovereignApp opens the Vault and VaultHost
    // consumes the link after unlock. Nothing is parsed or stored here.
    private fun captureOtpAuthIntent(intent: Intent?) {
        val data = intent?.data ?: return
        if (data.scheme == "otpauth") {
            OtpAuthInbox.pending = data.toString()
            OtpAuthInbox.openRequested = true
        }
    }
}

object TabJumperGate {
    var hidden by mutableStateOf(false)
}

// ---- Beta expiry lock (Beta Round One, expiry policy option b) ----
// A beta build locks its toolkit when the tester's period ends: the earlier
// of first launch + 30 days or the round hard cap. Settings and the Vault
// stay reachable so the tester keeps their data; the toolkit turns off.
// Public builds never lock. Revocation plugs into this same state later.
private const val BETA_PERIOD_MS = 30L * 24 * 60 * 60 * 1000
private const val BETA_ROUND_HARD_CAP_MS = 1799729999000L // Jan 11, 2027 23:59:59 EST

data class BetaLockState(val isBeta: Boolean, val endMs: Long, val locked: Boolean, val daysLeft: Int)

fun computeBetaLockState(prefs: android.content.SharedPreferences): BetaLockState {
    if (BuildConfig.CHANNEL != "beta") return BetaLockState(false, 0L, false, 0)
    val now = System.currentTimeMillis()
    var first = prefs.getLong("beta_first_launch_ms", 0L)
    if (first == 0L) {
        first = now
        prefs.edit().putLong("beta_first_launch_ms", first).apply()
    }
    val end = minOf(first + BETA_PERIOD_MS, BETA_ROUND_HARD_CAP_MS)
    val daysLeft = if (end > now) ((end - now) / 86400000L).toInt() else 0
    return BetaLockState(true, end, now >= end, daysLeft)
}

fun betaEndDateText(endMs: Long): String =
    localDateFormat("yMMMd").format(java.util.Date(endMs))

@Composable
fun BetaEndedScreen(endMs: Long, onOpenSettings: () -> Unit, onOpenVault: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(text = stringResource(R.string.str_5), fontSize = 48.sp)
        Spacer(modifier = Modifier.height(16.dp))
        Text(text = stringResource(R.string.beta_period_ended), color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = tr(R.string.sv_this_beta_build_stopped_working_on, betaEndDateText(endMs)),
            color = Color.Gray,
            fontSize = 14.sp,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(24.dp))
        Button(
            onClick = onOpenSettings,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFF97316), contentColor = Color.White),
            shape = RoundedCornerShape(8.dp)
        ) {
            Text(text = stringResource(R.string.open_settings), fontWeight = FontWeight.Bold)
        }
        Spacer(modifier = Modifier.height(12.dp))
        Button(
            onClick = onOpenVault,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A35), contentColor = Color.White),
            shape = RoundedCornerShape(8.dp)
        ) {
            Text(text = stringResource(R.string.open_vault), fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
fun BetaLockedShell(
    tabs: List<Pair<String, String>>,
    selectedTab: Int,
    onSelectTab: (Int) -> Unit,
    endMs: Long,
    onOpenVault: () -> Unit,
    onWallpaperChanged: () -> Unit
) {
    Scaffold(
        containerColor = Color.Transparent,
        bottomBar = {
            Row(
                modifier = Modifier.fillMaxWidth().height(64.dp).background(Color(0xFF121218)).padding(horizontal = 4.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                tabs.forEachIndexed { index, (title, icon) ->
                    Column(
                        modifier = Modifier.weight(1f).fillMaxHeight().clickable { onSelectTab(index) },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Box(
                            modifier = Modifier.size(28.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(text = icon, fontSize = 20.sp)
                        }
                        FitText(
                            text = title,
                            modifier = Modifier.padding(horizontal = 1.5.dp),
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false,
                            color = if (index == selectedTab) Color(0xFFF97316) else Color.Gray
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            if (selectedTab == 6) {
                SovereignSettings(onWallpaperChanged = onWallpaperChanged)
            } else {
                BetaEndedScreen(
                    endMs = endMs,
                    onOpenSettings = { onSelectTab(6) },
                    onOpenVault = onOpenVault
                )
            }
        }
    }
}

@Composable
fun SovereignApp() {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE) }

    var queuedReports by remember { mutableStateOf(CrashReporter.getQueuedReports(context)) }
    var showCrashDialog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        if (queuedReports.isNotEmpty()) {
            val crashMode = prefs.getString("crash_mode", "ask") ?: "ask"
            if (crashMode == "always") {
                withContext(Dispatchers.IO) {
                    CrashReporter.sendAllQueuedReports(context)
                }
                queuedReports = CrashReporter.getQueuedReports(context)
            } else {
                showCrashDialog = true
            }
        }
    }

    LaunchedEffect(Unit) {
        val oldGlobal = prefs.getString("custom_wallpaper_uri", null)
        if (!prefs.contains("custom_wallpaper_uri_classic") && !oldGlobal.isNullOrBlank()) {
            prefs.edit().putString("custom_wallpaper_uri_classic", oldGlobal).apply()
        }
    }

    fun getStyleWallpaperUri(styleId: String = currentInterfaceStyle): String? {
        return prefs.getString("custom_wallpaper_uri_$styleId", null)
    }

    var wallpaperUriStr by remember { mutableStateOf(getStyleWallpaperUri()) }

    LaunchedEffect(currentInterfaceStyle) {
        wallpaperUriStr = getStyleWallpaperUri(currentInterfaceStyle)
    }

    var bgColorHex by remember { mutableStateOf(prefs.getString("app_bg_color_hex", null)) }
    // Reopens on the tab you were last on (TabMemory), also after Sovereign was closed.
    var selectedTab by rememberSaveable { mutableStateOf(TabMemory.lastTab(context, "main", 8)) }
    var standardSelectedTab by rememberSaveable { mutableStateOf(TabMemory.lastTab(context, "standard", 6)) }
    LaunchedEffect(selectedTab) { TabMemory.saveTab(context, "main", selectedTab) }
    LaunchedEffect(standardSelectedTab) { TabMemory.saveTab(context, "standard", standardSelectedTab) }
    val tabs = listOf(
        stringResource(R.string.nav_home) to "🏠",
        stringResource(R.string.nav_boost) to "⚡",
        stringResource(R.string.nav_modules) to "📦",
        stringResource(R.string.nav_throne) to "👑",
        stringResource(R.string.nav_spirit) to "✨",
        stringResource(R.string.nav_tools) to "🔧",
        stringResource(R.string.nav_settings) to "⚙️",
        stringResource(R.string.nav_tweaks) to "🛠️",
        stringResource(R.string.nav_designs) to "🎨"
    )

    val wallpaperBitmap = remember(wallpaperUriStr) {
        loadBitmapFromUri(context, wallpaperUriStr)
    }

    val bgColor = remember(bgColorHex) {
        if (!bgColorHex.isNullOrBlank()) {
            try { Color(android.graphics.Color.parseColor(bgColorHex)) } catch (e: Exception) { Color(0xFF121218) }
        } else {
            Color(0xFF121218)
        }
    }

    val activity = context as? MainActivity
    var fallbackUiVisible by remember { mutableStateOf(true) }
    var fallbackLastTouch by remember { mutableStateOf(System.currentTimeMillis()) }

    var isAwakenedRootGood by remember { mutableStateOf(false) }
    LaunchedEffect(currentInterfaceStyle) {
        if (currentInterfaceStyle == "awakened") {
            isAwakenedRootGood = RootShell.isRooted()
        }
    }

    val uiVisible = activity?.uiVisible ?: fallbackUiVisible
    val idleContentAlpha by animateFloatAsState(targetValue = if (uiVisible) 1f else 0f, animationSpec = tween(300), label = "idleContentFade")

    if (showCrashDialog && queuedReports.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = {
                showCrashDialog = false
            },
            title = {
                Text(
                    text = stringResource(R.string.sovereign_crashed),
                    color = Color.White,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = stringResource(R.string.a_crash_report_is_ready_it_contains_the_error_s),
                    color = Color.Gray,
                    fontSize = 14.sp
                )
            },
            containerColor = currentTheme().cardFill,
            confirmButton = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        TextButton(
                            onClick = {
                                showCrashDialog = false
                                coroutineScope.launch {
                                    CrashReporter.deleteAllQueuedReports(context)
                                    queuedReports = emptyList()
                                }
                            }
                        ) {
                            Text(stringResource(R.string.don_t_send), color = Color.Gray)
                        }
                        TextButton(
                            onClick = {
                                showCrashDialog = false
                                coroutineScope.launch {
                                    CrashReporter.sendAllQueuedReports(context)
                                    queuedReports = CrashReporter.getQueuedReports(context)
                                }
                            }
                        ) {
                            Text(stringResource(R.string.send_report), color = sovereignAccent, fontWeight = FontWeight.Bold)
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(
                            onClick = {
                                showCrashDialog = false
                                prefs.edit().putString("crash_mode", "always").apply()
                                coroutineScope.launch {
                                    CrashReporter.sendAllQueuedReports(context)
                                    queuedReports = CrashReporter.getQueuedReports(context)
                                }
                            }
                        ) {
                            Text(stringResource(R.string.always_send), color = sovereignAccent, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        )
    }

    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(500)
            val prefsLocal = context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE)
            val idleEnabled = prefsLocal.getBoolean("idle_view_enabled", true)
            val timeoutSeconds = prefsLocal.getInt("idle_timeout_seconds", 15)
            val timeoutMs = timeoutSeconds * 1000L
            val currentActivity = context as? MainActivity
            val hasFocus = currentActivity?.windowHasFocus ?: true
            if (!idleEnabled) {
                if (currentActivity != null) {
                    currentActivity.uiVisible = true
                } else {
                    fallbackUiVisible = true
                }
            } else {
                val touchTime = currentActivity?.lastTouchMs ?: fallbackLastTouch
                if (hasFocus && (System.currentTimeMillis() - touchTime > timeoutMs)) {
                    if (currentActivity != null) {
                        currentActivity.uiVisible = false
                    } else {
                        fallbackUiVisible = false
                    }
                }
            }
        }
    }

    var isVaultOpen by remember { mutableStateOf(false) }

    var betaLockState by remember { mutableStateOf(computeBetaLockState(prefs)) }

    // Re-evaluate the beta lock on every resume - a session left open
    // across the end date used to stay unlocked until the process died.
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                betaLockState = computeBetaLockState(prefs)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Native-camera door: MainActivity raises openRequested when an
    // otpauth link arrives; open the Vault so VaultHost can consume it.
    LaunchedEffect(OtpAuthInbox.openRequested) {
        if (OtpAuthInbox.openRequested) {
            isVaultOpen = true
            OtpAuthInbox.openRequested = false
        }
    }

    // Widget door: the Vault widget asks for the Vault directly.
    LaunchedEffect(WidgetLaunch.vaultRequested) {
        if (WidgetLaunch.vaultRequested) {
            isVaultOpen = true
            WidgetLaunch.vaultRequested = false
        }
    }

    // Widget door: the Sage widget routes to the Boost tab; the Sage
    // card there sees the flag and opens the dialog.
    LaunchedEffect(WidgetLaunch.sageRequested) {
        if (WidgetLaunch.sageRequested) {
            selectedTab = 1
        }
    }

    // Recovery door: tapping the bootloop notification routes to the Throne
    // tab (index 3), where RescueRecoveryCard shows the Re-enable button.
    LaunchedEffect(RecoveryLaunch.requested) {
        if (RecoveryLaunch.requested) {
            selectedTab = 3
            RecoveryLaunch.requested = false
        }
    }

    // Tweaks' power menu card on stock ROMs: the setup is in Throne.
    LaunchedEffect(PowerMenuLaunch.requested) {
        if (PowerMenuLaunch.requested) {
            if (currentInterfaceStyle == "standard") standardSelectedTab = 2 else selectedTab = 3
            PowerMenuLaunch.requested = false
        }
    }

    androidx.compose.material3.MaterialTheme(colorScheme = sovereignColorScheme(currentTheme())) {
    if (isVaultOpen) {
        Box(modifier = Modifier.fillMaxSize()) {
            val theme = currentTheme()

            // Layer 1: Base Fill
            Box(modifier = Modifier.fillMaxSize().background(if (theme.overridesCustomBackground && theme.backgroundFill != null) theme.backgroundFill else bgColor))

            if (theme.isNightwirePanel) {
                androidx.compose.foundation.Canvas(modifier = Modifier.fillMaxSize()) {
                    val strokeWidth = 1.dp.toPx()
                    val spacing = 4.dp.toPx()
                    val scanlineColor = Color(0xFF00F0FF).copy(alpha = 0.04f)
                    var y = 0f
                    while (y < size.height) {
                        drawLine(
                            color = scanlineColor,
                            start = Offset(0f, y),
                            end = Offset(size.width, y),
                            strokeWidth = strokeWidth
                        )
                        y += spacing
                    }
                }
            }

            // Layer 2: Wallpaper Image (same as main scaffold, alpha 0.35f)
            if (wallpaperBitmap != null) {
                Image(
                    bitmap = wallpaperBitmap,
                    contentDescription = tr(R.string.sv_background_wallpaper),
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                    alpha = 0.35f
                )
            }

            // Layer 3: Theme Veil
            if (theme.overridesCustomBackground) {
                if (theme.isGradientBackground && theme.backgroundGradientColors.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    theme.backgroundGradientColors.map { it.copy(alpha = 0.85f) }
                                )
                            )
                    )
                } else if (theme.backgroundFill != null) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(theme.backgroundFill.copy(alpha = if (currentInterfaceStyle == "daylight" || currentInterfaceStyle == "newsprint") 0.97f else 0.78f))
                    )
                }
            }

            VaultHost(onCloseVaultHost = { isVaultOpen = false })
        }
    } else {
        Box(
            modifier = Modifier.fillMaxSize()
        ) {
            val theme = currentTheme()
            Box(
                modifier = Modifier.fillMaxSize()
            ) {
                // Layer 1: Base Fill
                Box(modifier = Modifier.fillMaxSize().background(if (theme.overridesCustomBackground && theme.backgroundFill != null) theme.backgroundFill else bgColor))

                if (theme.isNightwirePanel) {
                    androidx.compose.foundation.Canvas(modifier = Modifier.fillMaxSize()) {
                        val strokeWidth = 1.dp.toPx()
                        val spacing = 4.dp.toPx()
                        val scanlineColor = Color(0xFF00F0FF).copy(alpha = 0.04f)
                        var y = 0f
                        while (y < size.height) {
                            drawLine(
                                color = scanlineColor,
                                start = Offset(0f, y),
                                end = Offset(size.width, y),
                                strokeWidth = strokeWidth
                            )
                            y += spacing
                        }
                    }
                }

                // Layer 2: Wallpaper Image (drawn for every style when present, alpha 0.35f)
                if (wallpaperBitmap != null) {
                    Image(
                        bitmap = wallpaperBitmap,
                        contentDescription = tr(R.string.sv_background_wallpaper),
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                        alpha = 0.35f
                    )
                }

                // Layer 3: Theme Veil (ghosts wallpaper through theme background)
                if (theme.overridesCustomBackground) {
                    if (theme.isGradientBackground && theme.backgroundGradientColors.isNotEmpty()) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.verticalGradient(
                                        theme.backgroundGradientColors.map { it.copy(alpha = 0.85f) }
                                    )
                                )
                        )
                    } else if (theme.backgroundFill != null) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(theme.backgroundFill.copy(alpha = if (currentInterfaceStyle == "daylight" || currentInterfaceStyle == "newsprint") 0.97f else 0.78f))
                        )
                    }
                }
            }

            if (!uiVisible) {
                SleepingFoxIdleEgg()
            }

            // Idle View keeps the UI composed (only faded out) so scroll
            // positions and tab state survive a wake tap. Disposing the
            // content here used to reset every scroll position to the top.
            Column(modifier = Modifier.fillMaxSize()) {
                UpdateBannerHost(
                    modifier = Modifier
                        .statusBarsPadding()
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                )
                BetaEggBanner(
                    modifier = Modifier
                        .statusBarsPadding()
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                )
                Box(modifier = Modifier.weight(1f).fillMaxWidth().graphicsLayer { alpha = idleContentAlpha }) {
                SecureCodeRoot(
                    styleIsSecureCode = currentInterfaceStyle == "citadel_secure_code",
                    oledProtect = isOledProtect
                ) {
                    if (betaLockState.locked) {
                        BetaLockedShell(
                            tabs = tabs,
                            selectedTab = selectedTab,
                            onSelectTab = { selectedTab = it },
                            endMs = betaLockState.endMs,
                            onOpenVault = { isVaultOpen = true },
                            onWallpaperChanged = {
                                wallpaperUriStr = getStyleWallpaperUri()
                                bgColorHex = prefs.getString("app_bg_color_hex", null)
                            }
                        )
                    } else if (currentInterfaceStyle == "citadel") {
                        Scaffold(containerColor = Color.Transparent) { innerPadding ->
                            Row(modifier = Modifier.fillMaxSize()) {
                                Column(
                                    modifier = Modifier
                                        .width(58.dp)
                                        .fillMaxHeight()
                                        .background(Color(0xFF12100C)),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Spacer(modifier = Modifier.height(24.dp))
                                    M3Text(text = "🦊", fontSize = 24.sp)
                                    Spacer(modifier = Modifier.weight(1f))
                                    tabs.forEachIndexed { index, (_, iconEmoji) ->
                                        val isSelected = selectedTab == index
                                        Box(
                                            modifier = Modifier
                                                .size(40.dp)
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(if (isSelected) Color(0xFFC9A227) else Color.Transparent)
                                                .clickable { selectedTab = index },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            M3Text(
                                                text = iconEmoji,
                                                fontSize = 18.sp,
                                                color = if (isSelected) Color(0xFF14100A) else Color(0xFF8A7A52)
                                            )
                                        }
                                        Spacer(modifier = Modifier.height(8.dp))
                                    }
                                    Spacer(modifier = Modifier.weight(1f))
                                }
                                Spacer(modifier = Modifier.width(1.dp).fillMaxHeight().background(Color(0xFF2A2417)))
                                Box(modifier = Modifier.weight(1f).fillMaxHeight().padding(innerPadding)) {
                                    when (selectedTab) {
                                        0 -> SovereignHome(onNavigateToTab = { selectedTab = it })
                                        1 -> SovereignBoost()
                                        2 -> SovereignModules()
                                        3 -> SovereignSuperuser()
                                        4 -> SovereignSpiritLink()
                                        5 -> SovereignTools(onOpenVault = { isVaultOpen = true })
                                        6 -> SovereignSettings(onWallpaperChanged = {
                                            wallpaperUriStr = getStyleWallpaperUri()
                                            bgColorHex = prefs.getString("app_bg_color_hex", null)
                                        })
                                        7 -> SovereignTweaks()
                                        8 -> PowerMenuDesignsScreen()
                                    }
                                }
                            }
                        }
                    } else if (currentInterfaceStyle == "awakened") {
                        Scaffold(containerColor = Color.Transparent) { innerPadding ->
                            Column(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
                                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                                    when (selectedTab) {
                                            0 -> SovereignHome(onNavigateToTab = { selectedTab = it })
                                            1 -> SovereignBoost()
                                            2 -> SovereignModules()
                                            3 -> SovereignSuperuser()
                                            4 -> SovereignSpiritLink()
                                            5 -> SovereignTools(onOpenVault = { isVaultOpen = true })
                                            6 -> SovereignSettings(onWallpaperChanged = {
                                                wallpaperUriStr = getStyleWallpaperUri()
                                                bgColorHex = prefs.getString("app_bg_color_hex", null)
                                            })
                                            7 -> SovereignTweaks()
                                            8 -> PowerMenuDesignsScreen()
                                        }
                                }
                                Column(modifier = Modifier.fillMaxWidth().background(Color(0xFF070B1D))) {
                                    Spacer(modifier = Modifier.fillMaxWidth().height(1.dp).background(androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(Color.Transparent, Color(0xFF38BDF8).copy(alpha = 0.6f), Color(0xFFC084FC).copy(alpha = 0.5f), Color.Transparent))))
                                    Row(
                                        modifier = Modifier.fillMaxWidth().height(62.dp).padding(horizontal = 4.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        val shortLabels = navShortLabels()
                                        tabs.forEachIndexed { index, (_, iconEmoji) ->
                                            val isSelected = selectedTab == index
                                            val cellMod = if (isSelected) {
                                                Modifier.background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color(0xFF38BDF8).copy(alpha = 0.30f), Color(0xFF7C3AED).copy(alpha = 0.22f))), CutCornerShape(8.dp))
                                                    .border(1.dp, Color(0xFF38BDF8), CutCornerShape(8.dp))
                                            } else Modifier
                                            Column(
                                                modifier = Modifier.weight(1f).fillMaxHeight().clip(CutCornerShape(8.dp)).then(cellMod)
                                                    .clickable { selectedTab = index },
                                                horizontalAlignment = Alignment.CenterHorizontally,
                                                verticalArrangement = Arrangement.Center
                                            ) {
                                                Box(modifier = Modifier.size(28.dp), contentAlignment = Alignment.Center) {
                                                    M3Text(text = iconEmoji, fontSize = 18.sp, color = if (isSelected) Color.White else Color(0xFF5F7195))
                                                }
                                                FitText(text = shortLabels.getOrElse(index) { "" }, modifier = Modifier.padding(horizontal = 1.5.dp), fontSize = 7.5.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.5.sp, color = if (isSelected) Color(0xFF7DD3FC) else Color(0xFF5F7195), maxLines = 1, softWrap = false)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    } else if (currentInterfaceStyle == "nightwire") {
                        Scaffold(
                            containerColor = Color.Transparent,
                            bottomBar = {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(56.dp)
                                        .background(Color(0xFF02030A))
                                        .drawBehind {
                                            drawLine(
                                                color = Color(0xFF00F0FF).copy(alpha = 0.6f),
                                                start = Offset(0f, 0f),
                                                end = Offset(size.width, 0f),
                                                strokeWidth = 1.dp.toPx()
                                            )
                                        }
                                        .padding(horizontal = 4.dp),
                                    horizontalArrangement = Arrangement.SpaceEvenly,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    tabs.forEachIndexed { index, (title, _) ->
                                        val isSelected = selectedTab == index
                                        Column(
                                            modifier = Modifier
                                                .weight(1f)
                                                .fillMaxHeight()
                                                .clickable(onClickLabel = title) { selectedTab = index },
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.Center
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(10.dp)
                                                    .background(if (isSelected) Color(0xFFFF2A6D) else Color(0xFF27333A))
                                                    .then(
                                                        if (isSelected) Modifier.graphicsLayer {
                                                            shadowElevation = 8.dp.toPx()
                                                            spotShadowColor = Color(0xFFFF2A6D)
                                                            ambientShadowColor = Color(0xFFFF2A6D)
                                                        } else Modifier
                                                    )
                                            )
                                            Spacer(modifier = Modifier.height(4.dp))
                                            FitText(
                                                text = title,
                                                modifier = Modifier.padding(horizontal = 1.5.dp),
                                                fontSize = 9.sp,
                                                color = if (isSelected) Color(0xFFE8F6FF) else Color(0xFF8FB8C4),
                                                maxLines = 1,
                                                softWrap = false
                                            )
                                        }
                                    }
                                }
                            }
                        ) { innerPadding ->
                            Box(modifier = Modifier.padding(innerPadding)) {
                                when (selectedTab) {
                                    0 -> SovereignHome(onNavigateToTab = { selectedTab = it })
                                    1 -> SovereignBoost()
                                    2 -> SovereignModules()
                                    3 -> SovereignSuperuser()
                                    4 -> SovereignSpiritLink()
                                    5 -> SovereignTools(onOpenVault = { isVaultOpen = true })
                                    6 -> SovereignSettings(onWallpaperChanged = {
                                        wallpaperUriStr = getStyleWallpaperUri()
                                        bgColorHex = prefs.getString("app_bg_color_hex", null)
                                    })
                                    7 -> SovereignTweaks()
                                    8 -> PowerMenuDesignsScreen()
                                }
                            }
                        }
                    } else if (currentInterfaceStyle == "greenterminal") {
                        Scaffold(
                            containerColor = Color.Transparent,
                            bottomBar = {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(60.dp)
                                        .background(Color(0xFF000000))
                                        .drawBehind {
                                            drawLine(
                                                color = Color(0xFF14FB6D).copy(alpha = 0.6f),
                                                start = Offset(0f, 0f),
                                                end = Offset(size.width, 0f),
                                                strokeWidth = 1.dp.toPx()
                                            )
                                        }
                                        .padding(horizontal = 4.dp, vertical = 6.dp),
                                    horizontalArrangement = Arrangement.SpaceEvenly,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    tabs.forEachIndexed { index, (title, _) ->
                                        val isSelected = selectedTab == index
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .fillMaxHeight()
                                                .padding(horizontal = 2.dp)
                                                .background(if (isSelected) Color(0xFF106232) else Color.Transparent)
                                                .drawBehind {
                                                    val len = 7.dp.toPx()
                                                    val sw = 2.dp.toPx()
                                                    val c = if (isSelected) Color(0xFF14FB6D) else Color(0xFF39714D)
                                                    drawLine(c, Offset(0f, 0f), Offset(len, 0f), sw)
                                                    drawLine(c, Offset(0f, 0f), Offset(0f, len), sw)
                                                    drawLine(c, Offset(size.width - len, 0f), Offset(size.width, 0f), sw)
                                                    drawLine(c, Offset(size.width, 0f), Offset(size.width, len), sw)
                                                    drawLine(c, Offset(0f, size.height - len), Offset(0f, size.height), sw)
                                                    drawLine(c, Offset(0f, size.height), Offset(len, size.height), sw)
                                                    drawLine(c, Offset(size.width, size.height - len), Offset(size.width, size.height), sw)
                                                    drawLine(c, Offset(size.width - len, size.height), Offset(size.width, size.height), sw)
                                                }
                                                .clickable(onClickLabel = title) { selectedTab = index },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            FitText(
                                                text = title,
                                                modifier = Modifier.padding(horizontal = 1.5.dp),
                                                fontSize = 9.sp,
                                                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                                color = if (isSelected) Color(0xFFE8FFF2) else Color(0xFF7FA88C),
                                                maxLines = 1,
                                                softWrap = false
                                            )
                                        }
                                    }
                                }
                            }
                        ) { innerPadding ->
                            Box(modifier = Modifier.padding(innerPadding)) {
                                when (selectedTab) {
                                    0 -> SovereignHome(onNavigateToTab = { selectedTab = it })
                                    1 -> SovereignBoost()
                                    2 -> SovereignModules()
                                    3 -> SovereignSuperuser()
                                    4 -> SovereignSpiritLink()
                                    5 -> SovereignTools(onOpenVault = { isVaultOpen = true })
                                    6 -> SovereignSettings(onWallpaperChanged = {
                                        wallpaperUriStr = getStyleWallpaperUri()
                                        bgColorHex = prefs.getString("app_bg_color_hex", null)
                                    })
                                    7 -> SovereignTweaks()
                                    8 -> PowerMenuDesignsScreen()
                                }
                            }
                        }
                                        } else if (currentInterfaceStyle == "daylight") {
                        Scaffold(containerColor = Color.Transparent) { innerPadding ->
                            Column(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
                                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                                    when (selectedTab) {
                                        0 -> SovereignHome(onNavigateToTab = { selectedTab = it })
                                        1 -> SovereignBoost()
                                        2 -> SovereignModules()
                                        3 -> SovereignSuperuser()
                                        4 -> SovereignSpiritLink()
                                        5 -> SovereignTools(onOpenVault = { isVaultOpen = true })
                                        6 -> SovereignSettings(onWallpaperChanged = {
                                            wallpaperUriStr = getStyleWallpaperUri()
                                            bgColorHex = prefs.getString("app_bg_color_hex", null)
                                        })
                                        7 -> SovereignTweaks()
                                        8 -> PowerMenuDesignsScreen()
                                    }
                                }
                                Column(modifier = Modifier.fillMaxWidth().background(Color(0xFFFFFFFF))) {
                                    Spacer(modifier = Modifier.fillMaxWidth().height(1.dp).background(Color(0xFFE2D9C8)))
                                    Row(
                                        modifier = Modifier.fillMaxWidth().height(62.dp).padding(horizontal = 4.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        val shortLabels = navShortLabels()
                                        tabs.forEachIndexed { index, (_, iconEmoji) ->
                                            val isSelected = selectedTab == index
                                            val cellMod = if (isSelected) {
                                                Modifier.background(Color(0xFFFFE3D3), RoundedCornerShape(999.dp))
                                            } else Modifier
                                            Column(
                                                modifier = Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(999.dp)).then(cellMod)
                                                    .clickable { selectedTab = index },
                                                horizontalAlignment = Alignment.CenterHorizontally,
                                                verticalArrangement = Arrangement.Center
                                            ) {
                                                Box(modifier = Modifier.size(28.dp), contentAlignment = Alignment.Center) {
                                                    M3Text(text = iconEmoji, fontSize = 18.sp, color = if (isSelected) Color(0xFFC2410C) else Color(0xFF78716C))
                                                }
                                                FitText(text = shortLabels.getOrElse(index) { "" }, modifier = Modifier.padding(horizontal = 5.dp), fontSize = 7.5.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.5.sp, color = if (isSelected) Color(0xFFC2410C) else Color(0xFF78716C), maxLines = 1, softWrap = false)
                                            }
                                        }
                                    }
                                }
                            }
                        }
} else if (currentInterfaceStyle == "newsprint") {
        Scaffold(containerColor = Color.Transparent) { innerPadding ->
            Column(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    when (selectedTab) {
                        0 -> SovereignHome(onNavigateToTab = { selectedTab = it })
                        1 -> SovereignBoost()
                        2 -> SovereignModules()
                        3 -> SovereignSuperuser()
                        4 -> SovereignSpiritLink()
                        5 -> SovereignTools(onOpenVault = { isVaultOpen = true })
                        6 -> SovereignSettings(onWallpaperChanged = {
                            wallpaperUriStr = getStyleWallpaperUri()
                            bgColorHex = prefs.getString("app_bg_color_hex", null)
                        })
                        7 -> SovereignTweaks()
                        8 -> PowerMenuDesignsScreen()
                    }
                }
                Column(modifier = Modifier.fillMaxWidth().background(Color(0xFF111110))) {
                    Spacer(modifier = Modifier.fillMaxWidth().height(2.dp).background(Color(0xFFC81E1E)))
                    Row(
                        modifier = Modifier.fillMaxWidth().height(58.dp).padding(horizontal = 4.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val shortLabels = navShortLabels()
                        tabs.forEachIndexed { index, (_, iconEmoji) ->
                            val isSelected = selectedTab == index
                            val cellMod = if (isSelected) {
                                Modifier.background(Color(0xFFFFFFFF))
                            } else Modifier
                            Column(
                                modifier = Modifier.weight(1f).fillMaxHeight().then(cellMod)
                                    .clickable { selectedTab = index },
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center
                            ) {
                                Box(modifier = Modifier.size(28.dp), contentAlignment = Alignment.Center) {
                                    M3Text(text = iconEmoji, fontSize = 18.sp, color = if (isSelected) Color(0xFF111110) else Color(0xFFA8A29E))
                                }
                                FitText(text = shortLabels.getOrElse(index) { "" }, modifier = Modifier.padding(horizontal = 1.5.dp), fontSize = 7.5.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.5.sp, color = if (isSelected) Color(0xFF111110) else Color(0xFFA8A29E), maxLines = 1, softWrap = false)
                            }
                        }
                    }
                }
            }
        }
} else if (currentInterfaceStyle == "standard") {
                        val standardTabs = listOf(
                            tr(R.string.nav_home) to "🏠",
                            tr(R.string.nav_modules) to "📦",
                            tr(R.string.nav_throne) to "👑",
                            tr(R.string.nav_spirit) to "✨",
                            tr(R.string.nav_settings) to "⚙️",
                            tr(R.string.nav_tweaks) to "🔧"
                        )
                        Scaffold(
                            containerColor = Color.Transparent,
                            bottomBar = {
                                Column(modifier = Modifier.fillMaxWidth().background(Color(0xFF121216))) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().height(80.dp).padding(horizontal = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        standardTabs.forEachIndexed { index, (title, iconEmoji) ->
                                            val isSelected = standardSelectedTab == index
                                            Column(
                                                modifier = Modifier.weight(1f).fillMaxHeight()
                                                    .clickable { standardSelectedTab = index },
                                                horizontalAlignment = Alignment.CenterHorizontally,
                                                verticalArrangement = Arrangement.Center
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(width = 36.dp, height = 26.dp)
                                                        .then(
                                                            if (isSelected) Modifier.background(Color(0xFF1D1D23), RoundedCornerShape(999.dp))
                                                            else Modifier
                                                        ),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    M3Text(
                                                        text = iconEmoji,
                                                        fontSize = 20.sp
                                                    )
                                                }
                                                Spacer(modifier = Modifier.height(3.dp))
                                                FitText(
                                                    text = title,
                                                    modifier = Modifier.padding(horizontal = 1.5.dp),
                                                    fontSize = 9.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    maxLines = 1,
                                                    softWrap = false,
                                                    color = if (isSelected) Color(0xFFFF7A1A) else Color(0xFF9A97A3)
                                                )
                                            }
                                        }
                                    }
                                    Spacer(modifier = Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
                                }
                            }
                        ) { innerPadding ->
                            Box(modifier = Modifier.padding(innerPadding)) {
                                when (standardSelectedTab) {
                                    0 -> Column(modifier = Modifier.fillMaxSize()) {
                                        DiscordInviteCard()
                                        Box(modifier = Modifier.weight(1f)) {
                                            StandardHome(onNavigateToTab = { standardSelectedTab = it }, onOpenVault = { isVaultOpen = true })
                                        }
                                    }
                                    1 -> StandardModules()
                                    2 -> SovereignSuperuser()
                                    3 -> SovereignSpiritLink()
                                    4 -> SovereignSettings(onWallpaperChanged = {
                                        wallpaperUriStr = getStyleWallpaperUri()
                                        bgColorHex = prefs.getString("app_bg_color_hex", null)
                                    })
                                    5 -> SovereignTweaks()
                                }
                            }
                        }
                    } else {
                        Scaffold(
                            containerColor = Color.Transparent,
                            bottomBar = {
                                val theme = currentTheme()
                                val isPill = theme.navPill
                                val barContainerColor = if (currentInterfaceStyle == "custom") theme.cardFill else if (isPill) Color(0xFF0A0D20).copy(alpha = 0.75f) else Color(0xFF1A1A24)
                                val barOuterMod = if (isPill) {
                                    Modifier
                                        .padding(horizontal = 14.dp).padding(bottom = 14.dp)
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(barContainerColor)
                                        .border(1.dp, Color.White.copy(alpha = 0.1f), RoundedCornerShape(999.dp))
                                } else {
                                    Modifier.background(barContainerColor)
                                }
                                Column(modifier = Modifier.fillMaxWidth().then(barOuterMod)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().height(80.dp).padding(horizontal = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        tabs.forEachIndexed { index, (title, iconEmoji) ->
                                            val isSelected = selectedTab == index
                                            Column(
                                                modifier = Modifier.weight(1f).fillMaxHeight()
                                                    .clickable { selectedTab = index },
                                                horizontalAlignment = Alignment.CenterHorizontally,
                                                verticalArrangement = Arrangement.Center
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(width = 36.dp, height = 26.dp)
                                                        .then(
                                                            if (isSelected) {
                                                                if (theme.primaryButtonGradient != null) {
                                                                    Modifier.background(theme.primaryButtonGradient, RoundedCornerShape(999.dp))
                                                                } else {
                                                                    Modifier.background(Color(0xFF2A2A35), RoundedCornerShape(999.dp))
                                                                }
                                                            } else Modifier
                                                        ),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    M3Text(
                                                        text = iconEmoji,
                                                        fontSize = 20.sp,
                                                        color = if (isSelected) {
                                                            if (theme.primaryButtonGradient != null) theme.buttonText else theme.accent
                                                        } else theme.mutedText
                                                    )
                                                }
                                                Spacer(modifier = Modifier.height(3.dp))
                                                FitText(
                                                    text = title,
                                                    modifier = Modifier.padding(horizontal = 1.5.dp),
                                                    fontSize = 9.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    maxLines = 1,
                                                    softWrap = false,
                                                    color = if (isSelected) theme.accent else theme.mutedText
                                                )
                                            }
                                        }
                                    }
                                    if (!isPill) {
                                        Spacer(modifier = Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
                                    }
                                }
                            }
                        ) { innerPadding ->
                            Box(modifier = Modifier.padding(innerPadding)) {
                                when (selectedTab) {
                                    0 -> SovereignHome(onNavigateToTab = { selectedTab = it })
                                    1 -> SovereignBoost()
                                    2 -> SovereignModules()
                                    3 -> SovereignSuperuser()
                                    4 -> SovereignSpiritLink()
                                    5 -> SovereignTools(onOpenVault = { isVaultOpen = true })
                                    6 -> SovereignSettings(onWallpaperChanged = {
                                        wallpaperUriStr = getStyleWallpaperUri()
                                        bgColorHex = prefs.getString("app_bg_color_hex", null)
                                    })
                                    7 -> SovereignTweaks()
                                    8 -> PowerMenuDesignsScreen()
                                }
                            }
                        }
                    }
                }
            }
            }

            if (!uiVisible) {
                // Absorb the wake tap so it cannot also press whatever sits
                // under the finger in the faded-out UI beneath.
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) {
                                    awaitPointerEvent().changes.forEach { it.consume() }
                                }
                            }
                        }
                )
            }
            if (uiVisible && !TabJumperGate.hidden) {
                val jumperTabs = if (currentInterfaceStyle == "standard") {
                    // Same order as standardTabs: a jump goes by position.
                    listOf(tabs[0], tabs[2], tabs[3], tabs[4], tabs[6], tabs[7])
                } else {
                    tabs
                }
                TabJumper(
                    tabs = jumperTabs,
                    currentTab = if (currentInterfaceStyle == "standard") standardSelectedTab else selectedTab,
                    accent = theme.accent,
                    onJump = { index ->
                        if (currentInterfaceStyle == "standard") {
                            standardSelectedTab = index
                        } else {
                            selectedTab = index
                        }
                    }
                )
            }
        }
    }
    } // close sovereign MaterialTheme
}

@Composable
fun TabJumper(
    tabs: List<Pair<String, String>>,
    currentTab: Int,
    accent: Color,
    onJump: (Int) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier = Modifier.fillMaxSize()) {
        if (expanded) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { expanded = false }
            )
        }
        Column(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .navigationBarsPadding()
                .padding(end = 16.dp, bottom = 88.dp),
            horizontalAlignment = Alignment.End
        ) {
            if (expanded) {
                Card(modifier = Modifier) {
                    Column(modifier = Modifier.padding(8.dp)) {
                        tabs.forEachIndexed { index, (label, icon) ->
                            val isCurrent = index == currentTab
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (isCurrent) accent.copy(alpha = 0.18f) else Color.Transparent)
                                    .clickable {
                                        expanded = false
                                        onJump(index)
                                    }
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                M3Text(text = icon, fontSize = 16.sp)
                                Spacer(modifier = Modifier.width(10.dp))
                                FitText(
                                    text = label,
                                    fontSize = 14.sp,
                                    fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                                    color = if (isCurrent) accent else Color(0xFFE8E8EC),
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
            }
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(accent)
                    .clickable { expanded = !expanded },
                contentAlignment = Alignment.Center
            ) {
                M3Text(
                    text = if (expanded) "✕" else "🦊",
                    fontSize = if (expanded) 18.sp else 24.sp
                )
            }
        }
    }
}

@Composable
fun TabHeader(icon: String, title: String, subtitle: String) {
    Text(
        text = "$icon ${headerText(title)}",
        color = currentTheme().headingText,
        fontSize = 28.sp,
        fontWeight = FontWeight.Bold,
        // Egg hunt: some header titles hide a door (BetaEggHunt.kt registry).
        // forHeader() returns null for the rest, so this is a no-op there.
        // January's doors route through their own triggers (JanuaryEggTriggers.kt).
        modifier = Modifier.januaryEggHeader(title)
    )
    Text(
        text = subtitle,
        color = currentTheme().mutedText,
        fontSize = 14.sp
    )
    Spacer(modifier = Modifier.height(16.dp))
}

@Composable
fun InfoCard(title: String, content: @Composable () -> Unit) {
    if (currentInterfaceStyle == "newsprint" || (currentInterfaceStyle == "custom" && CustomUiStore.serif)) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
            Text(text = title.uppercase(), color = if (currentInterfaceStyle == "newsprint") Color(0xFF1C1917) else currentTheme().bodyText, fontSize = 20.sp, fontWeight = FontWeight.Black, fontFamily = FontFamily.Serif, letterSpacing = 1.sp)
            Spacer(modifier = Modifier.height(6.dp))
            Box(modifier = Modifier.fillMaxWidth().height(2.dp).background(if (currentInterfaceStyle == "newsprint") Color(0xFFC81E1E) else currentTheme().accent))
            Spacer(modifier = Modifier.height(10.dp))
            content()
            Spacer(modifier = Modifier.height(14.dp))
            Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(if (currentInterfaceStyle == "newsprint") Color(0xFFD6CFC2) else currentTheme().mutedText.copy(alpha = 0.4f)))
        }
        Spacer(modifier = Modifier.height(16.dp))
        return
    }
    val infoTheme = currentTheme()
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = infoTheme.cardFill),
        shape = RoundedCornerShape(infoTheme.cardRadius),
        border = infoTheme.cardBorder?.let { androidx.compose.foundation.BorderStroke(1.dp, it) }
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = title,
                color = infoTheme.headingText,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(8.dp))
            content()
        }
    }
    Spacer(modifier = Modifier.height(16.dp))
}

@Composable
fun StandardHome(onNavigateToTab: (Int) -> Unit = {}, onOpenVault: () -> Unit = {}) {
    var detailScreen by remember { mutableStateOf<String?>(null) }

    when (detailScreen) {
        "boost" -> {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = { detailScreen = null }) {
                        Text(stringResource(R.string.back_to_home), color = Color(0xFFFF7A1A), fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    }
                }
                SovereignBoost()
            }
        }
        "patch" -> {
        }
        "tools" -> {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = { detailScreen = null }) {
                        Text(stringResource(R.string.back_to_home), color = Color(0xFFFF7A1A), fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    }
                }
                SovereignTools(onOpenVault = onOpenVault)
            }
        }
        else -> {
            StandardHomeContent(
                onNavigateToPatch = {},
                onNavigateToBoost = { detailScreen = "boost" },
                onNavigateToTools = { detailScreen = "tools" },
                onOpenVault = onOpenVault
            )
        }
    }
}

@Composable
fun StandardHomeContent(
    onNavigateToPatch: () -> Unit,
    onNavigateToBoost: () -> Unit,
    onNavigateToTools: () -> Unit,
    onOpenVault: () -> Unit
) {
    var rootStatus by remember { mutableStateOf(tr(R.string.checking)) }
    var rootDetail by remember { mutableStateOf("") }
    var rootGood by remember { mutableStateOf(false) }
    var selinuxMode by remember { mutableStateOf(tr(R.string.checking)) }
    var selinuxGood by remember { mutableStateOf(true) }
    var batteryText by remember { mutableStateOf(tr(R.string.loading)) }
    var chargingState by remember { mutableStateOf(false) }

    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    val wirelessStatus by WirelessDebuggingManager.status.collectAsState()
    // Foxlink honesty (2026-11-25): no root + Foxlink lane verified = say so by name.
    val foxlinkLane = !rootGood && wirelessStatus == WirelessStatus.Connected
    val displayStatus = if (foxlinkLane) tr(R.string.sv_connected_by_foxlink) else rootStatus
    val displayDetail = if (foxlinkLane) tr(R.string.sv_not_rooted) else rootDetail
    LaunchedEffect(Unit) {
        val rooted = RootShell.isRooted()
        val detection = RootProviders.detect(context)
        rootStatus = detection.label
        rootDetail = detection.detail
        rootGood = rooted

        val selinux = getSelinuxMode()
        selinuxMode = selinux
        selinuxGood = selinux.equals("Enforcing", ignoreCase = true) || selinux.equals("Permissive", ignoreCase = true)

        val level = getBatteryLevel(context)
        val charging = isCharging(context)
        chargingState = charging
        batteryText = if (level >= 0) "$level%" + (if (charging) " charging" else "") else "—"
    }

    val modelName = android.os.Build.MODEL.ifBlank { "—" }
    val deviceCodename = android.os.Build.DEVICE.ifBlank { "—" }
    val androidVer = android.os.Build.VERSION.RELEASE.ifBlank { "—" }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Transparent)
            .padding(16.dp)
            .verticalScroll(rememberTabScroll("home_standard")),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF1D1D23))
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(modifier = Modifier.fillMaxWidth()) {
                    MascotEggs(rooted = rootGood, modifier = Modifier.align(Alignment.Center).size(76.dp).clip(CircleShape))
                    Box(modifier = Modifier.align(Alignment.TopEnd)) { HomePowerButton() }
                }
                Spacer(modifier = Modifier.height(8.dp))
                FlowRow(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
                    Text(
                        text = locStatus(androidx.compose.ui.platform.LocalContext.current, displayStatus),
                        color = when {
                            (rootStatus.equals("SOVEREINED", ignoreCase = true) || foxlinkLane) -> Color(0xFF4ADE80)
                            rootGood -> Color(0xFFFF7A1A)
                            else -> Color(0xFFF87171)
                        },
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold
                    )
                    if (displayDetail.isNotEmpty()) {
                        Text(
                            text = displayDetail,
                            color = Color(0xFF9A97A3),
                            fontSize = 16.sp,
                            modifier = Modifier.align(Alignment.CenterVertically)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(4.dp))
                FitText(
                    text = stringResource(R.string.your_phone_your_rules),
                    color = Color(0xFF9A97A3),
                    fontSize = 13.sp,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
        Spacer(modifier = Modifier.height(16.dp))

        WhatsNewFeedCard()
        InfoCard(stringResource(R.string.lbl_device_information)) {
            StatusRow(stringResource(R.string.lbl_device), "$modelName ($deviceCodename)", true)
            StatusRow(stringResource(R.string.lbl_android_version_2), androidVer, true)
            StatusRow(stringResource(R.string.lbl_root_manager), tr(R.string.lbl_alpha_core), rootGood || rootStatus.contains("SOVEREINED"))
            StatusRow(stringResource(R.string.lbl_selinux), selinuxMode.ifBlank { "—" }, selinuxGood)
            StatusRow(stringResource(R.string.lbl_battery), batteryText, chargingState)
        }
        DeviceReportCard()

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF1D1D23))
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.quick_toggles),
                        color = Color(0xFFFF7A1A),
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                    TextButton(onClick = onNavigateToBoost) {
                        Text(stringResource(R.string.full_boost), color = Color(0xFFFF7A1A), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                val toggles = listOf(
                    "💤" to "Doze", "🚫" to "AdBlock", "⚡" to "Perf", "🌙" to "Night",
                    "👻" to "Hide Root", "❄️" to "Freeze", "🔋" to "Saver",
                    "🌡️" to "Cooling", "🔕" to "DND", "🔄" to "Sync", "📍" to "Location",
                    "📦" to "Spaces", "🔓" to "SELinux", "🔌" to "Charge", "📡" to "Data Saver"
                )
                toggles.chunked(4).forEach { row ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        row.forEach { (icon, label) ->
                            QuickToggle(icon, label, Modifier.weight(1f)) { isOn ->
                                coroutineScope.launch {
                                    when (label) {
                                        "Doze" -> RootShell.execute(if (isOn) "dumpsys deviceidle force-idle" else "dumpsys deviceidle unforce")
                                        "AdBlock" -> {
                                            val moduleExists = withContext(Dispatchers.IO) {
                                                adBlockModuleExists()
                                            }
                                            if (!moduleExists) {
                                                Toast.makeText(context, context.getString(R.string.systemless_hosts_module_not_enabled), Toast.LENGTH_SHORT).show()
                                            } else {
                                                if (isOn) {
                                                    val success = withContext(Dispatchers.IO) {
                                                        installAdBlockHosts()
                                                    }
                                                    if (success) {
                                                        Toast.makeText(context, context.getString(R.string.ad_block_applied_reboot_to_activate), Toast.LENGTH_SHORT).show()
                                                    } else {
                                                        Toast.makeText(context, context.getString(R.string.couldn_t_apply_ad_block_needs_root_or_the_spirit), Toast.LENGTH_SHORT).show()
                                                    }
                                                } else {
                                                    val adBlockRemoved = withContext(Dispatchers.IO) {
                                                        clearAdBlockHosts()
                                                    }
                                                    if (adBlockRemoved) {
                                                        Toast.makeText(context, context.getString(R.string.ad_block_removed_reboot_to_apply), Toast.LENGTH_SHORT).show()
                                                    } else {
                                                        Toast.makeText(context, context.getString(R.string.couldn_t_remove_ad_block_needs_root_or_the_spiri), Toast.LENGTH_SHORT).show()
                                                    }
                                                }
                                            }
                                        }
                                        "Perf" -> RootShell.execute(
                                            if (isOn) "for p in /sys/devices/system/cpu/cpufreq/policy*; do echo performance > \$p/scaling_governor; done"
                                            else "for p in /sys/devices/system/cpu/cpufreq/policy*; do echo sched_pixel > \$p/scaling_governor; done"
                                        )
                                        "Night" -> RootShell.execute(if (isOn) "settings put secure night_display_activated 1" else "settings put secure night_display_activated 0")
                                        "Hide Root" -> RootShell.execute(
                                            if (isOn) "resetprop ro.debuggable 0" else "resetprop ro.debuggable 1"
                                        )
                                        "Freeze" -> {
                                            val action = if (isOn) "disable" else "enable"
                                            SAFE_BLOATWARE_LIST.forEach { pkg ->
                                                RootShell.execute("pm $action $pkg")
                                            }
                                        }
                                        "Saver" -> RootShell.execute(if (isOn) "settings put global low_power 1" else "settings put global low_power 0")
                                        "Cooling" -> RootShell.execute(
                                            if (isOn) "am kill-all; for p in /sys/devices/system/cpu/cpufreq/policy*; do echo powersave > \$p/scaling_governor; done"
                                            else "for p in /sys/devices/system/cpu/cpufreq/policy*; do echo sched_pixel > \$p/scaling_governor; done"
                                        )
                                        "DND" -> RootShell.execute(if (isOn) "settings put global zen_mode 2" else "settings put global zen_mode 0")
                                        "Sync" -> RootShell.execute(if (isOn) "settings put global auto_sync 1" else "settings put global auto_sync 0")
                                        "Location" -> RootShell.execute(if (isOn) "settings put secure location_mode 3" else "settings put secure location_mode 0")
                                        "Spaces" -> {
                                            if (!isOn) {
                                                val spaces = loadVirtualSpaces(context)
                                                val updated = spaces.map { it.copy(isActive = false) }
                                                saveVirtualSpaces(context, updated)
                                            } else {
                                                Toast.makeText(context, context.getString(R.string.pick_a_space_in_the_modules_tab), Toast.LENGTH_SHORT).show()
                                            }
                                        }
                                        "SELinux" -> RootShell.execute(if (isOn) "setenforce 1" else "setenforce 0")
                                        "Charge" -> applyChargeLimitToggle(context, isOn)
                                        "Data Saver" -> RootShell.execute(if (isOn) "cmd netpolicy set restrict-background true" else "cmd netpolicy set restrict-background false")
                                        else -> { }
                                    }
                                }
                            }
                        }
                        repeat(4 - row.size) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                }
            }
        }
        Spacer(modifier = Modifier.height(16.dp))

        InfoCard(stringResource(R.string.lbl_power_tools)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onOpenVault() }
                    .padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    Text(text = stringResource(R.string.password_vault), color = Color(0xFFE8E6E3), fontSize = 15.sp, fontWeight = FontWeight.Bold)
                }
                FitText(text = stringResource(R.string.open_2), color = Color(0xFFFF7A1A), fontSize = 13.sp, fontWeight = FontWeight.Bold, softWrap = false, maxLines = 1)
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onNavigateToTools() }
                    .padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    Text(text = stringResource(R.string.debloat_rescue_tools), color = Color(0xFFE8E6E3), fontSize = 15.sp, fontWeight = FontWeight.Bold)
                }
                FitText(text = stringResource(R.string.all_tools), color = Color(0xFFFF7A1A), fontSize = 13.sp, fontWeight = FontWeight.Bold, softWrap = false, maxLines = 1)
            }
        }

        InfoCard(stringResource(R.string.lbl_support_sovereign)) {
            val uriHandler = LocalUriHandler.current
            val links = listOf(
                "Patreon" to "https://www.patreon.com/c/Sovereign541",
                "Discord" to "https://discord.gg/DfdvATRmjc",
                "Reddit" to "https://www.reddit.com/r/FoxThroneLabs/"
            )
            links.forEach { (name, url) ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { try { uriHandler.openUri(url) } catch (e: Exception) {} }
                        .padding(vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(text = name, color = Color(0xFFE8E6E3), fontSize = 14.sp)
                    Text(text = stringResource(R.string.str_9), color = Color(0xFFFF7A1A), fontSize = 14.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

data class StandardModuleInfo(
    val id: String,
    val name: String,
    val version: String,
    val author: String,
    val description: String,
    val isEnabled: Boolean,
    /** module.prop versionCode — the release identity revocation entries key on. */
    val versionCode: Long = 0
)

@Composable
fun StandardModules() {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    var searchQuery by remember { mutableStateOf("") }
    var modulesList by remember { mutableStateOf<List<StandardModuleInfo>?>(null) }
    var remoteModules by remember { mutableStateOf<List<RemoteModule>>(emptyList()) }
    var revocationStatus by remember { mutableStateOf(ModuleRevocation.NOT_CHECKED) }

    var selectedManager by remember { mutableStateOf(SpaceManager.ROOT) }
    var rootSpaces by remember { mutableStateOf(loadRootVirtualSpaces(context)) }
    var shizukuSpaces by remember { mutableStateOf(loadShizukuVirtualSpaces(context)) }
    var showNewSpaceDialog by remember { mutableStateOf(false) }
    var newSpaceName by remember { mutableStateOf("") }
    var assignDialogSpaceIndex by remember { mutableStateOf<Int?>(null) }
    var showRebootPromptDialog by remember { mutableStateOf(false) }
    var codeViewerModuleId by remember { mutableStateOf<String?>(null) }
    var webUis by remember { mutableStateOf<Map<String, Boolean>>(emptyMap()) }
    LaunchedEffect(modulesList) { if (!modulesList.isNullOrEmpty()) webUis = WebUi.find() }

    val reloadModules: () -> Unit = {
        coroutineScope.launch {
            val basic = getInstalledModules()
            val detailed = withContext(Dispatchers.IO) {
                basic.map { (id, isEnabled) ->
                    var name = id
                    var version = "v1.0"
                    var author = "—"
                    var description = tr(R.string.sv_system_module)
                    var versionCode = 0L
                    try {
                        var propText = RootShell.execute("cat /data/misc/vold/sovereign/modules/$id/module.prop")
                        if (propText.isBlank() || propText.startsWith("Error")) {
                            propText = RootShell.execute("cat /data/adb/modules/$id/module.prop")
                        }
                        if (propText.isNotBlank() && !propText.startsWith("Error")) {
                            propText.lines().forEach { line ->
                                val eqIndex = line.indexOf('=')
                                if (eqIndex > 0) {
                                    val key = line.substring(0, eqIndex).trim()
                                    val value = line.substring(eqIndex + 1).trim()
                                    when (key) {
                                        "name" -> if (value.isNotBlank()) name = value
                                        "version" -> if (value.isNotBlank()) version = if (value.startsWith("v", ignoreCase = true)) value else "v$value"
                                        "versionCode" -> versionCode = value.toLongOrNull() ?: 0L
                                        "author" -> if (value.isNotBlank()) author = value
                                        "description" -> if (value.isNotBlank()) description = value
                                    }
                                }
                            }
                        }
                    } catch (e: Exception) { }
                    StandardModuleInfo(id, name, version, author, description, isEnabled, versionCode)
                }
            }
            modulesList = detailed
        }
    }

    LaunchedEffect(Unit) {
        reloadModules()
        try {
            remoteModules = ModuleRepositoryClient.fetchAvailableModules()
        } catch (e: Exception) { }
        revocationStatus = ModuleRevocationClient.load(context)
    }

    val filteredModules = remember(searchQuery, modulesList) {
        val list = modulesList ?: emptyList()
        if (searchQuery.isBlank()) list
        else list.filter {
            it.name.contains(searchQuery, ignoreCase = true) ||
                    it.id.contains(searchQuery, ignoreCase = true) ||
                    it.description.contains(searchQuery, ignoreCase = true) ||
                    it.author.contains(searchQuery, ignoreCase = true)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Transparent)
            .padding(16.dp)
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        TabHeader("📦", "MODULES", tr(R.string.sv_extend_your_phone_s_powers))
        ModuleXRayCard()
        ModuleUpdatesCard()

        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text(stringResource(R.string.search_installed_modules), color = Color(0xFF9A97A3)) },
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = Color(0xFF1D1D23),
                unfocusedContainerColor = Color(0xFF1D1D23),
                focusedBorderColor = Color(0xFFFF7A1A),
                unfocusedBorderColor = Color(0xFF26262E),
                focusedTextColor = Color(0xFFE8E6E3),
                unfocusedTextColor = Color(0xFFE8E6E3)
            )
        )
        Spacer(modifier = Modifier.height(16.dp))

        InfoCard(stringResource(R.string.lbl_installed_modules)) {
            val currentList = modulesList
            if (currentList == null) {
                StatusRow(stringResource(R.string.lbl_modules), tr(R.string.loading), true)
            } else if (currentList.isEmpty()) {
                StatusRow(stringResource(R.string.lbl_modules), tr(R.string.no_modules_found_or_not_rooted), false)
            } else if (filteredModules.isEmpty()) {
                Text(stringResource(R.string.no_modules_match_search), color = Color(0xFF9A97A3), fontSize = 14.sp)
            } else {
                filteredModules.forEach { mod ->
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF1D1D23))
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = mod.name,
                                        color = Color(0xFFE8E6E3),
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = "${mod.version} · by ${mod.author}",
                                        color = Color(0xFF9A97A3),
                                        fontSize = 12.sp
                                    )
                                    if (mod.description.isNotBlank()) {
                                        Spacer(modifier = Modifier.height(2.dp))
                                        Text(
                                            text = mod.description,
                                            color = Color(0xFF9A97A3),
                                            fontSize = 12.sp
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                Switch(
                                    checked = mod.isEnabled,
                                    onCheckedChange = { checked ->
                                        coroutineScope.launch {
                                            if (mod.id in sovereignEngineModuleIds) {
                                                val ok = withContext(Dispatchers.IO) { ModuleEngine.setEnabled(mod.id, checked) }
                                                if (ok) {
                                                    Toast.makeText(context, context.getString(if (checked) R.string.fmt_mod_enabled_reboot else R.string.fmt_mod_disabled_reboot, mod.name), Toast.LENGTH_SHORT).show()
                                                } else {
                                                    Toast.makeText(context, context.getString(if (checked) R.string.fmt_couldnt_enable else R.string.fmt_couldnt_disable, mod.name), Toast.LENGTH_SHORT).show()
                                                }
                                            } else if (!checked) {
                                                val disRes = RootShell.execute("touch /data/adb/modules/${mod.id}/disable")
                                                if (disRes.startsWith("Error")) {
                                                    Toast.makeText(context, context.getString(R.string.fmt_couldnt_disable, mod.name), Toast.LENGTH_SHORT).show()
                                                } else {
                                                    Toast.makeText(context, context.getString(R.string.fmt_mod_disabled_reboot, mod.name), Toast.LENGTH_SHORT).show()
                                                }
                                            } else {
                                                val enRes = RootShell.execute("rm /data/adb/modules/${mod.id}/disable")
                                                if (enRes.startsWith("Error")) {
                                                    Toast.makeText(context, context.getString(R.string.fmt_couldnt_enable, mod.name), Toast.LENGTH_SHORT).show()
                                                } else {
                                                    Toast.makeText(context, context.getString(R.string.fmt_mod_enabled_reboot, mod.name), Toast.LENGTH_SHORT).show()
                                                }
                                            }
                                            reloadModules()
                                        }
                                    },
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = Color.White,
                                        checkedTrackColor = Color(0xFFFF7A1A),
                                        uncheckedThumbColor = Color(0xFF9A97A3),
                                        uncheckedTrackColor = Color(0xFF26262E)
                                    )
                                )
                            }

                            // Revocation: Sovereign-native modules only
                            // (engine-owned, or present in the catalog).
                            // The foreign/Magisk tree is never flagged —
                            // the kill-list names Sovereign's own
                            // releases, matched on id + versionCode
                            // from module.prop. An unverified status
                            // (NOT_CHECKED) resolves to null here:
                            // unchecked revokes nothing.
                            val isNativeModule = mod.id in sovereignEngineModuleIds ||
                                remoteModules.any { rm -> rm.id == mod.id }
                            val installedRevocation = if (isNativeModule) {
                                revocationStatus.revocationFor(mod.id, mod.versionCode)
                            } else {
                                null
                            }
                            val remoteRevocation = remoteModules
                                .find { rm -> rm.id == mod.id }
                                ?.let { rm -> revocationStatus.revocationFor(rm.id, rm.versionCode) }
                            if (installedRevocation != null) {
                                Spacer(modifier = Modifier.height(8.dp))
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(Color(0xFF3B1518))
                                        .padding(10.dp)
                                ) {
                                    Text(
                                        stringResource(R.string.revoked_by_sovereign_2),
                                        color = Color(0xFFF87171),
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    if (installedRevocation.reason.isNotBlank()) {
                                        Spacer(modifier = Modifier.height(2.dp))
                                        Text(
                                            installedRevocation.reason,
                                            color = Color(0xFFFCA5A5),
                                            fontSize = 12.sp
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        stringResource(R.string.sovereign_pulled_this_release_it_has_not_been_re),
                                        color = Color(0xFF9A97A3),
                                        fontSize = 11.sp
                                    )
                                }
                            }

                            // A revoked catalog release is not offered
                            // as an update either — installing it is
                            // blocked in the Store, and here too.
                            val hasRemoteUpdate = remoteRevocation == null &&
                                remoteModules.any { rm -> rm.id == mod.id && rm.version != mod.version }
                            FlowRow(
                                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                                horizontalArrangement = Arrangement.End,
                                itemVerticalAlignment = Alignment.CenterVertically, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (hasRemoteUpdate) {
                                    TextButton(
                                        onClick = {
                                            val rm = remoteModules.find { it.id == mod.id }
                                            if (rm != null) {
                                                coroutineScope.launch {
                                                    Toast.makeText(context, context.getString(R.string.fmt_updating, mod.name), Toast.LENGTH_SHORT).show()
                                                    val res = RomDownloader.download(rm.zipUrl, rm.id + ".zip") { _, _, _ -> }
                                                    if (res.success && res.file != null) {
                                                        // Install gate (1.0.17), same as the
                                                        // Store: verify the signature over
                                                        // the exact downloaded bytes before
                                                        // anything installs them.
                                                        val dlFile = res.file
                                                        val gate = withContext(Dispatchers.IO) {
                                                            val bytes = try {
                                                                dlFile.readBytes()
                                                            } catch (e: Exception) {
                                                                null
                                                            }
                                                            val state = if (bytes != null) {
                                                                ModuleSigning.stateFor(rm.signature, bytes)
                                                            } else {
                                                                ModuleSigning.State.SIGNED_UNVERIFIED
                                                            }
                                                            ModuleInstallGate.decide(
                                                                ModuleInstallGate.Source.CATALOG,
                                                                state,
                                                                revoked = remoteRevocation != null
                                                            )
                                                        }
                                                        if (gate is ModuleInstallGate.Decision.Block) {
                                                            Toast.makeText(context, gate.reason, Toast.LENGTH_LONG).show()
                                                        } else if (withContext(Dispatchers.IO) { ModuleEngine.isAvailable() }) {
                                                            val installRes = ModuleEngine.installZip(context, res.file)
                                                            Toast.makeText(context, if (installRes == mod.id) tr(R.string.auto_updated_reboot_to_activate, mod.name) else installRes, Toast.LENGTH_LONG).show()
                                                        } else {
                                                            val installRes = MagiskModuleEngine.installZip(context, res.file)
                                                            Toast.makeText(context, if (installRes.startsWith("Error")) installRes else "${mod.name} updated — reboot to activate", Toast.LENGTH_LONG).show()
                                                        }
                                                        reloadModules()
                                                    } else {
                                                        Toast.makeText(context, context.getString(R.string.fmt_update_dl_failed, mod.name), Toast.LENGTH_LONG).show()
                                                    }
                                                }
                                            }
                                        }
                                    ) {
                                        Text(stringResource(R.string.update), color = Color(0xFFFF7A1A), fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                    }
                                }
                                // A release Sovereign pulled doesn't get its root page opened from here.
                                val webUi = webUis[mod.id]
                                if (webUi != null && mod.isEnabled && installedRevocation == null) {
                                    TextButton(onClick = { context.startActivity(WebUiActivity.intent(context, mod.id, mod.name, webUi)) }) {
                                        Text(stringResource(R.string.webui_open), color = Color(0xFFFF7A1A), fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                    }
                                }
                                if (mod.id in sovereignEngineModuleIds) {
                                    TextButton(
                                        onClick = { codeViewerModuleId = mod.id }
                                    ) {
                                        Text(stringResource(R.string.view_code), color = Color(0xFFF97316), fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                    }
                                }
                                TextButton(
                                    onClick = {
                                        coroutineScope.launch {
                                            val removeFailed = if (mod.id in sovereignEngineModuleIds) {
                                                !withContext(Dispatchers.IO) { ModuleEngine.markRemove(mod.id) }
                                            } else {
                                                RootShell.execute("touch /data/adb/modules/${mod.id}/remove").startsWith("Error")
                                            }
                                            if (removeFailed) {
                                                Toast.makeText(context, context.getString(R.string.fmt_couldnt_mark_removal, mod.name), Toast.LENGTH_SHORT).show()
                                            } else {
                                                Toast.makeText(context, context.getString(R.string.fmt_marked_removal, mod.name), Toast.LENGTH_SHORT).show()
                                            }
                                            reloadModules()
                                        }
                                    }
                                ) {
                                    Text(stringResource(R.string.remove_2), color = Color(0xFFF87171), fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text(stringResource(R.string.changes_take_effect_after_reboot), color = Color(0xFF9A97A3), fontSize = 12.sp)
        }

        codeViewerModuleId?.let { mid ->
            ModuleCodeViewerDialog(
                source = ModuleCodeSource.Installed(mid),
                onDismiss = { codeViewerModuleId = null }
            )
        }

        InfoCard(stringResource(R.string.lbl_virtual_spaces)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0xFF26262E))
                    .padding(4.dp),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(6.dp))
                        .background(if (selectedManager == SpaceManager.ROOT) Color(0xFFFF7A1A) else Color.Transparent)
                        .clickable { selectedManager = SpaceManager.ROOT }
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(stringResource(R.string.root_manager), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(6.dp))
                        .background(if (selectedManager == SpaceManager.SHIZUKU) Color(0xFFFF7A1A) else Color.Transparent)
                        .clickable { selectedManager = SpaceManager.SHIZUKU }
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(stringResource(R.string.shizuku), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }
            }
            Spacer(modifier = Modifier.height(12.dp))

            if (selectedManager == SpaceManager.ROOT) {
                rootSpaces.forEachIndexed { index, space ->
                    val modCount = space.moduleIds.size
                    val suCount = space.suPolicies.size
                    val statusText = if (space.isActive) tr(R.string.sv_active_modules_su_policies, modCount, suCount) else tr(R.string.sv_inactive_modules_su_policies, modCount, suCount)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                coroutineScope.launch {
                                    applyRootSpace(context, space, index, rootSpaces, { rootSpaces = it }, { reloadModules() }, { showRebootPromptDialog = true })
                                }
                            }
                            .padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            if (currentInterfaceStyle == "nightwire") {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    FitText(text = "${space.name} · ", color = currentTheme().bodyText, fontSize = 14.sp, softWrap = false, maxLines = 1)
                                    FitText(
                                        text = if (space.isActive) tr(R.string.sv_active) else tr(R.string.sv_inactive),
                                        color = if (space.isActive) Color(0xFF4ADE80) else Color(0xFFF87171),
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold,
                                        softWrap = false,
                                        maxLines = 1
                                    )
                                }
                                FitText(
                                    text = tr(R.string.sv_modules_su_policies, modCount, suCount),
                                    color = currentTheme().mutedText,
                                    fontSize = 12.sp,
                                    softWrap = false,
                                    maxLines = 1
                                )
                            } else {
                                Text(text = space.name, color = Color(0xFF9A97A3), fontSize = 14.sp)
                                Text(
                                    text = statusText,
                                    color = if (space.isActive) Color(0xFF4ADE80) else Color(0xFFF87171),
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                        TextButton(onClick = { assignDialogSpaceIndex = index }, contentPadding = PaddingValues(horizontal = 8.dp)) {
                            FitText(stringResource(R.string.assign_content), color = Color(0xFFFF7A1A), maxLines = 1, softWrap = false)
                        }
                    }
                }
            } else {
                shizukuSpaces.forEachIndexed { index, space ->
                    val spiritCount = space.spiritPolicies.size
                    val grantCount = space.shizukuGrants.size
                    val statusText = if (space.isActive) tr(R.string.sv_active_spirit_policies_grants, spiritCount, grantCount) else tr(R.string.sv_inactive_spirit_policies_grants, spiritCount, grantCount)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                coroutineScope.launch {
                                    applyShizukuSpace(context, space, index, shizukuSpaces, { shizukuSpaces = it }, {})
                                }
                            }
                            .padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            if (currentInterfaceStyle == "nightwire") {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    FitText(text = "${space.name} · ", color = currentTheme().bodyText, fontSize = 14.sp, softWrap = false, maxLines = 1)
                                    FitText(
                                        text = if (space.isActive) tr(R.string.sv_active) else tr(R.string.sv_inactive),
                                        color = if (space.isActive) Color(0xFF4ADE80) else Color(0xFFF87171),
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold,
                                        softWrap = false,
                                        maxLines = 1
                                    )
                                }
                                FitText(
                                    text = tr(R.string.sv_spirit_policies_grants, spiritCount, grantCount),
                                    color = currentTheme().mutedText,
                                    fontSize = 12.sp,
                                    softWrap = false,
                                    maxLines = 1
                                )
                            } else {
                                Text(text = space.name, color = Color(0xFF9A97A3), fontSize = 14.sp)
                                Text(
                                    text = statusText,
                                    color = if (space.isActive) Color(0xFF4ADE80) else Color(0xFFF87171),
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                        TextButton(onClick = { assignDialogSpaceIndex = index }, contentPadding = PaddingValues(horizontal = 8.dp)) {
                            FitText(stringResource(R.string.assign_content), color = Color(0xFFFF7A1A), maxLines = 1, softWrap = false)
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            Button(
                onClick = {
                    newSpaceName = ""
                    showNewSpaceDialog = true
                },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF26262E),
                    contentColor = Color.White
                ),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(text = stringResource(R.string.new_space), color = Color(0xFFFF7A1A), fontWeight = FontWeight.Bold)
            }
        }

        InfoCard(stringResource(R.string.lbl_module_store)) {
            StatusRow(stringResource(R.string.lbl_source), tr(R.string.sv_sovereign_repo_github), true)
            StatusRow(stringResource(R.string.lbl_webui_support), tr(R.string.yes), true)
            Spacer(modifier = Modifier.height(8.dp))
            ModuleStoreContent(onInstalled = reloadModules)
        }

        InfoCard(stringResource(R.string.lbl_root_app_store)) {
            var remoteApps by remember { mutableStateOf<List<RemoteRootApp>>(emptyList()) }
            var storeEntries by remember { mutableStateOf<List<RootAppStoreEntryUi>>(emptyList()) }
            var isLoadingStore by remember { mutableStateOf(true) }

            val loadStore: () -> Unit = {
                isLoadingStore = true
                coroutineScope.launch {
                    val apps = RootAppRepositoryClient.fetchApps()
                    remoteApps = apps
                    storeEntries = apps.map { app ->
                        val installedVer = RootAppInstaller.installedVersionName(context, app.packageName)
                        app.toUiEntry(installedVer)
                    }
                    isLoadingStore = false
                }
            }

            LaunchedEffect(Unit) {
                loadStore()
            }

            if (isLoadingStore) {
                Text(stringResource(R.string.loading_catalog_2), color = Color(0xFF9A97A3), fontSize = 14.sp)
            } else if (storeEntries.isEmpty()) {
                Text(stringResource(R.string.could_not_load_the_catalog_check_your_connection), color = Color(0xFF9A97A3), fontSize = 14.sp)
                Spacer(modifier = Modifier.height(8.dp))
                Button(onClick = loadStore) { Text(stringResource(R.string.retry)) }
            } else {
                RootAppStoreContent(
                    accent = Color(0xFFFF7A1A),
                    entries = storeEntries,
                    onInstallClick = { uiEntry ->
                        val app = remoteApps.find { it.packageName == uiEntry.packageName }
                        if (app != null) {
                            coroutineScope.launch {
                                val msg = RootAppInstaller.installVerified(context, app)
                                Toast.makeText(context, msg.message, Toast.LENGTH_SHORT).show()
                                loadStore()
                            }
                        }
                    },
                    onOpenSourceClick = { uiEntry ->
                        val app = remoteApps.find { it.packageName == uiEntry.packageName }
                        val url = app?.sourceUrl ?: uiEntry.packageName
                        try {
                            val intent = Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url))
                            context.startActivity(intent)
                        } catch (e: Exception) { }
                    }
                )
            }
        }
    }
}

@Composable
fun SovereignNewsprintHome(onNavigateToTab: (Int) -> Unit = {}) {
    val ink = Color(0xFF1C1917)
    val red = Color(0xFFC81E1E)
    val muted = Color(0xFF78716C)
    val rule = Color(0xFFD6CFC2)
    var rootGood by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { rootGood = RootShell.isRooted() }
    val today = remember { localDateFormat("yMMMMEEEEd").format(java.util.Date()) }
    Column(
        modifier = Modifier.fillMaxSize().background(Color.Transparent).padding(20.dp).verticalScroll(rememberTabScroll("home_newsprint")).padding(bottom = 96.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(text = stringResource(R.string.the_sovereign_daily), color = red, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 3.sp)
        Spacer(modifier = Modifier.height(6.dp))
        Text(text = stringResource(R.string.sovereign), color = ink, fontSize = 42.sp, fontWeight = FontWeight.Black, fontFamily = FontFamily.Serif, letterSpacing = 2.sp)
        Spacer(modifier = Modifier.height(8.dp))
        Box(modifier = Modifier.fillMaxWidth().height(3.dp).background(ink))
        Spacer(modifier = Modifier.height(6.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(text = today, color = muted, fontSize = 11.sp)
            Text(text = stringResource(R.string.beta_edition), color = muted, fontSize = 11.sp)
        }
        Spacer(modifier = Modifier.height(6.dp))
        Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(ink))
        Spacer(modifier = Modifier.height(16.dp))
        Box(modifier = Modifier.fillMaxWidth()) {
            MascotEggs(rooted = rootGood, modifier = Modifier.align(Alignment.Center).size(96.dp).clip(CircleShape))
            Box(modifier = Modifier.align(Alignment.CenterStart)) { HomePowerButton(accentColor = red) }
        }
        Spacer(modifier = Modifier.height(12.dp))
        Text(text = stringResource(R.string.your_phone_your_rules), color = ink, fontSize = 26.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Serif)
        Spacer(modifier = Modifier.height(8.dp))
        Text(text = stringResource(R.string.the_root_toolkit_that_answers_to_its_owner_print), color = muted, fontSize = 13.sp)
        Spacer(modifier = Modifier.height(16.dp))
        Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(rule))
        Row(modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(text = stringResource(R.string.android), color = muted, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                Text(text = Build.VERSION.RELEASE, color = ink, fontSize = 18.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Serif)
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(text = stringResource(R.string.channel), color = muted, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                Text(text = BuildConfig.CHANNEL.uppercase(), color = ink, fontSize = 18.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Serif)
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(text = stringResource(R.string.version), color = muted, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                Text(text = BuildConfig.VERSION_NAME, color = ink, fontSize = 18.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Serif)
            }
        }
        Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(rule))
        Spacer(modifier = Modifier.height(16.dp))
        Text(text = stringResource(R.string.inside_this_edition), color = ink, fontSize = 14.sp, fontWeight = FontWeight.Black, letterSpacing = 2.sp, modifier = Modifier.fillMaxWidth())
        Spacer(modifier = Modifier.height(8.dp))
        val sections = listOf(
            Triple(tr(R.string.nav_boost), tr(R.string.sv_tune_the_phone_to_the_max), 1),
            Triple(tr(R.string.lbl_modules), tr(R.string.sv_extend_its_powers), 2),
            Triple(tr(R.string.lbl_throne), tr(R.string.sv_root_slots_and_survival), 3),
            Triple(tr(R.string.lbl_spirit_link), tr(R.string.sv_the_system_bridge), 4),
            Triple(tr(R.string.nav_tools), tr(R.string.sv_power_tools_for_power_users_2), 5),
            Triple(tr(R.string.settings), tr(R.string.sv_make_it_yours_2), 6)
        )
        sections.forEach { (name, desc, tab) ->
            Row(
                modifier = Modifier.fillMaxWidth().clickable { onNavigateToTab(tab) }.padding(vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = name, color = ink, fontSize = 17.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Serif)
                    Text(text = desc, color = muted, fontSize = 12.sp)
                }
                Text(text = "p. ${tab + 1}", color = red, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
            Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(rule))
        }
        Spacer(modifier = Modifier.height(16.dp))
        Text(text = stringResource(R.string.printed_by_foxthrone_labs_ai_help_credited_openl), color = muted, fontSize = 11.sp)
    }
}


@Composable
fun DiscordInviteCard() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE) }
    val versionName = remember {
        try {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: ""
        } catch (e: Exception) {
            ""
        }
    }
    var dismissedFor by remember { mutableStateOf(prefs.getString("discord_card_dismissed_for", "") ?: "") }
    if (dismissedFor == versionName) return
    val uriHandler = LocalUriHandler.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(
                androidx.compose.ui.graphics.Brush.linearGradient(
                    listOf(Color(0xFF5865F2), Color(0xFF4752C4))
                )
            )
            .padding(16.dp)
    ) {
        Text(
            text = "\u2715",
            color = Color(0xFFC7CDFB),
            fontSize = 15.sp,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .clickable {
                    prefs.edit().putString("discord_card_dismissed_for", versionName).apply()
                    dismissedFor = versionName
                }
                .padding(4.dp)
        )
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = stringResource(R.string.discord_card_title),
                color = Color(0xFFFEFEFF),
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.discord_card_body),
                color = Color(0xFFE0E3FC),
                fontSize = 13.sp
            )
            Spacer(modifier = Modifier.height(12.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color.White)
                    .clickable {
                        try {
                            uriHandler.openUri("https://discord.gg/aVzGAb6dW9")
                        } catch (e: Exception) {
                        }
                    }
                    .padding(vertical = 9.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = stringResource(R.string.discord_card_join),
                    color = Color(0xFF4752C4),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
fun SovereignHome(onNavigateToTab: (Int) -> Unit = {}) {
    Column(modifier = Modifier.fillMaxSize()) {
        DiscordInviteCard()
        Box(modifier = Modifier.weight(1f)) {
        if (currentInterfaceStyle == "citadel") {
            SovereignCitadelHome(onNavigateToTab = onNavigateToTab)
        } else if (currentInterfaceStyle == "citadel_secure_code") {
            SovereignSecureCodeHome(onNavigateToTab = onNavigateToTab)
        } else if (currentInterfaceStyle == "awakened") {
            SovereignAwakenedHome()
        } else if (currentInterfaceStyle == "standard") {
            StandardHome(onNavigateToTab = onNavigateToTab, onOpenVault = {})
        } else if (currentInterfaceStyle == "nightwire") {
            SovereignNightwireHome(onNavigateToTab = onNavigateToTab)
        } else if (currentInterfaceStyle == "greenterminal") {
            SovereignGreenTerminalHome(onNavigateToTab = onNavigateToTab)
        } else if (currentInterfaceStyle == "crest") {
            SovereignCrestHome(onNavigateToTab = onNavigateToTab)
        } else if (currentInterfaceStyle == "tactical") {
            SovereignTacticalHome(onNavigateToTab = onNavigateToTab)
        } else if (currentInterfaceStyle == "netrunner") {
            SovereignNetrunnerHome(onNavigateToTab = onNavigateToTab)
        } else if (currentInterfaceStyle == "sunset") {
            SovereignSunsetHome(onNavigateToTab = onNavigateToTab)
        } else if (currentInterfaceStyle == "newsprint") {
            SovereignNewsprintHome(onNavigateToTab = onNavigateToTab)
        } else if (currentInterfaceStyle == "prism") {
            SovereignPrismHome(onNavigateToTab = onNavigateToTab)
        } else {
            SovereignHomeContent(onNavigateToPatch = {})
        }
        }
    }
}

@Composable
fun AwakenedStatRow(label: String, value: String, fillPct: Float) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            M3Text(text = "[$label]", color = Color(0xFF7DD3FC), fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
            Spacer(modifier = Modifier.weight(1f))
            FitText(text = value, color = Color(0xFFE0F2FE), fontSize = 12.sp, maxLines = 1, softWrap = false)
        }
        Spacer(modifier = Modifier.height(4.dp))
        Box(modifier = Modifier.fillMaxWidth().height(8.dp).clip(CutCornerShape(3.dp)).background(Color(0xFF050816))) {
            Box(modifier = Modifier.fillMaxWidth(fillPct.coerceIn(0f, 1f)).fillMaxHeight().background(androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(Color(0xFF0EA5E9), Color(0xFFA78BFA)))))
        }
    }
}

@Composable
fun AwakenedSegmentedBar(fillPct: Float, segments: Int = 14, color: Color = Color(0xFF38BDF8)) {
    val filled = (fillPct.coerceIn(0f, 1f) * segments).toInt()
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        repeat(segments) { i ->
            Box(modifier = Modifier.weight(1f).height(10.dp).clip(CutCornerShape(2.dp)).background(if (i < filled) color else Color(0xFF131E3D)))
        }
    }
}

@Composable
fun AwakenedSectionHeader(title: String, expanded: Boolean, onToggle: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable { onToggle() }.padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        M3Text(text = title, color = Color(0xFF7DD3FC), fontSize = 14.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
        Spacer(modifier = Modifier.weight(1f))
        M3Text(text = if (expanded) "▾" else "▸", color = Color(0xFF7DD3FC), fontSize = 16.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun AwakenedRankCrest(rankLetter: String, sizeDp: Int = 104) {
    Box(modifier = Modifier.size(sizeDp.dp), contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val cx = w / 2f
            val wingColor = Color(0xFF38BDF8)
            for (side in listOf(-1f, 1f)) {
                for (i in 0..2) {
                    val yBase = h * (0.34f + i * 0.13f)
                    val len = w * (0.30f - i * 0.055f)
                    val feather = Path().apply {
                        moveTo(cx + side * w * 0.15f, yBase + h * 0.09f)
                        quadraticBezierTo(cx + side * (w * 0.15f + len * 0.6f), yBase - h * 0.10f, cx + side * (w * 0.15f + len), yBase - h * (0.15f - i * 0.02f))
                        quadraticBezierTo(cx + side * (w * 0.15f + len * 0.55f), yBase + h * 0.02f, cx + side * w * 0.15f, yBase + h * 0.09f)
                        close()
                    }
                    drawPath(feather, color = wingColor.copy(alpha = 0.55f - i * 0.12f))
                }
            }
            val sw = w * 0.44f
            val sh = h * 0.64f
            val left = cx - sw / 2f
            val top = h * 0.13f
            val shield = Path().apply {
                moveTo(left, top)
                lineTo(left + sw, top)
                lineTo(left + sw, top + sh * 0.55f)
                quadraticBezierTo(left + sw, top + sh * 0.88f, cx, top + sh)
                quadraticBezierTo(left, top + sh * 0.88f, left, top + sh * 0.55f)
                close()
            }
            drawPath(shield, color = Color(0xFF131E3D))
            drawPath(shield, color = Color(0xFF60A5FA), style = Stroke(width = 2.dp.toPx()))
            val inset = 5.dp.toPx()
            val inner = Path().apply {
                moveTo(left + inset, top + inset)
                lineTo(left + sw - inset, top + inset)
                lineTo(left + sw - inset, top + sh * 0.55f)
                quadraticBezierTo(left + sw - inset, top + sh * 0.86f, cx, top + sh - inset)
                quadraticBezierTo(left + inset, top + sh * 0.86f, left + inset, top + sh * 0.55f)
                close()
            }
            drawPath(inner, color = Color(0xFF38BDF8).copy(alpha = 0.6f), style = Stroke(width = 1.dp.toPx()))
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            M3Text(text = rankLetter, color = Color(0xFF7DD3FC), fontSize = 30.sp, fontWeight = FontWeight.Bold)
            M3Text(text = tr(R.string.auto_rank).uppercase(), color = Color(0xFFC084FC), fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 3.sp)
        }
    }
}

data class AwakenedQuestDef(
    val icon: String,
    val code: String,
    val flavor: String
)

/** [live]: the real state, for a switch that can read it; null keeps the row's own. */
@Composable
fun AwakenedQuestRow(icon: String, code: String, flavor: String, live: Boolean? = null, onToggle: (Boolean) -> Unit) {
    var isOn by remember(live) { mutableStateOf(live ?: false) }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(CutCornerShape(9.dp))
            .background(Color(0xFF101A38).copy(alpha = 0.9f))
            .border(1.dp, if (isOn) Color(0xFF38BDF8).copy(alpha = 0.8f) else Color(0xFF60A5FA).copy(alpha = 0.32f), CutCornerShape(9.dp))
            .clickable {
                isOn = !isOn
                onToggle(isOn)
            }
            .padding(horizontal = 8.dp, vertical = 8.dp)
    ) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CutCornerShape(6.dp))
                    .background(Color(0xFF38BDF8).copy(alpha = 0.12f))
                    .border(1.dp, Color(0xFF38BDF8).copy(alpha = 0.35f), CutCornerShape(6.dp)),
                contentAlignment = Alignment.Center
            ) {
                M3Text(text = icon, fontSize = 13.sp)
            }
            Spacer(modifier = Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                FitText(text = "[${questLabel(androidx.compose.ui.platform.LocalContext.current, code)}]", color = Color(0xFFE0F2FE), fontSize = 10.5.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.5.sp, maxLines = 1, softWrap = false)
                FitText(text = flavor, color = Color(0xFFC084FC), fontSize = 7.5.sp, letterSpacing = 0.5.sp, maxLines = 1, softWrap = false)
            }
            Spacer(modifier = Modifier.width(6.dp))
            Box(
                modifier = Modifier
                    .width(38.dp)
                    .height(20.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(
                        if (isOn) androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(Color(0xFF7C3AED), Color(0xFF0EA5E9)))
                        else androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(Color(0xFF050816), Color(0xFF050816)))
                    )
                    .border(1.dp, if (isOn) Color(0xFF38BDF8) else Color(0xFF3D4E73), RoundedCornerShape(11.dp))
                    .padding(3.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(14.dp)
                        .align(if (isOn) Alignment.CenterEnd else Alignment.CenterStart)
                        .clip(CircleShape)
                        .background(if (isOn) Color(0xFF22D3EE) else Color.Transparent)
                        .border(1.dp, if (isOn) Color(0xFF22D3EE) else Color(0xFF5F7195), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    if (isOn) {
                        M3Text(text = "✓", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}


data class FoxgateSpellData(
    val label: String,
    val command: String,
    val icon: String,
    val color: Color,
    val isDanger: Boolean
)

fun drawEyeFlareGlints(
    drawScope: androidx.compose.ui.graphics.drawscope.DrawScope,
    boxSize: androidx.compose.ui.geometry.Size,
    scale: Float,
    secondaryColor: Color
) {
    if (scale <= 0f) return
    val leftEye = Offset(boxSize.width * 0.38f, boxSize.height * 0.38f)
    val rightEye = Offset(boxSize.width * 0.62f, boxSize.height * 0.38f)
    val glintSize = with(drawScope) { 6.dp.toPx() } * scale

    for (eye in listOf(leftEye, rightEye)) {
        drawScope.drawLine(
            color = secondaryColor.copy(alpha = scale),
            start = Offset(eye.x - glintSize, eye.y),
            end = Offset(eye.x + glintSize, eye.y),
            strokeWidth = with(drawScope) { 2.dp.toPx() }
        )
        drawScope.drawLine(
            color = secondaryColor.copy(alpha = scale),
            start = Offset(eye.x, eye.y - glintSize),
            end = Offset(eye.x, eye.y + glintSize),
            strokeWidth = with(drawScope) { 2.dp.toPx() }
        )
        drawScope.drawCircle(
            color = Color.White.copy(alpha = scale),
            radius = with(drawScope) { 1.5.dp.toPx() } * scale,
            center = eye
        )
    }
}

fun drawNineTails(
    drawScope: androidx.compose.ui.graphics.drawscope.DrawScope,
    center: Offset,
    maxRadius: Float,
    openProgress: Float,
    accentColor: Color,
    secondaryColor: Color
) {
    val tailCount = 9
    val angles = floatArrayOf(-70f, -52.5f, -35f, -17.5f, 0f, 17.5f, 35f, 52.5f, 70f)

    for (i in 0 until tailCount) {
        val staggerStart = (i * 0.03f)
        val tailProgress = ((openProgress - staggerStart) / (1f - staggerStart)).coerceIn(0f, 1f)
        if (tailProgress <= 0f) continue

        val angleRad = Math.toRadians((angles[i] - 90f).toDouble())
        val tailLen = maxRadius * 0.95f * tailProgress
        val tipX = center.x + (tailLen * Math.cos(angleRad)).toFloat()
        val tipY = center.y + (tailLen * Math.sin(angleRad)).toFloat()

        val perpAngle = angleRad + Math.PI / 2.0
        val baseWidth = with(drawScope) { 14.dp.toPx() } * tailProgress
        val midWidth = with(drawScope) { 8.dp.toPx() } * tailProgress

        val leftBaseX = center.x + (baseWidth * Math.cos(perpAngle)).toFloat()
        val leftBaseY = center.y + (baseWidth * Math.sin(perpAngle)).toFloat()
        val rightBaseX = center.x - (baseWidth * Math.cos(perpAngle)).toFloat()
        val rightBaseY = center.y - (baseWidth * Math.sin(perpAngle)).toFloat()

        val midLen = tailLen * 0.55f
        val midCenterX = center.x + (midLen * Math.cos(angleRad)).toFloat()
        val midCenterY = center.y + (midLen * Math.sin(angleRad)).toFloat()

        val leftMidX = midCenterX + (midWidth * Math.cos(perpAngle)).toFloat()
        val leftMidY = midCenterY + (midWidth * Math.sin(perpAngle)).toFloat()
        val rightMidX = midCenterX - (midWidth * Math.cos(perpAngle)).toFloat()
        val rightMidY = midCenterY - (midWidth * Math.sin(perpAngle)).toFloat()

        val path = Path().apply {
            moveTo(leftBaseX, leftBaseY)
            quadraticTo(leftMidX, leftMidY, tipX, tipY)
            quadraticTo(rightMidX, rightMidY, rightBaseX, rightBaseY)
            close()
        }

        drawScope.drawPath(
            path = path,
            color = accentColor.copy(alpha = 0.30f * tailProgress)
        )

        drawScope.drawCircle(
            color = secondaryColor.copy(alpha = 0.85f * tailProgress),
            radius = with(drawScope) { 3.5.dp.toPx() } * tailProgress,
            center = Offset(tipX, tipY)
        )
    }
}

fun drawOrbitingOrbs(
    drawScope: androidx.compose.ui.graphics.drawscope.DrawScope,
    center: Offset,
    orbitRadius: Float,
    rotationDeg: Float,
    accentColor: Color,
    secondaryColor: Color
) {
    val orbs = listOf(
        Pair(0f, Triple(with(drawScope) { 9.dp.toPx() }, accentColor, 3)),
        Pair(180f, Triple(with(drawScope) { 6.dp.toPx() }, secondaryColor, 3))
    )

    for ((baseAngle, config) in orbs) {
        val (orbRadius, color, trailCount) = config

        for (t in trailCount downTo 1) {
            val trailAngleDeg = rotationDeg + baseAngle - (t * 8f)
            val trailRad = Math.toRadians(trailAngleDeg.toDouble())
            val tx = center.x + (orbitRadius * Math.cos(trailRad)).toFloat()
            val ty = center.y + (orbitRadius * Math.sin(trailRad)).toFloat()
            val trailAlpha = when (t) {
                1 -> 0.60f
                2 -> 0.25f
                else -> 0.10f
            }
            val trailRadius = orbRadius * (1f - t * 0.2f)

            drawScope.drawCircle(
                color = color.copy(alpha = trailAlpha),
                radius = trailRadius,
                center = Offset(tx, ty)
            )
        }

        val orbAngleDeg = rotationDeg + baseAngle
        val orbRad = Math.toRadians(orbAngleDeg.toDouble())
        val ox = center.x + (orbitRadius * Math.cos(orbRad)).toFloat()
        val oy = center.y + (orbitRadius * Math.sin(orbRad)).toFloat()

        drawScope.drawCircle(
            color = color,
            radius = orbRadius,
            center = Offset(ox, oy)
        )
    }
}

@Composable
fun HomePowerButton(
    accentColor: Color = sovereignAccent
) {
    val context = LocalContext.current
    val theme = currentTheme()
    val effectiveAccent = if (accentColor != sovereignAccent) accentColor else theme.accent
    val effectiveSecondary = theme.secondaryAccent

    val prefs = remember { context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE) }

    var isPortalOpen by remember { mutableStateOf(false) }
    var isCasting by remember { mutableStateOf(false) }
    var castProgress by remember { mutableFloatStateOf(0f) }


    val coroutineScope = rememberCoroutineScope()

    val fxEyeFlare = remember(isPortalOpen, isCasting) { prefs.getBoolean("foxgate_fx_eyeflare", true) }

    fun startCastAndOpenPortal() {
        if (isCasting || isPortalOpen) return
        isCasting = true
        coroutineScope.launch {
            val anim = Animatable(0f)
            launch {
                anim.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(durationMillis = 200, easing = LinearEasing)
                ) {
                    castProgress = value
                }
                isCasting = false
                castProgress = 0f
            }
            kotlinx.coroutines.delay(120)
            isPortalOpen = true
        }
    }

    Box(
        modifier = Modifier
            .size(44.dp)
            .clickable(
                onClickLabel = tr(R.string.sv_open_foxgate),
                onClick = { startCastAndOpenPortal() }
            ),
        contentAlignment = Alignment.Center
    ) {
        if (isCasting) {
            FoxgateParticles(
                progress = castProgress,
                accentColor = effectiveAccent,
                secondaryColor = effectiveSecondary
            )
        }

        val scale = if (isCasting) 1.0f + (0.15f * (1f - kotlin.math.abs(castProgress - 0.5f) * 2f)) else 1.0f
        Box(contentAlignment = Alignment.Center) {
            Image(
                painter = painterResource(id = R.drawable.fox_logo),
                contentDescription = tr(R.string.sv_open_foxgate),
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(44.dp)
                    .graphicsLayer(scaleX = scale, scaleY = scale)
                    .clip(CircleShape)
                    .border(2.dp, effectiveAccent, CircleShape)
            )
            if (isCasting && fxEyeFlare) {
                Canvas(modifier = Modifier.size(44.dp)) {
                    val glintScale = (1f - kotlin.math.abs(castProgress - 0.5f) * 2f).coerceIn(0f, 1f)
                    drawEyeFlareGlints(this, size, glintScale, effectiveSecondary)
                }
            }
        }

        Box(
            modifier = Modifier
                .size(5.dp)
                .align(Alignment.TopEnd)
                .padding(top = 4.dp, end = 4.dp)
                .background(effectiveSecondary, CircleShape)
        )
    }

    if (isPortalOpen) {
        FoxgateSession(
            accentColor = effectiveAccent,
            secondaryColor = effectiveSecondary,
            onClose = { isPortalOpen = false }
        )
    }
}

/**
 * The Foxgate and its "Cast …?" confirm. Opened by the fox on Home, and by holding
 * the power button once the Foxgate power menu is on (PowerMenuActivity). Spells in
 * spellsBefore / spellsAfter join the reboots; one whose command starts with "@" is
 * handed to onSpecial instead of being run. onClose runs when the gate closes,
 * whether a spell was cast or not.
 */
@Composable
internal fun FoxgateSession(
    accentColor: Color,
    secondaryColor: Color,
    onClose: () -> Unit,
    spellsBefore: List<FoxgateSpellData> = emptyList(),
    spellsAfter: List<FoxgateSpellData> = emptyList(),
    onSpecial: (String) -> Unit = {},
    // On the lock screen: every action asks for the Sovereign lock code first.
    locked: Boolean = false
) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE) }
    val coroutineScope = rememberCoroutineScope()
    var isPortalOpen by remember { mutableStateOf(true) }
    var pendingRebootName by remember { mutableStateOf<String?>(null) }
    var pendingRebootCommand by remember { mutableStateOf<String?>(null) }
    var isSafeModeChecked by remember { mutableStateOf(false) }
    val fxTails = remember { prefs.getBoolean("foxgate_fx_tails", true) }
    val fxDanger = remember { prefs.getBoolean("foxgate_fx_danger", true) }
    val fxTeleport = remember { prefs.getBoolean("foxgate_fx_teleport", true) }
    val fxEyeFlare = remember { prefs.getBoolean("foxgate_fx_eyeflare", true) }
    val fxRunes = remember { prefs.getBoolean("foxgate_fx_runes", true) }
    val fxOrbs = remember { prefs.getBoolean("foxgate_fx_orbs", true) }
    // A design picked in the Designs tab colours the Foxgate; none keeps the app's colours.
    val design = remember { PowerMenuPresets.chosen(context) }
    val layout = remember { PowerMenuLayouts.chosen(context, design) }
    val accent = design?.accent ?: accentColor
    val secondary = design?.secondary ?: secondaryColor
    var pendingSafeMode by remember { mutableStateOf<Boolean?>(null) }
    var explainSafeMode by remember { mutableStateOf(false) }
    fun setSafeMode(on: Boolean) {
        isSafeModeChecked = on
        coroutineScope.launch {
            if (!SafeMode.set(context, on)) {
                isSafeModeChecked = !on
                android.widget.Toast.makeText(context, tr(R.string.safe_mode_failed), android.widget.Toast.LENGTH_LONG).show()
            }
        }
    }
    // Turning it on explains first what the next restart will do.
    fun askSafeMode(on: Boolean) { if (on) explainSafeMode = true else setSafeMode(false) }

    LaunchedEffect(Unit) {
        isSafeModeChecked = SafeMode.isSet()
    }

    // January door (Last Year's Ghost): the gate counts its own
    // openings — open, close, open again arms her, and holding the fox
    // while she is armed calls her up (see JanuaryEggTriggers.kt).
    var ghostFound by remember { mutableStateOf(false) }
    DisposableEffect(Unit) {
        JanuaryGhost.noteOpened(context)
        onDispose { JanuaryGhost.noteClosed(context) }
    }
    if (ghostFound) {
        BetaEggOutcome("last-years-ghost", onDismiss = { ghostFound = false })
    }

    if (isPortalOpen) {
        FoxgatePortalOverlay(
            accentColor = accent,
            secondaryColor = secondary,
            fxTails = fxTails,
            fxDanger = fxDanger,
            fxEyeFlare = fxEyeFlare,
            fxRunes = fxRunes,
            fxOrbs = fxOrbs,
            fxTeleport = fxTeleport,
            wheel = layout.id != "list",
            backdrop = design?.background,
            design = design,
            layoutId = layout.id,
            isSafeModeChecked = isSafeModeChecked,
            onSafeModeToggle = { newChecked ->
                if (locked) pendingSafeMode = newChecked else askSafeMode(newChecked)
            },
            onSelectSpell = { label, cmd ->
                isPortalOpen = false
                if (cmd.startsWith("@")) {
                    onSpecial(cmd)
                } else {
                    pendingRebootName = label
                    pendingRebootCommand = cmd
                }
            },
            onDismiss = {
                isPortalOpen = false
                onClose()
            },
            spellsBefore = spellsBefore,
            spellsAfter = spellsAfter,
            onFoxLongPress = {
                if (JanuaryGhost.tryFoxLongPress(context)) ghostFound = true
            }
        )
    }
    pendingSafeMode?.let { want ->
        FoxgateLockDialog(
            title = tr(R.string.sv_safe_mode_ward),
            onPass = { pendingSafeMode = null; askSafeMode(want) },
            onCancel = { pendingSafeMode = null }
        )
    }
    if (explainSafeMode) {
        ConfirmActionDialog(
            title = tr(R.string.sv_safe_mode_ward),
            message = tr(R.string.safe_mode_explain),
            confirmText = tr(R.string.safe_mode_turn_on),
            onConfirm = { explainSafeMode = false; setSafeMode(true) },
            onDismiss = { explainSafeMode = false }
        )
    }
    if (locked && pendingRebootName != null && pendingRebootCommand != null) {
        FoxgateLockDialog(
            title = tr(R.string.sv_cast, pendingRebootName!!),
            onPass = {
                val cmd = pendingRebootCommand!!
                pendingRebootName = null
                pendingRebootCommand = null
                coroutineScope.launch {
                    RootShell.execute(cmd)
                    onClose()
                }
            },
            onCancel = {
                pendingRebootName = null
                pendingRebootCommand = null
                onClose()
            }
        )
    } else if (pendingRebootName != null && pendingRebootCommand != null) {
        val spellTitle = pendingRebootName!!
        AlertDialog(
            onDismissRequest = {
                pendingRebootName = null
                pendingRebootCommand = null
                onClose()
            },
            title = {
                M3Text(
                    text = tr(R.string.sv_cast, spellTitle),
                    color = Color.White,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                M3Text(
                    text = stringResource(R.string.fmt_confirm_execute, spellTitle),
                    color = Color.Gray,
                    fontSize = 14.sp
                )
            },
            containerColor = currentTheme().cardFill,
            confirmButton = {
                TextButton(
                    onClick = {
                        val cmd = pendingRebootCommand!!
                        pendingRebootName = null
                        pendingRebootCommand = null
                        coroutineScope.launch {
                            RootShell.execute(cmd)
                            onClose()
                        }
                    }
                ) {
                    M3Text(
                        tr(if (pendingRebootCommand == "reboot -p") R.string.pm_power_off_now else R.string.reboot_now),
                        color = Color(0xFFEF4444), fontWeight = FontWeight.Bold
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        pendingRebootName = null
                        pendingRebootCommand = null
                        onClose()
                    }
                ) {
                    M3Text(tr(R.string.cancel), color = Color.Gray)
                }
            }
        )
    }
}

@Composable
private fun FoxgateParticles(
    progress: Float,
    accentColor: Color,
    secondaryColor: Color
) {
    Canvas(modifier = Modifier.size(100.dp)) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val alpha = (1f - progress).coerceIn(0f, 1f)
        val particleCount = 12

        for (i in 0 until particleCount) {
            val angleDeg = i * 30f + ((i * 7) % 15)
            val angleRad = Math.toRadians(angleDeg.toDouble())
            val maxDistance = (28 + ((i * 13) % 16)).dp.toPx()
            val currentDist = maxDistance * progress
            val px = center.x + (currentDist * Math.cos(angleRad)).toFloat()
            val py = center.y + (currentDist * Math.sin(angleRad)).toFloat()
            val color = if (i % 2 == 0) accentColor else secondaryColor
            val radius = (2.5f + (i % 3)).dp.toPx()

            drawCircle(
                color = color.copy(alpha = alpha),
                radius = radius,
                center = Offset(px, py)
            )
        }
    }
}

@Composable
internal fun FoxgatePortalOverlay(
    accentColor: Color,
    secondaryColor: Color,
    fxTails: Boolean,
    fxDanger: Boolean,
    fxEyeFlare: Boolean,
    fxRunes: Boolean,
    fxOrbs: Boolean,
    fxTeleport: Boolean,
    isSafeModeChecked: Boolean,
    onSafeModeToggle: (Boolean) -> Unit,
    onSelectSpell: (String, String) -> Unit,
    onDismiss: () -> Unit,
    spellsBefore: List<FoxgateSpellData> = emptyList(),
    spellsAfter: List<FoxgateSpellData> = emptyList(),
    // A design's ring layout (Vulpine Pink, Kitsune): round buttons around the fox.
    wheel: Boolean = false,
    backdrop: Color? = null,
    // The design's own moving background (FoxgateEffects.kt), behind either layout.
    design: PowerMenuPreset? = null,
    // The menu's shape (PowerMenuLayouts.kt): "radial", "list", or an arranged layout.
    layoutId: String = "list",
    // Holding the fox, as opposed to tapping it (which closes): the
    // January ghost door listens here. Defaulted so other callers
    // of the overlay keep today's behaviour.
    onFoxLongPress: () -> Unit = {}
) {
    val spells = remember(fxDanger, spellsBefore, spellsAfter) {
        spellsBefore + listOf(
            FoxgateSpellData(tr(R.string.reboot), "reboot", "🔄", accentColor, isDanger = false),
            FoxgateSpellData(tr(R.string.sv_reboot_to_recovery), "reboot recovery", "🛠️", if (fxDanger) secondaryColor else accentColor, isDanger = false),
            FoxgateSpellData(tr(R.string.sv_reboot_to_bootloader), "reboot bootloader", "⚡", if (fxDanger) secondaryColor else accentColor, isDanger = false),
            FoxgateSpellData(tr(R.string.sv_reboot_to_download), "reboot download", "📥", if (fxDanger) Color(0xFFEF4444) else accentColor, isDanger = fxDanger),
            FoxgateSpellData(tr(R.string.sv_reboot_to_edl), "reboot edl", "🔒", if (fxDanger) Color(0xFFEF4444) else accentColor, isDanger = fxDanger)
        ) + spellsAfter
    }
    var isClosing by remember { mutableStateOf(false) }
    val portalScaleAnim = remember { Animatable(0f) }
    val coroutineScope = rememberCoroutineScope()


    LaunchedEffect(Unit) {
        portalScaleAnim.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 330, easing = FastOutSlowInEasing)
        )
    }

    fun animateClose(onComplete: () -> Unit) {
        if (isClosing) return
        isClosing = true
        coroutineScope.launch {
            portalScaleAnim.animateTo(
                targetValue = 0f,
                animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing)
            )
            onComplete()
        }
    }

    Dialog(
        onDismissRequest = { animateClose(onDismiss) },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = true
        )
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(backdrop?.copy(alpha = 0.96f) ?: Color.Black.copy(alpha = 0.55f))
                .clickable { animateClose(onDismiss) },
            contentAlignment = Alignment.Center
        ) {
            val currentScale = portalScaleAnim.value
            // Fox Teleport's portal sits above the buttons, so they move down to make room.
            var listHeight by remember { mutableStateOf(0.dp) }
            val localDensity = LocalDensity.current
            // An arranged layout is fitted around the portal instead (FoxgateFit.kt).
            val arranged = if (layoutId == "radial" || layoutId == "list") null
                else rememberFoxgateFit(layoutId, spells, maxWidth, maxHeight, fxTeleport)
            val room = when {
                arranged != null -> arranged.portal
                !fxTeleport -> null
                layoutId != "list" -> FoxTeleport.room(maxWidth.value, maxHeight.value, foxgateWheelHalf(maxWidth).value, 132f)
                listHeight > 0.dp -> FoxTeleport.room(maxWidth.value, maxHeight.value, listHeight.value / 2f, 34f)
                else -> null
            }
            val shift = (room?.shift ?: 0f).dp

            if (design != null) {
                FoxgateAmbient(
                    effect = design.effect, accent = design.accent, secondary = design.secondary,
                    ring = design.ring, alpha = currentScale
                )
            }

            if (layoutId == "radial") {
                FoxgateWheel(
                    scale = currentScale,
                    spells = spells,
                    accentColor = accentColor,
                    secondaryColor = secondaryColor,
                    fxTails = fxTails,
                    fxRunes = fxRunes,
                    fxOrbs = fxOrbs,
                    fxEyeFlare = fxEyeFlare,
                    shift = shift,
                    isSafeModeChecked = isSafeModeChecked,
                    onSafeModeToggle = onSafeModeToggle,
                    onPick = { spell -> animateClose { onSelectSpell(spell.label, spell.command) } },
                    onClose = { animateClose(onDismiss) },
                    onFoxLongPress = onFoxLongPress
                )
            } else if (arranged != null) {
                FoxgateArranged(
                    layoutId = layoutId,
                    fit = arranged,
                    scale = currentScale,
                    spells = spells,
                    accentColor = accentColor,
                    secondaryColor = secondaryColor,
                    fxRunes = fxRunes,
                    fxOrbs = fxOrbs,
                    fxEyeFlare = fxEyeFlare,
                    isSafeModeChecked = isSafeModeChecked,
                    onSafeModeToggle = onSafeModeToggle,
                    onPick = { spell -> animateClose { onSelectSpell(spell.label, spell.command) } },
                    onClose = { animateClose(onDismiss) },
                    onFoxLongPress = onFoxLongPress
                )
            } else
            Box(
                modifier = Modifier
                    .offset(y = shift)
                    .size(310.dp)
                    .graphicsLayer(scaleX = currentScale, scaleY = currentScale, alpha = currentScale.coerceIn(0f, 1f))
                    .clickable(enabled = false) {},
                contentAlignment = Alignment.Center
            ) {
                if (fxTails) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val center = Offset(size.width / 2f, size.height / 2f)
                        val outerRadius = size.width / 2f - 10.dp.toPx()
                        drawNineTails(this, center, outerRadius, currentScale, accentColor, secondaryColor)
                    }
                }

                PortalRings(
                    accentColor = accentColor,
                    secondaryColor = secondaryColor,
                    holdProgress = 0f,
                    fxRunes = fxRunes,
                    fxOrbs = fxOrbs
                )

                // The five spells are taller than the ring, so the column may run past it
                // top and bottom instead of being squeezed (which hid the last one, EDL).
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .wrapContentHeight(unbounded = true)
                        .onSizeChanged { listHeight = with(localDensity) { it.height.toDp() } }
                        .padding(horizontal = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(50.dp)
                            // Tap closes, as always; holding the fox is
                            // the January ghost door's knock.
                            .pointerInput(Unit) {
                                detectTapGestures(
                                    onTap = { animateClose(onDismiss) },
                                    onLongPress = { onFoxLongPress() }
                                )
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Image(
                            painter = painterResource(id = R.drawable.fox_logo),
                            contentDescription = tr(R.string.sv_close_foxgate),
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .border(2.dp, accentColor, CircleShape)
                        )
                        if (fxEyeFlare && currentScale > 0.8f) {
                            Canvas(modifier = Modifier.size(48.dp)) {
                                drawEyeFlareGlints(this, size, 0.8f, secondaryColor)
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    spells.forEachIndexed { index, spell ->
                        val delayMs = index * 60
                        val rowProgress = remember { Animatable(0f) }

                        LaunchedEffect(Unit) {
                            kotlinx.coroutines.delay(delayMs.toLong() + 100)
                            rowProgress.animateTo(
                                targetValue = 1f,
                                animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing)
                            )
                        }

                        val rowScale = 0.7f + (0.3f * rowProgress.value)
                        val translateY = (18 * (1f - rowProgress.value)).dp
                        val density = androidx.compose.ui.platform.LocalDensity.current
                        val translateYPx = with(density) { translateY.toPx() }

                        val pulseAnim = rememberInfiniteTransition(label = "pulseDot")
                        val dotAlpha by pulseAnim.animateFloat(
                            initialValue = 0.5f,
                            targetValue = 1.0f,
                            animationSpec = infiniteRepeatable(
                                animation = tween(800, easing = LinearEasing),
                                repeatMode = androidx.compose.animation.core.RepeatMode.Reverse
                            ),
                            label = "dotAlpha"
                        )

                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.9f)
                                .graphicsLayer(
                                    scaleX = rowScale,
                                    scaleY = rowScale,
                                    translationY = translateYPx,
                                    alpha = rowProgress.value.coerceIn(0f, 1f)
                                )
                                .padding(vertical = 3.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(currentTheme().cardFill)
                                .border(1.dp, spell.color.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
                                .pointerInput(Unit) {
                                    detectTapGestures(
                                        onTap = {
                                            animateClose {
                                                onSelectSpell(spell.label, spell.command)
                                            }
                                        }
                                    )
                                }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .background(
                                            spell.color.copy(alpha = if (spell.isDanger && fxDanger) dotAlpha else 0.8f),
                                            CircleShape
                                        )
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                M3Text(text = spell.icon, fontSize = 15.sp)
                                Spacer(modifier = Modifier.width(10.dp))
                                Column {
                                    M3Text(
                                        text = spell.label,
                                        color = Color.White,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    var wardPulseProgress by remember { mutableFloatStateOf(0f) }
                    val wardCoroutine = rememberCoroutineScope()

                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.9f)
                            .clip(RoundedCornerShape(14.dp))
                            .background(currentTheme().cardFill)
                            .border(1.dp, secondaryColor.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
                            .padding(horizontal = 14.dp, vertical = 6.dp)
                    ) {
                        if (wardPulseProgress > 0f) {
                            Canvas(modifier = Modifier.matchParentSize()) {
                                val pulseRadius = (40.dp.toPx() * wardPulseProgress)
                                val alpha = (1f - wardPulseProgress).coerceIn(0f, 1f)
                                drawCircle(
                                    color = accentColor.copy(alpha = alpha * 0.5f),
                                    radius = pulseRadius,
                                    center = center,
                                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.dp.toPx())
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                M3Text(text = "🛡️", fontSize = 15.sp)
                                Spacer(modifier = Modifier.width(10.dp))
                                M3Text(
                                    text = tr(R.string.sv_safe_mode_ward),
                                    color = Color.White,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            Switch(
                                checked = isSafeModeChecked,
                                onCheckedChange = { newChecked ->
                                    wardCoroutine.launch {
                                        val anim = Animatable(0f)
                                        anim.animateTo(
                                            targetValue = 1f,
                                            animationSpec = tween(durationMillis = 200, easing = LinearEasing)
                                        ) {
                                            wardPulseProgress = value
                                        }
                                        wardPulseProgress = 0f
                                    }
                                    onSafeModeToggle(newChecked)
                                },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = accentColor,
                                    checkedTrackColor = accentColor.copy(alpha = 0.5f)
                                )
                            )
                        }
                    }
                }
            }

            if (room != null) {
                FoxTeleportLayer(
                    portalY = room.centerY.dp,
                    ringSize = room.ring.dp,
                    seatY = if (arranged != null) arranged.fox.y.dp else maxHeight / 2 + shift - if (wheel) 0.dp else listHeight / 2 - 25.dp,
                    alpha = { portalScaleAnim.value }
                )
            }
        }
    }
}

@Composable
internal fun PortalRings(
    accentColor: Color,
    secondaryColor: Color,
    holdProgress: Float,
    fxRunes: Boolean,
    fxOrbs: Boolean
) {
    val infiniteTransition = rememberInfiniteTransition(label = "PortalRingsTransition")

    val outerRotation by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(6000, easing = LinearEasing)
        ),
        label = "outerRotation"
    )

    val innerRotation by infiniteTransition.animateFloat(
        initialValue = 360f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(
            animation = tween(4500, easing = LinearEasing)
        ),
        label = "innerRotation"
    )

    val runes = remember { listOf("ᚠ", "ᚢ", "ᚦ", "ᚨ", "ᚱ", "ᚲ", "ᚷ", "ᚹ", "ᚺ", "ᚾ", "ᛁ", "ᛋ") }
    val density = androidx.compose.ui.platform.LocalDensity.current
    val runeTextSizePx = with(density) { 13.sp.toPx() }

    val textPaint = remember(accentColor, runeTextSizePx) {
        android.graphics.Paint().apply {
            color = accentColor.toArgb()
            textSize = runeTextSizePx
            textAlign = android.graphics.Paint.Align.CENTER
            isAntiAlias = true
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
    }

    Canvas(modifier = Modifier.fillMaxSize()) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val outerRadius = size.width / 2f - 10.dp.toPx()
        val innerRadius = outerRadius * 0.72f

        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    secondaryColor.copy(alpha = 0.35f),
                    accentColor.copy(alpha = 0.15f),
                    Color.Transparent
                ),
                center = center,
                radius = outerRadius
            ),
            radius = outerRadius,
            center = center
        )

        if (fxRunes) {
            rotate(degrees = outerRotation, pivot = center) {
                drawCircle(
                    color = accentColor.copy(alpha = 0.35f),
                    radius = outerRadius,
                    center = center,
                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.dp.toPx())
                )
                for (i in 0 until 12) {
                    val angleDeg = i * 30f
                    val angleRad = Math.toRadians(angleDeg.toDouble())
                    val rx = center.x + (outerRadius * Math.cos(angleRad)).toFloat()
                    val ry = center.y + (outerRadius * Math.sin(angleRad)).toFloat()

                    drawContext.canvas.nativeCanvas.save()
                    drawContext.canvas.nativeCanvas.rotate(angleDeg + 90f, rx, ry)
                    drawContext.canvas.nativeCanvas.drawText(runes[i], rx, ry + 4.dp.toPx(), textPaint)
                    drawContext.canvas.nativeCanvas.restore()
                }
            }
        } else {
            rotate(degrees = outerRotation, pivot = center) {
                drawCircle(
                    color = accentColor.copy(alpha = 0.7f),
                    radius = outerRadius,
                    center = center,
                    style = androidx.compose.ui.graphics.drawscope.Stroke(
                        width = 2.5.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(20f, 12f), 0f)
                    )
                )
            }
        }

        rotate(degrees = innerRotation, pivot = center) {
            drawCircle(
                color = secondaryColor.copy(alpha = 0.8f),
                radius = innerRadius,
                center = center,
                style = androidx.compose.ui.graphics.drawscope.Stroke(
                    width = 2.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 10f), 0f)
                )
            )
        }

        if (fxOrbs) {
            drawOrbitingOrbs(this, center, outerRadius - 14.dp.toPx(), outerRotation, accentColor, secondaryColor)
        }

        if (holdProgress > 0f) {
            drawArc(
                color = Color(0xFFEF4444),
                startAngle = -90f,
                sweepAngle = 360f * holdProgress,
                useCenter = false,
                topLeft = Offset(center.x - outerRadius, center.y - outerRadius),
                size = androidx.compose.ui.geometry.Size(outerRadius * 2f, outerRadius * 2f),
                style = androidx.compose.ui.graphics.drawscope.Stroke(width = 4.dp.toPx())
            )
        }
    }
}

// ==== Green Terminal style (Round 11) ====
// Mono-green terminal face. Nightwire scope: theme tokens, a bracket
// bottom-nav branch, and this dedicated Home. Every readout is live:
// detection via RootProviders, SELinux via getSelinuxMode() (daemon
// channel), CPU via getCpuInfo(), Spirit via SovereignBridge - the
// same sources the Classic Home reads. Nothing here carries numbers
// from the concept image.
val GT_ACCENT = Color(0xFF14FB6D)
val GT_CARD_FILL = Color(0xFF102217)
val GT_CARD_BORDER = Color(0xFF39714D)
val GT_NAV_SELECTED = Color(0xFF106232)
val GT_BODY = Color(0xFFE8FFF2)
val GT_MUTED = Color(0xFF7FA88C)
val GT_VERDICT_GREEN = Color(0xFF4ADE80)

@Composable
fun GreenTerminalBracketPanel(modifier: Modifier = Modifier, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Column(
        modifier = modifier
            .background(GT_CARD_FILL)
            .border(1.dp, GT_CARD_BORDER)
            .drawBehind {
                val len = 10.dp.toPx()
                val sw = 2.dp.toPx()
                drawLine(GT_ACCENT, Offset(0f, 0f), Offset(len, 0f), sw)
                drawLine(GT_ACCENT, Offset(0f, 0f), Offset(0f, len), sw)
                drawLine(GT_ACCENT, Offset(size.width - len, 0f), Offset(size.width, 0f), sw)
                drawLine(GT_ACCENT, Offset(size.width, 0f), Offset(size.width, len), sw)
                drawLine(GT_ACCENT, Offset(0f, size.height - len), Offset(0f, size.height), sw)
                drawLine(GT_ACCENT, Offset(0f, size.height), Offset(len, size.height), sw)
                drawLine(GT_ACCENT, Offset(size.width, size.height - len), Offset(size.width, size.height), sw)
                drawLine(GT_ACCENT, Offset(size.width - len, size.height), Offset(size.width, size.height), sw)
            }
            .padding(12.dp),
        content = content
    )
}

@Composable
fun GreenTerminalStatRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        FitText(text = label, color = GT_MUTED, fontSize = 10.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, maxLines = 1, softWrap = false)
        Spacer(modifier = Modifier.width(8.dp))
        FitText(text = value, color = GT_BODY, fontSize = 10.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.End, modifier = Modifier.weight(1f))
    }
}

@Composable
fun GreenTerminalStatusCard(title: String, value: String, valueColor: Color, subs: List<Pair<String, String>>, modifier: Modifier = Modifier) {
    GreenTerminalBracketPanel(modifier = modifier) {
        FitText(text = title, color = GT_BODY, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
        Spacer(modifier = Modifier.height(4.dp))
        FitText(text = value, color = valueColor, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
        if (subs.isNotEmpty()) {
            Spacer(modifier = Modifier.height(8.dp))
            Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(GT_CARD_BORDER))
            Spacer(modifier = Modifier.height(8.dp))
            subs.forEach { (l, v) ->
                GreenTerminalStatRow(l, v)
                Spacer(modifier = Modifier.height(2.dp))
            }
        }
    }
}

@Composable
fun GreenTerminalQuickToggle(icon: String, label: String, modifier: Modifier = Modifier, onToggle: (Boolean) -> Unit = {}) {
    var isOn by remember { mutableStateOf(false) }
    Box(
        modifier = modifier
            .aspectRatio(1f)
            .background(GT_CARD_FILL)
            .border(1.dp, if (isOn) GT_ACCENT else GT_CARD_BORDER)
            .drawBehind {
                val len = 7.dp.toPx()
                val sw = 2.dp.toPx()
                val c = if (isOn) GT_ACCENT else GT_CARD_BORDER
                drawLine(c, Offset(0f, 0f), Offset(len, 0f), sw)
                drawLine(c, Offset(0f, 0f), Offset(0f, len), sw)
                drawLine(c, Offset(size.width - len, 0f), Offset(size.width, 0f), sw)
                drawLine(c, Offset(size.width, 0f), Offset(size.width, len), sw)
                drawLine(c, Offset(0f, size.height - len), Offset(0f, size.height), sw)
                drawLine(c, Offset(0f, size.height), Offset(len, size.height), sw)
                drawLine(c, Offset(size.width, size.height - len), Offset(size.width, size.height), sw)
                drawLine(c, Offset(size.width - len, size.height), Offset(size.width, size.height), sw)
            }
            .clickable {
                isOn = !isOn
                onToggle(isOn)
            }
            .padding(6.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            M3Text(text = icon, fontSize = 18.sp)
            Spacer(modifier = Modifier.height(2.dp))
            FitText(text = toggleLabel(androidx.compose.ui.platform.LocalContext.current, label), color = if (isOn) GT_ACCENT else GT_MUTED, fontSize = 8.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, maxLines = 1, softWrap = false)
            Spacer(modifier = Modifier.height(4.dp))
            Box(modifier = Modifier.size(7.dp).background(if (isOn) GT_ACCENT else GT_CARD_BORDER))
        }
    }
}

@Composable
fun SovereignGreenTerminalHome(onNavigateToTab: (Int) -> Unit) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE) }
    val shizukuPaired = remember { prefs.getBoolean("shizuku_wireless_paired", false) }
    var rootStatus by remember { mutableStateOf(tr(R.string.checking)) }
    var rootDetail by remember { mutableStateOf("") }
    var rootGood by remember { mutableStateOf(false) }
    var selinuxText by remember { mutableStateOf("—") }
    var governorText by remember { mutableStateOf("—") }
    var bigMaxText by remember { mutableStateOf("—") }
    var littleMaxText by remember { mutableStateOf("—") }
    var batteryText by remember { mutableStateOf("—") }
    var spiritConnected by remember { mutableStateOf(false) }
    var spiritAuthorizedText by remember { mutableStateOf("—") }
    var uptimeText by remember { mutableStateOf("T+ 00:00:00") }

    val wirelessStatus by WirelessDebuggingManager.status.collectAsState()
    // Foxlink honesty (2026-11-25): no root + Foxlink lane verified = say so by name.
    val foxlinkLane = !rootGood && wirelessStatus == WirelessStatus.Connected
    val displayStatus = if (foxlinkLane) tr(R.string.sv_connected_by_foxlink) else rootStatus
    val displayDetail = if (foxlinkLane) tr(R.string.sv_not_rooted) else rootDetail
    LaunchedEffect(Unit) {
        while (true) {
            val totalSec = android.os.SystemClock.elapsedRealtime() / 1000
            uptimeText = String.format(java.util.Locale.US, "T+ %02d:%02d:%02d", totalSec / 3600, (totalSec % 3600) / 60, totalSec % 60)
            kotlinx.coroutines.delay(1000)
        }
    }

    LaunchedEffect(Unit) {
        val rooted = RootShell.isRooted()
        val detection = RootProviders.detect(context)
        rootStatus = detection.label
        rootDetail = detection.detail
        rootGood = rooted
        selinuxText = getSelinuxMode()
        val cpu = getCpuInfo()
        governorText = cpu["governor"] ?: "—"
        bigMaxText = cpu["bigMax"] ?: "—"
        littleMaxText = cpu["littleMax"] ?: "—"
        batteryText = "${getBatteryLevel(context)}%"
        if (rooted) {
            val st = SovereignBridge.state(context)
            spiritConnected = (st == SovereignBridge.State.READY)
            spiritAuthorizedText = if (spiritConnected) {
                parseDaemonStoreToMap(SovereignBridge.policyRead(context)).size.toString()
            } else "—"
        }
    }

    val systemWord = if (rootStatus.equals("SOVEREINED", ignoreCase = true) && selinuxText.equals("Enforcing", ignoreCase = true)) tr(R.string.sv_system_nominal) else if (foxlinkLane) tr(R.string.sv_connected_by_foxlink_2) else locStatus(androidx.compose.ui.platform.LocalContext.current, rootStatus).uppercase()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
            .verticalScroll(rememberTabScroll("home_greenterminal"))
    ) {
        // HEADER
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                FitText(text = "SOVEREIGN", color = GT_ACCENT, fontSize = 26.sp, fontWeight = FontWeight.Bold, letterSpacing = 3.sp, maxLines = 1, softWrap = false)
                Spacer(modifier = Modifier.height(2.dp))
                FitText(text = "$uptimeText | $systemWord", color = if (systemWord == tr(R.string.sv_system_nominal)) GT_ACCENT else GT_MUTED, fontSize = 10.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            }
            MascotEggs(rooted = rootGood, modifier = Modifier.size(44.dp).clip(CircleShape))
            Spacer(modifier = Modifier.width(8.dp))
            HomePowerButton(accentColor = GT_ACCENT)
        }

        Spacer(modifier = Modifier.height(16.dp))

        // CPU BAND - live readouts only, no waveform (no live load series exists)
        GreenTerminalBracketPanel(modifier = Modifier.fillMaxWidth()) {
            FitText(text = tr(R.string.sv_cpu_live_read), color = GT_BODY, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
            Spacer(modifier = Modifier.height(4.dp))
            FitText(text = tr(R.string.sv_big_little_gov_bat, bigMaxText, littleMaxText, governorText.uppercase(), batteryText), color = GT_ACCENT, fontSize = 10.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
        }

        Spacer(modifier = Modifier.height(16.dp))

        // 2x2 STATUS CARDS
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            GreenTerminalStatusCard(
                title = tr(R.string.sv_root_status),
                value = locStatus(androidx.compose.ui.platform.LocalContext.current, displayStatus).uppercase(),
                valueColor = if ((rootStatus.equals("SOVEREINED", ignoreCase = true) || foxlinkLane)) GT_VERDICT_GREEN else GT_BODY,
                subs = if (displayDetail.isNotEmpty()) listOf(tr(R.string.details).uppercase() to displayDetail) else emptyList(),
                modifier = Modifier.weight(1f)
            )
            GreenTerminalStatusCard(
                title = tr(R.string.sv_shizuku_link),
                value = if (shizukuPaired) tr(R.string.auto_online) else tr(R.string.sv_not_paired_2),
                valueColor = if (shizukuPaired) GT_ACCENT else GT_MUTED,
                subs = listOf(tr(R.string.lbl_mode).uppercase() to tr(R.string.tf2_wireless).uppercase()),
                modifier = Modifier.weight(1f)
            )
        }
        Spacer(modifier = Modifier.height(12.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            GreenTerminalStatusCard(
                title = tr(R.string.sv_cpu_governor),
                value = governorText.uppercase(),
                valueColor = GT_ACCENT,
                subs = listOf("BIG MAX" to bigMaxText, "LITTLE MAX" to littleMaxText),
                modifier = Modifier.weight(1f)
            )
            GreenTerminalStatusCard(
                title = "SELINUX",
                value = locStatus(androidx.compose.ui.platform.LocalContext.current, selinuxText).uppercase(),
                valueColor = if (selinuxText.equals("Enforcing", ignoreCase = true)) GT_ACCENT else GT_BODY,
                subs = if (selinuxText.equals("Enforcing", ignoreCase = true) || selinuxText.equals("Permissive", ignoreCase = true)) listOf("VIA" to "SOVEREIGND") else emptyList(),
                modifier = Modifier.weight(1f)
            )
        }

        Spacer(modifier = Modifier.height(24.dp))

        // SYSTEM CONTROLS - the app's real toggle set, handlers verbatim
        FitText(text = tr(R.string.sv_system_controls), color = GT_BODY, fontSize = 14.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp, maxLines = 1, softWrap = false)
        Spacer(modifier = Modifier.height(8.dp))
        val gtToggles = listOf(
            "💤" to "Doze", "🚫" to "AdBlock", "⚡" to "Perf", "🌙" to "Night",
            "👻" to "Hide Root", "❄️" to "Freeze", "🔋" to "Saver"
        )
        gtToggles.chunked(4).forEach { rowItems ->
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                rowItems.forEach { (icon, label) ->
                    GreenTerminalQuickToggle(icon, label, Modifier.weight(1f)) { isOn ->
                        coroutineScope.launch {
when (label) {
                            "Doze" -> RootShell.execute(if (isOn) "dumpsys deviceidle force-idle" else "dumpsys deviceidle unforce")
                            "AdBlock" -> {
                                val moduleExists = withContext(Dispatchers.IO) {
                                    adBlockModuleExists()
                                }
                                if (!moduleExists) {
                                    Toast.makeText(context, context.getString(R.string.systemless_hosts_module_not_enabled), Toast.LENGTH_SHORT).show()
                                } else {
                                    if (isOn) {
                                        val success = withContext(Dispatchers.IO) {
                                            installAdBlockHosts()
                                        }
                                        if (success) {
                                            Toast.makeText(context, context.getString(R.string.ad_block_applied_reboot_to_activate), Toast.LENGTH_SHORT).show()
                                        } else {
                                            Toast.makeText(context, context.getString(R.string.couldn_t_apply_ad_block_needs_root_or_the_spirit), Toast.LENGTH_SHORT).show()
                                        }
                                    } else {
                                        val adBlockRemoved = withContext(Dispatchers.IO) {
                                            clearAdBlockHosts()
                                        }
                                        if (adBlockRemoved) {
                                            Toast.makeText(context, context.getString(R.string.ad_block_removed_reboot_to_apply), Toast.LENGTH_SHORT).show()
                                        } else {
                                            Toast.makeText(context, context.getString(R.string.couldn_t_remove_ad_block_needs_root_or_the_spiri), Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                }
                            }
                            "Perf" -> RootShell.execute(
                                if (isOn) "for p in /sys/devices/system/cpu/cpufreq/policy*; do echo performance > \$p/scaling_governor; done"
                                else "for p in /sys/devices/system/cpu/cpufreq/policy*; do echo sched_pixel > \$p/scaling_governor; done"
                            )
                            "Night" -> RootShell.execute(if (isOn) "settings put secure night_display_activated 1" else "settings put secure night_display_activated 0")
                            "Hide Root" -> RootShell.execute(
                                if (isOn) "magisk --denylist enable"
                                else "magisk --denylist disable"
                            )
                            "Freeze" -> {
                                val action = if (isOn) "disable" else "enable"
                                SAFE_BLOATWARE_LIST.forEach { pkg ->
                                    RootShell.execute("pm $action $pkg")
                                }
                            }
                            "Saver" -> RootShell.execute(if (isOn) "settings put global low_power 1" else "settings put global low_power 0")
                            "Cooling" -> RootShell.execute(
                                if (isOn) "am kill-all; for p in /sys/devices/system/cpu/cpufreq/policy*; do echo powersave > \$p/scaling_governor; done"
                                else "for p in /sys/devices/system/cpu/cpufreq/policy*; do echo sched_pixel > \$p/scaling_governor; done"
                            )
                            "DND" -> RootShell.execute(if (isOn) "settings put global zen_mode 2" else "settings put global zen_mode 0")
                            "Sync" -> RootShell.execute(if (isOn) "settings put global auto_sync 1" else "settings put global auto_sync 0")
                            "Location" -> RootShell.execute(if (isOn) "settings put secure location_mode 3" else "settings put secure location_mode 0")
                            "Spaces" -> {
                                if (!isOn) {
                                    val spaces = loadVirtualSpaces(context)
                                    val updated = spaces.map { it.copy(isActive = false) }
                                    saveVirtualSpaces(context, updated)
                                } else {
                                    Toast.makeText(context, context.getString(R.string.pick_a_space_in_the_modules_tab), Toast.LENGTH_SHORT).show()
                                }
                            }
                            "SELinux" -> RootShell.execute(if (isOn) "setenforce 1" else "setenforce 0")
                            "Charge" -> applyChargeLimitToggle(context, isOn)
                            "Data Saver" -> RootShell.execute(if (isOn) "cmd netpolicy set restrict-background true" else "cmd netpolicy set restrict-background false")
                            else -> { /* 5G visual-only */ }
                        }
                        }
                    }
                }
                repeat(4 - rowItems.size) { Spacer(modifier = Modifier.weight(1f)) }
            }
            Spacer(modifier = Modifier.height(8.dp))
        }

        Spacer(modifier = Modifier.height(16.dp))

        // SPIRIT LINK - readout panel (no graph; no live series exists)
        GreenTerminalBracketPanel(modifier = Modifier.fillMaxWidth()) {
            FitText(text = tr(R.string.sv_spirit_link), color = GT_BODY, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
            Spacer(modifier = Modifier.height(8.dp))
            GreenTerminalStatRow(tr(R.string.lbl_status).uppercase(), if (spiritConnected) tr(R.string.sv_running).uppercase() else tr(R.string.sv_not_running_3))
            Spacer(modifier = Modifier.height(2.dp))
            GreenTerminalStatRow(tr(R.string.auto_authorized).uppercase(), if (spiritAuthorizedText == "—") "—" else "$spiritAuthorizedText APPS")
            Spacer(modifier = Modifier.height(2.dp))
            GreenTerminalStatRow("SHIZUKU", if (shizukuPaired) tr(R.string.sv_paired).uppercase() else tr(R.string.sv_not_paired_2))
        }

        Spacer(modifier = Modifier.height(96.dp))
    }
}

@Composable
fun SovereignNightwireHome(onNavigateToTab: (Int) -> Unit) {
    var rootGood by remember { mutableStateOf(false) }
    var batteryText by remember { mutableStateOf(tr(R.string.loading)) }
    var cpuTemp by remember { mutableStateOf("—") }
    var rootStatus by remember { mutableStateOf(tr(R.string.checking)) }
    var rootDetail by remember { mutableStateOf("") }

    val context = LocalContext.current

    val wirelessStatus by WirelessDebuggingManager.status.collectAsState()
    // Foxlink honesty (2026-11-25): no root + Foxlink lane verified = say so by name.
    val foxlinkLane = !rootGood && wirelessStatus == WirelessStatus.Connected
    val displayStatus = if (foxlinkLane) tr(R.string.sv_connected_by_foxlink) else rootStatus
    val displayDetail = if (foxlinkLane) tr(R.string.sv_not_rooted) else rootDetail
    LaunchedEffect(Unit) {
        val rooted = RootShell.isRooted()
        val detection = RootProviders.detect(context)
        rootStatus = detection.label
        rootDetail = detection.detail
        rootGood = rooted

        val level = getBatteryLevel(context)
        val charging = isCharging(context)
        batteryText = "$level%" + if (charging) " charging" else ""

        if (rooted) {
            readCpuTempC()?.let { cpuTemp = "${it}°C" }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
            .verticalScroll(rememberTabScroll("home_nightwire"))
    ) {
        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            MascotEggs(rooted = rootGood, modifier = Modifier.size(64.dp).clip(CircleShape))
        }
        Spacer(modifier = Modifier.height(12.dp))

        // TOP: Status core panel
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(CutCornerShape(topStart = 10.dp, bottomEnd = 10.dp))
                .border(1.dp, Color(0xFF00F0FF), CutCornerShape(topStart = 10.dp, bottomEnd = 10.dp))
                .background(Color(0xFF0B0E14).copy(alpha = 0.92f))
                .padding(20.dp)
        ) {
            Column {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box {
                        M3Text(
                            text = locStatus(androidx.compose.ui.platform.LocalContext.current, displayStatus),
                            color = Color(0xFFFF2A6D),
                            fontSize = 24.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 3.sp,
                            modifier = Modifier.offset(x = (-1.5).dp)
                        )
                        M3Text(
                            text = locStatus(androidx.compose.ui.platform.LocalContext.current, displayStatus),
                            color = Color(0xFF00F0FF),
                            fontSize = 24.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 3.sp,
                            modifier = Modifier.offset(x = 1.5.dp)
                        )
                        M3Text(
                            text = locStatus(androidx.compose.ui.platform.LocalContext.current, displayStatus),
                            color = if ((rootStatus.equals("SOVEREINED", ignoreCase = true) || foxlinkLane)) Color(0xFF4ADE80) else Color.White,
                            fontSize = 24.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 3.sp
                        )
                    }
                    if (displayDetail.isNotEmpty()) {
                        M3Text(
                            text = displayDetail,
                            color = Color(0xFF00F0FF),
                            fontSize = 16.sp,
                            modifier = Modifier.align(Alignment.CenterVertically)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
                M3Text(
                    text = "Root: ${locStatus(androidx.compose.ui.platform.LocalContext.current, displayStatus)}${if (displayDetail.isNotEmpty()) " ($displayDetail)" else ""} | ${tr(R.string.battery)}: ${locStatus(context, batteryText)}",
                    color = Color(0xFFF5E663),
                    fontSize = 10.sp,
                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace
                )
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        // BELOW: Readout chips
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            val chipBg = Color(0xFF0B0E14).copy(alpha = 0.92f)
            val shizukuText = "Sz:—"

            val batLevel = getBatteryLevel(context)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .border(1.dp, Color(0xFFFF2A6D))
                    .background(chipBg)
                    .padding(8.dp),
                contentAlignment = Alignment.Center
            ) {
                FitText(text = tr(R.string.sv_bat, batLevel), color = Color(0xFFE8F6FF), fontSize = 9.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, maxLines = 1, softWrap = false)
            }
            Spacer(modifier = Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .weight(1f)
                    .border(1.dp, Color(0xFF00F0FF))
                    .background(chipBg)
                    .padding(8.dp),
                contentAlignment = Alignment.Center
            ) {
                FitText(text = shizukuText, color = Color(0xFFE8F6FF), fontSize = 9.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, maxLines = 1, softWrap = false)
            }
            Spacer(modifier = Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .weight(1f)
                    .border(1.dp, Color(0xFFFF2A6D))
                    .background(chipBg)
                    .padding(8.dp),
                contentAlignment = Alignment.Center
            ) {
                FitText(text = tr(R.string.sv_cpu, cpuTemp), color = Color(0xFFE8F6FF), fontSize = 9.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, maxLines = 1, softWrap = false)
            }
        }

        Spacer(modifier = Modifier.height(24.dp))

        // STANDARD HOME CARDS
        InfoCard(stringResource(R.string.lbl_sovereign_throne)) {
            Text(
                text = stringResource(R.string.manage_root_permissions_logging_and_settings_for),
                color = currentTheme().mutedText,
                fontSize = 14.sp
            )
            Spacer(modifier = Modifier.height(12.dp))
            Button(
                onClick = { onNavigateToTab(3) },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(R.string.open_throne), fontWeight = FontWeight.Bold)
            }
        }
        InfoCard(stringResource(R.string.lbl_spirit_link)) {
            Text(
                text = stringResource(R.string.secure_local_api_allowing_trusted_apps_to_intera),
                color = currentTheme().mutedText,
                fontSize = 14.sp
            )
            Spacer(modifier = Modifier.height(12.dp))
            Button(
                onClick = { onNavigateToTab(4) },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(R.string.open_spirit_link), fontWeight = FontWeight.Bold)
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(top = 8.dp, end = 8.dp),
        contentAlignment = Alignment.TopEnd
    ) {
        HomePowerButton(accentColor = Color(0xFF00F0FF))
    }
}

@Composable
fun SovereignAwakenedHome() {
    var rootGood by remember { mutableStateOf(false) }
    var batteryText by remember { mutableStateOf(tr(R.string.loading)) }
    var cpuGovernor by remember { mutableStateOf("N/A") }
    var thermalLevel by remember { mutableStateOf(0) }
    var rootStatus by remember { mutableStateOf(tr(R.string.checking)) }
    var rootDetail by remember { mutableStateOf("") }
    var storageUsedPct by remember { mutableStateOf(0f) }
    var linkConnected by remember { mutableStateOf(false) }
    var moreExpanded by remember { mutableStateOf(true) }

    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    val wirelessStatus by WirelessDebuggingManager.status.collectAsState()
    // Foxlink honesty (2026-11-25): no root + Foxlink lane verified = say so by name.
    val foxlinkLane = !rootGood && wirelessStatus == WirelessStatus.Connected
    val displayStatus = if (foxlinkLane) tr(R.string.sv_connected_by_foxlink_2) else rootStatus
    val displayDetail = if (foxlinkLane) tr(R.string.sv_not_rooted) else rootDetail
    LaunchedEffect(Unit) {
        val rooted = RootShell.isRooted()
        val detection = RootProviders.detect(context)
        rootStatus = detection.label
        rootDetail = detection.detail
        rootGood = rooted

        val level = getBatteryLevel(context)
        batteryText = "$level%"

        try {
            val stat = android.os.StatFs(android.os.Environment.getDataDirectory().path)
            val total = stat.totalBytes
            val free = stat.availableBytes
            if (total > 0) storageUsedPct = (total - free).toFloat() / total.toFloat()
        } catch (e: Exception) { /* storage row keeps 0% */ }

        if (rooted) {
            val gov = RootShell.execute("cat /sys/devices/system/cpu/cpu4/cpufreq/scaling_governor")
            if (gov.isNotBlank() && !gov.startsWith("Error")) {
                cpuGovernor = gov.trim()
            }
            readCpuTempC()?.let { thermalLevel = it }
            val st = SovereignBridge.state(context)
            linkConnected = (st == SovereignBridge.State.READY)
        } else {
            cpuGovernor = "Unknown"
        }
    }

    // Quest toggle dispatch: the v1 when-block, verbatim, shared by the
    // DAILY QUESTS panel and the MORE QUESTS panel. Goes by the quest's code,
    // which is the same in every language.
    var spyOn by remember { mutableStateOf<Boolean?>(null) }
    var spyTick by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    LaunchedEffect(spyTick) { spyOn = SpyCatcher.state(context).active }
    val handleQuestToggle: (String, Boolean) -> Unit = { code, isOn ->
        coroutineScope.launch {
            when (code) {
                                    "DOZE" -> RootShell.execute(if (isOn) "dumpsys deviceidle force-idle" else "dumpsys deviceidle unforce")
                                    "AD-BLOCK" -> {
                                        val moduleExists = withContext(Dispatchers.IO) {
                                            adBlockModuleExists()
                                        }
                                        if (!moduleExists) {
                                            Toast.makeText(context, context.getString(R.string.systemless_hosts_module_not_enabled), Toast.LENGTH_SHORT).show()
                                        } else {
                                            if (isOn) {
                                                val success = withContext(Dispatchers.IO) {
                                                    installAdBlockHosts()
                                                }
                                                if (success) {
                                                    Toast.makeText(context, context.getString(R.string.ad_block_applied_reboot_to_activate), Toast.LENGTH_SHORT).show()
                                                } else {
                                                    Toast.makeText(context, context.getString(R.string.couldn_t_apply_ad_block_needs_root_or_the_spirit), Toast.LENGTH_SHORT).show()
                                                }
                                            } else {
                                                val adBlockRemoved = withContext(Dispatchers.IO) {
                                                    clearAdBlockHosts()
                                                }
                                                if (adBlockRemoved) {
                                                    Toast.makeText(context, context.getString(R.string.ad_block_removed_reboot_to_apply), Toast.LENGTH_SHORT).show()
                                                } else {
                                                    Toast.makeText(context, context.getString(R.string.couldn_t_remove_ad_block_needs_root_or_the_spiri), Toast.LENGTH_SHORT).show()
                                                }
                                            }
                                        }
                                    }
                                    "PERF" -> RootShell.execute(
                                        if (isOn) "for p in /sys/devices/system/cpu/cpufreq/policy*; do echo performance > \$p/scaling_governor; done"
                                        else "for p in /sys/devices/system/cpu/cpufreq/policy*; do echo sched_pixel > \$p/scaling_governor; done"
                                    )
                                    "NIGHT" -> RootShell.execute(if (isOn) "settings put secure night_display_activated 1" else "settings put secure night_display_activated 0")
                                    "SECURITY" -> RootShell.execute(
                                        if (isOn) "magisk --denylist enable"
                                        else "magisk --denylist disable"
                                    )
                                    "FREEZE" -> {
                                        val action = if (isOn) "disable" else "enable"
                                        SAFE_BLOATWARE_LIST.forEach { pkg ->
                                            RootShell.execute("pm $action $pkg")
                                        }
                                    }
                                    "SAVER" -> RootShell.execute(if (isOn) "settings put global low_power 1" else "settings put global low_power 0")
                                    "COOL" -> RootShell.execute(
                                        if (isOn) "am kill-all; for p in /sys/devices/system/cpu/cpufreq/policy*; do echo powersave > \$p/scaling_governor; done"
                                        else "for p in /sys/devices/system/cpu/cpufreq/policy*; do echo sched_pixel > \$p/scaling_governor; done"
                                    )
                                    "DND" -> RootShell.execute(if (isOn) "settings put global zen_mode 2" else "settings put global zen_mode 0")
                                    "SYNC" -> RootShell.execute(if (isOn) "settings put global auto_sync 1" else "settings put global auto_sync 0")
                                    "GPS" -> RootShell.execute(if (isOn) "settings put secure location_mode 3" else "settings put secure location_mode 0")
                                    "SPACE" -> {
                                        if (!isOn) {
                                            val spaces = loadVirtualSpaces(context)
                                            val updated = spaces.map { it.copy(isActive = false) }
                                            saveVirtualSpaces(context, updated)
                                        } else {
                                            Toast.makeText(context, context.getString(R.string.pick_a_space_in_the_modules_tab), Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                    "SELINUX" -> RootShell.execute(if (isOn) "setenforce 1" else "setenforce 0")
                                    "CHARGE" -> applyChargeLimitToggle(context, isOn)
                                    "SCAM" -> {
                                        Toast.makeText(context, context.getString(R.string.spy_working), Toast.LENGTH_SHORT).show()
                                        val msg = if (isOn) spyTurnMessage(SpyCatcher.enable(context))
                                            else if (SpyCatcher.disable(context)) R.string.spy_turned_off else R.string.spy_failed
                                        Toast.makeText(context, context.getString(msg), Toast.LENGTH_LONG).show()
                                        // Show what is really on, also when nothing changed.
                                        spyOn = null
                                        spyTick++
                                    }
                                }
        }
    }

    val quests = listOf(
                    AwakenedQuestDef("💤", "DOZE", tr(R.string.sv_sleep_state)),
                    AwakenedQuestDef("🚫", "AD-BLOCK", tr(R.string.sv_ice_shield)),
                    AwakenedQuestDef("⚡", "PERF", tr(R.string.auto_overclock).uppercase()),
                    AwakenedQuestDef("❄️", "FREEZE", tr(R.string.sv_stasis_mode)),
                    AwakenedQuestDef("👻", "SECURITY", tr(R.string.sv_invisible_layer)),
                    AwakenedQuestDef("📦", "SPACE", tr(R.string.sv_parallel_space)),
                    AwakenedQuestDef("🔓", "SELINUX", tr(R.string.sv_enforce_guard)),
                    AwakenedQuestDef("📡", "SCAM", tr(R.string.sv_spy_catcher)),
                    AwakenedQuestDef("🌙", "NIGHT", tr(R.string.sv_dark_veil)),
                    AwakenedQuestDef("🔋", "SAVER", tr(R.string.sv_power_reserve)),
                    AwakenedQuestDef("🌡️", "COOL", tr(R.string.sv_frost_flow)),
                    AwakenedQuestDef("🔕", "DND", tr(R.string.sv_silence_field)),
                    AwakenedQuestDef("🔄", "SYNC", tr(R.string.sv_link_sync)),
                    AwakenedQuestDef("📍", "GPS", tr(R.string.sv_world_sense)),
                    AwakenedQuestDef("🔌", "CHARGE", tr(R.string.sv_mana_flow))
                )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .verticalScroll(rememberTabScroll("home_awakened")),
    ) {
        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            MascotEggs(rooted = rootGood, modifier = Modifier.size(64.dp).clip(CircleShape))
        }
        Spacer(modifier = Modifier.height(8.dp))

        // SOVEREIGN title, mock-style gradient
        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            FitText(
                text = "SOVEREIGN",
                style = androidx.compose.ui.text.TextStyle(
                    brush = androidx.compose.ui.graphics.Brush.horizontalGradient(
                        listOf(Color(0xFFE879F9), Color(0xFFA78BFA), Color(0xFF38BDF8))
                    ),
                    fontSize = 30.sp,
                    fontWeight = FontWeight.Bold
                ),
                letterSpacing = 4.sp,
                maxLines = 1,
                softWrap = false
            )
        }
        Spacer(modifier = Modifier.height(12.dp))

        // SYSTEM ACTIVE panel
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(CutCornerShape(16.dp))
                .background(Color(0xFF0B1226).copy(alpha = 0.92f))
                .border(1.5.dp, Color(0xFF22D3EE).copy(alpha = 0.85f), CutCornerShape(16.dp))
                .padding(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    FitText(
                        text = tr(R.string.system).uppercase(),
                        fontSize = 27.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFFE879F9),
                        letterSpacing = 1.sp,
                        maxLines = 1,
                        softWrap = false
                    )
                    FitText(
                        text = tr(R.string.sv_active).uppercase(),
                        fontSize = 27.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFFE879F9),
                        letterSpacing = 1.sp,
                        maxLines = 1,
                        softWrap = false
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Row {
                        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            M3Text(text = tr(R.string.lbl_status).uppercase(), fontSize = 9.sp, color = Color(0xFF7D8DB0), letterSpacing = 2.sp)
                            M3Text(text = tr(R.string.auto_capacity).uppercase(), fontSize = 9.sp, color = Color(0xFF7D8DB0), letterSpacing = 2.sp)
                            M3Text(text = tr(R.string.tf_power).uppercase(), fontSize = 9.sp, color = Color(0xFF7D8DB0), letterSpacing = 2.sp)
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                FitText(
                                    text = locStatus(androidx.compose.ui.platform.LocalContext.current, displayStatus).uppercase(),
                                    fontSize = 11.sp,
                                    modifier = Modifier.weight(1f, fill = false),
                                    fontWeight = FontWeight.Bold,
                                    color = if (rootGood) Color(0xFF4ADE80) else Color(0xFFE0F2FE),
                                    maxLines = 1,
                                    softWrap = false
                                )
                                if (displayDetail.isNotEmpty()) {
                                    FitText(
                                        text = displayDetail,
                                        fontSize = 8.sp,
                                        color = Color(0xFF7D8DB0),
                                        modifier = Modifier.padding(start = 5.dp),
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                            FitText(text = locStatus(androidx.compose.ui.platform.LocalContext.current, batteryText), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color(0xFFE0F2FE), maxLines = 1, softWrap = false)
                            FitText(text = locStatus(androidx.compose.ui.platform.LocalContext.current, cpuGovernor), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color(0xFFE0F2FE), maxLines = 1, softWrap = false)
                        }
                    }
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    AwakenedRankCrest(if (rootGood) "S" else "E", 118)
                    Spacer(modifier = Modifier.height(8.dp))
                    HomePowerButton(accentColor = Color(0xFF38BDF8))
                }
            }
        }
        Spacer(modifier = Modifier.height(12.dp))

        val batNum = batteryText.replace("%", "").toFloatOrNull() ?: 0f
        val vitPct = ((thermalLevel - 20f) / 25f).coerceIn(0f, 1f)

        // Two-column row: stats (left) + DAILY QUESTS (right), as in the mock
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.Top
        ) {
            Box(
                modifier = Modifier
                    .weight(0.92f)
                    .clip(CutCornerShape(12.dp))
                    .background(Color(0xFF0B1226).copy(alpha = 0.85f))
                    .border(1.dp, Color(0xFF60A5FA).copy(alpha = 0.35f), CutCornerShape(12.dp))
                    .padding(10.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    AwakenedStatRow(tr(R.string.auto_pulse).uppercase(), if (thermalLevel > 0) "${thermalLevel}°C" else "—", vitPct)
                    AwakenedStatRow(tr(R.string.tf_power).uppercase(), batteryText, batNum / 100f)
                    Column(modifier = Modifier.fillMaxWidth()) {
                        M3Text(text = ("[" + tr(R.string.auto_capacity).uppercase() + "]"), color = Color(0xFF7DD3FC), fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                        Spacer(modifier = Modifier.height(5.dp))
                        Row(modifier = Modifier.fillMaxWidth()) {
                            M3Text(text = tr(R.string.battery).uppercase(), fontSize = 7.sp, color = Color(0xFF7D8DB0), letterSpacing = 1.sp)
                            Spacer(modifier = Modifier.weight(1f))
                            M3Text(text = "${batNum.toInt()}%", fontSize = 7.sp, color = Color(0xFFE0F2FE))
                        }
                        Spacer(modifier = Modifier.height(3.dp))
                        AwakenedSegmentedBar(batNum / 100f, 12, Color(0xFFC084FC))
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(modifier = Modifier.fillMaxWidth()) {
                            M3Text(text = tr(R.string.files_place_storage).uppercase(), fontSize = 7.sp, color = Color(0xFF7D8DB0), letterSpacing = 1.sp)
                            Spacer(modifier = Modifier.weight(1f))
                            M3Text(text = "${(storageUsedPct * 100).toInt()}%", fontSize = 7.sp, color = Color(0xFFE0F2FE))
                        }
                        Spacer(modifier = Modifier.height(3.dp))
                        AwakenedSegmentedBar(storageUsedPct, 12, Color(0xFF38BDF8))
                    }
                    AwakenedStatRow(tr(R.string.files_link).uppercase(), if (linkConnected) tr(R.string.sv_connected) else tr(R.string.sv_not_running_2), if (linkConnected) 1f else 0f)
                }
            }

            Box(
                modifier = Modifier
                    .weight(1.2f)
                    .clip(CutCornerShape(12.dp))
                    .background(Color(0xFF0B1226).copy(alpha = 0.85f))
                    .border(1.5.dp, Color(0xFFC084FC).copy(alpha = 0.75f), CutCornerShape(12.dp))
                    .padding(10.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    FitText(
                        text = tr(R.string.sv_daily_quests),
                        color = Color(0xFFE879F9),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 2.sp,
                        modifier = Modifier.fillMaxWidth(),
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        maxLines = 1,
                        softWrap = false
                    )
                                        quests.take(8).forEach { quest ->
                        AwakenedQuestRow(quest.icon, quest.code, quest.flavor, if (quest.code == "SCAM") spyOn else null) { isOn ->
                            handleQuestToggle(quest.code, isOn)
                        }
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(14.dp))

        AwakenedSectionHeader(tr(R.string.sv_more_quests), moreExpanded) { moreExpanded = !moreExpanded }
        if (moreExpanded) {
            Spacer(modifier = Modifier.height(8.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(CutCornerShape(12.dp))
                    .background(Color(0xFF0B1226).copy(alpha = 0.85f))
                    .border(1.dp, Color(0xFFA78BFA).copy(alpha = 0.45f), CutCornerShape(12.dp))
                    .padding(10.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    quests.drop(8).forEach { quest ->
                        AwakenedQuestRow(quest.icon, quest.code, quest.flavor, if (quest.code == "SCAM") spyOn else null) { isOn ->
                            handleQuestToggle(quest.code, isOn)
                        }
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(24.dp))
    }
}


@Composable
fun SovereignHomeContent(onNavigateToPatch: () -> Unit) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    var rootStatus by remember { mutableStateOf(tr(R.string.checking)) }
    var rootDetail by remember { mutableStateOf("") }
    var rootGood by remember { mutableStateOf(false) }
    val wirelessStatus by WirelessDebuggingManager.status.collectAsState()
    // Foxlink auto-start: wake the lane when Home composes if this device
    // is paired and auto-start is on, instead of waiting for the Spirit tab.
    val foxlinkPrefs = remember { context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE) }
    val foxlinkScope = rememberCoroutineScope()
    // Foxlink honesty (2026-11-25): no root + Foxlink lane verified = say so by name.
    val foxlinkLane = !rootGood && wirelessStatus == WirelessStatus.Connected
    val displayStatus = if (foxlinkLane) tr(R.string.sv_connected_by_foxlink) else rootStatus
    val displayDetail = if (foxlinkLane) tr(R.string.sv_not_rooted) else rootDetail
    LaunchedEffect(Unit) {
        if (foxlinkPrefs.getBoolean("shizuku_wireless_paired", false) &&
            foxlinkPrefs.getBoolean("auto_start", true) &&
            (WirelessDebuggingManager.status.value == WirelessStatus.Idle ||
                WirelessDebuggingManager.status.value == WirelessStatus.Interrupted)
        ) {
            WirelessDebuggingManager.startConnectDiscovery(context, foxlinkScope) {}
        }
    }
    var deviceModel by remember { mutableStateOf(android.os.Build.MODEL) }
    var androidVersion by remember { mutableStateOf(android.os.Build.VERSION.RELEASE) }
    var selinuxMode by remember { mutableStateOf(tr(R.string.checking)) }
    var selinuxGood by remember { mutableStateOf(true) }
    var batteryText by remember { mutableStateOf(tr(R.string.loading)) }
    var chargingState by remember { mutableStateOf(false) }
    var spiritLinkConnected by remember { mutableStateOf(false) }
    var communityStats by remember { mutableStateOf(getCachedCommunityStats(context)) }
    var patronCount by remember { mutableStateOf<Int?>(null) }
    var latestVersion by remember { mutableStateOf<String?>(null) }

    var zygiskText by remember { mutableStateOf("—") }
    var denylistText by remember { mutableStateOf("—") }
    var superuserGrantedText by remember { mutableStateOf("—") }
    var spiritAuthorizedText by remember { mutableStateOf("—") }
    var batteryHealthText by remember { mutableStateOf("—") }
    var batteryTempText by remember { mutableStateOf("—") }

    LaunchedEffect(Unit) {
        val rooted = RootShell.isRooted()
        val detection = RootProviders.detect(context)
        rootStatus = detection.label
        rootDetail = detection.detail
        rootGood = rooted

        // Round 10 (honesty pass): the Zygisk / DenyList / Throne-count
        // probes below ask Magisk's own database. Under Sovereign's root
        // there is no Magisk to ask: the probes can only print silence,
        // a fabricated "0", or a stale leftover from a previous Magisk
        // install. Gate them to foreign roots, where they describe the
        // ecosystem that actually owns those parts; under SOVEREINED
        // the rows make no claim ("\u2014"), and Sovereign's real grants
        // ledger is read from sovereignd in the Throne tab.
        if (rooted && detection.provider != RootProvider.SOVEREIGN) {
            val zy = RootShell.execute("magisk --sqlite \"SELECT value FROM settings WHERE key='zygisk'\"")
            val zn = RootShell.execute("test -d /data/adb/modules/zygisknext && test ! -f /data/adb/modules/zygisknext/disable && echo yes")
            zygiskText = when {
                zn.contains("yes") -> "ON (ZygiskNext)"
                zy.contains("1") -> "ON"
                zy.contains("0") -> "OFF"
                else -> "—"
            }

            val dl = RootShell.execute("magisk --sqlite \"SELECT package_name FROM denylist\"")
            if (!dl.startsWith("Error")) {
                val lines = dl.lines().map { it.trim() }.filter { it.isNotEmpty() }
                denylistText = lines.size.toString()
            }

            val pol = RootShell.execute("magisk --sqlite \"SELECT uid FROM policies WHERE policy=2\"")
            if (!pol.startsWith("Error")) {
                val lines = pol.lines().map { it.trim() }.filter { it.isNotEmpty() }
                superuserGrantedText = lines.size.toString()
            }
        } else {
            zygiskText = "—"
            denylistText = "—"
            superuserGrantedText = "—"
        }

        val selinux = getSelinuxMode()
        selinuxMode = selinux
        selinuxGood = selinux.equals("Enforcing", ignoreCase = true) || selinux.equals("Permissive", ignoreCase = true)

        val level = getBatteryLevel(context)
        val charging = isCharging(context)
        chargingState = charging
        batteryText = "$level%" + if (charging) " charging" else ""

        if (rooted) {
            val st = SovereignBridge.state(context)
            spiritLinkConnected = (st == SovereignBridge.State.READY)
            if (spiritLinkConnected) {
                val policyReadRes = SovereignBridge.policyRead(context)
                spiritAuthorizedText = parseDaemonStoreToMap(policyReadRes).size.toString()
            } else {
                spiritAuthorizedText = "—"
            }
        } else {
            spiritAuthorizedText = "—"
        }

        val batIntent = context.registerReceiver(null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))
        val health = batIntent?.getIntExtra(android.os.BatteryManager.EXTRA_HEALTH, -1) ?: -1
        batteryHealthText = when (health) {
            android.os.BatteryManager.BATTERY_HEALTH_GOOD -> "Good"
            android.os.BatteryManager.BATTERY_HEALTH_OVERHEAT -> "Overheat"
            android.os.BatteryManager.BATTERY_HEALTH_DEAD -> "Dead"
            android.os.BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "Over Voltage"
            android.os.BatteryManager.BATTERY_HEALTH_COLD -> "Cold"
            android.os.BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE -> "Failure"
            else -> "Unknown"
        }
        val tempTenths = batIntent?.getIntExtra(android.os.BatteryManager.EXTRA_TEMPERATURE, -1) ?: -1
        if (tempTenths > 0) {
            batteryTempText = String.format(java.util.Locale.US, "%.1f°C", tempTenths / 10f)
        }

        coroutineScope.launch {
            val cachedStats = getCachedCommunityStats(context)
            if (cachedStats != null) {
                communityStats = cachedStats
            }
            val fetchedStats = fetchCommunityStats(context)
            if (fetchedStats != null) {
                communityStats = fetchedStats
            }
            latestVersion = fetchAppUpdateInfo()?.versionName
            val wall = fetchPatrons()
            if (wall != null) {
                patronCount = wall.size
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Transparent)
                .padding(16.dp)
                .verticalScroll(rememberTabScroll("home"))
                .padding(bottom = 96.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            MascotEggs(
                rooted = rootGood,
                modifier = Modifier
                    .size(120.dp)
                    .clip(CircleShape)
            )
            Text(
                text = stringResource(R.string.sovereign),
                color = sovereignAccent,
                fontSize = 32.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = stringResource(R.string.your_phone_your_rules),
                color = Color.Gray,
                fontSize = 16.sp
            )
            Spacer(modifier = Modifier.height(16.dp))
            if (isBetaHuntChannel()) {
                InfoCard(stringResource(R.string.lbl_easter_eggs_hidden)) {
                    Text(
                        text = stringResource(R.string.there_are_easter_eggs_hidden_around_sovereign_15),
                        color = Color.Gray,
                        fontSize = 14.sp
                    )
                }
            }
            if ("whats_new" !in CustomUiStore.hiddenHomeCards) WhatsNewFeedCard()
            if ("system_status" !in CustomUiStore.hiddenHomeCards) InfoCard(stringResource(R.string.lbl_system_status)) {
                StatusRow(stringResource(R.string.lbl_root_access), if (displayDetail.isNotEmpty()) "${locStatus(context, displayStatus)} · ${locStatus(context, displayDetail)}" else locStatus(context, displayStatus), rootGood || (rootStatus.equals("SOVEREINED", ignoreCase = true) || foxlinkLane))
                StatusRow(stringResource(R.string.lbl_foxlink), locStatus(context, when (wirelessStatus) {
                    WirelessStatus.Connected -> "Connected"
                    WirelessStatus.Paired -> tr(R.string.sv_paired)
                    WirelessStatus.Starting -> tr(R.string.sv_connecting)
                    WirelessStatus.Pairing -> tr(R.string.sv_pairing)
                    WirelessStatus.Searching -> tr(R.string.sv_searching)
                    is WirelessStatus.FoundPairing -> tr(R.string.sv_found)
                    is WirelessStatus.FoundConnect -> tr(R.string.sv_found)
                    is WirelessStatus.Failed -> tr(R.string.sv_failed)
                    WirelessStatus.PairingLost -> tr(R.string.sv_pairing_lost)
                    WirelessStatus.Interrupted -> tr(R.string.sv_interrupted)
                    WirelessStatus.Idle -> tr(R.string.sv_not_paired)
                }), wirelessStatus == WirelessStatus.Connected || wirelessStatus == WirelessStatus.Paired)
                StatusRow(stringResource(R.string.lbl_model), deviceModel, true)
                StatusRow(stringResource(R.string.lbl_android_version_2), androidVersion, true)
                StatusRow(stringResource(R.string.lbl_selinux), locStatus(context, selinuxMode), selinuxGood)
            }
            if ("alpha_core" !in CustomUiStore.hiddenHomeCards) InfoCard(stringResource(R.string.lbl_alpha_core)) {
                StatusRow(stringResource(R.string.lbl_zygisk), locStatus(context, zygiskText), zygiskText.startsWith("ON"))
                StatusRow(stringResource(R.string.lbl_denylist), if (denylistText == "—") "—" else stringResource(R.string.fmt_apps_count, denylistText), denylistText != "—")
                StatusRow(stringResource(R.string.lbl_throne), if (superuserGrantedText == "—") "—" else stringResource(R.string.fmt_granted_count, superuserGrantedText), superuserGrantedText != "—")
                StatusRow(stringResource(R.string.lbl_boot_parser), stringResource(R.string.sv_ready), true)
            }
            if ("spirit_link" !in CustomUiStore.hiddenHomeCards) InfoCard(stringResource(R.string.lbl_spirit_link)) {
                StatusRow(stringResource(R.string.lbl_status), locStatus(context, if (spiritLinkConnected) "Running" else "Not Running"), spiritLinkConnected)
                StatusRow(stringResource(R.string.lbl_authorized_apps), if (spiritAuthorizedText == "—") "—" else stringResource(R.string.fmt_apps_count, spiritAuthorizedText), spiritAuthorizedText != "—")
            }
            if ("battery" !in CustomUiStore.hiddenHomeCards) InfoCard(stringResource(R.string.lbl_battery)) {
                StatusRow(stringResource(R.string.lbl_level), locStatus(context, batteryText), chargingState)
                StatusRow(stringResource(R.string.lbl_health), locStatus(context, batteryHealthText), batteryHealthText == "Good")
                StatusRow(stringResource(R.string.lbl_temperature), batteryTempText, batteryTempText != "—")
            }
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF1A1A24))
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = stringResource(R.string.quick_toggles),
                        color = sovereignAccent,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    val toggles = listOf(
                        "💤" to "Doze", "🚫" to "AdBlock", "⚡" to "Perf", "🌙" to "Night",
                        "👻" to "Hide Root", "❄️" to "Freeze", "🔋" to "Saver",
                        "🌡️" to "Cooling", "🔕" to "DND", "🔄" to "Sync", "📍" to "Location",
                        "📦" to "Spaces", "🔓" to "SELinux", "🔌" to "Charge", "📡" to "Data Saver"
                    )
                    toggles.chunked(4).forEach { row ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            row.forEach { (icon, label) ->
                                QuickToggle(icon, label, Modifier.weight(1f)) { isOn ->
                                    coroutineScope.launch {
                                        when (label) {
                                            "Doze" -> RootShell.execute(if (isOn) "dumpsys deviceidle force-idle" else "dumpsys deviceidle unforce")
                                            "AdBlock" -> {
                                                val moduleExists = withContext(Dispatchers.IO) {
                                                    adBlockModuleExists()
                                                }
                                                if (!moduleExists) {
                                                    Toast.makeText(context, context.getString(R.string.systemless_hosts_module_not_enabled), Toast.LENGTH_SHORT).show()
                                                } else {
                                                    if (isOn) {
                                                        val success = withContext(Dispatchers.IO) {
                                                            installAdBlockHosts()
                                                        }
                                                        if (success) {
                                                            Toast.makeText(context, context.getString(R.string.ad_block_applied_reboot_to_activate), Toast.LENGTH_SHORT).show()
                                                        } else {
                                                            Toast.makeText(context, context.getString(R.string.couldn_t_apply_ad_block_needs_root_or_the_spirit), Toast.LENGTH_SHORT).show()
                                                        }
                                                    } else {
                                                        val adBlockRemoved = withContext(Dispatchers.IO) {
                                                            clearAdBlockHosts()
                                                        }
                                                        if (adBlockRemoved) {
                                                            Toast.makeText(context, context.getString(R.string.ad_block_removed_reboot_to_apply), Toast.LENGTH_SHORT).show()
                                                        } else {
                                                            Toast.makeText(context, context.getString(R.string.couldn_t_remove_ad_block_needs_root_or_the_spiri), Toast.LENGTH_SHORT).show()
                                                        }
                                                    }
                                                }
                                            }
                                            "Perf" -> RootShell.execute(
                                                if (isOn) "for p in /sys/devices/system/cpu/cpufreq/policy*; do echo performance > \$p/scaling_governor; done"
                                                else "for p in /sys/devices/system/cpu/cpufreq/policy*; do echo sched_pixel > \$p/scaling_governor; done"
                                            )
                                            "Night" -> RootShell.execute(if (isOn) "settings put secure night_display_activated 1" else "settings put secure night_display_activated 0")
                                            "Hide Root" -> RootShell.execute(
                                                if (isOn) "magisk --denylist enable"
                                                else "magisk --denylist disable"
                                            )
                                            "Freeze" -> {
                                                val action = if (isOn) "disable" else "enable"
                                                SAFE_BLOATWARE_LIST.forEach { pkg ->
                                                    RootShell.execute("pm $action $pkg")
                                                }
                                            }
                                            "Saver" -> RootShell.execute(if (isOn) "settings put global low_power 1" else "settings put global low_power 0")
                                            "Cooling" -> RootShell.execute(
                                                if (isOn) "am kill-all; for p in /sys/devices/system/cpu/cpufreq/policy*; do echo powersave > \$p/scaling_governor; done"
                                                else "for p in /sys/devices/system/cpu/cpufreq/policy*; do echo sched_pixel > \$p/scaling_governor; done"
                                            )
                                            "DND" -> RootShell.execute(if (isOn) "settings put global zen_mode 2" else "settings put global zen_mode 0")
                                            "Sync" -> RootShell.execute(if (isOn) "settings put global auto_sync 1" else "settings put global auto_sync 0")
                                            "Location" -> RootShell.execute(if (isOn) "settings put secure location_mode 3" else "settings put secure location_mode 0")
                                            "Spaces" -> {
                                                if (!isOn) {
                                                    val spaces = loadVirtualSpaces(context)
                                                    val updated = spaces.map { it.copy(isActive = false) }
                                                    saveVirtualSpaces(context, updated)
                                                } else {
                                                    Toast.makeText(context, context.getString(R.string.pick_a_space_in_the_modules_tab), Toast.LENGTH_SHORT).show()
                                                }
                                            }
                                            "SELinux" -> RootShell.execute(if (isOn) "setenforce 1" else "setenforce 0")
                                            "Charge" -> applyChargeLimitToggle(context, isOn)
                                            "Data Saver" -> RootShell.execute(if (isOn) "cmd netpolicy set restrict-background true" else "cmd netpolicy set restrict-background false")
                                            else -> { /* 5G visual-only */ }
                                        }
                                    }
                                }
                            }
                            repeat(4 - row.size) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
            if ("community" !in CustomUiStore.hiddenHomeCards) InfoCard(stringResource(R.string.lbl_community)) {
                val stats = communityStats
                val downloadsStr = if (stats != null) formatCompactCount(stats.downloads) else "—"
                val starsStr = if (stats != null) formatCompactCount(stats.stars) else "—"
                val contribStr = if (stats != null) formatCompactCount(stats.contributors) else "—"
                val versionStr = latestVersion?.let { "${BuildConfig.VERSION_NAME} · ${tr(R.string.cm_latest, it)}" }
                    ?: BuildConfig.VERSION_NAME

                StatusRow(stringResource(R.string.lbl_downloads), downloadsStr, stats != null)
                StatusRow(stringResource(R.string.lbl_github_stars), starsStr, stats != null)
                StatusRow(stringResource(R.string.lbl_patrons), patronCount?.let { formatCompactCount(it) } ?: "—", patronCount != null)
                StatusRow(stringResource(R.string.lbl_contributors), contribStr, stats != null)
                StatusRow(stringResource(R.string.lbl_version), versionStr, true)
            }
            DeviceReportCard()
        }
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 8.dp, end = 8.dp)
        ) {
            HomePowerButton()
        }
    }
}

@Composable
fun SecureCodeQuickToggle(icon: String, label: String, onToggle: (Boolean) -> Unit = {}) {
    var isOn by remember { mutableStateOf(false) }
    Column(
        modifier = Modifier
            .width(72.dp)
            .height(72.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(Color(0xFF4E4E50))
            .border(1.dp, if (isOn) Color(0xFF950740) else Color(0xFF74747A), RoundedCornerShape(8.dp))
            .clickable {
                isOn = !isOn
                onToggle(isOn)
            }
            .padding(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        M3Text(text = icon, fontSize = 20.sp)
        Spacer(modifier = Modifier.height(4.dp))
        FitText(text = toggleLabel(androidx.compose.ui.platform.LocalContext.current, label), color = if (isOn) Color(0xFFFF7A85) else Color(0xFFA8A8AD), fontSize = 10.sp, maxLines = 1, softWrap = false)
    }
}

@Composable
fun SovereignSecureCodeHome(onNavigateToTab: (Int) -> Unit) {
    var rootStatus by remember { mutableStateOf(tr(R.string.checking)) }
    var rootDetail by remember { mutableStateOf("") }
    var rootGood by remember { mutableStateOf(false) }
    var batteryText by remember { mutableStateOf(tr(R.string.loading)) }
    var chargingState by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE) }
    var oledProtect by remember { mutableStateOf(prefs.getBoolean("oled_protect", false)) }
    LaunchedEffect(isOledProtect) { oledProtect = isOledProtect }

    val wirelessStatus by WirelessDebuggingManager.status.collectAsState()
    // Foxlink honesty (2026-11-25): no root + Foxlink lane verified = say so by name.
    val foxlinkLane = !rootGood && wirelessStatus == WirelessStatus.Connected
    val displayStatus = if (foxlinkLane) tr(R.string.sv_connected_by_foxlink) else rootStatus
    val displayDetail = if (foxlinkLane) tr(R.string.sv_not_rooted) else rootDetail
    LaunchedEffect(Unit) {
        val rooted = RootShell.isRooted()
        val detection = RootProviders.detect(context)
        rootStatus = detection.label
        rootDetail = detection.detail
        rootGood = rooted

        val level = getBatteryLevel(context)
        val charging = isCharging(context)
        chargingState = charging
        batteryText = "$level%" + if (charging) " charging" else ""
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp, vertical = 16.dp)
            .verticalScroll(rememberTabScroll("home_securecode")),
    ) {
        // Kicker line
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top
        ) {
            Column {
                M3Text(
                    text = tr(R.string.sv_sovereign_secure_core),
                    color = SecureCodeAccent,
                    fontSize = 10.sp,
                    letterSpacing = 1.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(4.dp))
                M3Text(
                    text = tr(R.string.sv_secure_core),
                    color = SecureCodeText,
                    fontSize = 21.sp,
                    fontFamily = androidx.compose.ui.text.font.FontFamily.SansSerif,
                    fontWeight = FontWeight.Bold
                )
            }
            HomePowerButton(accentColor = SecureCodeAccent)
        }
        Spacer(modifier = Modifier.height(24.dp))

        // VERDICT HERO card
        SecureCodeHeroFrame {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                SecureCodeEmblemRing {
                    MascotEggs(rooted = rootGood, modifier = Modifier.size(64.dp).clip(CircleShape))
                }
                Spacer(modifier = Modifier.height(16.dp))
                FlowRow(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
                    M3Text(
                        text = locStatus(androidx.compose.ui.platform.LocalContext.current, displayStatus),
                        color = if ((rootStatus.equals("SOVEREINED", ignoreCase = true) || foxlinkLane)) Color(0xFF4ADE80) else SecureCodeAccent,
                        fontSize = 17.sp,
                        fontFamily = androidx.compose.ui.text.font.FontFamily.SansSerif,
                        letterSpacing = 2.sp,
                        fontWeight = FontWeight.Bold
                    )
                    if (displayDetail.isNotEmpty()) {
                        M3Text(
                            text = displayDetail,
                            color = SecureCodeTextDim,
                            fontSize = 12.sp,
                            modifier = Modifier.align(Alignment.CenterVertically)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                val rootText = if (rootGood) tr(R.string.st_granted).uppercase() else tr(R.string.st_denied).uppercase()
                FlowRow(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                    M3Text(text = "⚡ ${tr(R.string.battery).uppercase()} ${locStatus(androidx.compose.ui.platform.LocalContext.current, batteryText)}", fontSize = 11.sp, color = if (chargingState) Color(0xFF4ADE80) else SecureCodeTextDim, fontWeight = FontWeight.SemiBold)
                    M3Text(text = "  •  ", fontSize = 11.sp, color = SecureCodeTextDim)
                    M3Text(text = "🛡️ ROOT: $rootText", fontSize = 11.sp, color = if (rootGood) Color(0xFF4ADE80) else SecureCodeTextDim, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        Spacer(modifier = Modifier.height(24.dp))

        // QUICK STRIP
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val toggles = listOf(
                "💤" to "Doze", "🚫" to "AdBlock", "⚡" to "Perf", "🌙" to "Night",
                "👻" to "Hide Root", "❄️" to "Freeze", "🔋" to "Saver",
                "🌡️" to "Cooling", "🔕" to "DND", "🔄" to "Sync", "📍" to "Location",
                "📦" to "Spaces", "🔓" to "SELinux", "🔌" to "Charge", "📡" to "Data Saver"
            )
            toggles.forEach { (icon, label) ->
                SecureCodeQuickToggle(icon, label) { isOn ->
                    coroutineScope.launch {
                        when (label) {
                            "Doze" -> RootShell.execute(if (isOn) "dumpsys deviceidle force-idle" else "dumpsys deviceidle unforce")
                            "AdBlock" -> {
                                val moduleExists = withContext(Dispatchers.IO) {
                                    adBlockModuleExists()
                                }
                                if (!moduleExists) {
                                    Toast.makeText(context, context.getString(R.string.systemless_hosts_module_not_enabled), Toast.LENGTH_SHORT).show()
                                } else {
                                    if (isOn) {
                                        val success = withContext(Dispatchers.IO) {
                                            installAdBlockHosts()
                                        }
                                        if (success) {
                                            Toast.makeText(context, context.getString(R.string.ad_block_applied_reboot_to_activate), Toast.LENGTH_SHORT).show()
                                        } else {
                                            Toast.makeText(context, context.getString(R.string.couldn_t_apply_ad_block_needs_root_or_the_spirit), Toast.LENGTH_SHORT).show()
                                        }
                                    } else {
                                        val adBlockRemoved = withContext(Dispatchers.IO) {
                                            clearAdBlockHosts()
                                        }
                                        if (adBlockRemoved) {
                                            Toast.makeText(context, context.getString(R.string.ad_block_removed_reboot_to_apply), Toast.LENGTH_SHORT).show()
                                        } else {
                                            Toast.makeText(context, context.getString(R.string.couldn_t_remove_ad_block_needs_root_or_the_spiri), Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                }
                            }
                            "Perf" -> RootShell.execute(
                                if (isOn) "for p in /sys/devices/system/cpu/cpufreq/policy*; do echo performance > \$p/scaling_governor; done"
                                else "for p in /sys/devices/system/cpu/cpufreq/policy*; do echo sched_pixel > \$p/scaling_governor; done"
                            )
                            "Night" -> RootShell.execute(if (isOn) "settings put secure night_display_activated 1" else "settings put secure night_display_activated 0")
                            "Hide Root" -> RootShell.execute(
                                if (isOn) "magisk --denylist enable"
                                else "magisk --denylist disable"
                            )
                            "Freeze" -> {
                                val action = if (isOn) "disable" else "enable"
                                SAFE_BLOATWARE_LIST.forEach { pkg ->
                                    RootShell.execute("pm $action $pkg")
                                }
                            }
                            "Saver" -> RootShell.execute(if (isOn) "settings put global low_power 1" else "settings put global low_power 0")
                            "Cooling" -> RootShell.execute(
                                if (isOn) "am kill-all; for p in /sys/devices/system/cpu/cpufreq/policy*; do echo powersave > \$p/scaling_governor; done"
                                else "for p in /sys/devices/system/cpu/cpufreq/policy*; do echo sched_pixel > \$p/scaling_governor; done"
                            )
                            "DND" -> RootShell.execute(if (isOn) "settings put global zen_mode 2" else "settings put global zen_mode 0")
                            "Sync" -> RootShell.execute(if (isOn) "settings put global auto_sync 1" else "settings put global auto_sync 0")
                            "Location" -> RootShell.execute(if (isOn) "settings put secure location_mode 3" else "settings put secure location_mode 0")
                            "Spaces" -> {
                                if (!isOn) {
                                    val spaces = loadVirtualSpaces(context)
                                    val updated = spaces.map { it.copy(isActive = false) }
                                    saveVirtualSpaces(context, updated)
                                } else {
                                    Toast.makeText(context, context.getString(R.string.pick_a_space_in_the_modules_tab), Toast.LENGTH_SHORT).show()
                                }
                            }
                            "SELinux" -> RootShell.execute(if (isOn) "setenforce 1" else "setenforce 0")
                            "Charge" -> applyChargeLimitToggle(context, isOn)
                            "Data Saver" -> RootShell.execute(if (isOn) "cmd netpolicy set restrict-background true" else "cmd netpolicy set restrict-background false")
                            else -> { /* 5G visual-only */ }
                        }
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(24.dp))

        // SECTION GRID
        val sections = listOf(
            Triple(1, "⚡" to tr(R.string.nav_boost), tr(R.string.sv_tune_your_phone_to_the_max)),
            Triple(2, "📦" to tr(R.string.lbl_modules), tr(R.string.sv_manage_system_modifications)),
            Triple(3, "👑" to tr(R.string.lbl_throne), tr(R.string.sv_root_access_controls)),
            Triple(4, "✨" to tr(R.string.lbl_spirit_link), tr(R.string.sv_advanced_app_integration)),
            Triple(5, "🔧" to tr(R.string.nav_tools), tr(R.string.sv_device_utilities)),
            Triple(6, "⚙️" to tr(R.string.settings), tr(R.string.sv_app_preferences))
        )

        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            sections.chunked(2).forEach { row ->
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    row.forEach { (tabIndex, pair, desc) ->
                        val (icon, title) = pair
                        SecureCodeCard(
                            modifier = Modifier
                                .weight(1f)
                                .clickable { onNavigateToTab(tabIndex) },
                            contentPadding = PaddingValues(16.dp)
                        ) {
                            Column {
                                M3Text(text = icon, fontSize = 19.sp)
                                Spacer(modifier = Modifier.height(8.dp))
                                M3Text(text = title, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = SecureCodeText)
                                Spacer(modifier = Modifier.height(4.dp))
                                M3Text(text = desc, fontSize = 10.sp, color = SecureCodeTextDim, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                            }
                        }
                    }
                    if (row.size == 1) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(24.dp))
        SecureCodeFooter()
    }
}

@Composable
fun CitadelQuickToggle(icon: String, label: String, onToggle: (Boolean) -> Unit = {}) {
    var isOn by remember { mutableStateOf(false) }
    Column(
        modifier = Modifier
            .width(72.dp)
            .height(72.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(Color(0xFF161310))
            .border(1.dp, if (isOn) Color(0xFFC9A227) else Color(0xFF2A2417), RoundedCornerShape(8.dp))
            .clickable {
                isOn = !isOn
                onToggle(isOn)
            }
            .padding(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        M3Text(text = icon, fontSize = 20.sp)
        Spacer(modifier = Modifier.height(4.dp))
        FitText(text = toggleLabel(androidx.compose.ui.platform.LocalContext.current, label), color = if (isOn) Color(0xFFE9CF87) else Color(0xFF8A7A52), fontSize = 10.sp, maxLines = 1, softWrap = false)
    }
}

@Composable
fun CrestQuickToggle(icon: String, label: String, modifier: Modifier = Modifier, onToggle: (Boolean) -> Unit = {}) {
    var isOn by remember { mutableStateOf(false) }
    Column(
        modifier = modifier
            .height(72.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(Color(0xFF101319))
            .border(1.dp, if (isOn) Color(0xFF22D3EE) else Color(0xFF8A7A52).copy(alpha = 0.55f), RoundedCornerShape(8.dp))
            .clickable {
                isOn = !isOn
                onToggle(isOn)
            }
            .padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        M3Text(text = icon, fontSize = 20.sp)
        Spacer(modifier = Modifier.height(4.dp))
        FitText(text = toggleLabel(androidx.compose.ui.platform.LocalContext.current, label), color = if (isOn) Color(0xFF22D3EE) else Color(0xFF8A7A52), fontSize = 10.sp, maxLines = 1, softWrap = false)
    }
}

@Composable
fun CrestToggleRow(label: String, onToggle: (Boolean) -> Unit = {}) {
    var isOn by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable {
                isOn = !isOn
                onToggle(isOn)
            }
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        M3Text(text = toggleLabel(androidx.compose.ui.platform.LocalContext.current, label), color = Color(0xFFF0E7D3), fontSize = 13.sp)
        Box(
            modifier = Modifier
                .width(46.dp)
                .height(26.dp)
                .clip(RoundedCornerShape(13.dp))
                .background(Color(0xFF0A0E18))
                .border(1.dp, if (isOn) Color(0xFF22D3EE) else Color(0xFF8A7A52), RoundedCornerShape(13.dp))
                .padding(3.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(18.dp)
                    .align(if (isOn) Alignment.CenterEnd else Alignment.CenterStart)
                    .clip(CircleShape)
                    .background(if (isOn) Color(0xFF22D3EE) else Color(0xFFC9A227))
            )
        }
    }
}

@Composable
fun CrestPanelHeader(title: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(Brush.horizontalGradient(listOf(Color(0xFF8A7A52), Color(0xFFC9A227), Color(0xFF8A7A52))))
            .padding(vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        M3Text(text = title, color = Color(0xFF0A0E18), fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
    }
}

@Composable
fun SovereignCrestHome(onNavigateToTab: (Int) -> Unit) {
    var rootStatus by remember { mutableStateOf(tr(R.string.checking)) }
    var rootDetail by remember { mutableStateOf("") }
    var rootGood by remember { mutableStateOf(false) }
    var batteryText by remember { mutableStateOf(tr(R.string.loading)) }
    var batteryLevel by remember { mutableStateOf(0) }
    var chargingState by remember { mutableStateOf(false) }
    var deckExpanded by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    val wirelessStatus by WirelessDebuggingManager.status.collectAsState()
    // Foxlink honesty (2026-11-25): no root + Foxlink lane verified = say so by name.
    val foxlinkLane = !rootGood && wirelessStatus == WirelessStatus.Connected
    val displayStatus = if (foxlinkLane) tr(R.string.sv_connected_by_foxlink) else rootStatus
    val displayDetail = if (foxlinkLane) tr(R.string.sv_not_rooted) else rootDetail
    LaunchedEffect(Unit) {
        val rooted = RootShell.isRooted()
        val detection = RootProviders.detect(context)
        rootStatus = detection.label
        rootDetail = detection.detail
        rootGood = rooted

        val level = getBatteryLevel(context)
        val charging = isCharging(context)
        chargingState = charging
        batteryLevel = level
        batteryText = "$level%" + if (charging) " charging" else ""
    }

    val onToggleAction: (String, Boolean) -> Unit = { label, isOn ->
        coroutineScope.launch {
            when (label) {
                            "Doze" -> RootShell.execute(if (isOn) "dumpsys deviceidle force-idle" else "dumpsys deviceidle unforce")
                            "AdBlock" -> {
                                val moduleExists = withContext(Dispatchers.IO) {
                                    adBlockModuleExists()
                                }
                                if (!moduleExists) {
                                    Toast.makeText(context, context.getString(R.string.systemless_hosts_module_not_enabled), Toast.LENGTH_SHORT).show()
                                } else {
                                    if (isOn) {
                                        val success = withContext(Dispatchers.IO) {
                                            installAdBlockHosts()
                                        }
                                        if (success) {
                                            Toast.makeText(context, context.getString(R.string.ad_block_applied_reboot_to_activate), Toast.LENGTH_SHORT).show()
                                        } else {
                                            Toast.makeText(context, context.getString(R.string.couldn_t_apply_ad_block_needs_root_or_the_spirit), Toast.LENGTH_SHORT).show()
                                        }
                                    } else {
                                        val adBlockRemoved = withContext(Dispatchers.IO) {
                                            clearAdBlockHosts()
                                        }
                                        if (adBlockRemoved) {
                                            Toast.makeText(context, context.getString(R.string.ad_block_removed_reboot_to_apply), Toast.LENGTH_SHORT).show()
                                        } else {
                                            Toast.makeText(context, context.getString(R.string.couldn_t_remove_ad_block_needs_root_or_the_spiri), Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                }
                            }
                            "Perf" -> RootShell.execute(
                                if (isOn) "for p in /sys/devices/system/cpu/cpufreq/policy*; do echo performance > \$p/scaling_governor; done"
                                else "for p in /sys/devices/system/cpu/cpufreq/policy*; do echo sched_pixel > \$p/scaling_governor; done"
                            )
                            "Night" -> RootShell.execute(if (isOn) "settings put secure night_display_activated 1" else "settings put secure night_display_activated 0")
                            "Hide Root" -> RootShell.execute(
                                if (isOn) "magisk --denylist enable"
                                else "magisk --denylist disable"
                            )
                            "Freeze" -> {
                                val action = if (isOn) "disable" else "enable"
                                SAFE_BLOATWARE_LIST.forEach { pkg ->
                                    RootShell.execute("pm $action $pkg")
                                }
                            }
                            "Saver" -> RootShell.execute(if (isOn) "settings put global low_power 1" else "settings put global low_power 0")
                            "Cooling" -> RootShell.execute(
                                if (isOn) "am kill-all; for p in /sys/devices/system/cpu/cpufreq/policy*; do echo powersave > \$p/scaling_governor; done"
                                else "for p in /sys/devices/system/cpu/cpufreq/policy*; do echo sched_pixel > \$p/scaling_governor; done"
                            )
                            "DND" -> RootShell.execute(if (isOn) "settings put global zen_mode 2" else "settings put global zen_mode 0")
                            "Sync" -> RootShell.execute(if (isOn) "settings put global auto_sync 1" else "settings put global auto_sync 0")
                            "Location" -> RootShell.execute(if (isOn) "settings put secure location_mode 3" else "settings put secure location_mode 0")
                            "Spaces" -> {
                                if (!isOn) {
                                    val spaces = loadVirtualSpaces(context)
                                    val updated = spaces.map { it.copy(isActive = false) }
                                    saveVirtualSpaces(context, updated)
                                } else {
                                    Toast.makeText(context, context.getString(R.string.pick_a_space_in_the_modules_tab), Toast.LENGTH_SHORT).show()
                                }
                            }
                            "SELinux" -> RootShell.execute(if (isOn) "setenforce 1" else "setenforce 0")
                            "Charge" -> applyChargeLimitToggle(context, isOn)
                            "Data Saver" -> RootShell.execute(if (isOn) "cmd netpolicy set restrict-background true" else "cmd netpolicy set restrict-background false")
                            else -> { /* 5G visual-only */ }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Transparent)
            .padding(16.dp)
            .verticalScroll(rememberTabScroll("home_crest")),
    ) {
        // Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top
        ) {
            Column {
                M3Text(
                    text = tr(R.string.sv_sovereign_crest_2),
                    color = Color(0xFF22D3EE),
                    fontSize = 10.sp,
                    letterSpacing = 1.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(4.dp))
                M3Text(
                    text = tr(R.string.sv_sovereign_crest),
                    color = Color(0xFFE9CF87),
                    fontSize = 21.sp,
                    fontFamily = androidx.compose.ui.text.font.FontFamily.Serif
                )
            }
            HomePowerButton(accentColor = Color(0xFFD4AF37))
        }
        Spacer(modifier = Modifier.height(20.dp))

        // Fox crest hero
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(92.dp)
                    .border(3.dp, Color(0xFFC9A227), CircleShape)
                    .padding(4.dp)
                    .border(1.dp, Color(0xFF22D3EE), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                MascotEggs(rooted = rootGood, modifier = Modifier.size(76.dp).clip(CircleShape))
            }
            Spacer(modifier = Modifier.height(12.dp))
            M3Text(
                text = "SOVEREIGN",
                color = Color(0xFFE9CF87),
                fontSize = 24.sp,
                fontFamily = androidx.compose.ui.text.font.FontFamily.Serif,
                letterSpacing = 4.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(4.dp))
            FlowRow(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
                M3Text(
                    text = locStatus(androidx.compose.ui.platform.LocalContext.current, displayStatus),
                    color = if ((rootStatus.equals("SOVEREINED", ignoreCase = true) || foxlinkLane)) Color(0xFF4ADE80) else Color(0xFF22D3EE),
                    fontSize = 13.sp,
                    letterSpacing = 2.sp,
                    fontWeight = FontWeight.Medium
                )
                if (displayDetail.isNotEmpty()) {
                    M3Text(
                        text = displayDetail,
                        color = Color(0xFF8A7A52),
                        fontSize = 11.sp,
                        modifier = Modifier.align(Alignment.CenterVertically)
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(20.dp))

        // Battery gauge
        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center
        ) {
            Box(modifier = Modifier.size(168.dp), contentAlignment = Alignment.Center) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val stroke = 10.dp.toPx()
                    val inset = stroke / 2f + 2.dp.toPx()
                    val arcSize = androidx.compose.ui.geometry.Size(size.width - inset * 2, size.height - inset * 2)
                    val arcTopLeft = androidx.compose.ui.geometry.Offset(inset, inset)
                    drawCircle(color = Color(0xFFC9A227), style = Stroke(width = 2.dp.toPx()))
                    drawArc(color = Color(0xFF3A3220), startAngle = -90f, sweepAngle = 360f, useCenter = false, topLeft = arcTopLeft, size = arcSize, style = Stroke(width = stroke))
                    drawArc(color = Color(0xFF22D3EE), startAngle = -90f, sweepAngle = 360f * (batteryLevel / 100f), useCenter = false, topLeft = arcTopLeft, size = arcSize, style = Stroke(width = stroke, cap = androidx.compose.ui.graphics.StrokeCap.Round))
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    M3Text(text = tr(R.string.battery).uppercase(), color = Color(0xFFE9CF87), fontSize = 10.sp, letterSpacing = 2.sp, fontWeight = FontWeight.Bold)
                    M3Text(text = "$batteryLevel%", color = Color(0xFF22D3EE), fontSize = 40.sp, fontWeight = FontWeight.Bold)
                    if (chargingState) {
                        M3Text(text = ("⚡ " + tr(R.string.sai2_charging).uppercase()), color = Color(0xFF22D3EE), fontSize = 10.sp, letterSpacing = 1.sp)
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(20.dp))

        // COMMAND + DECK panels
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xFF101319))
                    .border(1.dp, Color(0xFF8A7A52).copy(alpha = 0.55f), RoundedCornerShape(10.dp))
            ) {
                CrestPanelHeader(tr(R.string.command).uppercase())
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        M3Text(text = tr(R.string.lbl_root_access).uppercase(), color = Color(0xFF8A7A52), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        M3Text(text = if (rootGood) tr(R.string.auto_online) else if (foxlinkLane) "FOXLINK" else tr(R.string.auto_offline), color = Color(0xFF22D3EE), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        M3Text(text = tr(R.string.lbl_daemon).uppercase(), color = Color(0xFF8A7A52), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        M3Text(text = if (rootGood) tr(R.string.sv_active).uppercase() else tr(R.string.sov2_idle).uppercase(), color = Color(0xFF22D3EE), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        M3Text(text = tr(R.string.battery).uppercase(), color = Color(0xFF8A7A52), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        M3Text(text = locStatus(androidx.compose.ui.platform.LocalContext.current, batteryText).uppercase(), color = Color(0xFF22D3EE), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xFF101319))
                    .border(1.dp, Color(0xFF8A7A52).copy(alpha = 0.55f), RoundedCornerShape(10.dp))
            ) {
                CrestPanelHeader(tr(R.string.auto_controls).uppercase())
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
                    listOf("Doze", "AdBlock", "Perf", "Spaces").forEach { label ->
                        CrestToggleRow(label) { isOn -> onToggleAction(label, isOn) }
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(20.dp))

        // FULL DECK collapsible — the remaining twelve toggles
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { deckExpanded = !deckExpanded }
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            M3Text(text = tr(R.string.sv_full_deck), color = Color(0xFFE9CF87), fontSize = 14.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
            Spacer(modifier = Modifier.weight(1f))
            M3Text(text = if (deckExpanded) "▾" else "▸", color = Color(0xFF22D3EE), fontSize = 16.sp, fontWeight = FontWeight.Bold)
        }
        if (deckExpanded) {
            Spacer(modifier = Modifier.height(8.dp))
            val restToggles = listOf(
                "🌙" to "Night", "👻" to "Hide Root", "❄️" to "Freeze",
                "🔋" to "Saver", "🌡️" to "Cooling", "🔕" to "DND", "🔄" to "Sync",
                "📍" to "Location", "🔓" to "SELinux", "🔌" to "Charge", "📡" to "Data Saver"
            )
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                restToggles.chunked(4).forEach { row ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        row.forEach { (icon, label) ->
                            CrestQuickToggle(icon, label, Modifier.weight(1f)) { isOn -> onToggleAction(label, isOn) }
                        }
                        repeat(4 - row.size) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(24.dp))

        // SECTION GRID
        val sections = listOf(
            Triple(1, "⚡" to tr(R.string.nav_boost), tr(R.string.sv_tune_your_phone_to_the_max)),
            Triple(2, "📦" to tr(R.string.lbl_modules), tr(R.string.sv_manage_system_modifications)),
            Triple(3, "👑" to tr(R.string.lbl_throne), tr(R.string.sv_root_access_controls)),
            Triple(4, "✨" to tr(R.string.lbl_spirit_link), tr(R.string.sv_advanced_app_integration)),
            Triple(5, "🔧" to tr(R.string.nav_tools), tr(R.string.sv_device_utilities)),
            Triple(6, "⚙️" to tr(R.string.settings), tr(R.string.sv_app_preferences))
        )

        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            sections.chunked(2).forEach { row ->
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    row.forEach { (tabIndex, pair, desc) ->
                        val (icon, title) = pair
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color(0xFF101319))
                                .border(1.dp, Color(0xFF8A7A52).copy(alpha = 0.55f), RoundedCornerShape(10.dp))
                                .clickable { onNavigateToTab(tabIndex) }
                                .padding(16.dp)
                        ) {
                            Column {
                                M3Text(text = icon, fontSize = 19.sp)
                                Spacer(modifier = Modifier.height(8.dp))
                                M3Text(text = title, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color(0xFFF0E7D3))
                                Spacer(modifier = Modifier.height(4.dp))
                                M3Text(text = desc, fontSize = 10.sp, color = Color(0xFF8A7A52), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                            }
                        }
                    }
                    if (row.size == 1) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(24.dp))
    }
}

@Composable
fun TacticalQuickToggle(icon: String, label: String, modifier: Modifier = Modifier, onToggle: (Boolean) -> Unit = {}) {
    var isOn by remember { mutableStateOf(false) }
    Box(
        modifier = modifier
            .aspectRatio(1f)
            .background(Color(0xFF160404))
            .border(1.dp, if (isOn) Color(0xFFFF3131) else Color(0xFF5A1512))
            .drawBehind {
                val len = 7.dp.toPx()
                val sw = 2.dp.toPx()
                val c = if (isOn) Color(0xFFFF3131) else Color(0xFF5A1512)
                drawLine(c, Offset(0f, 0f), Offset(len, 0f), sw)
                drawLine(c, Offset(0f, 0f), Offset(0f, len), sw)
                drawLine(c, Offset(size.width - len, 0f), Offset(size.width, 0f), sw)
                drawLine(c, Offset(size.width, 0f), Offset(size.width, len), sw)
                drawLine(c, Offset(0f, size.height - len), Offset(0f, size.height), sw)
                drawLine(c, Offset(0f, size.height), Offset(len, size.height), sw)
                drawLine(c, Offset(size.width, size.height - len), Offset(size.width, size.height), sw)
                drawLine(c, Offset(size.width - len, size.height), Offset(size.width, size.height), sw)
            }
            .clickable {
                isOn = !isOn
                onToggle(isOn)
            }
            .padding(6.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            M3Text(text = icon, fontSize = 18.sp)
            Spacer(modifier = Modifier.height(2.dp))
            FitText(text = toggleLabel(androidx.compose.ui.platform.LocalContext.current, label), color = if (isOn) Color(0xFFFF3131) else Color(0xFFC0534F), fontSize = 8.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, maxLines = 1, softWrap = false)
            Spacer(modifier = Modifier.height(4.dp))
            Box(modifier = Modifier.size(7.dp).background(if (isOn) Color(0xFFFF3131) else Color(0xFF5A1512)))
        }
    }
}
@Composable
fun TacticalStatusCard(title: String, value: String, sub: String, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .background(Color(0xFF160404))
            .border(1.dp, Color(0xFF5A1512))
            .drawBehind {
                val len = 9.dp.toPx()
                val sw = 2.dp.toPx()
                val c = Color(0xFFFF3131)
                drawLine(c, androidx.compose.ui.geometry.Offset(0f, 0f), androidx.compose.ui.geometry.Offset(len, 0f), sw)
                drawLine(c, androidx.compose.ui.geometry.Offset(0f, 0f), androidx.compose.ui.geometry.Offset(0f, len), sw)
                drawLine(c, androidx.compose.ui.geometry.Offset(size.width - len, 0f), androidx.compose.ui.geometry.Offset(size.width, 0f), sw)
                drawLine(c, androidx.compose.ui.geometry.Offset(size.width, 0f), androidx.compose.ui.geometry.Offset(size.width, len), sw)
                drawLine(c, androidx.compose.ui.geometry.Offset(0f, size.height - len), androidx.compose.ui.geometry.Offset(0f, size.height), sw)
                drawLine(c, androidx.compose.ui.geometry.Offset(0f, size.height), androidx.compose.ui.geometry.Offset(len, size.height), sw)
                drawLine(c, androidx.compose.ui.geometry.Offset(size.width, size.height - len), androidx.compose.ui.geometry.Offset(size.width, size.height), sw)
                drawLine(c, androidx.compose.ui.geometry.Offset(size.width - len, size.height), androidx.compose.ui.geometry.Offset(size.width, size.height), sw)
            }
            .padding(12.dp)
    ) {
        Column {
            M3Text(text = title, color = Color(0xFFC0534F), fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
            Spacer(modifier = Modifier.height(4.dp))
            FitText(text = value, color = Color(0xFFF3E2E2), fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            Spacer(modifier = Modifier.height(2.dp))
            M3Text(text = sub, color = Color(0xFFC0534F), fontSize = 9.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun SovereignTacticalHome(onNavigateToTab: (Int) -> Unit) {
    var rootStatus by remember { mutableStateOf(tr(R.string.checking)) }
    var rootDetail by remember { mutableStateOf("") }
    var rootGood by remember { mutableStateOf(false) }
    var batteryText by remember { mutableStateOf(tr(R.string.loading)) }
    var batteryLevel by remember { mutableStateOf(0) }
    var chargingState by remember { mutableStateOf(false) }
    var cpuTemp by remember { mutableStateOf("—") }
    var deckExpanded by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    val wirelessStatus by WirelessDebuggingManager.status.collectAsState()
    // Foxlink honesty (2026-11-25): no root + Foxlink lane verified = say so by name.
    val foxlinkLane = !rootGood && wirelessStatus == WirelessStatus.Connected
    val displayStatus = if (foxlinkLane) tr(R.string.sv_connected_by_foxlink) else rootStatus
    val displayDetail = if (foxlinkLane) tr(R.string.sv_not_rooted) else rootDetail
    LaunchedEffect(Unit) {
        val rooted = RootShell.isRooted()
        val detection = RootProviders.detect(context)
        rootStatus = detection.label
        rootDetail = detection.detail
        rootGood = rooted

        val level = getBatteryLevel(context)
        val charging = isCharging(context)
        chargingState = charging
        batteryLevel = level
        batteryText = "$level%" + if (charging) " charging" else ""

        if (rooted) {
            readCpuTempC()?.let { cpuTemp = "${it}°C" }
        }
    }

    val onToggleAction: (String, Boolean) -> Unit = { label, isOn ->
        coroutineScope.launch {
            when (label) {
                            "Doze" -> RootShell.execute(if (isOn) "dumpsys deviceidle force-idle" else "dumpsys deviceidle unforce")
                            "AdBlock" -> {
                                val moduleExists = withContext(Dispatchers.IO) {
                                    adBlockModuleExists()
                                }
                                if (!moduleExists) {
                                    Toast.makeText(context, context.getString(R.string.systemless_hosts_module_not_enabled), Toast.LENGTH_SHORT).show()
                                } else {
                                    if (isOn) {
                                        val success = withContext(Dispatchers.IO) {
                                            installAdBlockHosts()
                                        }
                                        if (success) {
                                            Toast.makeText(context, context.getString(R.string.ad_block_applied_reboot_to_activate), Toast.LENGTH_SHORT).show()
                                        } else {
                                            Toast.makeText(context, context.getString(R.string.couldn_t_apply_ad_block_needs_root_or_the_spirit), Toast.LENGTH_SHORT).show()
                                        }
                                    } else {
                                        val adBlockRemoved = withContext(Dispatchers.IO) {
                                            clearAdBlockHosts()
                                        }
                                        if (adBlockRemoved) {
                                            Toast.makeText(context, context.getString(R.string.ad_block_removed_reboot_to_apply), Toast.LENGTH_SHORT).show()
                                        } else {
                                            Toast.makeText(context, context.getString(R.string.couldn_t_remove_ad_block_needs_root_or_the_spiri), Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                }
                            }
                            "Perf" -> RootShell.execute(
                                if (isOn) "for p in /sys/devices/system/cpu/cpufreq/policy*; do echo performance > \$p/scaling_governor; done"
                                else "for p in /sys/devices/system/cpu/cpufreq/policy*; do echo sched_pixel > \$p/scaling_governor; done"
                            )
                            "Night" -> RootShell.execute(if (isOn) "settings put secure night_display_activated 1" else "settings put secure night_display_activated 0")
                            "Hide Root" -> RootShell.execute(
                                if (isOn) "magisk --denylist enable"
                                else "magisk --denylist disable"
                            )
                            "Freeze" -> {
                                val action = if (isOn) "disable" else "enable"
                                SAFE_BLOATWARE_LIST.forEach { pkg ->
                                    RootShell.execute("pm $action $pkg")
                                }
                            }
                            "Saver" -> RootShell.execute(if (isOn) "settings put global low_power 1" else "settings put global low_power 0")
                            "Cooling" -> RootShell.execute(
                                if (isOn) "am kill-all; for p in /sys/devices/system/cpu/cpufreq/policy*; do echo powersave > \$p/scaling_governor; done"
                                else "for p in /sys/devices/system/cpu/cpufreq/policy*; do echo sched_pixel > \$p/scaling_governor; done"
                            )
                            "DND" -> RootShell.execute(if (isOn) "settings put global zen_mode 2" else "settings put global zen_mode 0")
                            "Sync" -> RootShell.execute(if (isOn) "settings put global auto_sync 1" else "settings put global auto_sync 0")
                            "Location" -> RootShell.execute(if (isOn) "settings put secure location_mode 3" else "settings put secure location_mode 0")
                            "Spaces" -> {
                                if (!isOn) {
                                    val spaces = loadVirtualSpaces(context)
                                    val updated = spaces.map { it.copy(isActive = false) }
                                    saveVirtualSpaces(context, updated)
                                } else {
                                    Toast.makeText(context, context.getString(R.string.pick_a_space_in_the_modules_tab), Toast.LENGTH_SHORT).show()
                                }
                            }
                            "SELinux" -> RootShell.execute(if (isOn) "setenforce 1" else "setenforce 0")
                            "Charge" -> applyChargeLimitToggle(context, isOn)
                            "Data Saver" -> RootShell.execute(if (isOn) "cmd netpolicy set restrict-background true" else "cmd netpolicy set restrict-background false")
                            else -> { /* 5G visual-only */ }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Transparent)
            .padding(16.dp)
            .verticalScroll(rememberTabScroll("home_tactical")),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            MascotEggs(rooted = rootGood, modifier = Modifier.size(44.dp).clip(CircleShape))
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                M3Text(text = tr(R.string.sv_sovereign_tactical), color = Color(0xFFFF3131), fontSize = 10.sp, letterSpacing = 1.sp, fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.height(4.dp))
                M3Text(text = tr(R.string.sv_tactical_hud), color = Color(0xFFFFC9C9), fontSize = 21.sp, fontWeight = FontWeight.Bold, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
            }
            HomePowerButton(accentColor = Color(0xFFFF3131))
        }
        Spacer(modifier = Modifier.height(20.dp))

        // Diagnostics waveform (decoration, no data)
        M3Text(text = tr(R.string.sv_system_diagnostics), color = Color(0xFFFFC9C9), fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
        Spacer(modifier = Modifier.height(8.dp))
        Box(
            modifier = Modifier.fillMaxWidth().height(64.dp).background(Color(0xFF0D0202)).border(1.dp, Color(0xFF5A1512))
        ) {
            Canvas(modifier = Modifier.fillMaxSize().padding(6.dp)) {
                val gridColor = Color(0xFF5A1512).copy(alpha = 0.35f)
                for (i in 1..3) {
                    val y = size.height * i / 4f
                    drawLine(gridColor, androidx.compose.ui.geometry.Offset(0f, y), androidx.compose.ui.geometry.Offset(size.width, y), 1f)
                }
                for (i in 1..7) {
                    val x = size.width * i / 8f
                    drawLine(gridColor, androidx.compose.ui.geometry.Offset(x, 0f), androidx.compose.ui.geometry.Offset(x, size.height), 1f)
                }
                val pts = listOf(0.55f, 0.30f, 0.62f, 0.18f, 0.48f, 0.72f, 0.38f, 0.58f, 0.12f, 0.52f, 0.42f, 0.68f, 0.28f, 0.50f, 0.33f, 0.60f, 0.44f, 0.22f, 0.56f, 0.40f)
                val step = size.width / (pts.size - 1)
                for (i in 0 until pts.size - 1) {
                    drawLine(Color(0xFFFF3131), androidx.compose.ui.geometry.Offset(i * step, pts[i] * size.height), androidx.compose.ui.geometry.Offset((i + 1) * step, pts[i + 1] * size.height), 2.5f)
                }
            }
        }
        Spacer(modifier = Modifier.height(16.dp))

        // Status cards - real state only
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TacticalStatusCard(tr(R.string.sv_root_status), locStatus(androidx.compose.ui.platform.LocalContext.current, displayStatus), displayDetail.ifEmpty { "—" }, Modifier.weight(1f))
            TacticalStatusCard(tr(R.string.lbl_daemon).uppercase(), if (rootGood) tr(R.string.sv_active).uppercase() else tr(R.string.sov2_idle).uppercase(), tr(R.string.sv_sovereign_daemon), Modifier.weight(1f))
        }
        Spacer(modifier = Modifier.height(8.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TacticalStatusCard(tr(R.string.battery).uppercase(), locStatus(androidx.compose.ui.platform.LocalContext.current, batteryText).uppercase(), if (chargingState) tr(R.string.sai2_charging).uppercase() else tr(R.string.sv_not_charging), Modifier.weight(1f))
            TacticalStatusCard(tr(R.string.sv_cpu_temp), cpuTemp, tr(R.string.sv_thermal_hal), Modifier.weight(1f))
        }
        Spacer(modifier = Modifier.height(20.dp))

        // SYSTEM CONTROLS - first eight toggles as bracket tiles
        M3Text(text = tr(R.string.sv_system_controls), color = Color(0xFFFFC9C9), fontSize = 13.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
        Spacer(modifier = Modifier.height(8.dp))
        val tacToggles = listOf(
            "💤" to "Doze", "🚫" to "AdBlock", "⚡" to "Perf", "🌙" to "Night",
            "👻" to "Hide Root", "❄️" to "Freeze", "🔋" to "Saver"
        )
        tacToggles.chunked(4).forEach { rowItems ->
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                rowItems.forEach { (icon, label) ->
                    TacticalQuickToggle(icon, label, Modifier.weight(1f)) { isOn -> onToggleAction(label, isOn) }
                }
                repeat(4 - rowItems.size) { Spacer(modifier = Modifier.weight(1f)) }
            }
            Spacer(modifier = Modifier.height(8.dp))
        }
        Spacer(modifier = Modifier.height(12.dp))

// FULL DECK collapsible — the remaining twelve toggles
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { deckExpanded = !deckExpanded }
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            M3Text(text = tr(R.string.sv_more_controls), color = Color(0xFFFFC9C9), fontSize = 14.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
            Spacer(modifier = Modifier.weight(1f))
            M3Text(text = if (deckExpanded) "▾" else "▸", color = Color(0xFFFF3131), fontSize = 16.sp, fontWeight = FontWeight.Bold)
        }
        if (deckExpanded) {
            Spacer(modifier = Modifier.height(8.dp))
                        val restToggles = listOf(
                "🌡️" to "Cooling", "🔕" to "DND", "🔄" to "Sync", "📍" to "Location",
                "📦" to "Spaces", "🔓" to "SELinux", "🔌" to "Charge", "📡" to "Data Saver"
            )
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                restToggles.chunked(4).forEach { row ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        row.forEach { (icon, label) ->
                            TacticalQuickToggle(icon, label, Modifier.weight(1f)) { isOn -> onToggleAction(label, isOn) }
                        }
                        repeat(4 - row.size) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(24.dp))

// SECTION GRID
        val sections = listOf(
            Triple(1, "⚡" to tr(R.string.nav_boost), tr(R.string.sv_tune_your_phone_to_the_max)),
            Triple(2, "📦" to tr(R.string.lbl_modules), tr(R.string.sv_manage_system_modifications)),
            Triple(3, "👑" to tr(R.string.lbl_throne), tr(R.string.sv_root_access_controls)),
            Triple(4, "✨" to tr(R.string.lbl_spirit_link), tr(R.string.sv_advanced_app_integration)),
            Triple(5, "🔧" to tr(R.string.nav_tools), tr(R.string.sv_device_utilities)),
            Triple(6, "⚙️" to tr(R.string.settings), tr(R.string.sv_app_preferences))
        )

        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            sections.chunked(2).forEach { row ->
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    row.forEach { (tabIndex, pair, desc) ->
                        val (icon, title) = pair
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color(0xFF160404))
                                .border(1.dp, Color(0xFFC0534F).copy(alpha = 0.55f), RoundedCornerShape(10.dp))
                                .clickable { onNavigateToTab(tabIndex) }
                                .padding(16.dp)
                        ) {
                            Column {
                                M3Text(text = icon, fontSize = 19.sp)
                                Spacer(modifier = Modifier.height(8.dp))
                                M3Text(text = title, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color(0xFFF3E2E2))
                                Spacer(modifier = Modifier.height(4.dp))
                                M3Text(text = desc, fontSize = 10.sp, color = Color(0xFFC0534F), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                            }
                        }
                    }
                    if (row.size == 1) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(24.dp))
    }
}


@Composable
fun NetrunnerTile(icon: String, bigName: String, sub: String, modifier: Modifier = Modifier, onToggle: (Boolean) -> Unit = {}) {
    var isOn by remember { mutableStateOf(false) }
    Box(
        modifier = modifier
            .height(78.dp)
            .clip(CutCornerShape(10.dp))
            .background(Color(0xFF061014))
            .border(1.dp, if (isOn) Color(0xFFD8E021) else Color(0xFF00E5FF).copy(alpha = 0.55f), CutCornerShape(10.dp))
            .clickable {
                isOn = !isOn
                onToggle(isOn)
            }
            .padding(10.dp)
    ) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                M3Text(text = icon, fontSize = 16.sp)
                Spacer(modifier = Modifier.width(7.dp))
                FitText(text = bigName, color = Color(0xFF00E5FF), fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
            }
            Spacer(modifier = Modifier.height(3.dp))
            FitText(text = sub, color = Color(0xFF5E8A99), fontSize = 10.sp, maxLines = 1, softWrap = false)
            Spacer(modifier = Modifier.weight(1f))
            M3Text(text = if (isOn) ("■ " + tr(R.string.sv_active).uppercase()) else ("□ " + tr(R.string.auto_standby).uppercase()), color = if (isOn) Color(0xFFD8E021) else Color(0xFF5E8A99), fontSize = 9.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
fun NetrunnerQuickToggle(icon: String, label: String, modifier: Modifier = Modifier, onToggle: (Boolean) -> Unit = {}) {
    var isOn by remember { mutableStateOf(false) }
    Column(
        modifier = modifier
            .height(72.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(Color(0xFF061014))
            .border(1.dp, if (isOn) Color(0xFFD8E021) else Color(0xFF5E8A99).copy(alpha = 0.55f), RoundedCornerShape(8.dp))
            .clickable {
                isOn = !isOn
                onToggle(isOn)
            }
            .padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        M3Text(text = icon, fontSize = 20.sp)
        Spacer(modifier = Modifier.height(4.dp))
        FitText(text = toggleLabel(androidx.compose.ui.platform.LocalContext.current, label), color = if (isOn) Color(0xFFD8E021) else Color(0xFF5E8A99), fontSize = 10.sp, maxLines = 1, softWrap = false)
    }
}
@Composable
fun SovereignNetrunnerHome(onNavigateToTab: (Int) -> Unit) {
    var rootStatus by remember { mutableStateOf(tr(R.string.checking)) }
    var rootDetail by remember { mutableStateOf("") }
    var rootGood by remember { mutableStateOf(false) }
    var batteryText by remember { mutableStateOf(tr(R.string.loading)) }
    var batteryLevel by remember { mutableStateOf(0) }
    var chargingState by remember { mutableStateOf(false) }
    var cpuTemp by remember { mutableStateOf("—") }
    var deckExpanded by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    val wirelessStatus by WirelessDebuggingManager.status.collectAsState()
    // Foxlink honesty (2026-11-25): no root + Foxlink lane verified = say so by name.
    val foxlinkLane = !rootGood && wirelessStatus == WirelessStatus.Connected
    val displayStatus = if (foxlinkLane) tr(R.string.sv_connected_by_foxlink) else rootStatus
    val displayDetail = if (foxlinkLane) tr(R.string.sv_not_rooted) else rootDetail
    LaunchedEffect(Unit) {
        val rooted = RootShell.isRooted()
        val detection = RootProviders.detect(context)
        rootStatus = detection.label
        rootDetail = detection.detail
        rootGood = rooted

        val level = getBatteryLevel(context)
        val charging = isCharging(context)
        chargingState = charging
        batteryLevel = level
        batteryText = "$level%" + if (charging) " charging" else ""

        if (rooted) {
            readCpuTempC()?.let { cpuTemp = "${it}°C" }
        }
    }

    val onToggleAction: (String, Boolean) -> Unit = { label, isOn ->
        coroutineScope.launch {
            when (label) {
                            "Doze" -> RootShell.execute(if (isOn) "dumpsys deviceidle force-idle" else "dumpsys deviceidle unforce")
                            "AdBlock" -> {
                                val moduleExists = withContext(Dispatchers.IO) {
                                    adBlockModuleExists()
                                }
                                if (!moduleExists) {
                                    Toast.makeText(context, context.getString(R.string.systemless_hosts_module_not_enabled), Toast.LENGTH_SHORT).show()
                                } else {
                                    if (isOn) {
                                        val success = withContext(Dispatchers.IO) {
                                            installAdBlockHosts()
                                        }
                                        if (success) {
                                            Toast.makeText(context, context.getString(R.string.ad_block_applied_reboot_to_activate), Toast.LENGTH_SHORT).show()
                                        } else {
                                            Toast.makeText(context, context.getString(R.string.couldn_t_apply_ad_block_needs_root_or_the_spirit), Toast.LENGTH_SHORT).show()
                                        }
                                    } else {
                                        val adBlockRemoved = withContext(Dispatchers.IO) {
                                            clearAdBlockHosts()
                                        }
                                        if (adBlockRemoved) {
                                            Toast.makeText(context, context.getString(R.string.ad_block_removed_reboot_to_apply), Toast.LENGTH_SHORT).show()
                                        } else {
                                            Toast.makeText(context, context.getString(R.string.couldn_t_remove_ad_block_needs_root_or_the_spiri), Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                }
                            }
                            "Perf" -> RootShell.execute(
                                if (isOn) "for p in /sys/devices/system/cpu/cpufreq/policy*; do echo performance > \$p/scaling_governor; done"
                                else "for p in /sys/devices/system/cpu/cpufreq/policy*; do echo sched_pixel > \$p/scaling_governor; done"
                            )
                            "Night" -> RootShell.execute(if (isOn) "settings put secure night_display_activated 1" else "settings put secure night_display_activated 0")
                            "Hide Root" -> RootShell.execute(
                                if (isOn) "magisk --denylist enable"
                                else "magisk --denylist disable"
                            )
                            "Freeze" -> {
                                val action = if (isOn) "disable" else "enable"
                                SAFE_BLOATWARE_LIST.forEach { pkg ->
                                    RootShell.execute("pm $action $pkg")
                                }
                            }
                            "Saver" -> RootShell.execute(if (isOn) "settings put global low_power 1" else "settings put global low_power 0")
                            "Cooling" -> RootShell.execute(
                                if (isOn) "am kill-all; for p in /sys/devices/system/cpu/cpufreq/policy*; do echo powersave > \$p/scaling_governor; done"
                                else "for p in /sys/devices/system/cpu/cpufreq/policy*; do echo sched_pixel > \$p/scaling_governor; done"
                            )
                            "DND" -> RootShell.execute(if (isOn) "settings put global zen_mode 2" else "settings put global zen_mode 0")
                            "Sync" -> RootShell.execute(if (isOn) "settings put global auto_sync 1" else "settings put global auto_sync 0")
                            "Location" -> RootShell.execute(if (isOn) "settings put secure location_mode 3" else "settings put secure location_mode 0")
                            "Spaces" -> {
                                if (!isOn) {
                                    val spaces = loadVirtualSpaces(context)
                                    val updated = spaces.map { it.copy(isActive = false) }
                                    saveVirtualSpaces(context, updated)
                                } else {
                                    Toast.makeText(context, context.getString(R.string.pick_a_space_in_the_modules_tab), Toast.LENGTH_SHORT).show()
                                }
                            }
                            "SELinux" -> RootShell.execute(if (isOn) "setenforce 1" else "setenforce 0")
                            "Charge" -> applyChargeLimitToggle(context, isOn)
                            "Data Saver" -> RootShell.execute(if (isOn) "cmd netpolicy set restrict-background true" else "cmd netpolicy set restrict-background false")
                            else -> { /* 5G visual-only */ }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Transparent)
            .padding(16.dp)
            .verticalScroll(rememberTabScroll("home_netrunner")),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            MascotEggs(rooted = rootGood, modifier = Modifier.size(44.dp).clip(CircleShape))
            Spacer(modifier = Modifier.width(10.dp))
            Column {
                M3Text(text = "SOVEREIGN", color = Color(0xFFD8E021), fontSize = 20.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                M3Text(text = "DAEMON // " + if (rootGood) tr(R.string.sv_active).uppercase() else tr(R.string.auto_standby).uppercase(), color = Color(0xFF00E5FF), fontSize = 10.sp, letterSpacing = 1.sp)
            }
            Spacer(modifier = Modifier.weight(1f))
            HomePowerButton(accentColor = Color(0xFFD8E021))
        }
        Spacer(modifier = Modifier.height(20.dp))

        // NETRUNNER OS panel - segmented battery bar + real status rows
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(CutCornerShape(12.dp))
                .background(Color(0xFF061014))
                .border(1.dp, Color(0xFF00E5FF).copy(alpha = 0.5f), CutCornerShape(12.dp))
                .padding(14.dp)
        ) {
            Column {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    M3Text(text = tr(R.string.sv_netrunner_os), color = Color(0xFFD8E021), fontSize = 14.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(if (rootGood) Color(0xFFD8E021) else Color(0xFF0B2A33))
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    ) {
                        M3Text(text = if (rootGood) tr(R.string.auto_nominal).uppercase() else tr(R.string.auto_check).uppercase(), color = if (rootGood) Color.Black else Color(0xFF5E8A99), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    }
                }
                Spacer(modifier = Modifier.height(14.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    M3Text(text = tr(R.string.sv_battery_status), color = Color(0xFFE8F6FF), fontSize = 13.sp)
                    M3Text(text = "$batteryLevel% // " + if (chargingState) tr(R.string.sv_charging) else tr(R.string.sv_on_battery), color = Color(0xFF5E8A99), fontSize = 12.sp)
                }
                Spacer(modifier = Modifier.height(8.dp))
                val filledSegs = (batteryLevel * 12 + 99) / 100
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    repeat(12) { i ->
                        Box(
                            modifier = Modifier.weight(1f).height(14.dp).background(
                                when {
                                    i < filledSegs - 1 -> Color(0xFFD8E021)
                                    i == filledSegs - 1 && filledSegs > 0 -> Color(0xFF00E5FF)
                                    else -> Color(0xFF0B2A33)
                                }
                            )
                        )
                    }
                }
                Spacer(modifier = Modifier.height(14.dp))
                Row(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    M3Text(text = tr(R.string.lbl_root_access), color = Color(0xFFE8F6FF), fontSize = 13.sp)
                    M3Text(text = locStatus(androidx.compose.ui.platform.LocalContext.current, displayStatus), color = if ((rootStatus.equals("SOVEREINED", ignoreCase = true) || foxlinkLane)) Color(0xFF4ADE80) else Color(0xFF00E5FF), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
                Row(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    M3Text(text = tr(R.string.lbl_daemon), color = Color(0xFFE8F6FF), fontSize = 13.sp)
                    M3Text(text = if (rootGood) tr(R.string.sv_active).uppercase() else tr(R.string.sov2_idle).uppercase(), color = Color(0xFF00E5FF), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
                Row(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    M3Text(text = tr(R.string.lbl_cpu_temp), color = Color(0xFFE8F6FF), fontSize = 13.sp)
                    M3Text(text = cpuTemp, color = Color(0xFF00E5FF), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        Spacer(modifier = Modifier.height(20.dp))

        // QUICK ACTION COMMAND DECK - six flavor tiles, real toggles underneath
        M3Text(text = tr(R.string.sv_quick_action_command_deck), color = Color(0xFFD8E021), fontSize = 13.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
        Spacer(modifier = Modifier.height(10.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            NetrunnerTile("🤖", "FORCE-IDLE", tr(R.string.sv_doze_sleep_state), Modifier.weight(1f)) { isOn -> onToggleAction("Doze", isOn) }
            NetrunnerTile("🚫", "AD-SHIELD", tr(R.string.sv_adblock_hosts), Modifier.weight(1f)) { isOn -> onToggleAction("AdBlock", isOn) }
        }
        Spacer(modifier = Modifier.height(10.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            NetrunnerTile("⚡", "PERF-BOOST", tr(R.string.sv_perf_overclock), Modifier.weight(1f)) { isOn -> onToggleAction("Perf", isOn) }
            NetrunnerTile("❄️", "ICE-FREEZE", tr(R.string.sv_freeze_bloat), Modifier.weight(1f)) { isOn -> onToggleAction("Freeze", isOn) }
        }
        Spacer(modifier = Modifier.height(10.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            NetrunnerTile("🔓", "SE-LINUX", tr(R.string.sv_selinux_enforcing), Modifier.weight(1f)) { isOn -> onToggleAction("SELinux", isOn) }
            NetrunnerTile("🔌", "V-SPACES", tr(R.string.sv_spaces_manage), Modifier.weight(1f)) { isOn -> onToggleAction("Spaces", isOn) }
        }
        Spacer(modifier = Modifier.height(20.dp))

// FULL DECK collapsible — the remaining twelve toggles
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { deckExpanded = !deckExpanded }
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            M3Text(text = tr(R.string.sv_more_actions), color = Color(0xFFD8E021), fontSize = 14.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
            Spacer(modifier = Modifier.weight(1f))
            M3Text(text = if (deckExpanded) "▾" else "▸", color = Color(0xFFD8E021), fontSize = 16.sp, fontWeight = FontWeight.Bold)
        }
        if (deckExpanded) {
            Spacer(modifier = Modifier.height(8.dp))
                        val restToggles = listOf(
                "🌙" to "Night", "👻" to "Hide Root", "🔋" to "Saver",
                "🌡️" to "Cooling", "🔕" to "DND", "🔄" to "Sync", "📍" to "Location",
                "🔌" to "Charge", "📡" to "Data Saver"
            )
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                restToggles.chunked(4).forEach { row ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        row.forEach { (icon, label) ->
                            NetrunnerQuickToggle(icon, label, Modifier.weight(1f)) { isOn -> onToggleAction(label, isOn) }
                        }
                        repeat(4 - row.size) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(24.dp))

// SECTION GRID
        val sections = listOf(
            Triple(1, "⚡" to tr(R.string.nav_boost), tr(R.string.sv_tune_your_phone_to_the_max)),
            Triple(2, "📦" to tr(R.string.lbl_modules), tr(R.string.sv_manage_system_modifications)),
            Triple(3, "👑" to tr(R.string.lbl_throne), tr(R.string.sv_root_access_controls)),
            Triple(4, "✨" to tr(R.string.lbl_spirit_link), tr(R.string.sv_advanced_app_integration)),
            Triple(5, "🔧" to tr(R.string.nav_tools), tr(R.string.sv_device_utilities)),
            Triple(6, "⚙️" to tr(R.string.settings), tr(R.string.sv_app_preferences))
        )

        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            sections.chunked(2).forEach { row ->
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    row.forEach { (tabIndex, pair, desc) ->
                        val (icon, title) = pair
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color(0xFF061014))
                                .border(1.dp, Color(0xFF5E8A99).copy(alpha = 0.55f), RoundedCornerShape(10.dp))
                                .clickable { onNavigateToTab(tabIndex) }
                                .padding(16.dp)
                        ) {
                            Column {
                                M3Text(text = icon, fontSize = 19.sp)
                                Spacer(modifier = Modifier.height(8.dp))
                                M3Text(text = title, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color(0xFFE8F6FF))
                                Spacer(modifier = Modifier.height(4.dp))
                                M3Text(text = desc, fontSize = 10.sp, color = Color(0xFF5E8A99), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                            }
                        }
                    }
                    if (row.size == 1) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(24.dp))
    }
}

@Composable
fun SunsetToggleRow(label: String, onToggle: (Boolean) -> Unit = {}) {
    var isOn by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable {
                isOn = !isOn
                onToggle(isOn)
            }
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        M3Text(text = toggleLabel(androidx.compose.ui.platform.LocalContext.current, label), color = Color(0xFFF5EEFF), fontSize = 13.sp)
        Box(
            modifier = Modifier
                .width(46.dp)
                .height(26.dp)
                .clip(RoundedCornerShape(13.dp))
                .background(Color(0xFF120B24))
                .border(1.dp, if (isOn) Color(0xFFFF7A59) else Color(0xFFB08FB8), RoundedCornerShape(13.dp))
                .padding(3.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(18.dp)
                    .align(if (isOn) Alignment.CenterEnd else Alignment.CenterStart)
                    .clip(CircleShape)
                    .background(if (isOn) Color(0xFFFF7A59) else Color(0xFFA855F7))
            )
        }
    }
}
@Composable
fun SunsetQuickToggle(icon: String, label: String, modifier: Modifier = Modifier, onToggle: (Boolean) -> Unit = {}) {
    var isOn by remember { mutableStateOf(false) }
    Column(
        modifier = modifier
            .height(72.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(Color(0xFF1B1430))
            .border(1.dp, if (isOn) Color(0xFFFF7A59) else Color(0xFFB08FB8).copy(alpha = 0.55f), RoundedCornerShape(8.dp))
            .clickable {
                isOn = !isOn
                onToggle(isOn)
            }
            .padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        M3Text(text = icon, fontSize = 20.sp)
        Spacer(modifier = Modifier.height(4.dp))
        FitText(text = toggleLabel(androidx.compose.ui.platform.LocalContext.current, label), color = if (isOn) Color(0xFFFF7A59) else Color(0xFFB08FB8), fontSize = 10.sp, maxLines = 1, softWrap = false)
    }
}
@Composable
fun SovereignSunsetHome(onNavigateToTab: (Int) -> Unit) {
    var rootStatus by remember { mutableStateOf(tr(R.string.checking)) }
    var rootDetail by remember { mutableStateOf("") }
    var rootGood by remember { mutableStateOf(false) }
    var batteryText by remember { mutableStateOf(tr(R.string.loading)) }
    var batteryLevel by remember { mutableStateOf(0) }
    var chargingState by remember { mutableStateOf(false) }
    var cpuTemp by remember { mutableStateOf("—") }
    var deckExpanded by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    val wirelessStatus by WirelessDebuggingManager.status.collectAsState()
    // Foxlink honesty (2026-11-25): no root + Foxlink lane verified = say so by name.
    val foxlinkLane = !rootGood && wirelessStatus == WirelessStatus.Connected
    val displayStatus = if (foxlinkLane) tr(R.string.sv_connected_by_foxlink) else rootStatus
    val displayDetail = if (foxlinkLane) tr(R.string.sv_not_rooted) else rootDetail
    LaunchedEffect(Unit) {
        val rooted = RootShell.isRooted()
        val detection = RootProviders.detect(context)
        rootStatus = detection.label
        rootDetail = detection.detail
        rootGood = rooted

        val level = getBatteryLevel(context)
        val charging = isCharging(context)
        chargingState = charging
        batteryLevel = level
        batteryText = "$level%" + if (charging) " charging" else ""

        if (rooted) {
            readCpuTempC()?.let { cpuTemp = "${it}°C" }
        }
    }

    val onToggleAction: (String, Boolean) -> Unit = { label, isOn ->
        coroutineScope.launch {
            when (label) {
                            "Doze" -> RootShell.execute(if (isOn) "dumpsys deviceidle force-idle" else "dumpsys deviceidle unforce")
                            "AdBlock" -> {
                                val moduleExists = withContext(Dispatchers.IO) {
                                    adBlockModuleExists()
                                }
                                if (!moduleExists) {
                                    Toast.makeText(context, context.getString(R.string.systemless_hosts_module_not_enabled), Toast.LENGTH_SHORT).show()
                                } else {
                                    if (isOn) {
                                        val success = withContext(Dispatchers.IO) {
                                            installAdBlockHosts()
                                        }
                                        if (success) {
                                            Toast.makeText(context, context.getString(R.string.ad_block_applied_reboot_to_activate), Toast.LENGTH_SHORT).show()
                                        } else {
                                            Toast.makeText(context, context.getString(R.string.couldn_t_apply_ad_block_needs_root_or_the_spirit), Toast.LENGTH_SHORT).show()
                                        }
                                    } else {
                                        val adBlockRemoved = withContext(Dispatchers.IO) {
                                            clearAdBlockHosts()
                                        }
                                        if (adBlockRemoved) {
                                            Toast.makeText(context, context.getString(R.string.ad_block_removed_reboot_to_apply), Toast.LENGTH_SHORT).show()
                                        } else {
                                            Toast.makeText(context, context.getString(R.string.couldn_t_remove_ad_block_needs_root_or_the_spiri), Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                }
                            }
                            "Perf" -> RootShell.execute(
                                if (isOn) "for p in /sys/devices/system/cpu/cpufreq/policy*; do echo performance > \$p/scaling_governor; done"
                                else "for p in /sys/devices/system/cpu/cpufreq/policy*; do echo sched_pixel > \$p/scaling_governor; done"
                            )
                            "Night" -> RootShell.execute(if (isOn) "settings put secure night_display_activated 1" else "settings put secure night_display_activated 0")
                            "Hide Root" -> RootShell.execute(
                                if (isOn) "magisk --denylist enable"
                                else "magisk --denylist disable"
                            )
                            "Freeze" -> {
                                val action = if (isOn) "disable" else "enable"
                                SAFE_BLOATWARE_LIST.forEach { pkg ->
                                    RootShell.execute("pm $action $pkg")
                                }
                            }
                            "Saver" -> RootShell.execute(if (isOn) "settings put global low_power 1" else "settings put global low_power 0")
                            "Cooling" -> RootShell.execute(
                                if (isOn) "am kill-all; for p in /sys/devices/system/cpu/cpufreq/policy*; do echo powersave > \$p/scaling_governor; done"
                                else "for p in /sys/devices/system/cpu/cpufreq/policy*; do echo sched_pixel > \$p/scaling_governor; done"
                            )
                            "DND" -> RootShell.execute(if (isOn) "settings put global zen_mode 2" else "settings put global zen_mode 0")
                            "Sync" -> RootShell.execute(if (isOn) "settings put global auto_sync 1" else "settings put global auto_sync 0")
                            "Location" -> RootShell.execute(if (isOn) "settings put secure location_mode 3" else "settings put secure location_mode 0")
                            "Spaces" -> {
                                if (!isOn) {
                                    val spaces = loadVirtualSpaces(context)
                                    val updated = spaces.map { it.copy(isActive = false) }
                                    saveVirtualSpaces(context, updated)
                                } else {
                                    Toast.makeText(context, context.getString(R.string.pick_a_space_in_the_modules_tab), Toast.LENGTH_SHORT).show()
                                }
                            }
                            "SELinux" -> RootShell.execute(if (isOn) "setenforce 1" else "setenforce 0")
                            "Charge" -> applyChargeLimitToggle(context, isOn)
                            "Data Saver" -> RootShell.execute(if (isOn) "cmd netpolicy set restrict-background true" else "cmd netpolicy set restrict-background false")
                            else -> { /* 5G visual-only */ }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Transparent)
            .padding(16.dp)
            .verticalScroll(rememberTabScroll("home_sunset")),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            MascotEggs(rooted = rootGood, modifier = Modifier.size(44.dp).clip(CircleShape))
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                M3Text(text = tr(R.string.sv_sovereign_sunset), color = Color(0xFFFF7A59), fontSize = 10.sp, letterSpacing = 1.sp, fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.height(4.dp))
                M3Text(text = tr(R.string.sv_sunset_deck), color = Color(0xFFF5EEFF), fontSize = 21.sp, fontWeight = FontWeight.Bold)
            }
            HomePowerButton(accentColor = Color(0xFFFF7A59))
        }
        Spacer(modifier = Modifier.height(20.dp))

        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            M3Text(text = "SOVEREIGN", color = Color(0xFFFF8A5C), fontSize = 25.sp, fontWeight = FontWeight.Bold, letterSpacing = 3.sp)
            Spacer(modifier = Modifier.height(4.dp))
            M3Text(text = (tr(R.string.auto_core_system_monitor) + " ") + if (rootGood) tr(R.string.auto_online) else if (foxlinkLane) "FOXLINK" else tr(R.string.auto_offline), color = Color(0xFFB08FB8), fontSize = 10.sp, letterSpacing = 2.sp)
            Spacer(modifier = Modifier.height(6.dp))
            FlowRow(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
                M3Text(text = locStatus(androidx.compose.ui.platform.LocalContext.current, displayStatus), color = if ((rootStatus.equals("SOVEREINED", ignoreCase = true) || foxlinkLane)) Color(0xFF4ADE80) else Color(0xFFFF7A59), fontSize = 13.sp, letterSpacing = 2.sp, fontWeight = FontWeight.Medium)
                if (displayDetail.isNotEmpty()) {
                    M3Text(text = displayDetail, color = Color(0xFFB08FB8), fontSize = 11.sp, modifier = Modifier.align(Alignment.CenterVertically))
                }
            }
        }
        Spacer(modifier = Modifier.height(20.dp))

        // Gradient battery ring
        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Box(modifier = Modifier.size(168.dp), contentAlignment = Alignment.Center) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val stroke = 10.dp.toPx()
                    val inset = stroke / 2f + 2.dp.toPx()
                    val arcSize = androidx.compose.ui.geometry.Size(size.width - inset * 2, size.height - inset * 2)
                    val arcTopLeft = androidx.compose.ui.geometry.Offset(inset, inset)
                    drawArc(color = Color(0xFF2A1B3D), startAngle = -90f, sweepAngle = 360f, useCenter = false, topLeft = arcTopLeft, size = arcSize, style = Stroke(width = stroke))
                    drawArc(brush = Brush.sweepGradient(listOf(Color(0xFFFF7A59), Color(0xFFF472B6), Color(0xFFA855F7), Color(0xFFFF7A59))), startAngle = -90f, sweepAngle = 360f * (batteryLevel / 100f), useCenter = false, topLeft = arcTopLeft, size = arcSize, style = Stroke(width = stroke, cap = androidx.compose.ui.graphics.StrokeCap.Round))
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    M3Text(text = tr(R.string.battery).uppercase(), color = Color(0xFFFFC4A8), fontSize = 10.sp, letterSpacing = 2.sp, fontWeight = FontWeight.Bold)
                    M3Text(text = "$batteryLevel%", color = Color(0xFFF5EEFF), fontSize = 40.sp, fontWeight = FontWeight.Bold)
                    if (chargingState) {
                        M3Text(text = ("⚡ " + tr(R.string.sai2_charging).uppercase()), color = Color(0xFFFF7A59), fontSize = 10.sp, letterSpacing = 1.sp)
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(20.dp))

        // DEVICE + THERMAL panels
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(
                modifier = Modifier.weight(1f).clip(RoundedCornerShape(18.dp)).background(Color(0xFF1B1430)).border(1.dp, Color(0xFFFF8A5C).copy(alpha = 0.35f), RoundedCornerShape(18.dp)).padding(14.dp)
            ) {
                M3Text(text = tr(R.string.lbl_device).uppercase(), color = Color(0xFFFFC4A8), fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                Spacer(modifier = Modifier.height(10.dp))
                Row(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    M3Text(text = tr(R.string.lbl_root_access).uppercase(), color = Color(0xFFB08FB8), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    M3Text(text = if (rootGood) tr(R.string.auto_online) else if (foxlinkLane) "FOXLINK" else tr(R.string.auto_offline), color = Color(0xFFFF7A59), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
                Row(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    M3Text(text = tr(R.string.lbl_daemon).uppercase(), color = Color(0xFFB08FB8), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    M3Text(text = if (rootGood) tr(R.string.sv_active).uppercase() else tr(R.string.sov2_idle).uppercase(), color = Color(0xFFFF7A59), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
                Row(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    M3Text(text = tr(R.string.battery).uppercase(), color = Color(0xFFB08FB8), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    M3Text(text = locStatus(androidx.compose.ui.platform.LocalContext.current, batteryText).uppercase(), color = Color(0xFFFF7A59), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
            Column(
                modifier = Modifier.weight(1f).clip(RoundedCornerShape(18.dp)).background(Color(0xFF1B1430)).border(1.dp, Color(0xFFA855F7).copy(alpha = 0.35f), RoundedCornerShape(18.dp)).padding(14.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                M3Text(text = tr(R.string.sv_cpu_temp), color = Color(0xFFB08FB8), fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                Spacer(modifier = Modifier.height(8.dp))
                M3Text(text = cpuTemp, color = Color(0xFFF5EEFF), fontSize = 30.sp, fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.height(4.dp))
                M3Text(text = tr(R.string.sv_thermal_hal), color = Color(0xFFB08FB8), fontSize = 9.sp, letterSpacing = 1.sp)
                Spacer(modifier = Modifier.height(6.dp))
                M3Text(text = if (chargingState) ("⚡ " + tr(R.string.sai2_charging).uppercase()) else tr(R.string.sv_on_battery), color = Color(0xFFA855F7), fontSize = 10.sp, fontWeight = FontWeight.Bold)
            }
        }
        Spacer(modifier = Modifier.height(16.dp))

        // SYSTEM MODULES - first four toggles
        Column(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Color(0xFF1B1430)).border(1.dp, Color(0xFFFF8A5C).copy(alpha = 0.35f), RoundedCornerShape(18.dp)).padding(14.dp)
        ) {
            M3Text(text = tr(R.string.sv_system_modules), color = Color(0xFFFFC4A8), fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
            Spacer(modifier = Modifier.height(6.dp))
            listOf("Doze", "AdBlock", "Perf", "Spaces").forEach { label ->
                SunsetToggleRow(label) { isOn -> onToggleAction(label, isOn) }
            }
        }
        Spacer(modifier = Modifier.height(20.dp))

// FULL DECK collapsible — the remaining twelve toggles
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { deckExpanded = !deckExpanded }
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            M3Text(text = tr(R.string.sv_full_deck), color = Color(0xFFFFC4A8), fontSize = 14.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
            Spacer(modifier = Modifier.weight(1f))
            M3Text(text = if (deckExpanded) "▾" else "▸", color = Color(0xFFFF7A59), fontSize = 16.sp, fontWeight = FontWeight.Bold)
        }
        if (deckExpanded) {
            Spacer(modifier = Modifier.height(8.dp))
            val restToggles = listOf(
                "🌙" to "Night", "👻" to "Hide Root", "❄️" to "Freeze",
                "🔋" to "Saver", "🌡️" to "Cooling", "🔕" to "DND", "🔄" to "Sync",
                "📍" to "Location", "🔓" to "SELinux", "🔌" to "Charge", "📡" to "Data Saver"
            )
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                restToggles.chunked(4).forEach { row ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        row.forEach { (icon, label) ->
                            SunsetQuickToggle(icon, label, Modifier.weight(1f)) { isOn -> onToggleAction(label, isOn) }
                        }
                        repeat(4 - row.size) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(24.dp))

// SECTION GRID
        val sections = listOf(
            Triple(1, "⚡" to tr(R.string.nav_boost), tr(R.string.sv_tune_your_phone_to_the_max)),
            Triple(2, "📦" to tr(R.string.lbl_modules), tr(R.string.sv_manage_system_modifications)),
            Triple(3, "👑" to tr(R.string.lbl_throne), tr(R.string.sv_root_access_controls)),
            Triple(4, "✨" to tr(R.string.lbl_spirit_link), tr(R.string.sv_advanced_app_integration)),
            Triple(5, "🔧" to tr(R.string.nav_tools), tr(R.string.sv_device_utilities)),
            Triple(6, "⚙️" to tr(R.string.settings), tr(R.string.sv_app_preferences))
        )

        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            sections.chunked(2).forEach { row ->
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    row.forEach { (tabIndex, pair, desc) ->
                        val (icon, title) = pair
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color(0xFF1B1430))
                                .border(1.dp, Color(0xFFB08FB8).copy(alpha = 0.55f), RoundedCornerShape(10.dp))
                                .clickable { onNavigateToTab(tabIndex) }
                                .padding(16.dp)
                        ) {
                            Column {
                                M3Text(text = icon, fontSize = 19.sp)
                                Spacer(modifier = Modifier.height(8.dp))
                                M3Text(text = title, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color(0xFFF5EEFF))
                                Spacer(modifier = Modifier.height(4.dp))
                                M3Text(text = desc, fontSize = 10.sp, color = Color(0xFFB08FB8), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                            }
                        }
                    }
                    if (row.size == 1) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(24.dp))
    }
}


@Composable
fun PrismRing(frac: Float, colors: List<Color>, label: String, value: String, sub: String) {
    Box(modifier = Modifier.size(132.dp), contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val stroke = 8.dp.toPx()
            val inset = stroke / 2f + 2.dp.toPx()
            val arcSize = androidx.compose.ui.geometry.Size(size.width - inset * 2, size.height - inset * 2)
            val arcTopLeft = androidx.compose.ui.geometry.Offset(inset, inset)
            drawArc(color = Color(0xFF1B1B33), startAngle = -90f, sweepAngle = 360f, useCenter = false, topLeft = arcTopLeft, size = arcSize, style = Stroke(width = stroke))
            drawArc(brush = Brush.sweepGradient(colors), startAngle = -90f, sweepAngle = 360f * frac.coerceIn(0f, 1f), useCenter = false, topLeft = arcTopLeft, size = arcSize, style = Stroke(width = stroke, cap = androidx.compose.ui.graphics.StrokeCap.Round))
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            M3Text(text = label, color = Color(0xFF7D8DB0), fontSize = 9.sp, letterSpacing = 2.sp, fontWeight = FontWeight.Bold)
            M3Text(text = value, color = Color(0xFFE0F2FE), fontSize = 25.sp, fontWeight = FontWeight.Bold)
            if (sub.isNotEmpty()) {
                M3Text(text = sub, color = Color(0xFF22D3EE), fontSize = 9.sp, letterSpacing = 1.sp)
            }
        }
    }
}

@Composable
fun PrismToggleRow(label: String, onToggle: (Boolean) -> Unit = {}) {
    var isOn by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable {
                isOn = !isOn
                onToggle(isOn)
            }
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        M3Text(text = toggleLabel(androidx.compose.ui.platform.LocalContext.current, label), color = Color(0xFFE0F2FE), fontSize = 13.sp)
        Box(
            modifier = Modifier
                .width(46.dp)
                .height(26.dp)
                .clip(RoundedCornerShape(13.dp))
                .background(Color(0xFF05050F))
                .border(1.dp, if (isOn) Color(0xFF22D3EE) else Color(0xFF7D8DB0), RoundedCornerShape(13.dp))
                .padding(3.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(18.dp)
                    .align(if (isOn) Alignment.CenterEnd else Alignment.CenterStart)
                    .clip(CircleShape)
                    .background(if (isOn) Color(0xFF22D3EE) else Color(0xFFA855F7))
            )
        }
    }
}
@Composable
fun PrismQuickToggle(icon: String, label: String, modifier: Modifier = Modifier, onToggle: (Boolean) -> Unit = {}) {
    var isOn by remember { mutableStateOf(false) }
    Column(
        modifier = modifier
            .height(72.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(Color(0xFF0A0A1A))
            .border(1.dp, if (isOn) Color(0xFF22D3EE) else Color(0xFF7D8DB0).copy(alpha = 0.55f), RoundedCornerShape(8.dp))
            .clickable {
                isOn = !isOn
                onToggle(isOn)
            }
            .padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        M3Text(text = icon, fontSize = 20.sp)
        Spacer(modifier = Modifier.height(4.dp))
        FitText(text = toggleLabel(androidx.compose.ui.platform.LocalContext.current, label), color = if (isOn) Color(0xFF22D3EE) else Color(0xFF7D8DB0), fontSize = 10.sp, maxLines = 1, softWrap = false)
    }
}
@Composable
fun SovereignPrismHome(onNavigateToTab: (Int) -> Unit) {
    var rootStatus by remember { mutableStateOf(tr(R.string.checking)) }
    var rootDetail by remember { mutableStateOf("") }
    var rootGood by remember { mutableStateOf(false) }
    var batteryText by remember { mutableStateOf(tr(R.string.loading)) }
    var batteryLevel by remember { mutableStateOf(0) }
    var chargingState by remember { mutableStateOf(false) }
    var cpuTemp by remember { mutableStateOf("—") }
    var deckExpanded by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    val wirelessStatus by WirelessDebuggingManager.status.collectAsState()
    // Foxlink honesty (2026-11-25): no root + Foxlink lane verified = say so by name.
    val foxlinkLane = !rootGood && wirelessStatus == WirelessStatus.Connected
    val displayStatus = if (foxlinkLane) tr(R.string.sv_connected_by_foxlink) else rootStatus
    val displayDetail = if (foxlinkLane) tr(R.string.sv_not_rooted) else rootDetail
    LaunchedEffect(Unit) {
        val rooted = RootShell.isRooted()
        val detection = RootProviders.detect(context)
        rootStatus = detection.label
        rootDetail = detection.detail
        rootGood = rooted

        val level = getBatteryLevel(context)
        val charging = isCharging(context)
        chargingState = charging
        batteryLevel = level
        batteryText = "$level%" + if (charging) " charging" else ""

        if (rooted) {
            readCpuTempC()?.let { cpuTemp = "${it}°C" }
        }
    }

    val onToggleAction: (String, Boolean) -> Unit = { label, isOn ->
        coroutineScope.launch {
            when (label) {
                            "Doze" -> RootShell.execute(if (isOn) "dumpsys deviceidle force-idle" else "dumpsys deviceidle unforce")
                            "AdBlock" -> {
                                val moduleExists = withContext(Dispatchers.IO) {
                                    adBlockModuleExists()
                                }
                                if (!moduleExists) {
                                    Toast.makeText(context, context.getString(R.string.systemless_hosts_module_not_enabled), Toast.LENGTH_SHORT).show()
                                } else {
                                    if (isOn) {
                                        val success = withContext(Dispatchers.IO) {
                                            installAdBlockHosts()
                                        }
                                        if (success) {
                                            Toast.makeText(context, context.getString(R.string.ad_block_applied_reboot_to_activate), Toast.LENGTH_SHORT).show()
                                        } else {
                                            Toast.makeText(context, context.getString(R.string.couldn_t_apply_ad_block_needs_root_or_the_spirit), Toast.LENGTH_SHORT).show()
                                        }
                                    } else {
                                        val adBlockRemoved = withContext(Dispatchers.IO) {
                                            clearAdBlockHosts()
                                        }
                                        if (adBlockRemoved) {
                                            Toast.makeText(context, context.getString(R.string.ad_block_removed_reboot_to_apply), Toast.LENGTH_SHORT).show()
                                        } else {
                                            Toast.makeText(context, context.getString(R.string.couldn_t_remove_ad_block_needs_root_or_the_spiri), Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                }
                            }
                            "Perf" -> RootShell.execute(
                                if (isOn) "for p in /sys/devices/system/cpu/cpufreq/policy*; do echo performance > \$p/scaling_governor; done"
                                else "for p in /sys/devices/system/cpu/cpufreq/policy*; do echo sched_pixel > \$p/scaling_governor; done"
                            )
                            "Night" -> RootShell.execute(if (isOn) "settings put secure night_display_activated 1" else "settings put secure night_display_activated 0")
                            "Hide Root" -> RootShell.execute(
                                if (isOn) "magisk --denylist enable"
                                else "magisk --denylist disable"
                            )
                            "Freeze" -> {
                                val action = if (isOn) "disable" else "enable"
                                SAFE_BLOATWARE_LIST.forEach { pkg ->
                                    RootShell.execute("pm $action $pkg")
                                }
                            }
                            "Saver" -> RootShell.execute(if (isOn) "settings put global low_power 1" else "settings put global low_power 0")
                            "Cooling" -> RootShell.execute(
                                if (isOn) "am kill-all; for p in /sys/devices/system/cpu/cpufreq/policy*; do echo powersave > \$p/scaling_governor; done"
                                else "for p in /sys/devices/system/cpu/cpufreq/policy*; do echo sched_pixel > \$p/scaling_governor; done"
                            )
                            "DND" -> RootShell.execute(if (isOn) "settings put global zen_mode 2" else "settings put global zen_mode 0")
                            "Sync" -> RootShell.execute(if (isOn) "settings put global auto_sync 1" else "settings put global auto_sync 0")
                            "Location" -> RootShell.execute(if (isOn) "settings put secure location_mode 3" else "settings put secure location_mode 0")
                            "Spaces" -> {
                                if (!isOn) {
                                    val spaces = loadVirtualSpaces(context)
                                    val updated = spaces.map { it.copy(isActive = false) }
                                    saveVirtualSpaces(context, updated)
                                } else {
                                    Toast.makeText(context, context.getString(R.string.pick_a_space_in_the_modules_tab), Toast.LENGTH_SHORT).show()
                                }
                            }
                            "SELinux" -> RootShell.execute(if (isOn) "setenforce 1" else "setenforce 0")
                            "Charge" -> applyChargeLimitToggle(context, isOn)
                            "Data Saver" -> RootShell.execute(if (isOn) "cmd netpolicy set restrict-background true" else "cmd netpolicy set restrict-background false")
                            else -> { /* 5G visual-only */ }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Transparent)
            .padding(16.dp)
            .verticalScroll(rememberTabScroll("home_prism")),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            MascotEggs(rooted = rootGood, modifier = Modifier.size(44.dp).clip(CircleShape))
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                M3Text(text = tr(R.string.sv_sovereign_prism), color = Color(0xFFA855F7), fontSize = 10.sp, letterSpacing = 1.sp, fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.height(4.dp))
                M3Text(text = tr(R.string.sv_prism_deck), color = Color(0xFFE0F2FE), fontSize = 21.sp, fontWeight = FontWeight.Bold)
            }
            HomePowerButton(accentColor = Color(0xFF22D3EE))
        }
        Spacer(modifier = Modifier.height(20.dp))

        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            M3Text(text = "SOVEREIGN", color = Color(0xFFCFFAFE), fontSize = 24.sp, fontWeight = FontWeight.Bold, letterSpacing = 4.sp)
            Spacer(modifier = Modifier.height(6.dp))
            FlowRow(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
                M3Text(text = locStatus(androidx.compose.ui.platform.LocalContext.current, displayStatus), color = if ((rootStatus.equals("SOVEREINED", ignoreCase = true) || foxlinkLane)) Color(0xFF4ADE80) else Color(0xFF22D3EE), fontSize = 13.sp, letterSpacing = 2.sp, fontWeight = FontWeight.Medium)
                if (displayDetail.isNotEmpty()) {
                    M3Text(text = displayDetail, color = Color(0xFF7D8DB0), fontSize = 11.sp, modifier = Modifier.align(Alignment.CenterVertically))
                }
            }
        }
        Spacer(modifier = Modifier.height(20.dp))

        // Dual glass gauges - battery + real CPU temp
        val tempFrac = (cpuTemp.removeSuffix("°C").toIntOrNull() ?: 0) / 100f
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            PrismRing(batteryLevel / 100f, listOf(Color(0xFFA855F7), Color(0xFF22D3EE), Color(0xFFA855F7)), tr(R.string.battery).uppercase(), "$batteryLevel%", if (chargingState) ("⚡ " + tr(R.string.sai2_charging).uppercase()) else "")
            PrismRing(tempFrac, listOf(Color(0xFF22D3EE), Color(0xFFA855F7), Color(0xFF22D3EE)), tr(R.string.sv_cpu_temp), cpuTemp, tr(R.string.sv_thermal_hal))
        }
        Spacer(modifier = Modifier.height(20.dp))

        // STATUS glass panel
        Column(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color.White.copy(alpha = 0.05f)).border(1.dp, Color(0xFF22D3EE).copy(alpha = 0.35f), RoundedCornerShape(16.dp)).padding(14.dp)
        ) {
            M3Text(text = tr(R.string.lbl_status).uppercase(), color = Color(0xFFCFFAFE), fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
            Spacer(modifier = Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                M3Text(text = tr(R.string.lbl_root_access).uppercase(), color = Color(0xFF7D8DB0), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                M3Text(text = if (rootGood) tr(R.string.auto_online) else if (foxlinkLane) "FOXLINK" else tr(R.string.auto_offline), color = Color(0xFF22D3EE), fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
            Row(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                M3Text(text = tr(R.string.lbl_daemon).uppercase(), color = Color(0xFF7D8DB0), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                M3Text(text = if (rootGood) tr(R.string.sv_active).uppercase() else tr(R.string.sov2_idle).uppercase(), color = Color(0xFF22D3EE), fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
            Row(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                M3Text(text = tr(R.string.battery).uppercase(), color = Color(0xFF7D8DB0), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                M3Text(text = locStatus(androidx.compose.ui.platform.LocalContext.current, batteryText).uppercase(), color = Color(0xFF22D3EE), fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
        }
        Spacer(modifier = Modifier.height(16.dp))

        // GLASS DECK - first four toggles
        Column(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color.White.copy(alpha = 0.05f)).border(1.dp, Color(0xFFA855F7).copy(alpha = 0.35f), RoundedCornerShape(16.dp)).padding(14.dp)
        ) {
            M3Text(text = tr(R.string.sv_glass_deck), color = Color(0xFFCFFAFE), fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
            Spacer(modifier = Modifier.height(6.dp))
            listOf("Doze", "AdBlock", "Perf", "Spaces").forEach { label ->
                PrismToggleRow(label) { isOn -> onToggleAction(label, isOn) }
            }
        }
        Spacer(modifier = Modifier.height(20.dp))

// FULL DECK collapsible — the remaining twelve toggles
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { deckExpanded = !deckExpanded }
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            M3Text(text = tr(R.string.sv_full_deck), color = Color(0xFFCFFAFE), fontSize = 14.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
            Spacer(modifier = Modifier.weight(1f))
            M3Text(text = if (deckExpanded) "▾" else "▸", color = Color(0xFF22D3EE), fontSize = 16.sp, fontWeight = FontWeight.Bold)
        }
        if (deckExpanded) {
            Spacer(modifier = Modifier.height(8.dp))
            val restToggles = listOf(
                "🌙" to "Night", "👻" to "Hide Root", "❄️" to "Freeze",
                "🔋" to "Saver", "🌡️" to "Cooling", "🔕" to "DND", "🔄" to "Sync",
                "📍" to "Location", "🔓" to "SELinux", "🔌" to "Charge", "📡" to "Data Saver"
            )
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                restToggles.chunked(4).forEach { row ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        row.forEach { (icon, label) ->
                            PrismQuickToggle(icon, label, Modifier.weight(1f)) { isOn -> onToggleAction(label, isOn) }
                        }
                        repeat(4 - row.size) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(24.dp))

// SECTION GRID
        val sections = listOf(
            Triple(1, "⚡" to tr(R.string.nav_boost), tr(R.string.sv_tune_your_phone_to_the_max)),
            Triple(2, "📦" to tr(R.string.lbl_modules), tr(R.string.sv_manage_system_modifications)),
            Triple(3, "👑" to tr(R.string.lbl_throne), tr(R.string.sv_root_access_controls)),
            Triple(4, "✨" to tr(R.string.lbl_spirit_link), tr(R.string.sv_advanced_app_integration)),
            Triple(5, "🔧" to tr(R.string.nav_tools), tr(R.string.sv_device_utilities)),
            Triple(6, "⚙️" to tr(R.string.settings), tr(R.string.sv_app_preferences))
        )

        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            sections.chunked(2).forEach { row ->
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    row.forEach { (tabIndex, pair, desc) ->
                        val (icon, title) = pair
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color(0xFF0A0A1A))
                                .border(1.dp, Color(0xFF7D8DB0).copy(alpha = 0.55f), RoundedCornerShape(10.dp))
                                .clickable { onNavigateToTab(tabIndex) }
                                .padding(16.dp)
                        ) {
                            Column {
                                M3Text(text = icon, fontSize = 19.sp)
                                Spacer(modifier = Modifier.height(8.dp))
                                M3Text(text = title, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color(0xFFE0F2FE))
                                Spacer(modifier = Modifier.height(4.dp))
                                M3Text(text = desc, fontSize = 10.sp, color = Color(0xFF7D8DB0), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                            }
                        }
                    }
                    if (row.size == 1) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(24.dp))
    }
}

@Composable
fun SovereignCitadelHome(onNavigateToTab: (Int) -> Unit) {
    var rootStatus by remember { mutableStateOf(tr(R.string.checking)) }
    var rootDetail by remember { mutableStateOf("") }
    var rootGood by remember { mutableStateOf(false) }
    var batteryText by remember { mutableStateOf(tr(R.string.loading)) }
    var chargingState by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    val wirelessStatus by WirelessDebuggingManager.status.collectAsState()
    // Foxlink honesty (2026-11-25): no root + Foxlink lane verified = say so by name.
    val foxlinkLane = !rootGood && wirelessStatus == WirelessStatus.Connected
    val displayStatus = if (foxlinkLane) tr(R.string.sv_connected_by_foxlink) else rootStatus
    val displayDetail = if (foxlinkLane) tr(R.string.sv_not_rooted) else rootDetail
    LaunchedEffect(Unit) {
        val rooted = RootShell.isRooted()
        val detection = RootProviders.detect(context)
        rootStatus = detection.label
        rootDetail = detection.detail
        rootGood = rooted

        val level = getBatteryLevel(context)
        val charging = isCharging(context)
        chargingState = charging
        batteryText = "$level%" + if (charging) " charging" else ""
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Transparent)
            .padding(16.dp)
            .verticalScroll(rememberTabScroll("home_citadel")),
    ) {
        // Kicker line
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top
        ) {
            Column {
                M3Text(
                    text = tr(R.string.sv_sovereign_command),
                    color = Color(0xFFC9A227),
                    fontSize = 10.sp,
                    letterSpacing = 1.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(4.dp))
                M3Text(
                    text = tr(R.string.sv_command_deck),
                    color = Color(0xFFF5EDD8),
                    fontSize = 21.sp,
                    fontFamily = androidx.compose.ui.text.font.FontFamily.Serif
                )
            }
            HomePowerButton(accentColor = Color(0xFFC9A227))
        }
        Spacer(modifier = Modifier.height(24.dp))

        // VERDICT HERO card
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .border(1.dp, Color(0xFF3A3220), RoundedCornerShape(10.dp))
                .background(Brush.verticalGradient(listOf(Color(0xFF171410), Color(0xFF100E0A))))
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    modifier = Modifier
                        .size(86.dp)
                        .border(3.dp, Color(0xFF8A7A52), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    MascotEggs(rooted = rootGood, modifier = Modifier.size(76.dp).clip(CircleShape))
                }
                Spacer(modifier = Modifier.height(16.dp))
                FlowRow(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
                    M3Text(
                        text = locStatus(androidx.compose.ui.platform.LocalContext.current, displayStatus),
                        color = if ((rootStatus.equals("SOVEREINED", ignoreCase = true) || foxlinkLane)) Color(0xFF4ADE80) else Color(0xFFE9CF87),
                        fontSize = 17.sp,
                        fontFamily = androidx.compose.ui.text.font.FontFamily.Serif,
                        letterSpacing = 2.sp,
                        fontWeight = FontWeight.Medium
                    )
                    if (displayDetail.isNotEmpty()) {
                        M3Text(
                            text = displayDetail,
                            color = Color(0xFFA5936A),
                            fontSize = 12.sp,
                            modifier = Modifier.align(Alignment.CenterVertically)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                val rootText = if (rootGood) tr(R.string.st_granted) else tr(R.string.st_denied)
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Column(horizontalAlignment = Alignment.Start) {
                        M3Text(text = tr(R.string.sv_battery, locStatus(androidx.compose.ui.platform.LocalContext.current, batteryText).uppercase()), fontSize = 10.sp, color = if (chargingState) Color(0xFF4ADE80) else Color(0xFFA5936A))
                        Spacer(modifier = Modifier.height(2.dp))
                        M3Text(text = tr(R.string.sv_root, rootText.uppercase()), fontSize = 10.sp, color = if (rootGood) Color(0xFF4ADE80) else Color(0xFFA5936A))
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(24.dp))

        // QUICK STRIP
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val toggles = listOf(
                "💤" to "Doze", "🚫" to "AdBlock", "⚡" to "Perf", "🌙" to "Night",
                "👻" to "Hide Root", "❄️" to "Freeze", "🔋" to "Saver",
                "🌡️" to "Cooling", "🔕" to "DND", "🔄" to "Sync", "📍" to "Location",
                "📦" to "Spaces", "🔓" to "SELinux", "🔌" to "Charge", "📡" to "Data Saver"
            )
            toggles.forEach { (icon, label) ->
                CitadelQuickToggle(icon, label) { isOn ->
                    coroutineScope.launch {
                        when (label) {
                            "Doze" -> RootShell.execute(if (isOn) "dumpsys deviceidle force-idle" else "dumpsys deviceidle unforce")
                            "AdBlock" -> {
                                val moduleExists = withContext(Dispatchers.IO) {
                                    adBlockModuleExists()
                                }
                                if (!moduleExists) {
                                    Toast.makeText(context, context.getString(R.string.systemless_hosts_module_not_enabled), Toast.LENGTH_SHORT).show()
                                } else {
                                    if (isOn) {
                                        val success = withContext(Dispatchers.IO) {
                                            installAdBlockHosts()
                                        }
                                        if (success) {
                                            Toast.makeText(context, context.getString(R.string.ad_block_applied_reboot_to_activate), Toast.LENGTH_SHORT).show()
                                        } else {
                                            Toast.makeText(context, context.getString(R.string.couldn_t_apply_ad_block_needs_root_or_the_spirit), Toast.LENGTH_SHORT).show()
                                        }
                                    } else {
                                        val adBlockRemoved = withContext(Dispatchers.IO) {
                                            clearAdBlockHosts()
                                        }
                                        if (adBlockRemoved) {
                                            Toast.makeText(context, context.getString(R.string.ad_block_removed_reboot_to_apply), Toast.LENGTH_SHORT).show()
                                        } else {
                                            Toast.makeText(context, context.getString(R.string.couldn_t_remove_ad_block_needs_root_or_the_spiri), Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                }
                            }
                            "Perf" -> RootShell.execute(
                                if (isOn) "for p in /sys/devices/system/cpu/cpufreq/policy*; do echo performance > \$p/scaling_governor; done"
                                else "for p in /sys/devices/system/cpu/cpufreq/policy*; do echo sched_pixel > \$p/scaling_governor; done"
                            )
                            "Night" -> RootShell.execute(if (isOn) "settings put secure night_display_activated 1" else "settings put secure night_display_activated 0")
                            "Hide Root" -> RootShell.execute(
                                if (isOn) "magisk --denylist enable"
                                else "magisk --denylist disable"
                            )
                            "Freeze" -> {
                                val action = if (isOn) "disable" else "enable"
                                SAFE_BLOATWARE_LIST.forEach { pkg ->
                                    RootShell.execute("pm $action $pkg")
                                }
                            }
                            "Saver" -> RootShell.execute(if (isOn) "settings put global low_power 1" else "settings put global low_power 0")
                            "Cooling" -> RootShell.execute(
                                if (isOn) "am kill-all; for p in /sys/devices/system/cpu/cpufreq/policy*; do echo powersave > \$p/scaling_governor; done"
                                else "for p in /sys/devices/system/cpu/cpufreq/policy*; do echo sched_pixel > \$p/scaling_governor; done"
                            )
                            "DND" -> RootShell.execute(if (isOn) "settings put global zen_mode 2" else "settings put global zen_mode 0")
                            "Sync" -> RootShell.execute(if (isOn) "settings put global auto_sync 1" else "settings put global auto_sync 0")
                            "Location" -> RootShell.execute(if (isOn) "settings put secure location_mode 3" else "settings put secure location_mode 0")
                            "Spaces" -> {
                                if (!isOn) {
                                    val spaces = loadVirtualSpaces(context)
                                    val updated = spaces.map { it.copy(isActive = false) }
                                    saveVirtualSpaces(context, updated)
                                } else {
                                    Toast.makeText(context, context.getString(R.string.pick_a_space_in_the_modules_tab), Toast.LENGTH_SHORT).show()
                                }
                            }
                            "SELinux" -> RootShell.execute(if (isOn) "setenforce 1" else "setenforce 0")
                            "Charge" -> applyChargeLimitToggle(context, isOn)
                            "Data Saver" -> RootShell.execute(if (isOn) "cmd netpolicy set restrict-background true" else "cmd netpolicy set restrict-background false")
                            else -> { /* 5G visual-only */ }
                        }
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(24.dp))

        // SECTION GRID
        val sections = listOf(
            Triple(1, "⚡" to tr(R.string.nav_boost), tr(R.string.sv_tune_your_phone_to_the_max)),
            Triple(2, "📦" to tr(R.string.lbl_modules), tr(R.string.sv_manage_system_modifications)),
            Triple(3, "👑" to tr(R.string.lbl_throne), tr(R.string.sv_root_access_controls)),
            Triple(4, "✨" to tr(R.string.lbl_spirit_link), tr(R.string.sv_advanced_app_integration)),
            Triple(5, "🔧" to tr(R.string.nav_tools), tr(R.string.sv_device_utilities)),
            Triple(6, "⚙️" to tr(R.string.settings), tr(R.string.sv_app_preferences))
        )

        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            sections.chunked(2).forEach { row ->
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    row.forEach { (tabIndex, pair, desc) ->
                        val (icon, title) = pair
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color(0xFF161310))
                                .border(1.dp, Color(0xFF2A2417), RoundedCornerShape(10.dp))
                                .clickable { onNavigateToTab(tabIndex) }
                                .padding(16.dp)
                        ) {
                            Column {
                                M3Text(text = icon, fontSize = 19.sp)
                                Spacer(modifier = Modifier.height(8.dp))
                                M3Text(text = title, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color(0xFFF0E7D3))
                                Spacer(modifier = Modifier.height(4.dp))
                                M3Text(text = desc, fontSize = 10.sp, color = Color(0xFF8A7A52), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                            }
                        }
                    }
                    if (row.size == 1) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(24.dp))
    }
}

@Composable
fun OneTapCleanupCard() {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    var running by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    InfoCard(stringResource(R.string.lbl_one_tap_cleanup)) {
        Text(
            stringResource(R.string.one_tap_clears_sovereign_s_own_cache_then_asks_a),
            color = Color(0xFF9CA3AF), fontSize = 12.sp
        )
        Spacer(modifier = Modifier.height(8.dp))
        Button(onClick = {
            if (!running) {
                running = true
                result = null
                coroutineScope.launch {
                    val before = try { android.os.StatFs(android.os.Environment.getDataDirectory().path).availableBytes } catch (e: Exception) { -1L }
                    var ownBytes = 0L
                    withContext(Dispatchers.IO) {
                        try {
                            fun dirSize(f: java.io.File): Long = if (f.isDirectory) f.listFiles()?.sumOf { dirSize(it) } ?: 0L else f.length()
                            ownBytes = dirSize(context.cacheDir)
                            context.cacheDir.listFiles()?.forEach { it.deleteRecursively() }
                        } catch (e: Exception) { }
                    }
                    val trimOut = RootShell.executeWithErr("pm trim-caches 999999999999")
                    val laneOk = !trimOut.startsWith("Error") && !trimOut.contains("Exception") && !trimOut.contains("refused")
                    try { kotlinx.coroutines.delay(600) } catch (e: Exception) { }
                    val after = try { android.os.StatFs(android.os.Environment.getDataDirectory().path).availableBytes } catch (e: Exception) { -1L }
                    val freed = if (before >= 0 && after >= 0) maxOf(0L, after - before) else -1L
                    result = buildString {
                        append(tr(R.string.ms_cache_cleared, fmtBytes(ownBytes))).append(' ')
                        if (laneOk) append(tr(R.string.ms_cache_trim_ran)).append(' ') else append(tr(R.string.ms_cache_trim_needs_lane)).append(' ')
                        if (freed >= 0) append(tr(R.string.ms_free_space_changed, fmtBytes(freed), fmtBytes(after))) else append(tr(R.string.ms_free_space_unmeasured))
                    }
                    running = false
                }
            }
        }) { Text(if (running) tr(R.string.auto_cleaning) else tr(R.string.sv_clean_up_now)) }
        if (result != null) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(result!!, color = Color.White, fontSize = 12.sp)
        }
    }
}

// --- Boost: Battery Guardian (Doze controls, wired via the Foxlink lane) ---
// Everything here runs at the shell tier (no root): dumpsys deviceidle and the
// device_idle_constants global setting are both writable by the adb-shell user.
// Proven on panther 2026-12-08 (force-idle works even while charging).
// The Light/Deep delay controls bind to the light_after_inactive_to and
// idle_after_inactive_to keys of that same setting; DozeTiming holds the math.
/**
 * Battery Guardian command runner: RootShell first (sovereignd), but
 * sovereignd's SELinux domain cannot look up the deviceidle service, so
 * its dumpsys calls come back "Can't find service: deviceidle" even
 * though the daemon answered. When that exact failure shows up, retry
 * once on the Foxlink lane, where dumpsys runs as the shell user and
 * the lookup works. Any other result stands as-is.
 */
private suspend fun guardianShell(command: String): String =
    withContext(Dispatchers.IO) {
        val first = RootShell.executeWithErr(command)
        if (!first.startsWith("Error:") && !first.contains("Can't find service")) return@withContext first
        val lane = FoxlinkLane.execute(command) ?: return@withContext first
        if (lane.exitCode != 0) "Error: exit ${lane.exitCode}: ${lane.output.trim()}"
        else lane.output.trim()
    }

@Composable
fun BatteryGuardianCard() {
    val scope = rememberCoroutineScope()
    var deepState by remember { mutableStateOf("checking…") }
    var lightState by remember { mutableStateOf("checking…") }
    var hasLane by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var constsMap by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }
    var lightMin by remember { mutableStateOf(DozeTiming.STOCK_LIGHT_MIN) }
    var deepMin by remember { mutableStateOf(DozeTiming.STOCK_DEEP_MIN) }
    // Which control's typed-value dialog is open: "light", "deep", or null.
    var editTarget by remember { mutableStateOf<String?>(null) }
    var editText by remember { mutableStateOf("") }
    var editError by remember { mutableStateOf(false) }

    fun firstState(s: String): String =
        s.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: "unknown"

    val refresh: () -> Unit = {
        scope.launch {
            val deep = guardianShell("dumpsys deviceidle get deep")
            if (deep.startsWith("Error:")) {
                hasLane = false
            } else {
                hasLane = true
                deepState = firstState(deep)
                val light = guardianShell("dumpsys deviceidle get light")
                lightState = firstState(light)
                val consts = guardianShell("settings get global device_idle_constants")
                constsMap = DozeTiming.parseConstants(consts)
                lightMin = DozeTiming.effectiveMinutes(constsMap, DozeTiming.LIGHT_KEY, DozeTiming.STOCK_LIGHT_MIN)
                deepMin = DozeTiming.effectiveMinutes(constsMap, DozeTiming.DEEP_KEY, DozeTiming.STOCK_DEEP_MIN)
            }
        }
    }
    LaunchedEffect(Unit) { refresh() }

    fun run(cmd: String) {
        busy = true
        scope.launch {
            guardianShell(cmd)
            refresh()
            busy = false
        }
    }

    val aggressive = DozeTiming.isAggressive(lightMin, deepMin)
    val hasOverride = constsMap.isNotEmpty()

    fun applyControls(newLight: Int, newDeep: Int) {
        run(DozeTiming.applyCommand(DozeTiming.withControlValues(constsMap, newLight, newDeep)))
    }

    InfoCard(stringResource(R.string.lbl_battery_guardian)) {
        Text(
            stringResource(R.string.doze_is_android_s_deep_sleep_guardian_reads_it_l),
            color = Color(0xFF9CA3AF), fontSize = 12.sp
        )
        Spacer(modifier = Modifier.height(8.dp))
        if (!hasLane) {
            StatusRow(stringResource(R.string.lbl_doze), tr(R.string.sv_connect_the_foxlink_lane_to_read), false)
        } else {
            StatusRow(stringResource(R.string.lbl_deep_doze), deepState, deepState.contains("IDLE"))
            StatusRow(stringResource(R.string.lbl_light_doze), lightState, lightState.contains("IDLE"))
            StatusRow(
                tr(R.string.sv_aggressive_timers),
                when {
                    aggressive -> "On"
                    hasOverride -> tr(R.string.sov2_custom)
                    else -> tr(R.string.sov2_stock)
                },
                aggressive
            )
            Spacer(modifier = Modifier.height(10.dp))
            DozeDelayControl(
                label = tr(R.string.sv_light_doze_delay),
                minutes = lightMin,
                stockMin = DozeTiming.STOCK_LIGHT_MIN,
                enabled = !busy,
                onApply = { applyControls(it, deepMin) },
                onEditRequest = {
                    editText = lightMin.toString(); editError = false; editTarget = "light"
                }
            )
            Spacer(modifier = Modifier.height(8.dp))
            DozeDelayControl(
                label = tr(R.string.sv_deep_doze_delay),
                minutes = deepMin,
                stockMin = DozeTiming.STOCK_DEEP_MIN,
                enabled = !busy,
                onApply = { applyControls(lightMin, it) },
                onEditRequest = {
                    editText = deepMin.toString(); editError = false; editTarget = "deep"
                }
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                stringResource(R.string.short_delays_make_doze_kick_in_sooner_and_can_de),
                color = Color(0xFF9CA3AF), fontSize = 11.sp
            )
        }
        Spacer(modifier = Modifier.height(10.dp))
        Row(modifier = Modifier.fillMaxWidth()) {
            Button(
                onClick = { run("dumpsys deviceidle force-idle") },
                enabled = hasLane && !busy,
                colors = ButtonDefaults.buttonColors(containerColor = sovereignAccent, contentColor = Color.White),
                modifier = Modifier.weight(1f)
            ) { Text(stringResource(R.string.force_doze_now)) }
            Spacer(modifier = Modifier.width(8.dp))
            Button(
                onClick = { run("dumpsys deviceidle unforce") },
                enabled = hasLane && !busy,
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A35), contentColor = Color.White),
                modifier = Modifier.weight(1f)
            ) { Text(stringResource(R.string.resume)) }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Row(modifier = Modifier.fillMaxWidth()) {
            Button(
                onClick = { run("settings put global device_idle_constants ${DozeTiming.AGGRO_STRING}") },
                enabled = hasLane && !busy && !aggressive,
                colors = ButtonDefaults.buttonColors(containerColor = sovereignAccent, contentColor = Color.White),
                modifier = Modifier.weight(1f)
            ) { Text(stringResource(R.string.make_doze_aggressive)) }
            Spacer(modifier = Modifier.width(8.dp))
            Button(
                onClick = { run("settings delete global device_idle_constants") },
                enabled = hasLane && !busy && hasOverride,
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A35), contentColor = Color.White),
                modifier = Modifier.weight(1f)
            ) { Text(stringResource(R.string.reset_doze_to_stock)) }
        }
    }

    if (editTarget != null) {
        val isLight = editTarget == "light"
        AlertDialog(
            onDismissRequest = { editTarget = null },
            title = { Text(if (isLight) tr(R.string.sv_light_doze_delay) else tr(R.string.sv_deep_doze_delay)) },
            text = {
                Column {
                    OutlinedTextField(
                        value = editText,
                        onValueChange = {
                            editText = it.filter { c -> c.isDigit() }.take(3)
                            editError = false
                        },
                        label = { Text(stringResource(R.string.minutes)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (editError) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            stringResource(R.string.fmt_enter_whole_number, DozeTiming.MIN_MINUTES, DozeTiming.MAX_MINUTES),
                            color = Color(0xFFEF4444), fontSize = 12.sp
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val v = DozeTiming.parseTypedMinutes(editText)
                    if (v == null) {
                        editError = true
                    } else {
                        editTarget = null
                        if (isLight) applyControls(v, deepMin) else applyControls(lightMin, v)
                    }
                }) { Text(stringResource(R.string.apply)) }
            },
            dismissButton = {
                TextButton(onClick = { editTarget = null }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }
}

// One Doze delay control: a slider over round-number stops with a white tick
// marking the stock stop, and a tappable value that opens the typed-minutes
// dialog. The slider thumb sits at the stop nearest the live value; a typed
// value between stops is applied exactly and the thumb shows the nearest stop.
@Composable
fun DozeDelayControl(
    label: String,
    minutes: Int,
    stockMin: Int,
    enabled: Boolean,
    onApply: (Int) -> Unit,
    onEditRequest: () -> Unit
) {
    val stops = DozeTiming.STOPS_MIN
    val stockIndex = DozeTiming.stopIndexOf(stockMin)
    var dragIndex by remember { mutableStateOf<Int?>(null) }
    val shownIndex = dragIndex ?: DozeTiming.nearestStopIndex(minutes)
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, color = Color.White, fontSize = 14.sp, modifier = Modifier.weight(1f))
            Text(
                text = "$minutes min" + if (minutes == stockMin) " · stock" else "",
                color = sovereignAccent,
                fontSize = 14.sp,
                modifier = Modifier.clickable(enabled = enabled) { onEditRequest() }
            )
        }
        Box(modifier = Modifier.fillMaxWidth()) {
            Slider(
                value = shownIndex.toFloat(),
                onValueChange = { dragIndex = it.roundToInt() },
                onValueChangeFinished = {
                    dragIndex?.let { onApply(stops[it]) }
                    dragIndex = null
                },
                valueRange = 0f..(stops.size - 1).toFloat(),
                steps = stops.size - 2,
                enabled = enabled,
                modifier = Modifier.fillMaxWidth()
            )
            // Stock tick over the track. The Material track is inset by the
            // thumb radius (~10.dp) on each side; the tick mirrors that inset.
            BoxWithConstraints(modifier = Modifier.matchParentSize()) {
                val tickX = 10.dp + (maxWidth - 20.dp) * (stockIndex.toFloat() / (stops.size - 1))
                Box(
                    modifier = Modifier
                        .offset(x = tickX - 1.dp)
                        .align(Alignment.CenterStart)
                        .width(2.dp)
                        .height(16.dp)
                        .background(Color.White.copy(alpha = 0.55f))
                )
            }
        }
        BoxWithConstraints(modifier = Modifier.fillMaxWidth().height(12.dp)) {
            val tickX = 10.dp + (maxWidth - 20.dp) * (stockIndex.toFloat() / (stops.size - 1))
            Text(stringResource(R.string.s_1_min), color = Color(0xFF9CA3AF), fontSize = 9.sp, modifier = Modifier.align(Alignment.CenterStart))
            Text(
                stringResource(R.string.stock),
                color = Color(0xFF9CA3AF), fontSize = 9.sp, textAlign = TextAlign.Center,
                modifier = Modifier.offset(x = tickX - 12.dp).width(24.dp).align(Alignment.CenterStart)
            )
            Text(stringResource(R.string.s_4_h), color = Color(0xFF9CA3AF), fontSize = 9.sp, modifier = Modifier.align(Alignment.CenterEnd))
        }
    }
}

@Composable
fun SovereignBoost() {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE) }

    var cpuInfo by remember { mutableStateOf<Map<String, String>?>(null) }
    var fetchFailed by remember { mutableStateOf(false) }
    // True once we know an executor (Foxlink lane or root) is available, so a
    // failed read can honestly say "connect the lane" instead of "unable to read".
    var hasExecutor by remember { mutableStateOf(false) }

    var chargeLimit by remember { mutableStateOf(prefs.getInt("charge_limit", 85)) }
    var chargeTaken by remember { mutableStateOf<Boolean?>(null) }
    var cpuMaxFreqPct by remember { mutableStateOf(prefs.getFloat("cpu_max_freq", 1.0f)) }
    var bigMaxFreqKhz by remember { mutableStateOf(0L) }

    var gpuMaxFreqPct by remember { mutableStateOf(prefs.getFloat("gpu_max_freq", 1.0f)) }
    var gpuMaxFreqPath by remember { mutableStateOf<String?>(null) }
    var maxGpuClkHz by remember { mutableStateOf(0L) }
    // Mali (Tensor/Exynos) reports and takes kHz on its own node; Qualcomm
    // uses Hz on max_gpuclk. gpuWriteKhz says which the write path expects.
    var gpuWriteKhz by remember { mutableStateOf(false) }
    var gpuGovernor by remember { mutableStateOf<String?>(null) }

    var thermalLimit by remember { mutableStateOf(prefs.getInt("thermal_limit", 75)) }
    var thermalSupported by remember { mutableStateOf(true) }
    var cpuTempC by remember { mutableStateOf<Int?>(null) }
    var cpuTempRead by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        cpuTempC = readCpuTempC()
        cpuTempRead = true
        try {
            val info = getCpuInfo()
            cpuInfo = info
            if (info.isEmpty()) {
                fetchFailed = true
            }
        } catch (e: Exception) {
            fetchFailed = true
            cpuInfo = emptyMap()
        }

        withContext(Dispatchers.IO) {
            val res = RootShell.execute("cat /sys/devices/system/cpu/cpu4/cpufreq/cpuinfo_max_freq")
            bigMaxFreqKhz = res.trim().toLongOrNull() ?: 0L

            fun gpuOk(s: String) = s.isNotBlank() && !s.startsWith("Error") &&
                !s.contains("No such file") && !s.contains("Permission denied")

            // Qualcomm (Adreno): max_gpuclk, in Hz, read == write.
            val adreno = RootShell.execute("cat /sys/class/kgsl/kgsl-3d0/max_gpuclk")
            if (gpuOk(adreno)) {
                gpuMaxFreqPath = "/sys/class/kgsl/kgsl-3d0/max_gpuclk"
                gpuWriteKhz = false
                maxGpuClkHz = adreno.trim().toLongOrNull() ?: 0L
            } else {
                val qcom = RootShell.execute("cat /sys/devices/platform/soc/*.qcom,kgsl-3d0/kgsl/kgsl-3d0/max_gpuclk")
                if (gpuOk(qcom)) {
                    gpuMaxFreqPath = "/sys/devices/platform/soc/*.qcom,kgsl-3d0/kgsl/kgsl-3d0/max_gpuclk"
                    gpuWriteKhz = false
                    maxGpuClkHz = qcom.trim().toLongOrNull() ?: 0L
                } else {
                    // Mali (Tensor G1/G2, Exynos): the driver node reports kHz and
                    // takes the scaling ceiling on scaling_max_freq. Resolve the
                    // concrete <addr>.mali dir so the write redirect never has to
                    // expand a glob. max_freq/governor are root-only on this ROM.
                    val maliBase = RootShell.execute("ls -d /sys/devices/platform/*.mali 2>/dev/null")
                        .lineSequence().map { it.trim() }
                        .firstOrNull { it.startsWith("/sys") && it.endsWith(".mali") }
                    if (maliBase != null) {
                        val maliMax = RootShell.execute("cat $maliBase/max_freq")
                        val khz = if (gpuOk(maliMax)) maliMax.trim().toLongOrNull() else null
                        if (khz != null && khz > 0) {
                            maxGpuClkHz = khz * 1000  // kHz -> Hz, one display scale
                            gpuMaxFreqPath = "$maliBase/scaling_max_freq"
                            gpuWriteKhz = true
                            val gov = RootShell.execute("cat $maliBase/governor")
                            if (gpuOk(gov)) gpuGovernor = gov.trim()
                        }
                    }
                }
            }
            // Did any executor answer? The CPU freq node is world-readable, so a
            // nonzero read proves a lane is up; also count the lane and root
            // (the Sovereign daemon or a foreign Magisk root) directly.
            hasExecutor = bigMaxFreqKhz > 0 || FoxlinkLane.isConnected() ||
                SovereignSu.isRoot() || RootShell.isRooted()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Transparent)
            .padding(16.dp)
            .verticalScroll(rememberTabScroll("boost"))
            .padding(bottom = 96.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        TabHeader("⚡", "BOOST", tr(R.string.sv_tune_your_phone_to_the_max))
        WakelockCard()
        WokeUpCard()
        SlowBootCard()
        BatteryGuardianCard()
        Spacer(modifier = Modifier.height(16.dp))
        ChargeAlarmCard()
        Spacer(modifier = Modifier.height(16.dp))
        ChargeAnimCard()
        Spacer(modifier = Modifier.height(16.dp))
        EdgeLightCard()
        Spacer(modifier = Modifier.height(16.dp))
        InfoCard(stringResource(R.string.lbl_cpu_tuning)) {
            val info = cpuInfo
            if (info == null) {
                StatusRow(stringResource(R.string.lbl_cpu), tr(R.string.loading), true)
            } else if (fetchFailed || info.isEmpty()) {
                StatusRow(stringResource(R.string.lbl_cpu), if (hasExecutor) tr(R.string.sv_unable_to_read) else tr(R.string.sv_connect_the_foxlink_lane_to_read), false)
            } else {
                StatusRow(stringResource(R.string.lbl_big_cluster_max), info["bigMax"] ?: "N/A", true)
                StatusRow(stringResource(R.string.lbl_little_cluster_max), info["littleMax"] ?: "N/A", true)
                StatusRow(stringResource(R.string.lbl_governor), info["governor"] ?: "N/A", true)
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text(text = tr(R.string.sv_cpu_max, (cpuMaxFreqPct * 100).roundToInt()), color = Color.Gray, fontSize = 14.sp)
            Slider(
                value = cpuMaxFreqPct,
                onValueChange = { newValue ->
                    val pct = (newValue * 20).roundToInt() / 20f
                    cpuMaxFreqPct = pct
                    prefs.edit().putFloat("cpu_max_freq", pct).apply()
                    coroutineScope.launch {
                        if (bigMaxFreqKhz > 0) {
                            val target = (bigMaxFreqKhz * pct).toLong()
                            RootShell.execute("echo $target > /sys/devices/system/cpu/cpu4/cpufreq/scaling_max_freq")
                        }
                    }
                },
                valueRange = 0.5f..1.0f,
                steps = 9,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                stringResource(R.string.changing_the_cpu_max_needs_root_the_shell_alone),
                color = Color(0xFF9CA3AF), fontSize = 12.sp
            )
        }
        InfoCard(stringResource(R.string.lbl_gpu_tuning)) {
            val gpuFreqText = when {
                maxGpuClkHz >= 1_000_000 -> tr(R.string.sov2_mhz, maxGpuClkHz / 1_000_000)
                maxGpuClkHz > 0 -> tr(R.string.sov2_hz, maxGpuClkHz)
                else -> null
            }
            if (gpuFreqText != null) {
                StatusRow(stringResource(R.string.lbl_gpu_max_freq), gpuFreqText, true)
            } else {
                StatusRow(stringResource(R.string.lbl_gpu_max_freq), if (hasExecutor) tr(R.string.sv_no_gpu_clock_node_on_this) else tr(R.string.sv_connect_the_foxlink_lane_to_read), false)
            }
            StatusRow(
                tr(R.string.sv_gpu_governor),
                gpuGovernor ?: if (hasExecutor) tr(R.string.sv_not_exposed) else tr(R.string.sv_connect_the_foxlink_lane_to_read),
                gpuGovernor != null
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(text = tr(R.string.sv_gpu_max, (gpuMaxFreqPct * 100).roundToInt()), color = Color.Gray, fontSize = 14.sp)
            Slider(
                value = gpuMaxFreqPct,
                onValueChange = { newValue ->
                    val pct = (newValue * 20).roundToInt() / 20f
                    gpuMaxFreqPct = pct
                    prefs.edit().putFloat("gpu_max_freq", pct).apply()
                    coroutineScope.launch {
                        val path = gpuMaxFreqPath
                        if (path != null && maxGpuClkHz > 0) {
                            val targetHz = (maxGpuClkHz * pct).toLong()
                            // Mali's scaling_max_freq takes kHz; Qualcomm max_gpuclk Hz.
                            val value = if (gpuWriteKhz) targetHz / 1000 else targetHz
                            RootShell.execute("echo $value > $path")
                        }
                    }
                },
                valueRange = 0.5f..1.0f,
                steps = 9,
                modifier = Modifier.fillMaxWidth()
            )
            if (gpuMaxFreqPath == null && hasExecutor) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    stringResource(R.string.no_gpu_clock_node_sovereign_can_read_on_this_dev),
                    color = Color(0xFF9CA3AF), fontSize = 12.sp
                )
            }
        }
        InfoCard(stringResource(R.string.lbl_charging_controls)) {
            Text(text = tr(R.string.sv_charge_limit, chargeLimit), color = Color.Gray, fontSize = 14.sp)
            Slider(
                value = chargeLimit.toFloat(),
                onValueChange = { newValue ->
                    val n = newValue.roundToInt()
                    chargeLimit = n
                },
                onValueChangeFinished = {
                    prefs.edit().putInt("charge_limit", chargeLimit).apply()
                    coroutineScope.launch { chargeTaken = ChargeLimit.set(context, chargeLimit) }
                },
                valueRange = 60f..100f,
                steps = 39,
                modifier = Modifier.fillMaxWidth()
            )
            Text(
                tr(when (chargeTaken) {
                    true -> R.string.auto_charge_taken
                    false -> R.string.auto_charge_not_taken
                    null -> R.string.auto_charge_note
                }),
                color = Color(0xFF9CA3AF), fontSize = 12.sp
            )
            Spacer(modifier = Modifier.height(8.dp))
            var chargeState by remember { mutableStateOf(getChargingState(context)) }
            LaunchedEffect(Unit) {
                while (true) {
                    kotlinx.coroutines.delay(30000)
                    chargeState = getChargingState(context)
                }
            }
            DisposableEffect(Unit) {
                val chargeReceiver = object : android.content.BroadcastReceiver() {
                    override fun onReceive(c: android.content.Context?, i: android.content.Intent?) {
                        chargeState = getChargingState(context)
                    }
                }
                try { context.registerReceiver(chargeReceiver, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED)) } catch (e: Exception) { }
                onDispose { try { context.unregisterReceiver(chargeReceiver) } catch (e: Exception) { } }
            }
            StatusRow(stringResource(R.string.lbl_fast_charging), chargeState.first, chargeState.second)
        }
        InfoCard(stringResource(R.string.lbl_thermal)) {
            if (!cpuTempRead) {
                StatusRow(stringResource(R.string.lbl_cpu_temp), tr(R.string.loading), true)
            } else if (cpuTempC != null) {
                StatusRow(stringResource(R.string.lbl_cpu_temp), "${cpuTempC}°C", true)
            } else {
                StatusRow(stringResource(R.string.lbl_cpu_temp), tr(R.string.sv_unable_to_read), false)
            }
            StatusRow(stringResource(R.string.lbl_throttle_threshold), "${thermalLimit}°C", true)
            if (!thermalSupported) {
                Spacer(modifier = Modifier.height(4.dp))
                StatusRow(stringResource(R.string.lbl_thermal_limit), tr(R.string.sv_not_supported), false)
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text(text = tr(R.string.sv_throttle_at_c, thermalLimit), color = Color.Gray, fontSize = 14.sp)
            Slider(
                value = thermalLimit.toFloat(),
                onValueChange = { newValue ->
                    val tempC = newValue.roundToInt()
                    thermalLimit = tempC
                    prefs.edit().putInt("thermal_limit", tempC).apply()
                    coroutineScope.launch {
                        val milliDeg = tempC * 1000
                        val res = RootShell.execute("echo $milliDeg > /sys/class/thermal/thermal_zone0/trip_point_0_temp")
                        if (res.contains("Error") || res.contains("No such file") || res.contains("Permission denied") || res.contains("Not a directory")) {
                            thermalSupported = false
                        } else {
                            thermalSupported = true
                        }
                    }
                },
                valueRange = 60f..85f,
                steps = 24,
                modifier = Modifier.fillMaxWidth()
            )
        }
        InfoCard(stringResource(R.string.lbl_app_hibernation)) {
            var frozenState by remember { mutableStateOf(getFrozenState(context)) }
            LaunchedEffect(Unit) {
                while (true) {
                    kotlinx.coroutines.delay(30000)
                    frozenState = getFrozenState(context)
                }
            }
            StatusRow(stringResource(R.string.lbl_deep_sleeping), tr(R.string.auto_apps, frozenState.first), frozenState.first > 0)
            StatusRow(stringResource(R.string.lbl_smart_freeze), frozenState.third, frozenState.third == "ON" || frozenState.third == "Partial")
        }
        InfoCard(stringResource(R.string.lbl_ghost_display)) {
            StatusRow(stringResource(R.string.lbl_status), tr(R.string.sv_ready), true)
            StatusRow(stringResource(R.string.lbl_ai_agent), tr(R.string.sv_sage), true)
        }
        OneTapCleanupCard()
        InfoCard(stringResource(R.string.lbl_sage_ai)) {
            var showSageDialog by remember { mutableStateOf(false) }
            LaunchedEffect(WidgetLaunch.sageRequested) {
                if (WidgetLaunch.sageRequested) {
                    showSageDialog = true
                    WidgetLaunch.sageRequested = false
                }
            }
            val selectedProvider = remember {
                prefs.getString("sage_provider", "Auto (Claude → Groq → Local)") ?: "Auto (Claude → Groq → Local)"
            }

            StatusRow(stringResource(R.string.lbl_provider), selectedProvider, true)
            var autoDiagnose by remember { mutableStateOf(prefs.getBoolean("sage_auto_diagnose", true)) }
            var predictions by remember { mutableStateOf(prefs.getBoolean("sage_predictions", true)) }
            var crashQueueCount by remember { mutableStateOf(CrashReporter.getQueuedReports(context).size) }
            LaunchedEffect(Unit) {
                while (true) {
                    kotlinx.coroutines.delay(30000)
                    crashQueueCount = CrashReporter.getQueuedReports(context).size
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(text = stringResource(R.string.auto_diagnose), color = Color.Gray, fontSize = 14.sp)
                Switch(checked = autoDiagnose, onCheckedChange = { v -> autoDiagnose = v; prefs.edit().putBoolean("sage_auto_diagnose", v).apply() })
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(text = stringResource(R.string.predictions), color = Color.Gray, fontSize = 14.sp)
                Switch(checked = predictions, onCheckedChange = { v -> predictions = v; prefs.edit().putBoolean("sage_predictions", v).apply() })
            }
            StatusRow(stringResource(R.string.lbl_crash_reports), if (crashQueueCount == 0) tr(R.string.auto_none_queued) else tr(R.string.auto_queued, crashQueueCount), crashQueueCount == 0)
            StatusRow(stringResource(R.string.lbl_sage_alerts), if (prefs.getBoolean("sage_alerts_enabled", true)) "ON" else "OFF", prefs.getBoolean("sage_alerts_enabled", true))
            var batteryForecast by remember { mutableStateOf(getBatteryForecast(context)) }
            LaunchedEffect(Unit) {
                while (true) {
                    kotlinx.coroutines.delay(30000)
                    batteryForecast = getBatteryForecast(context)
                }
            }
            DisposableEffect(Unit) {
                val forecastReceiver = object : android.content.BroadcastReceiver() {
                    override fun onReceive(c: android.content.Context?, i: android.content.Intent?) {
                        batteryForecast = getBatteryForecast(context)
                    }
                }
                try { context.registerReceiver(forecastReceiver, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED)) } catch (e: Exception) { }
                onDispose { try { context.unregisterReceiver(forecastReceiver) } catch (e: Exception) { } }
            }
            StatusRow(stringResource(R.string.lbl_battery_forecast), batteryForecast, true)

            Spacer(modifier = Modifier.height(8.dp))
            Button(
                onClick = { showSageDialog = true },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = sovereignAccent,
                    contentColor = Color.White
                ),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(text = stringResource(R.string.chat_with_sage), fontWeight = FontWeight.Bold)
            }

            if (showSageDialog) SageChatScreen(coroutineScope) { showSageDialog = false }
        }
    }
}

enum class SpaceManager { ROOT, SHIZUKU }

data class VirtualSpace(
    val name: String,
    val isActive: Boolean,
    val moduleCount: Int = 0,
    val moduleIds: List<String> = emptyList(),
    val suPolicies: Map<Int, Int> = emptyMap(),
    val spiritPolicies: Map<String, String> = emptyMap(),
    val shizukuGrants: List<String> = emptyList()
)

fun loadRootVirtualSpaces(context: Context): List<VirtualSpace> {
    val prefs = context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE)
    var jsonStr = prefs.getString("virtual_spaces_root", null)
    if (jsonStr == null) {
        jsonStr = prefs.getString("virtual_spaces", null)
        if (jsonStr != null) {
            prefs.edit().putString("virtual_spaces_root", jsonStr).apply()
        }
    }
    if (jsonStr.isNullOrBlank()) {
        val defaults = listOf(
            VirtualSpace("Gaming Space", true, 0, emptyList()),
            VirtualSpace("Battery Space", false, 0, emptyList()),
            VirtualSpace("Test Space", false, 0, emptyList())
        )
        saveRootVirtualSpaces(context, defaults)
        return defaults
    }
    try {
        val jsonArray = JSONArray(jsonStr)
        val list = mutableListOf<VirtualSpace>()
        for (i in 0 until jsonArray.length()) {
            val obj = jsonArray.optJSONObject(i) ?: continue
            val name = obj.optString("name", "Root Space $i")
            val isActive = obj.optBoolean("isActive", false)
            val jsonModuleIds = obj.optJSONArray("moduleIds")
            val moduleIds = mutableListOf<String>()
            if (jsonModuleIds != null) {
                for (j in 0 until jsonModuleIds.length()) {
                    val id = jsonModuleIds.optString(j)
                    if (!id.isNullOrBlank()) moduleIds.add(id)
                }
            }
            val suPolMap = mutableMapOf<Int, Int>()
            val jsonSuPol = obj.optJSONObject("suPolicies")
            if (jsonSuPol != null) {
                val keys = jsonSuPol.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val uid = k.toIntOrNull()
                    if (uid != null) {
                        suPolMap[uid] = jsonSuPol.optInt(k)
                    }
                }
            }
            list.add(VirtualSpace(name, isActive, moduleIds.size, moduleIds, suPolicies = suPolMap))
        }
        return if (list.isEmpty()) {
            val defaults = listOf(
                VirtualSpace("Gaming Space", true, 0, emptyList()),
                VirtualSpace("Battery Space", false, 0, emptyList()),
                VirtualSpace("Test Space", false, 0, emptyList())
            )
            saveRootVirtualSpaces(context, defaults)
            defaults
        } else list
    } catch (e: Exception) {
        return listOf(
            VirtualSpace("Gaming Space", true, 0, emptyList()),
            VirtualSpace("Battery Space", false, 0, emptyList()),
            VirtualSpace("Test Space", false, 0, emptyList())
        )
    }
}

fun saveRootVirtualSpaces(context: Context, spaces: List<VirtualSpace>) {
    val prefs = context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE)
    val jsonArray = JSONArray()
    for (space in spaces) {
        val obj = JSONObject().apply {
            put("name", space.name)
            put("isActive", space.isActive)
            put("moduleCount", space.moduleIds.size)
            put("moduleIds", JSONArray(space.moduleIds))
            val suPolObj = JSONObject()
            space.suPolicies.forEach { (uid, pol) ->
                suPolObj.put(uid.toString(), pol)
            }
            put("suPolicies", suPolObj)
        }
        jsonArray.put(obj)
    }
    prefs.edit().putString("virtual_spaces_root", jsonArray.toString()).apply()
}

fun loadShizukuVirtualSpaces(context: Context): List<VirtualSpace> {
    val prefs = context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE)
    val jsonStr = prefs.getString("virtual_spaces_shizuku", null)
    if (jsonStr.isNullOrBlank()) {
        val defaults = listOf(
            VirtualSpace("Gaming Link", true),
            VirtualSpace("Battery Link", false),
            VirtualSpace("Shield Link", false)
        )
        saveShizukuVirtualSpaces(context, defaults)
        return defaults
    }
    try {
        val jsonArray = JSONArray(jsonStr)
        val list = mutableListOf<VirtualSpace>()
        for (i in 0 until jsonArray.length()) {
            val obj = jsonArray.optJSONObject(i) ?: continue
            val name = obj.optString("name", "Shizuku Space $i")
            val isActive = obj.optBoolean("isActive", false)
            val spiritMap = mutableMapOf<String, String>()
            val jsonSpirit = obj.optJSONObject("spiritPolicies")
            if (jsonSpirit != null) {
                val keys = jsonSpirit.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    spiritMap[k] = jsonSpirit.optString(k, "ask")
                }
            }
            val jsonGrants = obj.optJSONArray("shizukuGrants")
            val grants = mutableListOf<String>()
            if (jsonGrants != null) {
                for (j in 0 until jsonGrants.length()) {
                    val pkg = jsonGrants.optString(j)
                    if (!pkg.isNullOrBlank()) grants.add(pkg)
                }
            }
            list.add(VirtualSpace(name, isActive, spiritPolicies = spiritMap, shizukuGrants = grants))
        }
        return if (list.isEmpty()) {
            val defaults = listOf(
                VirtualSpace("Gaming Link", true),
                VirtualSpace("Battery Link", false),
                VirtualSpace("Shield Link", false)
            )
            saveShizukuVirtualSpaces(context, defaults)
            defaults
        } else list
    } catch (e: Exception) {
        return listOf(
            VirtualSpace("Gaming Link", true),
            VirtualSpace("Battery Link", false),
            VirtualSpace("Shield Link", false)
        )
    }
}

fun saveShizukuVirtualSpaces(context: Context, spaces: List<VirtualSpace>) {
    val prefs = context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE)
    val jsonArray = JSONArray()
    for (space in spaces) {
        val obj = JSONObject().apply {
            put("name", space.name)
            put("isActive", space.isActive)
            val spiritObj = JSONObject()
            space.spiritPolicies.forEach { (pkg, pol) ->
                spiritObj.put(pkg, pol)
            }
            put("spiritPolicies", spiritObj)
            put("shizukuGrants", JSONArray(space.shizukuGrants))
        }
        jsonArray.put(obj)
    }
    prefs.edit().putString("virtual_spaces_shizuku", jsonArray.toString()).apply()
}

fun loadVirtualSpaces(context: Context): List<VirtualSpace> = loadRootVirtualSpaces(context)
fun saveVirtualSpaces(context: Context, spaces: List<VirtualSpace>) = saveRootVirtualSpaces(context, spaces)

suspend fun fetchCurrentSuPolicies(): Map<Int, Int> = withContext(Dispatchers.IO) {
    if (!RootShell.isRooted()) return@withContext emptyMap()
    val sqliteOut = RootShell.execute("magisk --sqlite \"SELECT uid || ':' || policy FROM policies\"")
    val policyMap = mutableMapOf<Int, Int>()
    sqliteOut.lineSequence().forEach { line ->
        val trimmed = line.trim()
        if (trimmed.contains(":")) {
            val parts = trimmed.split(":")
            val u = parts.getOrNull(0)?.toIntOrNull()
            val p = parts.getOrNull(1)?.toIntOrNull()
            if (u != null && p != null) {
                policyMap[u] = p
            }
        }
    }
    policyMap
}

suspend fun fetchCurrentSpiritPolicies(context: Context): Map<String, String> = withContext(Dispatchers.IO) {
    val storeJson = SovereignBridge.policyRead(context)
    val map = mutableMapOf<String, String>()
    if (storeJson.isNotBlank() && storeJson.startsWith("{")) {
        try {
            val rootObj = JSONObject(storeJson)
            val grantsArray = rootObj.optJSONArray("grants")
            if (grantsArray != null) {
                for (i in 0 until grantsArray.length()) {
                    val obj = grantsArray.optJSONObject(i) ?: continue
                    val pkg = obj.optString("package")
                    val mode = obj.optString("mode", "allow")
                    if (pkg.isNotBlank()) {
                        map[pkg] = mode
                    }
                }
            }
        } catch (e: Exception) {}
    }
    map
}

suspend fun fetchLiveShizukuGrants(context: Context): List<String> = withContext(Dispatchers.IO) {
    val storeJson = SovereignBridge.policyRead(context)
    val grants = mutableListOf<String>()
    if (storeJson.isNotBlank() && storeJson.startsWith("{")) {
        try {
            val rootObj = JSONObject(storeJson)
            val grantsArray = rootObj.optJSONArray("grants")
            if (grantsArray != null) {
                for (i in 0 until grantsArray.length()) {
                    val obj = grantsArray.optJSONObject(i) ?: continue
                    val pkg = obj.optString("package")
                    val mode = obj.optString("mode", "allow")
                    if (pkg.isNotBlank() && mode == "allow") {
                        grants.add(pkg)
                    }
                }
            }
        } catch (e: Exception) {}
    }
    grants.distinct()
}

suspend fun applyRootSpace(
    context: Context,
    space: VirtualSpace,
    spaceIndex: Int,
    spaces: List<VirtualSpace>,
    onUpdateSpaces: (List<VirtualSpace>) -> Unit,
    onUpdateModules: (List<Pair<String, Boolean>>) -> Unit,
    onSuccess: () -> Unit
) {
    val installed = getInstalledModules()
    if (installed.isEmpty()) {
        Toast.makeText(context, context.getString(R.string.no_modules_found_or_not_rooted), Toast.LENGTH_SHORT).show()
        return
    }

    val desiredStates = mutableMapOf<String, Boolean>()
    for ((id, _) in installed) {
        val isPinned = id == "sovereign-core" || id == "sovereign-battery-guardian"
        val shouldEnable = isPinned || space.moduleIds.contains(id)
        desiredStates[id] = shouldEnable
        if (shouldEnable) {
            RootShell.execute("rm /data/adb/modules/$id/disable")
        } else {
            RootShell.execute("touch /data/adb/modules/$id/disable")
        }
    }

    if (space.suPolicies.isNotEmpty()) {
        withContext(Dispatchers.IO) {
            space.suPolicies.forEach { (uid, policy) ->
                if (policy == 2 || policy == 1) {
                    RootShell.execute("magisk --sqlite \"${MagiskGrants.policyRow(uid, policy)}\"")
                } else {
                    RootShell.execute("magisk --sqlite \"DELETE FROM policies WHERE uid=$uid\"")
                }
            }
        }
    }

    val verifiedInstalled = getInstalledModules()
    var mismatches = 0
    val verifiedMap = verifiedInstalled.toMap()
    for ((id, desiredEnabled) in desiredStates) {
        val actualEnabled = verifiedMap[id] ?: !desiredEnabled
        if (actualEnabled != desiredEnabled) {
            mismatches++
        }
    }

    if (space.suPolicies.isNotEmpty()) {
        val currentPolicies = fetchCurrentSuPolicies()
        for ((uid, policy) in space.suPolicies) {
            val actual = currentPolicies[uid]
            val applied = if (policy == 2 || policy == 1) actual == policy else actual == null
            if (!applied) mismatches++
        }
    }

    if (mismatches == 0) {
        val updatedSpaces = spaces.mapIndexed { idx, s ->
            s.copy(isActive = (idx == spaceIndex))
        }
        onUpdateSpaces(updatedSpaces)
        saveRootVirtualSpaces(context, updatedSpaces)
        onUpdateModules(verifiedInstalled)
        onSuccess()
    } else {
        Toast.makeText(context, context.getString(R.string.fmt_apply_failed_n, mismatches), Toast.LENGTH_SHORT).show()
    }
}

suspend fun applyShizukuSpace(
    context: Context,
    space: VirtualSpace,
    spaceIndex: Int,
    spaces: List<VirtualSpace>,
    onUpdateSpaces: (List<VirtualSpace>) -> Unit,
    onSuccess: () -> Unit
) {
    val currentStoreJson = SovereignBridge.policyRead(context)
    val rootObj = try {
        if (currentStoreJson.isNotBlank() && currentStoreJson.startsWith("{")) {
            JSONObject(currentStoreJson)
        } else {
            JSONObject().apply { put("version", 1); put("grants", JSONArray()) }
        }
    } catch (e: Exception) {
        JSONObject().apply { put("version", 1); put("grants", JSONArray()) }
    }

    val grantsArray = rootObj.optJSONArray("grants") ?: JSONArray().also { rootObj.put("grants", it) }
    val now = System.currentTimeMillis()

    val existingGrantsMap = mutableMapOf<String, Pair<Int, JSONObject>>()
    for (i in 0 until grantsArray.length()) {
        val obj = grantsArray.optJSONObject(i) ?: continue
        val pkg = obj.optString("package")
        if (pkg.isNotBlank()) {
            existingGrantsMap[pkg] = Pair(i, obj)
        }
    }

    val tier1And2 = listOf("stats.read", "device.info", "modules.list", "apps.freeze", "apps.debloat", "settings.write", "modules.toggle")

    space.spiritPolicies.forEach { (pkg, mode) ->
        val certHash = getCertHash(context, pkg)
        if (certHash != null) {
            val (foundIndex, existingObj) = existingGrantsMap[pkg] ?: Pair(-1, null)
            val firstGranted = existingObj?.optLong("firstGranted", now) ?: now
            val grantObj = JSONObject().apply {
                put("package", pkg)
                put("cert", certHash)
                put("scopes", if (mode == "allow") JSONArray(tier1And2) else JSONArray())
                put("dangerous", false)
                put("mode", mode)
                put("firstGranted", firstGranted)
                put("lastUsed", now)
                put("connections", (existingObj?.optInt("connections", 0) ?: 0) + 1)
            }
            if (foundIndex >= 0) {
                grantsArray.put(foundIndex, grantObj)
            } else {
                grantsArray.put(grantObj)
            }
        }
    }

    val writeRes = SovereignBridge.policyWrite(context, rootObj.toString())
    if (!writeRes.startsWith("ok")) {
        Toast.makeText(context, context.getString(R.string.fmt_couldnt_apply_space, space.name), Toast.LENGTH_LONG).show()
        return
    }

    val liveGrants = fetchLiveShizukuGrants(context)
    val missingGrants = space.shizukuGrants.filter { it !in liveGrants }
    val extraGrants = liveGrants.filter { it !in space.shizukuGrants }
    val diffCount = missingGrants.size + extraGrants.size

    val reportMsg = if (diffCount == 0) {
        tr(R.string.sv_applied_spirit_policies_restored_shizuku_grants, space.name)
    } else {
        tr(R.string.sv_applied_spirit_policies_restored_shizuku_grant, space.name, diffCount)
    }

    val updatedSpaces = spaces.mapIndexed { idx, s ->
        s.copy(isActive = (idx == spaceIndex))
    }
    onUpdateSpaces(updatedSpaces)
    saveShizukuVirtualSpaces(context, updatedSpaces)
    Toast.makeText(context, reportMsg, Toast.LENGTH_LONG).show()
    onSuccess()
}

suspend fun applySpace(
    context: Context,
    space: VirtualSpace,
    spaceIndex: Int,
    spaces: List<VirtualSpace>,
    onUpdateSpaces: (List<VirtualSpace>) -> Unit,
    onUpdateModules: (List<Pair<String, Boolean>>) -> Unit,
    onSuccess: () -> Unit
) {
    applyRootSpace(context, space, spaceIndex, spaces, onUpdateSpaces, onUpdateModules, onSuccess)
}

@Composable
fun SovereignModules() {
    val context = LocalContext.current
    var selectedManager by remember { mutableStateOf(SpaceManager.ROOT) }
    var rootSpaces by remember { mutableStateOf(loadRootVirtualSpaces(context)) }
    var shizukuSpaces by remember { mutableStateOf(loadShizukuVirtualSpaces(context)) }
    var modules by remember { mutableStateOf<List<Pair<String, Boolean>>?>(null) }

    var showNewSpaceDialog by remember { mutableStateOf(false) }
    var newSpaceName by remember { mutableStateOf("") }
    var assignDialogSpaceIndex by remember { mutableStateOf<Int?>(null) }
    var showRebootPromptDialog by remember { mutableStateOf(false) }
    var codeViewerModuleId by remember { mutableStateOf<String?>(null) }
    var webUis by remember { mutableStateOf<Map<String, Boolean>>(emptyMap()) }
    LaunchedEffect(modules) { if (!modules.isNullOrEmpty()) webUis = WebUi.find() }
    val coroutineScope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        modules = getInstalledModules()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Transparent)
            .padding(16.dp)
            .verticalScroll(rememberTabScroll("modules"))
            .padding(bottom = 96.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        TabHeader("📦", "MODULES", tr(R.string.sv_extend_your_phone_s_powers))
        ModuleXRayCard()
        ModuleUpdatesCard()
        InfoCard(stringResource(R.string.lbl_virtual_spaces)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0xFF2A2A35))
                    .padding(4.dp),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(6.dp))
                        .background(if (selectedManager == SpaceManager.ROOT) sovereignAccent else Color.Transparent)
                        .clickable { selectedManager = SpaceManager.ROOT }
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(stringResource(R.string.root_manager), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(6.dp))
                        .background(if (selectedManager == SpaceManager.SHIZUKU) sovereignAccent else Color.Transparent)
                        .clickable { selectedManager = SpaceManager.SHIZUKU }
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(stringResource(R.string.shizuku), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }
            }
            Spacer(modifier = Modifier.height(12.dp))

            if (selectedManager == SpaceManager.ROOT) {
                rootSpaces.forEachIndexed { index, space ->
                    val modCount = space.moduleIds.size
                    val suCount = space.suPolicies.size
                    val statusText = if (space.isActive) tr(R.string.sv_active_modules_su_policies, modCount, suCount) else tr(R.string.sv_inactive_modules_su_policies, modCount, suCount)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                coroutineScope.launch {
                                    applyRootSpace(context, space, index, rootSpaces, { rootSpaces = it }, { modules = it }, { showRebootPromptDialog = true })
                                }
                            }
                            .padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            if (currentInterfaceStyle == "nightwire") {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    FitText(text = "${space.name} · ", color = currentTheme().bodyText, fontSize = 14.sp, softWrap = false, maxLines = 1)
                                    FitText(
                                        text = if (space.isActive) tr(R.string.sv_active) else tr(R.string.sv_inactive),
                                        color = if (space.isActive) Color(0xFF4ADE80) else Color(0xFFF87171),
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold,
                                        softWrap = false,
                                        maxLines = 1
                                    )
                                }
                                FitText(
                                    text = tr(R.string.sv_modules_su_policies, modCount, suCount),
                                    color = currentTheme().mutedText,
                                    fontSize = 12.sp,
                                    softWrap = false,
                                    maxLines = 1
                                )
                            } else {
                                Text(text = space.name, color = Color.Gray, fontSize = 14.sp)
                                Text(
                                    text = statusText,
                                    color = if (space.isActive) Color(0xFF4ADE80) else Color(0xFFF87171),
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                        TextButton(onClick = { assignDialogSpaceIndex = index }, contentPadding = PaddingValues(horizontal = 8.dp)) {
                            FitText(stringResource(R.string.assign_content), color = Color(0xFFF97316), maxLines = 1, softWrap = false)
                        }
                    }
                }
            } else {
                shizukuSpaces.forEachIndexed { index, space ->
                    val spiritCount = space.spiritPolicies.size
                    val grantCount = space.shizukuGrants.size
                    val statusText = if (space.isActive) tr(R.string.sv_active_spirit_policies_grants, spiritCount, grantCount) else tr(R.string.sv_inactive_spirit_policies_grants, spiritCount, grantCount)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                coroutineScope.launch {
                                    applyShizukuSpace(context, space, index, shizukuSpaces, { shizukuSpaces = it }, {})
                                }
                            }
                            .padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            if (currentInterfaceStyle == "nightwire") {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    FitText(text = "${space.name} · ", color = currentTheme().bodyText, fontSize = 14.sp, softWrap = false, maxLines = 1)
                                    FitText(
                                        text = if (space.isActive) tr(R.string.sv_active) else tr(R.string.sv_inactive),
                                        color = if (space.isActive) Color(0xFF4ADE80) else Color(0xFFF87171),
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold,
                                        softWrap = false,
                                        maxLines = 1
                                    )
                                }
                                FitText(
                                    text = tr(R.string.sv_spirit_policies_grants, spiritCount, grantCount),
                                    color = currentTheme().mutedText,
                                    fontSize = 12.sp,
                                    softWrap = false,
                                    maxLines = 1
                                )
                            } else {
                                Text(text = space.name, color = Color.Gray, fontSize = 14.sp)
                                Text(
                                    text = statusText,
                                    color = if (space.isActive) Color(0xFF4ADE80) else Color(0xFFF87171),
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                        TextButton(onClick = { assignDialogSpaceIndex = index }, contentPadding = PaddingValues(horizontal = 8.dp)) {
                            FitText(stringResource(R.string.assign_content), color = Color(0xFFF97316), maxLines = 1, softWrap = false)
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            Button(
                onClick = {
                    newSpaceName = ""
                    showNewSpaceDialog = true
                },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF2A2A35),
                    contentColor = Color.White
                ),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(text = stringResource(R.string.new_space), color = Color(0xFFF97316), fontWeight = FontWeight.Bold)
            }
        }
        InfoCard(stringResource(R.string.lbl_installed_modules)) {
            val currentModules = modules
            if (currentModules == null) {
                StatusRow(stringResource(R.string.lbl_modules), tr(R.string.loading), true)
            } else if (currentModules.isEmpty()) {
                StatusRow(stringResource(R.string.lbl_modules), tr(R.string.no_modules_found_or_not_rooted), false)
            } else {
                currentModules.forEach { (name, isEnabled) ->
                    Column(modifier = Modifier.fillMaxWidth()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                coroutineScope.launch {
                                    if (name in sovereignEngineModuleIds) {
                                        val ok = withContext(Dispatchers.IO) { ModuleEngine.setEnabled(name, !isEnabled) }
                                        if (ok) {
                                            android.widget.Toast.makeText(context, context.getString(if (isEnabled) R.string.fmt_mod_disabled_reboot else R.string.fmt_mod_enabled_reboot, name), android.widget.Toast.LENGTH_SHORT).show()
                                        } else {
                                            android.widget.Toast.makeText(context, context.getString(if (isEnabled) R.string.fmt_couldnt_disable else R.string.fmt_couldnt_enable, name), android.widget.Toast.LENGTH_SHORT).show()
                                        }
                                    } else if (isEnabled) {
                                        val disRes = RootShell.execute("touch /data/adb/modules/$name/disable")
                                        if (disRes.startsWith("Error")) {
                                            android.widget.Toast.makeText(context, context.getString(R.string.fmt_couldnt_disable, name), android.widget.Toast.LENGTH_SHORT).show()
                                        } else {
                                            android.widget.Toast.makeText(context, context.getString(R.string.fmt_mod_disabled_reboot, name), android.widget.Toast.LENGTH_SHORT).show()
                                        }
                                    } else {
                                        val enRes = RootShell.execute("rm /data/adb/modules/$name/disable")
                                        if (enRes.startsWith("Error")) {
                                            android.widget.Toast.makeText(context, context.getString(R.string.fmt_couldnt_enable, name), android.widget.Toast.LENGTH_SHORT).show()
                                        } else {
                                            android.widget.Toast.makeText(context, context.getString(R.string.fmt_mod_enabled_reboot, name), android.widget.Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                    modules = getInstalledModules()
                                }
                            }
                    ) {
                        StatusRow(name, if (isEnabled) "ON" else "OFF", isEnabled)
                    }
                    val webUi = webUis[name].takeIf { isEnabled }
                    val hasCode = name in sovereignEngineModuleIds
                    if (webUi != null || hasCode) {
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End
                        ) {
                            if (webUi != null) {
                                TextButton(
                                    onClick = { context.startActivity(WebUiActivity.intent(context, name, name, webUi)) },
                                    contentPadding = PaddingValues(horizontal = 8.dp)
                                ) {
                                    Text(stringResource(R.string.webui_open), color = Color(0xFFF97316), fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                }
                            }
                            if (hasCode) {
                                TextButton(
                                    onClick = { codeViewerModuleId = name },
                                    contentPadding = PaddingValues(horizontal = 8.dp)
                                ) {
                                    Text(stringResource(R.string.view_code), color = Color(0xFFF97316), fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                    }
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text(text = stringResource(R.string.changes_take_effect_after_reboot), color = Color.Gray, fontSize = 12.sp)
        }
        codeViewerModuleId?.let { mid ->
            ModuleCodeViewerDialog(
                source = ModuleCodeSource.Installed(mid),
                onDismiss = { codeViewerModuleId = null }
            )
        }
        InfoCard(stringResource(R.string.lbl_module_store)) {
            StatusRow(stringResource(R.string.lbl_source), tr(R.string.sv_sovereign_repo_github), true)
            StatusRow(stringResource(R.string.lbl_webui_support), tr(R.string.yes), true)
            Spacer(modifier = Modifier.height(8.dp))
            ModuleStoreContent(onInstalled = { coroutineScope.launch { modules = getInstalledModules() } })
        }
        InfoCard(stringResource(R.string.lbl_root_app_store)) {
            var remoteApps by remember { mutableStateOf<List<RemoteRootApp>>(emptyList()) }
            var storeEntries by remember { mutableStateOf<List<RootAppStoreEntryUi>>(emptyList()) }
            var isLoadingStore by remember { mutableStateOf(true) }

            val loadStore: () -> Unit = {
                isLoadingStore = true
                coroutineScope.launch {
                    val apps = RootAppRepositoryClient.fetchApps()
                    remoteApps = apps
                    storeEntries = apps.map { app ->
                        val installedVer = RootAppInstaller.installedVersionName(context, app.packageName)
                        app.toUiEntry(installedVer)
                    }
                    isLoadingStore = false
                }
            }

            LaunchedEffect(Unit) {
                loadStore()
            }

            if (isLoadingStore) {
                Text(stringResource(R.string.loading_catalog_2), color = Color.Gray, fontSize = 14.sp)
            } else if (storeEntries.isEmpty()) {
                Text(stringResource(R.string.could_not_load_the_catalog_check_your_connection), color = Color(0xFF9A97A3), fontSize = 14.sp)
                Spacer(modifier = Modifier.height(8.dp))
                Button(onClick = loadStore) { Text(stringResource(R.string.retry)) }
            } else {
                RootAppStoreContent(
                    accent = sovereignAccent,
                    entries = storeEntries,
                    onInstallClick = { uiEntry ->
                        val app = remoteApps.find { it.packageName == uiEntry.packageName }
                        if (app != null) {
                            coroutineScope.launch {
                                val msg = RootAppInstaller.installVerified(context, app)
                                Toast.makeText(context, msg.message, Toast.LENGTH_SHORT).show()

                                loadStore()
                            }
                        }
                    },
                    onOpenSourceClick = { uiEntry ->
                        val app = remoteApps.find { it.packageName == uiEntry.packageName }
                        val url = app?.sourceUrl ?: uiEntry.packageName
                        try {
                            val intent = Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url))
                            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            context.startActivity(intent)
                        } catch (e: Exception) {
                            Toast.makeText(context, context.getString(R.string.cannot_open_url), Toast.LENGTH_SHORT).show()
                        }
                    },
                    onOpenPlayClick = { uiEntry ->
                        val app = remoteApps.find { it.packageName == uiEntry.packageName }
                        val url = app?.sourceUrl ?: "https://play.google.com/store/apps/details?id=${uiEntry.packageName}"
                        try {
                            val intent = Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url))
                            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            context.startActivity(intent)
                        } catch (e: Exception) {
                            Toast.makeText(context, context.getString(R.string.cannot_open_play_store_link), Toast.LENGTH_SHORT).show()
                        }
                    },
                    onRefreshClick = {
                        loadStore()
                    }
                )
            }
        }
        InfoCard(stringResource(R.string.lbl_conflict_check)) {
            StatusRow(stringResource(R.string.lbl_conflicts), "None", true)
        }
    }

    if (showNewSpaceDialog) {
        AlertDialog(
            onDismissRequest = { showNewSpaceDialog = false },
            title = { Text(tr(R.string.auto_add_virtual_space, if (selectedManager == SpaceManager.ROOT) "Root" else "Shizuku"), color = Color.White) },
            text = {
                Column {
                    Text(stringResource(R.string.enter_name_for_the_new_space), color = Color.Gray)
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = newSpaceName,
                        onValueChange = { newSpaceName = it },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Color(0xFFF97316),
                            unfocusedBorderColor = Color.Gray,
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White
                        )
                    )
                }
            },
            containerColor = currentTheme().cardFill,
            confirmButton = {
                TextButton(
                    onClick = {
                        if (newSpaceName.isNotBlank()) {
                            val trimmedName = newSpaceName.trim()
                            coroutineScope.launch {
                                if (selectedManager == SpaceManager.ROOT) {
                                    val suPol = fetchCurrentSuPolicies()
                                    val updated = rootSpaces.toMutableList()
                                    updated.add(VirtualSpace(trimmedName, false, suPolicies = suPol))
                                    rootSpaces = updated
                                    saveRootVirtualSpaces(context, updated)
                                } else {
                                    val spiritPol = fetchCurrentSpiritPolicies(context)
                                    val grants = fetchLiveShizukuGrants(context)
                                    val updated = shizukuSpaces.toMutableList()
                                    updated.add(VirtualSpace(trimmedName, false, spiritPolicies = spiritPol, shizukuGrants = grants))
                                    shizukuSpaces = updated
                                    saveShizukuVirtualSpaces(context, updated)
                                }
                            }
                        }
                        showNewSpaceDialog = false
                    }
                ) {
                    Text(stringResource(R.string.add), color = Color(0xFFF97316), fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showNewSpaceDialog = false }
                ) {
                    Text(stringResource(R.string.cancel), color = Color.Gray)
                }
            }
        )
    }

    if (assignDialogSpaceIndex != null) {
        val index = assignDialogSpaceIndex!!
        if (selectedManager == SpaceManager.ROOT && index in rootSpaces.indices) {
            val space = rootSpaces[index]
            AlertDialog(
                onDismissRequest = { assignDialogSpaceIndex = null },
                title = { Text(stringResource(R.string.fmt_assign_content_root, space.name), color = Color.White) },
                text = {
                    val currentModules = modules
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(280.dp)
                            .verticalScroll(rememberScrollState())
                    ) {
                        Button(
                            onClick = {
                                coroutineScope.launch {
                                    val suPol = fetchCurrentSuPolicies()
                                    val updated = rootSpaces.toMutableList()
                                    updated[index] = space.copy(suPolicies = suPol)
                                    rootSpaces = updated
                                    saveRootVirtualSpaces(context, updated)
                                    Toast.makeText(context, context.getString(R.string.fmt_captured_su, suPol.size), Toast.LENGTH_SHORT).show()
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF374151))
                        ) {
                            Text(stringResource(R.string.fmt_snapshot_su_policies, space.suPolicies.size), color = Color.White, fontSize = 12.sp)
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(stringResource(R.string.modules), color = Color.Gray, fontSize = 12.sp)
                        if (currentModules == null || currentModules.isEmpty()) {
                            Text(stringResource(R.string.no_installed_modules_found), color = Color.Gray)
                        } else {
                            currentModules.forEach { (modId, _) ->
                                val isPinned = modId == "sovereign-core" || modId == "sovereign-battery-guardian"
                                val isAssigned = isPinned || space.moduleIds.contains(modId)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable(enabled = !isPinned) {
                                            val newModuleIds = if (isAssigned) {
                                                space.moduleIds - modId
                                            } else {
                                                (space.moduleIds + modId).distinct()
                                            }
                                            val updated = rootSpaces.toMutableList()
                                            updated[index] = space.copy(moduleIds = newModuleIds, moduleCount = newModuleIds.size)
                                            rootSpaces = updated
                                            saveRootVirtualSpaces(context, updated)
                                        }
                                        .padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Checkbox(
                                        checked = isAssigned,
                                        onCheckedChange = { checked ->
                                            if (!isPinned) {
                                                val newModuleIds = if (checked) {
                                                    (space.moduleIds + modId).distinct()
                                                } else {
                                                    space.moduleIds - modId
                                                }
                                                val updated = rootSpaces.toMutableList()
                                                updated[index] = space.copy(moduleIds = newModuleIds, moduleCount = newModuleIds.size)
                                                rootSpaces = updated
                                                saveRootVirtualSpaces(context, updated)
                                            }
                                        },
                                        enabled = !isPinned,
                                        colors = CheckboxDefaults.colors(checkedColor = Color(0xFFF97316))
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = modId + if (isPinned) (" " + tr(R.string.auto_pinned)) else "",
                                        color = Color(0xFFD1D5DB),
                                        fontSize = 14.sp
                                    )
                                }
                            }
                        }
                    }
                },
                containerColor = currentTheme().cardFill,
                confirmButton = {
                    TextButton(onClick = { assignDialogSpaceIndex = null }) {
                        Text(stringResource(R.string.done), color = Color(0xFFF97316), fontWeight = FontWeight.Bold)
                    }
                }
            )
        } else if (selectedManager == SpaceManager.SHIZUKU && index in shizukuSpaces.indices) {
            val space = shizukuSpaces[index]
            AlertDialog(
                onDismissRequest = { assignDialogSpaceIndex = null },
                title = { Text(stringResource(R.string.fmt_assign_content_shizuku, space.name), color = Color.White) },
                text = {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(280.dp)
                            .verticalScroll(rememberScrollState())
                    ) {
                        Button(
                            onClick = {
                                coroutineScope.launch {
                                    val spiritPol = fetchCurrentSpiritPolicies(context)
                                    val grants = fetchLiveShizukuGrants(context)
                                    val updated = shizukuSpaces.toMutableList()
                                    updated[index] = space.copy(spiritPolicies = spiritPol, shizukuGrants = grants)
                                    shizukuSpaces = updated
                                    saveShizukuVirtualSpaces(context, updated)
                                    Toast.makeText(context, context.getString(R.string.fmt_captured_spirit, spiritPol.size, grants.size), Toast.LENGTH_SHORT).show()
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF374151))
                        ) {
                            Text(stringResource(R.string.snapshot_spirit_policies_grants), color = Color.White, fontSize = 12.sp)
                        }
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(stringResource(R.string.fmt_spirit_policies_n, space.spiritPolicies.size), color = Color.Gray, fontSize = 12.sp)
                        if (space.spiritPolicies.isEmpty()) {
                            Text(stringResource(R.string.no_policies_saved_yet_tap_snapshot_to_capture), color = Color.Gray, fontSize = 12.sp)
                        } else {
                            space.spiritPolicies.forEach { (pkg, pol) ->
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(pkg, color = Color.White, fontSize = 12.sp, modifier = Modifier.weight(1f))
                                    Text(pol.uppercase(), color = Color(0xFF4ADE80), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(stringResource(R.string.fmt_granted_packages_n, space.shizukuGrants.size), color = Color.Gray, fontSize = 12.sp)
                        if (space.shizukuGrants.isEmpty()) {
                            Text(stringResource(R.string.no_grant_snapshot_recorded), color = Color.Gray, fontSize = 12.sp)
                        } else {
                            space.shizukuGrants.forEach { pkg ->
                                Text("• $pkg", color = Color(0xFFA78BFA), fontSize = 12.sp)
                            }
                        }
                    }
                },
                containerColor = currentTheme().cardFill,
                confirmButton = {
                    TextButton(onClick = { assignDialogSpaceIndex = null }) {
                        Text(stringResource(R.string.done), color = Color(0xFFF97316), fontWeight = FontWeight.Bold)
                    }
                }
            )
        }
    }

    if (showRebootPromptDialog) {
        AlertDialog(
            onDismissRequest = { showRebootPromptDialog = false },
            title = { Text(stringResource(R.string.space_applied), color = Color.White) },
            text = { Text(stringResource(R.string.reboot_to_take_effect), color = Color.Gray) },
            containerColor = currentTheme().cardFill,
            confirmButton = {
                TextButton(
                    onClick = {
                        showRebootPromptDialog = false
                        coroutineScope.launch {
                            RootShell.execute("reboot")
                        }
                    }
                ) {
                    Text(stringResource(R.string.reboot_now), color = Color(0xFFF97316), fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showRebootPromptDialog = false }
                ) {
                    Text(stringResource(R.string.cancel), color = Color.Gray)
                }
            }
        )
    }
}

@Composable
fun SovereignSuperuser() {
    var backupStatus by remember { mutableStateOf(tr(R.string.checking)) }
    var backupGood by remember { mutableStateOf(false) }
    var showUnrootDialog by remember { mutableStateOf(false) }
    var showRestoreDialog by remember { mutableStateOf(false) }
    var showRebootDialog by remember { mutableStateOf(false) }
    var unrootStatusMessage by remember { mutableStateOf<String?>(null) }
    var unrootGood by remember { mutableStateOf(true) }
    var backupSavedStatus by remember { mutableStateOf<String?>(null) }
    var backupSavedGood by remember { mutableStateOf(true) }
    var patchedBackupStatus by remember { mutableStateOf("Not Found") }
    var patchedBackupGood by remember { mutableStateOf(false) }
    var restoreStatusMessage by remember { mutableStateOf<String?>(null) }
    var restoreGood by remember { mutableStateOf(true) }

    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE) }

    var liveGrants by remember { mutableStateOf<List<SovereignSu.Grant>?>(null) }
    var liveHistory by remember { mutableStateOf<List<SovereignSu.GrantEvent>?>(null) }
    var isLoading by remember { mutableStateOf(true) }
    var grantBackend by remember { mutableStateOf(GrantSource.Backend.NONE) }
    var showAppList by remember { mutableStateOf(false) }
    var showDenyList by remember { mutableStateOf(false) }
    var showProfiles by remember { mutableStateOf(false) }

    val refreshData = {
        isLoading = true
        coroutineScope.launch(Dispatchers.IO) {
            try {
                // Throne backend, resolved once: Sovereign's own daemon first,
                // else the forked Magisk engine's policy db (Tier 2, read through
                // the foreign-root lane).
                val be = GrantSource.backend()
                if (be == GrantSource.Backend.NONE) {
                    withContext(Dispatchers.Main) {
                        grantBackend = be
                        liveGrants = null
                        liveHistory = null
                        isLoading = false
                    }
                } else {
                    val g = GrantSource.listGrants(context, be)
                    val h = GrantSource.grantHistory(be)
                    withContext(Dispatchers.Main) {
                        grantBackend = be
                        liveGrants = g
                        liveHistory = h
                        isLoading = false
                        // On the Magisk engine, wire up auto-grant-by-notification:
                        // make the engine notify us when an app asks for root so we
                        // can offer a one-tap Grant (the engine has no live prompt).
                        if (be == GrantSource.Backend.MAGISK || be == GrantSource.Backend.KERNEL) SuAccess.ensureSetup(context)
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    grantBackend = GrantSource.Backend.NONE
                    liveGrants = null
                    liveHistory = null
                    isLoading = false
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        val res = RootShell.execute("ls -d /data/magisk_backup_*")
        if (res.isNotBlank() && !res.startsWith("Error") && !res.contains("No such file")) {
            backupStatus = tr(R.string.sv_found)
            backupGood = true
        } else {
            backupStatus = tr(R.string.sv_not_found_2)
            backupGood = false
        }

        val hasInit = RootShell.execute("test -s /sdcard/Sovereign/backups/patched_init_boot.img && echo yes").contains("yes")
        val hasBoot = RootShell.execute("test -s /sdcard/Sovereign/backups/patched_boot.img && echo yes").contains("yes")
        if (hasInit || hasBoot) {
            patchedBackupStatus = tr(R.string.sv_found)
            patchedBackupGood = true
        } else {
            patchedBackupStatus = tr(R.string.sv_not_found_2)
            patchedBackupGood = false
        }

        refreshData()
    }

    var showPatchScreen by remember { mutableStateOf(false) }
    if (showPatchScreen) {
        androidx.activity.compose.BackHandler { showPatchScreen = false }
        BootPatchScreen(onBack = { showPatchScreen = false })
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Transparent)
            .padding(16.dp)
            .verticalScroll(rememberTabScroll("throne")),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        TabHeader("👑", "THRONE", tr(R.string.sv_rule_your_phone))
        RescueRecoveryCard()   // first: only there when something needs turning back on
        RootDoctorCard(onPatch = { showPatchScreen = true })
        RootProfilesCard()

        val grants = liveGrants
        val history = liveHistory

        InfoCard(if (grants != null) tr(R.string.auto_throne_granted, grants.size) else tr(R.string.nav_throne)) {
            if (isLoading && grants == null) {
                Text(stringResource(R.string.loading), color = Color.Gray, fontSize = 14.sp)
            } else if (grants == null) {
                Text(stringResource(R.string.needs_root_no_root_backend_is_active), color = Color.Red, fontSize = 14.sp)
            } else if (grants.isEmpty()) {
                Text(stringResource(R.string.no_apps_have_been_granted_root), color = Color.Gray, fontSize = 14.sp)
            } else {
                val pm = context.packageManager
                grants.forEach { grant ->
                    val pkg = grant.packages.firstOrNull() ?: "unknown"
                    val label = try {
                        val ai = pm.getApplicationInfo(pkg, 0)
                        pm.getApplicationLabel(ai).toString()
                    } catch(e: Exception) { pkg }

                    val sdf = java.text.SimpleDateFormat("MMM dd, yyyy HH:mm", java.util.Locale.getDefault())
                    val dateStr = if (grant.grantedAt > 0) sdf.format(java.util.Date(grant.grantedAt * 1000)) else null

                    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(text = label, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                            Text(text = pkg, color = Color.Gray, fontSize = 12.sp)
                            Text(text = if (dateStr != null) tr(R.string.auto_granted, dateStr) else tr(R.string.auto_root_access_granted), color = Color.Gray, fontSize = 12.sp)
                            if (grant.uses > 0) Text(text = stringResource(R.string.fmt_used_n_times, grant.uses), color = Color.Gray, fontSize = 12.sp)
                        }
                        Button(
                            onClick = {
                                coroutineScope.launch(Dispatchers.IO) {
                                    GrantSource.revoke(grant.uid, grantBackend)
                                    withContext(Dispatchers.Main) {
                                        refreshData()
                                    }
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEF4444))
                        ) {
                            Text(stringResource(R.string.revoke), fontWeight = FontWeight.Bold, color = Color.White)
                        }
                    }
                }
            }
        }

        // App list: proactive grant/deny for any installed app. The Magisk
        // engine has no live su-request prompt yet (that stays Tier 3, and
        // GrantPromptActivity is kept for it), so this is how a new app gets
        // root on the Magisk backend — write an Allow policy and magiskd honors
        // it on that app's next request. Gated to the Magisk backend, which is
        // the one that supports writing policies here.
        if (grantBackend == GrantSource.Backend.MAGISK || grantBackend == GrantSource.Backend.KERNEL) {
            InfoCard(stringResource(R.string.lbl_app_list)) {
                Text(
                    stringResource(R.string.grant_or_deny_root_for_any_installed_app_a_chang),
                    color = Color.Gray, fontSize = 13.sp
                )
                Spacer(modifier = Modifier.height(10.dp))
                Button(
                    onClick = { showAppList = true },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFF97316))
                ) {
                    Text(stringResource(R.string.open_app_list), fontWeight = FontWeight.Bold, color = Color.White)
                }
            }

            // DenyList: hide root from chosen apps (banking/payment apps that
            // refuse to run rooted). Root is visible to every app now that su
            // is on PATH, so this is the counterpart to the app list above.
            // Magisk-engine only: on the kernel method an app that isn't allowed
            // can't see su at all, so there is nothing to hide.
            if (grantBackend == GrantSource.Backend.MAGISK) InfoCard(stringResource(R.string.denylist_card_title)) {
                Text(stringResource(R.string.denylist_card_desc), color = Color.Gray, fontSize = 13.sp)
                Spacer(modifier = Modifier.height(10.dp))
                Button(
                    onClick = { showDenyList = true },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFF97316))
                ) {
                    Text(stringResource(R.string.denylist_open), fontWeight = FontWeight.Bold, color = Color.White)
                }
            }

            // Root Profiles: a saved preset of the per-app settings this engine
            // enforces (grant, timeout, hide, prompt), applied to many apps at
            // once — KernelSU's App Profile idea on the levers Magisk has. Also
            // holds the read-only "who has root right now" inspector. Magisk only.
            if (grantBackend == GrantSource.Backend.MAGISK) InfoCard(stringResource(R.string.auto_rp_card_title)) {
                Text(stringResource(R.string.auto_rp_card_desc), color = Color.Gray, fontSize = 13.sp)
                Spacer(modifier = Modifier.height(10.dp))
                Button(
                    onClick = { showProfiles = true },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFF97316))
                ) {
                    Text(stringResource(R.string.auto_rp_open), fontWeight = FontWeight.Bold, color = Color.White)
                }
            }

            AdbRootCard(backend = grantBackend)
        }

        if (showDenyList) {
            DenyListDialog(onDismiss = { showDenyList = false })
        }

        if (showProfiles) {
            RootProfilesDialog(onDismiss = {
                showProfiles = false
                refreshData()
            })
        }

        if (showAppList) {
            RootAppListDialog(
                backend = grantBackend,
                onDismiss = {
                    showAppList = false
                    refreshData()
                }
            )
        }

        InfoCard(stringResource(R.string.lbl_recent_requests)) {
            if (isLoading && history == null) {
                Text(stringResource(R.string.loading), color = Color.Gray, fontSize = 14.sp)
            } else if (history == null) {
                Text(stringResource(R.string.needs_root_no_root_backend_is_active), color = Color.Red, fontSize = 14.sp)
            } else if (history.isEmpty()) {
                Text(stringResource(R.string.no_recent_requests), color = Color.Gray, fontSize = 14.sp)
            } else {
                val pm = context.packageManager
                history.take(20).forEach { evt ->
                    val label = try {
                        val ai = pm.getApplicationInfo(evt.packageName, 0)
                        pm.getApplicationLabel(ai).toString()
                    } catch(e: Exception) { evt.packageName }

                    val now = System.currentTimeMillis() / 1000
                    val diff = now - evt.ts
                    val relTime = when {
                        diff < 60 -> tr(R.string.auto_s_ago, diff)
                        diff < 3600 -> tr(R.string.auto_m_ago, diff/60)
                        diff < 86400 -> tr(R.string.auto_h_ago, diff/3600)
                        else -> tr(R.string.auto_d_ago, diff/86400)
                    }

                    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                            Text(text = label, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                            val vColor = when(evt.verdict) {
                                "once", "always" -> Color(0xFF4ADE80)
                                else -> Color(0xFFEF4444)
                            }
                            Text(text = evt.verdict, color = vColor, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                        Text(text = evt.argv.joinToString(" "), color = Color.Gray, fontSize = 12.sp, fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(text = relTime, color = Color.Gray, fontSize = 10.sp)
                    }
                }
            }
        }
        GrantLedgerCard()
        DenialExplainerCard()
        InfoCard(stringResource(R.string.lbl_root_settings)) {
            StatusRow(stringResource(R.string.lbl_auto_response), tr(R.string.ask), true)
            StatusRow(stringResource(R.string.lbl_request_timeout), "60s", true)
        }
        // Boot Slot (founder addition, 2026-11-25): the Throne is where root
        // lives, so the slot switch lives here. Reading the current slot
        // works on any tier; SWITCHING is root-only by Android's design -
        // the button wakes up only when a real root answers as uid=0: the
        // daemon itself, or (on a Magisk root, Sovereign's own engine included)
        // that root's su. The switch runs through that same root, never the
        // shell lane, and refuses a target slot bootctl doesn't call bootable.
        var throneSlot by remember { mutableStateOf<String?>(null) }
        var throneRooted by remember { mutableStateOf(false) }
        var throneDaemonRoot by remember { mutableStateOf(false) }
        var slotSwitchNote by remember { mutableStateOf<String?>(null) }
        var slotSwitchGood by remember { mutableStateOf(false) }
        var showSlotSwitchDialog by remember { mutableStateOf(false) }
        // Result of the pre-switch check of the other slot (null = not checked yet).
        var slotCheck by remember { mutableStateOf<SlotCheck?>(null) }
        var slotCheckBusy by remember { mutableStateOf(false) }
        var showSlotPatchDialog by remember { mutableStateOf(false) }
        var slotPatchBusy by remember { mutableStateOf(false) }
        var slotPatchNote by remember { mutableStateOf<String?>(null) }
        var slotPatchGood by remember { mutableStateOf(false) }
        val throneWirelessStatus by WirelessDebuggingManager.status.collectAsState()
        LaunchedEffect(Unit) {
            val idRes = withContext(Dispatchers.IO) { SovereignSu.execShell("id") }
            throneDaemonRoot = idRes.daemonError == null && idRes.stdoutText.contains("uid=0")
            throneRooted = throneDaemonRoot || ForeignRoot.isRooted()
            // Same arming as Settings: if this tab is the first one opened
            // after launch, start the lane so the slot label can read.
            val paired = context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE)
                .getBoolean("shizuku_wireless_paired", false)
            if (paired && throneWirelessStatus != WirelessStatus.Connected) {
                WirelessDebuggingManager.startConnectDiscovery(context, coroutineScope) {}
            }
            val suffix = RootShell.execute("getprop ro.boot.slot_suffix").trim()
            throneSlot = when (suffix) {
                "_a" -> "A"
                "_b" -> "B"
                else -> null
            }
        }
        // If the lane connects after this card first composes, read then.
        LaunchedEffect(throneWirelessStatus) {
            if (throneSlot == null && throneWirelessStatus == WirelessStatus.Connected) {
                val suffix = RootShell.execute("getprop ro.boot.slot_suffix").trim()
                throneSlot = when (suffix) {
                    "_a" -> "A"
                    "_b" -> "B"
                    else -> null
                }
            }
        }
        InfoCard(stringResource(R.string.lbl_boot_slot)) {
            if (throneSlot != null) {
                StatusRow(stringResource(R.string.lbl_current_slot), throneSlot!!, true)
            } else {
                StatusRow(stringResource(R.string.lbl_current_slot), "\u2014", false)
            }
            Spacer(modifier = Modifier.height(8.dp))
            if (throneRooted && throneSlot != null) {
                val otherSlot = if (throneSlot == "A") "B" else "A"
                Button(
                    onClick = {
                        if (slotCheckBusy) return@Button
                        slotCheckBusy = true
                        coroutineScope.launch {
                            slotCheck = checkSlotBeforeSwitch(context, throneDaemonRoot, otherSlot)
                            slotCheckBusy = false
                            showSlotSwitchDialog = true
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFF2A2A35),
                        contentColor = Color.White
                    ),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text(
                        text = if (slotCheckBusy) stringResource(R.string.slotchk_checking, otherSlot)
                        else stringResource(R.string.fmt_switch_to_slot, otherSlot),
                        fontWeight = FontWeight.Bold, color = Color(0xFFF97316)
                    )
                }
            } else {
                Button(
                    onClick = {},
                    enabled = false,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFF2A2A35),
                        disabledContainerColor = Color(0xFF2A2A35),
                        contentColor = Color.White,
                        disabledContentColor = Color.Gray
                    ),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text(text = stringResource(R.string.switch_slot_root_only), fontWeight = FontWeight.Bold)
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.switching_the_active_slot_needs_root_android_won),
                    color = Color.Gray,
                    fontSize = 12.sp
                )
            }
            if (slotSwitchNote != null) {
                Spacer(modifier = Modifier.height(8.dp))
                StatusRow(stringResource(R.string.lbl_last_switch), slotSwitchNote!!, slotSwitchGood)
            }
            if (slotSwitchGood && throneSlot != null) {
                Spacer(modifier = Modifier.height(8.dp))
                Button(
                    onClick = {
                        coroutineScope.launch {
                            slotRootExec(throneDaemonRoot, "reboot")
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFFDC2626),
                        contentColor = Color.White
                    ),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text(text = tr(R.string.ms_reboot_into_slot, if (throneSlot == "A") "B" else "A"), fontWeight = FontWeight.Bold)
                }
            }
        }
        InfoCard(stringResource(R.string.lbl_ota_survival)) {
            StatusRow(stringResource(R.string.lbl_assistant), if (throneRooted) tr(R.string.sv_ready) else tr(R.string.sv_waiting_for_root), throneRooted)
            if (throneSlot != null) {
                StatusRow(stringResource(R.string.lbl_current_slot), throneSlot!!, true)
                StatusRow(stringResource(R.string.lbl_update_lands_on), if (throneSlot == "A") "Slot B" else "Slot A", true)
            } else {
                StatusRow(stringResource(R.string.lbl_current_slot), "\u2014", false)
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.how_sovereign_keeps_root_across_a_google_update),
                color = currentTheme().bodyText,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.s_1_the_update_downloads_onto_the_inactive_slot),
                color = Color.Gray,
                fontSize = 12.sp
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.safety_rule_sovereign_only_ever_writes_the_slot),
                color = Color.Gray,
                fontSize = 12.sp
            )
            Spacer(modifier = Modifier.height(8.dp))
            val patchTarget = if (throneSlot == "A") "B" else "A"
            Button(
                onClick = { showSlotPatchDialog = true },
                enabled = throneRooted && throneSlot != null && !slotPatchBusy,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF2A2A35),
                    disabledContainerColor = Color(0xFF2A2A35),
                    contentColor = Color(0xFFF97316),
                    disabledContentColor = Color.Gray
                ),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(
                    text = if (slotPatchBusy) stringResource(R.string.slot_patch_busy, patchTarget)
                    else stringResource(R.string.patch_inactive_slot_root_only),
                    fontWeight = FontWeight.Bold
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            val note = slotPatchNote
            Text(
                text = note ?: if (throneRooted) stringResource(R.string.slot_patch_ready_hint) else tr(R.string.sv_on_a_stock_phone_there_is),
                color = if (note == null) Color.Gray else if (slotPatchGood) Color(0xFF4ADE80) else Color(0xFFF87171),
                fontSize = 12.sp
            )
        }
        if (showSlotPatchDialog && throneSlot != null) {
            val patchTarget = if (throneSlot == "A") "B" else "A"
            ConfirmActionDialog(
                title = stringResource(R.string.slot_patch_confirm_title, patchTarget),
                message = stringResource(R.string.slot_patch_confirm_msg, patchTarget),
                confirmText = stringResource(R.string.slot_patch_confirm_ok),
                dismissText = stringResource(R.string.cancel),
                onConfirm = {
                    showSlotPatchDialog = false
                    slotPatchBusy = true
                    slotPatchNote = null
                    coroutineScope.launch {
                        val (ok, msg) = patchInactiveSlot(context, throneDaemonRoot, patchTarget)
                        slotPatchGood = ok
                        slotPatchNote = msg
                        slotPatchBusy = false
                    }
                },
                onDismiss = { showSlotPatchDialog = false }
            )
        }
        val blockedReason = slotCheck?.blocked
        if (showSlotSwitchDialog && throneSlot != null && blockedReason != null) {
            val otherSlot = if (throneSlot == "A") "B" else "A"
            AlertDialog(
                onDismissRequest = { showSlotSwitchDialog = false },
                title = {
                    Text(text = stringResource(R.string.slotchk_cant_title, otherSlot), color = Color.White, fontWeight = FontWeight.Bold)
                },
                text = { Text(text = blockedReason, color = Color.Gray, fontSize = 14.sp) },
                containerColor = currentTheme().cardFill,
                confirmButton = {
                    Button(
                        onClick = { showSlotSwitchDialog = false },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A35), contentColor = Color.White)
                    ) { Text(stringResource(R.string.got_it)) }
                }
            )
        } else if (showSlotSwitchDialog && throneSlot != null) {
            val otherSlot = if (throneSlot == "A") "B" else "A"
            AlertDialog(
                onDismissRequest = { showSlotSwitchDialog = false },
                title = {
                    Text(text = stringResource(R.string.fmt_switch_to_slot_q, otherSlot), color = Color.White, fontWeight = FontWeight.Bold)
                },
                text = {
                    Column {
                        slotCheck?.warning?.let { w ->
                            Text(text = w, color = Color(0xFFF97316), fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            Spacer(modifier = Modifier.height(8.dp))
                        }
                        Text(
                            text = stringResource(R.string.slotchk_explain, otherSlot, throneSlot!!.lowercase()),
                            color = Color.Gray,
                            fontSize = 14.sp
                        )
                    }
                },
                containerColor = currentTheme().cardFill,
                confirmButton = {
                    Button(
                        onClick = {
                            showSlotSwitchDialog = false
                            coroutineScope.launch {
                                val targetIdx = if (otherSlot == "A") 0 else 1
                                // bootctl through whichever root rules: (reached, exit, output).
                                suspend fun bootctl(args: String) = slotRootExec(throneDaemonRoot, "bootctl $args")
                                // Never point the bootloader at a slot it won't call bootable.
                                val bootable = bootctl("is-slot-bootable $targetIdx")
                                if (!bootable.first) {
                                    slotSwitchNote = tr(R.string.ms_failed_root_unreachable)
                                    slotSwitchGood = false
                                    return@launch
                                }
                                if (!bootctlSaysBootable(bootable)) {
                                    slotSwitchNote = tr(R.string.sv_not_switched_slot_isn_t_marked, otherSlot)
                                    slotSwitchGood = false
                                    return@launch
                                }
                                val setRes = bootctl("set-active-boot-slot $targetIdx")
                                if (!setRes.first) {
                                    slotSwitchNote = tr(R.string.ms_failed_root_unreachable)
                                    slotSwitchGood = false
                                } else {
                                    val verify = bootctl("get-active-boot-slot")
                                    val activeIdx = verify.third.trim().lineSequence().firstOrNull()?.trim()?.toIntOrNull()
                                    if (verify.first && activeIdx == targetIdx) {
                                        slotSwitchNote = tr(R.string.sv_slot_set_boots_next, otherSlot)
                                        slotSwitchGood = true
                                    } else {
                                        val err = setRes.third.trim()
                                        slotSwitchNote = if (err.isNotBlank()) tr(R.string.ms_failed_reason, err) else tr(R.string.ms_failed_switch_not_verified)
                                        slotSwitchGood = false
                                    }
                                }
                            }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFFDC2626),
                            contentColor = Color.White
                        )
                    ) {
                        Text(stringResource(R.string.str_switch), fontWeight = FontWeight.Bold)
                    }
                },
                dismissButton = {
                    Button(
                        onClick = { showSlotSwitchDialog = false },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF2A2A35),
                            contentColor = Color.White
                        )
                    ) {
                        Text(stringResource(R.string.cancel))
                    }
                }
            )
        }
        ThroneRoadmapCard()
        ZygiskCard()
        PowerMenuCard()
        InfoCard(stringResource(R.string.lbl_unroot)) {
            StatusRow(stringResource(R.string.lbl_check_backup), backupStatus, backupGood)
            StatusRow(stringResource(R.string.lbl_patched_backup), patchedBackupStatus, patchedBackupGood)
            if (backupSavedStatus != null) {
                Spacer(modifier = Modifier.height(4.dp))
                StatusRow(stringResource(R.string.lbl_backup), backupSavedStatus!!, backupSavedGood)
            }
            Spacer(modifier = Modifier.height(8.dp))
            Button(
                onClick = {
                    coroutineScope.launch {
                        RootShell.execute("mkdir -p /sdcard/Sovereign/backups")
                        val res1 = RootShell.execute("dd if=/dev/block/by-name/init_boot$(getprop ro.boot.slot_suffix) of=/sdcard/Sovereign/backups/patched_init_boot.img bs=4096")
                        val res2 = RootShell.execute("dd if=/dev/block/by-name/boot$(getprop ro.boot.slot_suffix) of=/sdcard/Sovereign/backups/patched_boot.img bs=4096")
                        val res3 = RootShell.execute("sha256sum /sdcard/Sovereign/backups/patched_init_boot.img /sdcard/Sovereign/backups/patched_boot.img > /sdcard/Sovereign/backups/manifest.txt")

                        val hasInit = RootShell.execute("test -s /sdcard/Sovereign/backups/patched_init_boot.img && echo yes").contains("yes")
                        val hasBoot = RootShell.execute("test -s /sdcard/Sovereign/backups/patched_boot.img && echo yes").contains("yes")
                        val hasError = res1.contains("Error") || res1.contains("No such file") ||
                                res2.contains("Error") || res2.contains("No such file") ||
                                res3.contains("Error") || res3.contains("No such file")

                        if ((hasInit || hasBoot) && !hasError) {
                            patchedBackupStatus = tr(R.string.sv_saved)
                            patchedBackupGood = true
                            Toast.makeText(context, context.getString(R.string.patched_images_backed_up), Toast.LENGTH_SHORT).show()
                        } else {
                            patchedBackupStatus = "Failed"
                            patchedBackupGood = false
                            Toast.makeText(context, context.getString(R.string.backup_failed), Toast.LENGTH_SHORT).show()
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF2A2A35),
                    contentColor = Color.White
                ),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(text = stringResource(R.string.back_up_patched_images), fontWeight = FontWeight.Bold, color = Color(0xFFF97316))
            }
            Spacer(modifier = Modifier.height(8.dp))
            Button(
                onClick = { showUnrootDialog = true },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFFDC2626),
                    contentColor = Color.White
                ),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(text = stringResource(R.string.unroot), fontWeight = FontWeight.Bold)
            }
            Spacer(modifier = Modifier.height(8.dp))
            Button(
                onClick = {
                    coroutineScope.launch {
                        val hasInit = RootShell.execute("test -s /sdcard/Sovereign/backups/patched_init_boot.img && echo yes").contains("yes")
                        val hasBoot = RootShell.execute("test -s /sdcard/Sovereign/backups/patched_boot.img && echo yes").contains("yes")
                        if (hasInit || hasBoot) {
                            showRestoreDialog = true
                        } else {
                            restoreStatusMessage = tr(R.string.sv_no_backup_found)
                            restoreGood = false
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF2A2A35),
                    contentColor = Color.White
                ),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(text = stringResource(R.string.restore_backup), fontWeight = FontWeight.Bold, color = Color(0xFFF97316))
            }
            if (restoreStatusMessage != null) {
                Spacer(modifier = Modifier.height(4.dp))
                StatusRow(stringResource(R.string.lbl_backup), restoreStatusMessage!!, restoreGood)
            }
            if (unrootStatusMessage != null) {
                Spacer(modifier = Modifier.height(4.dp))
                StatusRow(stringResource(R.string.lbl_unroot), unrootStatusMessage!!, unrootGood)
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.this_will_remove_root_make_sure_you_have_a_backu),
                color = Color(0xFFF87171),
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(text = stringResource(R.string.removes_root_completely_backup_saved_for_re_root), color = Color.Gray, fontSize = 12.sp)
        }
        // Round 3: bottom clearance so the last rows scroll clear of the
        // floating tab-jumper button instead of hiding underneath it.
        Spacer(modifier = Modifier.height(96.dp))
    }

    if (showUnrootDialog) {
        AlertDialog(
            onDismissRequest = { showUnrootDialog = false },
            title = { Text(stringResource(R.string.confirm_unroot), color = Color.White) },
            text = { Text(stringResource(R.string.you_have_been_judged_unworthy_of_root_this_will), color = Color.Gray) },
            containerColor = currentTheme().cardFill,
            confirmButton = {
                TextButton(
                    onClick = {
                        showUnrootDialog = false
                        coroutineScope.launch {
                            unrootStatusMessage = tr(R.string.unroot_working)
                            unrootGood = true
                            val (ok, msg) = unrootRunningSlot(context)
                            unrootStatusMessage = msg
                            unrootGood = ok
                            if (ok) showRebootDialog = true
                        }
                    }
                ) {
                    Text(stringResource(R.string.confirm), color = Color(0xFFDC2626), fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showUnrootDialog = false }
                ) {
                    Text(stringResource(R.string.cancel), color = Color.Gray)
                }
            }
        )
    }

    if (showRestoreDialog) {
        AlertDialog(
            onDismissRequest = { showRestoreDialog = false },
            title = { Text(stringResource(R.string.confirm_restore), color = Color.White) },
            text = { Text(stringResource(R.string.flash_the_backed_up_patched_image_this_will_re_r), color = Color.Gray) },
            containerColor = currentTheme().cardFill,
            confirmButton = {
                TextButton(
                    onClick = {
                        showRestoreDialog = false
                        coroutineScope.launch {
                            val hasInit = RootShell.execute("test -s /sdcard/Sovereign/backups/patched_init_boot.img && echo yes").contains("yes")
                            val backupPath = if (hasInit) "/sdcard/Sovereign/backups/patched_init_boot.img" else "/sdcard/Sovereign/backups/patched_boot.img"
                            val partition = if (hasInit) "init_boot" else "boot"
                            val res = RootShell.execute("dd if=$backupPath of=/dev/block/by-name/$partition\$(getprop ro.boot.slot_suffix) bs=4096")
                            if (res.contains("Error") || res.contains("not found") || res.contains("No such file") || res.contains("Permission denied")) {
                                restoreStatusMessage = tr(R.string.sv_restore_failed)
                                restoreGood = false
                            } else {
                                restoreStatusMessage = tr(R.string.backup_restored_successfully)
                                restoreGood = true
                                android.widget.Toast.makeText(context, context.getString(R.string.backup_restored_successfully), android.widget.Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                ) {
                    Text(stringResource(R.string.confirm), color = Color(0xFFF97316), fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showRestoreDialog = false }
                ) {
                    Text(stringResource(R.string.cancel), color = Color.Gray)
                }
            }
        )
    }

    if (showRebootDialog) {
        AlertDialog(
            onDismissRequest = { showRebootDialog = false },
            title = { Text(stringResource(R.string.complete_unroot), color = Color.White) },
            text = { Text(stringResource(R.string.reboot_now_to_complete_unroot), color = Color.Gray) },
            containerColor = currentTheme().cardFill,
            confirmButton = {
                TextButton(
                    onClick = {
                        showRebootDialog = false
                        coroutineScope.launch {
                            RootShell.execute("reboot")
                        }
                    }
                ) {
                    Text(stringResource(R.string.reboot), color = Color(0xFFDC2626), fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showRebootDialog = false }
                ) {
                    Text(stringResource(R.string.cancel), color = Color.Gray)
                }
            }
        )
    }
}

// --- Throne: App List (proactive grant/deny over the Magisk policy db) -----
// One row per user-installed app with a root toggle. ON writes an Allow policy
// into magisk.db (via GrantSource -> MagiskGrants -> the foreign-root lane);
// OFF drops the row. magiskd reads policies per su request, so a pre-grant here
// lets a new app through without the live prompt the Magisk engine still lacks.
private data class RootGrantAppRow(val uid: Int, val pkg: String, val label: String)

@Composable
private fun RootAppListDialog(backend: GrantSource.Backend, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var apps by remember { mutableStateOf<List<RootGrantAppRow>?>(null) }
    var policies by remember { mutableStateOf<Map<Int, Int>>(emptyMap()) }
    // uid -> expiry (epoch seconds) for timed grants; forever grants are absent.
    var expiries by remember { mutableStateOf<Map<Int, Long>>(emptyMap()) }
    // The app whose "grant for a limited time" picker is open.
    var expiryFor by remember { mutableStateOf<RootGrantAppRow?>(null) }
    var query by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            val pm = context.packageManager
            val list = try {
                @Suppress("DEPRECATION")
                pm.getInstalledApplications(0)
                    .asSequence()
                    .filter { (it.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) == 0 }
                    .filter { it.packageName != "com.sovereign.app" }
                    .map { RootGrantAppRow(it.uid, it.packageName, pm.getApplicationLabel(it).toString()) }
                    .distinctBy { it.pkg }
                    .sortedBy { it.label.lowercase() }
                    .toList()
            } catch (e: Exception) { emptyList() }
            val pol = GrantSource.allPolicies(backend)
            val exp = GrantSource.grantExpiries(backend)
            withContext(Dispatchers.Main) {
                apps = list
                policies = pol
                expiries = exp
            }
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .fillMaxHeight(0.85f)
                .clip(RoundedCornerShape(18.dp))
                .background(Color(0xFF14141A))
                .padding(16.dp)
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        stringResource(R.string.app_list),
                        color = Color(0xFFF97316),
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onDismiss) {
                        Text(stringResource(R.string.done), color = Color(0xFFF97316), fontWeight = FontWeight.Bold)
                    }
                }
                Text(
                    stringResource(R.string.root_on_this_app_is_allowed_off_no_grant_it_must),
                    color = Color.Gray, fontSize = 12.sp
                )
                if (backend == GrantSource.Backend.MAGISK) Text(
                    stringResource(R.string.grant_expiry_hint),
                    color = Color.Gray, fontSize = 12.sp
                )
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text(stringResource(R.string.search_apps), color = Color.Gray) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        focusedBorderColor = Color(0xFFF97316),
                        unfocusedBorderColor = Color.Gray,
                        cursorColor = Color(0xFFF97316)
                    )
                )
                Spacer(modifier = Modifier.height(10.dp))
                val all = apps
                if (all == null) {
                    Text(stringResource(R.string.loading_apps_2), color = Color.Gray, fontSize = 14.sp)
                } else {
                    val filtered = if (query.isBlank()) all else all.filter {
                        it.label.contains(query, ignoreCase = true) ||
                            it.pkg.contains(query, ignoreCase = true)
                    }
                    if (filtered.isEmpty()) {
                        Text(stringResource(R.string.no_apps_match), color = Color.Gray, fontSize = 14.sp)
                    } else {
                        LazyColumn(modifier = Modifier.fillMaxSize()) {
                            items(filtered, key = { it.pkg }) { entry ->
                                val granted = policies[entry.uid] == MagiskGrants.ALLOW
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            entry.label,
                                            color = Color.White,
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            entry.pkg,
                                            color = Color.Gray,
                                            fontSize = 11.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        val until = expiries[entry.uid]
                                        if (granted && until != null) {
                                            Text(
                                                stringResource(R.string.grant_expires_in, formatGrantRemaining(until)),
                                                color = Color(0xFFF97316),
                                                fontSize = 11.sp
                                            )
                                        }
                                    }
                                    if (backend == GrantSource.Backend.MAGISK) {
                                        TextButton(onClick = { expiryFor = entry }) {
                                            Text("\u23F1", fontSize = 18.sp)
                                        }
                                    }
                                    Switch(
                                        checked = granted,
                                        onCheckedChange = { checked ->
                                            scope.launch(Dispatchers.IO) {
                                                val ok = if (checked)
                                                    GrantSource.setPolicy(entry.uid, MagiskGrants.ALLOW, backend)
                                                else
                                                    GrantSource.revoke(entry.uid, backend)
                                                if (ok) withContext(Dispatchers.Main) {
                                                    policies = policies.toMutableMap().apply {
                                                        if (checked) put(entry.uid, MagiskGrants.ALLOW)
                                                        else remove(entry.uid)
                                                    }
                                                    // The switch always means forever (or off).
                                                    expiries = expiries - entry.uid
                                                }
                                            }
                                        },
                                        colors = SwitchDefaults.colors(
                                            checkedThumbColor = Color.White,
                                            checkedTrackColor = Color(0xFFF97316),
                                            uncheckedThumbColor = Color.Gray,
                                            uncheckedTrackColor = Color(0xFF2A2A2A)
                                        )
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // "Grant for a limited time": the switch grants forever; this is the option.
    expiryFor?.let { target ->
        fun grantFor(seconds: Long) {
            expiryFor = null
            scope.launch(Dispatchers.IO) {
                val until = System.currentTimeMillis() / 1000L + seconds
                val ok = GrantSource.setPolicy(target.uid, MagiskGrants.ALLOW, backend, until)
                withContext(Dispatchers.Main) {
                    if (ok) {
                        policies = policies + (target.uid to MagiskGrants.ALLOW)
                        expiries = expiries + (target.uid to until)
                    } else {
                        Toast.makeText(context, context.getString(R.string.grant_expiry_failed), Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
        AlertDialog(
            onDismissRequest = { expiryFor = null },
            containerColor = Color(0xFF1C1C24),
            title = {
                Text(
                    stringResource(R.string.grant_expiry_title, target.label),
                    color = Color.White, fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column {
                    listOf(
                        R.string.grant_expiry_hour to 3_600L,
                        R.string.grant_expiry_day to 86_400L,
                        R.string.grant_expiry_week to 604_800L
                    ).forEach { (label, seconds) ->
                        TextButton(onClick = { grantFor(seconds) }, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(label), color = Color(0xFFF97316), fontWeight = FontWeight.Bold)
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { expiryFor = null }) {
                    Text(stringResource(R.string.cancel), color = Color.Gray)
                }
            }
        )
    }
}

/** Run [cmd] as root through whichever root rules this phone: the daemon when it
 *  answered (daemon=true), otherwise the Magisk/foreign su. (reached, exit, output). */
private suspend fun slotRootExec(daemon: Boolean, cmd: String): Triple<Boolean, Int, String> =
    withContext(Dispatchers.IO) {
        if (daemon) {
            val r = SovereignSu.execShell(cmd)
            Triple(r.daemonError == null, r.exitCode ?: -1, r.stdoutText + r.stderrText)
        } else {
            val r = ForeignRoot.execute(cmd)
            if (r == null) Triple(false, -1, "") else Triple(true, r.exitCode, r.output)
        }
    }

/** `bootctl is-slot-bootable N`: the current bootctl prints 1/0 and ALWAYS exits 0
 *  (proven on the Android 17 VM); older ones print nothing and use the exit code. */
private fun bootctlSaysBootable(r: Triple<Boolean, Int, String>): Boolean {
    val digit = r.third.lineSequence().map { it.trim() }.firstOrNull { it == "0" || it == "1" }
    return if (digit != null) digit == "1" else r.second == 0
}

/** What the pre-switch check of the other slot found. [blocked] set = never switch. */
private data class SlotCheck(val blocked: String?, val warning: String?)

/** Where each logical partition sits in super (sector ranges), from `lpdump`'s "Partition table:". */
internal fun lpdumpExtents(text: String): Map<String, List<LongRange>> {
    val out = LinkedHashMap<String, MutableList<LongRange>>()
    // "0 .. 2233447 linear super 2048": logical sectors 0..2233447 live at super sector 2048 onward.
    val extent = Regex("""^(\d+)\s*\.\.\s*(\d+)\s+linear\s+\S+\s+(\d+)""")
    var inTable = false
    var name: String? = null
    for (raw in text.lineSequence()) {
        val t = raw.trim()
        when {
            t.startsWith("Partition table:") -> inTable = true
            t.endsWith("table:") || t.endsWith("layout:") -> { inTable = false; name = null }
            !inTable -> {}
            t.startsWith("Name:") -> name = t.removePrefix("Name:").trim().also { out.getOrPut(it) { mutableListOf() } }
            else -> extent.find(t)?.let { m ->
                val n = name ?: return@let
                val len = m.groupValues[2].toLong() - m.groupValues[1].toLong() + 1
                val at = m.groupValues[3].toLong()
                out.getOrPut(n) { mutableListOf() }.add(at until at + len)
            }
        }
    }
    return out
}

/** The value after [key] in a vbmeta image dumped through `strings` (key and value are NUL-separated). */
private fun vbmetaProp(stringsOut: String, key: String): String? {
    val lines = stringsOut.lines()
    val i = lines.indexOfFirst { it.endsWith(key) }
    return lines.getOrNull(i + 1)?.trim()?.takeIf { i >= 0 && it.contains('/') }
}

/**
 * Before switching slots, prove the other slot can actually start. `bootctl
 * is-slot-bootable` only reads the bootloader's flag: on a Virtual A/B phone
 * the other slot is usually EMPTY after an update or ROM flash (one copy of
 * the system lives in super), and bootctl still says "bootable" - that is how
 * a switch soft-bricked a Pixel 7 on 2026-12-24. Blocks when an update is
 * mid-flight, the target's system partitions are missing or much smaller than
 * the running slot's, or its boot images are blank. Warns on a different build.
 */
private suspend fun checkSlotBeforeSwitch(context: Context, daemon: Boolean, target: String): SlotCheck {
    val t = target.lowercase()
    val c = if (t == "a") "b" else "a"
    val up = target.uppercase()
    val merge = slotRootExec(daemon, "bootctl get-snapshot-merge-status 2>&1")
    if (!merge.first) return SlotCheck(context.getString(R.string.ms_failed_root_unreachable), null)
    val m = merge.third.lowercase()
    if ("snapshotted" in m || "merging" in m) return SlotCheck(context.getString(R.string.slotchk_update_pending), null)

    // Each slot has its own copy of super's map. The running slot's map is the truth
    // about what is on disk now; the target's map must point at space of its own.
    val cur = lpdumpExtents(slotRootExec(daemon, "lpdump --slot=${if (c == "a") 0 else 1} 2>&1").third)
    val tgt = lpdumpExtents(slotRootExec(daemon, "lpdump --slot=${if (t == "a") 0 else 1} 2>&1").third)
    val running = cur.filter { it.key.endsWith("_$c") && it.value.isNotEmpty() }
    if (running.isEmpty() || tgt.isEmpty()) return SlotCheck(context.getString(R.string.slotchk_no_table, up), null)
    fun List<LongRange>.sectors() = sumOf { it.last - it.first + 1 }
    // Overwritten: the target's map still lists its partitions, but the running
    // system has since been written over the same space (a ROM flashed to one
    // slot does this). The data there is the running slot's, so it won't verify.
    val inUse = running.values.flatten()
    val reused = running.keys.map { it.removeSuffix("_$c") }.filter { base ->
        tgt["${base}_$t"].orEmpty().any { r -> inUse.any { u -> r.first <= u.last && u.first <= r.last } }
    }
    if (reused.isNotEmpty()) return SlotCheck(context.getString(R.string.slotchk_overwritten, up, reused.joinToString(", ")), null)
    val short = running.keys.map { it.removeSuffix("_$c") }.filter { base ->
        (tgt["${base}_$t"]?.sectors() ?: 0L) * 2 < running.getValue("${base}_$c").sectors()
    }
    if (short.isNotEmpty()) return SlotCheck(context.getString(R.string.slotchk_empty, up, short.joinToString(", ")), null)

    // Boot images: the target's first 4 bytes must match the running slot's magic.
    val magicCmd = "for p in boot init_boot vendor_boot dtbo vbmeta vbmeta_system; do for s in a b; do " +
        "f=/dev/block/by-name/@{p}_@s; [ -e @f ] && echo \"@{p}_@s=@(head -c 4 @f 2>/dev/null | od -An -tx1 | tr -d ' \\n')\"; done; done"
    val magic = slotRootExec(daemon, magicCmd.replace('@', '$')).third.lines()
        .mapNotNull { l -> l.trim().split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap()
    val blank = listOf("boot", "init_boot", "vendor_boot", "dtbo", "vbmeta", "vbmeta_system").filter { p ->
        val mine = magic["${p}_$c"].orEmpty()
        mine.isNotEmpty() && mine != "00000000" && magic["${p}_$t"] != mine
    }
    if (blank.isNotEmpty()) return SlotCheck(context.getString(R.string.slotchk_bad_image, up, blank.joinToString(", ")), null)

    // Same build? Read the system fingerprint each slot's vbmeta carries.
    val key = "com.android.build.system.fingerprint"
    suspend fun fingerprint(s: String): String? {
        for (img in listOf("vbmeta_system_$s", "vbmeta_$s")) {
            val r = slotRootExec(daemon, "head -c 65536 /dev/block/by-name/$img 2>/dev/null | strings")
            vbmetaProp(r.third, key)?.let { return it }
        }
        return null
    }
    val fpCur = fingerprint(c)
    val fpTgt = fingerprint(t)
    val warning = when {
        fpCur == null || fpTgt == null -> context.getString(R.string.slotchk_unknown_build, up)
        fpCur != fpTgt -> context.getString(R.string.slotchk_diff_build, up, fpTgt.split('/').getOrElse(3) { fpTgt })
        else -> null
    }
    return SlotCheck(null, warning)
}

/**
 * Patch the INACTIVE slot's boot image with Sovereign's bundled Magisk engine, so
 * root survives a system update (the update installs to the inactive slot; patch
 * it before restarting). Never writes the running slot. Rehearsed on the A/B
 * Android 17 VM 2026-12-24: dump -> patch -> size check -> write -> read-back match,
 * running slot untouched. Returns (ok, message for the user).
 */
internal suspend fun patchInactiveSlot(
    context: Context,
    daemon: Boolean,
    targetSlot: String
): Pair<Boolean, String> = withContext(Dispatchers.IO) {
    val t = targetSlot.lowercase()
    fun fail(reason: Int) = false to context.getString(R.string.slot_patch_fail, context.getString(reason))

    val cur = slotRootExec(daemon, "getprop ro.boot.slot_suffix").third.trim()
    if (t != "a" && t != "b") return@withContext fail(R.string.slot_patch_reason_no_partition)
    if (cur.isEmpty() || cur == "_$t") return@withContext fail(R.string.slot_patch_reason_running)

    val part = slotRootExec(
        daemon,
        "for p in /dev/block/by-name/init_boot_$t /dev/block/by-name/boot_$t; do [ -e \$p ] && { echo \$p; break; }; done"
    ).third.lineSequence().map { it.trim() }.firstOrNull { it.startsWith("/dev/block/by-name/") }
        ?: return@withContext fail(R.string.slot_patch_reason_no_partition)
    val partSize = slotRootExec(daemon, "blockdev --getsize64 $part").third
        .lineSequence().map { it.trim() }.firstNotNullOfOrNull { it.toLongOrNull() }
        ?: return@withContext fail(R.string.slot_patch_reason_read)

    // Root dumps the slot into our cache, then hands the file to this app's uid and
    // the cache dir's SELinux context so the patcher (running as the app) can read it.
    val img = java.io.File(context.cacheDir, "inactive_slot_$t.img").apply { delete() }
    val uid = android.os.Process.myUid()
    val dump = slotRootExec(
        daemon,
        "dd if=$part of='${img.absolutePath}' bs=4M 2>/dev/null && chown $uid:$uid '${img.absolutePath}' " +
            "&& chmod 0600 '${img.absolutePath}' && chcon \"\$(stat -c %C '${context.cacheDir.absolutePath}')\" " +
            "'${img.absolutePath}' && echo SOV_DUMP_OK"
    )
    if (!dump.third.contains("SOV_DUMP_OK") || !img.isFile) {
        img.delete()
        return@withContext fail(R.string.slot_patch_reason_read)
    }

    val res = MagiskPatcher.patch(context, img)
    img.delete()
    val out = res.outputFile
    if (!res.success || out == null) {
        android.util.Log.w("SlotPatch", res.log)
        return@withContext fail(R.string.slot_patch_reason_patch)
    }
    if (out.length() > partSize) {
        out.delete()
        return@withContext fail(R.string.slot_patch_reason_too_big)
    }
    val sha = java.security.MessageDigest.getInstance("SHA-256").let { md ->
        out.inputStream().use { input ->
            val buf = ByteArray(1 shl 16)
            while (true) { val n = input.read(buf); if (n <= 0) break; md.update(buf, 0, n) }
        }
        md.digest().joinToString("") { "%02x".format(it) }
    }
    val size = out.length()
    val write = slotRootExec(
        daemon,
        "dd if='${out.absolutePath}' of=$part bs=4M conv=fsync 2>/dev/null && sync && head -c $size $part | sha256sum"
    )
    out.delete()
    val back = write.third.lineSequence().map { it.trim() }
        .firstOrNull { it.length >= 64 }?.substring(0, 64)
    if (back != sha) {
        android.util.Log.w("SlotPatch", "read-back mismatch on $part: $back vs $sha")
        return@withContext false to context.getString(R.string.slot_patch_fail_write, targetSlot)
    }
    android.util.Log.i("SlotPatch", "patched $part ($size bytes), read-back verified")
    val active = slotRootExec(daemon, "bootctl get-active-boot-slot").third
        .lineSequence().map { it.trim() }.firstNotNullOfOrNull { it.toIntOrNull() }
    val pending = active == (if (t == "a") 0 else 1)
    true to context.getString(
        if (pending) R.string.slot_patch_done_update_pending else R.string.slot_patch_done, targetSlot
    )
}

/** SHA-256 of a file, lowercase hex. */
private fun sha256Of(f: java.io.File): String {
    val md = java.security.MessageDigest.getInstance("SHA-256")
    f.inputStream().use { input ->
        val buf = ByteArray(1 shl 16)
        while (true) { val n = input.read(buf); if (n <= 0) break; md.update(buf, 0, n) }
    }
    return md.digest().joinToString("") { "%02x".format(it) }
}

/** Write [img] to [part] as root and confirm by reading it back. */
private suspend fun writeVerified(daemon: Boolean, img: java.io.File, part: String): Boolean {
    val sha = sha256Of(img)
    val r = slotRootExec(
        daemon,
        "dd if='${img.absolutePath}' of=$part bs=4M conv=fsync 2>/dev/null && sync && head -c ${img.length()} $part | sha256sum"
    )
    return r.third.lineSequence().map { it.trim() }.firstOrNull { it.length >= 64 }?.substring(0, 64) == sha
}

/**
 * Unroot a Magisk root (Sovereign's bundled engine or Magisk itself): restore the
 * RUNNING slot's init_boot (or boot) to stock from the original ramdisk Magisk
 * keeps inside the patched image - Magisk's own uninstaller fallback, so no stock
 * backup file is needed. Order: dump, rebuild stock, save the rooted image to
 * Sovereign/backups, write, read back; on a bad read-back the rooted image goes
 * back. /data/adb (modules, grants) is left alone: nothing there runs without
 * the patched image, and it is there again on a re-root. (2026-12-24: the old
 * button only looked in /data/magisk_backup_*, which Sovereign's patch flow
 * never creates, so it always stopped at "no stock backup".)
 */
private suspend fun unrootRunningSlot(context: Context): Pair<Boolean, String> = withContext(Dispatchers.IO) {
    val idRes = SovereignSu.execShell("id")
    val daemon = idRes.daemonError == null && idRes.stdoutText.contains("uid=0")
    if (!slotRootExec(daemon, "id").third.contains("uid=0")) {
        return@withContext false to context.getString(R.string.ms_failed_root_unreachable)
    }
    val suffix = slotRootExec(daemon, "getprop ro.boot.slot_suffix").third.trim()
    val uid = android.os.Process.myUid()
    var sawUnsupported = false
    for (name in listOf("init_boot", "boot")) {
        val part = "/dev/block/by-name/$name$suffix"
        if (!slotRootExec(daemon, "[ -e $part ] && echo SOV_YES").third.contains("SOV_YES")) continue
        val partSize = slotRootExec(daemon, "blockdev --getsize64 $part").third
            .lineSequence().map { it.trim() }.firstNotNullOfOrNull { it.toLongOrNull() }
            ?: return@withContext false to context.getString(R.string.unroot_fail_read)
        val img = java.io.File(context.cacheDir, "unroot_$name.img").apply { delete() }
        val dump = slotRootExec(
            daemon,
            "dd if=$part of='${img.absolutePath}' bs=4M 2>/dev/null && chown $uid:$uid '${img.absolutePath}' " +
                "&& chmod 0600 '${img.absolutePath}' && chcon \"\$(stat -c %C '${context.cacheDir.absolutePath}')\" " +
                "'${img.absolutePath}' && echo SOV_DUMP_OK"
        )
        if (!dump.third.contains("SOV_DUMP_OK") || !img.isFile) {
            img.delete()
            return@withContext false to context.getString(R.string.unroot_fail_read)
        }
        val res = MagiskPatcher.restoreStock(context, img)
        when (res.outcome) {
            MagiskPatcher.Unpatch.NOT_PATCHED -> { img.delete(); continue }
            MagiskPatcher.Unpatch.UNSUPPORTED -> { img.delete(); sawUnsupported = true; continue }
            MagiskPatcher.Unpatch.ERROR -> {
                android.util.Log.w("Unroot", res.log)
                img.delete()
                return@withContext false to context.getString(R.string.unroot_fail_rebuild)
            }
            MagiskPatcher.Unpatch.RESTORED -> {}
        }
        val stock = res.outputFile!!
        if (stock.length() > partSize) {
            stock.delete(); img.delete()
            return@withContext false to context.getString(R.string.unroot_fail_rebuild)
        }
        // Keep the rooted image, so root can come back later (fastboot flash, or Restore backup before restarting).
        val saved = "/sdcard/Sovereign/backups/patched_$name.img"
        val save = slotRootExec(
            daemon,
            "mkdir -p /sdcard/Sovereign/backups && cp '${img.absolutePath}' $saved && " +
                "[ \"\$(sha256sum $saved | cut -d' ' -f1)\" = \"${sha256Of(img)}\" ] && echo SOV_SAVED"
        )
        if (!save.third.contains("SOV_SAVED")) {
            stock.delete(); img.delete()
            return@withContext false to context.getString(R.string.unroot_fail_backup)
        }
        val ok = writeVerified(daemon, stock, part)
        stock.delete()
        if (!ok) {
            val back = writeVerified(daemon, img, part)
            img.delete()
            return@withContext false to context.getString(
                if (back) R.string.unroot_fail_write_reverted else R.string.unroot_fail_write_broken, "$name$suffix"
            )
        }
        img.delete()
        android.util.Log.i("Unroot", "restored stock $part, read-back verified")
        return@withContext true to context.getString(R.string.unroot_done, "$name$suffix", saved)
    }
    false to context.getString(if (sawUnsupported) R.string.unroot_unsupported else R.string.unroot_not_magisk)
}

/** "2h 13m" style time left until [untilSec] (epoch seconds). */
private fun formatGrantRemaining(untilSec: Long): String {
    val left = (untilSec - System.currentTimeMillis() / 1000L).coerceAtLeast(0L)
    val d = left / 86_400L
    val h = (left % 86_400L) / 3_600L
    val m = (left % 3_600L) / 60L
    return when {
        d > 0 -> "${d}d ${h}h"
        h > 0 -> "${h}h ${m}m"
        else -> "${m.coerceAtLeast(1L)}m"
    }
}

private data class DenyAppRow(val pkg: String, val label: String, val system: Boolean)

/**
 * DenyList picker: choose which apps can't see root (Magisk DenyList, via
 * MagiskDenyList / `magisk --denylist`). The top switch is enforcement; each
 * checkbox adds/removes an app. Changes apply at once; an added app is closed so
 * it reopens without root.
 */
@Composable
private fun DenyListDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var apps by remember { mutableStateOf<List<DenyAppRow>?>(null) }
    var denied by remember { mutableStateOf<Set<String>>(emptySet()) }
    var enforced by remember { mutableStateOf(false) }
    var showSystem by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var busyPkg by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            val pm = context.packageManager
            val list = try {
                @Suppress("DEPRECATION")
                pm.getInstalledApplications(0)
                    .asSequence()
                    .filter { it.packageName != context.packageName }
                    .map {
                        DenyAppRow(
                            it.packageName,
                            pm.getApplicationLabel(it).toString(),
                            (it.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0
                        )
                    }
                    .distinctBy { it.pkg }
                    .sortedBy { it.label.lowercase() }
                    .toList()
            } catch (e: Exception) { emptyList() }
            val ls = MagiskDenyList.packages()
            val st = MagiskDenyList.isEnforced()
            withContext(Dispatchers.Main) {
                apps = list
                denied = ls
                enforced = st
            }
        }
    }

    val failMsg = stringResource(R.string.denylist_failed)
    val switchColors = SwitchDefaults.colors(
        checkedThumbColor = Color.White,
        checkedTrackColor = Color(0xFFF97316),
        uncheckedThumbColor = Color.Gray,
        uncheckedTrackColor = Color(0xFF2A2A2A)
    )

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .fillMaxHeight(0.85f)
                .clip(RoundedCornerShape(18.dp))
                .background(Color(0xFF14141A))
                .padding(16.dp)
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        stringResource(R.string.denylist_card_title),
                        color = Color(0xFFF97316),
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onDismiss) {
                        Text(stringResource(R.string.done), color = Color(0xFFF97316), fontWeight = FontWeight.Bold)
                    }
                }
                Text(stringResource(R.string.denylist_dialog_hint), color = Color.Gray, fontSize = 12.sp)
                Spacer(modifier = Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        stringResource(R.string.denylist_enforce),
                        color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    Switch(
                        checked = enforced,
                        onCheckedChange = { want ->
                            scope.launch(Dispatchers.IO) {
                                val ok = MagiskDenyList.setEnforced(want)
                                withContext(Dispatchers.Main) {
                                    if (ok) enforced = want
                                    else Toast.makeText(context, failMsg, Toast.LENGTH_SHORT).show()
                                }
                            }
                        },
                        colors = switchColors
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        stringResource(R.string.denylist_show_system),
                        color = Color.Gray, fontSize = 13.sp,
                        modifier = Modifier.weight(1f)
                    )
                    Switch(checked = showSystem, onCheckedChange = { showSystem = it }, colors = switchColors)
                }
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text(stringResource(R.string.search_apps), color = Color.Gray) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        focusedBorderColor = Color(0xFFF97316),
                        unfocusedBorderColor = Color.Gray,
                        cursorColor = Color(0xFFF97316)
                    )
                )
                Spacer(modifier = Modifier.height(10.dp))
                val all = apps
                if (all == null) {
                    Text(stringResource(R.string.loading_apps_2), color = Color.Gray, fontSize = 14.sp)
                } else {
                    // Listed apps always show, even system ones, so none is hidden from view.
                    val filtered = all.filter {
                        (showSystem || !it.system || it.pkg in denied) &&
                            (query.isBlank() || it.label.contains(query, ignoreCase = true) ||
                                it.pkg.contains(query, ignoreCase = true))
                    }
                    if (filtered.isEmpty()) {
                        Text(stringResource(R.string.no_apps_match), color = Color.Gray, fontSize = 14.sp)
                    } else {
                        LazyColumn(modifier = Modifier.fillMaxSize()) {
                            items(filtered, key = { it.pkg }) { entry ->
                                val isDenied = entry.pkg in denied
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(entry.label, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                                        Text(
                                            entry.pkg,
                                            color = Color.Gray,
                                            fontSize = 11.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Checkbox(
                                        checked = isDenied,
                                        enabled = busyPkg == null,
                                        onCheckedChange = { want ->
                                            busyPkg = entry.pkg
                                            scope.launch(Dispatchers.IO) {
                                                val ok = if (want) MagiskDenyList.add(context, entry.pkg)
                                                else MagiskDenyList.remove(entry.pkg)
                                                withContext(Dispatchers.Main) {
                                                    busyPkg = null
                                                    if (ok) denied = if (want) denied + entry.pkg else denied - entry.pkg
                                                    else Toast.makeText(context, failMsg, Toast.LENGTH_SHORT).show()
                                                }
                                            }
                                        },
                                        colors = CheckboxDefaults.colors(
                                            checkedColor = Color(0xFFF97316),
                                            uncheckedColor = Color.Gray,
                                            checkmarkColor = Color.White
                                        )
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

/**
 * Root for ADB: a Magisk policy row for the adb shell's uid (2000). Off by
 * default; turning it on asks first, since anything run over ADB then gets root.
 */
@Composable
private fun AdbRootCard(backend: GrantSource.Backend) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var on by remember { mutableStateOf<Boolean?>(null) }
    var confirm by remember { mutableStateOf(false) }
    val failMsg = stringResource(R.string.adb_root_failed)

    LaunchedEffect(backend) {
        on = GrantSource.allPolicies(backend)[MagiskGrants.SHELL_UID] == MagiskGrants.ALLOW
    }

    fun apply(enable: Boolean) {
        scope.launch(Dispatchers.IO) {
            val ok = if (enable) GrantSource.setPolicy(MagiskGrants.SHELL_UID, MagiskGrants.ALLOW, backend)
            else GrantSource.revoke(MagiskGrants.SHELL_UID, backend)
            withContext(Dispatchers.Main) {
                if (ok) on = enable
                else Toast.makeText(context, failMsg, Toast.LENGTH_SHORT).show()
            }
        }
    }

    InfoCard(stringResource(R.string.adb_root_title)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(
                stringResource(R.string.adb_root_desc),
                color = Color.Gray, fontSize = 13.sp,
                modifier = Modifier.weight(1f)
            )
            Switch(
                checked = on == true,
                enabled = on != null,
                onCheckedChange = { want -> if (want) confirm = true else apply(false) },
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.White,
                    checkedTrackColor = Color(0xFFF97316),
                    uncheckedThumbColor = Color.Gray,
                    uncheckedTrackColor = Color(0xFF2A2A2A)
                )
            )
        }
    }

    if (confirm) {
        ConfirmActionDialog(
            title = stringResource(R.string.adb_root_confirm_title),
            message = stringResource(R.string.adb_root_confirm_msg),
            confirmText = stringResource(R.string.adb_root_confirm_ok),
            dismissText = stringResource(R.string.cancel),
            onConfirm = {
                confirm = false
                apply(true)
            },
            onDismiss = { confirm = false }
        )
    }
}

// --- Throne: Grant Ledger (root-lane build #1) ---------------------------
// A summary/analytics view over the daemon's own decision history
// (grants-history) and active grants (grants-list). The chronological list
// lives in the "Recent requests" card; this card is the rollup: totals,
// allow/deny split, and a per-app breakdown. Reads the daemon directly and
// is honest about an unreachable daemon or an empty ledger.
@Composable
private fun GrantLedgerCard() {
    val context = LocalContext.current
    var loading by remember { mutableStateOf(true) }
    var reachable by remember { mutableStateOf(true) }
    var events by remember { mutableStateOf<List<SovereignSu.GrantEvent>>(emptyList()) }
    var grants by remember { mutableStateOf<List<SovereignSu.Grant>>(emptyList()) }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            // Daemon first, else the forked Magisk engine's policy db (Tier 2).
            val be = GrantSource.backend()
            if (be == GrantSource.Backend.NONE) {
                reachable = false
            } else {
                reachable = true
                events = GrantSource.grantHistory(be)
                grants = GrantSource.listGrants(context, be)
            }
        }
        loading = false
    }

    InfoCard(stringResource(R.string.lbl_grant_ledger)) {
        when {
            loading -> Text(stringResource(R.string.loading), color = Color.Gray, fontSize = 14.sp)
            !reachable -> Text(stringResource(R.string.needs_root_no_root_backend_is_active), color = Color.Red, fontSize = 14.sp)
            events.isEmpty() -> Text(stringResource(R.string.no_root_decisions_recorded_yet), color = Color.Gray, fontSize = 14.sp)
            else -> {
                val allowed = events.count { it.verdict == "once" || it.verdict == "always" }
                val denied = events.size - allowed
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    LedgerStat(tr(R.string.sv_decisions), events.size.toString(), Color.White)
                    LedgerStat(tr(R.string.sv_allowed), allowed.toString(), Color(0xFF4ADE80))
                    LedgerStat(tr(R.string.st_denied), denied.toString(), Color(0xFFEF4444))
                    LedgerStat(tr(R.string.sv_active), grants.size.toString(), Color(0xFFF97316))
                }
                Spacer(modifier = Modifier.height(12.dp))
                Text(stringResource(R.string.by_app), color = Color.Gray, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.height(4.dp))
                val pm = context.packageManager
                events.groupBy { it.packageName }
                    .entries
                    .sortedByDescending { it.value.size }
                    .take(8)
                    .forEach { (pkg, evs) ->
                        val label = try {
                            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
                        } catch (e: Exception) { pkg }
                        val a = evs.count { it.verdict == "once" || it.verdict == "always" }
                        val d = evs.size - a
                        val last = evs.maxByOrNull { it.ts }?.ts ?: 0L
                        val now = System.currentTimeMillis() / 1000
                        val diff = now - last
                        val rel = when {
                            diff < 60 -> "${diff}s"
                            diff < 3600 -> "${diff / 60}m"
                            diff < 86400 -> "${diff / 3600}h"
                            else -> "${diff / 86400}d"
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(label, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                Text(pkg, color = Color.Gray, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Text("✓$a", color = Color(0xFF4ADE80), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            Spacer(modifier = Modifier.width(10.dp))
                            Text("✗$d", color = Color(0xFFEF4444), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(rel, color = Color.Gray, fontSize = 11.sp)
                        }
                    }
            }
        }
    }
}

@Composable
private fun LedgerStat(label: String, value: String, color: Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, color = color, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Text(label, color = Color.Gray, fontSize = 10.sp)
    }
}

// --- Throne: Denial explainer (root-lane build #2) ------------------------
// Reads SELinux "avc: denied" lines from logcat through the graduated
// executor (daemon when rooted, Foxlink lane as the adb shell otherwise),
// parses each, and explains it in plain words with a Sovereign-aware hint.
// Honest about its blind spot: on a stock phone the kernel audit log is
// locked and auditd may not mirror denials to logcat, so an empty result
// does not mean there were no denials.
data class SovDenial(
    val domain: String,
    val perm: String,
    val target: String,
    val tclass: String,
    val permissive: Boolean,
    val comm: String?
)

fun parseDenialLine(line: String): SovDenial? {
    if (!line.contains("avc: denied")) return null
    val perm = Regex("""denied\s+\{\s*([^}]+?)\s*\}""").find(line)?.groupValues?.get(1)?.trim() ?: return null
    val domain = Regex("""scontext=u:r:([^:\s]+)""").find(line)?.groupValues?.get(1) ?: "unknown"
    val target = Regex("""tcontext=u:[^:]+:([^:\s]+)""").find(line)?.groupValues?.get(1) ?: "unknown"
    val tclass = Regex("""tclass=(\S+)""").find(line)?.groupValues?.get(1) ?: "unknown"
    val permissive = Regex("""permissive=(\d)""").find(line)?.groupValues?.get(1) == "1"
    val comm = Regex("""comm="([^"]*)"""").find(line)?.groupValues?.get(1)
    return SovDenial(domain, perm, target, tclass, permissive, comm)
}

fun explainDenial(d: SovDenial): Pair<String, String> {
    val verb = when (d.perm.substringBefore(' ')) {
        "connectto" -> tr(R.string.sv_connect_to)
        "read" -> "read"
        "write" -> "write"
        "open" -> "open"
        "execute", "execute_no_trans" -> "run"
        "search" -> "search"
        "getattr" -> "inspect"
        "find" -> tr(R.string.sv_look_up)
        "ioctl" -> "control"
        "call" -> "call"
        else -> d.perm
    }
    val who = d.comm?.takeIf { it.isNotBlank() } ?: d.domain
    val plain = tr(R.string.sv_tried_to_and_selinux_blocked_it, who, d.domain, verb, d.target, d.tclass)
    val hint = when {
        d.target == "sovereignd" && d.perm.contains("connectto") ->
            tr(R.string.sv_this_app_couldn_t_reach_the, d.domain)
        d.target.startsWith("sovereignd") ->
            tr(R.string.sv_involves_the_sovereign_daemon_the_loaded, d.domain, d.tclass)
        d.permissive ->
            tr(R.string.sv_permissive_this_was_logged_but_not)
        else ->
            tr(R.string.sv_a_stock_policy_restriction_not_sovereign)
    }
    return plain to hint
}

@Composable
private fun DenialExplainerCard() {
    val scope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(true) }
    var note by remember { mutableStateOf<String?>(null) }
    var denials by remember { mutableStateOf<List<Pair<SovDenial, Int>>>(emptyList()) }

    val scan: () -> Unit = {
        loading = true
        note = null
        scope.launch {
            val raw = withContext(Dispatchers.IO) {
                RootShell.executeWithErr("logcat -b all -d | grep 'avc: denied'")
            }
            if (raw.startsWith("Error:")) {
                note = tr(R.string.sv_can_t_read_the_log_right)
                denials = emptyList()
            } else {
                val parsed = raw.lineSequence().mapNotNull { parseDenialLine(it) }.toList()
                // de-duplicate by signature, keep a count
                val grouped = parsed.groupingBy {
                    "${it.domain}|${it.perm}|${it.target}|${it.tclass}"
                }.eachCount()
                val firstBySig = parsed.associateBy { "${it.domain}|${it.perm}|${it.target}|${it.tclass}" }
                denials = grouped.entries
                    .sortedByDescending { it.value }
                    .mapNotNull { e -> firstBySig[e.key]?.let { it to e.value } }
                    .take(12)
                if (denials.isEmpty()) {
                    note = tr(R.string.sv_no_selinux_denials_visible_to_the)
                }
            }
            loading = false
        }
    }

    LaunchedEffect(Unit) { scan() }

    InfoCard(stringResource(R.string.lbl_denial_explainer)) {
        Text(
            stringResource(R.string.selinux_denials_in_plain_words_what_an_app_tried),
            color = Color.Gray, fontSize = 12.sp
        )
        Spacer(modifier = Modifier.height(8.dp))
        when {
            loading -> Text(stringResource(R.string.scanning_the_log), color = Color.Gray, fontSize = 14.sp)
            note != null -> Text(note!!, color = Color.Gray, fontSize = 13.sp)
            else -> {
                denials.forEach { (d, count) ->
                    val (plain, hint) = explainDenial(d)
                    val accent = when {
                        d.target.startsWith("sovereignd") -> Color(0xFFF97316)
                        d.permissive -> Color(0xFFF59E0B)
                        else -> Color(0xFF9CA3AF)
                    }
                    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("{ ${d.perm} }", color = accent, fontSize = 13.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f))
                            if (count > 1) Text("×$count", color = Color.Gray, fontSize = 11.sp)
                        }
                        Text(plain, color = Color.White, fontSize = 13.sp)
                        Text(hint, color = Color.Gray, fontSize = 12.sp)
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Button(
            onClick = scan,
            enabled = !loading,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A35), contentColor = Color.White),
            shape = RoundedCornerShape(8.dp)
        ) {
            Text(if (loading) tr(R.string.fp_scanning) else tr(R.string.sv_scan_again), fontWeight = FontWeight.Bold, color = Color(0xFFF97316))
        }
    }
}

// --- Throne: root roadmap (what's coming, honest status) ------------------
// Lists the root-lane features and where each truly stands. "Live" means it
// works today; nothing here claims to work before it does.
@Composable
private fun ThroneRoadmapCard() {
    InfoCard(stringResource(R.string.lbl_root_roadmap)) {
        Text(
            stringResource(R.string.what_s_coming_to_the_throne_honest_status_nothin),
            color = Color.Gray, fontSize = 12.sp
        )
        Spacer(modifier = Modifier.height(10.dp))
        ThroneRoadmapRow(tr(R.string.lbl_grant_ledger), tr(R.string.sv_every_grant_and_denial_with_a), "Live")
        ThroneRoadmapRow(tr(R.string.sv_one_shot_root_grants), tr(R.string.sv_one_shot_root_grants_desc), tr(R.string.sv_planned))
        ThroneRoadmapRow(tr(R.string.sv_pre_flight_check), tr(R.string.sv_warns_this_could_bootloop_before_a), "Partial")
        ThroneRoadmapRow(tr(R.string.sv_module_integrity_watch), tr(R.string.sv_verifies_modules_are_unchanged_after_an), tr(R.string.sv_planned))
        ThroneRoadmapRow(tr(R.string.lbl_denial_explainer), tr(R.string.sv_turns_a_raw_selinux_denial_into), "Live")
    }
}

@Composable
private fun ThroneRoadmapRow(title: String, desc: String, status: String) {
    val sc = when (status) {
        "Live" -> Color(0xFF4ADE80)
        "Partial" -> Color(0xFFF59E0B)
        else -> Color(0xFF9CA3AF)
    }
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Text(desc, color = Color.Gray, fontSize = 12.sp)
        }
        Spacer(modifier = Modifier.width(8.dp))
        Text(locStatus(LocalContext.current, status), color = sc, fontSize = 11.sp, fontWeight = FontWeight.Bold)
    }
}

// Sovereign's System UI module (module/powermenu-zygisk): installs or updates it and
// switches its parts on and off: the Foxgate, the Sovereign Island and the fox volume
// panel. The module also passes the charger on for the charge animation and alarm.
@Composable
private fun PowerMenuCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf<PowerMenuIntegration.Status?>(null) }
    var confirmInstall by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var island by remember { mutableStateOf(SovereignIsland.current(context) != null) }
    var islandWithout by remember { mutableStateOf(SovereignIsland.without(context)) }
    var volume by remember { mutableStateOf(FoxVolume.current(context) != null) }
    var removed by remember { mutableStateOf(0) }
    val words = islandWords()
    val theme = currentTheme()
    val notSaved = stringResource(R.string.auto_vol_failed)

    fun reload() {
        scope.launch { status = withContext(Dispatchers.IO) { PowerMenuIntegration.detect(context) } }
    }
    LaunchedEffect(Unit) { reload() }
    fun work(block: suspend () -> Unit) {
        busy = true
        scope.launch {
            withContext(Dispatchers.IO) { block() }
            busy = false
            reload()
        }
    }

    val spot = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
    LaunchedEffect(PowerMenuLaunch.showCard, status != null) {
        if (PowerMenuLaunch.showCard && status != null) {
            kotlinx.coroutines.delay(600)   // after the tab has gone back to where it was
            spot.bringIntoView()
            PowerMenuLaunch.showCard = false
        }
    }

    Box(modifier = Modifier.bringIntoViewRequester(spot)) { InfoCard(stringResource(R.string.auto_sysui_title)) {
        Text(stringResource(R.string.auto_sysui_desc), color = Color.Gray, fontSize = 12.sp)
        Spacer(modifier = Modifier.height(10.dp))
        val s = status
        val warn = Color(0xFFF2771A)
        when {
            s == null -> Text(stringResource(R.string.checking_u2026), color = Color.Gray, fontSize = 13.sp)
            !s.rooted -> Text(
                stringResource(R.string.root_required_u2014_this_feature_runs_inside_sys),
                color = Color(0xFFEF4444), fontSize = 13.sp
            )
            !s.zygiskOn -> Text(tr(R.string.pmf_needs_zygisk), color = warn, fontSize = 13.sp)
            !s.installed || s.outdated -> {
                if (s.removing) Text(tr(R.string.pmf_removing), color = Color.Gray, fontSize = 12.sp)
                Button(
                    onClick = { confirmInstall = true },
                    enabled = !busy,
                    colors = ButtonDefaults.buttonColors(containerColor = currentTheme().accent)
                ) {
                    Text(tr(if (s.outdated && !s.removing) R.string.pmf_update else R.string.pmf_setup), color = Color.White)
                }
            }
            else -> {
                if (s.waitingForRestart) {
                    Text(tr(R.string.pmf_restart), color = warn, fontSize = 13.sp)
                    Spacer(modifier = Modifier.height(8.dp))
                }
                if (s.tripped) {
                    Text(stringResource(R.string.auto_sysui_tripped), color = Color(0xFFEF4444), fontSize = 13.sp)
                    TextButton(onClick = { work { PowerMenuIntegration.rearm() } }, enabled = !busy) {
                        Text(tr(R.string.pmf_rearm), color = warn)
                    }
                }
                SystemUiPart(tr(R.string.pmf_switch), null, s.foxgateOn, !busy) { want ->
                    work { PowerMenuIntegration.setFoxgate(context, want) }
                }
                if (s.foxgateOn) PowerMenuLockSection()
                SystemUiPart(
                    stringResource(R.string.auto_island_title), stringResource(R.string.auto_island_desc), island, !busy
                ) { want ->
                    message = null
                    work {
                        if (!SovereignIsland.set(context, if (want) SovereignIsland.value(words) else null)) message = notSaved
                        island = SovereignIsland.current(context) != null
                    }
                }
                if (island && (s.installedVersion ?: 0) >= SovereignIsland.EXTRAS_VERSION) {
                    for ((part, name) in listOf(SovereignIsland.MUSIC to R.string.auto_island_music, SovereignIsland.PROGRESS to R.string.auto_island_progress)) {
                        SystemUiPart("    " + stringResource(name), null, part !in islandWithout, !busy) { want ->
                            message = null
                            work {
                                if (!SovereignIsland.setPart(context, part, want)) message = notSaved
                                islandWithout = SovereignIsland.without(context)
                            }
                        }
                    }
                }
                SystemUiPart(stringResource(R.string.auto_vol_title), null, volume, !busy) { want ->
                    message = null
                    work {
                        val look = if (want) FoxVolume.look(PowerMenuPresets.chosen(context), theme.accent, theme.secondaryAccent) else null
                        if (!FoxVolume.set(context, look)) message = notSaved
                        volume = FoxVolume.current(context) != null
                    }
                }
                if ((s.installedVersion ?: 0) >= KitsuneLook.MODULE_VERSION) key(removed) {
                    KitsuneSection(!busy) { failed -> message = if (failed) notSaved else null }
                }
                TextButton(onClick = {
                    work {
                        PowerMenuIntegration.remove(context)
                        removed++
                        island = false
                        volume = false
                    }
                }, enabled = !busy) {
                    Text(tr(R.string.pmf_remove), color = Color.Gray)
                }
            }
        }
        message?.let {
            Spacer(modifier = Modifier.height(6.dp))
            Text(it, color = Color(0xFFEF4444), fontSize = 12.sp)
        }
    } }

    if (confirmInstall) {
        ConfirmActionDialog(
            title = stringResource(R.string.auto_sysui_title),
            message = stringResource(R.string.auto_sysui_confirm),
            confirmText = tr(R.string.pmf_setup),
            onConfirm = {
                confirmInstall = false
                message = null
                // The module alone changes nothing: each part has its own switch.
                work { PowerMenuIntegration.install(context)?.let { message = it } }
            },
            onDismiss = { confirmInstall = false }
        )
    }
}

@Composable
private fun SystemUiPart(title: String, desc: String?, on: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(title, color = Color.White, fontSize = 14.sp)
            if (desc != null) Text(desc, color = Color.Gray, fontSize = 12.sp)
        }
        Switch(checked = on, enabled = enabled, onCheckedChange = onChange)
    }
}

// Zygisk control card. Zygisk is the prerequisite for any module Sovereign
// injects into other processes (the power-menu hook and what follows). On a
// Magisk/ZygiskNext root it's already there, just off by default; this reads the
// state and offers a one-tap enable (applies on reboot). It does not provide
// Zygisk where the root has none.
@Composable
private fun ZygiskCard() {
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf<ZygiskControl.Status?>(null) }
    var pendingEnable by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var justEnabled by remember { mutableStateOf(false) }

    fun reload() {
        scope.launch {
            val s = withContext(Dispatchers.IO) { ZygiskControl.detect() }
            status = s
        }
    }
    LaunchedEffect(Unit) { reload() }

    InfoCard(stringResource(R.string.lbl_zygisk)) {
        Text(
            tr(R.string.svm_zygisk_lets_sovereign_load_its_modules),
            color = Color.Gray, fontSize = 12.sp
        )
        Spacer(modifier = Modifier.height(10.dp))
        val s = status
        when {
            s == null -> Text(stringResource(R.string.checking_u2026), color = Color.Gray, fontSize = 13.sp)
            s.state == ZygiskControl.State.NO_ROOT -> Text(
                stringResource(R.string.root_required_to_read_or_change_zygisk),
                color = Color(0xFFEF4444), fontSize = 13.sp
            )
            else -> {
                StatusRow(stringResource(R.string.lbl_zygisk), s.label, s.on)
                if (justEnabled) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        stringResource(R.string.enabled_u2014_reboot_to_apply),
                        color = Color(0xFF4ADE80), fontSize = 12.sp
                    )
                } else if (s.canEnable) {
                    Spacer(modifier = Modifier.height(10.dp))
                    M3Button(
                        onClick = { pendingEnable = true },
                        enabled = !busy
                    ) { Text(stringResource(R.string.enable_zygisk)) }
                } else if (s.state == ZygiskControl.State.UNKNOWN) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        stringResource(R.string.this_root_doesn_t_expose_zygisk_bundling_it_into),
                        color = Color.Gray, fontSize = 12.sp
                    )
                }
            }
        }
    }

    if (pendingEnable) {
        ConfirmActionDialog(
            title = tr(R.string.sv_enable_zygisk),
            message = tr(R.string.svm_this_turns_on_magisk_s_zygisk),
            confirmText = tr(R.string.sv_enable),
            onConfirm = {
                pendingEnable = false
                busy = true
                scope.launch {
                    val ok = withContext(Dispatchers.IO) { ZygiskControl.enableBuiltin() }
                    busy = false
                    justEnabled = ok
                    reload()
                }
            },
            onDismiss = { pendingEnable = false }
        )
    }
}

fun parseDaemonStoreToMap(storeJson: String): Map<String, String> {
    val map = mutableMapOf<String, String>()
    if (storeJson.isNotBlank() && storeJson.startsWith("{")) {
        try {
            val rootObj = JSONObject(storeJson)
            val grantsArray = rootObj.optJSONArray("grants")
            if (grantsArray != null) {
                for (i in 0 until grantsArray.length()) {
                    val obj = grantsArray.optJSONObject(i) ?: continue
                    val pkg = obj.optString("package")
                    val mode = obj.optString("mode", "allow")
                    if (pkg.isNotBlank()) {
                        map[pkg] = mode
                    }
                }
            }
        } catch (e: Exception) {}
    }
    return map
}

suspend fun updateDaemonAppPolicy(
    context: Context,
    pkg: String,
    newMode: String?,
    onSuccess: () -> Unit,
    onError: (String) -> Unit
) = withContext(Dispatchers.IO) {
    val certHash = getCertHash(context, pkg)
    if (certHash == null) {
        withContext(Dispatchers.Main) {
            Toast.makeText(context, context.getString(R.string.app_not_found), Toast.LENGTH_SHORT).show()
        }
        return@withContext
    }

    val currentStoreJson = SovereignBridge.policyRead(context)
    val rootObj = try {
        if (currentStoreJson.isNotBlank() && currentStoreJson.startsWith("{")) {
            JSONObject(currentStoreJson)
        } else {
            JSONObject().apply { put("version", 1); put("grants", JSONArray()) }
        }
    } catch (e: Exception) {
        JSONObject().apply { put("version", 1); put("grants", JSONArray()) }
    }

    val grantsArray = rootObj.optJSONArray("grants") ?: JSONArray().also { rootObj.put("grants", it) }
    val newGrantsArray = JSONArray()
    val now = System.currentTimeMillis()
    var existingObj: JSONObject? = null

    for (i in 0 until grantsArray.length()) {
        val obj = grantsArray.optJSONObject(i) ?: continue
        if (obj.optString("package") == pkg) {
            existingObj = obj
        } else {
            newGrantsArray.put(obj)
        }
    }

    if (newMode != null) {
        val tier1And2 = listOf("stats.read", "device.info", "modules.list", "apps.freeze", "apps.debloat", "settings.write", "modules.toggle")
        val firstGranted = existingObj?.optLong("firstGranted", now) ?: now
        val grantObj = JSONObject().apply {
            put("package", pkg)
            put("cert", certHash)
            put("scopes", if (newMode == "allow") JSONArray(tier1And2) else JSONArray())
            put("dangerous", false)
            put("mode", newMode)
            put("firstGranted", firstGranted)
            put("lastUsed", now)
            put("connections", (existingObj?.optInt("connections", 0) ?: 0) + 1)
        }
        newGrantsArray.put(grantObj)
    }

    rootObj.put("grants", newGrantsArray)
    val res = SovereignBridge.policyWrite(context, rootObj.toString())

    withContext(Dispatchers.Main) {
        if (res.startsWith("ok")) {
            onSuccess()
        } else {
            if (res.contains("unknown-command")) {
                Toast.makeText(context, context.getString(R.string.daemon_update_required), Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(context, res, Toast.LENGTH_SHORT).show()
            }
            onError(res)
        }
    }
}

suspend fun performSpiritPolicyMigrationIfNeeded(context: Context) = withContext(Dispatchers.IO) {
    val prefs = context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE)
    if (prefs.getBoolean("spirit_policy_migrated", false)) return@withContext

    val legacyMap = mutableMapOf<String, String>()
    val keysToRemove = mutableListOf<String>()

    prefs.all.forEach { (key, value) ->
        if (key.startsWith("spirit_policy_") && value is String) {
            val pkg = key.removePrefix("spirit_policy_")
            legacyMap[pkg] = value
            keysToRemove.add(key)
        }
    }

    if (legacyMap.isEmpty()) {
        prefs.edit().putBoolean("spirit_policy_migrated", true).apply()
        return@withContext
    }

    var migratedCount = 0
    val currentStoreJson = SovereignBridge.policyRead(context)
    val rootObj = try {
        if (currentStoreJson.isNotBlank() && currentStoreJson.startsWith("{")) {
            JSONObject(currentStoreJson)
        } else {
            JSONObject().apply { put("version", 1); put("grants", JSONArray()) }
        }
    } catch (e: Exception) {
        JSONObject().apply { put("version", 1); put("grants", JSONArray()) }
    }

    val grantsArray = rootObj.optJSONArray("grants") ?: JSONArray().also { rootObj.put("grants", it) }
    val now = System.currentTimeMillis()
    val tier1And2 = listOf("stats.read", "device.info", "modules.list", "apps.freeze", "apps.debloat", "settings.write", "modules.toggle")

    legacyMap.forEach { (pkg, mode) ->
        val certHash = getCertHash(context, pkg)
        if (certHash != null && (mode == "allow" || mode == "deny")) {
            val grantObj = JSONObject().apply {
                put("package", pkg)
                put("cert", certHash)
                put("scopes", if (mode == "allow") JSONArray(tier1And2) else JSONArray())
                put("dangerous", false)
                put("mode", mode)
                put("firstGranted", now)
                put("lastUsed", now)
                put("connections", 0)
            }
            grantsArray.put(grantObj)
            migratedCount++
        }
    }

    rootObj.put("grants", grantsArray)
    val writeRes = SovereignBridge.policyWrite(context, rootObj.toString())

    if (writeRes.startsWith("ok")) {
        val editor = prefs.edit().putBoolean("spirit_policy_migrated", true)
        keysToRemove.forEach { editor.remove(it) }
        editor.apply()

        withContext(Dispatchers.Main) {
            Toast.makeText(context, context.getString(R.string.fmt_migrated, migratedCount), Toast.LENGTH_SHORT).show()
        }
    }
}

enum class BulkAction { ALLOW_ALL, DENY_ALL, RESET_ALL }

suspend fun applyBulkSpiritPolicy(
    context: Context,
    targetApps: List<SpiritAppEntry>,
    action: BulkAction
): Result<String> = withContext(Dispatchers.IO) {
    val storeJson = SovereignBridge.policyRead(context)
    val rootObj = try {
        if (storeJson.isNotBlank() && storeJson.startsWith("{")) {
            JSONObject(storeJson)
        } else {
            JSONObject().apply { put("version", 1); put("grants", JSONArray()) }
        }
    } catch (e: Exception) {
        JSONObject().apply { put("version", 1); put("grants", JSONArray()) }
    }

    val grantsArray = rootObj.optJSONArray("grants") ?: JSONArray().also { rootObj.put("grants", it) }
    val now = System.currentTimeMillis()
    val tier1And2 = listOf("stats.read", "device.info", "modules.list", "apps.freeze", "apps.debloat", "settings.write", "modules.toggle")

    val existingGrantsMap = mutableMapOf<String, JSONObject>()

    for (i in 0 until grantsArray.length()) {
        val obj = grantsArray.optJSONObject(i) ?: continue
        val pkg = obj.optString("package")
        if (pkg.isNotBlank()) {
            existingGrantsMap[pkg] = obj
        }
    }

    val appsToProcess = targetApps.filter { it.packageName != context.packageName }
    var processedCount = 0

    val newGrantsMap = existingGrantsMap.toMutableMap()

    when (action) {
        BulkAction.ALLOW_ALL -> {
            appsToProcess.forEach { app ->
                val certHash = getCertHash(context, app.packageName)
                if (certHash != null) {
                    val existingObj = existingGrantsMap[app.packageName]
                    val firstGranted = existingObj?.optLong("firstGranted", now) ?: now
                    val lastUsed = existingObj?.optLong("lastUsed", now) ?: now
                    val connections = existingObj?.optInt("connections", 0) ?: 0

                    val grantObj = JSONObject().apply {
                        put("package", app.packageName)
                        put("cert", certHash)
                        put("scopes", JSONArray(tier1And2))
                        put("dangerous", false)
                        put("mode", "allow")
                        put("firstGranted", firstGranted)
                        put("lastUsed", lastUsed)
                        put("connections", connections)
                    }
                    newGrantsMap[app.packageName] = grantObj
                    processedCount++
                }
            }
        }
        BulkAction.DENY_ALL -> {
            appsToProcess.forEach { app ->
                val certHash = getCertHash(context, app.packageName)
                if (certHash != null) {
                    val existingObj = existingGrantsMap[app.packageName]
                    val firstGranted = existingObj?.optLong("firstGranted", now) ?: now
                    val lastUsed = existingObj?.optLong("lastUsed", now) ?: now
                    val connections = existingObj?.optInt("connections", 0) ?: 0

                    val grantObj = JSONObject().apply {
                        put("package", app.packageName)
                        put("cert", certHash)
                        put("scopes", JSONArray())
                        put("dangerous", false)
                        put("mode", "deny")
                        put("firstGranted", firstGranted)
                        put("lastUsed", lastUsed)
                        put("connections", connections)
                    }
                    newGrantsMap[app.packageName] = grantObj
                    processedCount++
                }
            }
        }
        BulkAction.RESET_ALL -> {
            appsToProcess.forEach { app ->
                if (newGrantsMap.containsKey(app.packageName)) {
                    newGrantsMap.remove(app.packageName)
                    processedCount++
                }
            }
        }
    }

    val finalGrantsArray = JSONArray()
    newGrantsMap.values.forEach { finalGrantsArray.put(it) }
    rootObj.put("grants", finalGrantsArray)

    val writeRes = SovereignBridge.policyWrite(context, rootObj.toString())

    if (writeRes.startsWith("ok")) {
        val resultMsg = if (action == BulkAction.RESET_ALL) {
            tr(R.string.sv_done_policies_removed, processedCount)
        } else {
            tr(R.string.sv_done_apps_updated, processedCount)
        }
        Result.success(resultMsg)
    } else {
        val errMsg = if (writeRes.contains("unknown-command")) tr(R.string.daemon_update_required) else writeRes
        Result.failure(Exception(errMsg))
    }
}



@Composable
fun Stage3ShizukuCard() {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    var status by remember { mutableStateOf(Stage3Shizuku.statusText()) }
    var serverInfo by remember { mutableStateOf("Server PID: ...") }
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    var selfTest by remember { mutableStateOf<String?>(null) }
    var userServiceTest by remember { mutableStateOf<String?>(null) }
    var restartNote by remember { mutableStateOf<String?>(null) }
    var showFoxlinkTools by remember { mutableStateOf(false) }
    var showToolbox by remember { mutableStateOf(false) }
    var showToolbox2 by remember { mutableStateOf(false) }
    var showGuardian by remember { mutableStateOf(false) }
    var showFreeze by remember { mutableStateOf(false) }
    var showToolbox3 by remember { mutableStateOf(false) }

    LaunchedEffect(status) {
        if (status.startsWith("Running") && selfTest == null) {
            selfTest = "running..."
            selfTest = Stage3Shizuku.selfTestNewProcess()
            if (userServiceTest == null) {
                userServiceTest = "running..."
                userServiceTest = Stage3Shizuku.selfTestUserService(context)
            }
        }
    }

    LaunchedEffect(Unit) {
        while (true) {
            status = Stage3Shizuku.statusText()
            serverInfo = Stage3Shizuku.serverInfoText()
            kotlinx.coroutines.delay(3000)
        }
    }

    InfoCard(stringResource(R.string.lbl_shizuku_server_stage_3)) {
        Text(
            stringResource(R.string.apps_that_speak_the_shizuku_api_can_use_sovereig),
            color = Color(0xFF9CA3AF), fontSize = 12.sp
        )
        Spacer(modifier = Modifier.height(8.dp))
        StatusRow(stringResource(R.string.lbl_server), status, status.startsWith("Running"))
        Spacer(modifier = Modifier.height(4.dp))
        Text(serverInfo, color = Color(0xFF9CA3AF), fontSize = 11.sp)
        Spacer(modifier = Modifier.height(8.dp))
        Button(
            onClick = {
                busy = true
                note = null
                coroutineScope.launch {
                    val reply = Stage3Shizuku.startServer(context)
                    kotlinx.coroutines.delay(2500)
                    status = Stage3Shizuku.statusText()
                    if (!status.startsWith("Running")) {
                        note = tr(R.string.ms_launch_sent_not_up, reply.trim())
                    }
                    busy = false
                }
            },
            enabled = !busy && !status.startsWith("Running"),
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A35)),
            shape = RoundedCornerShape(8.dp)
        ) {
            Text(if (busy) tr(R.string.ota_starting) else tr(R.string.sv_start_shizuku_server), fontSize = 12.sp, color = Color.White)
        }
        note?.let {
            Spacer(modifier = Modifier.height(6.dp))
            Text(it, color = Color(0xFFF59E0B), fontSize = 11.sp)
        }
        selfTest?.let {
            Spacer(modifier = Modifier.height(6.dp))
            Text(stringResource(R.string.self_test_newprocess) + it, color = Color(0xFF9CA3AF), fontSize = 11.sp)
        }
        userServiceTest?.let {
            Spacer(modifier = Modifier.height(6.dp))
            Text(stringResource(R.string.self_test_user_service) + it, color = Color(0xFF9CA3AF), fontSize = 11.sp)
        }
        Spacer(modifier = Modifier.height(8.dp))
        Button(
            onClick = {
                coroutineScope.launch {
                    restartNote = "Restarting..."
                    restartNote = Stage3Shizuku.restartServer(context)
                }
            },
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A35)),
            shape = RoundedCornerShape(8.dp)
        ) {
            Text(stringResource(R.string.restart_server), fontSize = 12.sp, color = Color.White)
        }
        restartNote?.let {
            Spacer(modifier = Modifier.height(6.dp))
            Text(it, color = Color(0xFF9CA3AF), fontSize = 11.sp)
        }
        Spacer(modifier = Modifier.height(10.dp))
        Button(
            onClick = { showFoxlinkTools = true },
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A35)),
            shape = RoundedCornerShape(8.dp)
        ) {
            Text(stringResource(R.string.foxlink_tools), fontSize = 12.sp, color = Color.White)
        }
        if (showFoxlinkTools) {
            Dialog(
                onDismissRequest = { showFoxlinkTools = false },
                properties = DialogProperties(usePlatformDefaultWidth = false)
            ) {
                FoxlinkToolsScreen(onBack = { showFoxlinkTools = false })
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Button(
            onClick = { showToolbox = true },
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A35)),
            shape = RoundedCornerShape(8.dp)
        ) {
            Text(stringResource(R.string.toolbox), fontSize = 12.sp, color = Color.White)
        }
        if (showToolbox) {
            Dialog(
                onDismissRequest = { showToolbox = false },
                properties = DialogProperties(usePlatformDefaultWidth = false)
            ) {
                ToolboxScreen(onBack = { showToolbox = false })
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Button(
            onClick = { showToolbox2 = true },
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A35)),
            shape = RoundedCornerShape(8.dp)
        ) {
            Text(stringResource(R.string.toolbox_ii), fontSize = 12.sp, color = Color.White)
        }
        if (showToolbox2) {
            Dialog(
                onDismissRequest = { showToolbox2 = false },
                properties = DialogProperties(usePlatformDefaultWidth = false)
            ) {
                Toolbox2Screen(onBack = { showToolbox2 = false })
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Button(
            onClick = { showGuardian = true },
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A35)),
            shape = RoundedCornerShape(8.dp)
        ) {
            Text(stringResource(R.string.app_guardian), fontSize = 12.sp, color = Color.White)
        }
        if (showGuardian) {
            Dialog(
                onDismissRequest = { showGuardian = false },
                properties = DialogProperties(usePlatformDefaultWidth = false)
            ) {
                GuardianScreen(onBack = { showGuardian = false })
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Button(
            onClick = { showFreeze = true },
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A35)),
            shape = RoundedCornerShape(8.dp)
        ) {
            Text(stringResource(R.string.smart_freeze), fontSize = 12.sp, color = Color.White)
        }
        if (showFreeze) {
            Dialog(
                onDismissRequest = { showFreeze = false },
                properties = DialogProperties(usePlatformDefaultWidth = false)
            ) {
                FreezeScreen(onBack = { showFreeze = false })
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Button(
            onClick = { showToolbox3 = true },
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A35)),
            shape = RoundedCornerShape(8.dp)
        ) {
            Text(stringResource(R.string.toolbox_iii), fontSize = 12.sp, color = Color.White)
        }
        if (showToolbox3) {
            Dialog(
                onDismissRequest = { showToolbox3 = false },
                properties = DialogProperties(usePlatformDefaultWidth = false)
            ) {
                Toolbox3Screen(onBack = { showToolbox3 = false })
            }
        }
    }
}


// Notification Catcher (Anon pick, Nov 30, 2026): keeps a local copy of
// every notification other apps post, so a sender deleting their message
// or an app expiring its alert cannot take it back out of the user's
// hands. Stored only on this phone, newest first, capped at 100.
data class CaughtNotification(val appLabel: String, val packageName: String, val title: String, val text: String, val time: Long)

object NotificationCatcherStore {
    private const val PREFS = "notification_catcher"
    private const val KEY = "caught"
    private const val CAP = 100
    private val lock = Any()

    fun add(context: Context, item: CaughtNotification) {
        synchronized(lock) {
            val arr = readRaw(context)
            val out = org.json.JSONArray()
            out.put(toJson(item))
            for (i in 0 until minOf(arr.length(), CAP - 1)) out.put(arr.get(i))
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, out.toString()).apply()
        }
    }

    fun list(context: Context): List<CaughtNotification> {
        val arr = readRaw(context)
        val out = ArrayList<CaughtNotification>()
        for (i in 0 until arr.length()) {
            try {
                val o = arr.getJSONObject(i)
                out.add(CaughtNotification(o.optString("app"), o.optString("pkg"), o.optString("title"), o.optString("text"), o.optLong("time")))
            } catch (e: Exception) { }
        }
        return out
    }

    fun clear(context: Context) {
        synchronized(lock) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY).apply()
        }
    }

    private fun readRaw(context: Context): org.json.JSONArray {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
        return try { if (raw == null) org.json.JSONArray() else org.json.JSONArray(raw) } catch (e: Exception) { org.json.JSONArray() }
    }

    private fun toJson(item: CaughtNotification): org.json.JSONObject {
        val o = org.json.JSONObject()
        o.put("app", item.appLabel)
        o.put("pkg", item.packageName)
        o.put("title", item.title)
        o.put("text", item.text)
        o.put("time", item.time)
        return o
    }
}

class SovereignNotificationCatcher : android.service.notification.NotificationListenerService() {
    override fun onNotificationPosted(sbn: android.service.notification.StatusBarNotification?) {
        val n = sbn ?: return
        try {
            if (n.packageName == packageName) return
            val notif = n.notification ?: return
            if ((notif.flags and android.app.Notification.FLAG_GROUP_SUMMARY) != 0) return
            val extras = notif.extras
            val title = extras.getCharSequence(android.app.Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
            val text = (extras.getCharSequence(android.app.Notification.EXTRA_BIG_TEXT)
                ?: extras.getCharSequence(android.app.Notification.EXTRA_TEXT))?.toString()?.trim().orEmpty()
            if (title.isEmpty() && text.isEmpty()) return
            val label = try {
                packageManager.getApplicationLabel(packageManager.getApplicationInfo(n.packageName, 0)).toString()
            } catch (e: Exception) { n.packageName }
            NotificationCatcherStore.add(applicationContext, CaughtNotification(label, n.packageName, title, text, n.postTime))
        } catch (e: Exception) { }
    }
}

@Composable
fun NotificationCatcherCard() {
    val context = LocalContext.current
    var caught by remember { mutableStateOf<List<CaughtNotification>>(emptyList()) }
    var granted by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }

    fun refresh() {
        caught = NotificationCatcherStore.list(context)
        granted = try {
            val flat = android.provider.Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners") ?: ""
            flat.contains(context.packageName)
        } catch (e: Exception) { false }
    }

    LaunchedEffect(Unit) { refresh() }

    InfoCard(stringResource(R.string.lbl_notification_catcher)) {
        Text(
            stringResource(R.string.a_copy_of_every_notification_your_apps_post_kept),
            color = Color(0xFF9CA3AF), fontSize = 12.sp
        )
        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp))
                .clickable { expanded = !expanded }
                .padding(vertical = 8.dp, horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(text = if (expanded) "v" else ">", color = sovereignAccent, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.width(10.dp))
            Column {
                Text(text = stringResource(R.string.caught), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text(
                    text = when {
                        !granted -> tr(R.string.sv_needs_notification_access)
                        caught.isEmpty() -> tr(R.string.sv_nothing_caught_yet)
                        else -> "${caught.size} notification${if (caught.size == 1) "" else "s"} kept"
                    },
                    color = Color(0xFF9CA3AF), fontSize = 12.sp
                )
            }
        }
        if (expanded) {
            if (!granted) {
                Button(
                    onClick = {
                        try {
                            context.startActivity(android.content.Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                        } catch (e: Exception) { }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = sovereignAccent, contentColor = Color.White),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text(stringResource(R.string.grant_notification_access), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(modifier = Modifier.height(8.dp))
            }
            if (caught.isEmpty()) {
                Text(
                    if (granted) tr(R.string.sv_nothing_caught_yet_new_notifications_will) else tr(R.string.sv_grant_access_above_then_new_notifications),
                    color = Color(0xFF9CA3AF), fontSize = 12.sp
                )
            } else {
                val fmt = localDateFormat("MMMdjmm")
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    singleLine = true,
                    placeholder = { Text(stringResource(R.string.search_caught_notifications), color = Color.Gray) },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(6.dp))
                val shown = if (searchQuery.isBlank()) caught else caught.filter { item ->
                    val q = searchQuery.trim().lowercase()
                    item.appLabel.lowercase().contains(q) || item.title.lowercase().contains(q) || item.text.lowercase().contains(q)
                }
                if (searchQuery.isNotBlank()) {
                    Text(stringResource(R.string.fmt_n_of_m_match, shown.size, caught.size), color = Color(0xFF9CA3AF), fontSize = 11.sp)
                    Spacer(modifier = Modifier.height(4.dp))
                }
                if (shown.isEmpty()) {
                    Text(stringResource(R.string.nothing_caught_matches_that_search), color = Color(0xFF9CA3AF), fontSize = 12.sp)
                }
                shown.forEach { item ->
                    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(item.appLabel, color = sovereignAccent, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                            Text(fmt.format(java.util.Date(item.time)), color = Color(0xFF9CA3AF), fontSize = 11.sp)
                        }
                        if (item.title.isNotEmpty()) {
                            Text(item.title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        }
                        if (item.text.isNotEmpty()) {
                            Text(item.text, color = Color(0xFFD1D5DB), fontSize = 12.sp, maxLines = 3)
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(4.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(
                    onClick = { refresh() },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A35)),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text(stringResource(R.string.refresh), fontSize = 12.sp, color = Color.White)
                }
                if (caught.isNotEmpty()) {
                    Button(
                        onClick = {
                            NotificationCatcherStore.clear(context)
                            refresh()
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A35)),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(stringResource(R.string.clear), fontSize = 12.sp, color = Color.White)
                    }
                }
            }
        }
    }
}



// Usage-access helpers shared by the Data and Cache cards. Both read Android's
// usage-stats service, which only answers after the user grants Usage access in
// Settings - until then the cards say so and offer the button.
fun usageAccessGranted(context: Context): Boolean {
    return try {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as android.app.AppOpsManager
        val mode = if (android.os.Build.VERSION.SDK_INT >= 29) {
            appOps.unsafeCheckOpNoThrow(android.app.AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), context.packageName)
        } else {
            @Suppress("DEPRECATION")
            appOps.checkOpNoThrow(android.app.AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), context.packageName)
        }
        mode == android.app.AppOpsManager.MODE_ALLOWED
    } catch (e: Exception) { false }
}

fun sovereignInstalledPackages(context: Context): List<android.content.pm.PackageInfo> {
    val pm = context.packageManager
    return try {
        if (android.os.Build.VERSION.SDK_INT >= 33) pm.getInstalledPackages(android.content.pm.PackageManager.PackageInfoFlags.of(0))
        else @Suppress("DEPRECATION") pm.getInstalledPackages(0)
    } catch (e: Exception) { emptyList() }
}

fun fmtBytes(bytes: Long): String {
    return when {
        bytes >= 1_000_000_000L -> String.format(java.util.Locale.US, "%.1f GB", bytes / 1_000_000_000.0)
        bytes >= 1_000_000L -> String.format(java.util.Locale.US, "%.0f MB", bytes / 1_000_000.0)
        bytes >= 1_000L -> String.format(java.util.Locale.US, "%.0f KB", bytes / 1_000.0)
        else -> "$bytes B"
    }
}

data class DataApp(val label: String, val pkg: String, val mobile: Long, val wifi: Long)

fun scanDataUsage(context: Context): List<DataApp> {
    val pm = context.packageManager
    val byUid = HashMap<Int, LongArray>()
    val cal = java.util.Calendar.getInstance().apply {
        set(java.util.Calendar.DAY_OF_MONTH, 1)
        set(java.util.Calendar.HOUR_OF_DAY, 0)
        set(java.util.Calendar.MINUTE, 0)
        set(java.util.Calendar.SECOND, 0)
        set(java.util.Calendar.MILLISECOND, 0)
    }
    val start = cal.timeInMillis
    val end = System.currentTimeMillis()
    val nsm = context.getSystemService(Context.NETWORK_STATS_SERVICE) as android.app.usage.NetworkStatsManager
    fun collect(type: Int, idx: Int) {
        try {
            val stats = nsm.querySummary(type, null, start, end)
            val bucket = android.app.usage.NetworkStats.Bucket()
            while (stats.hasNextBucket()) {
                stats.getNextBucket(bucket)
                val arr = byUid.getOrPut(bucket.uid) { LongArray(2) }
                arr[idx] += bucket.rxBytes + bucket.txBytes
            }
            stats.close()
        } catch (e: Exception) { }
    }
    @Suppress("DEPRECATION")
    collect(android.net.ConnectivityManager.TYPE_MOBILE, 0)
    @Suppress("DEPRECATION")
    collect(android.net.ConnectivityManager.TYPE_WIFI, 1)
    val out = ArrayList<DataApp>()
    for ((uid, arr) in byUid) {
        if (arr[0] + arr[1] <= 0L) continue
        val pkgs = try { pm.getPackagesForUid(uid) } catch (e: Exception) { null }
        val pkg = pkgs?.firstOrNull()
        val label = when {
            pkg == null -> if (uid == 1000) tr(R.string.auto_android_system) else tr(R.string.auto_system, uid)
            else -> try { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() } catch (e: Exception) { pkg }
        }
        out.add(DataApp(label, pkg ?: "uid:$uid", arr[0], arr[1]))
    }
    return out.sortedByDescending { it.mobile + it.wifi }
}

@Composable
fun DataUsageCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var expanded by remember { mutableStateOf(false) }
    var granted by remember { mutableStateOf(usageAccessGranted(context)) }
    var apps by remember { mutableStateOf<List<DataApp>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    fun load() {
        granted = usageAccessGranted(context)
        if (!granted) return
        loading = true
        scope.launch {
            apps = withContext(Dispatchers.Default) { scanDataUsage(context) }
            loading = false
        }
    }
    LaunchedEffect(expanded) { if (expanded) load() }
    val total = apps.sumOf { it.mobile + it.wifi }
    InfoCard(stringResource(R.string.lbl_data_hogs)) {
        Text(
            stringResource(R.string.which_apps_used_your_data_this_month_mobile_and),
            color = Color(0xFF9CA3AF), fontSize = 12.sp
        )
        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth().clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp)).clickable {
                expanded = !expanded
                if (expanded) load()
            }.padding(vertical = 8.dp, horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(text = if (expanded) "v" else ">", color = sovereignAccent, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.width(10.dp))
            Column {
                Text(text = stringResource(R.string.results), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text(
                    text = when {
                        !granted -> tr(R.string.sv_needs_usage_access_to_read_per)
                        loading -> tr(R.string.sv_reading_this_month)
                        apps.isEmpty() -> tr(R.string.sv_no_data_recorded_this_month)
                        else -> tr(R.string.sv_this_month_across_apps, fmtBytes(total), apps.size)
                    },
                    color = Color(0xFF9CA3AF), fontSize = 12.sp
                )
            }
        }
        if (expanded) {
            if (!granted) {
                Text(stringResource(R.string.android_only_shares_per_app_data_use_after_you_g), color = Color.White, fontSize = 13.sp)
                TextButton(onClick = {
                    try { context.startActivity(Intent(android.provider.Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Exception) { }
                }) { Text(stringResource(R.string.grant_usage_access), color = sovereignAccent) }
            } else if (!loading && apps.isEmpty()) {
                Text(stringResource(R.string.android_has_no_per_app_data_recorded_for_this_mo), color = Color.White, fontSize = 13.sp)
            } else {
                apps.take(12).forEach { a ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(a.label, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                            Text(stringResource(R.string.fmt_mobile_wifi, fmtBytes(a.mobile), fmtBytes(a.wifi)), color = Color(0xFF9CA3AF), fontSize = 11.sp)
                        }
                        Text(fmtBytes(a.mobile + a.wifi), color = sovereignAccent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

data class CacheApp(val label: String, val pkg: String, val cacheBytes: Long, val dataBytes: Long)

fun scanCacheSizes(context: Context): List<CacheApp> {
    val pm = context.packageManager
    val ssm = context.getSystemService(Context.STORAGE_STATS_SERVICE) as android.app.usage.StorageStatsManager
    val out = ArrayList<CacheApp>()
    for (pkgInfo in sovereignInstalledPackages(context)) {
        try {
            val appInfo = pkgInfo.applicationInfo ?: continue
            val stats = ssm.queryStatsForUid(android.os.storage.StorageManager.UUID_DEFAULT, appInfo.uid)
            if (stats.cacheBytes > 1024 * 1024) {
                val label = try { pm.getApplicationLabel(appInfo).toString() } catch (e: Exception) { pkgInfo.packageName }
                out.add(CacheApp(label, pkgInfo.packageName, stats.cacheBytes, stats.dataBytes))
            }
        } catch (e: Exception) { }
    }
    return out.sortedByDescending { it.cacheBytes }
}

@Composable
fun CacheSizesCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var expanded by remember { mutableStateOf(false) }
    var granted by remember { mutableStateOf(usageAccessGranted(context)) }
    var apps by remember { mutableStateOf<List<CacheApp>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    fun load() {
        granted = usageAccessGranted(context)
        if (!granted) return
        loading = true
        scope.launch {
            apps = withContext(Dispatchers.Default) { scanCacheSizes(context) }
            loading = false
        }
    }
    LaunchedEffect(expanded) { if (expanded) load() }
    val totalCache = apps.sumOf { it.cacheBytes }
    InfoCard(stringResource(R.string.lbl_cache_hogs)) {
        Text(
            stringResource(R.string.which_apps_are_sitting_on_the_biggest_caches_rea),
            color = Color(0xFF9CA3AF), fontSize = 12.sp
        )
        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth().clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp)).clickable {
                expanded = !expanded
                if (expanded) load()
            }.padding(vertical = 8.dp, horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(text = if (expanded) "v" else ">", color = sovereignAccent, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.width(10.dp))
            Column {
                Text(text = stringResource(R.string.results), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text(
                    text = when {
                        !granted -> tr(R.string.sv_needs_usage_access_to_read_cache)
                        loading -> tr(R.string.sv_measuring_caches)
                        apps.isEmpty() -> tr(R.string.sv_no_app_caches_over_1_mb)
                        else -> tr(R.string.sv_of_cache_across_apps, fmtBytes(totalCache), apps.size)
                    },
                    color = Color(0xFF9CA3AF), fontSize = 12.sp
                )
            }
        }
        if (expanded) {
            if (!granted) {
                Text(stringResource(R.string.android_only_shares_app_storage_sizes_after_you), color = Color.White, fontSize = 13.sp)
                TextButton(onClick = {
                    try { context.startActivity(Intent(android.provider.Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Exception) { }
                }) { Text(stringResource(R.string.grant_usage_access), color = sovereignAccent) }
            } else if (!loading && apps.isEmpty()) {
                Text(stringResource(R.string.nothing_over_1_mb_right_now), color = Color.White, fontSize = 13.sp)
            } else {
                apps.take(12).forEach { a ->
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 4.dp).clickable {
                            try {
                                context.startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS).setData(android.net.Uri.parse("package:" + a.pkg)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                            } catch (e: Exception) { }
                        },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(a.label, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                            Text(stringResource(R.string.fmt_data_bytes, fmtBytes(a.dataBytes)), color = Color(0xFF9CA3AF), fontSize = 11.sp)
                        }
                        Text(fmtBytes(a.cacheBytes), color = sovereignAccent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

// Clipboard Guard (founder list, Nov 30, 2026): shows what is on the clipboard -
// the thing any app could read - and wipes it 30 seconds after it lands. Honest
// limit, stated in the card: Android only lets an app touch the clipboard while
// that app is open, so the Guard watches while Sovereign is open.
@Composable
fun ClipboardGuardCard() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE) }
    var expanded by remember { mutableStateOf(false) }
    var autoClear by remember { mutableStateOf(prefs.getBoolean("clipboard_guard_autoclear", true)) }
    var delaySec by remember { mutableStateOf(prefs.getInt("clipboard_guard_delay_sec", 30)) }
    var clipText by remember { mutableStateOf<String?>(null) }
    var clipSince by remember { mutableStateOf(0L) }
    var note by remember { mutableStateOf("") }
    val cm = remember { context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager }
    fun readClip(): String? {
        return try {
            val clip = cm.primaryClip ?: return null
            if (clip.itemCount == 0) return null
            clip.getItemAt(0)?.coerceToText(context)?.toString()?.takeIf { it.isNotEmpty() }
        } catch (e: Exception) { null }
    }
    fun clearClip() {
        try {
            if (android.os.Build.VERSION.SDK_INT >= 28) cm.clearPrimaryClip()
            else cm.setPrimaryClip(android.content.ClipData.newPlainText("", ""))
        } catch (e: Exception) { }
        clipText = null
        clipSince = 0L
    }
    LaunchedEffect(autoClear) {
        while (true) {
            val current = readClip()
            if (current != clipText) {
                clipText = current
                clipSince = if (current != null) System.currentTimeMillis() else 0L
                if (current != null) note = ""
            }
            if (autoClear && current != null && clipSince > 0 && System.currentTimeMillis() - clipSince >= delaySec * 1000L) {
                clearClip()
                note = tr(R.string.sv_clipboard_auto_cleared)
            }
            kotlinx.coroutines.delay(3000)
        }
    }
    val secondsLeft = if (clipText != null && clipSince > 0 && autoClear)
        (delaySec - (System.currentTimeMillis() - clipSince) / 1000).coerceAtLeast(0) else -1L
    val delayLabel = when (delaySec) { 30 -> tr(R.string.auto_30_seconds); 60 -> tr(R.string.auto_1_minute); 300 -> tr(R.string.auto_5_minutes); else -> tr(R.string.auto_seconds, delaySec) }
    InfoCard(stringResource(R.string.lbl_clipboard_guard)) {
        Text(
            stringResource(R.string.fmt_clipboard_explain, delayLabel),
            color = Color(0xFF9CA3AF), fontSize = 12.sp
        )
        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth().clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp)).clickable { expanded = !expanded }.padding(vertical = 8.dp, horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(text = if (expanded) "v" else ">", color = sovereignAccent, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.width(10.dp))
            Column {
                Text(text = stringResource(R.string.clipboard), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text(
                    text = when {
                        note.isNotEmpty() -> note
                        clipText == null -> tr(R.string.auto_clipboard_is_empty)
                        autoClear && secondsLeft >= 0 -> tr(R.string.sv_clipboard_has_text_wiping_in_s, secondsLeft)
                        else -> tr(R.string.sv_clipboard_has_text)
                    },
                    color = Color(0xFF9CA3AF), fontSize = 12.sp
                )
            }
        }
        if (expanded) {
            if (clipText != null) {
                Text(stringResource(R.string.on_the_clipboard_now), color = Color(0xFF9CA3AF), fontSize = 12.sp)
                Text(clipText!!.take(160), color = Color.White, fontSize = 13.sp, maxLines = 3)
                Spacer(modifier = Modifier.height(6.dp))
            } else {
                Text(stringResource(R.string.nothing_on_the_clipboard_right_now), color = Color.White, fontSize = 13.sp)
            }
            Spacer(modifier = Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.auto_clear_clipboard), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Text(stringResource(R.string.fmt_wipes_copied, delayLabel), color = Color(0xFF9CA3AF), fontSize = 11.sp)
                }
                Switch(checked = autoClear, onCheckedChange = {
                    autoClear = it
                    prefs.edit().putBoolean("clipboard_guard_autoclear", it).apply()
                })
            }
            if (autoClear) {
                Spacer(modifier = Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.wipe_after), color = Color(0xFF9CA3AF), fontSize = 12.sp)
                    Spacer(modifier = Modifier.width(8.dp))
                    for (sec in listOf(30, 60, 300)) {
                        val lbl = when (sec) { 30 -> "30s"; 60 -> "1m"; else -> "5m" }
                        TextButton(onClick = {
                            delaySec = sec
                            prefs.edit().putInt("clipboard_guard_delay_sec", sec).apply()
                        }) {
                            Text(lbl, color = if (delaySec == sec) sovereignAccent else Color(0xFF9CA3AF), fontWeight = if (delaySec == sec) FontWeight.Bold else FontWeight.Normal)
                        }
                    }
                }
            }
            if (clipText != null) {
                TextButton(onClick = { clearClip(); note = tr(R.string.sv_clipboard_cleared) }) { Text(stringResource(R.string.clear_now), color = sovereignAccent) }
            }
        }
    }
}

// Permission Auditor (founder pick, Nov 30, 2026): every app holding a
// dangerous (runtime) permission right now, read live from PackageManager.
// Grouped by permission; tapping an app opens its system details page,
// where the user revokes it themselves. Read-only - Sovereign never
// changes another app's permissions.
data class AuditApp(val label: String, val packageName: String)
data class AuditGroup(val title: String, val apps: List<AuditApp>)

fun scanDangerousPermissions(context: Context, includeSystem: Boolean): List<AuditGroup> {
    val pm = context.packageManager
    val groups: List<Pair<String, List<String>>> = listOf(
        "Camera" to listOf(android.Manifest.permission.CAMERA),
        "Microphone" to listOf(android.Manifest.permission.RECORD_AUDIO),
        "Location" to listOf(
            android.Manifest.permission.ACCESS_FINE_LOCATION,
            android.Manifest.permission.ACCESS_COARSE_LOCATION
        ),
        "Contacts" to listOf(android.Manifest.permission.READ_CONTACTS),
        "Text messages" to listOf(
            android.Manifest.permission.READ_SMS,
            android.Manifest.permission.RECEIVE_SMS,
            android.Manifest.permission.SEND_SMS
        ),
        "Call log" to listOf(android.Manifest.permission.READ_CALL_LOG),
        "Phone" to listOf(
            android.Manifest.permission.READ_PHONE_STATE,
            android.Manifest.permission.CALL_PHONE
        ),
        "Photos & files" to listOf(
            android.Manifest.permission.READ_MEDIA_IMAGES,
            android.Manifest.permission.READ_MEDIA_VIDEO,
            android.Manifest.permission.READ_EXTERNAL_STORAGE
        ),
        "Body sensors" to listOf(android.Manifest.permission.BODY_SENSORS)
    )
    val byGroup = groups.associate { it.first to mutableListOf<AuditApp>() }
    val packages = try {
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            pm.getInstalledPackages(android.content.pm.PackageManager.PackageInfoFlags.of(android.content.pm.PackageManager.GET_PERMISSIONS.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.getInstalledPackages(android.content.pm.PackageManager.GET_PERMISSIONS)
        }
    } catch (e: Exception) {
        emptyList()
    }
    for (pkg in packages) {
        if (!includeSystem) {
            val ai = pkg.applicationInfo
            if (ai != null && (ai.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0) continue
        }
        val requested = pkg.requestedPermissions ?: continue
        val flags = pkg.requestedPermissionsFlags ?: continue
        val granted = HashSet<String>()
        for (i in requested.indices) {
            if (flags[i] and android.content.pm.PackageInfo.REQUESTED_PERMISSION_GRANTED != 0) {
                granted.add(requested[i])
            }
        }
        if (granted.isEmpty()) continue
        val label = try {
            pm.getApplicationLabel(pkg.applicationInfo!!).toString()
        } catch (e: Exception) {
            pkg.packageName
        }
        for ((title, perms) in groups) {
            if (perms.any { it in granted }) {
                byGroup[title]?.add(AuditApp(label, pkg.packageName))
            }
        }
    }
    return groups.map { (title, _) ->
        AuditGroup(title, byGroup[title]!!.sortedBy { it.label.lowercase() })
    }.filter { it.apps.isNotEmpty() }
}

@Composable
fun PermissionAuditorCard() {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    var auditGroups by remember { mutableStateOf<List<AuditGroup>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var scanning by remember { mutableStateOf(false) }
    var showSystem by remember { mutableStateOf(false) }
    var auditorExpanded by remember { mutableStateOf(false) }

    fun refresh(includeSystem: Boolean = showSystem) {
        scanning = true
        coroutineScope.launch {
            auditGroups = withContext(Dispatchers.Default) { scanDangerousPermissions(context, includeSystem) }
            loaded = true
            scanning = false
        }
    }

    LaunchedEffect(Unit) { refresh() }

    InfoCard(stringResource(R.string.lbl_permission_auditor)) {
        Text(
            stringResource(R.string.apps_holding_dangerous_permissions_right_now_rea),
            color = Color(0xFF9CA3AF), fontSize = 12.sp
        )
        Spacer(modifier = Modifier.height(8.dp))
        val totalApps = auditGroups.flatMap { g -> g.apps.map { it.packageName } }.toSet().size
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp))
                .clickable { auditorExpanded = !auditorExpanded }
                .padding(vertical = 8.dp, horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(text = if (auditorExpanded) "v" else ">", color = sovereignAccent, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.width(10.dp))
            Column {
                Text(text = stringResource(R.string.results), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text(
                    text = when {
                        !loaded || scanning -> tr(R.string.scanning)
                        auditGroups.isEmpty() -> tr(R.string.sv_no_dangerous_permissions_held)
                        else -> tr(R.string.sv_apps_hold_dangerous_permissions, totalApps)
                    },
                    color = Color(0xFF9CA3AF), fontSize = 12.sp
                )
            }
        }
        if (auditorExpanded) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.include_system_apps), color = Color.White, fontSize = 13.sp)
                    Text(stringResource(R.string.off_only_apps_you_installed_on_everything_includ), color = Color(0xFF9CA3AF), fontSize = 11.sp)
                }
                Switch(
                    checked = showSystem,
                    onCheckedChange = { v ->
                        showSystem = v
                        refresh(v)
                    }
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            if (!loaded || scanning) {
                Text(stringResource(R.string.scanning), color = Color(0xFF9CA3AF), fontSize = 12.sp)
            } else if (auditGroups.isEmpty()) {
                Text(stringResource(R.string.no_app_holds_a_dangerous_permission_clean_phone), color = Color(0xFF4ADE80), fontSize = 12.sp)
            } else {
                auditGroups.forEach { group ->
                    Text(
                        "${locStatus(LocalContext.current, group.title)} · ${group.apps.size}",
                        color = sovereignAccent, fontSize = 12.sp, fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    group.apps.forEach { app ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    try {
                                        val intent = android.content.Intent(
                                            android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                            android.net.Uri.parse("package:${app.packageName}")
                                        ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                                        context.startActivity(intent)
                                    } catch (e: Exception) { }
                                }
                                .padding(vertical = 3.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(app.label, color = Color.White, fontSize = 13.sp)
                                Text(app.packageName, color = Color(0xFF9CA3AF), fontSize = 11.sp)
                            }
                            Text(stringResource(R.string.open_3), color = Color(0xFF9CA3AF), fontSize = 12.sp)
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                }
            }
            Spacer(modifier = Modifier.height(4.dp))
            Button(
                onClick = { refresh() },
                enabled = !scanning,
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A35)),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(if (scanning) tr(R.string.scanning) else tr(R.string.refresh), fontSize = 12.sp, color = Color.White)
            }
        }
    }
}

@Composable
fun ShizukuAppsCard() {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    var apps by remember { mutableStateOf<List<Stage3Shizuku.ClientApp>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var scanning by remember { mutableStateOf(false) }
    var events by remember { mutableStateOf<List<Stage3Shizuku.ServerEvent>>(emptyList()) }
    var query by remember { mutableStateOf("") }

    // What the list below shows: the full scan filtered by the search
    // text (app label or package name), ordered granted first, then
    // denied, then never asked (unknown last), alphabetical by label
    // inside each group. The summary counts above stay computed from
    // the full unfiltered list.
    val stateRank = mapOf("Granted" to 0, "Denied" to 1, "Never asked" to 2, "Unknown" to 3)
    val visibleApps = apps
        .filter { app ->
            val q = query.trim().lowercase()
            q.isEmpty() || app.label.lowercase().contains(q) || app.packageName.lowercase().contains(q)
        }
        .sortedWith(compareBy({ stateRank[it.state] ?: 4 }, { it.label.lowercase() }))

    fun refresh() {
        scanning = true
        coroutineScope.launch {
            apps = Stage3Shizuku.listClientApps(context)
            events = try { Stage3Shizuku.readEvents() } catch (e: Exception) { emptyList() }
            loaded = true
            scanning = false
        }
    }

    LaunchedEffect(Unit) { refresh() }

    InfoCard(stringResource(R.string.lbl_shizuku_apps)) {
        Text(
            stringResource(R.string.installed_apps_that_speak_the_shizuku_api_and_wh),
            color = Color(0xFF9CA3AF), fontSize = 12.sp
        )
        Spacer(modifier = Modifier.height(8.dp))
        if (apps.isNotEmpty()) {
            val parts = listOf("Granted", "Denied", "Never asked", "Unknown").mapNotNull { st ->
                val n = apps.count { it.state == st }
                if (n > 0) "$n " + locStatus(context, st).lowercase() else null
            }
            if (parts.isNotEmpty()) {
                Text(parts.joinToString(" \u00b7 "), color = Color(0xFF9CA3AF), fontSize = 11.sp)
                Spacer(modifier = Modifier.height(6.dp))
            }
        }
        if (!loaded || scanning) {
            Text(stringResource(R.string.scanning), color = Color(0xFF9CA3AF), fontSize = 12.sp)
        } else if (apps.isEmpty()) {
            Text(stringResource(R.string.no_shizuku_apps_installed), color = Color(0xFF9CA3AF), fontSize = 12.sp)
        } else {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text(stringResource(R.string.search_apps_2), color = Color(0xFF9A97A3)) },
                singleLine = true,
                shape = RoundedCornerShape(8.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = Color(0xFF1D1D23),
                    unfocusedContainerColor = Color(0xFF1D1D23),
                    focusedBorderColor = Color(0xFFFF7A1A),
                    unfocusedBorderColor = Color(0xFF26262E),
                    focusedTextColor = Color(0xFFE8E6E3),
                    unfocusedTextColor = Color(0xFFE8E6E3)
                )
            )
            Spacer(modifier = Modifier.height(8.dp))
            if (visibleApps.isEmpty()) {
                Text(stringResource(R.string.no_apps_match_your_search), color = Color(0xFF9CA3AF), fontSize = 12.sp)
            }
            visibleApps.forEach { app ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(app.label, color = Color.White, fontSize = 13.sp)
                        Text(app.packageName, color = Color(0xFF9CA3AF), fontSize = 11.sp)
                    }
                    val stateColor = when (app.state) {
                        "Granted" -> Color(0xFF4ADE80)
                        "Denied" -> Color(0xFFF87171)
                        "Unknown" -> Color(0xFFF59E0B)
                        else -> Color(0xFF9CA3AF)
                    }
                    Text(locStatus(context, app.state), color = stateColor, fontSize = 12.sp)
                    if (app.state == "Granted" || app.state == "Denied") {
                        TextButton(onClick = {
                            coroutineScope.launch {
                                if (Stage3Shizuku.revokeGrant(app.uid)) refresh()
                            }
                        }) {
                            Text(
                                if (app.state == "Granted") tr(R.string.revoke) else tr(R.string.clear),
                                fontSize = 11.sp, color = Color(0xFFF59E0B)
                            )
                        }
                    }
                }
                FlowRow(verticalArrangement = Arrangement.spacedBy(6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = {
                        val launch = context.packageManager.getLaunchIntentForPackage(app.packageName)
                        if (launch != null) {
                            launch.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                            context.startActivity(launch)
                        }
                    }) { Text(stringResource(R.string.open), fontSize = 11.sp, color = Color(0xFF9CA3AF)) }
                    TextButton(onClick = {
                        val info = android.content.Intent(
                            android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.parse("package:" + app.packageName)
                        )
                        info.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                        context.startActivity(info)
                    }) { Text(stringResource(R.string.app_info), fontSize = 11.sp, color = Color(0xFF9CA3AF)) }
                    TextButton(onClick = {
                        coroutineScope.launch {
                            RootShell.execute("am force-stop " + app.packageName)
                        }
                    }) { Text(stringResource(R.string.force_stop), fontSize = 11.sp, color = Color(0xFFF87171)) }
                }
                Spacer(modifier = Modifier.height(6.dp))
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        Button(
            onClick = { refresh() },
            enabled = !scanning,
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A35)),
            shape = RoundedCornerShape(8.dp)
        ) {
            Text(if (scanning) tr(R.string.scanning) else tr(R.string.refresh), fontSize = 12.sp, color = Color.White)
        }
        Spacer(modifier = Modifier.height(10.dp))
        Text(stringResource(R.string.server_events), color = Color.White, fontSize = 13.sp)
        Spacer(modifier = Modifier.height(4.dp))
        if (events.isEmpty()) {
            Text(
                stringResource(R.string.no_server_events_logged_yet_or_the_lane_is_not_c),
                color = Color(0xFF9CA3AF), fontSize = 11.sp
            )
        } else {
            val fmt = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US)
            events.take(12).forEach { ev ->
                Text(
                    fmt.format(java.util.Date(ev.timeMs)) + "  " + ev.type + "  " + ev.detail,
                    color = Color(0xFF9CA3AF), fontSize = 11.sp
                )
                Spacer(modifier = Modifier.height(2.dp))
            }
        }
    }
}

@Composable
fun FoxlinkGuidedStartCard(
    isRooted: Boolean,
    onRefreshState: () -> Unit
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    val prefs = remember { context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE) }
    var isPaired by remember { mutableStateOf(prefs.getBoolean("shizuku_wireless_paired", false)) }

    val wirelessStatus by WirelessDebuggingManager.status.collectAsState()

    var showManualFallback by remember { mutableStateOf(true) }
    var pairingPort by remember { mutableStateOf("") }
    var pairingCode by remember { mutableStateOf("") }
    var connectPort by remember { mutableStateOf("") }

    var manualPairingStatus by remember { mutableStateOf<String?>(null) }
    var manualConnectStatus by remember { mutableStateOf<String?>(null) }

    // Round 9 (Foxlink root-cause fix): on Android 13+, NSD discovery
    // silently returns nothing without NEARBY_WIFI_DEVICES - the
    // pairing service is never found and nothing says why. Ask as
    // part of arming, and surface a denial honestly (below).
    var nearbyDenied by remember { mutableStateOf(false) }
    var notifDenied by remember { mutableStateOf(false) }
    var localNetDenied by remember { mutableStateOf(false) }
    var searchingLong by remember { mutableStateOf(false) }

    // Android 17 (API 36+): ACCESS_LOCAL_NETWORK is a third, separate
    // gate - without it discovery hears nothing at all, silently
    // (proven 2026-11-25). It is the LAST link in the arm chain: ask
    // for it right before discovery starts, never arm without it.
    val localNetworkPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            localNetDenied = false
            WirelessDebuggingManager.startPairingDiscovery(context, coroutineScope)
        } else {
            localNetDenied = true
        }
    }

    // Same gate on the paired path: Retry Auto-Connect asks first,
    // then starts connect discovery on grant.
    val localNetworkConnectLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            localNetDenied = false
            WirelessDebuggingManager.startConnectDiscovery(context, coroutineScope, onRefreshState)
        } else {
            localNetDenied = true
            WirelessDebuggingManager.setStatus(
                WirelessStatus.Failed(WirelessDebuggingManager.LOCAL_NETWORK_DENIED_REASON)
            )
        }
    }

    val nearbyPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            nearbyDenied = false
            if (!WirelessDebuggingManager.localNetworkGranted(context)) {
                localNetworkPermissionLauncher.launch(android.Manifest.permission.ACCESS_LOCAL_NETWORK)
            } else {
                WirelessDebuggingManager.startPairingDiscovery(context, coroutineScope)
            }
        } else {
            nearbyDenied = true
        }
    }

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        notifDenied = !isGranted
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(android.Manifest.permission.NEARBY_WIFI_DEVICES) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            nearbyPermissionLauncher.launch(android.Manifest.permission.NEARBY_WIFI_DEVICES)
        } else if (!WirelessDebuggingManager.localNetworkGranted(context)) {
            localNetworkPermissionLauncher.launch(android.Manifest.permission.ACCESS_LOCAL_NETWORK)
        } else {
            WirelessDebuggingManager.startPairingDiscovery(context, coroutineScope)
        }
    }

    LaunchedEffect(isPaired) {
        if (isPaired) {
            WirelessDebuggingManager.startConnectDiscovery(context, coroutineScope, onRefreshState)
        }
    }

    // Round 12 (founder, Oct 29: a silent spinner makes people give
    // up on the app): a search still empty after 30 seconds gets an
    // honest explanation under the status line instead of spinning
    // forever. Almost never a dead listener - it is a target whose
    // wireless debugging is off, whose pairing screen is not open,
    // or that sits on a different Wi-Fi network.
    LaunchedEffect(wirelessStatus) {
        searchingLong = false
        if (wirelessStatus is WirelessStatus.Searching) {
            kotlinx.coroutines.delay(30000)
            searchingLong = true
        }
    }

    InfoCard(stringResource(R.string.lbl_foxlink)) {
        Text(
            text = stringResource(R.string.sovereign_s_own_wireless_bridge_pair_once_with_w),
            color = Color.Gray,
            fontSize = 12.sp
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.start_via_wireless_debugging),
            color = Color.White,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(8.dp))

        // Step 1: Open Wireless debugging settings
        Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            Text(
                text = stringResource(R.string.s_1_open_wireless_debugging_settings),
                color = Color(0xFFE0E7FF),
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
            Spacer(modifier = Modifier.height(4.dp))
            Button(
                onClick = {
                    val intent = Intent("android.settings.APPLICATION_DEVELOPMENT_SETTINGS")
                    try {
                        context.startActivity(intent)
                    } catch (e: Exception) {
                        try {
                            context.startActivity(Intent("android.settings.DEVELOPMENT_SETTINGS"))
                        } catch (e2: Exception) {
                            try {
                                context.startActivity(Intent("android.settings.SETTINGS"))
                            } catch (e3: Exception) {
                                Toast.makeText(context, context.getString(R.string.settings_not_found), Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF2A2A35),
                    contentColor = Color.White
                ),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(text = stringResource(R.string.open_wireless_debugging_settings), fontSize = 12.sp, color = sovereignAccent, fontWeight = FontWeight.Bold, maxLines = 1)
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        // Step 2: Auto mDNS Pairing & Connect Flow
        if (!isPaired) {
            Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Text(
                    text = stringResource(R.string.s_2_pair_device_mdns_auto_discovery),
                    color = Color(0xFFE0E7FF),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = stringResource(R.string.arm_pairing_first_then_open_pair_device_with_pai),
                    color = Color.Gray,
                    fontSize = 11.sp
                )
                Spacer(modifier = Modifier.height(6.dp))

                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    itemVerticalAlignment = Alignment.CenterVertically, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(
                        onClick = {
                            if (Build.VERSION.SDK_INT >= 33 &&
                                context.checkSelfPermission(android.Manifest.permission.NEARBY_WIFI_DEVICES) != android.content.pm.PackageManager.PERMISSION_GRANTED
                            ) {
                                nearbyPermissionLauncher.launch(android.Manifest.permission.NEARBY_WIFI_DEVICES)
                            } else if (Build.VERSION.SDK_INT >= 33 &&
                                context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
                            ) {
                                notifPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                            } else if (!WirelessDebuggingManager.localNetworkGranted(context)) {
                                localNetworkPermissionLauncher.launch(android.Manifest.permission.ACCESS_LOCAL_NETWORK)
                            } else {
                                nearbyDenied = false
                                notifDenied = false
                                localNetDenied = false
                                WirelessDebuggingManager.startPairingDiscovery(context, coroutineScope)
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = sovereignAccent, contentColor = Color.White),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(
                            text = when (wirelessStatus) {
                                is WirelessStatus.Searching -> tr(R.string.auto_searching)
                                is WirelessStatus.Pairing -> tr(R.string.auto_pairing)
                                else -> tr(R.string.sv_arm_pairing)
                            },
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                    }

                    TextButton(onClick = { showManualFallback = !showManualFallback }) {
                        Text(
                            text = if (showManualFallback) tr(R.string.sv_hide_manual) else tr(R.string.sv_manual_fallback),
                            color = sovereignAccent,
                            fontSize = 11.sp,
                            maxLines = 1
                        )
                    }
                }

                // Status display
                val statusText = when (val s = wirelessStatus) {
                    is WirelessStatus.Idle -> tr(R.string.sov2_idle)
                    is WirelessStatus.Searching -> tr(R.string.sv_searching_for_wireless_debugging_service)
                    is WirelessStatus.FoundPairing -> tr(R.string.sv_found_pairing_service_on_enter_the, s.host, s.port)
                    is WirelessStatus.Pairing -> tr(R.string.sv_pairing_with_device)
                    is WirelessStatus.Paired -> tr(R.string.paired)
                    is WirelessStatus.FoundConnect -> tr(R.string.sv_found_connect_service_on, s.host, s.port)
                    is WirelessStatus.Starting -> tr(R.string.sv_starting_foxlink)
                    is WirelessStatus.Connected -> tr(R.string.sov2_connected)
                    is WirelessStatus.PairingLost -> tr(R.string.sv_pairing_lost)
                    is WirelessStatus.Interrupted -> tr(R.string.sv_interrupted)
                    is WirelessStatus.Failed -> tr(R.string.sov2_failed, s.reason)
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = statusText,
                    color = when (wirelessStatus) {
                        is WirelessStatus.Failed, is WirelessStatus.PairingLost -> Color(0xFFF87171)
                        is WirelessStatus.Interrupted -> Color(0xFFFBBF24)
                        is WirelessStatus.Paired, is WirelessStatus.Connected -> Color(0xFF4ADE80)
                        else -> sovereignAccent
                    },
                    fontSize = 12.sp
                )
                // Founder fix 2026-12-09: when discovery finds the pairing
                // service, the code box belongs HERE on the card - not only
                // in a notification, and not buried in the manual fallback.
                if (wirelessStatus is WirelessStatus.FoundPairing) {
                    val found = wirelessStatus as WirelessStatus.FoundPairing
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = pairingCode,
                            onValueChange = { pairingCode = it },
                            label = { Text(stringResource(R.string.pairing_code), maxLines = 1) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                            textStyle = androidx.compose.ui.text.TextStyle(color = Color.White, fontSize = 14.sp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = Color.White, unfocusedTextColor = Color.White,
                                focusedBorderColor = sovereignAccent, unfocusedBorderColor = Color.Gray
                            )
                        )
                        Button(
                            onClick = {
                                val codeStr = pairingCode.trim()
                                if (codeStr.isEmpty()) {
                                    WirelessDebuggingManager.setStatus(
                                        WirelessStatus.Failed(tr(R.string.pa_enter_the_6_digit_code_first))
                                    )
                                    return@Button
                                }
                                WirelessDebuggingManager.setStatus(WirelessStatus.Pairing)
                                coroutineScope.launch(Dispatchers.IO) {
                                    val res = WirelessAdb.pairWithCode(context, found.host, found.port, codeStr)
                                    withContext(Dispatchers.Main) {
                                        if (res.isSuccess) {
                                            isPaired = true
                                            prefs.edit().putBoolean("shizuku_wireless_paired", true).apply()
                                            WirelessDebuggingManager.setStatus(WirelessStatus.Paired)
                                            WirelessDebuggingManager.cancelNotification(context)
                                            WirelessDebuggingManager.stopPairingDiscovery()
                                            WirelessDebuggingManager.startConnectDiscovery(
                                                context, coroutineScope
                                            ) { }
                                        } else {
                                            val err = res.exceptionOrNull()?.message ?: tr(R.string.sv_pairing_failed)
                                            WirelessDebuggingManager.setStatus(WirelessStatus.Failed(err))
                                        }
                                    }
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = sovereignAccent, contentColor = Color.White),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text(stringResource(R.string.pair), fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        }
                    }
                }
                if (wirelessStatus is WirelessStatus.Searching) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = stringResource(R.string.listening_on_this_wi_fi_foxlink_only_hears_a_pho),
                        color = Color.Gray,
                        fontSize = 11.sp
                    )
                }
                if (searchingLong) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = stringResource(R.string.still_nothing_after_30_seconds_usual_causes_wire),
                        color = Color(0xFFFBBF24),
                        fontSize = 11.sp
                    )
                }
                if (nearbyDenied) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = stringResource(R.string.nearby_devices_permission_is_off_u2014_android_h),
                        color = Color(0xFFF87171),
                        fontSize = 11.sp
                    )
                }
                if (notifDenied) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = stringResource(R.string.notifications_are_off_u2014_the_pairing_code_pro),
                        color = Color(0xFFF87171),
                        fontSize = 11.sp
                    )
                }
                if (localNetDenied) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = stringResource(R.string.local_network_permission_is_off_u2014_on_android),
                        color = Color(0xFFF87171),
                        fontSize = 11.sp
                    )
                }
            }
        } else {
            Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Text(
                    text = stringResource(R.string.s_2_foxlink_auto_connect_paired),
                    color = Color(0xFFE0E7FF),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Start,
                    itemVerticalAlignment = Alignment.CenterVertically, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(
                        onClick = {
                            if (!WirelessDebuggingManager.localNetworkGranted(context)) {
                                localNetworkConnectLauncher.launch(android.Manifest.permission.ACCESS_LOCAL_NETWORK)
                            } else {
                                localNetDenied = false
                                // A deliberate tap is the user's call to
                                // try again even from PairingLost: clear
                                // the terminal state so discovery may run.
                                if (wirelessStatus is WirelessStatus.PairingLost) {
                                    WirelessDebuggingManager.setStatus(WirelessStatus.Idle)
                                }
                                WirelessDebuggingManager.startConnectDiscovery(context, coroutineScope, onRefreshState)
                            }
                        }
                    ) {
                        Text(text = stringResource(R.string.retry_auto_connect), color = sovereignAccent, fontSize = 11.sp, maxLines = 1)
                    }
                    TextButton(
                        onClick = {
                            isPaired = false
                            prefs.edit().putBoolean("shizuku_wireless_paired", false).apply()
                            WirelessDebuggingManager.setStatus(WirelessStatus.Idle)
                        }
                    ) {
                        Text(text = stringResource(R.string.re_pair), color = sovereignAccent, fontSize = 11.sp, maxLines = 1)
                    }
                    TextButton(
                        onClick = {
                            coroutineScope.launch {
                                WirelessAdb.forgetIdentity(context)
                                isPaired = false
                                prefs.edit().putBoolean("shizuku_wireless_paired", false).apply()
                                WirelessDebuggingManager.setStatus(WirelessStatus.Idle)
                            }
                        }
                    ) {
                        FitText(text = stringResource(R.string.delete_pairing), color = Color(0xFFF87171), fontSize = 11.sp, maxLines = 1, softWrap = false)
                    }
                }

                val statusText = when (val s = wirelessStatus) {
                    is WirelessStatus.Searching -> tr(R.string.sv_searching_for_connect_service)
                    is WirelessStatus.FoundConnect -> tr(R.string.sv_discovered_connect_service_on, s.host, s.port)
                    is WirelessStatus.Starting -> tr(R.string.sv_connecting_foxlink)
                    is WirelessStatus.Connected -> tr(R.string.sov2_connected)
                    is WirelessStatus.PairingLost -> tr(R.string.sv_pairing_lost_wireless_debugging_refused_foxlink)
                    is WirelessStatus.Interrupted -> tr(R.string.sv_interrupted_can_t_reach_wireless_debugging)
                    is WirelessStatus.Failed -> tr(R.string.sov2_failed, s.reason)
                    else -> tr(R.string.sv_ready_to_auto_connect)
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = statusText,
                    color = when (wirelessStatus) {
                        is WirelessStatus.Failed, is WirelessStatus.PairingLost -> Color(0xFFF87171)
                        is WirelessStatus.Interrupted -> Color(0xFFFBBF24)
                        is WirelessStatus.Connected -> Color(0xFF4ADE80)
                        else -> sovereignAccent
                    },
                    fontSize = 12.sp
                )
                if (wirelessStatus is WirelessStatus.Searching) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = stringResource(R.string.looking_for_the_paired_phone_s_connect_service_i),
                        color = Color.Gray,
                        fontSize = 11.sp
                    )
                }

                TextButton(onClick = { showManualFallback = !showManualFallback }) {
                    Text(
                        text = if (showManualFallback) tr(R.string.sv_hide_manual) else tr(R.string.sv_manual_connect_fallback),
                        color = sovereignAccent,
                        fontSize = 11.sp,
                        maxLines = 1
                    )
                }
            }
        }

        // Manual Fallback Section (shown by default - pairing must never depend on discovery alone)
        if (showManualFallback) {
            Spacer(modifier = Modifier.height(8.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF1E1E24), shape = RoundedCornerShape(8.dp))
                    .padding(8.dp)
            ) {
                Text(
                    text = stringResource(R.string.manual_entry_fallback),
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
                Spacer(modifier = Modifier.height(6.dp))

                if (!isPaired) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = pairingPort,
                            onValueChange = { pairingPort = it },
                            label = { Text(stringResource(R.string.port), maxLines = 1) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                            textStyle = androidx.compose.ui.text.TextStyle(color = Color.White, fontSize = 12.sp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = Color.White, unfocusedTextColor = Color.White,
                                focusedBorderColor = sovereignAccent, unfocusedBorderColor = Color.Gray
                            )
                        )
                        OutlinedTextField(
                            value = pairingCode,
                            onValueChange = { pairingCode = it },
                            label = { Text(stringResource(R.string.code), maxLines = 1) },
                            singleLine = true,
                            modifier = Modifier.weight(1.2f),
                            textStyle = androidx.compose.ui.text.TextStyle(color = Color.White, fontSize = 12.sp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = Color.White, unfocusedTextColor = Color.White,
                                focusedBorderColor = sovereignAccent, unfocusedBorderColor = Color.Gray
                            )
                        )
                        Button(
                            onClick = {
                                val portInt = pairingPort.trim().toIntOrNull()
                                val codeStr = pairingCode.trim()
                                if (portInt == null || codeStr.isEmpty()) {
                                    manualPairingStatus = ("Error: " + tr(R.string.auto_invalid_port_or_code))
                                    return@Button
                                }
                                WirelessDebuggingManager.setStatus(WirelessStatus.Pairing)
                                coroutineScope.launch(Dispatchers.IO) {
                                    val res = WirelessAdb.pairWithCode(context, "127.0.0.1", portInt, codeStr)
                                    withContext(Dispatchers.Main) {
                                        if (res.isSuccess) {
                                            isPaired = true
                                            prefs.edit().putBoolean("shizuku_wireless_paired", true).apply()
                                            WirelessDebuggingManager.setStatus(WirelessStatus.Paired)
                                            manualPairingStatus = null
                                        } else {
                                            val err = res.exceptionOrNull()?.message ?: tr(R.string.sv_pairing_failed)
                                            WirelessDebuggingManager.setStatus(WirelessStatus.Failed(err))
                                            manualPairingStatus = err
                                        }
                                    }
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = sovereignAccent, contentColor = Color.White),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text(text = stringResource(R.string.pair), fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        }
                    }

                    if (manualPairingStatus != null) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(text = manualPairingStatus!!, color = Color(0xFFF87171), fontSize = 11.sp)
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = connectPort,
                            onValueChange = { connectPort = it },
                            label = { Text(stringResource(R.string.connect_port), maxLines = 1) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                            textStyle = androidx.compose.ui.text.TextStyle(color = Color.White, fontSize = 12.sp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = Color.White, unfocusedTextColor = Color.White,
                                focusedBorderColor = sovereignAccent, unfocusedBorderColor = Color.Gray
                            )
                        )
                        Button(
                            onClick = {
                                val portInt = connectPort.trim().toIntOrNull()
                                if (portInt == null) {
                                    manualConnectStatus = ("Error: " + tr(R.string.auto_invalid_connect_port))
                                    return@Button
                                }
                                WirelessDebuggingManager.connectAndVerifyLane(context, "127.0.0.1", portInt, coroutineScope, onRefreshState)
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = sovereignAccent, contentColor = Color.White),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text(text = stringResource(R.string.start), fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        }
                    }

                    if (manualConnectStatus != null) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(text = manualConnectStatus!!, color = Color(0xFFF87171), fontSize = 11.sp)
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = stringResource(R.string.s_3_spirit_link_updates_automatically_when_foxli),
                color = Color.Gray,
                fontSize = 12.sp
            )
        }
    }
}

// ---------- v44 cards (2026-11-30): Open Doors, Sideload Watch,
// ---------- Storage Breakdown. Plus the Clipboard Guard delay choice.

data class DoorCheck(val title: String, val detail: String, val holders: List<String>, val warn: Boolean)

fun scanOpenDoors(context: Context): List<DoorCheck> {
    val pm = context.packageManager
    fun label(pkg: String): String = try {
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    } catch (e: Exception) { pkg }
    fun isSystem(pkg: String): Boolean = try {
        (pm.getApplicationInfo(pkg, 0).flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0
    } catch (e: Exception) { false }
    val doors = ArrayList<DoorCheck>()
    val accRaw = android.provider.Settings.Secure.getString(context.contentResolver, android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: ""
    val accPkgs = accRaw.split(':').mapNotNull { it.substringBefore('/').takeIf { s -> s.isNotEmpty() } }.distinct()
    doors.add(DoorCheck(tr(R.string.sov2_accessibility_services), tr(R.string.sov2_can_read_your_screen_and_tap), accPkgs.map { label(it) }, accPkgs.any { !isSystem(it) }))
    val adminPkgs = try {
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as android.app.admin.DevicePolicyManager
        dpm.activeAdmins?.map { it.packageName }?.distinct() ?: emptyList()
    } catch (e: Exception) { emptyList() }
    doors.add(DoorCheck(tr(R.string.sov2_device_admins), tr(R.string.sov2_can_lock_the_phone_wipe_it), adminPkgs.map { label(it) }, adminPkgs.any { !isSystem(it) }))
    val userPkgs = try {
        pm.getInstalledApplications(0).filter { (it.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) == 0 }.map { it.packageName }
    } catch (e: Exception) { emptyList() }
    val overlay = ArrayList<String>()
    val unknown = ArrayList<String>()
    try {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as android.app.AppOpsManager
        for (pkg in userPkgs) {
            try {
                val uid = pm.getApplicationInfo(pkg, 0).uid
                if (appOps.unsafeCheckOpNoThrow("android:system_alert_window", uid, pkg) == android.app.AppOpsManager.MODE_ALLOWED) overlay.add(pkg)
                if (appOps.unsafeCheckOpNoThrow("android:request_install_packages", uid, pkg) == android.app.AppOpsManager.MODE_ALLOWED) unknown.add(pkg)
            } catch (e: Exception) { }
        }
    } catch (e: Exception) { }
    doors.add(DoorCheck(tr(R.string.sov2_draw_over_other_apps), tr(R.string.sov2_can_float_windows_over_anything_including), overlay.map { label(it) }, overlay.isNotEmpty()))
    doors.add(DoorCheck(tr(R.string.sov2_install_unknown_apps), tr(R.string.sov2_allowed_to_install_apps_that_come), unknown.map { label(it) }, unknown.isNotEmpty()))
    val nlRaw = android.provider.Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners") ?: ""
    val nlPkgs = nlRaw.split(':').mapNotNull { it.substringBefore('/').takeIf { s -> s.isNotEmpty() } }.distinct()
    doors.add(DoorCheck(tr(R.string.sov2_notification_listeners), tr(R.string.sov2_can_read_every_notification_you_get), nlPkgs.map { label(it) }, nlPkgs.any { !isSystem(it) }))
    return doors
}

// BREACH WATCH (v58): checks a password against the public breach records
// (Have I Been Pwned's Pwned Passwords) with k-anonymity: the password is
// hashed on this phone, only the first 5 characters of the hash are sent,
// and the match is made here - the password itself never leaves the phone.
// Free service, no key, no account. Returns how many times the password has
// appeared in known breaches, 0 when absent, null when the check failed.
fun pwnedPasswordCount(password: String): Long? {
    return try {
        val digest = java.security.MessageDigest.getInstance("SHA-1")
        val hash = digest.digest(password.toByteArray(Charsets.UTF_8)).joinToString("") { "%02X".format(it) }
        val prefix = hash.substring(0, 5)
        val suffix = hash.substring(5)
        val conn = java.net.URL("https://api.pwnedpasswords.com/range/" + prefix).openConnection() as java.net.HttpURLConnection
        conn.connectTimeout = 10000
        conn.readTimeout = 10000
        conn.setRequestProperty("Add-Padding", "true")
        if (conn.responseCode != 200) { conn.disconnect(); return null }
        val body = conn.inputStream.bufferedReader().readText()
        conn.disconnect()
        var found = 0L
        for (line in body.lineSequence()) {
            val parts = line.trim().split(":")
            if (parts.size == 2 && parts[0].equals(suffix, ignoreCase = true)) {
                found = parts[1].trim().toLongOrNull() ?: 0L
            }
        }
        found
    } catch (e: Exception) { null }
}

@Composable
fun BreachWatchCard() {
    val theme = currentTheme()
    val scope = rememberCoroutineScope()
    var password by remember { mutableStateOf("") }
    var checking by remember { mutableStateOf(false) }
    var resultCount by remember { mutableStateOf<Long?>(null) }
    var failed by remember { mutableStateOf(false) }
    InfoCard(stringResource(R.string.lbl_breach_watch)) {
        Text(
            stringResource(R.string.has_a_password_you_use_already_leaked_in_a_data),
            color = theme.mutedText, fontSize = 12.sp
        )
        Spacer(modifier = Modifier.height(8.dp))
        OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            placeholder = { Text(stringResource(R.string.a_password_you_use), color = theme.mutedText, fontSize = 12.sp) },
            visualTransformation = PasswordVisualTransformation(),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = theme.accent,
                unfocusedBorderColor = theme.mutedText,
                focusedTextColor = theme.bodyText,
                unfocusedTextColor = theme.bodyText
            )
        )
        Spacer(modifier = Modifier.height(8.dp))
        Button(
            onClick = {
                val pw = password
                if (pw.isNotEmpty() && !checking) {
                    checking = true
                    failed = false
                    resultCount = null
                    scope.launch {
                        val count = withContext(Dispatchers.IO) { pwnedPasswordCount(pw) }
                        if (count == null) failed = true else resultCount = count
                        password = ""
                        checking = false
                    }
                }
            },
            colors = ButtonDefaults.buttonColors(containerColor = theme.accent, contentColor = theme.buttonText),
            enabled = password.isNotEmpty() && !checking
        ) { Text(if (checking) tr(R.string.checking) else tr(R.string.sv_check_this_password)) }
        if (failed) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(stringResource(R.string.could_not_reach_the_breach_records_check_your_co), color = Color(0xFFEF5350), fontSize = 12.sp)
        }
        val count = resultCount
        if (count != null) {
            Spacer(modifier = Modifier.height(8.dp))
            if (count > 0) {
                Text(
                    stringResource(R.string.ms_password_breach_count, String.format("%,d", count)),
                    color = Color(0xFFEF5350), fontSize = 13.sp, fontWeight = FontWeight.SemiBold
                )
                Text(
                    stringResource(R.string.anyone_can_download_those_breach_lists_so_treat),
                    color = theme.bodyText, fontSize = 12.sp
                )
            } else {
                Text(
                    stringResource(R.string.not_found_in_the_known_breach_records),
                    color = Color(0xFF66BB6A), fontSize = 13.sp, fontWeight = FontWeight.SemiBold
                )
                Text(
                    stringResource(R.string.that_only_means_it_is_not_in_the_public_breach_d),
                    color = theme.bodyText, fontSize = 12.sp
                )
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            stringResource(R.string.how_it_works_the_password_is_hashed_on_this_phon),
            color = theme.mutedText, fontSize = 11.sp
        )
    }
}

@Composable
fun OpenDoorsCard() {
    val context = LocalContext.current
    var expanded by remember { mutableStateOf(false) }
    var doors by remember { mutableStateOf<List<DoorCheck>>(emptyList()) }
    LaunchedEffect(Unit) {
        doors = withContext(Dispatchers.Default) { scanOpenDoors(context) }
    }
    val openCount = doors.count { it.warn }
    InfoCard(stringResource(R.string.lbl_open_doors)) {
        Text(
            stringResource(R.string.the_five_powers_spyware_and_scam_apps_reach_for),
            color = Color(0xFF9CA3AF), fontSize = 12.sp
        )
        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth().clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp)).clickable { expanded = !expanded }.padding(vertical = 8.dp, horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(text = if (expanded) "v" else ">", color = sovereignAccent, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.width(10.dp))
            Column {
                Text(text = stringResource(R.string.watch_points), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text(
                    text = when {
                        doors.isEmpty() -> tr(R.string.checking)
                        openCount == 0 -> tr(R.string.auto_all_quiet_nothing_you_installed_holds_thes)
                        else -> tr(R.string.sv_of_5_doors_open_to_apps, openCount)
                    },
                    color = Color(0xFF9CA3AF), fontSize = 12.sp
                )
            }
        }
        if (expanded) {
            for (door in doors) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(door.title, color = if (door.warn) sovereignAccent else Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Text(door.detail, color = Color(0xFF9CA3AF), fontSize = 11.sp)
                if (door.holders.isEmpty()) {
                    Text(stringResource(R.string.none), color = Color(0xFF9CA3AF), fontSize = 12.sp)
                } else {
                    for (h in door.holders) {
                        Text(h, color = Color.White, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

data class SideloadApp(val label: String, val packageName: String, val installer: String, val installed: Long, val updated: Long)

fun fmtDateShort(ms: Long): String {
    return try { localDateFormat("yMMMd").format(java.util.Date(ms)) } catch (e: Exception) { "" }
}

fun scanSideloads(context: Context): List<SideloadApp> {
    val pm = context.packageManager
    val out = ArrayList<SideloadApp>()
    val pkgs = try { pm.getInstalledPackages(0) } catch (e: Exception) { emptyList() }
    for (info in pkgs) {
        val appInfo = info.applicationInfo ?: continue
        if ((appInfo.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0) continue
        val installer = try {
            if (android.os.Build.VERSION.SDK_INT >= 30) pm.getInstallSourceInfo(info.packageName).installingPackageName
            else @Suppress("DEPRECATION") pm.getInstallerPackageName(info.packageName)
        } catch (e: Exception) { null }
        if (installer == "com.android.vending") continue
        val installerLabel = when (installer) {
            null -> tr(R.string.sv_no_store_recorded_sideloaded)
            "com.google.android.packageinstaller" -> tr(R.string.auto_package_installer_sideloaded)
            else -> try { pm.getApplicationLabel(pm.getApplicationInfo(installer, 0)).toString() } catch (e: Exception) { installer }
        }
        val lbl = try { pm.getApplicationLabel(appInfo).toString() } catch (e: Exception) { info.packageName }
        out.add(SideloadApp(lbl, info.packageName, installerLabel, info.firstInstallTime, info.lastUpdateTime))
    }
    return out.sortedBy { it.updated }
}

@Composable
fun SideloadWatchCard() {
    val context = LocalContext.current
    var expanded by remember { mutableStateOf(false) }
    var apps by remember { mutableStateOf<List<SideloadApp>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        apps = withContext(Dispatchers.Default) { scanSideloads(context) }
        loaded = true
    }
    val now = System.currentTimeMillis()
    InfoCard(stringResource(R.string.lbl_sideload_watch)) {
        Text(
            stringResource(R.string.apps_that_did_not_come_from_the_play_store_and_h),
            color = Color(0xFF9CA3AF), fontSize = 12.sp
        )
        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth().clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp)).clickable { expanded = !expanded }.padding(vertical = 8.dp, horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(text = if (expanded) "v" else ">", color = sovereignAccent, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.width(10.dp))
            Column {
                Text(text = stringResource(R.string.origins), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text(
                    text = when {
                        !loaded -> tr(R.string.checking)
                        apps.isEmpty() -> tr(R.string.sv_every_app_came_from_the_play)
                        else -> tr(R.string.sv_apps_did_not_come_from_the, apps.size)
                    },
                    color = Color(0xFF9CA3AF), fontSize = 12.sp
                )
            }
        }
        if (expanded) {
            for (app in apps.take(40)) {
                val staleDays = (now - app.updated) / 86_400_000L
                Row(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(app.label, color = Color.White, fontSize = 13.sp)
                        Text(app.installer, color = Color(0xFF9CA3AF), fontSize = 11.sp)
                        Text(stringResource(R.string.fmt_installed_updated, fmtDateShort(app.installed), fmtDateShort(app.updated)), color = Color(0xFF9CA3AF), fontSize = 11.sp)
                    }
                    if (staleDays >= 180) {
                        Text(stringResource(R.string.stale), color = sovereignAccent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
            if (apps.size > 40) {
                Text(stringResource(R.string.fmt_and_n_more, apps.size - 40), color = Color(0xFF9CA3AF), fontSize = 11.sp)
            }
        }
    }
}

data class StorageSlice(val label: String, val bytes: Long, val color: Color)

fun scanStorageBreakdown(context: Context): List<StorageSlice> {
    val stat = android.os.StatFs(android.os.Environment.getDataDirectory().path)
    val total = stat.totalBytes
    val free = stat.availableBytes
    val used = total - free
    var appsBytes = 0L
    var images = 0L
    var video = 0L
    var audio = 0L
    if (usageAccessGranted(context)) {
        try {
            val ssm = context.getSystemService(Context.STORAGE_STATS_SERVICE) as android.app.usage.StorageStatsManager
            val uuid = android.os.storage.StorageManager.UUID_DEFAULT
            try {
                val ext = ssm.queryExternalStatsForUser(uuid, android.os.Process.myUserHandle())
                images = ext.imageBytes
                video = ext.videoBytes
                audio = ext.audioBytes
            } catch (e: Exception) { }
            val pm = context.packageManager
            val installed = try { pm.getInstalledApplications(0) } catch (e: Exception) { emptyList() }
            for (app in installed) {
                try { val st = ssm.queryStatsForUid(uuid, app.uid); appsBytes += st.appBytes + st.dataBytes + st.cacheBytes } catch (e: Exception) { }
            }
        } catch (e: Exception) { }
    }
    val other = (used - appsBytes - images - video - audio).coerceAtLeast(0)
    return listOf(
        StorageSlice(tr(R.string.apps), appsBytes, Color(0xFF2DD4BF)),
        StorageSlice(tr(R.string.sov2_photos_images), images, Color(0xFFFFB454)),
        StorageSlice(tr(R.string.sov2_video), video, Color(0xFF82AAFF)),
        StorageSlice(tr(R.string.tf_audio), audio, Color(0xFFC792EA)),
        StorageSlice(tr(R.string.sov2_everything_else), other, Color(0xFF5C6773)),
        StorageSlice(tr(R.string.sov2_free), free, Color(0xFF39424E))
    )
}

@Composable
fun StorageBreakdownCard() {
    val context = LocalContext.current
    var expanded by remember { mutableStateOf(false) }
    var slices by remember { mutableStateOf<List<StorageSlice>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        slices = withContext(Dispatchers.Default) { scanStorageBreakdown(context) }
        loaded = true
    }
    val granted = usageAccessGranted(context)
    val totalBytes = slices.sumOf { it.bytes }
    val usedBytes = slices.filter { it.label != tr(R.string.sov2_free) }.sumOf { it.bytes }
    InfoCard(stringResource(R.string.lbl_storage_breakdown)) {
        Text(
            stringResource(R.string.where_the_whole_storage_goes_in_one_look_the_tot),
            color = Color(0xFF9CA3AF), fontSize = 12.sp
        )
        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth().clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp)).clickable { expanded = !expanded }.padding(vertical = 8.dp, horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(text = if (expanded) "v" else ">", color = sovereignAccent, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.width(10.dp))
            Column {
                Text(text = stringResource(R.string.breakdown), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text(
                    text = if (!loaded) tr(R.string.checking) else tr(R.string.sv_used_of, fmtBytes(usedBytes), fmtBytes(totalBytes)),
                    color = Color(0xFF9CA3AF), fontSize = 12.sp
                )
            }
        }
        if (expanded) {
            if (!granted) {
                Text(
                    stringResource(R.string.sovereign_needs_usage_access_to_read_per_app_and),
                    color = Color(0xFF9CA3AF), fontSize = 12.sp
                )
                Spacer(modifier = Modifier.height(6.dp))
                Button(onClick = {
                    try { context.startActivity(android.content.Intent(android.provider.Settings.ACTION_USAGE_ACCESS_SETTINGS)) } catch (e: Exception) { }
                }) { Text(stringResource(R.string.grant_usage_access_2)) }
                Spacer(modifier = Modifier.height(6.dp))
            }
            if (totalBytes > 0) {
                Row(modifier = Modifier.fillMaxWidth().height(14.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(7.dp))) {
                    for (slice in slices) {
                        val frac = slice.bytes.toFloat() / totalBytes.toFloat()
                        if (frac > 0.001f) {
                            Box(modifier = Modifier.weight(frac).fillMaxHeight().background(slice.color))
                        }
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                for (slice in slices) {
                    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                        Box(modifier = Modifier.size(10.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(2.dp)).background(slice.color))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(slice.label, color = Color.White, fontSize = 13.sp, modifier = Modifier.weight(1f))
                        Text(fmtBytes(slice.bytes), color = Color(0xFF9CA3AF), fontSize = 12.sp)
                    }
                }
            }
        }
    }
}


// ---------- Stock-tier cards (v41, 2026-11-30): Screen Time, App Timeline,
// ---------- Battery Health, Big Files + Duplicates, Connection Doctor.
// All read-only, all work on a locked stock phone - no root, no Foxlink.

fun fmtDurationMs(ms: Long): String {
    val totalMin = ms / 60000
    return when {
        totalMin >= 60 -> "${totalMin / 60}h ${totalMin % 60}m"
        totalMin >= 1 -> "${totalMin}m"
        ms > 0 -> "<1m"
        else -> "0m"
    }
}

data class UsageApp(val label: String, val pkg: String, val fgMs: Long, val lastUsed: Long)

fun scanUsageToday(context: Context): List<UsageApp> {
    val pm = context.packageManager
    val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as android.app.usage.UsageStatsManager
    val cal = java.util.Calendar.getInstance().apply {
        set(java.util.Calendar.HOUR_OF_DAY, 0)
        set(java.util.Calendar.MINUTE, 0)
        set(java.util.Calendar.SECOND, 0)
        set(java.util.Calendar.MILLISECOND, 0)
    }
    val stats = try {
        usm.queryUsageStats(android.app.usage.UsageStatsManager.INTERVAL_DAILY, cal.timeInMillis, System.currentTimeMillis())
    } catch (e: Exception) { null } ?: return emptyList()
    val byPkg = HashMap<String, UsageApp>()
    for (s in stats) {
        val pkg = s.packageName ?: continue
        val label = try { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() } catch (e: Exception) { continue }
        val prev = byPkg[pkg]
        byPkg[pkg] = UsageApp(
            label, pkg,
            (prev?.fgMs ?: 0L) + s.totalTimeInForeground,
            maxOf(prev?.lastUsed ?: 0L, s.lastTimeUsed)
        )
    }
    return byPkg.values.toList()
}

@Composable
fun ScreenTimeCard() {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    var apps by remember { mutableStateOf<List<UsageApp>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }
    val granted = usageAccessGranted(context)

    fun refresh() {
        coroutineScope.launch {
            apps = withContext(Dispatchers.Default) { scanUsageToday(context) }
            loaded = true
        }
    }
    LaunchedEffect(Unit) { if (granted) refresh() }

    val shown = apps.filter { it.fgMs >= 60000 }.sortedByDescending { it.fgMs }
    val totalMs = shown.sumOf { it.fgMs }
    InfoCard(stringResource(R.string.lbl_screen_time)) {
        Text(
            stringResource(R.string.how_long_each_app_has_been_on_screen_today_from),
            color = Color(0xFF9CA3AF), fontSize = 12.sp
        )
        Spacer(modifier = Modifier.height(8.dp))
        if (!granted) {
            Text(stringResource(R.string.needs_usage_access_to_read_screen_time), color = Color.White, fontSize = 13.sp)
            Spacer(modifier = Modifier.height(6.dp))
            Button(onClick = {
                try { context.startActivity(android.content.Intent(android.provider.Settings.ACTION_USAGE_ACCESS_SETTINGS)) } catch (e: Exception) { }
            }) { Text(stringResource(R.string.grant_usage_access_3)) }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp))
                    .clickable { expanded = !expanded }
                    .padding(vertical = 8.dp, horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(text = if (expanded) "v" else ">", color = sovereignAccent, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.width(10.dp))
                Column {
                    Text(text = stringResource(R.string.today), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Text(
                        text = when {
                            !loaded -> tr(R.string.fp_reading)
                            shown.isEmpty() -> tr(R.string.sv_no_app_time_recorded_yet_today)
                            else -> tr(R.string.sv_on_screen_across_apps, fmtDurationMs(totalMs), shown.size)
                        },
                        color = Color(0xFF9CA3AF), fontSize = 12.sp
                    )
                }
            }
            if (expanded) {
                for (app in shown.take(15)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(app.label, color = Color.White, fontSize = 13.sp, modifier = Modifier.weight(1f))
                        Text(fmtDurationMs(app.fgMs), color = Color(0xFF9CA3AF), fontSize = 13.sp)
                    }
                }
            }
        }
    }
}

@Composable
fun AppTimelineCard() {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    var apps by remember { mutableStateOf<List<UsageApp>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }
    val granted = usageAccessGranted(context)

    fun refresh() {
        coroutineScope.launch {
            apps = withContext(Dispatchers.Default) { scanUsageToday(context) }
            loaded = true
        }
    }
    LaunchedEffect(Unit) { if (granted) refresh() }

    val shown = apps.filter { it.lastUsed > 0 }.sortedByDescending { it.lastUsed }
    InfoCard(stringResource(R.string.lbl_app_timeline)) {
        Text(
            stringResource(R.string.when_each_app_was_last_opened_today_and_how_long),
            color = Color(0xFF9CA3AF), fontSize = 12.sp
        )
        Spacer(modifier = Modifier.height(8.dp))
        if (!granted) {
            Text(stringResource(R.string.needs_usage_access_to_read_the_timeline), color = Color.White, fontSize = 13.sp)
            Spacer(modifier = Modifier.height(6.dp))
            Button(onClick = {
                try { context.startActivity(android.content.Intent(android.provider.Settings.ACTION_USAGE_ACCESS_SETTINGS)) } catch (e: Exception) { }
            }) { Text(stringResource(R.string.grant_usage_access_3)) }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp))
                    .clickable { expanded = !expanded }
                    .padding(vertical = 8.dp, horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(text = if (expanded) "v" else ">", color = sovereignAccent, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.width(10.dp))
                Column {
                    Text(text = stringResource(R.string.recent_apps), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Text(
                        text = when {
                            !loaded -> tr(R.string.fp_reading)
                            shown.isEmpty() -> tr(R.string.sv_nothing_opened_yet_today)
                            else -> tr(R.string.sv_last_opened, shown.first().label)
                        },
                        color = Color(0xFF9CA3AF), fontSize = 12.sp
                    )
                }
            }
            if (expanded) {
                val fmt = localDateFormat("jmm")
                for (app in shown.take(20)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(app.label, color = Color.White, fontSize = 13.sp)
                            Text(app.pkg, color = Color(0xFF9CA3AF), fontSize = 10.sp)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(fmt.format(java.util.Date(app.lastUsed)), color = Color.White, fontSize = 13.sp)
                            Text(fmtDurationMs(app.fgMs) + " today", color = Color(0xFF9CA3AF), fontSize = 10.sp)
                        }
                    }
                }
            }
        }
    }
}

data class BatteryHealthInfo(
    val levelPct: Int, val health: String, val cycles: String, val chargeNowMah: String,
    val estFullMah: String, val tempC: String, val voltageV: String, val chargeState: String,
    val thermal: String = "Unknown"
)

fun readBatteryHealth(context: Context): BatteryHealthInfo {
    val bm = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
    val sticky = context.registerReceiver(null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))
    val level = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
    val healthCode = sticky?.getIntExtra(BatteryManager.EXTRA_HEALTH, 0) ?: 0
    val health = when (healthCode) {
        BatteryManager.BATTERY_HEALTH_GOOD -> "Good"
        BatteryManager.BATTERY_HEALTH_OVERHEAT -> tr(R.string.sai2_overheating)
        BatteryManager.BATTERY_HEALTH_DEAD -> tr(R.string.sv_dead)
        BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> tr(R.string.sv_over_voltage_2)
        BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE -> tr(R.string.sov2_failing)
        BatteryManager.BATTERY_HEALTH_COLD -> tr(R.string.sv_too_cold)
        else -> "Unknown"
    }
    val cycles = if (android.os.Build.VERSION.SDK_INT >= 34) {
        val c = sticky?.getIntExtra(BatteryManager.EXTRA_CYCLE_COUNT, -1) ?: -1
        if (c >= 0) c.toString() else tr(R.string.sv_not_reported)
    } else tr(R.string.sv_not_reported)
    val counterUah = bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
    val chargeNow = if (counterUah > 0) "${counterUah / 1000} mAh" else "-"
    val estFull = if (counterUah > 0 && level in 1..99) tr(R.string.sv_mah_estimate, counterUah * 100 / level / 1000)
        else if (counterUah > 0 && level == 100) "${counterUah / 1000} mAh"
        else "-"
    val tempRaw = sticky?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1) ?: -1
    val temp = if (tempRaw > 0) String.format(java.util.Locale.US, "%.1f C", tempRaw / 10.0) else "-"
    val voltRaw = sticky?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1) ?: -1
    val volt = if (voltRaw > 0) String.format(java.util.Locale.US, "%.2f V", voltRaw / 1000.0) else "-"
    val thermal = try {
        val powerMgr = context.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
        when (powerMgr.getCurrentThermalStatus()) {
            android.os.PowerManager.THERMAL_STATUS_NONE -> "None"
            android.os.PowerManager.THERMAL_STATUS_LIGHT -> "Light"
            android.os.PowerManager.THERMAL_STATUS_MODERATE -> "Moderate"
            android.os.PowerManager.THERMAL_STATUS_SEVERE -> "Severe"
            android.os.PowerManager.THERMAL_STATUS_CRITICAL -> "Critical"
            android.os.PowerManager.THERMAL_STATUS_EMERGENCY -> "Emergency"
            android.os.PowerManager.THERMAL_STATUS_SHUTDOWN -> "Shutdown imminent"
            else -> "Unknown"
        }
    } catch (e: Exception) { "Unknown" }
    return BatteryHealthInfo(level, health, cycles, chargeNow, estFull, temp, volt, getChargingState(context).first, thermal)
}

@Composable
fun BatteryHealthCard() {
    val context = LocalContext.current
    var info by remember { mutableStateOf<BatteryHealthInfo?>(null) }
    var expanded by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { info = readBatteryHealth(context) }
    val i = info
    InfoCard(stringResource(R.string.lbl_battery_health)) {
        Text(
            stringResource(R.string.the_battery_facts_android_buries_health_charge_c),
            color = Color(0xFF9CA3AF), fontSize = 12.sp
        )
        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp))
                .clickable { expanded = !expanded }
                .padding(vertical = 8.dp, horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(text = if (expanded) "v" else ">", color = sovereignAccent, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.width(10.dp))
            Column {
                Text(text = stringResource(R.string.details), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text(
                    text = if (i == null) tr(R.string.fp_reading) else "${locStatus(LocalContext.current, i.health)} · ${i.levelPct}% · ${locStatus(LocalContext.current, i.chargeState)}",
                    color = Color(0xFF9CA3AF), fontSize = 12.sp
                )
            }
        }
        if (expanded && i != null) {
            StatusRow(stringResource(R.string.lbl_health), i.health, i.health == "Good")
            StatusRow(stringResource(R.string.lbl_charge_cycles), i.cycles, true)
            StatusRow(stringResource(R.string.lbl_charge_right_now), i.chargeNowMah, true)
            StatusRow(stringResource(R.string.lbl_full_capacity), i.estFullMah, true)
            StatusRow(stringResource(R.string.lbl_temperature), i.tempC, true)
            StatusRow(stringResource(R.string.lbl_thermal_status), i.thermal, i.thermal == "None" || i.thermal == "Light")
            StatusRow(stringResource(R.string.lbl_voltage), i.voltageV, true)
            Spacer(modifier = Modifier.height(6.dp))
            Button(onClick = { info = readBatteryHealth(context) }) { Text(stringResource(R.string.refresh)) }
        }
    }
}

data class BigFile(val name: String, val path: String, val size: Long)
data class DupGroup(val name: String, val size: Long, val count: Int)
data class BigFilesResult(val big: List<BigFile>, val dups: List<DupGroup>, val indexed: Int, val oversizedGroups: Int)

// Duplicate hashing caps (v46 polish): hashing reads whole files, so a few
// multi-GB files used to make the scan take minutes. Files over 512 MB are
// listed but never hash-checked, and hashing stops after 2 GB read total.
const val BIGFILES_MAX_HASH_FILE_BYTES = 512_000_000L
const val BIGFILES_MAX_HASH_TOTAL_BYTES = 2_000_000_000L

fun allFilesAccessGranted(): Boolean {
    return if (android.os.Build.VERSION.SDK_INT >= 30) {
        try { android.os.Environment.isExternalStorageManager() } catch (e: Exception) { false }
    } else false
}

fun scanBigFilesWalk(): BigFilesResult {
    val root = android.os.Environment.getExternalStorageDirectory()
    val big = ArrayList<BigFile>()
    val bySize = HashMap<Long, MutableList<java.io.File>>()
    var indexed = 0
    val stack = ArrayDeque<java.io.File>()
    stack.add(root)
    while (stack.isNotEmpty()) {
        val dir = stack.removeLast()
        val children = try { dir.listFiles() } catch (e: Exception) { null } ?: continue
        for (f in children) {
            if (f.isDirectory) {
                if (f.name != ".thumbnails") stack.add(f)
            } else {
                indexed++
                val size = f.length()
                if (size >= 10_000_000L) big.add(BigFile(f.name, f.absolutePath.removePrefix("/storage/emulated/0/"), size))
                if (size >= 1_000_000L) bySize.getOrPut(size) { ArrayList() }.add(f)
            }
        }
    }
    val dups = ArrayList<DupGroup>()
    var hashed = 0
    var hashedBytes = 0L
    var oversizedGroups = 0
    for ((size, files) in bySize) {
        if (files.size < 2) continue
        if (size > BIGFILES_MAX_HASH_FILE_BYTES) { oversizedGroups++; continue }
        val byHash = HashMap<String, MutableList<String>>()
        for (file in files) {
            if (hashed >= 80 || hashedBytes + size > BIGFILES_MAX_HASH_TOTAL_BYTES) break
            val hash = try {
                val md = java.security.MessageDigest.getInstance("MD5")
                java.io.FileInputStream(file).use { input ->
                    val buf = ByteArray(65536)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        md.update(buf, 0, n)
                    }
                }
                hashed++
                hashedBytes += size
                md.digest().joinToString("") { "%02x".format(it) }
            } catch (e: Exception) { null }
            if (hash != null) byHash.getOrPut(hash) { ArrayList() }.add(file.name)
        }
        for ((_, names) in byHash) {
            if (names.size >= 2) dups.add(DupGroup(names.first(), size, names.size))
        }
    }
    return BigFilesResult(big.sortedByDescending { it.size }.take(30), dups.sortedByDescending { it.size * (it.count - 1) }, indexed, oversizedGroups)
}

fun scanBigFiles(context: Context): BigFilesResult {
    if (allFilesAccessGranted()) return scanBigFilesWalk()
    val cr = context.contentResolver
    val uri = android.provider.MediaStore.Files.getContentUri("external")
    val proj = arrayOf(
        android.provider.MediaStore.MediaColumns._ID,
        android.provider.MediaStore.MediaColumns.DISPLAY_NAME,
        android.provider.MediaStore.MediaColumns.SIZE,
        android.provider.MediaStore.MediaColumns.RELATIVE_PATH
    )
    val big = ArrayList<BigFile>()
    val bySize = HashMap<Long, MutableList<Triple<Long, String, String>>>()
    var indexed = 0
    try {
        cr.query(uri, proj, null, null, android.provider.MediaStore.MediaColumns.SIZE + " DESC")?.use { c ->
            val idI = c.getColumnIndexOrThrow(android.provider.MediaStore.MediaColumns._ID)
            val nameI = c.getColumnIndexOrThrow(android.provider.MediaStore.MediaColumns.DISPLAY_NAME)
            val sizeI = c.getColumnIndexOrThrow(android.provider.MediaStore.MediaColumns.SIZE)
            val pathI = c.getColumnIndex(android.provider.MediaStore.MediaColumns.RELATIVE_PATH)
            while (c.moveToNext()) {
                indexed++
                val size = c.getLong(sizeI)
                if (size <= 0) continue
                val name = c.getString(nameI) ?: "file"
                val rel = if (pathI >= 0) c.getString(pathI) ?: "" else ""
                if (size >= 10_000_000L) big.add(BigFile(name, rel + name, size))
                if (size >= 1_000_000L) bySize.getOrPut(size) { ArrayList() }.add(Triple(c.getLong(idI), name, rel))
            }
        }
    } catch (e: Exception) { }
    val dups = ArrayList<DupGroup>()
    var hashed = 0
    var hashedBytes = 0L
    var oversizedGroups = 0
    for ((size, entries) in bySize) {
        if (entries.size < 2) continue
        if (size > BIGFILES_MAX_HASH_FILE_BYTES) { oversizedGroups++; continue }
        val byHash = HashMap<String, MutableList<String>>()
        for ((id, name, _) in entries) {
            if (hashed >= 80 || hashedBytes + size > BIGFILES_MAX_HASH_TOTAL_BYTES) break
            val hash = try {
                val md = java.security.MessageDigest.getInstance("MD5")
                cr.openInputStream(android.content.ContentUris.withAppendedId(uri, id))?.use { input ->
                    val buf = ByteArray(65536)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        md.update(buf, 0, n)
                    }
                }
                hashed++
                hashedBytes += size
                md.digest().joinToString("") { "%02x".format(it) }
            } catch (e: Exception) { null }
            if (hash != null) byHash.getOrPut(hash) { ArrayList() }.add(name)
        }
        for ((_, names) in byHash) {
            if (names.size >= 2) dups.add(DupGroup(names.first(), size, names.size))
        }
    }
    return BigFilesResult(big.sortedByDescending { it.size }.take(30), dups.sortedByDescending { it.size * (it.count - 1) }, indexed, oversizedGroups)
}

@Composable
fun BigFilesCard() {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    var big by remember { mutableStateOf<List<BigFile>>(emptyList()) }
    var dups by remember { mutableStateOf<List<DupGroup>>(emptyList()) }
    var indexed by remember { mutableStateOf(-1) }
    var oversizedGroups by remember { mutableStateOf(0) }
    var scanning by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }
    val reclaimable = dups.sumOf { it.size * (it.count - 1) }
    InfoCard(stringResource(R.string.lbl_big_files_duplicates)) {
        Text(
            stringResource(R.string.the_largest_files_in_your_storage_index_plus_tru),
            color = Color(0xFF9CA3AF), fontSize = 12.sp
        )
        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp))
                .clickable { expanded = !expanded }
                .padding(vertical = 8.dp, horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(text = if (expanded) "v" else ">", color = sovereignAccent, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.width(10.dp))
            Column {
                Text(text = stringResource(R.string.scan_results), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text(
                    text = when {
                        scanning -> tr(R.string.scanning)
                        indexed < 0 -> tr(R.string.sv_not_scanned_yet)
                        else -> tr(R.string.sv_large_files_in_duplicates_files_indexed, big.size, fmtBytes(reclaimable), indexed)
                    },
                    color = Color(0xFF9CA3AF), fontSize = 12.sp
                )
            }
        }
        if (expanded) {
            if (!allFilesAccessGranted()) {
                Text(
                    stringResource(R.string.without_file_access_sovereign_can_only_see_its_o),
                    color = Color(0xFF9CA3AF), fontSize = 12.sp
                )
                Spacer(modifier = Modifier.height(6.dp))
                Button(onClick = {
                    try {
                        context.startActivity(
                            android.content.Intent(
                                android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                                android.net.Uri.parse("package:" + context.packageName)
                            )
                        )
                    } catch (e: Exception) {
                        try { context.startActivity(android.content.Intent(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) } catch (e2: Exception) { }
                    }
                }) { Text(stringResource(R.string.grant_file_access)) }
                Spacer(modifier = Modifier.height(6.dp))
            }
            Button(onClick = {
                scanning = true
                coroutineScope.launch {
                    val r = withContext(Dispatchers.Default) { scanBigFiles(context) }
                    big = r.big; dups = r.dups; indexed = r.indexed; oversizedGroups = r.oversizedGroups
                    scanning = false
                }
            }) { Text(if (indexed < 0) tr(R.string.sv_scan_storage) else tr(R.string.sv_scan_again)) }
            if (big.isNotEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(stringResource(R.string.largest_files), color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                for (f in big.take(15)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(f.name, color = Color.White, fontSize = 13.sp)
                            Text(f.path, color = Color(0xFF9CA3AF), fontSize = 10.sp)
                        }
                        Text(fmtBytes(f.size), color = Color(0xFF9CA3AF), fontSize = 13.sp)
                    }
                }
            }
            if (dups.isNotEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(stringResource(R.string.fmt_duplicates_reclaimable, fmtBytes(reclaimable)), color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                for (g in dups.take(10)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("${g.name} x${g.count}", color = Color.White, fontSize = 13.sp, modifier = Modifier.weight(1f))
                        Text(fmtBytes(g.size) + " each", color = Color(0xFF9CA3AF), fontSize = 13.sp)
                    }
                }
            }
            if (oversizedGroups > 0) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    tr(R.string.sv_same_size_group_s_over_512, oversizedGroups),
                    color = Color(0xFF9CA3AF), fontSize = 12.sp
                )
            }
        }
    }
}

data class DocRow(val label: String, val value: String, val good: Boolean)

fun runConnectionChecks(context: Context): List<DocRow> {
    val rows = ArrayList<DocRow>()
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
    val network = cm.activeNetwork
    val caps = if (network != null) cm.getNetworkCapabilities(network) else null
    val transport = when {
        caps == null -> tr(R.string.st_none)
        caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
        caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) -> tr(R.string.tw_mobile_data)
        caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
        else -> tr(R.string.sov2_other)
    }
    val validated = caps?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
    rows.add(DocRow(tr(R.string.sov2_connection), transport, caps != null))
    rows.add(DocRow(tr(R.string.sov2_internet_confirmed_by_android), if (validated) tr(R.string.yes) else tr(R.string.sov2_not_yet), validated))
    if (transport == "Wi-Fi") {
        try {
            val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as android.net.wifi.WifiManager
            @Suppress("DEPRECATION")
            val wi = wifi.connectionInfo
            if (wi != null && wi.rssi > -127) {
                rows.add(DocRow(tr(R.string.sov2_wi_fi_signal), "${wi.rssi} dBm", wi.rssi >= -75))
                if (wi.linkSpeed > 0) rows.add(DocRow(tr(R.string.sov2_wi_fi_link_speed), tr(R.string.sov2_mbps, wi.linkSpeed), wi.linkSpeed >= 25))
                if (wi.frequency > 0) rows.add(DocRow(tr(R.string.sov2_wi_fi_band), if (wi.frequency >= 4900) "5 GHz" else "2.4 GHz", true))
            }
        } catch (e: Exception) { }
    }
    var dnsMs = -1L
    try {
        val t0 = System.nanoTime()
        java.net.InetAddress.getByName("dns.google")
        dnsMs = (System.nanoTime() - t0) / 1_000_000
    } catch (e: Exception) { }
    rows.add(DocRow(tr(R.string.sov2_dns_lookup), if (dnsMs >= 0) "$dnsMs ms" else tr(R.string.sv_failed), dnsMs >= 0))
    var pingAvg = -1.0
    try {
        val proc = Runtime.getRuntime().exec(arrayOf("/system/bin/ping", "-c", "3", "-W", "2", "1.1.1.1"))
        val text = proc.inputStream.bufferedReader().readText()
        proc.waitFor()
        val m = Regex("""=\s*[\d.]+/([\d.]+)/[\d.]+/""").find(text)
        if (m != null) pingAvg = m.groupValues[1].toDouble()
    } catch (e: Exception) { }
    if (pingAvg < 0) {
        try {
            val t0 = System.nanoTime()
            java.net.Socket().use { it.connect(java.net.InetSocketAddress("1.1.1.1", 53), 2000) }
            pingAvg = ((System.nanoTime() - t0) / 1_000_000).toDouble()
        } catch (e: Exception) { }
    }
    rows.add(DocRow(tr(R.string.sov2_latency_to_1_1_1_1), if (pingAvg >= 0) "${pingAvg.toInt()} ms" else tr(R.string.sov2_unreachable), pingAvg >= 0))
    try {
        val dnsMode = android.provider.Settings.Global.getString(context.contentResolver, "private_dns_mode")
        val dnsHost = android.provider.Settings.Global.getString(context.contentResolver, "private_dns_specifier")
        val dnsText = when (dnsMode) {
            "off" -> tr(R.string.tw_off)
            "hostname" -> tr(R.string.ms_on_host, dnsHost ?: tr(R.string.ms_custom_host))
            else -> tr(R.string.sov2_automatic)
        }
        rows.add(DocRow(tr(R.string.lbl_private_dns), dnsText, dnsMode != "off"))
    } catch (e: Exception) { }
    return rows
}

@Composable
fun ConnectionDoctorCard() {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    var rows by remember { mutableStateOf<List<DocRow>>(emptyList()) }
    var checking by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }

    fun run() {
        checking = true
        coroutineScope.launch {
            rows = withContext(Dispatchers.IO) { runConnectionChecks(context) }
            checking = false
        }
    }
    LaunchedEffect(Unit) { run() }
    InfoCard(stringResource(R.string.lbl_connection_doctor)) {
        Text(
            stringResource(R.string.a_real_checkup_growing_out_of_the_ping_daemon_wh),
            color = Color(0xFF9CA3AF), fontSize = 12.sp
        )
        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp))
                .clickable { expanded = !expanded }
                .padding(vertical = 8.dp, horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(text = if (expanded) "v" else ">", color = sovereignAccent, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.width(10.dp))
            Column {
                Text(text = stringResource(R.string.checks), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text(
                    text = when {
                        checking -> tr(R.string.checking)
                        rows.isEmpty() -> tr(R.string.sv_no_results_yet)
                        else -> rows.joinToString(" - ") { it.value }.take(60)
                    },
                    color = Color(0xFF9CA3AF), fontSize = 12.sp
                )
            }
        }
        if (expanded) {
            for (r in rows) StatusRow(r.label, r.value, r.good)
            Spacer(modifier = Modifier.height(6.dp))
            Button(onClick = { run() }) { Text(stringResource(R.string.run_again)) }
        }
    }
}

// ---- v45: Notification Health / Smart Freeze / Abandoned Apps / Storage Forecast / Settings Backup ----

data class NotifHealthApp(
    val label: String, val packageName: String, val notificationsOff: Boolean,
    val batteryThrottled: Boolean, val lastUsedText: String, val daysSinceUse: Int
) {
    // At risk: notifications are off outright, or the app has not been
    // opened in a month AND battery optimization can delay it - the pair
    // Android parks hardest. (Per-app standby buckets are a system-only
    // API, so recency stands in for them, labelled as what it is.)
    val atRisk: Boolean get() = notificationsOff || (daysSinceUse >= 30 && batteryThrottled)
}

/** Null when Android didn't give the list of apps. */
fun scanNotificationHealth(context: Context): List<NotifHealthApp>? {
    val pm = context.packageManager
    val power = context.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
    val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as android.app.usage.UsageStatsManager
    val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as android.app.AppOpsManager
    val lastUsed = HashMap<String, Long>()
    try {
        val endMs = System.currentTimeMillis()
        val stats = usm.queryUsageStats(
            android.app.usage.UsageStatsManager.INTERVAL_MONTHLY,
            endMs - 400L * 86_400_000L, endMs
        )
        for (s in stats) {
            val cur = lastUsed[s.packageName] ?: 0L
            if (s.lastTimeUsed > cur) lastUsed[s.packageName] = s.lastTimeUsed
        }
    } catch (e: Exception) { }
    val nowMs = System.currentTimeMillis()
    val out = ArrayList<NotifHealthApp>()
    for (ai in InstalledApps.apps(context) ?: return null) {
        if (ai.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM != 0) continue
        val pkg = ai.packageName
        val label = try { pm.getApplicationLabel(ai).toString() } catch (e: Exception) { pkg }
        val notifOff = try {
            val mode = if (android.os.Build.VERSION.SDK_INT >= 29) {
                appOps.unsafeCheckOpNoThrow("android:post_notification", ai.uid, pkg)
            } else {
                @Suppress("DEPRECATION")
                appOps.checkOpNoThrow("android:post_notification", ai.uid, pkg)
            }
            mode != android.app.AppOpsManager.MODE_ALLOWED
        } catch (e: Exception) { false }
        val throttled = try { !power.isIgnoringBatteryOptimizations(pkg) } catch (e: Exception) { false }
        val last = lastUsed[pkg] ?: 0L
        val daysSince = if (last <= 0L) 9999 else ((nowMs - last) / 86_400_000L).toInt()
        val lastUsedText = when {
            last <= 0L -> tr(R.string.sv_not_opened_in_over_a_year)
            daysSince <= 0 -> tr(R.string.sv_opened_today)
            daysSince == 1 -> tr(R.string.auto_opened_yesterday)
            else -> tr(R.string.sv_last_opened_days_ago, daysSince)
        }
        out.add(NotifHealthApp(label, pkg, notifOff, throttled, lastUsedText, daysSince))
    }
    return out.sortedWith(
        compareByDescending<NotifHealthApp> { it.atRisk }
            .thenByDescending { it.daysSinceUse }
            .thenBy { it.label.lowercase() }
    )
}

@Composable
fun NotificationHealthCard() {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    var apps by remember { mutableStateOf<List<NotifHealthApp>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }
    val granted = usageAccessGranted(context)

    fun refresh() {
        coroutineScope.launch {
            loaded = false
            val list = withContext(Dispatchers.Default) { scanNotificationHealth(context) }
            apps = list.orEmpty()
            failed = list == null
            loaded = true
        }
    }
    LaunchedEffect(Unit) { if (granted) refresh() }

    val atRisk = apps.filter { it.atRisk }
    InfoCard(stringResource(R.string.lbl_notification_health)) {
        Text(
            stringResource(R.string.why_did_that_notification_never_show_up_the_usua),
            color = Color(0xFF9CA3AF), fontSize = 12.sp
        )
        Spacer(modifier = Modifier.height(8.dp))
        if (!granted) {
            Text(stringResource(R.string.sovereign_needs_usage_access_to_read_when_each_a), color = Color(0xFF9CA3AF), fontSize = 12.sp)
            Spacer(modifier = Modifier.height(6.dp))
            Button(
                onClick = {
                    try { context.startActivity(android.content.Intent(android.provider.Settings.ACTION_USAGE_ACCESS_SETTINGS)) } catch (e: Exception) { }
                },
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A35)),
                shape = RoundedCornerShape(8.dp)
            ) { Text(stringResource(R.string.grant_usage_access_3), fontSize = 12.sp, color = Color.White) }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp))
                    .clickable { if (failed) refresh() else expanded = !expanded }
                    .padding(vertical = 8.dp, horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(text = if (expanded) "v" else ">", color = sovereignAccent, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.width(10.dp))
                Column {
                    Text(text = stringResource(R.string.results), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Text(
                        text = when {
                            !loaded -> tr(R.string.scanning)
                            failed -> tr(R.string.auto_apps_list_failed)
                            atRisk.isEmpty() -> tr(R.string.sv_nothing_at_risk_across_apps, apps.size)
                            else -> tr(R.string.auto_apps_at_risk_of_late_or_silent_notificatio, atRisk.size)
                        },
                        color = Color(0xFF9CA3AF), fontSize = 12.sp
                    )
                }
            }
            if (expanded && loaded && !failed) {
                if (atRisk.isEmpty()) {
                    Text(stringResource(R.string.every_app_you_installed_can_notify_you_on_time_c), color = Color(0xFF4ADE80), fontSize = 12.sp)
                } else {
                    atRisk.forEach { app ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    try {
                                        val intent = android.content.Intent(
                                            android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                            android.net.Uri.parse("package:${app.packageName}")
                                        ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                                        context.startActivity(intent)
                                    } catch (e: Exception) { }
                                }
                                .padding(vertical = 3.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(app.label, color = Color.White, fontSize = 13.sp)
                                Text(
                                    text = listOfNotNull(
                                        if (app.notificationsOff) tr(R.string.auto_notifications_off) else null,
                                        app.lastUsedText,
                                        if (app.batteryThrottled) tr(R.string.auto_battery_optimized) else tr(R.string.auto_battery_unrestricted)
                                    ).joinToString(" - "),
                                    color = Color(0xFFF87171), fontSize = 11.sp
                                )
                            }
                            Text(stringResource(R.string.open_3), color = Color(0xFF9CA3AF), fontSize = 12.sp)
                        }
                    }
                }
                Spacer(modifier = Modifier.height(4.dp))
                Button(
                    onClick = { refresh() },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A35)),
                    shape = RoundedCornerShape(8.dp)
                ) { Text(stringResource(R.string.refresh), fontSize = 12.sp, color = Color.White) }
            }
        }
    }
}

data class FreezeApp(val label: String, val packageName: String, val frozen: Boolean)

/** Null when Android didn't give the list of apps. */
fun scanFreezeApps(context: Context): List<FreezeApp>? {
    val pm = context.packageManager
    val homePkg = try {
        val homeIntent = android.content.Intent(android.content.Intent.ACTION_MAIN)
            .addCategory(android.content.Intent.CATEGORY_HOME)
        pm.resolveActivity(homeIntent, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)
            ?.activityInfo?.packageName
    } catch (e: Exception) { null }
    val out = ArrayList<FreezeApp>()
    for (ai in InstalledApps.apps(context) ?: return null) {
        if (ai.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM != 0) continue
        val pkg = ai.packageName
        if (pkg == context.packageName) continue
        if (pkg == homePkg) continue
        if (pm.getLaunchIntentForPackage(pkg) == null) continue
        val label = try { pm.getApplicationLabel(ai).toString() } catch (e: Exception) { pkg }
        // ApplicationInfo.enabled is false exactly when the app sits in a
        // disabled state (including disabled-by-user, which is what Freeze
        // sets) - the public way to read it; getApplicationEnabledState
        // is not in the public SDK.
        out.add(FreezeApp(label, pkg, !ai.enabled))
    }
    return out.sortedWith(compareByDescending<FreezeApp> { it.frozen }.thenBy { it.label.lowercase() })
}

@Composable
fun SmartFreezeCard() {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    var apps by remember { mutableStateOf<List<FreezeApp>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }
    var busyPkg by remember { mutableStateOf<String?>(null) }
    var actionMessage by remember { mutableStateOf<String?>(null) }
    var pendingAction by remember { mutableStateOf<Pair<FreezeApp, Boolean>?>(null) }

    fun refresh() {
        coroutineScope.launch {
            loaded = false
            val list = withContext(Dispatchers.Default) { scanFreezeApps(context) }
            apps = list.orEmpty()
            failed = list == null
            loaded = true
        }
    }
    LaunchedEffect(Unit) { refresh() }

    val frozenCount = apps.count { it.frozen }
    InfoCard(stringResource(R.string.lbl_smart_freeze)) {
        Text(
            stringResource(R.string.freeze_apps_you_rarely_use_so_they_stop_running),
            color = Color(0xFF9CA3AF), fontSize = 12.sp
        )
        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp))
                .clickable { if (failed) refresh() else expanded = !expanded }
                .padding(vertical = 8.dp, horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(text = if (expanded) "v" else ">", color = sovereignAccent, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.width(10.dp))
            Column {
                Text(text = stringResource(R.string.apps), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text(
                    text = when {
                        !loaded -> tr(R.string.scanning)
                        failed -> tr(R.string.auto_apps_list_failed)
                        frozenCount == 0 -> tr(R.string.auto_freezable_apps_none_frozen, apps.size)
                        else -> tr(R.string.sv_of_apps_frozen, frozenCount, apps.size)
                    },
                    color = Color(0xFF9CA3AF), fontSize = 12.sp
                )
            }
        }
        if (expanded) {
            actionMessage?.let {
                Text(it, color = Color(0xFF9CA3AF), fontSize = 12.sp)
                Spacer(modifier = Modifier.height(6.dp))
            }
            apps.forEach { app ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 3.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(app.label, color = Color.White, fontSize = 13.sp)
                        Text(
                            text = if (app.frozen) tr(R.string.sv_frozen) else app.packageName,
                            color = if (app.frozen) sovereignAccent else Color(0xFF9CA3AF), fontSize = 11.sp
                        )
                    }
                    Button(
                        onClick = { pendingAction = app to !app.frozen },
                        enabled = busyPkg == null,
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A35)),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(
                            text = when {
                                busyPkg == app.packageName -> tr(R.string.bg2_working)
                                app.frozen -> tr(R.string.fz_unfreeze)
                                else -> tr(R.string.tg_freeze)
                            },
                            fontSize = 12.sp, color = Color.White
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(4.dp))
            Button(
                onClick = { refresh() },
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A35)),
                shape = RoundedCornerShape(8.dp)
            ) { Text(stringResource(R.string.refresh), fontSize = 12.sp, color = Color.White) }
        }
    }

    pendingAction?.let { (app, freeze) ->
        AlertDialog(
            onDismissRequest = { pendingAction = null },
            title = {
                Text(
                    text = if (freeze) tr(R.string.fmt_freeze_q, app.label) else tr(R.string.sv_unfreeze, app.label),
                    color = Color.White, fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = if (freeze) {
                        tr(R.string.sv_the_app_stops_running_and_its)
                    } else {
                        tr(R.string.sv_the_app_comes_back_exactly_as)
                    },
                    color = Color.Gray, fontSize = 14.sp
                )
            },
            containerColor = currentTheme().cardFill,
            confirmButton = {
                TextButton(onClick = {
                    pendingAction = null
                    busyPkg = app.packageName
                    actionMessage = null
                    coroutineScope.launch {
                        val out = RootShell.executeWithErr(
                            if (freeze) "pm disable-user --user 0 ${app.packageName}" else "pm enable ${app.packageName}"
                        )
                        if (!freeze) BootDefaults.forgetApp(app.packageName)
                        actionMessage = when {
                            out.startsWith("Error") -> out
                            out.contains("new state") -> if (freeze) tr(R.string.auto_froze, app.label) else tr(R.string.auto_unfroze, app.label)
                            out.isBlank() -> tr(R.string.sv_no_answer_from_spirit_link_is)
                            else -> out
                        }
                        val list = withContext(Dispatchers.Default) { scanFreezeApps(context) }
                        apps = list.orEmpty()
                        failed = list == null
                        busyPkg = null
                    }
                }) { Text(if (freeze) tr(R.string.tg_freeze) else tr(R.string.fz_unfreeze), color = sovereignAccent) }
            },
            dismissButton = {
                TextButton(onClick = { pendingAction = null }) { Text(stringResource(R.string.cancel), color = Color.Gray) }
            }
        )
    }
}

data class AbandonedApp(val label: String, val packageName: String, val lastUpdateMs: Long, val daysAgo: Int)

/** Null when Android didn't give the list of apps. */
fun scanAbandonedApps(context: Context): List<AbandonedApp>? {
    val pm = context.packageManager
    val now = System.currentTimeMillis()
    val out = ArrayList<AbandonedApp>()
    for (ai in InstalledApps.apps(context) ?: return null) {
        if (ai.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM != 0) continue
        val pi = try { pm.getPackageInfo(ai.packageName, 0) } catch (e: Exception) { continue }
        val days = ((now - pi.lastUpdateTime) / 86_400_000L).toInt()
        if (days < 180) continue
        val label = try { pm.getApplicationLabel(ai).toString() } catch (e: Exception) { ai.packageName }
        out.add(AbandonedApp(label, ai.packageName, pi.lastUpdateTime, days))
    }
    return out.sortedByDescending { it.daysAgo }
}

@Composable
fun AbandonedAppsCard() {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    var apps by remember { mutableStateOf<List<AbandonedApp>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }
    fun refresh() {
        coroutineScope.launch {
            loaded = false
            val list = withContext(Dispatchers.Default) { scanAbandonedApps(context) }
            apps = list.orEmpty()
            failed = list == null
            loaded = true
        }
    }
    LaunchedEffect(Unit) { refresh() }
    InfoCard(stringResource(R.string.lbl_abandoned_apps)) {
        Text(
            stringResource(R.string.apps_that_have_not_been_updated_in_six_months_or),
            color = Color(0xFF9CA3AF), fontSize = 12.sp
        )
        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp))
                .clickable { if (failed) refresh() else expanded = !expanded }
                .padding(vertical = 8.dp, horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(text = if (expanded) "v" else ">", color = sovereignAccent, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.width(10.dp))
            Column {
                Text(text = stringResource(R.string.results), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text(
                    text = when {
                        !loaded -> tr(R.string.scanning)
                        failed -> tr(R.string.auto_apps_list_failed)
                        apps.isEmpty() -> tr(R.string.sv_every_app_you_installed_is_still)
                        else -> tr(R.string.auto_apps_untouched_for_6_months, apps.size)
                    },
                    color = Color(0xFF9CA3AF), fontSize = 12.sp
                )
            }
        }
        if (expanded && loaded && !failed) {
            if (apps.isEmpty()) {
                Text(stringResource(R.string.nothing_abandoned_clean_phone), color = Color(0xFF4ADE80), fontSize = 12.sp)
            } else {
                val fmt = localDateFormat("yMMMd")
                apps.forEach { app ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                try {
                                    val intent = android.content.Intent(
                                        android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                        android.net.Uri.parse("package:${app.packageName}")
                                    ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                                    context.startActivity(intent)
                                } catch (e: Exception) { }
                            }
                            .padding(vertical = 3.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(app.label, color = Color.White, fontSize = 13.sp)
                            Text(app.packageName, color = Color(0xFF9CA3AF), fontSize = 11.sp)
                        }
                        Text(
                            tr(R.string.sv_updated, fmt.format(java.util.Date(app.lastUpdateMs))),
                            color = Color(0xFFF87171), fontSize = 11.sp
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun StorageForecastCard() {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    var history by remember { mutableStateOf(StorageForecast.readHistory(context)) }
    var snapMessage by remember { mutableStateOf<String?>(null) }
    val proj = StorageForecast.projection(history)
    val freeNow = StorageForecast.freeBytesNow()
    InfoCard(stringResource(R.string.lbl_storage_forecast)) {
        Text(
            stringResource(R.string.sovereign_snapshots_your_free_space_once_a_day_a),
            color = Color(0xFF9CA3AF), fontSize = 12.sp
        )
        Spacer(modifier = Modifier.height(8.dp))
        if (freeNow >= 0) {
            StatusRow(
                tr(R.string.sv_free_right_now),
                String.format(java.util.Locale.US, "%.1f GB", freeNow / 1_000_000_000.0),
                freeNow > 2_000_000_000L
            )
        }
        StatusRow(stringResource(R.string.lbl_snapshots_recorded), "${history.size}", history.size >= 2)
        Spacer(modifier = Modifier.height(6.dp))
        Text(proj.text, color = if (proj.good) Color(0xFF4ADE80) else Color(0xFFF87171), fontSize = 12.sp)
        snapMessage?.let {
            Spacer(modifier = Modifier.height(6.dp))
            Text(it, color = Color(0xFF9CA3AF), fontSize = 12.sp)
        }
        Spacer(modifier = Modifier.height(6.dp))
        Button(
            onClick = {
                coroutineScope.launch {
                    withContext(Dispatchers.IO) { StorageForecast.recordSnapshot(context) }
                    history = StorageForecast.readHistory(context)
                    snapMessage = tr(R.string.sv_snapshot_saved_for_today)
                }
            },
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A35)),
            shape = RoundedCornerShape(8.dp)
        ) { Text(stringResource(R.string.snapshot_now), fontSize = 12.sp, color = Color.White) }
    }
}

@Composable
fun SettingsBackupCard() {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    var message by remember { mutableStateOf<String?>(null) }
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            coroutineScope.launch {
                val json = withContext(Dispatchers.IO) { SettingsBackup.exportJson(context) }
                val ok = withContext(Dispatchers.IO) {
                    try {
                        context.contentResolver.openOutputStream(uri)?.use { it.write(json.toByteArray(Charsets.UTF_8)) }
                        true
                    } catch (e: Exception) { false }
                }
                message = if (ok) tr(R.string.sv_settings_backup_saved) else tr(R.string.sv_could_not_write_that_file)
            }
        }
    }
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            coroutineScope.launch {
                val text = withContext(Dispatchers.IO) {
                    try {
                        context.contentResolver.openInputStream(uri)?.bufferedReader()?.readText()
                    } catch (e: Exception) { null }
                }
                message = if (text == null) {
                    tr(R.string.sv_could_not_read_that_file)
                } else {
                    withContext(Dispatchers.IO) { SettingsBackup.importJson(context, text) }
                }
            }
        }
    }
    InfoCard(stringResource(R.string.lbl_settings_backup)) {
        Text(
            stringResource(R.string.save_sovereign_s_own_setup_theme_style_packs_tog),
            color = currentTheme().mutedText, fontSize = 12.sp
        )
        Spacer(modifier = Modifier.height(8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Button(
                onClick = { exportLauncher.launch("sovereign-settings-backup.json") },
                colors = ButtonDefaults.buttonColors(containerColor = currentTheme().accent),
                shape = RoundedCornerShape(8.dp)
            ) { Text(stringResource(R.string.export_settings), fontSize = 12.sp, color = currentTheme().buttonText) }
            Button(
                onClick = { importLauncher.launch(arrayOf("application/json")) },
                colors = ButtonDefaults.buttonColors(containerColor = currentTheme().accent),
                shape = RoundedCornerShape(8.dp)
            ) { Text(stringResource(R.string.import_settings), fontSize = 12.sp, color = currentTheme().buttonText) }
        }
        message?.let {
            Spacer(modifier = Modifier.height(6.dp))
            Text(it, color = currentTheme().mutedText, fontSize = 12.sp)
        }
    }
}


@Composable
fun SpiritSectionHeader(title: String) {
    Text(
        text = title,
        color = sovereignAccent,
        fontSize = 13.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(top = 16.dp, bottom = 2.dp)
    )
}

@Composable
fun SovereignSpiritLink() {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE) }
    var autoStart by remember { mutableStateOf(prefs.getBoolean("auto_start", true)) }

    var rootModeText by remember { mutableStateOf(tr(R.string.checking)) }
    var rootModeGood by remember { mutableStateOf(true) }
    var allSpiritApps by remember { mutableStateOf<List<SpiritAppEntry>>(emptyList()) }
    var spiritPolicies by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var appSearchQuery by remember { mutableStateOf("") }
    var testResultMap by remember { mutableStateOf<Map<String, String>>(emptyMap()) }

    var promptInfo by remember { mutableStateOf<AppRequestInfo?>(null) }
    var promptDecisionContinuation by remember { mutableStateOf<kotlinx.coroutines.CancellableContinuation<GateDecision>?>(null) }
    var promptTimeLeft by remember { mutableStateOf(30) }

    var pendingBulkAction by remember { mutableStateOf<BulkAction?>(null) }
    var isExecutingBulkAction by remember { mutableStateOf(false) }
    var bulkActionResultMessage by remember { mutableStateOf<String?>(null) }
    var isBulkActionError by remember { mutableStateOf(false) }

    var isExpanded by remember {
        mutableStateOf(prefs.getBoolean("spirit_list_expanded", true))
    }
    var showAll by remember {
        mutableStateOf(prefs.getBoolean("spirit_show_all", false))
    }

    LaunchedEffect(appSearchQuery) {
        if (appSearchQuery.isNotBlank() && !isExpanded) {
            isExpanded = true
            prefs.edit().putBoolean("spirit_list_expanded", true).apply()
        }
    }

    fun setSpiritPolicy(app: SpiritAppEntry, value: String) {
        val newMode = if (value == "ask") null else value
        coroutineScope.launch {
            updateDaemonAppPolicy(
                context = context,
                pkg = app.packageName,
                newMode = newMode,
                onSuccess = {
                    coroutineScope.launch {
                        val storeJson = SovereignBridge.policyRead(context)
                        spiritPolicies = parseDaemonStoreToMap(storeJson)
                    }
                    Toast.makeText(context, context.getString(R.string.fmt_saved, app.name), Toast.LENGTH_SHORT).show()
                },
                onError = {
                    coroutineScope.launch {
                        val storeJson = SovereignBridge.policyRead(context)
                        spiritPolicies = parseDaemonStoreToMap(storeJson)
                    }
                }
            )
        }
    }

    LaunchedEffect(Unit) {
        val rooted = RootShell.isRooted()
        rootModeText = if (rooted) "Root" else tr(R.string.sv_no_root)
        rootModeGood = rooted

        withContext(Dispatchers.IO) {
            try {
                performSpiritPolicyMigrationIfNeeded(context)

                val storeJson = SovereignBridge.policyRead(context)
                spiritPolicies = parseDaemonStoreToMap(storeJson)

                val pm = context.packageManager
                val pmOutput = RootShell.execute("pm list packages --user 0 -3")
                val packageNames = mutableListOf<String>()
                if (pmOutput.isNotBlank() && !pmOutput.startsWith("Error")) {
                    pmOutput.lineSequence().forEach { line ->
                        val trimmed = line.trim()
                        if (trimmed.startsWith("package:")) {
                            packageNames.add(trimmed.removePrefix("package:"))
                        }
                    }
                }
                val entries = if (packageNames.isNotEmpty()) {
                    packageNames.mapNotNull { pkg ->
                        try {
                            val appInfo = pm.getApplicationInfo(pkg, 0)
                            val name = try {
                                pm.getApplicationLabel(appInfo).toString()
                            } catch (e: Exception) {
                                pkg
                            }
                            SpiritAppEntry(name, pkg)
                        } catch (e: Exception) {
                            null
                        }
                    }.sortedBy { it.name.lowercase() }
                } else {
                    val apps = pm.getInstalledApplications(0)
                    apps.filter { (it.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) == 0 && (it.flags and android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0 }
                        .map { app ->
                            SpiritAppEntry(
                                try { pm.getApplicationLabel(app).toString() } catch (e: Exception) { app.packageName },
                                app.packageName
                            )
                        }.sortedBy { it.name.lowercase() }
                }
                val visibleEntries = entries.filter { it.packageName !in POLICY_EXCLUDED_PACKAGES }
                allSpiritApps = visibleEntries
            } catch (e: Exception) {
                allSpiritApps = emptyList()
            }
        }
    }

    val visibleSpiritApps = remember(allSpiritApps, spiritPolicies, showAll) {
        if (showAll) {
            allSpiritApps
        } else {
            allSpiritApps.filter { app ->
                spiritPolicies.containsKey(app.packageName) ||
                        app.packageName == context.packageName
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Transparent)
            .padding(16.dp)
            .verticalScroll(rememberTabScroll("spirit"))
            .padding(bottom = 96.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        TabHeader("✨", tr(R.string.sv_spirit_link), tr(R.string.sv_system_api_bridge))
        PermissionDriftCard()
        LeftoversCard()

        var nativeConnected by remember { mutableStateOf(false) }
        var nativeVersion by remember { mutableStateOf("—") }
        var nativeMode by remember { mutableStateOf("—") }
        var nativeUptime by remember { mutableStateOf("—") }
        var nativeBootState by remember { mutableStateOf("—") }
        var pingReplyText by remember { mutableStateOf<String?>(null) }
        var isPinging by remember { mutableStateOf(false) }

        // Foxlink lane state, for the Spirit Link Status card below (2026-11-25).
        val wirelessStatus by WirelessDebuggingManager.status.collectAsState()

        LaunchedEffect(Unit) {
            if (RootShell.isRooted()) {
                val st = SovereignBridge.state(context)
                nativeConnected = (st == SovereignBridge.State.READY)
                if (nativeConnected) {
                    val statusStr = SovereignBridge.getStatus(context)
                    if (statusStr.startsWith("ok")) {
                        val kvMap = statusStr.removePrefix("ok").trim().split(" ")
                            .mapNotNull {
                                val parts = it.split("=")
                                if (parts.size == 2) parts[0] to parts[1] else null
                            }.toMap()
                        nativeVersion = kvMap["version"] ?: SOVEREIGN_DAEMON_VERSION
                        nativeMode = kvMap["mode"] ?: "—"
                        val uptimeSecs = kvMap["uptime_s"] ?: "0"
                        nativeUptime = "${uptimeSecs}s"
                    }
                    val bootStateStr = SovereignBridge.getBootState(context)
                    if (bootStateStr.startsWith("ok")) {
                        nativeBootState = bootStateStr.removePrefix("ok").trim()
                    }
                }
            }
        }

        SpiritSectionHeader(tr(R.string.sov2_connection).uppercase())
        InfoCard(stringResource(R.string.lbl_sovereign_native)) {
            StatusRow(stringResource(R.string.lbl_native_bridge), if (nativeConnected) "Connected" else tr(R.string.sv_not_running_2), nativeConnected)
            if (nativeConnected) {
                StatusRow(stringResource(R.string.lbl_version), nativeVersion, true)
                StatusRow(stringResource(R.string.lbl_mode), nativeMode, true)
                StatusRow(stringResource(R.string.lbl_uptime), nativeUptime, true)
                StatusRow(stringResource(R.string.lbl_boot_state), nativeBootState, true)
                Spacer(modifier = Modifier.height(8.dp))
                Button(
                    onClick = {
                        isPinging = true
                        pingReplyText = null
                        coroutineScope.launch {
                            val reply = SovereignBridge.execute(context, "ping")
                            pingReplyText = reply
                            isPinging = false
                        }
                    },
                    enabled = !isPinging,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = sovereignAccent,
                        contentColor = Color.White
                    ),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text(text = if (isPinging) tr(R.string.auto_pinging) else tr(R.string.sv_ping_daemon), fontWeight = FontWeight.Bold)
                }
                if (pingReplyText != null) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(text = pingReplyText!!, color = Color.White, fontSize = 12.sp)
                }
            } else if (rootModeGood) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.core_module_daemon_not_reachable_is_the_sovereig),
                    color = Color.Gray,
                    fontSize = 12.sp
                )
            }
        }

        FoxlinkGuidedStartCard(
            isRooted = rootModeGood,
            onRefreshState = {}
        )

        Stage3ShizukuCard()

        ShizukuAppsCard()

        SpiritSectionHeader(tr(R.string.sv_privacy_security))
        PermissionAuditorCard()
        OpenDoorsCard()
        BreachWatchCard()
        SideloadWatchCard()
        NotificationCatcherCard()
        ClipboardGuardCard()
        SpiritSectionHeader(tr(R.string.sv_usage_storage))
        DataUsageCard()
        CacheSizesCard()
        ScreenTimeCard()
        AppTimelineCard()
        BatteryHealthCard()
        StorageBreakdownCard()
        StorageForecastCard()
        BigFilesCard()
        ConnectionDoctorCard()
        SpiritSectionHeader(tr(R.string.sv_app_health))
        NotificationHealthCard()
        SmartFreezeCard()
        AbandonedAppsCard()

        SpiritSectionHeader(tr(R.string.sv_spirit_link_control))
        InfoCard(stringResource(R.string.lbl_spirit_link_status)) {
            StatusRow(stringResource(R.string.lbl_version), if (nativeConnected) (if (nativeVersion != "—") nativeVersion else SOVEREIGN_DAEMON_VERSION) else "—", nativeConnected)
            // Spirit Link is bigger than the daemon (founder call, 2026-11-25):
            // no daemon but the Foxlink lane is up = Spirit Link is Running.
            // Version and Mode below keep reporting the daemon/root facts.
            val foxlinkUp = !rootModeGood && wirelessStatus == WirelessStatus.Connected
            val primaryStatus = if (nativeConnected) "Running (Sovereign)" else if (foxlinkUp) "Running" else tr(R.string.sv_not_running)
            StatusRow(stringResource(R.string.lbl_status), primaryStatus, nativeConnected || foxlinkUp)
            StatusRow(stringResource(R.string.lbl_mode), rootModeText, rootModeGood)
            Spacer(modifier = Modifier.height(8.dp))
            Button(
                onClick = {
                    val allowedCount = spiritPolicies.values.count { it == "allow" }
                    val deniedCount = spiritPolicies.values.count { it == "deny" }
                    val appVersion = try {
                        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "?"
                    } catch (e: Exception) { "?" }
                    val report = buildString {
                        appendLine("Sovereign Spirit Report")
                        appendLine("Device: ${android.os.Build.MODEL} - Android ${android.os.Build.VERSION.RELEASE} (${android.os.Build.ID})")
                        appendLine("Sovereign: v$appVersion")
                        appendLine("Spirit Link: $primaryStatus")
                        appendLine("Mode: $rootModeText")
                        appendLine("Daemon: ${if (nativeConnected) "connected" else "not running"}")
                        if (nativeConnected) {
                            appendLine("Daemon version: $nativeVersion")
                            appendLine("Daemon mode: $nativeMode")
                            appendLine("Daemon uptime: $nativeUptime")
                            appendLine("Boot state: $nativeBootState")
                        }
                        appendLine("Foxlink lane: $wirelessStatus")
                        appendLine("App access: $allowedCount allowed, $deniedCount denied, ${spiritPolicies.size} apps with a saved choice")
                    }
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, report)
                    }
                    context.startActivity(Intent.createChooser(send, "Share Spirit Report"))
                },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = sovereignAccent,
                    contentColor = Color.White
                ),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(text = stringResource(R.string.share_spirit_report), fontWeight = FontWeight.Bold)
            }
            Text(
                stringResource(R.string.one_tap_makes_a_plain_text_summary_of_this_scree),
                color = Color(0xFF9CA3AF), fontSize = 11.sp
            )
        }
        InfoCard(stringResource(R.string.lbl_app_access)) {
            Text(stringResource(R.string.controls_access_to_sovereign_s_spirit_link), color = Color(0xFF9CA3AF), fontSize = 12.sp)
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = { pendingBulkAction = BulkAction.ALLOW_ALL },
                    enabled = !isExecutingBulkAction,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A35)),
                    shape = RoundedCornerShape(8.dp),
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp)
                ) {
                    FitText(stringResource(R.string.allow_all), fontSize = 11.sp, color = Color(0xFF22C55E), fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                }
                Button(
                    onClick = { pendingBulkAction = BulkAction.DENY_ALL },
                    enabled = !isExecutingBulkAction,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A35)),
                    shape = RoundedCornerShape(8.dp),
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp)
                ) {
                    FitText(stringResource(R.string.deny_all), fontSize = 11.sp, color = Color(0xFFEF4444), fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                }
                Button(
                    onClick = { pendingBulkAction = BulkAction.RESET_ALL },
                    enabled = !isExecutingBulkAction,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A35)),
                    shape = RoundedCornerShape(8.dp),
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp)
                ) {
                    FitText(stringResource(R.string.reset_all), fontSize = 11.sp, color = sovereignAccent, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                }
            }

            if (bulkActionResultMessage != null) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = bulkActionResultMessage!!,
                    color = if (isBulkActionError) Color(0xFFEF4444) else Color(0xFF22C55E),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = appSearchQuery,
                onValueChange = { appSearchQuery = it },
                singleLine = true,
                placeholder = { Text(stringResource(R.string.search_apps_3), color = Color.Gray) },
                modifier = Modifier.fillMaxWidth(),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Color(0xFFF97316),
                    unfocusedBorderColor = Color.Gray,
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White
                )
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.clickable {
                        val newExpanded = !isExpanded
                        isExpanded = newExpanded
                        prefs.edit().putBoolean("spirit_list_expanded", newExpanded).apply()
                    },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.app_list),
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (isExpanded) "▲" else "▼",
                        color = Color(0xFFF97316),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = if (allSpiritApps.isEmpty()) tr(R.string.loading) else tr(R.string.auto_apps, visibleSpiritApps.size),
                        color = Color.Gray,
                        fontSize = 12.sp
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Row(
                        modifier = Modifier.clickable {
                            val newShowAll = !showAll
                            showAll = newShowAll
                            prefs.edit().putBoolean("spirit_show_all", newShowAll).apply()
                        },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = showAll,
                            onCheckedChange = { checked ->
                                showAll = checked
                                prefs.edit().putBoolean("spirit_show_all", checked).apply()
                            },
                            colors = CheckboxDefaults.colors(checkedColor = Color(0xFFF97316))
                        )
                        Text(
                            text = stringResource(R.string.show_all),
                            color = Color.Gray,
                            fontSize = 12.sp
                        )
                    }
                }
            }
            AnimatedVisibility(visible = isExpanded) {
                Column {
                    Spacer(modifier = Modifier.height(4.dp))
                    if (visibleSpiritApps.isEmpty()) {
                        StatusRow(stringResource(R.string.lbl_apps), if (allSpiritApps.isEmpty()) tr(R.string.loading) else tr(R.string.sv_no_matching_apps), false)
                    } else {
                        val shownApps = if (appSearchQuery.isBlank()) visibleSpiritApps
                        else visibleSpiritApps.filter { it.name.contains(appSearchQuery, ignoreCase = true) || it.packageName.contains(appSearchQuery, ignoreCase = true) }
                        if (shownApps.isEmpty()) {
                            StatusRow(stringResource(R.string.lbl_apps), tr(R.string.sv_no_matches), false)
                        } else {
                            shownApps.forEach { app ->
                                val state = spiritPolicies[app.packageName] ?: if (app.packageName == context.packageName) "allow" else "ask"
                                Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                                    PolicyRow(
                                        name = app.name,
                                        stateText = "${when (state) { "allow" -> tr(R.string.st_granted); "deny" -> tr(R.string.st_denied); else -> tr(R.string.ask) }} · ${app.packageName}",
                                        stateColor = when (state) { "allow" -> Color(0xFF22C55E); "deny" -> Color(0xFFEF4444); else -> Color(0xFFF97316) },
                                        locked = app.packageName == context.packageName,
                                        onAllow = { setSpiritPolicy(app, "allow") },
                                        onAsk = { setSpiritPolicy(app, "ask") },
                                        onDeny = { setSpiritPolicy(app, "deny") }
                                    )
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Button(
                                        onClick = {
                                            coroutineScope.launch {
                                                val missingScopes = if (state == "allow") {
                                                    listOf("shell.exec", "modules.install", "power.control")
                                                } else {
                                                    listOf("stats.read", "device.info", "modules.list", "apps.freeze", "apps.debloat", "settings.write", "modules.toggle")
                                                }
                                                val res = SpiritGate.requestAccess(
                                                    context = context,
                                                    pkg = app.packageName,
                                                    scopes = missingScopes,
                                                    reason = tr(R.string.ms_test_request_reason),
                                                    showPrompt = { reqInfo ->
                                                        kotlinx.coroutines.suspendCancellableCoroutine { cont ->
                                                            promptInfo = reqInfo
                                                            promptDecisionContinuation = cont
                                                        }
                                                    }
                                                )
                                                testResultMap = testResultMap + (app.packageName to res)
                                                Toast.makeText(context, res, Toast.LENGTH_SHORT).show()
                                            }
                                        },
                                        modifier = Modifier.fillMaxWidth().height(32.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A35)),
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                                    ) {
                                        Text(stringResource(R.string.test_request_simulated), color = sovereignAccent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                    }
                                    if (testResultMap[app.packageName] != null) {
                                        Spacer(modifier = Modifier.height(2.dp))
                                        Text(text = testResultMap[app.packageName]!!, color = Color.White, fontSize = 11.sp)
                                    }
                                    Spacer(modifier = Modifier.height(8.dp))
                                }
                            }
                        }
                    }
                    StatusRow(stringResource(R.string.lbl_new_app), tr(R.string.ask), false)
                }
            }
        }
        Spacer(modifier = Modifier.height(8.dp))

        InfoCard(stringResource(R.string.lbl_spirit_link_log)) {
            var logLines by remember { mutableStateOf<List<String>>(emptyList()) }
            var logError by remember { mutableStateOf<String?>(null) }
            var isLoadingLog by remember { mutableStateOf(false) }

            val fetchLog = {
                isLoadingLog = true
                coroutineScope.launch {
                    val rawLog = SovereignBridge.execute(context, "get-log-tail 200")
                    if (rawLog.startsWith("ok")) {
                        val filtered = rawLog.lines()
                            .filter { it.contains("spirit", ignoreCase = true) }
                            .takeLast(15)
                        logLines = filtered
                        logError = null
                    } else {
                        // A daemon error used to render as "No requests
                        // yet" - indistinguishable from an empty log.
                        logLines = emptyList()
                        val reason = rawLog.removePrefix("Error:").trim()
                        logError = if (reason == "Daemon not ready") tr(R.string.auto_daemon_not_ready) else reason.take(140)
                    }
                    isLoadingLog = false
                }
            }

            LaunchedEffect(Unit) {
                fetchLog()
            }

            if (logLines.isEmpty()) {
                Text(text = if (isLoadingLog) tr(R.string.sv_loading_log) else logError ?: tr(R.string.sv_no_requests_yet), color = Color.Gray, fontSize = 12.sp)
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    logLines.forEach { line ->
                        Text(text = line, color = Color(0xFFE0E7FF), fontSize = 11.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            Button(
                onClick = { fetchLog() },
                enabled = !isLoadingLog,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A35), contentColor = Color.White),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(stringResource(R.string.refresh_log), color = sovereignAccent, fontWeight = FontWeight.Bold)
            }
        }

        InfoCard(stringResource(R.string.lbl_api_settings)) {
            SwitchRow(tr(R.string.auto_auto_start), autoStart) { newState ->
                autoStart = newState
                prefs.edit().putBoolean("auto_start", newState).apply()
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f, fill = false)
                ) {
                    FitText(
                        text = stringResource(R.string.notifications),
                        color = Color.Gray,
                        fontSize = 14.sp,
                        softWrap = false,
                        maxLines = 1
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    V2Pill()
                }
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.off),
                    color = Color(0xFFF87171),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = androidx.compose.ui.text.style.TextAlign.End
                )
            }
        }
    }

    if (promptInfo != null) {
        val info = promptInfo!!
        val scopeNameMap = mapOf(
            "stats.read" to tr(R.string.sov4_read_device_stats),
            "device.info" to tr(R.string.sov4_read_device_info),
            "modules.list" to tr(R.string.sov4_list_modules),
            "apps.freeze" to tr(R.string.sov4_freeze_apps),
            "apps.debloat" to tr(R.string.sov4_remove_apps),
            "settings.write" to tr(R.string.sov4_change_system_settings),
            "modules.toggle" to tr(R.string.sov4_enable_disable_modules),
            "shell.exec" to tr(R.string.sov4_run_shell_commands),
            "modules.install" to tr(R.string.sov4_install_modules),
            "power.control" to tr(R.string.sov4_reboot_power_control)
        )
        val mappedScopes = info.scopes.map { scopeNameMap[it] ?: it }

        LaunchedEffect(promptInfo) {
            promptTimeLeft = 30
            while (promptTimeLeft > 0 && promptInfo != null) {
                kotlinx.coroutines.delay(1000)
                promptTimeLeft--
            }
            if (promptInfo != null) {
                val cont = promptDecisionContinuation
                promptDecisionContinuation = null
                promptInfo = null
                cont?.resume(GateDecision.DENY, null)
            }
        }

        AlertDialog(
            onDismissRequest = {
                val cont = promptDecisionContinuation
                promptDecisionContinuation = null
                promptInfo = null
                cont?.resume(GateDecision.DENY, null)
            },
            title = {
                Text(
                    text = stringResource(R.string.fmt_requesting_access, promptTimeLeft),
                    color = Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column {
                    Text(text = stringResource(R.string.fmt_app_pkg, info.appName, info.packageName), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(text = stringResource(R.string.fmt_cert_fingerprint, info.certFingerprint), color = Color.Gray, fontSize = 11.sp)
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(text = stringResource(R.string.requested_scopes), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    mappedScopes.forEach { scopeText ->
                        Text(text = "• $scopeText", color = sovereignAccent, fontSize = 12.sp)
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(text = stringResource(R.string.fmt_reason_label, info.reason), color = Color.Gray, fontSize = 12.sp)
                }
            },
            containerColor = currentTheme().cardFill,
            confirmButton = {
                FlowRow(verticalArrangement = Arrangement.spacedBy(6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(
                        onClick = {
                            val cont = promptDecisionContinuation
                            promptDecisionContinuation = null
                            promptInfo = null
                            cont?.resume(GateDecision.ONCE, null)
                        }
                    ) {
                        Text(stringResource(R.string.allow_once), color = Color(0xFF4ADE80), fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                    TextButton(
                        onClick = {
                            val cont = promptDecisionContinuation
                            promptDecisionContinuation = null
                            promptInfo = null
                            cont?.resume(GateDecision.ALWAYS, null)
                        }
                    ) {
                        Text(stringResource(R.string.allow_always), color = sovereignAccent, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        val cont = promptDecisionContinuation
                        promptDecisionContinuation = null
                        promptInfo = null
                        cont?.resume(GateDecision.DENY, null)
                    }
                ) {
                    Text(stringResource(R.string.deny), color = Color(0xFFEF4444), fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
            }
        )
    }

    if (pendingBulkAction != null) {
        val action = pendingBulkAction!!
        val titleText = when (action) {
            BulkAction.ALLOW_ALL -> tr(R.string.sv_allow_all_apps)
            BulkAction.DENY_ALL -> tr(R.string.sv_deny_all_apps)
            BulkAction.RESET_ALL -> tr(R.string.sv_reset_all_policies)
        }
        val bodyText = when (action) {
            BulkAction.ALLOW_ALL -> tr(R.string.sv_every_app_in_this_list_gets)
            BulkAction.DENY_ALL -> tr(R.string.sv_every_app_in_this_list_will)
            BulkAction.RESET_ALL -> tr(R.string.sv_every_saved_spirit_policy_is_removed)
        }
        val confirmBtnText = when (action) {
            BulkAction.ALLOW_ALL -> tr(R.string.allow_all)
            BulkAction.DENY_ALL -> tr(R.string.deny_all)
            BulkAction.RESET_ALL -> tr(R.string.reset_all)
        }

        AlertDialog(
            onDismissRequest = { pendingBulkAction = null },
            title = { Text(titleText, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold) },
            text = { Text(bodyText, color = Color.Gray, fontSize = 13.sp) },
            containerColor = currentTheme().cardFill,
            confirmButton = {
                TextButton(
                    onClick = {
                        val currentAction = pendingBulkAction!!
                        pendingBulkAction = null
                        isExecutingBulkAction = true
                        coroutineScope.launch {
                            val res = applyBulkSpiritPolicy(context, visibleSpiritApps, currentAction)
                            if (res.isSuccess) {
                                bulkActionResultMessage = res.getOrNull()
                                isBulkActionError = false
                                val storeJson = SovereignBridge.policyRead(context)
                                spiritPolicies = parseDaemonStoreToMap(storeJson)
                            } else {
                                bulkActionResultMessage = res.exceptionOrNull()?.message ?: tr(R.string.sv_bulk_action_failed)
                                isBulkActionError = true
                            }
                            isExecutingBulkAction = false
                        }
                    }
                ) {
                    Text(confirmBtnText, color = sovereignAccent, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingBulkAction = null }) {
                    Text(stringResource(R.string.cancel), color = Color.Gray)
                }
            }
        )
    }
}

@Composable
fun SwitchRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = label, color = Color.Gray, fontSize = 14.sp, modifier = Modifier.weight(1f, fill = false))
        Spacer(modifier = Modifier.width(8.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color(0xFFF97316),
                checkedTrackColor = Color(0xFFF97316).copy(alpha = 0.5f)
            )
        )
    }
}

@Composable
fun SovereignTools(onOpenVault: () -> Unit = {}) {
    var showRoadmapScreen by remember { mutableStateOf(false) }
    var showEventsScreen by remember { mutableStateOf(false) }
    var showRootCheckScreen by remember { mutableStateOf(false) }
    var showBackupScreen by remember { mutableStateOf(false) }

    LaunchedEffect(showRootCheckScreen, showEventsScreen, showRoadmapScreen, showBackupScreen) {
        TabJumperGate.hidden = showRootCheckScreen || showEventsScreen || showRoadmapScreen || showBackupScreen
    }
    DisposableEffect(Unit) {
        onDispose { TabJumperGate.hidden = false }
    }

    if (showRootCheckScreen) {
        RootCheckScreen(onBack = { showRootCheckScreen = false })
    } else if (showBackupScreen) {
        SovereignBackupScreen(onBack = { showBackupScreen = false })
    } else if (showEventsScreen) {
        EventsScreen(onBack = { showEventsScreen = false })
    } else if (showRoadmapScreen) {
        RoadmapScreen(onBack = { showRoadmapScreen = false })
    } else {
        val coroutineScope = rememberCoroutineScope()
        var showDialog by remember { mutableStateOf(false) }
        var selectedActionName by remember { mutableStateOf("") }
        var selectedCommand by remember { mutableStateOf("") }
        var detectedRom by remember { mutableStateOf<RomDetect.Rom?>(null) }
        val uriHandler = LocalUriHandler.current
        val context = LocalContext.current

        var safeApps by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
        var showDebloatDialog by remember { mutableStateOf(false) }
        var appToRemoval by remember { mutableStateOf<Pair<String, String>?>(null) }

        LaunchedEffect(Unit) {
            detectedRom = detectCustomRom()
            withContext(Dispatchers.IO) {
                try {
                    val pm = context.packageManager
                    val installed = InstalledApps.apps(context).orEmpty()
                    val filtered = installed.filter { SAFE_BLOATWARE_LIST.contains(it.packageName) }
                        .map { it.packageName to pm.getApplicationLabel(it).toString() }
                        .sortedBy { it.second }
                    safeApps = filtered
                } catch (e: Exception) {
                    safeApps = emptyList()
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Transparent)
                .padding(16.dp)
                .verticalScroll(rememberTabScroll("tools"))
                .padding(bottom = 96.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            TabHeader("🔧", "TOOLS", tr(R.string.sv_power_tools_for_power_users))
            ShellConsoleCard()
            LogcatCard()
            FilesToolCard()
            AppLockCard()
            SideloadTrackerCard()
            WhenDoCard()
            InfoCard(stringResource(R.string.lbl_root_check)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showRootCheckScreen = true }
                        .padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                        Text(text = stringResource(R.string.str_10), fontSize = 24.sp)
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(
                                text = stringResource(R.string.root_check),
                                color = Color.White,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = stringResource(R.string.what_rules_this_phone_u2014_and_how_we_know),
                                color = Color.Gray,
                                fontSize = 12.sp
                            )
                        }
                    }
                    FitText(
                        text = stringResource(R.string.open_u2192),
                        color = sovereignAccent,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        softWrap = false,
                        maxLines = 1
                    )
                }
            }
            InfoCard(stringResource(R.string.lbl_sovereign_roadmap)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showRoadmapScreen = true }
                        .padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                        Text(text = stringResource(R.string.str_11), fontSize = 24.sp)
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = stringResource(R.string.v2_roadmap),
                                    color = Color.White,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                V2Pill()
                            }
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = tr(R.string.auto_vote_subtitle),
                                color = Color.Gray,
                                fontSize = 12.sp
                            )
                        }
                    }
                    FitText(
                        text = stringResource(R.string.view),
                        color = sovereignAccent,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        softWrap = false,
                        maxLines = 1
                    )
                }
            }
            InfoCard(stringResource(R.string.lbl_sovereign_backup)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showBackupScreen = true }
                        .padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                        Text(text = stringResource(R.string.str_12), fontSize = 24.sp)
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(
                                text = stringResource(R.string.backup),
                                color = Color.White,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = stringResource(R.string.save_your_apps_and_files_restore_them_on_any_rom),
                                color = Color.Gray,
                                fontSize = 12.sp
                            )
                        }
                    }
                    FitText(
                        text = stringResource(R.string.open_u2192),
                        color = sovereignAccent,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        softWrap = false,
                        maxLines = 1
                    )
                }
            }
            InfoCard(stringResource(R.string.lbl_community_events)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showEventsScreen = true }
                        .padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                        Text(text = stringResource(R.string.str_13), fontSize = 24.sp)
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(
                                text = stringResource(R.string.events),
                                color = Color.White,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = stringResource(R.string.court_night_egg_hunts_and_the_winners_hall),
                                color = Color.Gray,
                                fontSize = 12.sp
                            )
                        }
                    }
                    FitText(
                        text = stringResource(R.string.view),
                        color = sovereignAccent,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        softWrap = false,
                        maxLines = 1
                    )
                }
            }
            InfoCard(stringResource(R.string.lbl_security_privacy)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenVault() }
                        .padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                        Text(text = stringResource(R.string.str_14), fontSize = 24.sp)
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(
                                text = stringResource(R.string.password_vault_2),
                                color = Color.White,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = stringResource(R.string.local_encrypted_offline),
                                color = Color.Gray,
                                fontSize = 12.sp
                            )
                        }
                    }
                    FitText(
                        text = stringResource(R.string.open_2),
                        color = sovereignAccent,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        softWrap = false,
                        maxLines = 1
                    )
                }
            }
            InfoCard(stringResource(R.string.lbl_smart_debloat)) {
                StatusRow(stringResource(R.string.lbl_safe_to_remove), tr(R.string.auto_apps, safeApps.size), true)
                Spacer(modifier = Modifier.height(8.dp))
                if (safeApps.isEmpty()) {
                    StatusRow(stringResource(R.string.lbl_status), tr(R.string.sv_no_safe_bloatware_found), true)
                } else {
                    safeApps.forEach { (pkg, name) ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(text = name, color = Color.White, fontSize = 14.sp, modifier = Modifier.weight(1f))
                            Button(
                                onClick = {
                                    appToRemoval = pkg to name
                                    showDebloatDialog = true
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = Color(0xFFDC2626),
                                    contentColor = Color.White
                                ),
                                shape = RoundedCornerShape(6.dp),
                                modifier = Modifier.height(32.dp)
                            ) {
                                Text(text = stringResource(R.string.remove), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                StatusRow(stringResource(R.string.lbl_don_t_touch), tr(R.string.sv_protected), false)
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.only_pre_approved_safe_apps_are_listed_system_ap),
                    color = Color(0xFFF87171),
                    fontSize = 11.sp
                )
            }
            InfoCard(stringResource(R.string.lbl_full_device_backup)) {
                StatusRow(stringResource(R.string.lbl_full_backup), tr(R.string.sv_not_built_yet), false)
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    stringResource(R.string.a_full_device_backup_isn_t_built_yet_so_there_is),
                    color = Color(0xFF9CA3AF), fontSize = 12.sp
                )
            }
            InfoCard(stringResource(R.string.lbl_rescue_mode)) {
                BootGuardStatus()
            }
            InfoCard(stringResource(R.string.lbl_power_menu)) {
                val buttons = listOf(
                    tr(R.string.pm_reboot) to "reboot",
                    tr(R.string.pm_soft_reboot) to "setprop ctl.restart zygote",
                    tr(R.string.pm_recovery) to "reboot recovery",
                    tr(R.string.pm_fastboot) to "reboot bootloader",
                    tr(R.string.pm_power_off) to "reboot -p"
                )
                Column(modifier = Modifier.fillMaxWidth()) {
                    buttons.forEach { (name, cmd) ->
                        Button(
                            onClick = {
                                selectedActionName = name
                                selectedCommand = cmd
                                showDialog = true
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFF2A2A35),
                                contentColor = Color.White
                            ),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text(text = name, fontWeight = FontWeight.Bold, color = Color(0xFFF97316))
                        }
                    }
                }
            }

            if (showDialog) {
                AlertDialog(
                    onDismissRequest = { showDialog = false },
                    title = { Text(stringResource(R.string.fmt_confirm_action, selectedActionName), color = Color.White) },
                    text = { Text(stringResource(R.string.fmt_confirm_execute, selectedActionName), color = Color.Gray) },
                    containerColor = currentTheme().cardFill,
                    confirmButton = {
                        TextButton(
                            onClick = {
                                showDialog = false
                                coroutineScope.launch {
                                    val res = RootShell.execute(selectedCommand)
                                    if (res.startsWith("Error")) {
                                        Toast.makeText(context, context.getString(R.string.fmt_couldnt_run, selectedActionName), Toast.LENGTH_LONG).show()
                                    }
                                }
                            }
                        ) {
                            Text(stringResource(R.string.yes), color = Color(0xFFF97316), fontWeight = FontWeight.Bold)
                        }
                    },
                    dismissButton = {
                        TextButton(
                            onClick = { showDialog = false }
                        ) {
                            Text(stringResource(R.string.cancel), color = Color.Gray)
                        }
                    }
                )
            }

            if (showDebloatDialog && appToRemoval != null) {
                val (pkg, name) = appToRemoval!!
                AlertDialog(
                    onDismissRequest = { showDebloatDialog = false },
                    title = { Text(stringResource(R.string.fmt_remove_q, name), color = Color.White) },
                    text = { Text(stringResource(R.string.fmt_remove_factory_reset, name), color = Color.Gray) },
                    containerColor = currentTheme().cardFill,
                    confirmButton = {
                        TextButton(
                            onClick = {
                                showDebloatDialog = false
                                coroutineScope.launch {
                                    val res = RootShell.execute("pm uninstall -k --user 0 $pkg")
                                    if (res.contains("Success")) {
                                        android.widget.Toast.makeText(context, context.getString(R.string.fmt_name_removed, name), android.widget.Toast.LENGTH_SHORT).show()
                                    } else {
                                        android.widget.Toast.makeText(context, context.getString(R.string.fmt_couldnt_remove, name), android.widget.Toast.LENGTH_SHORT).show()
                                    }
                                    val left = withContext(Dispatchers.IO) {
                                        val pm = context.packageManager
                                        InstalledApps.apps(context)?.filter { SAFE_BLOATWARE_LIST.contains(it.packageName) }
                                            ?.map { it.packageName to pm.getApplicationLabel(it).toString() }
                                            ?.sortedBy { it.second }
                                    }
                                    safeApps = left ?: if (res.contains("Success")) safeApps.filter { it.first != pkg } else safeApps
                                }
                            }
                        ) {
                            Text(stringResource(R.string.confirm), color = Color(0xFFDC2626), fontWeight = FontWeight.Bold)
                        }
                    },
                    dismissButton = {
                        TextButton(
                            onClick = { showDebloatDialog = false }
                        ) {
                            Text(stringResource(R.string.cancel), color = Color.Gray)
                        }
                    }
                )
            }
            var spyState by remember { mutableStateOf<SpyCatcher.State?>(null) }
            var fwApps by remember { mutableStateOf<Int?>(null) }
            LaunchedEffect(Unit) {
                spyState = SpyCatcher.state(context)
                fwApps = AppFirewall.state().status.rules.size
            }
            InfoCard(stringResource(R.string.lbl_network_security)) {
                var vpnState by remember { mutableStateOf<String?>(null) }
                var dnsState by remember { mutableStateOf<String?>(null) }
                LaunchedEffect(spyState) {
                    withContext(Dispatchers.IO) {
                        try {
                            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
                            val caps = cm.getNetworkCapabilities(cm.activeNetwork)
                            vpnState = if (caps?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN) == true) "Connected" else "Not connected"
                        } catch (e: Exception) { vpnState = null }
                        try {
                            val mode = android.provider.Settings.Global.getString(context.contentResolver, "private_dns_mode")
                            val host = android.provider.Settings.Global.getString(context.contentResolver, "private_dns_specifier")
                            dnsState = when (mode) {
                                "hostname" -> if (!host.isNullOrBlank()) "On - $host" else "On"
                                "off" -> "Off"
                                else -> tr(R.string.sov2_automatic)
                            }
                        } catch (e: Exception) { dnsState = null }
                    }
                }
                StatusRow(stringResource(R.string.lbl_vpn), vpnState ?: "-", vpnState == "Connected")
                StatusRow(stringResource(R.string.lbl_private_dns), dnsState ?: "-", dnsState != null && dnsState != "Off")
                StatusRow(stringResource(R.string.lbl_firewall), when (val n = fwApps) {
                    null -> "-"
                    0 -> tr(R.string.tw_off)
                    else -> tr(R.string.spy_fw_apps, n)
                }, (fwApps ?: 0) > 0)
                StatusRow(stringResource(R.string.lbl_spy_catcher), when (spyState?.active) {
                    null -> "-"
                    true -> tr(R.string.spy_on)
                    false -> tr(R.string.tw_off)
                }, spyState?.active == true)
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    stringResource(R.string.vpn_and_private_dns_are_read_live_from_android_t),
                    color = Color(0xFF9CA3AF), fontSize = 12.sp
                )
            }
            SpyCatcherCard(spyState) { spyState = it }
            var otaSlot by remember { mutableStateOf<String?>(null) }
            var otaRooted by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) {
                try {
                    val suffix = RootShell.execute("getprop ro.boot.slot_suffix").trim()
                    otaSlot = when (suffix) { "_a" -> "A"; "_b" -> "B"; else -> null }
                } catch (e: Exception) { otaSlot = null }
                otaRooted = RootShell.isRooted()
            }
            InfoCard(stringResource(R.string.lbl_ota_updates)) {
                StatusRow(stringResource(R.string.lbl_rom_type), if (detectedRom != null) "Custom" else "Stock", true)
                val rom = detectedRom
                if (rom != null) {
                    RomOtaSection(rom)
                } else {
                    StatusRow(stringResource(R.string.lbl_device), "${android.os.Build.MODEL} (${android.os.Build.DEVICE})", true)
                    StatusRow(stringResource(R.string.lbl_active_slot), otaSlot ?: "-", otaSlot != null)
                    StatusRow(stringResource(R.string.lbl_update_check), tr(R.string.sv_in_the_rom_hub_below), true)
                    StatusRow(stringResource(R.string.lbl_root_survival), if (otaRooted) tr(R.string.sv_ready_rooted) else tr(R.string.sv_waiting_for_root), otaRooted)
                }
            }
            InfoCard(stringResource(R.string.lbl_pixel_rom_hub)) {
                val customRom = detectedRom
                if (customRom != null) {
                    // A custom ROM gets its own zips, not Google's stock builds.
                    CustomRomHub(customRom)
                } else {
                var otaStatus by remember { mutableStateOf<String?>(null) }
                var isChecking by remember { mutableStateOf(false) }

                StatusRow(stringResource(R.string.lbl_device), "${android.os.Build.MODEL} (${android.os.Build.DEVICE})", true)
                StatusRow(stringResource(R.string.lbl_current_build), android.os.Build.DISPLAY, true)
                StatusRow(stringResource(R.string.lbl_security_patch_2), android.os.Build.VERSION.SECURITY_PATCH, true)
                StatusRow(stringResource(R.string.lbl_source), tr(R.string.sv_google_official), true)

                if (isChecking) {
                    StatusRow(stringResource(R.string.lbl_ota_status), tr(R.string.checking), true)
                } else if (otaStatus != null) {
                    val status = otaStatus!!
                    val isUpToDate = status == "Up to date"
                    StatusRow(stringResource(R.string.lbl_ota_status), status, isUpToDate)
                }

                Spacer(modifier = Modifier.height(8.dp))
                Button(
                    onClick = {
                        isChecking = true
                        otaStatus = null
                        coroutineScope.launch {
                            val result = checkForUpdates()
                            otaStatus = result
                            isChecking = false
                        }
                    },
                    enabled = !isChecking,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFF2A2A35),
                        disabledContainerColor = Color(0xFF2A2A35),
                        contentColor = Color.White,
                        disabledContentColor = Color.Gray
                    ),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text(text = stringResource(R.string.check_for_updates), color = Color(0xFFF97316), fontWeight = FontWeight.Bold)
                }

                Spacer(modifier = Modifier.height(8.dp))
                RomHubContent()
                }
            }
            if (android.os.Build.MANUFACTURER.contains("samsung", ignoreCase = true)) {
                InfoCard(stringResource(R.string.lbl_samsung_firmware_hub)) {
                    StatusRow(stringResource(R.string.lbl_device), "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}", true)
                    Text(text = stringResource(R.string.firmware_downloads_aren_t_offered_for_samsung_ye), color = Color.Gray, fontSize = 13.sp)
                }
            }
        }
    }
}

@Composable
fun V2Pill(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .background(sovereignAccent.copy(alpha = 0.2f), shape = RoundedCornerShape(12.dp))
            .border(1.dp, sovereignAccent, shape = RoundedCornerShape(12.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = stringResource(R.string.v2),
            color = sovereignAccent,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
fun CommunityVotePill(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .background(Color(0xFF38BDF8).copy(alpha = 0.2f), shape = RoundedCornerShape(12.dp))
            .border(1.dp, Color(0xFF38BDF8), shape = RoundedCornerShape(12.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = stringResource(R.string.community_vote),
            color = Color(0xFF38BDF8),
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

data class RoadmapItem(
    val id: String,
    val title: String,
    val badge: String = "v2",
    val bulletPoints: List<String>,
    val expandedText: String
)

val roadmapItems get() = listOf(
    RoadmapItem(
        id = "face_unlock",
        title = tr(R.string.sov2_face_unlock_for_the_vault),
        badge = tr(R.string.sov2_community_vote),
        bulletPoints = listOf(
            tr(R.string.sov4_unlock_the_sovereign_vault_with_your),
            tr(R.string.sov4_fingerprint_unlock_strong_biometrics_is_already),
            tr(R.string.sov4_honest_label_weak_face_unlock_is),
            tr(R.string.sov4_this_one_is_built_only_if)
        ),
        expandedText = tr(R.string.sov2_face_unlock_is_not_active_and)
    ),
    RoadmapItem(
        id = "app_time_machine",
        title = tr(R.string.auto_vote_time_title),
        badge = tr(R.string.sov2_community_vote),
        bulletPoints = listOf(
            tr(R.string.auto_vote_time_1),
            tr(R.string.auto_vote_time_2),
            tr(R.string.auto_vote_time_3),
            tr(R.string.auto_vote_time_4)
        ),
        expandedText = tr(R.string.auto_vote_time_more)
    ),
    RoadmapItem(
        id = "usb_guard",
        title = tr(R.string.auto_vote_usb_title),
        badge = tr(R.string.sov2_community_vote),
        bulletPoints = listOf(
            tr(R.string.auto_vote_usb_1),
            tr(R.string.auto_vote_usb_2),
            tr(R.string.auto_vote_usb_3),
            tr(R.string.auto_vote_usb_4)
        ),
        expandedText = tr(R.string.auto_vote_usb_more)
    ),
    RoadmapItem(
        id = "overclocking",
        title = tr(R.string.auto_vote_oc_title),
        badge = tr(R.string.sov2_community_vote),
        bulletPoints = listOf(
            tr(R.string.auto_vote_oc_1),
            tr(R.string.auto_vote_oc_2),
            tr(R.string.auto_vote_oc_3),
            tr(R.string.auto_vote_oc_4),
            tr(R.string.auto_vote_oc_5)
        ),
        expandedText = tr(R.string.auto_vote_oc_more)
    ),
    RoadmapItem(
        id = "app_speed_limit",
        title = tr(R.string.auto_vote_speed_title),
        badge = tr(R.string.sov2_community_vote),
        bulletPoints = listOf(
            tr(R.string.auto_vote_speed_1),
            tr(R.string.auto_vote_speed_2),
            tr(R.string.auto_vote_speed_3),
            tr(R.string.auto_vote_speed_4)
        ),
        expandedText = tr(R.string.auto_vote_speed_more)
    )
)

@Composable
fun RoadmapItemCard(item: RoadmapItem) {
    var isExpanded by remember { mutableStateOf(false) }

    M3Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { isExpanded = !isExpanded },
        colors = CardDefaults.cardColors(containerColor = Color(0xFF1A1A24))
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                FlowRow(
                    itemVerticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = item.title,
                        color = sovereignAccent,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    if (item.badge == tr(R.string.sov2_community_vote)) {
                        CommunityVotePill()
                    } else {
                        V2Pill()
                    }
                }
                Text(
                    text = if (isExpanded) "▲" else "▼",
                    color = Color.Gray,
                    fontSize = 14.sp
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            item.bulletPoints.forEach { bullet ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 3.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Text(
                        text = stringResource(R.string.str_15),
                        color = sovereignAccent,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = bullet,
                        color = Color.White,
                        fontSize = 14.sp
                    )
                }
            }

            if (isExpanded) {
                Spacer(modifier = Modifier.height(12.dp))
                Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(Color(0xFF2A2A35)))
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = item.expandedText,
                    color = Color(0xFFCBD5E1),
                    fontSize = 13.sp,
                    lineHeight = 18.sp
                )
            } else {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.tap_to_read_details),
                    color = sovereignAccent.copy(alpha = 0.8f),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
fun RoadmapScreen(onBack: () -> Unit) {
    val roadmapScroll = rememberScrollState()
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Transparent)
            .padding(16.dp)
            .verticalScroll(roadmapScroll),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // January door (The Ball Drop): a full still minute on this
        // screen, scrolling cancels — see JanuaryEggTriggers.kt.
        JanuaryBallDropTrigger(roadmapScroll)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onBack() }
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.back_to_tools),
                color = sovereignAccent,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        TabHeader("🗺️", "v2 Roadmap", tr(R.string.auto_vote_subtitle))

        Text(
            text = tr(R.string.auto_vote_page),
            color = Color.Gray,
            fontSize = 14.sp,
            modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp)
        )

        roadmapItems.forEach { item ->
            RoadmapItemCard(item = item)
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

data class EventItem(
    val id: String,
    val title: String,
    val dateLabel: String,
    val bulletPoints: List<String>,
    val expandedText: String
)

val eventItems get() = listOf(
    EventItem(
        id = "court_night",
        title = tr(R.string.sov2_court_night),
        dateLabel = tr(R.string.sov2_monthly_on_update_day),
        bulletPoints = listOf(
            tr(R.string.sov4_the_monthly_sovereign_update_lands),
            tr(R.string.sov4_a_new_egg_hunt_opens_somewhere),
            tr(R.string.sov4_the_wall_of_sovereign_rotates_20)
        ),
        expandedText = tr(R.string.sov2_court_night_is_the_heartbeat_of)
    ),
    EventItem(
        id = "egg_hunt",
        title = tr(R.string.sov2_the_monthly_egg_hunt),
        dateLabel = tr(R.string.sov2_monthly_opens_on_court_night),
        bulletPoints = listOf(
            tr(R.string.sov4_one_egg_is_hidden_somewhere_in),
            tr(R.string.sov4_decoys_are_planted_too_the_court),
            tr(R.string.sov4_sage_trades_in_riddles_one_hint),
            tr(R.string.sov4_the_first_3_verified_finders_of),
            tr(R.string.sov4_the_first_finder_s_own_theme)
        ),
        expandedText = tr(R.string.sov2_how_it_will_work_when_you)
    ),
    EventItem(
        id = "beta_round_one",
        title = tr(R.string.sov2_beta_round_one),
        dateLabel = tr(R.string.sov2_december_2026),
        bulletPoints = listOf(
            tr(R.string.sov4_the_first_outside_testers_get_sovereign),
            tr(R.string.sov4_per_tester_codes_and_a_one)
        ),
        expandedText = tr(R.string.sov2_beta_round_one_is_capped_and)
    ),
    EventItem(
        id = "public_launch",
        title = tr(R.string.sov2_public_launch),
        dateLabel = tr(R.string.sov2_early_2027),
        bulletPoints = listOf(
            tr(R.string.sov4_sovereign_opens_to_everyone),
            tr(R.string.sov4_the_first_public_court_night_and)
        ),
        expandedText = tr(R.string.sov2_launch_follows_beta_round_one_if)
    ),
    EventItem(
        id = "spot_the_fake",
        title = tr(R.string.sov2_spot_the_fake),
        dateLabel = tr(R.string.sov2_weekly_in_the_discord),
        bulletPoints = listOf(
            tr(R.string.sov4_five_claims_about_the_app_are),
            tr(R.string.sov4_the_community_votes_on_which_one)
        ),
        expandedText = tr(R.string.sov2_sovereign_s_promise_is_that_nothing)
    ),
    EventItem(
        id = "founding_day",
        title = tr(R.string.sov2_founding_day),
        dateLabel = tr(R.string.sov2_october_19_every_year),
        bulletPoints = listOf(
            tr(R.string.sov4_the_anniversary_of_sovereign_s_creation),
            tr(R.string.sov4_a_retrospective_devlog_and_a_commemorative)
        ),
        expandedText = tr(R.string.sov2_sovereign_was_created_on_october_19)
    )
)

@Composable
fun EventItemCard(item: EventItem) {
    var isExpanded by remember { mutableStateOf(false) }

    M3Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { isExpanded = !isExpanded },
        colors = CardDefaults.cardColors(containerColor = Color(0xFF1A1A24))
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.title,
                        color = sovereignAccent,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = item.dateLabel,
                        color = Color.Gray,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = if (isExpanded) "▲" else "▼",
                    color = Color.Gray,
                    fontSize = 14.sp
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            item.bulletPoints.forEach { bullet ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 3.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Text(
                        text = stringResource(R.string.str_15),
                        color = sovereignAccent,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = bullet,
                        color = Color.White,
                        fontSize = 14.sp
                    )
                }
            }

            if (isExpanded) {
                Spacer(modifier = Modifier.height(12.dp))
                Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(Color(0xFF2A2A35)))
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = item.expandedText,
                    color = Color(0xFFCBD5E1),
                    fontSize = 13.sp,
                    lineHeight = 18.sp
                )
            } else {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.tap_to_read_details),
                    color = sovereignAccent.copy(alpha = 0.8f),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
fun EventsScreen(onBack: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Transparent)
            .padding(16.dp)
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onBack() }
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.back_to_tools),
                color = sovereignAccent,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        TabHeader("🎉", tr(R.string.events), tr(R.string.sv_the_court_s_calendar_what_happens))

        Text(
            text = stringResource(R.string.these_are_sovereign_s_planned_community_events_t),
            color = Color.Gray,
            fontSize = 14.sp,
            modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp)
        )

        // Egg hunt: live countdowns, username picker, and the real leaderboard,
        // up top while the hunt runs. Each renders nothing when the hunt is off.
        BetaEggHuntProgressCard()
        BetaEggUsernameCard()
        BetaEggLeaderboardCard()

        eventItems.forEach { item ->
            EventItemCard(item = item)
            Spacer(modifier = Modifier.height(16.dp))
        }

        // Static placeholder only when the live board above is not showing.
        if (!isBetaHuntChannel())
        M3Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF1A1A24))
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = stringResource(R.string.egg_hunt_winners),
                    color = sovereignAccent,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = stringResource(R.string.no_eggs_have_fallen_yet),
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.egg_1_opens_on_the_first_court_night_after_publi),
                    color = Color(0xFFCBD5E1),
                    fontSize = 13.sp,
                    lineHeight = 18.sp
                )
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
    }
}

@Composable
fun ColorWheel(
    hue: Float,
    saturation: Float,
    onColorChanged: (Float, Float) -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .aspectRatio(1f)
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    val width = size.width.toFloat()
                    val height = size.height.toFloat()
                    val cx = width / 2f
                    val cy = height / 2f
                    val radius = minOf(cx, cy)
                    val dx = offset.x - cx
                    val dy = offset.y - cy
                    val dist = kotlin.math.sqrt(dx * dx + dy * dy)
                    val sat = (dist / radius).coerceIn(0f, 1f)
                    val angle = (kotlin.math.atan2(dy, dx) * (180f / Math.PI)).toFloat()
                    val h = (angle + 360f) % 360f
                    onColorChanged(h, sat)
                }
            }
            .pointerInput(Unit) {
                detectDragGestures { change, _ ->
                    val width = size.width.toFloat()
                    val height = size.height.toFloat()
                    val cx = width / 2f
                    val cy = height / 2f
                    val radius = minOf(cx, cy)
                    val dx = change.position.x - cx
                    val dy = change.position.y - cy
                    val dist = kotlin.math.sqrt(dx * dx + dy * dy)
                    val sat = (dist / radius).coerceIn(0f, 1f)
                    val angle = (kotlin.math.atan2(dy, dx) * (180f / Math.PI)).toFloat()
                    val h = (angle + 360f) % 360f
                    onColorChanged(h, sat)
                }
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val cx = size.width / 2f
            val cy = size.height / 2f
            val radius = minOf(cx, cy)

            val sweepBrush = Brush.sweepGradient(
                colors = listOf(
                    Color.Red, Color.Yellow, Color.Green,
                    Color.Cyan, Color.Blue, Color.Magenta, Color.Red
                ),
                center = androidx.compose.ui.geometry.Offset(cx, cy)
            )
            drawCircle(brush = sweepBrush, radius = radius, center = androidx.compose.ui.geometry.Offset(cx, cy))

            val radialBrush = Brush.radialGradient(
                colors = listOf(Color.White, Color.Transparent),
                center = androidx.compose.ui.geometry.Offset(cx, cy),
                radius = radius
            )
            drawCircle(brush = radialBrush, radius = radius, center = androidx.compose.ui.geometry.Offset(cx, cy))

            val angleRad = Math.toRadians(hue.toDouble())
            val selectorDist = saturation * radius
            val selectorX = cx + (selectorDist * kotlin.math.cos(angleRad)).toFloat()
            val selectorY = cy + (selectorDist * kotlin.math.sin(angleRad)).toFloat()
            drawCircle(
                color = Color.White,
                radius = 8.dp.toPx(),
                center = androidx.compose.ui.geometry.Offset(selectorX, selectorY),
                style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.dp.toPx())
            )
            drawCircle(
                color = Color.Black,
                radius = 6.dp.toPx(),
                center = androidx.compose.ui.geometry.Offset(selectorX, selectorY),
                style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.dp.toPx())
            )
        }
    }
}

fun parseHexColor(input: String): Triple<Float, Float, Float>? {
    val clean = input.removePrefix("#").trim()
    if (clean.length != 6) return null
    return try {
        val intColor = android.graphics.Color.parseColor("#$clean")
        val hsv = FloatArray(3)
        android.graphics.Color.colorToHSV(intColor, hsv)
        Triple(hsv[0], hsv[1], hsv[2])
    } catch (e: Exception) {
        null
    }
}

fun colorToHex(color: Color): String {
    val argb = android.graphics.Color.argb(
        (color.alpha * 255).toInt(),
        (color.red * 255).toInt(),
        (color.green * 255).toInt(),
        (color.blue * 255).toInt()
    )
    return String.format(Locale.US, "#%06X", (0xFFFFFF and argb))
}

fun applyBackgroundAndAccent(
    context: Context,
    selectedColor: Color,
    doBackground: Boolean,
    doAccent: Boolean,
    recentColors: List<String>,
    onRecentUpdated: (List<String>) -> Unit,
    onBackgroundChanged: () -> Unit,
    onAccentChanged: () -> Unit
) {
    val prefs = context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE)
    val colorHex = colorToHex(selectedColor)
    prefs.edit().putString("custom_color_hex", colorHex).apply()

    if (doBackground) {
        prefs.edit().putString("app_bg_color_hex", colorHex).remove("custom_wallpaper_uri_$currentInterfaceStyle").apply()
        Toast.makeText(context, context.getString(R.string.background_set), Toast.LENGTH_SHORT).show()
        onBackgroundChanged()
    }

    if (doAccent) {
        prefs.edit().putString("custom_accent_hex", colorHex).apply()
        sovereignAccent = selectedColor
        Toast.makeText(context, context.getString(R.string.accent_saved), Toast.LENGTH_SHORT).show()
        onAccentChanged()
    }

    val updatedRecent = (listOf(colorHex) + recentColors.filter { it.equals(colorHex, ignoreCase = true).not() }).take(8)
    onRecentUpdated(updatedRecent)
    try {
        val arr = JSONArray()
        for (c in updatedRecent) arr.put(c)
        prefs.edit().putString("recent_colors", arr.toString()).apply()
    } catch (e: Exception) {}
}

@Composable
fun ColorPickerCard(onWallpaperChanged: () -> Unit, onAccentChanged: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE) }

    val savedColorHex = prefs.getString("custom_color_hex", "#F97316") ?: "#F97316"
    val initialHsv = FloatArray(3)
    try {
        android.graphics.Color.colorToHSV(android.graphics.Color.parseColor(savedColorHex), initialHsv)
    } catch (e: Exception) {
        initialHsv[0] = 25.0f
        initialHsv[1] = 0.9f
        initialHsv[2] = 0.98f
    }

    var hue by remember { mutableStateOf(initialHsv[0]) }
    var saturation by remember { mutableStateOf(initialHsv[1]) }
    var brightness by remember { mutableStateOf(initialHsv[2]) }

    val selectedColor = Color.hsv(hue, saturation, brightness)
    val hexStr = colorToHex(selectedColor)

    var hexInput by remember(hexStr) { mutableStateOf(hexStr) }
    var hexError by remember { mutableStateOf(false) }

    var recentColors by remember {
        mutableStateOf(
            try {
                val jsonStr = prefs.getString("recent_colors", null)
                if (jsonStr != null) {
                    val arr = JSONArray(jsonStr)
                    val list = mutableListOf<String>()
                    for (i in 0 until arr.length()) {
                        list.add(arr.getString(i))
                    }
                    list
                } else emptyList()
            } catch (e: Exception) {
                emptyList()
            }
        )
    }

    var colorWheelExpanded by remember { mutableStateOf(false) }
    InfoCard(stringResource(R.string.lbl_pick_a_color)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp))
                .clickable { colorWheelExpanded = !colorWheelExpanded }
                .padding(vertical = 8.dp, horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(text = if (colorWheelExpanded) "v" else ">", color = currentTheme().accent, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.width(10.dp))
            Column {
                Text(text = stringResource(R.string.color_wheel), color = currentTheme().bodyText, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text(text = stringResource(R.string.current_pick) + hexStr, color = currentTheme().mutedText, fontSize = 12.sp)
            }
            Spacer(modifier = Modifier.weight(1f))
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(selectedColor)
            )
        }
        if (colorWheelExpanded) {
        Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            ColorWheel(
                hue = hue,
                saturation = saturation,
                onColorChanged = { h, s ->
                    hue = h
                    saturation = s
                },
                modifier = Modifier
                    .size(200.dp)
                    .padding(8.dp)
            )

            Spacer(modifier = Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FitText(
                    text = stringResource(R.string.brightness),
                    color = Color.Gray,
                    fontSize = 12.sp,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(end = 8.dp)
                )
                Slider(
                    value = brightness,
                    onValueChange = { brightness = it },
                    valueRange = 0f..1f,
                    colors = androidx.compose.material3.SliderDefaults.colors(
                        thumbColor = sovereignAccent,
                        activeTrackColor = sovereignAccent
                    ),
                    modifier = Modifier.weight(1f)
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(selectedColor)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(text = hexStr, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                }

                Column(horizontalAlignment = Alignment.End) {
                    OutlinedTextField(
                        value = hexInput,
                        onValueChange = { input ->
                            hexInput = input
                            val parsed = parseHexColor(input)
                            if (parsed != null) {
                                hue = parsed.first
                                saturation = parsed.second
                                brightness = parsed.third
                                hexError = false
                            } else {
                                hexError = true
                            }
                        },
                        singleLine = true,
                        modifier = Modifier.width(130.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = sovereignAccent,
                            unfocusedBorderColor = if (hexError) Color.Red else Color.Gray,
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White
                        )
                    )
                    if (hexError) {
                        Text(stringResource(R.string.invalid_hex), color = Color.Red, fontSize = 10.sp)
                    }
                }
            }

            if (recentColors.isNotEmpty()) {
                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(stringResource(R.string.recent), color = Color.Gray, fontSize = 12.sp)
                    recentColors.forEach { cHex ->
                        val col = try { Color(android.graphics.Color.parseColor(cHex)) } catch (e: Exception) { Color.Gray }
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(col)
                                .clickable {
                                    val parsed = parseHexColor(cHex)
                                    if (parsed != null) {
                                        hue = parsed.first
                                        saturation = parsed.second
                                        brightness = parsed.third
                                        hexInput = cHex
                                        hexError = false
                                    }
                                }
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = {
                        applyBackgroundAndAccent(
                            context = context,
                            selectedColor = selectedColor,
                            doBackground = true,
                            doAccent = false,
                            recentColors = recentColors,
                            onRecentUpdated = { recentColors = it },
                            onBackgroundChanged = onWallpaperChanged,
                            onAccentChanged = onAccentChanged
                        )
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = sovereignAccent,
                        contentColor = Color.White
                    ),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 8.dp)
                ) {
                    FitText(stringResource(R.string.back_2), fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false, fontSize = 14.sp)
                }
                Button(
                    onClick = {
                        applyBackgroundAndAccent(
                            context = context,
                            selectedColor = selectedColor,
                            doBackground = false,
                            doAccent = true,
                            recentColors = recentColors,
                            onRecentUpdated = { recentColors = it },
                            onBackgroundChanged = onWallpaperChanged,
                            onAccentChanged = {
                                sovereignAccent = selectedColor
                                onAccentChanged()
                            }
                        )
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = sovereignAccent,
                        contentColor = Color.White
                    ),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 8.dp)
                ) {
                    FitText(stringResource(R.string.accent), fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false, fontSize = 14.sp)
                }
                Button(
                    onClick = {
                        applyBackgroundAndAccent(
                            context = context,
                            selectedColor = selectedColor,
                            doBackground = true,
                            doAccent = true,
                            recentColors = recentColors,
                            onRecentUpdated = { recentColors = it },
                            onBackgroundChanged = onWallpaperChanged,
                            onAccentChanged = {
                                sovereignAccent = selectedColor
                                onAccentChanged()
                            }
                        )
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = sovereignAccent,
                        contentColor = Color.White
                    ),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 8.dp)
                ) {
                    FitText(stringResource(R.string.both), fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false, fontSize = 14.sp)
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            TextButton(
                onClick = {
                    prefs.edit().remove("custom_accent_hex").remove("app_bg_color_hex").remove("custom_wallpaper_uri_$currentInterfaceStyle").apply()
                    sovereignAccent = Color(0xFFF97316)
                    Toast.makeText(context, context.getString(R.string.default_look_restored), Toast.LENGTH_SHORT).show()
                    onWallpaperChanged()
                    onAccentChanged()
                }
            ) {
                Text(stringResource(R.string.str_default), color = sovereignAccent, fontSize = 12.sp)
            }
        }
        }
    }
}

@Composable
fun SovereignSettings(onWallpaperChanged: () -> Unit = {}) {
    var showPatchScreen by remember { mutableStateOf(false) }
    if (showPatchScreen) {
        BootPatchScreen(onBack = { showPatchScreen = false })
        return
    }
    var patrons by remember { mutableStateOf<List<String>?>(null) }
    var fetchFailed by remember { mutableStateOf(false) }
    var updateResult by remember { mutableStateOf<String?>(null) }
    var updateInfo by remember { mutableStateOf<AppUpdateInfo?>(null) }
    var isCheckingUpdates by remember { mutableStateOf(false) }
    var magiskVersionText by remember { mutableStateOf("—") }
    var daemonVersionText by remember { mutableStateOf("—") }
    var slotText by remember { mutableStateOf<String?>(null) }
    val settingsWirelessStatus by WirelessDebuggingManager.status.collectAsState()

    // The one-shot slot read in the load effect below can fire before the
    // Foxlink lane connects on stock; re-read when the lane comes up so the
    // Slot row still appears without leaving the tab.
    LaunchedEffect(settingsWirelessStatus) {
        if (slotText == null && settingsWirelessStatus == WirelessStatus.Connected) {
            try {
                val suffix = RootShell.execute("getprop ro.boot.slot_suffix").trim()
                slotText = when (suffix) {
                    "_a" -> "A"
                    "_b" -> "B"
                    else -> null
                }
            } catch (e: Exception) {
                // Lane raced us; the row simply stays hidden.
            }
        }
    }

    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val coroutineScope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE) }

    // Settings may be the first tab opened after launch, before the Spirit
    // screen ever arms the Foxlink lane. When the device is paired, arm
    // connect discovery here too (same call the Foxlink card makes), so the
    // Slot read below can succeed without a Spirit visit first.
    LaunchedEffect(Unit) {
        if (prefs.getBoolean("shizuku_wireless_paired", false) &&
            settingsWirelessStatus != WirelessStatus.Connected
        ) {
            WirelessDebuggingManager.startConnectDiscovery(context, coroutineScope) {}
        }
    }

    val appVersionText = remember {
        try {
            val pi = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                context.packageManager.getPackageInfo(context.packageName, 0)
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(context.packageName, 0)
            }
            val versionCode = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                pi.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                pi.versionCode.toLong()
            }
            "${pi.versionName} ($versionCode)"
        } catch (e: Exception) {
            "—"
        }
    }
    val androidText = "${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT})"

    val wallpaperLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (e: Exception) {
                // Ignore if not supported
            }
            prefs.edit().putString("custom_wallpaper_uri_$currentInterfaceStyle", uri.toString()).apply()
            onWallpaperChanged()
        }
    }

    LaunchedEffect(Unit) {
        val rooted = RootShell.isRooted()
        if (rooted) {
            val mv = RootShell.execute("magisk -v").trim()
            if (mv.isNotBlank() && !mv.startsWith("Error")) {
                val parsed = mv.substringBefore(":").substringBefore(" ").trim()
                if (parsed.isNotBlank()) magiskVersionText = parsed
            }
            val st = SovereignBridge.state(context)
            if (st == SovereignBridge.State.READY) {
                val statusStr = SovereignBridge.getStatus(context)
                if (statusStr.startsWith("ok")) {
                    val kvMap = statusStr.removePrefix("ok").trim().split(" ")
                        .mapNotNull {
                            val parts = it.split("=")
                            if (parts.size == 2) parts[0] to parts[1] else null
                        }.toMap()
                    val ver = kvMap["version"]
                    if (!ver.isNullOrBlank()) {
                        daemonVersionText = ver
                    }
                }
            }
        }

        // Current A/B slot (founder addition, 2026-11-25): read through
        // RootShell, which falls back to the Foxlink lane on stock. Null on
        // devices without slots - the Versions card then shows no Slot row.
        try {
            val suffix = RootShell.execute("getprop ro.boot.slot_suffix").trim()
            slotText = when (suffix) {
                "_a" -> "A"
                "_b" -> "B"
                else -> null
            }
        } catch (e: Exception) {
            slotText = null
        }

        val cached = loadWallCache(context)
        if (cached != null) {
            patrons = cached
        }
        try {
            val result = fetchPatrons()
            if (result == null) {
                if (patrons == null) {
                    fetchFailed = true
                    patrons = emptyList()
                }
            } else {
                patrons = result
                saveWallCache(context, result)
            }
        } catch (e: Exception) {
            if (patrons == null) {
                fetchFailed = true
                patrons = emptyList()
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Transparent)
            .padding(16.dp)
            .verticalScroll(rememberTabScroll("settings"))
            .padding(bottom = 96.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        TabHeader("⚙️", "SETTINGS", tr(R.string.sv_make_it_yours))
        RootingTutorialCard()
        InfoCard(stringResource(R.string.lbl_patch_boot_image)) {
            Text(
                tr(R.string.svm_build_a_rooted_init_boot_on),
                color = currentTheme().mutedText, fontSize = 13.sp
            )
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { showPatchScreen = true }
                    .padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(text = stringResource(R.string.open_patch_boot_image), color = currentTheme().bodyText, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Text(text = stringResource(R.string.open_2), color = currentTheme().accent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
        }
        SettingsBackupCard()
        LanguageCard()
        DnsCard()
        InfoCard(stringResource(R.string.lbl_interface_style)) {
            var stylesExpanded by remember { mutableStateOf(false) }
            var showCustomizeUi by remember { mutableStateOf(false) }
            val styles = listOf(
                InterfaceStyle.CLASSIC to ("Classic" to tr(R.string.sov4_the_original_sovereign_look)),
                InterfaceStyle.AURORA to ("Aurora" to tr(R.string.sov4_glass_and_indigo_light_on_dark)),
                InterfaceStyle.CITADEL to ("Citadel" to tr(R.string.sov4_bronze_command_deck)),
                InterfaceStyle.CITADEL_SECURE_CODE to ("Citadel Secure Code" to tr(R.string.sov4_crimson_secure_core)),
                InterfaceStyle.AWAKENED to ("Awakened" to tr(R.string.sov4_a_hunter_s_system_window)),
                InterfaceStyle.CREST to ("Crest" to tr(R.string.sov4_gold_crest_cyan_fire)),
                InterfaceStyle.TACTICAL to ("Tactical" to tr(R.string.sov4_red_tactical_hud)),
                InterfaceStyle.NETRUNNER to ("Netrunner" to tr(R.string.sov4_yellow_wire_cyan_edge)),
                InterfaceStyle.SUNSET to ("Sunset" to tr(R.string.sov4_dusk_gradient_deck)),
                InterfaceStyle.PRISM to ("Prism" to tr(R.string.sov4_glass_gauges_violet_light)),
                InterfaceStyle.DAYLIGHT to ("Daylight" to tr(R.string.sov4_the_first_light_look_warm_paper)),
                InterfaceStyle.NEWSPRINT to ("Newsprint" to tr(R.string.sov4_editorial_ink_and_paper_flat_sharp)),
                InterfaceStyle.CLARITY to ("Clarity" to tr(R.string.sov4_built_to_be_read_high_contrast)),
                InterfaceStyle.CUSTOM to ("Custom" to tr(R.string.sov4_your_own_ui_build_it_with)),
                InterfaceStyle.STANDARD to ("Standard" to tr(R.string.sov4_calm_material_surfaces_zero_ornament)),
                InterfaceStyle.NIGHTWIRE to ("Nightwire" to tr(R.string.sov4_high_contrast_cybernetics)),
                InterfaceStyle.GREEN_TERMINAL to ((prefs.getString("greenterminal_display_name", null) ?: "Green Terminal") to tr(R.string.ms_green_terminal_desc))
            )
            val currentStyleName = styles.firstOrNull { it.first.id == currentInterfaceStyle }?.second?.first ?: currentInterfaceStyle
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp))
                    .clickable { stylesExpanded = !stylesExpanded }
                    .padding(vertical = 8.dp, horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(text = if (stylesExpanded) "v" else ">", color = currentTheme().accent, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.width(10.dp))
                Column {
                    Text(text = stringResource(R.string.all_styles), color = currentTheme().bodyText, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Text(text = stringResource(R.string.current) + currentStyleName, color = currentTheme().mutedText, fontSize = 12.sp)
                }
            }
            if (stylesExpanded) {
            styles.forEach { (style, pair) ->
                val (name, desc) = pair
                val isSelected = currentInterfaceStyle == style.id
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp))
                        .clickable {
                            currentInterfaceStyle = style.id
                            prefs.edit().putString("interface_style", style.id).apply()
                        }
                        .padding(vertical = 8.dp, horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    androidx.compose.material3.RadioButton(
                        selected = isSelected,
                        onClick = null,
                        colors = androidx.compose.material3.RadioButtonDefaults.colors(
                            selectedColor = currentTheme().accent,
                            unselectedColor = Color.Gray
                        )
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text(text = name, color = currentTheme().bodyText, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        Text(text = desc, color = currentTheme().mutedText, fontSize = 12.sp)
                    }
                }
            }
            if (currentInterfaceStyle == "citadel_secure_code") {
                Spacer(modifier = Modifier.height(8.dp))
                SwitchRow(tr(R.string.sv_oled_protect), isOledProtect) { newState ->
                    isOledProtect = newState
                    prefs.edit().putBoolean("oled_protect", newState).apply()
                }
            }
            }
            Spacer(modifier = Modifier.height(12.dp))
            Button(
                onClick = { showCustomizeUi = true },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = currentTheme().accent, contentColor = currentTheme().buttonText),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(stringResource(R.string.customize_your_own_ui), fontWeight = FontWeight.Bold)
            }
            Text(
                text = stringResource(R.string.build_your_own_colors_and_layout_save_it_as_a_pa),
                color = currentTheme().mutedText,
                fontSize = 11.sp
            )
            if (showCustomizeUi) {
                CustomizeUiDialog(onDismiss = { showCustomizeUi = false })
            }
        }
        Spacer(modifier = Modifier.height(16.dp))

        InfoCard(stringResource(R.string.lbl_sage_ai_keys)) {
            var claudeKey by remember { mutableStateOf(SageKeyStore.get(context, SageKeyStore.CLAUDE_KEY)) }
            var groqKey by remember { mutableStateOf(SageKeyStore.get(context, SageKeyStore.GROQ_KEY)) }
            var localUrl by remember { mutableStateOf(prefs.getString("local_llm_url", "http://10.0.2.2:1234/v1/chat/completions") ?: "") }
            var localModel by remember { mutableStateOf(prefs.getString("local_llm_model", "") ?: "") }

            val providerOptions = listOf(
                "Auto (Claude → Groq → Local)",
                "Claude only",
                "Groq only (free tier)",
                "Local only"
            )
            var selectedProvider by remember {
                mutableStateOf(prefs.getString("sage_provider", "Auto (Claude → Groq → Local)") ?: "Auto (Claude → Groq → Local)")
            }
            var dropdownExpanded by remember { mutableStateOf(false) }

            Column {
                Text(stringResource(R.string.ai_provider_selector), color = currentTheme().mutedText, fontSize = 12.sp)
                Spacer(modifier = Modifier.height(4.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(currentTheme().mutedText.copy(alpha = 0.18f))
                        .clickable { dropdownExpanded = true }
                        .padding(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(text = locStatus(LocalContext.current, selectedProvider), color = currentTheme().bodyText, fontSize = 13.sp)
                        Text(text = stringResource(R.string.str_16), color = currentTheme().accent, fontSize = 12.sp)
                    }
                    DropdownMenu(
                        expanded = dropdownExpanded,
                        onDismissRequest = { dropdownExpanded = false },
                        modifier = Modifier.background(currentTheme().cardFill)
                    ) {
                        providerOptions.forEach { option ->
                            DropdownMenuItem(
                                text = { Text(locStatus(LocalContext.current, option), color = currentTheme().bodyText) },
                                onClick = {
                                    selectedProvider = option
                                    prefs.edit().putString("sage_provider", option).apply()
                                    dropdownExpanded = false
                                }
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                Text(stringResource(R.string.claude_api_key), color = currentTheme().mutedText, fontSize = 12.sp)
                Spacer(modifier = Modifier.height(4.dp))
                OutlinedTextField(
                    value = claudeKey,
                    onValueChange = { newKey ->
                        claudeKey = newKey
                        SageKeyStore.put(context, SageKeyStore.CLAUDE_KEY, newKey)
                    },
                    placeholder = { Text(stringResource(R.string.sk_ant), color = currentTheme().mutedText, fontSize = 12.sp) },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = currentTheme().accent,
                        unfocusedBorderColor = currentTheme().mutedText,
                        focusedTextColor = currentTheme().bodyText,
                        unfocusedTextColor = currentTheme().bodyText
                    )
                )

                Spacer(modifier = Modifier.height(8.dp))

                var claudeTopupCents by remember { mutableStateOf(SageAI.claudeTopupCents(context)) }
                var claudeSpentMicro by remember { mutableStateOf(SageAI.claudeSpentMicro(context)) }
                var topupInput by remember { mutableStateOf("") }
                val claudeRemainingCents = ((claudeTopupCents * 10000L - claudeSpentMicro) / 10000L).toInt()
                Text(stringResource(R.string.claude_credits_sage_s_own_count), color = currentTheme().mutedText, fontSize = 12.sp)
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    if (claudeTopupCents <= 0) tr(R.string.sv_anthropic_does_not_share_your_real)
                    else tr(R.string.ms_claude_credit_left, String.format(java.util.Locale.US, "$%.2f", maxOf(claudeRemainingCents, 0) / 100.0), String.format(java.util.Locale.US, "$%.2f", claudeTopupCents / 100.0)),
                    color = currentTheme().bodyText, fontSize = 12.sp
                )
                Spacer(modifier = Modifier.height(4.dp))
                OutlinedTextField(
                    value = topupInput,
                    onValueChange = { topupInput = it.filter { ch -> ch.isDigit() || ch == '.' } },
                    placeholder = { Text(stringResource(R.string.top_up_amount_in_dollars_e_g_5), color = currentTheme().mutedText, fontSize = 12.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = currentTheme().accent,
                        unfocusedBorderColor = currentTheme().mutedText,
                        focusedTextColor = currentTheme().bodyText,
                        unfocusedTextColor = currentTheme().bodyText
                    )
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            val dollars = topupInput.toDoubleOrNull() ?: 0.0
                            if (dollars > 0) {
                                SageAI.addClaudeTopup(context, (dollars * 100).toInt())
                                claudeTopupCents = SageAI.claudeTopupCents(context)
                                claudeSpentMicro = SageAI.claudeSpentMicro(context)
                                topupInput = ""
                                Toast.makeText(context, context.getString(R.string.top_up_recorded_sage_is_counting), Toast.LENGTH_SHORT).show()
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = currentTheme().accent),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(stringResource(R.string.i_topped_up), color = currentTheme().buttonText, fontWeight = FontWeight.Bold)
                    }
                    Button(
                        onClick = {
                            SageAI.resetClaudeLedger(context)
                            claudeTopupCents = 0
                            claudeSpentMicro = 0L
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = currentTheme().accent),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(stringResource(R.string.reset_count), color = currentTheme().buttonText, fontWeight = FontWeight.Bold)
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                Text(stringResource(R.string.groq_api_key), color = currentTheme().mutedText, fontSize = 12.sp)
                Spacer(modifier = Modifier.height(4.dp))
                OutlinedTextField(
                    value = groqKey,
                    onValueChange = { newKey ->
                        groqKey = newKey
                        SageKeyStore.put(context, SageKeyStore.GROQ_KEY, newKey)
                    },
                    placeholder = { Text(stringResource(R.string.gsk), color = currentTheme().mutedText, fontSize = 12.sp) },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = currentTheme().accent,
                        unfocusedBorderColor = currentTheme().mutedText,
                        focusedTextColor = currentTheme().bodyText,
                        unfocusedTextColor = currentTheme().bodyText
                    )
                )
                Text(stringResource(R.string.free_key_at_console_groq_com_u2014_no_card_neede), color = currentTheme().mutedText, fontSize = 11.sp)

                Spacer(modifier = Modifier.height(8.dp))

                Text(stringResource(R.string.local_llm_url), color = currentTheme().mutedText, fontSize = 12.sp)
                Spacer(modifier = Modifier.height(4.dp))
                OutlinedTextField(
                    value = localUrl,
                    onValueChange = { newUrl ->
                        localUrl = newUrl
                        prefs.edit().putString("local_llm_url", newUrl).apply()
                    },
                    placeholder = { Text(stringResource(R.string.e_g_http_192_168_1_5_1234_v1_chat_completions), color = currentTheme().mutedText, fontSize = 12.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = currentTheme().accent,
                        unfocusedBorderColor = currentTheme().mutedText,
                        focusedTextColor = currentTheme().bodyText,
                        unfocusedTextColor = currentTheme().bodyText
                    )
                )

                Spacer(modifier = Modifier.height(8.dp))

                Text(stringResource(R.string.local_model_name), color = currentTheme().mutedText, fontSize = 12.sp)
                Spacer(modifier = Modifier.height(4.dp))
                OutlinedTextField(
                    value = localModel,
                    onValueChange = { newModel ->
                        localModel = newModel
                        prefs.edit().putString("local_llm_model", newModel).apply()
                    },
                    placeholder = { Text(stringResource(R.string.qwen_qwen3_5_9b), color = currentTheme().mutedText, fontSize = 12.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = currentTheme().accent,
                        unfocusedBorderColor = currentTheme().mutedText,
                        focusedTextColor = currentTheme().bodyText,
                        unfocusedTextColor = currentTheme().bodyText
                    )
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = stringResource(R.string.the_exact_model_id_your_local_server_reports_its),
                    color = Color.Gray,
                    fontSize = 11.sp
                )

                Spacer(modifier = Modifier.height(12.dp))

                var sageTestResult by remember { mutableStateOf("") }
                var sageAlertsOn by remember { mutableStateOf(prefs.getBoolean("sage_alerts_enabled", true)) }
                Button(
                    onClick = {
                        sageTestResult = "Testing..."
                        coroutineScope.launch {
                            val lines = listOf(
                                SageAI.testProvider(context, "groq"),
                                SageAI.testProvider(context, "claude"),
                                SageAI.testProvider(context, "local")
                            )
                            sageTestResult = lines.joinToString("\n")
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = currentTheme().accent),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stringResource(R.string.test_api_keys), color = currentTheme().buttonText, fontWeight = FontWeight.Bold)
                }
                if (sageTestResult.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(sageTestResult, color = Color(0xFF4ADE80), fontSize = 12.sp)
                }
                Text(
                    text = stringResource(R.string.tests_each_saved_key_with_a_tiny_request_so_you),
                    color = Color.Gray,
                    fontSize = 11.sp
                )

                Spacer(modifier = Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.sage_alerts), color = currentTheme().bodyText, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        Text(
                            stringResource(R.string.sage_taps_your_shoulder_when_something_needs_you),
                            color = Color.Gray,
                            fontSize = 11.sp
                        )
                    }
                    Switch(
                        checked = sageAlertsOn,
                        onCheckedChange = { on ->
                            sageAlertsOn = on
                            prefs.edit().putBoolean("sage_alerts_enabled", on).apply()
                            if (on) {
                                SageAlerts.ensurePermission(context)
                                SageAlerts.schedule(context)
                            } else {
                                SageAlerts.cancel(context)
                            }
                        }
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                Button(
                    onClick = {
                        if (SageAlerts.canPost(context)) {
                            SageAlerts.postTestAlert(context)
                            Toast.makeText(context, context.getString(R.string.test_alert_sent_check_your_notifications), Toast.LENGTH_SHORT).show()
                        } else {
                            SageAlerts.ensurePermission(context)
                            Toast.makeText(context, context.getString(R.string.allow_notifications_for_sovereign_then_tap_again), Toast.LENGTH_LONG).show()
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = currentTheme().accent),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stringResource(R.string.send_test_alert), color = currentTheme().buttonText, fontWeight = FontWeight.Bold)
                }
            }
        }
        ColorPickerCard(
            onWallpaperChanged = onWallpaperChanged,
            onAccentChanged = {}
        )
        InfoCard(stringResource(R.string.lbl_app_settings)) {
            StatusRow(stringResource(R.string.lbl_interface_style), currentInterfaceStyle.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString() }, true)
            var spiritLinkEnabled by remember { mutableStateOf(prefs.getBoolean("spirit_link_enabled", true)) }
            SwitchRow(tr(R.string.lbl_spirit_link), spiritLinkEnabled) { newState ->
                spiritLinkEnabled = newState
                prefs.edit().putBoolean("spirit_link_enabled", newState).apply()
                coroutineScope.launch {
                    val res = SovereignBridge.setSpiritEnabled(context, newState)
                    if (res.contains("unknown-command")) {
                        Toast.makeText(context, context.getString(R.string.daemon_update_required), Toast.LENGTH_SHORT).show()
                    }
                }
            }
            var idleViewEnabled by remember { mutableStateOf(prefs.getBoolean("idle_view_enabled", true)) }
            var idleTimeoutSeconds by remember { mutableStateOf(prefs.getInt("idle_timeout_seconds", 15)) }
            SwitchRow(tr(R.string.sv_idle_view), idleViewEnabled) { newState ->
                idleViewEnabled = newState
                prefs.edit().putBoolean("idle_view_enabled", newState).apply()
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp)
            ) {
                Text(
                    text = stringResource(R.string.fade_after),
                    color = Color.Gray.copy(alpha = if (idleViewEnabled) 1f else 0.5f),
                    fontSize = 14.sp
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val timeouts = listOf(5, 10, 15, 30, 60)
                    timeouts.forEach { seconds ->
                        val isSelected = idleTimeoutSeconds == seconds
                        val chipBg = if (isSelected) sovereignAccent else Color(0xFF374151)
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(16.dp))
                                .background(chipBg.copy(alpha = if (idleViewEnabled) 1f else 0.5f))
                                .then(
                                    if (idleViewEnabled) {
                                        Modifier.clickable {
                                            idleTimeoutSeconds = seconds
                                            prefs.edit().putInt("idle_timeout_seconds", seconds).apply()
                                        }
                                    } else Modifier
                                )
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "${seconds}s",
                                color = Color.White.copy(alpha = if (idleViewEnabled) 1f else 0.5f),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
            val styleDisplayName = currentInterfaceStyle.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString() }
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                itemVerticalAlignment = Alignment.CenterVertically, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(text = stringResource(R.string.fmt_wallpaper_style, styleDisplayName), color = Color.Gray, fontSize = 14.sp, modifier = Modifier.weight(1f, fill = false))
                Spacer(modifier = Modifier.width(8.dp))
                FlowRow(verticalArrangement = Arrangement.spacedBy(6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { wallpaperLauncher.launch("image/*") },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF2A2A35),
                            contentColor = Color.White
                        ),
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier.height(32.dp)
                    ) {
                        FitText(text = stringResource(R.string.choose), fontSize = 11.sp, color = Color(0xFFF97316), fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(
                        onClick = {
                            prefs.edit().remove("custom_wallpaper_uri_$currentInterfaceStyle").apply()
                            onWallpaperChanged()
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF2A2A35),
                            contentColor = Color.White
                        ),
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier.height(32.dp)
                    ) {
                        FitText(text = stringResource(R.string.clear), fontSize = 11.sp, color = Color(0xFFF87171), fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                    }
                }
            }
            WallpaperGallerySection(onWallpaperChanged = onWallpaperChanged)
            StatusRow(stringResource(R.string.lbl_background_checks), tr(R.string.sv_resume_after_reboot), true)
            var crashMode by remember { mutableStateOf(prefs.getString("crash_mode", "ask") ?: "ask") }
            val crashLabel = if (crashMode == "always") tr(R.string.always_send) else tr(R.string.auto_ask_each_time)

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        val newMode = if (crashMode == "always") "ask" else "always"
                        prefs.edit().putString("crash_mode", newMode).apply()
                        crashMode = newMode
                    }
                    .padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(text = stringResource(R.string.crash_reporting), color = Color.Gray, fontSize = 14.sp)
                Text(
                    text = crashLabel,
                    color = Color(0xFF4ADE80),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        coroutineScope.launch {
                            val testFile = CrashReporter.saveCrashReportSync(
                                context,
                                "test",
                                tr(R.string.ms_test_report)
                            )
                            val jsonStr = testFile.readText(Charsets.UTF_8)
                            val success = CrashReporter.sendReport(jsonStr)
                            if (success) {
                                testFile.delete()
                                Toast.makeText(context, context.getString(R.string.test_report_sent), Toast.LENGTH_SHORT).show()
                            } else {
                                Toast.makeText(context, context.getString(R.string.couldn_t_send_check_connection), Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                    .padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.send_a_test_crash_report),
                    color = sovereignAccent,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = stringResource(R.string.send_2),
                    color = Color.Gray,
                    fontSize = 12.sp
                )
            }
        }
        InfoCard(stringResource(R.string.lbl_foxgate_effects)) {
            var fxTails by remember { mutableStateOf(prefs.getBoolean("foxgate_fx_tails", true)) }
            var fxDanger by remember { mutableStateOf(prefs.getBoolean("foxgate_fx_danger", true)) }
            var fxEyeFlare by remember { mutableStateOf(prefs.getBoolean("foxgate_fx_eyeflare", true)) }
            var fxRunes by remember { mutableStateOf(prefs.getBoolean("foxgate_fx_runes", true)) }
            var fxOrbs by remember { mutableStateOf(prefs.getBoolean("foxgate_fx_orbs", true)) }
            var fxTeleport by remember { mutableStateOf(prefs.getBoolean("foxgate_fx_teleport", true)) }

            SwitchRow(tr(R.string.sv_nine_tails), fxTails) { newState ->
                fxTails = newState
                prefs.edit().putBoolean("foxgate_fx_tails", newState).apply()
            }
            SwitchRow(tr(R.string.sv_danger_colors), fxDanger) { newState ->
                fxDanger = newState
                prefs.edit().putBoolean("foxgate_fx_danger", newState).apply()
            }
            SwitchRow(tr(R.string.sv_eye_flare), fxEyeFlare) { newState ->
                fxEyeFlare = newState
                prefs.edit().putBoolean("foxgate_fx_eyeflare", newState).apply()
            }
            SwitchRow(tr(R.string.sv_rune_ring), fxRunes) { newState ->
                fxRunes = newState
                prefs.edit().putBoolean("foxgate_fx_runes", newState).apply()
            }
            SwitchRow(tr(R.string.sv_orbiting_orbs), fxOrbs) { newState ->
                fxOrbs = newState
                prefs.edit().putBoolean("foxgate_fx_orbs", newState).apply()
            }
            SwitchRow(tr(R.string.sv_fox_teleport), fxTeleport) { newState ->
                fxTeleport = newState
                prefs.edit().putBoolean("foxgate_fx_teleport", newState).apply()
            }

            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.foxgate_is_the_fox_button_on_home_turn_effects_o),
                color = Color.Gray,
                fontSize = 11.sp
            )
        }
        InfoCard(stringResource(R.string.lbl_about)) {
            WinkingFoxEgg()
            StatusRow(stringResource(R.string.lbl_license), "GPL-3.0", true)
            StatusRow(stringResource(R.string.lbl_created), tr(R.string.sv_october_19_2026), true)

            Spacer(modifier = Modifier.height(4.dp))
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(text = stringResource(R.string.signer_fingerprint_sha_256), color = Color.Gray, fontSize = 14.sp)
                Text(
                    text = remember { appSignerFingerprint(context) },
                    color = Color(0xFF4ADE80),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = stringResource(R.string.compare_with_the_fingerprint_published_with_each),
                    color = Color.Gray,
                    fontSize = 11.sp
                )
            }

            if (isCheckingUpdates) {
                Spacer(modifier = Modifier.height(4.dp))
                StatusRow(stringResource(R.string.lbl_app_update), tr(R.string.checking), true)
            } else if (updateResult != null) {
                Spacer(modifier = Modifier.height(4.dp))
                val isUpToDate = updateResult == "Up to date"
                StatusRow(stringResource(R.string.lbl_app_update), updateResult!!, isUpToDate)
            }

            val betaState = remember { computeBetaLockState(context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE)) }
            if (betaState.isBeta) {
                Spacer(modifier = Modifier.height(4.dp))
                StatusRow(
                    tr(R.string.sv_beta_period),
                    if (betaState.locked) tr(R.string.sv_ended, betaEndDateText(betaState.endMs)) else tr(R.string.sv_ends_days_left, betaEndDateText(betaState.endMs), betaState.daysLeft),
                    !betaState.locked
                )
            }

            Spacer(modifier = Modifier.height(8.dp))
            Button(
                onClick = {
                    isCheckingUpdates = true
                    updateResult = null
                    updateInfo = null
                    coroutineScope.launch {
                        // The card keeps the metadata itself: the
                        // Download Update button below needs the channel
                        // URL for the in-app download, not just the text.
                        val info = fetchAppUpdateInfo()
                        updateInfo = info
                        updateResult = when {
                            info == null -> "Check failed"
                            info.versionCode > BuildConfig.VERSION_CODE ->
                                "Update available: ${info.versionName}"
                            else -> "Up to date"
                        }
                        isCheckingUpdates = false
                    }
                },
                enabled = !isCheckingUpdates,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF2A2A35),
                    disabledContainerColor = Color(0xFF2A2A35),
                    contentColor = Color.White,
                    disabledContentColor = Color.Gray
                ),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(text = if (isCheckingUpdates) tr(R.string.checking) else tr(R.string.check_for_updates), color = Color(0xFFF97316), fontWeight = FontWeight.Bold)
            }

            val availableInfo = updateInfo
            if (updateResult != null && updateResult!!.startsWith("Update available") && availableInfo != null) {
                val updateAction = rememberUpdateAction(availableInfo)
                Spacer(modifier = Modifier.height(8.dp))
                Button(
                    onClick = updateAction.onUpdateClick,
                    enabled = updateAction.state !is UpdateDownloadState.Downloading,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFFF97316),
                        contentColor = Color.White
                    ),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text(
                        text = when (val s = updateAction.state) {
                            is UpdateDownloadState.Downloading ->
                                if (s.percent != null) tr(R.string.auto_downloading, s.percent) else tr(R.string.auto_downloading_2)
                            UpdateDownloadState.Failed -> tr(R.string.sv_retry_download)
                            else -> tr(R.string.sv_download_update)
                        },
                        fontWeight = FontWeight.Bold
                    )
                }
                when (val s = updateAction.state) {
                    is UpdateDownloadState.Downloading -> {
                        Spacer(modifier = Modifier.height(8.dp))
                        if (s.percent != null) {
                            LinearProgressIndicator(
                                progress = { s.percent / 100f },
                                modifier = Modifier.fillMaxWidth(),
                                color = Color(0xFFF97316)
                            )
                        } else {
                            LinearProgressIndicator(
                                modifier = Modifier.fillMaxWidth(),
                                color = Color(0xFFF97316)
                            )
                        }
                    }
                    UpdateDownloadState.Failed -> {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = stringResource(R.string.the_update_could_not_be_downloaded_check_your_co),
                            color = Color.Gray,
                            fontSize = 12.sp
                        )
                    }
                    UpdateDownloadState.NeedsInstallPermission -> {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = stringResource(R.string.android_needs_sovereign_allowed_under_install_un),
                            color = Color.Gray,
                            fontSize = 12.sp
                        )
                    }
                    UpdateDownloadState.Idle -> Unit
                }
            }
        }
        InfoCard(stringResource(R.string.lbl_support_bundle)) {
            Text(
                text = stringResource(R.string.build_one_zip_with_the_evidence_a_bug_report_nee),
                color = Color.Gray,
                fontSize = 12.sp
            )
            Spacer(modifier = Modifier.height(8.dp))
            var bundleBusy by remember { mutableStateOf(false) }
            var bundleFile by remember { mutableStateOf<java.io.File?>(null) }
            var bundleNote by remember { mutableStateOf<String?>(null) }
            Button(
                onClick = {
                    bundleBusy = true
                    bundleNote = null
                    coroutineScope.launch {
                        try {
                            val zip = SupportBundle.build(
                                context,
                                daemonVersion = daemonVersionText.takeIf { it != "\u2014" }
                            )
                            bundleFile = zip
                            bundleNote = tr(R.string.ms_bundle_ready, zip.name)
                        } catch (e: Exception) {
                            bundleNote = tr(R.string.ms_bundle_failed, e.message ?: e.javaClass.simpleName)
                        }
                        bundleBusy = false
                    }
                },
                enabled = !bundleBusy,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF2A2A35),
                    disabledContainerColor = Color(0xFF2A2A35),
                    contentColor = Color.White,
                    disabledContentColor = Color.Gray
                ),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(
                    text = if (bundleBusy) tr(R.string.sv_building_u2026) else tr(R.string.sv_create_support_bundle),
                    color = Color(0xFFF97316),
                    fontWeight = FontWeight.Bold
                )
            }
            if (bundleFile != null) {
                Spacer(modifier = Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = {
                            val zip = bundleFile!!
                            val uri = androidx.core.content.FileProvider.getUriForFile(
                                context,
                                context.packageName + ".fileprovider",
                                zip
                            )
                            val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                                type = "application/zip"
                                putExtra(android.content.Intent.EXTRA_STREAM, uri)
                                addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            context.startActivity(
                                android.content.Intent.createChooser(send, tr(R.string.ms_send_support_bundle))
                            )
                        },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF2A2A35),
                            contentColor = Color.White
                        ),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(text = stringResource(R.string.share), color = Color(0xFFF97316), fontWeight = FontWeight.Bold)
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(
                        onClick = {
                            val zip = bundleFile!!
                            coroutineScope.launch {
                                val saved = withContext(Dispatchers.IO) {
                                    SupportBundle.saveToDownloads(context, zip)
                                }
                                bundleNote = if (saved != null) {
                                    tr(R.string.sv_saved_to, saved)
                                } else {
                                    tr(R.string.sv_save_needs_android_10_use_share)
                                }
                            }
                        },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF2A2A35),
                            contentColor = Color.White
                        ),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(text = stringResource(R.string.save_to_downloads), color = Color(0xFFF97316), fontWeight = FontWeight.Bold)
                    }
                }
            }
            if (bundleNote != null) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(text = bundleNote!!, color = Color.Gray, fontSize = 11.sp)
            }
        }
        InfoCard(stringResource(R.string.lbl_versions)) {
            StatusRow(stringResource(R.string.lbl_app), appVersionText, appVersionText != "—")
            StatusRow(stringResource(R.string.lbl_magisk), magiskVersionText, magiskVersionText != "—")
            StatusRow(stringResource(R.string.lbl_daemon), daemonVersionText, daemonVersionText != "—")
            StatusRow(stringResource(R.string.lbl_android), androidText, true)
            StatusRow(stringResource(R.string.lbl_build), android.os.Build.ID, true)
            if (slotText != null) {
                StatusRow(stringResource(R.string.lbl_slot), slotText!!, true)
            }
        }
        InfoCard(stringResource(R.string.lbl_founders)) {
            StatusRow(stringResource(R.string.lbl_nathanael_myers), tr(R.string.sv_founder), true)
            StatusRow(stringResource(R.string.lbl_anon_muse), "Co-Founder", true)
        }
        InfoCard(stringResource(R.string.lbl_contact)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        val intent = android.content.Intent(
                            android.content.Intent.ACTION_SENDTO,
                            android.net.Uri.parse("mailto:teamsovereignlabs@gmail.com")
                        )
                        try {
                            context.startActivity(intent)
                        } catch (e: Exception) {
                            Toast.makeText(
                                context,
                                context.getString(R.string.no_mail_app_found_teamsovereignlabs_gmail_com),
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                    .padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(text = stringResource(R.string.email), color = Color.Gray, fontSize = 14.sp)
                Spacer(modifier = Modifier.width(12.dp))
                Text(
                    text = stringResource(R.string.teamsovereignlabs_gmail_com),
                    color = Color(0xFF4ADE80),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                    textAlign = TextAlign.End
                )
            }
        }
        InfoCard(stringResource(R.string.lbl_milestones)) {
            StatusRow(stringResource(R.string.lbl_daemon_s_first_boot), tr(R.string.sv_oct_24_2026_8_41_pm), true)
        }
        InfoCard(stringResource(R.string.lbl_support_sovereign)) {
            StatusRow(stringResource(R.string.lbl_github_sponsors), "→", true)
            StatusRow(stringResource(R.string.lbl_ko_fi), "→", true)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        try {
                            uriHandler.openUri("https://www.patreon.com/c/Sovereign541")
                        } catch (e: Exception) {
                            val intent = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://www.patreon.com/c/Sovereign541"))
                            context.startActivity(intent)
                        }
                    }
                    .padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(text = stringResource(R.string.patreon), color = Color.Gray, fontSize = 14.sp)
                Text(
                    text = stringResource(R.string.str_9),
                    color = Color(0xFF4ADE80),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        try {
                            uriHandler.openUri("https://discord.gg/DfdvATRmjc")
                        } catch (e: Exception) {
                            val intent = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://discord.gg/DfdvATRmjc"))
                            context.startActivity(intent)
                        }
                    }
                    .padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(text = stringResource(R.string.discord), color = Color.Gray, fontSize = 14.sp)
                Text(
                    text = stringResource(R.string.str_9),
                    color = Color(0xFF4ADE80),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        try {
                            uriHandler.openUri("https://www.reddit.com/r/FoxThroneLabs/")
                        } catch (e: Exception) {
                            val intent = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://www.reddit.com/r/FoxThroneLabs/"))
                            context.startActivity(intent)
                        }
                    }
                    .padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(text = "Reddit", color = Color.Gray, fontSize = 14.sp)
                Text(
                    text = stringResource(R.string.str_9),
                    color = Color(0xFF4ADE80),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF1A1A24))
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.wall_of_sovereign),
                        color = sovereignAccent,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    val headerPatrons = patrons
                    if (headerPatrons != null && !fetchFailed) {
                        val headerRemaining = maxOf(0, 20 - headerPatrons.size)
                        Text(
                            text = stringResource(R.string.fmt_spots_left, headerRemaining),
                            color = Color(0xFF4ADE80),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                val currentPatrons = patrons
                if (currentPatrons == null) {
                    StatusRow(stringResource(R.string.lbl_wall), tr(R.string.loading), true)
                } else if (fetchFailed) {
                    StatusRow(stringResource(R.string.lbl_wall), tr(R.string.sv_check_connection), false)
                } else {
                    currentPatrons.take(20).forEach { name ->
                        StatusRow(name, tr(R.string.sv_founder), true)
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(16.dp))
    }
}

@Composable
fun QuickToggle(icon: String, label: String, modifier: Modifier = Modifier, onToggle: (Boolean) -> Unit = {}) {
    var isOn by remember { mutableStateOf(false) }
    val toggleCtx = androidx.compose.ui.platform.LocalContext.current
    Column(
        modifier = modifier
            .aspectRatio(1f)
            .clip(RoundedCornerShape(12.dp))
            .background(if (isOn) Color(0xFFF97316) else Color(0xFF2A2A35))
            .clickable {
                isOn = !isOn
                onToggle(isOn)
            }
            .padding(horizontal = 4.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier.size(32.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(text = icon, fontSize = 24.sp)
        }
        Spacer(modifier = Modifier.height(4.dp))
        FitText(
            text = toggleLabel(toggleCtx, label),
            color = Color.White,
            fontSize = 10.sp,
            maxLines = 1,
            softWrap = false,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )
    }
}

@Composable
fun StatusRow(label: String, value: String, good: Boolean) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        FitText(text = label, color = Color.Gray, fontSize = 14.sp, softWrap = false, maxLines = 1)
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = locStatus(LocalContext.current, value),
            color = if (good) Color(0xFF4ADE80) else Color(0xFFF87171),
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            textAlign = androidx.compose.ui.text.style.TextAlign.End,
            modifier = Modifier.weight(1f)
        )
    }
}

data class RootAppEntry(val name: String, val packageName: String, val uid: Int, val policy: Int)
data class SpiritAppEntry(val name: String, val packageName: String)
val POLICY_EXCLUDED_PACKAGES = setOf(
    "com.google.android.apps.scone"
)

@Composable
fun PolicyRow(name: String, stateText: String, stateColor: Color, locked: Boolean,
              onAllow: () -> Unit, onAsk: () -> Unit, onDeny: () -> Unit) {
    FlowRow(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        itemVerticalAlignment = Alignment.CenterVertically, verticalArrangement = Arrangement.spacedBy(6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(modifier = Modifier.weight(1f)) {
            Text(name, color = Color(0xFFD1D5DB), fontSize = 14.sp)
            Text(stateText, color = stateColor, fontSize = 12.sp)
        }
        TextButton(onClick = onAllow) { Text(stringResource(R.string.allow), color = Color(0xFF22C55E)) }
        TextButton(onClick = onAsk, enabled = !locked) { Text(stringResource(R.string.ask), color = Color(0xFFF97316)) }
        TextButton(onClick = onDeny, enabled = !locked) { Text(stringResource(R.string.deny), color = Color(0xFFEF4444)) }
    }
}

@Preview(showBackground = true)
@Composable
fun SovereignPreview() {
    SovereignHome()
}