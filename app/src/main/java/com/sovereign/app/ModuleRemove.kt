package com.sovereign.app

import android.widget.Toast
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Removing a module, the same in every look. A module is only marked (a file called
 * "remove" in its folder); the root engine deletes it at the next boot, so until then
 * it can be taken back.
 */
object ModuleRemove {
    private const val MODULES = "/data/adb/modules"
    private const val WAITING = "/data/adb/modules_update"

    /** One line per marked module, in either tree. */
    val LIST_COMMAND = "for m in $MODULES/* ${ModuleEngine.MODULES_DIR}/*; do [ -f \"\$m/remove\" ] && echo \"\${m##*/}\"; done; true"

    fun parse(out: String): Set<String> =
        if (out.startsWith("Error")) emptySet() else out.lines().map { it.trim() }.filterTo(LinkedHashSet()) { it.isNotEmpty() && it != "*" }

    /**
     * Marks or unmarks a module of the phone's own root. A copy still waiting for a reboot
     * (just installed or updated) takes the module's place at boot, so it is marked too;
     * otherwise the module would come straight back.
     */
    fun command(id: String, remove: Boolean): String {
        val live = WebUiCore.q("$MODULES/$id")
        val waiting = WebUiCore.q("$WAITING/$id")
        return if (remove) "[ -d $live ] && { [ ! -d $waiting ] || touch $waiting/remove; } && touch $live/remove && echo ok"
        else "rm -f $live/remove $waiting/remove && [ ! -e $live/remove ] && echo ok"
    }

    suspend fun marked(): Set<String> = if (RootShell.isRooted()) parse(RootShell.execute(LIST_COMMAND)) else emptySet()

    suspend fun set(id: String, remove: Boolean): Boolean {
        if (id.isEmpty() || id == "." || id == ".." || '/' in id) return false
        if (id in sovereignEngineModuleIds) {
            return withContext(Dispatchers.IO) { if (remove) ModuleEngine.markRemove(id) else ModuleEngine.unmarkRemove(id) }
        }
        return RootShell.execute(command(id, remove)).trim() == "ok"
    }
}

/** REMOVE (asks first), or for a module already marked, a note and UNDO. Goes in the module's row of buttons. */
@Composable
fun ModuleRemoveButton(
    id: String,
    name: String,
    marked: Boolean,
    onChanged: () -> Unit,
    set: suspend (String, Boolean) -> Boolean = ModuleRemove::set,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var asking by remember(id) { mutableStateOf(false) }
    var busy by remember(id) { mutableStateOf(false) }

    fun change(remove: Boolean) {
        if (busy) return
        busy = true
        scope.launch {
            val text = if (set(id, remove)) (if (remove) R.string.fmt_marked_removal else R.string.mrm_kept)
            else (if (remove) R.string.fmt_couldnt_mark_removal else R.string.mrm_undo_failed)
            Toast.makeText(context, context.getString(text, name), Toast.LENGTH_SHORT).show()
            busy = false
            onChanged()
        }
    }

    if (marked) {
        Text(stringResource(R.string.mrm_pending), color = Color(0xFFF87171), fontSize = 12.sp, modifier = Modifier.padding(horizontal = 8.dp))
    }
    TextButton(
        onClick = { if (marked) change(false) else asking = true },
        enabled = !busy,
        contentPadding = PaddingValues(horizontal = 8.dp),
    ) {
        Text(
            stringResource(if (marked) R.string.mrm_undo else R.string.remove_2),
            color = if (marked) Color(0xFFF97316) else Color(0xFFF87171), fontWeight = FontWeight.Bold, fontSize = 12.sp,
        )
    }
    if (asking) ConfirmActionDialog(
        title = stringResource(R.string.mrm_title, name),
        message = stringResource(R.string.mrm_body),
        confirmText = stringResource(R.string.remove),
        onConfirm = { asking = false; change(true) },
        onDismiss = { asking = false },
    )
}
