package team.sopa.boar.ui.chat

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import team.sopa.boar.ui.t
import team.sopa.boar.ui.theme.Boar

/** After a send while BOAR answers, the round button rests this long before it can stop the answer. */
private const val SEND_REST_MS = 500L

/**
 * The input bar (styles.inputContainer / input / sendBtn / stopBtn), shared by the chat and Designer (adam, Nov 12: "use
 * the same prompt input component for designer"): a round button on the left ([left] draws its icon, [onLeft] opens
 * its sheet: the chat's answer styles, Designer's drawer), the field with [placeholder] and the mic inside it on the
 * right (VoiceInputButton.tsx), and one round button that sends ([sendIcon], [sendLabel]) or stops.
 *
 * [answering]: BOAR is busy (answering, or drawing). [queues]: typing while busy turns the button back into Send (the
 * chat's queue); without it the button stays Stop while busy (Designer draws one picture at a time). [enabled] false
 * (Designer without its model) leaves nothing to send. [highlight] colors the field's border (Deep Research).
 */
@Composable
fun PromptBar(
    text: String, onText: (String) -> Unit, answering: Boolean, onSend: () -> Unit, onStop: () -> Unit, voiceEnabled: Boolean,
    placeholder: String, onLeft: () -> Unit, left: @Composable () -> Unit, leftLabel: String? = null,
    stopping: Boolean = false, highlight: Boolean = false, placeholderColor: Color? = null,
    sendIcon: Int = team.sopa.boar.R.drawable.ic_send, sendLabel: String = t("native.a11y.send"),
    queues: Boolean = true, enabled: Boolean = true,
    /** The open mic (the chat): each pause sends what was said, to the queue while BOAR answers. Null: dictation only. */
    onVoiceSend: ((String) -> Unit)? = null,
) {
    val c = Boar.colors
    Box(Modifier.fillMaxWidth().height(1.dp).background(c.borderDefault))
    // Tight gaps, full-size buttons: the field gets the room, and the round buttons keep a 48 dp tap target.
    Row(Modifier.fillMaxWidth().background(c.bgCardElevated).padding(horizontal = 8.dp, vertical = BAR_PAD), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(Modifier.size(48.dp).clip(CircleShape).background(c.bgInput).border(1.dp, c.borderDefault, CircleShape).clickable(onClickLabel = leftLabel, onClick = onLeft), contentAlignment = Alignment.Center) {
            left()
        }
        // A pill on one line; a rounded box once the question wraps (a pill's ends cut into the text).
        var lines by remember { mutableStateOf(1) }
        // Typing reaches the open mic directly, so it can tell the user's edits from its own words.
        val micEdit = remember { arrayOfNulls<(String) -> Unit>(1) }
        val fieldShape = if (lines > 1) RoundedCornerShape(16.dp) else RoundedCornerShape(50)
        Row(Modifier.weight(1f).clip(fieldShape).background(c.bgInput).border(if (highlight) 1.5.dp else 1.dp, if (highlight) c.frontierBadgeBorder else c.borderDefault, fieldShape)
            .padding(start = 18.dp, end = if (voiceEnabled) 6.dp else 18.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f).padding(vertical = 10.dp)) {
                val style = Boar.type.body.copy(fontSize = 14.sp, color = c.textPrimary)
                if (text.isEmpty()) Text(placeholder, style = style, color = placeholderColor ?: c.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                BasicTextField(text, { onText(it); micEdit[0]?.invoke(it) }, textStyle = style, cursorBrush = SolidColor(c.emerald500), modifier = Modifier.fillMaxWidth(), maxLines = 5,
                    enabled = enabled, onTextLayout = { lines = it.lineCount })
            }
            if (voiceEnabled) MicButton(text, onText, enabled = (!answering || onVoiceSend != null) && enabled, size = 34.dp, onVoiceSend = onVoiceSend, edits = micEdit)
        }
        val canSend = enabled && text.isNotBlank()
        // One round button that follows what the user does (adam, Nov 12): while BOAR answers it's Stop, and Send (to the
        // queue) while something is typed. After a send it ignores taps for half a second, dimmed, so a second tap meant
        // for Send can't land on the Stop it turns back into (the bug of Nov 11).
        val stops = answering && (!canSend || !queues)
        var resting by remember { mutableStateOf(false) }
        LaunchedEffect(resting) { if (resting) { kotlinx.coroutines.delay(SEND_REST_MS); resting = false } }
        val bg = if (stops) c.crimson600 else if (canSend) c.emerald600 else c.borderElevated
        // After Stop, the button pulses until the answer really ends: a library search or a chunk of prompt finishes first.
        val transition = rememberInfiniteTransition(label = "stopping")
        val blink by transition.animateFloat(1f, 0.35f, infiniteRepeatable(tween<Float>(500), RepeatMode.Reverse), label = "pulse")
        val pulse = if (stopping) blink else 1f
        Box(
            Modifier.size(48.dp).alpha(if (resting) 0.45f else if (answering || canSend) pulse else 0.35f).clip(CircleShape).background(bg)
                .clickable(enabled = (answering || canSend) && !resting) { if (stops) onStop() else { onSend(); micEdit[0]?.invoke(""); resting = true } },
            contentAlignment = Alignment.Center,
        ) { if (stops) team.sopa.boar.ui.PackIcon(team.sopa.boar.R.drawable.ic_stop, 18.dp, Color.White, description = t("native.a11y.stop")) else team.sopa.boar.ui.PackIcon(sendIcon, 20.dp, Color.White, description = sendLabel) }
    }
}

/**
 * Dictation: tap to listen (asks for the microphone the first time), tap again to stop; the words go into the input.
 * With [onVoiceSend] (the chat's open mic, adam Dec 3: "keep mic open"), the mic stays on until tapped: at each pause what
 * was said goes ([VoiceStop.readyToSend]: three words or more; fewer wait in the input for the next pause and join it),
 * and silence listens again instead of closing.
 */
@Composable
private fun MicButton(text: String, onText: (String) -> Unit, enabled: Boolean, size: androidx.compose.ui.unit.Dp = 48.dp, onVoiceSend: ((String) -> Unit)? = null,
    edits: Array<((String) -> Unit)?> = arrayOfNulls(1)) {
    val c = Boar.colors
    val ctx = androidx.compose.ui.platform.LocalContext.current
    if (!team.sopa.boar.voice.VoiceInput.available(ctx)) return
    val voice = remember { team.sopa.boar.voice.VoiceInput(ctx) }
    var listening by remember { mutableStateOf(false) }
    val before = remember { mutableStateOf("") }
    val disposed = remember { booleanArrayOf(false) }
    // The permission answer comes later: by then an answer may have started and disabled the mic.
    val enabledNow = androidx.compose.runtime.rememberUpdatedState(enabled)
    val sendNow = androidx.compose.runtime.rememberUpdatedState(onVoiceSend)
    val handler = remember { android.os.Handler(android.os.Looper.getMainLooper()) }
    DisposableEffect(Unit) { onDispose { disposed[0] = true; handler.removeCallbacksAndMessages(null); voice.stop() } }
    // When a word was last heard: a minute of silence closes the open mic.
    val lastHeard = remember { longArrayOf(0L) }
    // A recognized question waits to be sent (its timer may be paused by a partial); only that is ever sent on its own,
    // never a draft typed before the mic opened (CodeRabbit, PR #155).
    val pending = remember { booleanArrayOf(false) }
    // This session gave final words: their timer already runs, and the end of the session leaves it alone.
    val gotResult = remember { booleanArrayOf(false) }
    // One cancellable "listen again" for both the pause and typing, so typing can push back a pending restart.
    val restartRef = remember { arrayOfNulls<Runnable>(1) }
    val setText = androidx.compose.runtime.rememberUpdatedState(onText)
    val textNow = androidx.compose.runtime.rememberUpdatedState(text)
    fun show(s: String) = setText.value(s)
    fun join(said: String) = listOf(before.value, said).filter { it.isNotBlank() }.joinToString(" ")
    // The send waits [VoiceStop.SEND_HOLD_MS] after a pause; words in the meantime pause it and join the question.
    val sendLater = remember { Runnable {
        val all = before.value
        val send = sendNow.value
        pending[0] = false
        // The user sent it with the button, or edited it, while the send waited: their input wins, nothing goes twice.
        if (textNow.value.trim() != all.trim()) { before.value = textNow.value.trimEnd(); return@Runnable }
        if (send != null && !disposed[0] && team.sopa.boar.engine.chat.VoiceStop.readyToSend(all)) { before.value = ""; show(""); send(all) }
    } }
    fun schedule() { handler.removeCallbacks(sendLater); handler.postDelayed(sendLater, team.sopa.boar.engine.chat.VoiceStop.SEND_HOLD_MS); pending[0] = true }
    fun session() {
        gotResult[0] = false
        voice.start(onPartial = { partial ->
            if (partial.isNotBlank()) { handler.removeCallbacks(sendLater); lastHeard[0] = System.currentTimeMillis() }
            show(join(partial))
        }, onResult = { said ->
            // An empty final result is no result: the end of the session handles it (CodeRabbit, PR #155).
            if (said.isBlank()) return@start
            gotResult[0] = true
            lastHeard[0] = System.currentTimeMillis()
            val send = sendNow.value
            // Said alone at a pause: "erase" clears what waits to be sent, "stop" closes the mic (what waits stays).
            when (if (send != null) team.sopa.boar.engine.chat.VoiceStop.command(said) else null) {
                team.sopa.boar.engine.chat.VoiceStop.Command.ERASE -> { handler.removeCallbacks(sendLater); pending[0] = false; before.value = ""; show(""); return@start }
                team.sopa.boar.engine.chat.VoiceStop.Command.STOP -> { handler.removeCallbacks(sendLater); pending[0] = false; show(before.value); listening = false; voice.stop(); return@start }
                null -> {}
            }
            val all = join(said)
            before.value = all; show(all)
            if (send != null && team.sopa.boar.engine.chat.VoiceStop.readyToSend(all)) schedule()
        }, onEnd = { error ->
            val open = sendNow.value != null
            val idle = team.sopa.boar.engine.chat.VoiceStop.idleOff(lastHeard[0], System.currentTimeMillis())
            if (open && listening && !disposed[0] && !idle && team.sopa.boar.engine.chat.VoiceStop.keepListening(error)) {
                // No final words this time (silence, or an empty result after a partial): the partial goes, and a question
                // that was waiting, whose timer that partial paused, waits again.
                if (!gotResult[0]) {
                    show(before.value)
                    if (pending[0]) schedule()
                }
                restartRef[0]?.let { handler.removeCallbacks(it); handler.postDelayed(it, team.sopa.boar.engine.chat.VoiceStop.RELISTEN_DELAY_MS) }
                return@start
            }
            listening = false
            // Stopped on its own: say why (adam, Nov 28: the mic went off without a word).
            team.sopa.boar.engine.chat.VoiceStop.noteKey(error)?.let { key -> team.sopa.boar.ui.Toasts.show(team.sopa.boar.ui.I18n.t(ctx, key, "code" to (error ?: 0))) }
        })
    }
    // The user typed while the mic listens (CodeRabbit, PR #155): their text replaces what waits, its send is off (they
    // send it with the button), and recognition starts over once typing stops, so earlier words aren't repeated.
    val restart = remember { Runnable { if (listening && !disposed[0]) session() } }.also { restartRef[0] = it }
    edits[0] = { typed ->
        if (listening) {
            handler.removeCallbacks(sendLater); handler.removeCallbacks(restart)
            pending[0] = false
            before.value = typed.trimEnd()
            voice.stop()
            handler.postDelayed(restart, team.sopa.boar.engine.chat.VoiceStop.RESTART_AFTER_TYPING_MS)
        }
    }
    fun listen() {
        before.value = text.trimEnd()
        pending[0] = false
        lastHeard[0] = System.currentTimeMillis()
        listening = true
        session()
    }
    val permission = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { granted -> if (granted && !disposed[0] && enabledNow.value) listen() }
    Box(Modifier.size(size).alpha(if (enabled) 1f else 0.35f).clip(CircleShape).background(if (listening) c.crimson600 else c.bgInput)
        .border(1.dp, if (listening) c.crimsonBorder else c.borderDefault, CircleShape)
        .clickable(enabled = enabled) {
            when {
                listening -> { listening = false; pending[0] = false; handler.removeCallbacksAndMessages(null); voice.stop() }
                androidx.core.content.ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED -> listen()
                else -> permission.launch(android.Manifest.permission.RECORD_AUDIO)
            }
        }, contentAlignment = Alignment.Center) {
        if (listening) team.sopa.boar.ui.PackIcon(team.sopa.boar.R.drawable.ic_stop, 18.dp, Color.White, description = t("native.a11y.stopListening")) else team.sopa.boar.ui.PackIcon(team.sopa.boar.R.drawable.ic_mic, 20.dp, c.textHeading, description = t("native.a11y.mic"))
    }
}

/** Above and below the bar's row: 4 dp (it was 8; adam, Nov 13: "some dead margin space there… try to reduce it"). The round buttons keep their 48 dp. */
private val BAR_PAD = 4.dp
