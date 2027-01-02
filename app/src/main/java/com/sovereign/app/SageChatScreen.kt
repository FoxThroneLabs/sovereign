package com.sovereign.app

import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

private const val HEALTH_CHECK = "Run a full health check on my phone using your live snapshot: battery, storage, memory, uptime, and anything that needs my attention. Use the real numbers."

/**
 * Chat with Sage, full screen: past chats, a new chat, and the typing box above the
 * keyboard. [scope] outlives this screen, so an answer still arrives (and is saved)
 * when it is closed while Sage is thinking.
 */
@Composable
internal fun SageChatScreen(scope: CoroutineScope, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val theme = currentTheme()
    var chatId by remember { mutableStateOf(SageChats.openId(context)) }
    var turns by remember { mutableStateOf(SageChats.openTurns(context)) }
    // The question being answered, or one whose answer was not saved (an error).
    var asked by remember { mutableStateOf<String?>(null) }
    var unsaved by remember { mutableStateOf<String?>(null) }
    var thinking by remember { mutableStateOf(false) }
    var typed by rememberSaveable { mutableStateOf("") }
    var showChats by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<SageChat?>(null) }
    var showMemory by remember { mutableStateOf(false) }
    var facts by remember { mutableStateOf(SageMemory.all(context)) }
    var newFact by rememberSaveable { mutableStateOf("") }
    var editingFact by remember { mutableStateOf<SageFact?>(null) }
    var clearingMemory by remember { mutableStateOf(false) }
    var learns by remember { mutableStateOf(SageMemory.learns(context)) }

    fun reload() {
        chatId = SageChats.openId(context)
        turns = SageChats.openTurns(context)
    }
    fun clean() { asked = null; unsaved = null; showChats = false; showMemory = false; reload() }
    fun ask(prompt: String) {
        asked = prompt
        unsaved = null
        thinking = true
        scope.launch {
            val answer = SageAI.askSage(context, prompt)
            reload()
            if (turns.lastOrNull()?.text == answer) asked = null else unsaved = answer
            thinking = false
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        BackHandler { if (showMemory) showMemory = false else if (showChats) showChats = false else onDismiss() }
        val back = theme.backgroundFill?.let { SolidColor(it) }
            ?: if (theme.backgroundGradientColors.size > 1) Brush.verticalGradient(theme.backgroundGradientColors) else SolidColor(Color(0xFF101014))
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(back)
                .windowInsetsPadding(WindowInsets.safeDrawing.union(WindowInsets.ime))
                .padding(horizontal = 12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                val closeText = tr(R.string.close)
                TextButton(
                    onClick = { if (showMemory) showMemory = false else if (showChats) showChats = false else onDismiss() },
                    modifier = Modifier.semantics { contentDescription = closeText }
                ) { Text("←", color = theme.accent, fontSize = 24.sp) }
                Text(
                    if (showChats) tr(R.string.auto_sage_chats) else if (showMemory) tr(R.string.auto_sage_what_sage_remembers) else tr(R.string.sage_ai_assistant),
                    color = theme.headingText, fontSize = 18.sp, fontWeight = FontWeight.Bold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
                )
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 8.dp)
            ) {
                @Composable
                fun chip(text: String, on: Boolean, click: () -> Unit) = Text(
                    text, color = if (on) theme.accent else theme.mutedText.copy(alpha = 0.5f), fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clip(RoundedCornerShape(18.dp)).background(theme.cardFill)
                        .clickable(enabled = on, onClick = click).padding(horizontal = 14.dp, vertical = 9.dp)
                )
                chip("＋ " + tr(R.string.auto_sage_new_chat), !thinking && (turns.isNotEmpty() || unsaved != null || showChats || showMemory)) {
                    SageChats.startNew(context); clean()
                }
                if (!showChats && !showMemory) {
                    chip("🕘 " + tr(R.string.auto_sage_chats), !thinking) { showChats = true }
                    chip("🧠 " + tr(R.string.auto_sage_memory), !thinking) { facts = SageMemory.all(context); showMemory = true }
                    chip(tr(R.string.diagnose), !thinking) { ask(HEALTH_CHECK) }
                    chip(tr(R.string.forget), !thinking && turns.isNotEmpty()) {
                        deleting = SageChats.all(context).firstOrNull { it.id == chatId }
                    }
                }
            }

            if (showChats) {
                val chats = remember(chatId, turns, deleting) { SageChats.all(context) }
                if (chats.isEmpty()) Text(tr(R.string.auto_sage_no_chats), color = theme.mutedText, fontSize = 14.sp, modifier = Modifier.padding(12.dp))
                LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(chats, key = { it.id }) { chat ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                                .background(if (chat.id == chatId) theme.accent.copy(alpha = 0.22f) else theme.cardFill)
                                .clickable { SageChats.open(context, chat.id); clean() }
                                .padding(start = 14.dp, top = 6.dp, bottom = 6.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(SageChatsCore.title(chat), color = theme.bodyText, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(
                                    DateUtils.getRelativeTimeSpanString(chat.updatedMs, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString(),
                                    color = theme.mutedText, fontSize = 12.sp
                                )
                            }
                            val deleteText = tr(R.string.auto_sage_delete_chat)
                            TextButton(onClick = { deleting = chat }, modifier = Modifier.semantics { contentDescription = deleteText }) {
                                Text("🗑", fontSize = 18.sp)
                            }
                        }
                    }
                }
            } else if (showMemory) {
                Text(tr(R.string.auto_sage_memory_privacy), color = theme.mutedText, fontSize = 13.sp, modifier = Modifier.padding(bottom = 8.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
                        .toggleable(learns, role = Role.Switch) { learns = it; SageMemory.setLearns(context, it) }
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(tr(R.string.auto_sage_learn), color = theme.bodyText, fontSize = 15.sp)
                        Text(tr(R.string.auto_sage_learn_desc), color = theme.mutedText, fontSize = 13.sp)
                    }
                    Switch(checked = learns, onCheckedChange = null, colors = SwitchDefaults.colors(checkedTrackColor = theme.accent))
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                    OutlinedTextField(
                        value = newFact,
                        onValueChange = { newFact = it },
                        placeholder = { Text(tr(R.string.auto_sage_memory_hint), color = theme.mutedText) },
                        maxLines = 3,
                        shape = RoundedCornerShape(22.dp),
                        modifier = Modifier.weight(1f),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = theme.accent, unfocusedBorderColor = theme.mutedText,
                            focusedTextColor = theme.bodyText, unfocusedTextColor = theme.bodyText
                        )
                    )
                    val addReady = newFact.isNotBlank()
                    TextButton(enabled = addReady, onClick = {
                        SageMemory.remember(context, newFact); newFact = ""; facts = SageMemory.all(context)
                    }) {
                        Text(tr(R.string.auto_sage_add), color = if (addReady) theme.accent else theme.mutedText, fontWeight = FontWeight.Bold)
                    }
                }
                if (facts.isEmpty()) {
                    Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Text(tr(R.string.auto_sage_no_memories), color = theme.mutedText, fontSize = 15.sp, textAlign = TextAlign.Center)
                    }
                } else {
                    LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(facts, key = { it.id }) { fact ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                                    .background(theme.cardFill)
                                    .clickable { editingFact = fact }
                                    .padding(horizontal = 14.dp, vertical = 10.dp)
                            ) {
                                Text(fact.text, color = theme.bodyText, fontSize = 15.sp, modifier = Modifier.weight(1f))
                                Text("✏️", fontSize = 15.sp, modifier = Modifier.padding(start = 8.dp))
                            }
                        }
                    }
                }
                TextButton(onClick = { clearingMemory = true }, enabled = facts.isNotEmpty()) {
                    Text(tr(R.string.auto_sage_forget_everything), color = if (facts.isNotEmpty()) Color(0xFFEF4444) else theme.mutedText, fontSize = 14.sp)
                }
            } else {
                val shown = turns + listOfNotNull(
                    asked?.let { SageAI.Turn("user", it) }, unsaved?.let { SageAI.Turn("sage", it) },
                    if (thinking) SageAI.Turn("thinking", tr(R.string.thinking)) else null
                )
                val list = rememberLazyListState()
                val keyboard = WindowInsets.ime.getBottom(LocalDensity.current)
                // Open on the newest message and stay there as messages and the keyboard come and go.
                LaunchedEffect(chatId, shown.size, shown.lastOrNull(), keyboard) {
                    if (shown.isNotEmpty()) list.scrollToItem(shown.size - 1)
                }
                if (shown.isEmpty()) {
                    Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Image(
                                painter = painterResource(R.drawable.sage_main),
                                contentDescription = null,
                                contentScale = ContentScale.Fit,
                                // Smaller when the keyboard leaves little room.
                                modifier = Modifier.weight(1f, fill = false).heightIn(max = 240.dp)
                            )
                            Spacer(Modifier.height(12.dp))
                            Text(tr(R.string.auto_sage_empty), color = theme.mutedText, fontSize = 16.sp, textAlign = TextAlign.Center)
                        }
                    }
                } else BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    // Smaller, and without his name, while the keyboard is up. Messages pass out of sight behind him.
                    val small = maxHeight < 420.dp
                    val sage by animateDpAsState(if (small) 88.dp else 116.dp, label = "sage size")
                    val top = sage + if (small) 24.dp else 34.dp
                    LazyColumn(
                        state = list, contentPadding = PaddingValues(top = top), verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
                            drawContent()
                            drawRect(
                                Brush.verticalGradient(listOf(Color.Transparent, Color.Black), startY = (sage * 0.85f).toPx(), endY = top.toPx()),
                                size = Size(size.width, top.toPx()), blendMode = BlendMode.DstIn
                            )
                        }
                    ) {
                        items(shown.size) { i ->
                            val turn = shown[i]
                            val mine = turn.role == "user"
                            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = if (mine) Alignment.CenterEnd else Alignment.CenterStart) {
                                Text(
                                    turn.text,
                                    color = if (turn.role == "thinking") theme.accent else theme.bodyText, fontSize = 15.sp, lineHeight = 21.sp,
                                    modifier = Modifier
                                        .widthIn(max = 320.dp)
                                        .background(
                                            if (mine) theme.accent.copy(alpha = 0.25f) else theme.cardFill,
                                            RoundedCornerShape(16.dp, 16.dp, if (mine) 4.dp else 16.dp, if (mine) 16.dp else 4.dp)
                                        )
                                        .padding(horizontal = 14.dp, vertical = 10.dp)
                                )
                            }
                        }
                    }
                    // His face follows what the user said last (see SageFace.kt).
                    val face = if (thinking) SageFace.THINKING else sageFaceFor(shown.lastOrNull { it.role == "user" }?.text.orEmpty())
                    LivingSage(face, thinking, sage, named = !small, Modifier.align(Alignment.TopCenter).padding(top = 10.dp))
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                    OutlinedTextField(
                        value = typed,
                        onValueChange = { typed = it },
                        placeholder = { Text(tr(R.string.ask_sage_anything), color = theme.mutedText) },
                        maxLines = 5,
                        shape = RoundedCornerShape(22.dp),
                        modifier = Modifier.weight(1f),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = theme.accent, unfocusedBorderColor = theme.mutedText,
                            focusedTextColor = theme.bodyText, unfocusedTextColor = theme.bodyText
                        )
                    )
                    val ready = !thinking && typed.isNotBlank()
                    TextButton(enabled = ready, onClick = { val q = typed.trim(); typed = ""; ask(q) }) {
                        Text(tr(R.string.send), color = if (ready) theme.accent else theme.mutedText, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        deleting?.let { chat ->
            AlertDialog(
                onDismissRequest = { deleting = null },
                containerColor = Color(0xFF1A1A24),
                title = { Text(tr(R.string.auto_sage_delete_chat), color = Color.White, fontSize = 17.sp) },
                text = { Text(SageChatsCore.title(chat), color = Color(0xFFC8C8D0)) },
                confirmButton = {
                    TextButton(onClick = {
                        val inList = showChats
                        SageChats.delete(context, chat.id)
                        deleting = null
                        clean()
                        showChats = inList
                    }) { Text(tr(R.string.files_act_delete), color = Color(0xFFEF4444), fontWeight = FontWeight.Bold) }
                },
                dismissButton = { TextButton(onClick = { deleting = null }) { Text(tr(R.string.cancel), color = Color.Gray) } }
            )
        }

        editingFact?.let { fact ->
            var draft by remember(fact.id) { mutableStateOf(fact.text) }
            AlertDialog(
                onDismissRequest = { editingFact = null },
                containerColor = Color(0xFF1A1A24),
                title = { Text(tr(R.string.auto_sage_edit_memory), color = Color.White, fontSize = 17.sp) },
                text = {
                    OutlinedTextField(
                        value = draft,
                        onValueChange = { draft = it },
                        maxLines = 4,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = theme.accent, unfocusedBorderColor = Color.Gray,
                            focusedTextColor = Color.White, unfocusedTextColor = Color.White
                        )
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        if (draft.isNotBlank()) SageMemory.replace(context, fact.id, draft)
                        editingFact = null
                        facts = SageMemory.all(context)
                    }) { Text(tr(R.string.auto_sage_save), color = theme.accent, fontWeight = FontWeight.Bold) }
                },
                dismissButton = {
                    Row {
                        TextButton(onClick = {
                            SageMemory.forget(context, fact.id)
                            editingFact = null
                            facts = SageMemory.all(context)
                        }) { Text(tr(R.string.files_act_delete), color = Color(0xFFEF4444), fontWeight = FontWeight.Bold) }
                        TextButton(onClick = { editingFact = null }) { Text(tr(R.string.cancel), color = Color.Gray) }
                    }
                }
            )
        }

        if (clearingMemory) {
            AlertDialog(
                onDismissRequest = { clearingMemory = false },
                containerColor = Color(0xFF1A1A24),
                title = { Text(tr(R.string.auto_sage_forget_everything), color = Color.White, fontSize = 17.sp) },
                text = { Text(tr(R.string.auto_sage_forget_everything_confirm), color = Color(0xFFC8C8D0)) },
                confirmButton = {
                    TextButton(onClick = {
                        SageMemory.clear(context)
                        clearingMemory = false
                        facts = SageMemory.all(context)
                    }) { Text(tr(R.string.files_act_delete), color = Color(0xFFEF4444), fontWeight = FontWeight.Bold) }
                },
                dismissButton = { TextButton(onClick = { clearingMemory = false }) { Text(tr(R.string.cancel), color = Color.Gray) } }
            )
        }
    }
}
