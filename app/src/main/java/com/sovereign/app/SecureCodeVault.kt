package com.sovereign.app

import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// ---------------------------------------------------------------------
// Palette — sampled from the founder's reference image: a red steel
// vault door, near-black interior, bright red frames.
// ---------------------------------------------------------------------

val SecureCodeAccent = Color(0xFFE0243A)
val SecureCodeOledAccent = Color(0xFF66201A)
val SecureCodeBackgroundTop = Color(0xFF141416)
val SecureCodeBackground = Color(0xFF070708)
val SecureCodeCardTop = Color(0xFF26262A)
val SecureCodeCardBottom = Color(0xFF131315)
val SecureCodeChip = Color(0xFF242427)
val SecureCodeRowFill = Color(0xFF343438)
val SecureCodeText = Color(0xFFF5F5F4)
val SecureCodeTextDim = Color(0xFFB9B9BE)

// ---------------------------------------------------------------------
// The rails. 30.dp wide riveted red steel: horizontal metal gradient,
// vertical wear shading, panel seams, two hinge plates, big rivets.
// The OLED accent value (0xFF66201A, already used by the v1/v3 code)
// selects the dimmed metal set — that is its only meaning here.
// ---------------------------------------------------------------------

@Composable
fun SecureCodeRail(accent: Color, shadowOnRight: Boolean) {
    val dim = accent == SecureCodeOledAccent
    val metal = if (dim) {
        listOf(
            Color(0xFF2A0308), Color(0xFF57101C), Color(0xFF7E1626),
            Color(0xFF57101C), Color(0xFF220308)        )
    } else {
        listOf(
            Color(0xFF4A0510), Color(0xFF9E1226), Color(0xFFD21F35),
            Color(0xFF8F0F22), Color(0xFF3D040C)
        )
    }
    val plateColor = if (dim) Color(0xFF3D0A12) else Color(0xFF6E0A18)
    Canvas(
        modifier = Modifier
            .width(30.dp)
            .fillMaxHeight()
    ) {
        // Steel body — light falls across the width of the bar.
        drawRect(brush = Brush.horizontalGradient(metal))
        // Wear shading — darker at the very top and bottom.
        drawRect(
            brush = Brush.verticalGradient(
                listOf(
                    Color(0xFF000000).copy(alpha = 0.35f),
                    Color(0xFF000000).copy(alpha = 0f),
                    Color(0xFF000000).copy(alpha = 0f),
                    Color(0xFF000000).copy(alpha = 0.45f)
                )
            )
        )
        // Two pressed grooves running the full height.
        for (fx in listOf(0.18f, 0.82f)) {
            drawLine(
                color = Color(0xFF000000).copy(alpha = 0.35f),
                start = Offset(size.width * fx, 0f),
                end = Offset(size.width * fx, size.height),
                strokeWidth = 2.dp.toPx()
            )
        }
        // Panel seams every 150.dp.
        val seamStep = 150.dp.toPx()
        var seamY = seamStep
        while (seamY < size.height) {
            drawRect(
                color = Color(0xFF000000).copy(alpha = 0.60f),
                topLeft = Offset(0f, seamY),
                size = Size(size.width, 4.dp.toPx())
            )
            drawRect(
                color = Color(0xFFFFFFFF).copy(alpha = 0.08f),
                topLeft = Offset(0f, seamY + 4.dp.toPx()),
                size = Size(size.width, 1.dp.toPx())
            )
            seamY += seamStep
        }
        // Hinge plates at 22% and 70% of the height.
        val plateH = 54.dp.toPx()
        for (fy in listOf(0.22f, 0.70f)) {
            val top = size.height * fy - plateH / 2
            drawRect(
                color = plateColor,
                topLeft = Offset(0f, top),
                size = Size(size.width, plateH)
            )
            drawRect(
                color = Color(0xFF000000).copy(alpha = 0.65f),
                topLeft = Offset(0f, top),
                size = Size(size.width, 2.dp.toPx())
            )
            drawRect(
                color = Color(0xFF000000).copy(alpha = 0.65f),
                topLeft = Offset(0f, top + plateH - 2.dp.toPx()),
                size = Size(size.width, 2.dp.toPx())
            )
        }
        // Rivets down the centre, every 74.dp.
        val rivetR = 5.5.dp.toPx()
        val rivetStep = 74.dp.toPx()
        var y = rivetStep / 2
        while (y < size.height) {
            val c = Offset(size.width / 2, y)
            drawCircle(color = Color(0xFF2A0206), radius = rivetR, center = c)
            drawCircle(color = Color(0xFFB9B9C0), radius = rivetR * 0.75f, center = c)
            drawCircle(color = Color(0xFF3A3A3E), radius = rivetR * 0.32f, center = c)
            drawCircle(
                color = Color(0xFFFFFFFF).copy(alpha = 0.85f),
                radius = rivetR * 0.18f,
                center = Offset(c.x - rivetR * 0.28f, c.y - rivetR * 0.28f)
            )
            y += rivetStep
        }
        // Shadow where the rail meets the content, plain edge outside.
        if (shadowOnRight) {
            drawRect(
                color = Color(0xFF000000).copy(alpha = 0.55f),
                topLeft = Offset(size.width - 4.dp.toPx(), 0f),
                size = Size(4.dp.toPx(), size.height)
            )
            drawRect(
                color = Color(0xFF000000),
                topLeft = Offset(0f, 0f),
                size = Size(2.dp.toPx(), size.height)
            )
        } else {
            drawRect(
                color = Color(0xFF000000).copy(alpha = 0.55f),
                topLeft = Offset(0f, 0f),
                size = Size(4.dp.toPx(), size.height)
            )
            drawRect(
                color = Color(0xFF000000),
                topLeft = Offset(size.width - 2.dp.toPx(), 0f),
                size = Size(2.dp.toPx(), size.height)
            )
        }
    }
}

@Composable
fun SecureCodeRailFrame(accent: Color, content: @Composable () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(SecureCodeBackgroundTop, SecureCodeBackground, SecureCodeBackground)
                )
            )
    ) {
        SecureCodeRail(accent = accent, shadowOnRight = true)
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
        ) { content() }
        SecureCodeRail(accent = accent, shadowOnRight = false)
    }
}

// Root wrapper: rails on EVERY tab when the style is Secure Code,
// untouched rendering for every other style.
@Composable
fun SecureCodeRoot(
    styleIsSecureCode: Boolean,
    oledProtect: Boolean,
    content: @Composable () -> Unit
) {
    if (styleIsSecureCode) {
        SecureCodeRailFrame(
            accent = if (oledProtect) SecureCodeOledAccent else SecureCodeAccent
        ) { content() }
    } else {
        content()
    }
}

// ---------------------------------------------------------------------
// Containers — the thick bright-red frames from the reference image.
// ---------------------------------------------------------------------

@Composable
fun SecureCodeHeroFrame(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val shape = RoundedCornerShape(24.dp)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(
                Brush.verticalGradient(listOf(SecureCodeCardTop, SecureCodeCardBottom))
            )
            .border(4.dp, SecureCodeAccent, shape)
            .padding(20.dp),
        content = content
    )
}

@Composable
fun SecureCodeCard(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(18.dp),
    content: @Composable BoxScope.() -> Unit
) {
    val shape = RoundedCornerShape(24.dp)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(
                Brush.verticalGradient(listOf(SecureCodeCardTop, SecureCodeCardBottom))
            )
            .border(3.dp, SecureCodeAccent, shape)
            .padding(contentPadding),
        content = content
    )
}

@Composable
fun SecureCodeEmblemRing(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    Box(
        modifier = modifier
            .size(150.dp)
            .clip(CircleShape)
            .background(Color(0xFF0E0E10))
            .border(5.dp, SecureCodeAccent, CircleShape)
            .padding(18.dp),
        contentAlignment = Alignment.Center,
        content = content
    )
}

@Composable
fun SecureCodeToggleChip(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier = modifier
            .width(64.dp)
            .height(76.dp)
            .clip(shape)
            .background(SecureCodeChip)
            .border(2.dp, SecureCodeAccent, shape)
            .clickable { onClick() }
            .padding(vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = SecureCodeText,
            modifier = Modifier.size(24.dp)
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = label,
            color = SecureCodeText,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

@Composable
fun SecureCodeModuleRow(
    icon: ImageVector,
    title: String,
    stateText: String,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(SecureCodeRowFill)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = title,
            tint = SecureCodeText,
            modifier = Modifier.size(20.dp)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = title,
            color = SecureCodeText,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = stateText,
            color = SecureCodeTextDim,
            fontSize = 12.sp,
            letterSpacing = 1.sp,
            maxLines = 1
        )
    }
}

// Footer line from the reference image. No version number — the app
// prints only versions that are true.
@Composable
fun SecureCodeFooter(modifier: Modifier = Modifier) {
    Text(
        text = stringResource(R.string.citadel_secure_code_secure_airgapped),
        color = SecureCodeTextDim,
        fontSize = 10.sp,
        letterSpacing = 2.sp,
        textAlign = TextAlign.Center,
        maxLines = 1,
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 12.dp)
    )
}
