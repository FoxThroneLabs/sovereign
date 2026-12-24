package com.sovereign.app

import android.app.Activity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Settings card: pick the app language. Applies immediately by recreating
 * the activity; the choice persists via LocaleHelper.
 */
@Composable
fun LanguageCard() {
    val context = LocalContext.current
    var selected by remember { mutableStateOf(LocaleHelper.getSavedTag(context)) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
    ) {
        Text(
            text = stringResource(R.string.app_language),
            color = currentTheme().headingText,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = stringResource(R.string.app_language_explainer),
            color = currentTheme().bodyText,
            fontSize = 13.sp
        )
        Spacer(modifier = Modifier.height(8.dp))
        LocaleHelper.supported.forEach { (tag, name) ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        if (tag != selected) {
                            selected = tag
                            LocaleHelper.apply(context, tag)
                            (context as? Activity)?.recreate()
                        }
                    }
                    .padding(vertical = 8.dp)
            ) {
                Text(
                    text = if (tag == selected) "● " else "○ ",
                    color = currentTheme().accent,
                    fontSize = 15.sp
                )
                Text(
                    text = if (tag.isEmpty()) stringResource(R.string.lang_system_default) else name,
                    color = currentTheme().bodyText,
                    fontSize = 15.sp
                )
            }
        }

        // ---- Every other language ML Kit can translate, done on the phone ----
        if (!remember { AutoTranslate.available(context) }) return@Column
        val extras = remember { AutoTranslate.extraLanguages() }
        val progress by AutoTranslate.progress.collectAsState()
        var showAll by remember { mutableStateOf(AutoTranslate.isAutoTag(selected)) }
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = stringResource(R.string.lang_more_header),
            color = currentTheme().headingText,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = stringResource(R.string.lang_more_explainer),
            color = currentTheme().mutedText,
            fontSize = 12.sp
        )
        val p = progress
        if (p != null && AutoTranslate.mlkitCode(selected) == p.lang && p.phase != AutoTranslate.Phase.DONE) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = when (p.phase) {
                    AutoTranslate.Phase.DOWNLOADING -> stringResource(R.string.lang_downloading)
                    AutoTranslate.Phase.TRANSLATING -> stringResource(R.string.lang_translating, p.done, p.total)
                    else -> stringResource(R.string.lang_failed, p.error ?: "")
                },
                color = if (p.phase == AutoTranslate.Phase.FAILED) Color(0xFFF87171) else currentTheme().accent,
                fontSize = 13.sp
            )
            if (p.phase == AutoTranslate.Phase.FAILED) {
                Text(
                    text = stringResource(R.string.lang_retry),
                    color = currentTheme().accent,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .clickable { AutoTranslate.start(context, selected) }
                        .padding(vertical = 6.dp)
                )
            }
        }
        // When the pass for the picked language finishes, reload the screen in it.
        LaunchedEffect(progress) {
            val q = progress
            if (q != null && q.phase == AutoTranslate.Phase.DONE && q.total > 0 &&
                AutoTranslate.mlkitCode(selected) == q.lang) {
                AutoTranslate.clearProgress()
                (context as? Activity)?.recreate()
            }
        }
        val shown = if (showAll) extras else extras.filter { it.first == AutoTranslate.mlkitCode(selected) }
        shown.forEach { (tag, name) ->
            val isSel = AutoTranslate.mlkitCode(selected) == tag
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        if (!isSel) {
                            selected = tag
                            LocaleHelper.apply(context, tag)
                            AutoTranslate.start(context, tag)
                        }
                    }
                    .padding(vertical = 8.dp)
            ) {
                Text(
                    text = if (isSel) "● " else "○ ",
                    color = currentTheme().accent,
                    fontSize = 15.sp
                )
                Text(text = name, color = currentTheme().bodyText, fontSize = 15.sp)
            }
        }
        Text(
            text = if (showAll) stringResource(R.string.lang_show_fewer)
                   else stringResource(R.string.lang_show_more, extras.size),
            color = currentTheme().accent,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier
                .clickable { showAll = !showAll }
                .padding(vertical = 8.dp)
        )
    }
}
