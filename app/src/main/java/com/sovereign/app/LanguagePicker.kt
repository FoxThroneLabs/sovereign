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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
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
    }
}
