package com.sovereign.app

import android.animation.ValueAnimator
import android.app.Notification
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.PixelFormat
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.view.Gravity
import android.view.RoundedCorner
import android.view.View
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/**
 * Edge Lighting: when a notification lands, the edge of the screen lights up -
 * a tongue of fire that runs once around the edge (Orbit), or a halo that
 * breathes twice and fades (Pulse) - in a color the user picks from the grid.
 * A notification listener spots the post; the glow itself is a pass-through
 * overlay window (never touchable, never focusable) drawn with plain Canvas,
 * so it floats over whatever is on screen and gets out of the way. Sovereign's
 * own notifications and ongoing ones (like the charge watcher) never trigger
 * it. Listener access and the overlay allowance are granted with root from
 * the card, the same app-op route the root prompt uses.
 */
object EdgeLight {
    private const val PREFS = "sovereign_prefs"
    const val KEY_STYLE = "edge_light_style"
    const val KEY_COLOR = "edge_light_color"
    const val STYLE_OFF = 0
    const val STYLE_ORBIT = 1
    const val STYLE_PULSE = 2
    const val DEFAULT_COLOR = 0xFFFF7A3C.toInt()

    val PALETTE: List<Int> = listOf(
        0xFFFF7A3C.toInt(), 0xFFFF4D7E.toInt(), 0xFFF0D080.toInt(), 0xFF5848C4.toInt(),
        0xFF9B5CFF.toInt(), 0xFF4DC9FF.toInt(), 0xFF3CFFA0.toInt(), 0xFFFF3C3C.toInt(),
        0xFFFFB35C.toInt(), 0xFFFF8AC2.toInt(), 0xFFB6FF3C.toInt(), 0xFFF5F5F5.toInt()
    )

    private val main by lazy { Handler(Looper.getMainLooper()) }
    private var lastShownAt = 0L
    private var showing = false

    fun style(context: Context): Int =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY_STYLE, STYLE_OFF)

    fun color(context: Context): Int =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY_COLOR, DEFAULT_COLOR)

    fun listenerEnabled(context: Context): Boolean {
        val flat = Settings.Secure.getString(
            context.contentResolver, "enabled_notification_listeners"
        ) ?: return false
        return hasListener(flat, context.packageName)
    }

    /** Our own listener must be in the list: Sovereign has another one (SovereignNotificationCatcher). */
    internal fun hasListener(flat: String, pkg: String): Boolean =
        flat.split(":").any { it == "$pkg/$pkg.EdgeLightListener" || it == "$pkg/.EdgeLightListener" }

    /** Grant notification access to our own listener with root. */
    suspend fun ensureListener(context: Context) {
        if (listenerEnabled(context)) return
        ForeignRoot.execute(
            "cmd notification allow_listener ${context.packageName}/${context.packageName}.EdgeLightListener"
        )
    }

    /** Draw the glow once. Safe to call from any thread. */
    fun showGlow(context: Context) {
        val styleNow = style(context)
        if (styleNow == STYLE_OFF) return
        val app = context.applicationContext
        main.post {
            val now = System.currentTimeMillis()
            if (showing || now - lastShownAt < 2500L) return@post
            if (!Settings.canDrawOverlays(app)) return@post
            val wm = app.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return@post
            var viewRef: EdgeGlowView? = null
            val view = EdgeGlowView(app, styleNow, color(app)) {
                viewRef?.let { v -> try { wm.removeView(v) } catch (e: Exception) { } }
                showing = false
            }
            viewRef = view
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            )
            params.gravity = Gravity.TOP or Gravity.START
            try {
                wm.addView(view, params)
                showing = true
                lastShownAt = now
                view.startGlow()
            } catch (e: Exception) {
                showing = false
            }
        }
    }
}

class EdgeGlowView(
    context: Context,
    private val style: Int,
    private val glowColor: Int,
    private val onDone: () -> Unit
) : View(context) {

    private var progress = 0f
    private var animator: ValueAnimator? = null
    private val path = Path()
    private val segment = Path()
    private val measure = PathMeasure()
    private var cornerRadius = 90f

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = glowColor
    }

    init {
        setLayerType(LAYER_TYPE_SOFTWARE, null)
        paint.setShadowLayer(22f, 0f, 0f, glowColor)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val inset = 8f
        val rect = RectF(inset, inset, w - inset, h - inset)
        path.reset()
        path.addRoundRect(rect, cornerRadius, cornerRadius, Path.Direction.CW)
        measure.setPath(path, true)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        try {
            val corner = rootWindowInsets?.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT)
            if (corner != null && corner.radius > 0) {
                cornerRadius = corner.radius.toFloat()
                if (width > 0 && height > 0) onSizeChanged(width, height, width, height)
            }
        } catch (e: Exception) { }
    }

    fun startGlow() {
        val duration = if (style == EdgeLight.STYLE_ORBIT) 2600L else 3400L
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            this.duration = duration
            addUpdateListener {
                progress = it.animatedValue as Float
                invalidate()
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    onDone()
                }
            })
            start()
        }
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (style == EdgeLight.STYLE_ORBIT) {
            val length = measure.length
            if (length <= 0f) return
            val head = progress * (length + length * 0.22f)
            val tail = head - length * 0.22f
            segment.reset()
            measure.getSegment(maxOf(tail, 0f), minOf(head, length), segment, true)
            paint.strokeWidth = 11f
            paint.alpha = 255
            canvas.drawPath(segment, paint)
        } else {
            // Two breaths, then a fade: alpha follows |sin| humps, scaled down at the end.
            val breath = kotlin.math.abs(kotlin.math.sin(progress * Math.PI * 2).toFloat())
            val fade = if (progress < 0.8f) 1f else 1f - (progress - 0.8f) / 0.2f
            val a = (breath * fade * 255).toInt().coerceIn(0, 255)
            paint.alpha = (a * 0.45f).toInt()
            paint.strokeWidth = 26f
            canvas.drawPath(path, paint)
            paint.alpha = a
            paint.strokeWidth = 10f
            canvas.drawPath(path, paint)
        }
    }
}

class EdgeLightListener : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val posted = sbn ?: return
        if (posted.packageName == packageName) return
        val flags = posted.notification?.flags ?: 0
        if (flags and Notification.FLAG_ONGOING_EVENT != 0) return
        if (EdgeLight.style(applicationContext) == EdgeLight.STYLE_OFF) return
        EdgeLight.showGlow(applicationContext)
    }
}

@Composable
fun EdgeLightCard() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE) }
    var style by remember { mutableStateOf(prefs.getInt(EdgeLight.KEY_STYLE, EdgeLight.STYLE_OFF)) }
    var picked by remember { mutableStateOf(prefs.getInt(EdgeLight.KEY_COLOR, EdgeLight.DEFAULT_COLOR)) }
    var listenerOn by remember { mutableStateOf(EdgeLight.listenerEnabled(context)) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(style) {
        listenerOn = EdgeLight.listenerEnabled(context)
    }

    InfoCard(stringResource(R.string.auto_edge_lighting)) {
        Text(
            stringResource(R.string.auto_edge_light_desc),
            color = Color(0xFF9CA3AF), fontSize = 12.sp
        )
        Spacer(modifier = Modifier.height(8.dp))
        StatusRow(
            stringResource(R.string.auto_edge_light_listener),
            if (listenerOn) "On" else "Off",
            listenerOn
        )
        Spacer(modifier = Modifier.height(8.dp))
        Row(modifier = Modifier.fillMaxWidth()) {
            listOf(
                EdgeLight.STYLE_OFF to R.string.auto_charge_anim_off,
                EdgeLight.STYLE_ORBIT to R.string.auto_edge_light_orbit,
                EdgeLight.STYLE_PULSE to R.string.auto_edge_light_pulse
            ).forEach { (value, label) ->
                Button(
                    onClick = {
                        style = value
                        prefs.edit().putInt(EdgeLight.KEY_STYLE, value).apply()
                        if (value != EdgeLight.STYLE_OFF) {
                            scope.launch {
                                SuPromptOverlay.ensureAllowed(context)
                                EdgeLight.ensureListener(context)
                                listenerOn = EdgeLight.listenerEnabled(context)
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (style == value) sovereignAccent else Color(0xFF2A2A35),
                        contentColor = Color.White
                    ),
                    modifier = Modifier.weight(1f)
                ) { Text(stringResource(label), fontSize = 12.sp) }
                Spacer(modifier = Modifier.width(8.dp))
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(stringResource(R.string.auto_edge_light_color), color = Color.Gray, fontSize = 14.sp)
        Spacer(modifier = Modifier.height(4.dp))
        Column {
            EdgeLight.PALETTE.chunked(6).forEach { rowColors ->
                Row(modifier = Modifier.fillMaxWidth()) {
                    rowColors.forEach { c ->
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .background(Color(c), CircleShape)
                                .border(
                                    width = if (picked == c) 2.dp else 0.dp,
                                    color = Color.White,
                                    shape = CircleShape
                                )
                                .clickable {
                                    picked = c
                                    prefs.edit().putInt(EdgeLight.KEY_COLOR, c).apply()
                                }
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
            }
        }
        if (style != EdgeLight.STYLE_OFF) {
            Button(
                onClick = {
                    scope.launch { SuPromptOverlay.ensureAllowed(context) }
                    EdgeLight.showGlow(context)
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF2A2A35),
                    contentColor = Color.White
                ),
                modifier = Modifier.fillMaxWidth()
            ) { Text(stringResource(R.string.auto_charge_anim_preview)) }
        }
    }
}
