package com.sovereign.app

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.TextButton
import androidx.compose.ui.graphics.Color

/**
 * Memory tuning (root). Android keeps apps that aren't in use squeezed in a part
 * of memory (zram). This changes how big that part may get and how early Android
 * uses it (swappiness).
 *
 * The size can only change while the area is taken down, which means moving all of
 * it back into normal memory first. Shortly after a start it is nearly empty; on a
 * phone in use it is often full. So the size changes only at the next start, and
 * even then only when it all fits.
 */
object MemoryCore {
    const val DIR = "/data/adb/sovereign/memory"
    const val CONFIG = "$DIR/config"
    const val STOCK = "$DIR/stock"
    const val BOOT_PATH = "/data/adb/service.d/sovereign_memory.sh"
    const val SCRIPT_TAG = "Sovereign Memory Tuning v1"

    /** Percent of the phone's memory; 0 = the phone's own size. */
    val SIZES = listOf(0, 50, 75, 100)
    /** 0 = the phone's own value. */
    val SWAPPINESS = listOf(0, 60, 100, 150)

    data class Config(val size: Int = 0, val swappiness: Int = 0) {
        val stock get() = size == 0 && swappiness == 0
    }

    val BOOT_SCRIPT: String
        get() = "#!/system/bin/sh\n" +
            "# $SCRIPT_TAG - installed by the Sovereign app. Sets the size of the\n" +
            "# compressed memory after every start. Delete this file and $DIR to go back.\n" +
            "[ -f $CONFIG ] || exit 0\n" +
            LateBoot.guard(DIR) + "\n" + """
            |read -r pct swp < $CONFIG
            |case "${'$'}pct${'$'}swp" in ''|*[!0-9]*) exit 0 ;; esac
            |say() { echo "${'$'}1" > ${'$'}D/result; }
            |[ "${'$'}swp" -gt 0 ] && echo "${'$'}swp" > /proc/sys/vm/swappiness
            |[ "${'$'}pct" -gt 0 ] || { say ok; exit 0; }
            |sleep 15
            |Z=/sys/block/zram0
            |line=${'$'}(grep '/zram0[[:space:]]' /proc/swaps)
            |[ -n "${'$'}line" ] && [ -e ${'$'}Z/reset ] || { say none; exit 0; }
            |set -- ${'$'}line
            |dev=${'$'}1; used=${'$'}4
            |ram=${'$'}(sed -n 's/^MemTotal: *\([0-9]*\) kB/\1/p' /proc/meminfo)
            |free=${'$'}(sed -n 's/^MemAvailable: *\([0-9]*\) kB/\1/p' /proc/meminfo)
            |want=${'$'}((ram / 100 * pct * 1024)); want=${'$'}((want / 4096 * 4096))
            |cur=${'$'}(cat ${'$'}Z/disksize)
            |# As good as that already (phones round the size their own way): leave it alone.
            |[ ${'$'}((want / 50 * 49)) -lt "${'$'}cur" ] && [ ${'$'}((want / 50 * 51)) -gt "${'$'}cur" ] && { say ok; exit 0; }
            |# Everything in it has to fit back into normal memory, with room to spare.
            |[ ${'$'}((used + 524288)) -lt "${'$'}free" ] || { say full; exit 0; }
            |alg=${'$'}(sed 's/.*\[//; s/\].*//' ${'$'}Z/comp_algorithm)
            |back=${'$'}(cat ${'$'}Z/backing_dev 2>/dev/null)
            |lim=${'$'}(cat ${'$'}Z/writeback_limit 2>/dev/null)
            |limon=${'$'}(cat ${'$'}Z/writeback_limit_enable 2>/dev/null)
            |swapoff "${'$'}dev" || { say busy; exit 0; }
            |make() {
            |  echo 1 > ${'$'}Z/reset || return 1
            |  echo "${'$'}alg" > ${'$'}Z/comp_algorithm
            |  case "${'$'}back" in /*) echo "${'$'}back" > ${'$'}Z/backing_dev ;; esac
            |  echo "${'$'}1" > ${'$'}Z/disksize || return 1
            |  [ -n "${'$'}lim" ] && echo "${'$'}lim" > ${'$'}Z/writeback_limit
            |  [ -n "${'$'}limon" ] && echo "${'$'}limon" > ${'$'}Z/writeback_limit_enable
            |  mkswap "${'$'}dev" >/dev/null && swapon "${'$'}dev"
            |}
            |if make "${'$'}want" 2>/dev/null; then say ok
            |elif make "${'$'}cur" 2>/dev/null; then say failed
            |else say lost; fi
            |exit 0
            |""".trimMargin() + "\n"

    /** Saves [c]; swappiness counts at once, the size from the next start. */
    fun saveCommand(c: Config): String {
        require(c.size in SIZES && c.swappiness in SWAPPINESS)
        if (c.stock) return resetCommand()
        return "mkdir -p $DIR /data/adb/service.d && chmod 0700 $DIR && " +
            "{ [ -f $STOCK ] || echo \"$(cat /sys/block/zram0/disksize 2>/dev/null) $(cat /proc/sys/vm/swappiness)\" > $STOCK; } && " +
            "echo ${c.size} ${c.swappiness} > $CONFIG && " +
            "echo ${SovBind.b64(BOOT_SCRIPT)} | base64 -d > $BOOT_PATH && chmod 0755 $BOOT_PATH && " +
            (if (c.swappiness > 0) "echo ${c.swappiness} > /proc/sys/vm/swappiness" else STOCK_SWAPPINESS) +
            " && ${LateBoot.resume(DIR)} && echo @@OK"
    }

    private const val STOCK_SWAPPINESS = "sed 's/.* //' $STOCK > /proc/sys/vm/swappiness"

    fun resetCommand(): String =
        "[ -f $STOCK ] && $STOCK_SWAPPINESS; rm -f $BOOT_PATH; rm -rf $DIR; echo @@OK"

    fun statusCommand(): String =
        "echo \"@@DISK $(cat /sys/block/zram0/disksize 2>/dev/null)\"; " +
            "echo \"@@SWAPS $(grep '/zram0[[:space:]]' /proc/swaps)\"; " +
            "echo \"@@SWP $(cat /proc/sys/vm/swappiness)\"; " +
            "echo \"@@RAM $(sed -n 's/^MemTotal: *\\([0-9]*\\) kB/\\1/p' /proc/meminfo)\"; " +
            "echo \"@@STOCK $(cat $STOCK 2>/dev/null)\"; " +
            "echo \"@@CONF $(cat $CONFIG 2>/dev/null)\"; echo \"@@RESULT $(cat $DIR/result 2>/dev/null)\"; " +
            "[ -f $DIR/paused ] && echo @@PAUSED; true"

    /** Sizes in bytes; [size] 0 = the phone has no compressed memory. */
    data class Status(
        val ram: Long, val size: Long, val used: Long, val swappiness: Int,
        val config: Config, val result: String, val paused: Boolean, val stockSize: Long = size,
    ) {
        /** Sizes worth offering: not the one the phone uses by itself. */
        val choices: List<Int>
            get() = SIZES.filter { it == 0 || it == config.size || kotlin.math.abs(stockSize - ram / 100 * it) > ram / 20 }

        /** The chosen size isn't the live one yet. */
        val waiting: Boolean
            get() = config.size > 0 && size > 0 && kotlin.math.abs(size - ram / 100 * config.size) > ram / 50
    }

    fun parseStatus(out: String): Status {
        fun v(k: String) = out.lines().firstOrNull { it.startsWith("@@$k ") }?.removePrefix("@@$k ")?.trim().orEmpty()
        val swaps = v("SWAPS").split(Regex("\\s+"))
        val conf = v("CONF").split(' ').mapNotNull { it.toIntOrNull() }
        val live = if (swaps.size >= 4) v("DISK").toLongOrNull() ?: 0 else 0
        return Status(
            stockSize = v("STOCK").substringBefore(' ').toLongOrNull()?.takeIf { it > 0 } ?: live,
            ram = (v("RAM").toLongOrNull() ?: 0) * 1024,
            size = live,
            used = (swaps.getOrNull(3)?.toLongOrNull() ?: 0) * 1024,
            swappiness = v("SWP").toIntOrNull() ?: -1,
            config = if (conf.size == 2) Config(conf[0], conf[1]) else Config(),
            result = v("RESULT"),
            paused = out.lines().any { it.trim() == "@@PAUSED" },
        )
    }
}

object MemoryTuning {
    enum class Lane { READY, NO_ROOT, NO_BOOT_SCRIPTS }

    data class State(val lane: Lane, val status: MemoryCore.Status)

    suspend fun state(): State = withContext(Dispatchers.IO) {
        val none = MemoryCore.parseStatus("")
        if (!ForeignRoot.isRooted()) return@withContext State(Lane.NO_ROOT, none)
        val runner = ForeignRoot.execute(SovBind.RUNNER_COMMAND)?.output?.trim()?.lines()?.lastOrNull()?.trim()
        if (runner != "yes") return@withContext State(Lane.NO_BOOT_SCRIPTS, none)
        State(Lane.READY, MemoryCore.parseStatus(ForeignRoot.execute(MemoryCore.statusCommand())?.output.orEmpty()))
    }

    suspend fun save(c: MemoryCore.Config): Boolean = withContext(Dispatchers.IO) {
        ForeignRoot.execute(MemoryCore.saveCommand(c))?.output?.trim()?.endsWith("@@OK") == true
    }
}

/** Tweaks tab: compressed memory size and how eagerly it is used. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun MemoryTuningCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val theme = currentTheme()
    var state by remember { mutableStateOf<MemoryTuning.State?>(null) }
    var busy by remember { mutableStateOf(false) }

    suspend fun reload() { state = MemoryTuning.state() }
    LaunchedEffect(Unit) { reload() }

    fun save(c: MemoryCore.Config) {
        if (busy) return
        busy = true
        scope.launch {
            if (!MemoryTuning.save(c)) Toast.makeText(context, context.getString(R.string.auto_mem_failed), Toast.LENGTH_LONG).show()
            reload()
            busy = false
        }
    }

    fun gb(b: Long) = String.format(java.util.Locale.getDefault(), "%.1f GB", b / 1073741824.0)

    InfoCard(tr(R.string.auto_mem_title)) {
        Text(tr(R.string.auto_mem_desc), color = theme.mutedText, fontSize = 13.sp)
        Spacer(modifier = Modifier.height(8.dp))
        val s = state
        when {
            s == null -> Text(tr(R.string.ba_checking), color = theme.mutedText, fontSize = 13.sp)
            s.lane == MemoryTuning.Lane.NO_ROOT -> Text(tr(R.string.auto_root_tool_needs_root), color = theme.mutedText, fontSize = 13.sp)
            s.lane == MemoryTuning.Lane.NO_BOOT_SCRIPTS -> Text(tr(R.string.auto_bscr_needs_engine), color = theme.mutedText, fontSize = 13.sp)
            s.status.size == 0L -> Text(tr(R.string.auto_mem_none), color = theme.mutedText, fontSize = 13.sp)
            else -> {
                val m = s.status
                Text(tr(R.string.auto_mem_now, gb(m.used), gb(m.size), gb(m.ram)), color = theme.bodyText, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                LinearProgressIndicator(
                    progress = { (m.used.toFloat() / m.size).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(6.dp), color = theme.accent,
                )
                val note = when {
                    m.paused -> R.string.auto_mem_paused
                    !m.waiting -> null
                    m.result == "full" -> R.string.auto_mem_was_full
                    m.result == "busy" || m.result == "failed" || m.result == "none" -> R.string.auto_mem_not_allowed
                    else -> R.string.auto_mem_restart
                }
                if (note != null) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(tr(note), color = if (m.paused) Color(0xFFF87171) else theme.bodyText, fontSize = 13.sp)
                    if (m.paused) TextButton(onClick = { save(m.config) }, enabled = !busy) {
                        Text(tr(R.string.auto_mem_resume), color = theme.accent, fontWeight = FontWeight.Bold)
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                Text(tr(R.string.auto_mem_size), color = theme.bodyText, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (p in m.choices) FilterChip(
                        selected = m.config.size == p, enabled = !busy, onClick = { save(m.config.copy(size = p)) },
                        label = { Text(if (p == 0) tr(R.string.auto_mem_own_size, gb(m.stockSize)) else gb(m.ram / 100 * p), color = theme.bodyText, fontSize = 13.sp) },
                    )
                }
                Text(tr(R.string.auto_mem_eager), color = theme.bodyText, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (v in MemoryCore.SWAPPINESS) FilterChip(
                        selected = m.config.swappiness == v, enabled = !busy, onClick = { save(m.config.copy(swappiness = v)) },
                        label = {
                            Text(
                                tr(when (v) { 0 -> R.string.auto_mem_own; 60 -> R.string.auto_mem_low; 100 -> R.string.auto_mem_mid; else -> R.string.auto_mem_high }),
                                color = theme.bodyText, fontSize = 13.sp,
                            )
                        },
                    )
                }
                Text(tr(R.string.auto_mem_note), color = theme.mutedText, fontSize = 12.sp)
            }
        }
        if (busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = theme.accent)
    }
}
