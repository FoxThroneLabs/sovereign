package com.sovereign.app

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlin.math.cos
import kotlin.math.sin

/**
 * Charge Animation: when the phone is plugged in, Sovereign takes over the
 * screen with an animation the user picked - a kitsune fire ring that fills
 * with the battery, or a tide of stars that rises as it charges. It only
 * appears when the phone is locked or the screen is off (never hijacks a
 * phone in use), and leaves on tap or unplug. Showing over the lock screen
 * rides the same "display over other apps" allowance the root prompt uses:
 * holding it is what lets Android start this screen while Sovereign is in the
 * background. The plug-in itself is noticed by Sovereign's System UI module (see
 * PlugReceiver), so the real thing needs root; Preview works without.
 */
object ChargeAnim {
    private const val PREFS = "sovereign_prefs"
    const val KEY_STYLE = "charge_anim_style"
    const val STYLE_OFF = 0
    const val STYLE_FOXFIRE = 1
    const val STYLE_ASTRAL = 2
    const val STYLE_TAILS = 3
    const val STYLE_EMBER = 4
    const val STYLE_SEAL = 5
    const val STYLE_MOON = 6

    fun style(context: Context): Int =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY_STYLE, STYLE_OFF)

    /** Show the picked animation if the phone is locked or asleep. */
    fun maybeShow(context: Context) {
        if (style(context) == STYLE_OFF) return
        if (!Settings.canDrawOverlays(context)) return
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager ?: return
        if (pm.isInteractive && !km.isKeyguardLocked) return
        try {
            val intent = Intent(context, ChargeAnimActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            context.startActivity(intent)
        } catch (e: Exception) { }
    }

    /** In-app preview from the settings card: shows regardless of plug state. */
    fun preview(context: Context) {
        try {
            context.startActivity(Intent(context, ChargeAnimActivity::class.java))
        } catch (e: Exception) { }
    }
}

class ChargeAnimActivity : ComponentActivity() {
    private val level = mutableStateOf(-1)
    private var receiver: BroadcastReceiver? = null

    override fun attachBaseContext(newBase: Context) {
        val wrapped = try { AutoTranslate.wrap(LocaleHelper.wrap(newBase)) } catch (e: Exception) { newBase }
        super.attachBaseContext(wrapped)
        L10n.init(wrapped)   // plugging in can start Sovereign's process with this screen first
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        val (pct, _) = ChargeAlarm.batterySnapshot(this)
        level.value = pct
        val br = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                when (intent.action) {
                    Intent.ACTION_POWER_DISCONNECTED -> finish()
                    Intent.ACTION_BATTERY_CHANGED -> {
                        val lvl = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
                        if (lvl >= 0 && scale > 0) level.value = lvl * 100 / scale
                    }
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
        }
        registerReceiver(br, filter)
        receiver = br
        val style = ChargeAnim.style(this)
        setContent {
            val lvl = level.value
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable { finish() }
            ) {
                when (style) {
                    ChargeAnim.STYLE_ASTRAL -> AstralTide(if (lvl >= 0) lvl else 0)
                    ChargeAnim.STYLE_TAILS -> NineTailsBloom(if (lvl >= 0) lvl else 0)
                    ChargeAnim.STYLE_EMBER -> EmberVortex(if (lvl >= 0) lvl else 0)
                    ChargeAnim.STYLE_SEAL -> LedgerSeal(if (lvl >= 0) lvl else 0)
                    ChargeAnim.STYLE_MOON -> Moonrise(if (lvl >= 0) lvl else 0)
                    else -> FoxfireRing(if (lvl >= 0) lvl else 0)
                }
            }
        }
    }

    override fun onDestroy() {
        receiver?.let { try { unregisterReceiver(it) } catch (e: Exception) { } }
        receiver = null
        super.onDestroy()
    }
}

/**
 * Puts the battery number [gap] below a point of the drawing, given as [across] of the
 * height plus [plusWidth] of the narrower side, so it follows the drawing on every screen.
 */
@Composable
private fun NumberBelow(across: Float, plusWidth: Float, gap: Dp, content: @Composable ColumnScope.() -> Unit) {
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val top = maxHeight * across + minOf(maxWidth, maxHeight) * plusWidth + gap
        Column(
            modifier = Modifier.align(Alignment.TopCenter).offset(y = top),
            horizontalAlignment = Alignment.CenterHorizontally,
            content = content
        )
    }
}

@Composable
fun FoxfireRing(level: Int) {
    val transition = rememberInfiniteTransition(label = "foxfire")
    val t by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 6000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "foxfireT"
    )
    Box(modifier = Modifier.fillMaxSize().background(Color(0xFF06060A))) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val cx = size.width / 2f
            val cy = size.height / 2f
            val r = size.minDimension * 0.31f
            val stroke = 14.dp.toPx()
            drawCircle(
                color = Color.White.copy(alpha = 0.07f),
                radius = r,
                center = Offset(cx, cy),
                style = Stroke(width = stroke)
            )
            drawArc(
                brush = Brush.sweepGradient(
                    colors = listOf(
                        Color(0xFFFF7A3C), Color(0xFFFF4D7E),
                        Color(0xFFFFB35C), Color(0xFFFF7A3C)
                    ),
                    center = Offset(cx, cy)
                ),
                startAngle = -90f,
                sweepAngle = 360f * level / 100f,
                useCenter = false,
                topLeft = Offset(cx - r, cy - r),
                size = Size(r * 2f, r * 2f),
                style = Stroke(width = stroke, cap = StrokeCap.Round)
            )
            for (i in 0 until 10) {
                val phase = (t + i * 0.1f) % 1f
                val ang = Math.toRadians((i * 137.5) % 360.0)
                val ex = cx + cos(ang).toFloat() * r
                val ey = cy + sin(ang).toFloat() * r - phase * 120.dp.toPx()
                val er = (1f - phase) * 7.dp.toPx() + 1.5.dp.toPx()
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            Color(0xFFFFCF99).copy(alpha = (1f - phase) * 0.95f),
                            Color(0xFFFF7A3C).copy(alpha = (1f - phase) * 0.55f),
                            Color.Transparent
                        ),
                        center = Offset(ex, ey),
                        radius = er * 2f
                    ),
                    radius = er * 2f,
                    center = Offset(ex, ey)
                )
            }
        }
        Column(
            modifier = Modifier.align(Alignment.Center),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "$level%",
                color = Color(0xFFFFD9A0),
                fontSize = 52.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = stringResource(R.string.auto_charging_label),
                color = Color(0xFFFFAB7A),
                fontSize = 12.sp,
                letterSpacing = 3.sp
            )
        }
    }
}

@Composable
fun AstralTide(level: Int) {
    val fill by animateFloatAsState(
        targetValue = level / 100f,
        animationSpec = tween(durationMillis = 900),
        label = "astralFill"
    )
    val transition = rememberInfiniteTransition(label = "astral")
    val tw by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "astralTw"
    )
    val stars = remember {
        listOf(
            0.12f to 0.68f, 0.26f to 0.80f, 0.40f to 0.60f, 0.58f to 0.76f,
            0.72f to 0.64f, 0.84f to 0.82f, 0.20f to 0.88f, 0.64f to 0.90f,
            0.48f to 0.84f, 0.90f to 0.58f, 0.08f to 0.52f, 0.78f to 0.44f,
            0.33f to 0.45f, 0.55f to 0.38f, 0.68f to 0.50f, 0.15f to 0.36f,
            0.88f to 0.30f, 0.45f to 0.26f, 0.60f to 0.18f, 0.28f to 0.14f
        )
    }
    Box(modifier = Modifier.fillMaxSize().background(Color(0xFF06060A))) {
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .fillMaxHeight(fill)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color(0xFF5848C4), Color(0xFF261C6E))
                    )
                )
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp)
                    .background(Color(0xFFF0D080))
            )
        }
        Canvas(modifier = Modifier.fillMaxSize()) {
            stars.forEachIndexed { i, (fx, fy) ->
                val phase = (tw + i * 0.13f) % 1f
                val alpha = 0.15f + 0.85f * (1f - kotlin.math.abs(phase - 0.5f) * 2f)
                val rad = (1.5f + (i % 3)) * 1.4f
                drawCircle(
                    color = Color(0xFFFFE9B0).copy(alpha = alpha),
                    radius = rad.dp.toPx() / 2f,
                    center = Offset(size.width * fx, size.height * fy)
                )
            }
        }
        Column(
            modifier = Modifier.align(Alignment.Center),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "$level%",
                color = Color(0xFFF5D98A),
                fontSize = 56.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = stringResource(R.string.auto_charging_label),
                color = Color(0xFFCFC4FF),
                fontSize = 12.sp,
                letterSpacing = 3.sp
            )
        }
    }
}

@Composable
fun NineTailsBloom(level: Int) {
    val transition = rememberInfiniteTransition(label = "tails")
    val t by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 5200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "tailsT"
    )
    Box(modifier = Modifier.fillMaxSize().background(Color(0xFF07060C))) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val cx = size.width / 2f
            val baseY = size.height * 0.66f
            // An oval fan: as wide as the screen allows, so all nine tips stay on it.
            val fanW = size.width * 0.45f
            val fanH = size.height * 0.46f
            val edge = 28.dp.toPx()
            val litFloat = level / 100f * 9f
            for (i in 0 until 9) {
                val slot = i - 4
                val angDeg = -90.0 + slot * 17.0
                val ang = Math.toRadians(angDeg)
                val len = 1.12f - kotlin.math.abs(slot) * 0.075f
                val sway = sin((t * 6.2832f + i * 0.7f).toDouble()).toFloat() * 0.045f
                val vx = cos(ang).toFloat() * fanW * len
                val vy = sin(ang).toFloat() * fanH * len
                val bend = slot * 0.055f + sway
                val tipX = (cx + vx - vy * bend).coerceIn(edge, size.width - edge)
                val tipY = baseY + vy + vx * bend
                val midX = cx + vx * 0.5f - vy * bend * 0.7f
                val midY = baseY + vy * 0.5f + vx * bend * 0.7f
                val lit = (litFloat - i).coerceIn(0f, 1f)
                val alpha = 0.08f + 0.92f * lit
                val tailPath = Path().apply {
                    moveTo(cx, baseY)
                    quadraticBezierTo(midX, midY, tipX, tipY)
                }
                drawPath(
                    path = tailPath,
                    brush = Brush.linearGradient(
                        colors = listOf(
                            Color(0xFFFF4D2E).copy(alpha = alpha * 0.55f),
                            Color(0xFFFF7A3C).copy(alpha = alpha * 0.85f),
                            Color(0xFFFFC46B).copy(alpha = alpha)
                        ),
                        start = Offset(cx, baseY),
                        end = Offset(tipX, tipY)
                    ),
                    style = Stroke(width = (30f - kotlin.math.abs(slot) * 1.6f).dp.toPx() * 0.62f, cap = StrokeCap.Round)
                )
                drawPath(
                    path = tailPath,
                    color = Color(0xFFFFE3B0).copy(alpha = alpha * 0.5f),
                    style = Stroke(width = 3.2.dp.toPx(), cap = StrokeCap.Round)
                )
                if (lit > 0.25f) {
                    val fr = 13.dp.toPx()
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                Color(0xFFEAF4FF).copy(alpha = 0.95f * lit),
                                Color(0xFF9CC8FF).copy(alpha = 0.45f * lit),
                                Color.Transparent
                            ),
                            center = Offset(tipX, tipY),
                            radius = fr * 2f
                        ),
                        radius = fr * 2f,
                        center = Offset(tipX, tipY)
                    )
                }
            }
            val coreR = 16.dp.toPx() * (0.92f + 0.08f * sin((t * 6.2832f).toDouble()).toFloat())
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color(0xFFFFE9C4), Color(0xFFFF8A3C).copy(alpha = 0.75f), Color.Transparent
                    ),
                    center = Offset(cx, baseY),
                    radius = coreR * 2.4f
                ),
                radius = coreR * 2.4f,
                center = Offset(cx, baseY)
            )
        }
        NumberBelow(across = 0.66f, plusWidth = 0f, gap = 44.dp) {
            Text(
                text = "$level%",
                color = Color(0xFFFFF1DC),
                fontSize = 52.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = stringResource(R.string.auto_charging_label),
                color = Color(0xFFFFB37A),
                fontSize = 12.sp,
                letterSpacing = 3.sp
            )
        }
    }
}

@Composable
fun EmberVortex(level: Int) {
    val transition = rememberInfiniteTransition(label = "ember")
    val t by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 7000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "emberT"
    )
    val embers = remember {
        (0 until 26).map { i ->
            Triple(
                (i * 0.61803f) % 1f,
                0.7f + ((i * 37) % 10) / 10f * 0.6f,
                ((i * 53) % 100) / 100f
            )
        }
    }
    val active = 6 + (level * 20) / 100
    Box(modifier = Modifier.fillMaxSize().background(Color(0xFF0A0612))) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val cx = size.width / 2f
            val topY = size.height * 0.10f
            val botY = size.height * 0.94f
            embers.forEachIndexed { i, (off, speed, seed) ->
                if (i >= active) return@forEachIndexed
                val p = (t * speed + off) % 1f
                val y = botY - p * (botY - topY)
                val spread = size.width * 0.34f * (1f - p * 0.55f)
                val x = cx + sin((p * 9.4f + seed * 6.28f).toDouble()).toFloat() * spread
                val r = (1.6f + seed * 3.4f) * (1f - p * 0.35f)
                val a = if (p < 0.08f) p / 0.08f else 1f - ((p - 0.08f) / 0.92f) * 0.85f
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            Color(0xFFFFE2A8).copy(alpha = a),
                            Color(0xFFFF7A2E).copy(alpha = a * 0.6f),
                            Color.Transparent
                        ),
                        center = Offset(x, y),
                        radius = r.dp.toPx() * 2f
                    ),
                    radius = r.dp.toPx() * 2f,
                    center = Offset(x, y)
                )
            }
        }
        Column(
            modifier = Modifier.align(Alignment.Center),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "$level%",
                color = Color(0xFFFFE7C4),
                fontSize = 52.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = stringResource(R.string.auto_charging_label),
                color = Color(0xFFFFA964),
                fontSize = 12.sp,
                letterSpacing = 3.sp
            )
        }
    }
}

@Composable
fun LedgerSeal(level: Int) {
    val transition = rememberInfiniteTransition(label = "seal")
    val t by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 3600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "sealT"
    )
    val gold = Color(0xFFD4AF37)
    val goldSoft = Color(0xFFE8C96A)
    Box(modifier = Modifier.fillMaxSize().background(Color(0xFF0B0906))) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val cx = size.width / 2f
            val cy = size.height * 0.42f
            val r = size.minDimension * 0.36f
            drawCircle(
                color = gold.copy(alpha = 0.14f),
                radius = r,
                center = Offset(cx, cy),
                style = Stroke(width = 2.dp.toPx())
            )
            drawArc(
                brush = Brush.sweepGradient(
                    colors = listOf(gold, goldSoft, Color(0xFF9A7B24), gold),
                    center = Offset(cx, cy)
                ),
                startAngle = -90f,
                sweepAngle = 360f * level / 100f,
                useCenter = false,
                topLeft = Offset(cx - r, cy - r),
                size = Size(r * 2f, r * 2f),
                style = Stroke(width = 9.dp.toPx(), cap = StrokeCap.Round)
            )
            val shimmerAng = Math.toRadians((t * 360f - 90f).toDouble())
            val sx = cx + cos(shimmerAng).toFloat() * r
            val sy = cy + sin(shimmerAng).toFloat() * r
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0xFFFFF3C4).copy(alpha = 0.9f), Color.Transparent),
                    center = Offset(sx, sy),
                    radius = 16.dp.toPx()
                ),
                radius = 16.dp.toPx(),
                center = Offset(sx, sy)
            )
            val d = r * 0.62f
            val diamond = Path().apply {
                moveTo(cx, cy - d)
                lineTo(cx + d, cy)
                lineTo(cx, cy + d)
                lineTo(cx - d, cy)
                close()
            }
            if (level >= 100) {
                drawPath(path = diamond, color = Color(0xFFB03A2E).copy(alpha = 0.88f))
            }
            drawPath(path = diamond, color = goldSoft, style = Stroke(width = 2.2.dp.toPx()))
            val s = d * 0.52f
            val fox = Path().apply {
                moveTo(cx - 0.34f * s, cy - 0.05f * s)
                lineTo(cx - 0.33f * s, cy - 0.46f * s)
                lineTo(cx - 0.10f * s, cy - 0.24f * s)
                lineTo(cx + 0.10f * s, cy - 0.24f * s)
                lineTo(cx + 0.33f * s, cy - 0.46f * s)
                lineTo(cx + 0.34f * s, cy - 0.05f * s)
                quadraticBezierTo(cx + 0.20f * s, cy + 0.30f * s, cx, cy + 0.44f * s)
                quadraticBezierTo(cx - 0.20f * s, cy + 0.30f * s, cx - 0.34f * s, cy - 0.05f * s)
                close()
            }
            drawPath(
                path = fox,
                color = if (level >= 100) Color(0xFFF5E7CE) else goldSoft,
                style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round)
            )
        }
        NumberBelow(across = 0.42f, plusWidth = 0.36f, gap = 20.dp) {
            Text(
                text = "$level%",
                color = goldSoft,
                fontSize = 46.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Serif
            )
        }
        Text(
            text = "A S T R A L   L E D G E R",
            color = gold.copy(alpha = 0.75f),
            fontSize = 12.sp,
            fontFamily = FontFamily.Serif,
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .navigationBarsPadding().padding(bottom = 28.dp),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )
    }
}

@Composable
fun Moonrise(level: Int) {
    val fill by animateFloatAsState(
        targetValue = level / 100f,
        animationSpec = tween(durationMillis = 900),
        label = "moonFill"
    )
    val transition = rememberInfiniteTransition(label = "moon")
    val tw by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 3000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "moonTw"
    )
    val stars = remember {
        listOf(
            0.10f to 0.08f, 0.24f to 0.16f, 0.42f to 0.06f, 0.60f to 0.13f,
            0.76f to 0.07f, 0.88f to 0.18f, 0.16f to 0.26f, 0.34f to 0.30f,
            0.66f to 0.28f, 0.84f to 0.36f, 0.08f to 0.40f, 0.52f to 0.34f,
            0.28f to 0.44f, 0.92f to 0.46f, 0.46f to 0.16f, 0.70f to 0.42f
        )
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color(0xFF0A1030), Color(0xFF101C48), Color(0xFF060818))
                )
            )
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            stars.forEachIndexed { i, (fx, fy) ->
                val phase = (tw + i * 0.17f) % 1f
                val alpha = 0.2f + 0.8f * (1f - kotlin.math.abs(phase - 0.5f) * 2f)
                drawCircle(
                    color = Color(0xFFE8EEFF).copy(alpha = alpha),
                    radius = (if (i % 4 == 0) 2.6f else 1.7f).dp.toPx() / 2f,
                    center = Offset(size.width * fx, size.height * fy)
                )
            }
            val mx = size.width * 0.60f
            val my = size.height * 0.27f
            val mr = size.minDimension * 0.17f
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0xFFF4F7FF), Color(0xFFC9D4F2)),
                    center = Offset(mx - mr * 0.3f, my - mr * 0.3f),
                    radius = mr * 1.6f
                ),
                radius = mr,
                center = Offset(mx, my)
            )
            val dx = (-0.25f + fill * 2.45f) * mr
            if (fill < 0.99f) {
                drawCircle(
                    color = Color(0xFF0C1338),
                    radius = mr * 0.96f,
                    center = Offset(mx + dx, my)
                )
            }
            val waterTop = size.height * 0.78f
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(Color(0xFF16235C), Color(0xFF0A1236)),
                    startY = waterTop,
                    endY = size.height
                ),
                topLeft = Offset(0f, waterTop),
                size = Size(size.width, size.height - waterTop)
            )
            drawLine(
                color = Color(0xFF8FA8E8).copy(alpha = 0.5f),
                start = Offset(0f, waterTop),
                end = Offset(size.width, waterTop),
                strokeWidth = 1.4.dp.toPx()
            )
            for (row in 0 until 7) {
                val ry = waterTop + (row + 1) * (size.height - waterTop) / 8f
                val wob = sin((tw * 6.2832f + row * 1.3f).toDouble()).toFloat()
                val half = mr * (0.55f + row * 0.16f) * (0.75f + 0.25f * wob)
                val a = (0.5f - row * 0.055f) * (0.35f + 0.65f * fill)
                if (a > 0.03f) {
                    drawLine(
                        color = Color(0xFFDCE7FF).copy(alpha = a),
                        start = Offset(mx - half, ry),
                        end = Offset(mx + half, ry),
                        strokeWidth = 2.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                }
            }
        }
        Column(
            modifier = Modifier.align(BiasAlignment(0f, 0.16f)),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "$level%",
                color = Color(0xFFF2F5FF),
                fontSize = 50.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = stringResource(R.string.auto_charging_label),
                color = Color(0xFFA9BBE8),
                fontSize = 12.sp,
                letterSpacing = 3.sp
            )
        }
    }
}

@Composable
fun ChargeAnimCard() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE) }
    var style by remember { mutableStateOf(prefs.getInt(ChargeAnim.KEY_STYLE, ChargeAnim.STYLE_OFF)) }
    val scope = rememberCoroutineScope()

    InfoCard(stringResource(R.string.auto_charge_animation)) {
        Text(
            stringResource(R.string.auto_charge_anim_desc),
            color = Color(0xFF9CA3AF), fontSize = 12.sp
        )
        Spacer(modifier = Modifier.height(8.dp))
        val options = listOf(
            ChargeAnim.STYLE_OFF to R.string.auto_charge_anim_off,
            ChargeAnim.STYLE_FOXFIRE to R.string.auto_charge_anim_foxfire,
            ChargeAnim.STYLE_ASTRAL to R.string.auto_charge_anim_astral,
            ChargeAnim.STYLE_TAILS to R.string.auto_charge_anim_tails,
            ChargeAnim.STYLE_EMBER to R.string.auto_charge_anim_ember,
            ChargeAnim.STYLE_SEAL to R.string.auto_charge_anim_seal,
            ChargeAnim.STYLE_MOON to R.string.auto_charge_anim_moon
        )
        Column(modifier = Modifier.fillMaxWidth()) {
            options.chunked(3).forEach { rowOptions ->
                Row(modifier = Modifier.fillMaxWidth()) {
                    rowOptions.forEach { (value, label) ->
                        Button(
                            onClick = {
                                style = value
                                prefs.edit().putInt(ChargeAnim.KEY_STYLE, value).apply()
                                if (value != ChargeAnim.STYLE_OFF) {
                                    scope.launch { SuPromptOverlay.ensureAllowed(context) }
                                }
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (style == value) sovereignAccent else Color(0xFF2A2A35),
                                contentColor = Color.White
                            ),
                            modifier = Modifier.weight(1f)
                        ) { Text(stringResource(label), fontSize = 11.sp, textAlign = TextAlign.Center) }
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                    repeat(3 - rowOptions.size) {
                        Spacer(modifier = Modifier.weight(1f))
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
            }
        }
        if (style != ChargeAnim.STYLE_OFF) {
            PlugTriggerNote()
            Spacer(modifier = Modifier.height(8.dp))
            Button(
                onClick = { ChargeAnim.preview(context) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF2A2A35),
                    contentColor = Color.White
                ),
                modifier = Modifier.fillMaxWidth()
            ) { Text(stringResource(R.string.auto_charge_anim_preview)) }
        }
    }
}
