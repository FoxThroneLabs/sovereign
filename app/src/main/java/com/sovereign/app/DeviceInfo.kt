package com.sovereign.app

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Device info editor: what the phone tells apps its model, brand and maker are.
 * Done with the root engine's resetprop from Sovereign's early-boot script, so
 * it is in place before any app starts; nothing on the system is changed.
 * Only these three, on purpose: the device codename and build fingerprint are
 * what updates, ROM detection and app integrity checks go by, so those stay.
 */
object DeviceInfoCore {
    enum class Field(val key: String) { MODEL("model"), BRAND("brand"), MANUFACTURER("manufacturer") }

    const val DIR = "/data/adb/sovereign/props"
    const val VALUES = "$DIR/values"
    const val ORIG = "$DIR/original"
    const val PFD_PATH = "/data/adb/post-fs-data.d/sovereign_props.sh"
    const val SCRIPT_TAG = "Sovereign Device Info v1"
    private const val GUARD_TRIPPED = "/data/adb/sovereign/bootguard/tripped"
    const val MAX_LEN = 40

    /**
     * The partition copies apps also read, besides the plain ro.product.<field>.
     * "system" is left alone: on many ROMs it says "Generic System" on purpose.
     */
    private val PARTS = listOf("vendor", "odm", "product", "system_ext")

    fun keys(f: Field): List<String> = listOf("ro.product.${f.key}") + PARTS.map { "ro.product.$it.${f.key}" }

    val ALL_KEYS: List<String> get() = Field.values().flatMap { keys(it) }

    private val ALLOWED = Regex("^[A-Za-z0-9 ._+()\\-]+$")

    fun validValue(v: String): Boolean = v.isNotBlank() && v.length <= MAX_LEN && v == v.trim() && ALLOWED.matches(v)

    /** Finds a resetprop: Magisk's on PATH or in /data/adb/magisk, KernelSU's, APatch's. */
    const val FIND_RESETPROP = "RP=''; for c in resetprop /data/adb/ksu/bin/resetprop /data/adb/ap/bin/resetprop; do " +
        "if command -v \"\$c\" >/dev/null 2>&1; then RP=\"\$c\"; break; fi; done; " +
        "if [ -z \"\$RP\" ] && [ -x /data/adb/magisk/magisk ]; then RP='/data/adb/magisk/magisk resetprop'; fi"

    /** Lines that set each key that exists on this phone ("key=value" pairs in [values]). */
    fun setLines(values: Map<String, String>): String = values.entries.joinToString("") { (k, v) ->
        "[ -n \"\$(getprop $k)\" ] && \$RP -n $k ${SovBind.q(v)}\n"
    }

    /** [chosen] maps each changed field to its new value; every partition copy of that field gets it. */
    fun expand(chosen: Map<Field, String>): Map<String, String> =
        chosen.filter { validValue(it.value) }.flatMap { (f, v) -> keys(f).map { it to v } }.toMap()

    fun bootScript(chosen: Map<Field, String>): String = """
        |#!/system/bin/sh
        |# $SCRIPT_TAG - installed by the Sovereign app.
        |# Sets the model / brand / maker name apps see, before they start.
        |# Nothing on the system is changed. Delete this file and $DIR to go back.
        |# Skipped while Sovereign's Bootloop Guard has turned modules off.
        |[ -f $GUARD_TRIPPED ] && exit 0
        |$FIND_RESETPROP
        |[ -n "${'$'}RP" ] || exit 0
        |""".trimMargin() + "\n" + setLines(expand(chosen)) + "exit 0\n"

    fun serialize(chosen: Map<Field, String>): String =
        chosen.filter { validValue(it.value) }.entries.joinToString("") { "${it.key.name}=${it.value}\n" }

    fun parseValues(text: String): Map<Field, String> = text.lines().mapNotNull { l ->
        val i = l.indexOf('=')
        if (i <= 0) return@mapNotNull null
        val f = Field.values().firstOrNull { it.name == l.substring(0, i) } ?: return@mapNotNull null
        val v = l.substring(i + 1)
        if (validValue(v)) f to v else null
    }.toMap()

    /** "key=value" for each key that has a value, read live. */
    fun readCommand(): String = ALL_KEYS.joinToString("; ") { "echo \"$it=$(getprop $it)\"" }

    fun parseProps(out: String): Map<String, String> = out.lines().mapNotNull { l ->
        val i = l.indexOf('=')
        if (i <= 0) null else l.substring(0, i).trim() to l.substring(i + 1).trim()
    }.filter { it.second.isNotEmpty() }.toMap()

    /**
     * Save [chosen], write the boot script and set the values now. The first
     * save keeps a copy of the phone's own values so "Back to original" can put
     * them back without a restart. "@@OK" at the end.
     */
    fun saveCommand(chosen: Map<Field, String>): String =
        "set -e; mkdir -p $DIR; chmod 0700 $DIR; " +
            "[ -f $ORIG ] || { ${ALL_KEYS.joinToString("; ") { "v=\$(getprop $it); [ -n \"\$v\" ] && echo \"$it=\$v\"" }}; true; } > $ORIG; " +
            "echo ${SovBind.b64(serialize(chosen))} | base64 -d > $VALUES; " +
            "mkdir -p /data/adb/post-fs-data.d; echo ${SovBind.b64(bootScript(chosen))} | base64 -d > $PFD_PATH; chmod 0755 $PFD_PATH; " +
            "set +e; $FIND_RESETPROP; [ -n \"\$RP\" ] || { echo NORESETPROP; exit 0; }; " +
            setLines(expand(chosen)).replace("\n", "; ") + "sync; echo @@OK"

    /** Put the phone's own values back now and remove the boot script. "@@OK" at the end. */
    fun resetCommand(): String =
        "$FIND_RESETPROP; " +
            "if [ -n \"\$RP\" ] && [ -f $ORIG ]; then while IFS='=' read -r k v; do " +
            "case \"\$k\" in ro.product.*) [ -n \"\$v\" ] && \$RP -n \"\$k\" \"\$v\";; esac; done < $ORIG; fi; " +
            "rm -f $PFD_PATH; rm -rf $DIR; sync; echo @@OK"

    /** The saved values, then "@@ON" when the boot script is in place. */
    fun statusCommand(): String =
        "cat $VALUES 2>/dev/null; grep -q '$SCRIPT_TAG' $PFD_PATH 2>/dev/null && echo @@ON; true"
}

object DeviceInfo {
    enum class Lane { READY, NO_ROOT, NO_BOOT_SCRIPTS }

    data class State(
        val lane: Lane,
        val on: Boolean,
        val saved: Map<DeviceInfoCore.Field, String>,
        val live: Map<DeviceInfoCore.Field, String>,
    )

    private fun ok(out: String?) = out?.trim()?.endsWith("@@OK") == true

    suspend fun state(): State = withContext(Dispatchers.IO) {
        if (!ForeignRoot.isRooted()) return@withContext State(Lane.NO_ROOT, false, emptyMap(), emptyMap())
        val runner = ForeignRoot.execute(SovBind.RUNNER_COMMAND)?.output?.trim()?.lines()?.lastOrNull()?.trim()
        val st = ForeignRoot.execute(DeviceInfoCore.statusCommand())?.output.orEmpty()
        val props = DeviceInfoCore.parseProps(ForeignRoot.execute(DeviceInfoCore.readCommand())?.output.orEmpty())
        val live = DeviceInfoCore.Field.values().mapNotNull { f -> props["ro.product.${f.key}"]?.let { f to it } }.toMap()
        State(
            if (runner == "yes") Lane.READY else Lane.NO_BOOT_SCRIPTS,
            st.lines().any { it.trim() == "@@ON" },
            DeviceInfoCore.parseValues(st),
            live,
        )
    }

    suspend fun save(chosen: Map<DeviceInfoCore.Field, String>): Boolean = withContext(Dispatchers.IO) {
        ok(ForeignRoot.execute(DeviceInfoCore.saveCommand(chosen))?.output)
    }

    suspend fun reset(): Boolean = withContext(Dispatchers.IO) {
        ok(ForeignRoot.execute(DeviceInfoCore.resetCommand())?.output)
    }
}

/** Tweaks tab: change the model, brand and maker name apps see. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun DeviceInfoCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val theme = currentTheme()
    var state by remember { mutableStateOf<DeviceInfo.State?>(null) }
    var busy by remember { mutableStateOf(false) }
    var changed by remember { mutableStateOf(false) }
    val edits = remember { mutableStateMapOf<DeviceInfoCore.Field, String>() }
    var confirm by remember { mutableStateOf<(() -> Unit)?>(null) }
    var confirmText by remember { mutableStateOf("") }

    suspend fun reload() {
        val s = DeviceInfo.state()
        state = s
        edits.clear()
        for (f in DeviceInfoCore.Field.values()) edits[f] = s.saved[f] ?: s.live[f].orEmpty()
    }
    LaunchedEffect(Unit) { reload() }

    fun run(work: suspend () -> Boolean, okMsg: Int) {
        if (busy) return
        busy = true
        scope.launch {
            val ok = work()
            Toast.makeText(context, context.getString(if (ok) okMsg else R.string.di_failed), Toast.LENGTH_LONG).show()
            if (ok) changed = true
            reload()
            busy = false
        }
    }

    InfoCard(tr(R.string.di_title)) {
        Text(tr(R.string.di_desc), color = theme.mutedText, fontSize = 13.sp)
        Spacer(modifier = Modifier.height(8.dp))
        val s = state
        when {
            s == null -> Text(tr(R.string.ba_checking), color = theme.mutedText, fontSize = 13.sp)
            s.lane == DeviceInfo.Lane.NO_ROOT -> Text(tr(R.string.di_needs_root), color = theme.mutedText, fontSize = 13.sp)
            s.lane == DeviceInfo.Lane.NO_BOOT_SCRIPTS && !s.on -> Text(tr(R.string.bs_needs_engine), color = theme.mutedText, fontSize = 13.sp)
            else -> {
                if (s.on) Text(tr(R.string.di_on), color = theme.bodyText, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                for (f in DeviceInfoCore.Field.values()) {
                    val label = tr(
                        when (f) {
                            DeviceInfoCore.Field.MODEL -> R.string.di_model
                            DeviceInfoCore.Field.BRAND -> R.string.di_brand
                            DeviceInfoCore.Field.MANUFACTURER -> R.string.di_maker
                        },
                    )
                    val v = edits[f].orEmpty()
                    OutlinedTextField(
                        value = v,
                        onValueChange = { edits[f] = it.take(DeviceInfoCore.MAX_LEN) },
                        singleLine = true,
                        isError = v.isNotEmpty() && !DeviceInfoCore.validValue(v),
                        label = { Text(label) },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !busy,
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(tr(R.string.di_warning), color = theme.mutedText, fontSize = 12.sp)
                Spacer(modifier = Modifier.height(8.dp))
                val chosen = DeviceInfoCore.Field.values().mapNotNull { f ->
                    val v = edits[f].orEmpty()
                    if (v.isNotEmpty() && v != s.live[f] || s.saved.containsKey(f)) f to v else null
                }.toMap()
                val valid = chosen.isNotEmpty() && chosen.values.all { DeviceInfoCore.validValue(it) }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            confirmText = tr(R.string.di_confirm)
                            confirm = { run({ DeviceInfo.save(chosen) }, R.string.di_saved) }
                        },
                        enabled = !busy && valid,
                        colors = ButtonDefaults.buttonColors(containerColor = theme.accent, contentColor = theme.buttonText),
                    ) { Text(tr(R.string.di_save), fontWeight = FontWeight.Bold, color = theme.buttonText) }
                    if (s.on) {
                        Button(
                            onClick = { run({ DeviceInfo.reset() }, R.string.di_reset_done) },
                            enabled = !busy,
                            colors = ButtonDefaults.buttonColors(containerColor = theme.cardFill, contentColor = theme.bodyText),
                        ) { Text(tr(R.string.di_reset), color = theme.bodyText) }
                    }
                }
                if (changed) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(tr(R.string.di_restart_needed), color = theme.bodyText, fontSize = 13.sp)
                }
            }
        }
        if (busy) {
            Spacer(modifier = Modifier.height(8.dp))
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = theme.accent)
        }
    }

    confirm?.let { action ->
        ConfirmActionDialog(
            title = tr(R.string.di_title),
            message = confirmText,
            onConfirm = { confirm = null; action() },
            onDismiss = { confirm = null },
        )
    }
}
