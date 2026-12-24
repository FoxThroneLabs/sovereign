package com.sovereign.app

import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.sp

/**
 * A single-line label that shrinks to fit instead of being cut off.
 *
 * Drop-in for `Text(..., maxLines = 1, softWrap = false)`: the same parameter
 * names, so a call site only changes its function name. English labels that
 * already fit render at exactly [fontSize]; a longer translation (German,
 * Portuguese, Russian...) steps the size down until the whole word fits,
 * never below [MIN_FRACTION] of the original, and only then ellipsizes.
 *
 * `softWrap` and `maxLines` are accepted for call-site compatibility; the text
 * is always one line, because that is what every caller asked for.
 */
@Suppress("UNUSED_PARAMETER")
@Composable
fun FitText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified,
    fontWeight: FontWeight? = null,
    fontFamily: FontFamily? = null,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    textAlign: TextAlign? = null,
    overflow: TextOverflow = TextOverflow.Ellipsis,
    softWrap: Boolean = false,
    maxLines: Int = 1,
    style: TextStyle = LocalTextStyle.current,
) {
    val base = style.merge(
        TextStyle(
            color = if (color != Color.Unspecified) color
                    else if (style.color != Color.Unspecified) style.color
                    else LocalContentColor.current,
            fontSize = fontSize,
            fontWeight = fontWeight,
            fontFamily = fontFamily,
            letterSpacing = letterSpacing,
            textAlign = textAlign ?: TextAlign.Unspecified,
        )
    )
    val max = if (base.fontSize.isSpecified) base.fontSize else 14.sp
    BasicText(
        text = text,
        modifier = modifier,
        style = base,
        maxLines = 1,
        softWrap = false,
        overflow = if (overflow == TextOverflow.Visible) TextOverflow.Ellipsis else overflow,
        autoSize = TextAutoSize.StepBased(
            minFontSize = (max.value * MIN_FRACTION).sp,
            maxFontSize = max,
            stepSize = 0.25.sp,
        ),
    )
}

private const val MIN_FRACTION = 0.6f
