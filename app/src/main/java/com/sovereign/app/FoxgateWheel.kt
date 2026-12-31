package com.sovereign.app

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.cos
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import kotlin.math.min
import kotlin.math.sin

private fun foxgateWheelSize(width: Dp): Dp = min(width.value - 16f, 380f).dp

/** From the wheel's middle to its lowest button name, the furthest anything reaches. */
internal fun foxgateWheelHalf(width: Dp): Dp = foxgateWheelSize(width) / 2 + 8.dp

/**
 * The ring layout of the Foxgate, for the petal designs (Vulpine Pink, Kitsune):
 * round glowing buttons spaced around the fox, the first one at the top, the design's
 * own effect behind (FoxgateEffects.kt), and the Safe Mode Ward bar near the bottom of the screen.
 * Every button has its name under it. Tap a button to cast it (the confirm or
 * lock code still comes next).
 */
@Composable
internal fun FoxgateWheel(
    scale: Float,
    spells: List<FoxgateSpellData>,
    accentColor: Color,
    secondaryColor: Color,
    fxTails: Boolean,
    fxRunes: Boolean,
    fxOrbs: Boolean,
    fxEyeFlare: Boolean,
    shift: Dp,   // moved down this far, to leave room above
    isSafeModeChecked: Boolean,
    onSafeModeToggle: (Boolean) -> Unit,
    onPick: (FoxgateSpellData) -> Unit,
    onClose: () -> Unit,
    // Holding the fox (a tap still closes): the January ghost door's knock.
    onFoxLongPress: () -> Unit = {}
) {
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val wheelSize = foxgateWheelSize(maxWidth)
        val buttonSize = 66.dp
        val labelWidth = 92.dp
        val labelHeight = 48.dp   // room for two lines at large system font sizes
        val orbit = wheelSize / 2 - buttonSize / 2 - 4.dp
        val foxSize = wheelSize * 0.36f

        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .offset(y = shift)
                .size(wheelSize)
                .graphicsLayer(scaleX = scale, scaleY = scale, alpha = scale.coerceIn(0f, 1f))
                .pointerInput(Unit) { detectTapGestures { } },   // gaps in the ring don't close it
            contentAlignment = Alignment.Center
        ) {
            if (fxTails) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    drawNineTails(this, center, size.width / 2f - 10.dp.toPx(), scale, accentColor, secondaryColor)
                }
            }
            PortalRings(
                accentColor = accentColor,
                secondaryColor = secondaryColor,
                holdProgress = 0f,
                fxRunes = fxRunes,
                fxOrbs = fxOrbs
            )

            // The glowing orbit the buttons sit on.
            Canvas(modifier = Modifier.fillMaxSize()) {
                val r = orbit.toPx()
                for (k in 3 downTo 1) {
                    drawCircle(accentColor.copy(alpha = 0.10f * k), radius = r, center = center,
                        style = Stroke(width = (k * 3).dp.toPx()))
                }
                drawCircle(accentColor, radius = r, center = center, style = Stroke(width = 1.5.dp.toPx()))
            }

            // The fox in the middle, in a glow. Tap it to close.
            Box(
                modifier = Modifier
                    .size(foxSize)
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onTap = { onClose() },
                            onLongPress = { onFoxLongPress() }
                        )
                    },
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.size(foxSize * 1.35f)) {
                    for (k in 4 downTo 1) {
                        drawCircle(accentColor.copy(alpha = 0.07f * k), radius = size.minDimension / 2f * (0.75f + 0.06f * k))
                    }
                }
                Image(
                    painter = painterResource(id = R.drawable.fox_logo),
                    contentDescription = tr(R.string.sv_close_foxgate),
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(foxSize)
                        .clip(CircleShape)
                        .border(2.dp, accentColor, CircleShape)
                )
                if (fxEyeFlare && scale > 0.8f) {
                    Canvas(modifier = Modifier.size(foxSize)) { drawEyeFlareGlints(this, size, 0.8f, secondaryColor) }
                }
            }

            spells.forEachIndexed { i, spell ->
                val angle = Math.toRadians(-90.0 + i * 360.0 / spells.size)
                Box(
                    modifier = Modifier
                        .offset(x = orbit * cos(angle).toFloat(), y = orbit * sin(angle).toFloat())
                        .size(buttonSize)
                        .pointerInput(spell.command) {
                            detectTapGestures(onTap = { onPick(spell) })
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        drawCircle(spell.color.copy(alpha = 0.22f), radius = size.minDimension / 2f)
                    }
                    Box(
                        modifier = Modifier
                            .size(buttonSize - 8.dp)
                            .clip(CircleShape)
                            .background(Color(0xCC12080E))
                            .border(2.dp, accentColor, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(spell.icon, fontSize = 24.sp)
                    }
                }
                // The button's name, just under it, on a dark pill so it reads over
                // the rings and petals. Two lines at most ("Reboot to / Recovery").
                Box(
                    modifier = Modifier
                        .offset(
                            x = orbit * cos(angle).toFloat(),
                            y = orbit * sin(angle).toFloat() + buttonSize / 2 + labelHeight / 2
                        )
                        .size(width = labelWidth, height = labelHeight),
                    contentAlignment = Alignment.TopCenter
                ) {
                    Text(
                        spell.label,
                        color = Color.White,
                        fontSize = 11.sp,
                        lineHeight = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color.Black.copy(alpha = 0.6f))
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }
        }

        // Safe Mode Ward bar near the bottom.
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 56.dp)
                .fillMaxWidth(0.8f)
                .graphicsLayer(alpha = scale.coerceIn(0f, 1f))
                .clip(RoundedCornerShape(18.dp))
                .background(Color(0x9912080E))
                .border(1.dp, accentColor.copy(alpha = 0.55f), RoundedCornerShape(18.dp))
                .pointerInput(Unit) { detectTapGestures { } }
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("🛡️", fontSize = 20.sp)
                Spacer(modifier = Modifier.width(12.dp))
                Text(
                    tr(R.string.sv_safe_mode_ward),
                    color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                Switch(
                    checked = isSafeModeChecked,
                    onCheckedChange = onSafeModeToggle,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = accentColor
                    )
                )
            }
        }
    }
}
