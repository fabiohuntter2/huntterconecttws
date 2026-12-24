package com.fabiohuntter.huntterconnect.studio

import android.content.Context
import android.media.AudioManager
import android.view.KeyEvent
import com.fabiohuntter.huntter.core.Action
import com.fabiohuntter.huntter.core.ObsClient
import com.fabiohuntter.huntter.core.Rule
import com.fabiohuntter.huntter.core.Trigger
import com.fabiohuntter.huntterconnect.data.Store
import com.fabiohuntter.huntterconnect.link.LinkController
import com.fabiohuntter.huntterconnect.link.SourceKind
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Executa "quando isto acontecer, faca aquilo". Funciona enquanto o app estiver aberto ou com o som/Modo Link ativo. */
class Automations(
    private val context: Context,
    private val store: Store,
    private val obs: ObsClient,
    private val link: LinkController,
    private val notify: (String) -> Unit,
) {
    private val _rules = MutableStateFlow(store.rules)
    val rules: StateFlow<List<Rule>> = _rules

    @Synchronized private fun save(new: List<Rule>) { store.rules = new; _rules.value = new }
    fun put(rule: Rule) = save(if (_rules.value.any { it.id == rule.id }) _rules.value.map { if (it.id == rule.id) rule else it } else _rules.value + rule)
    fun remove(id: String) = save(_rules.value.filter { it.id != id })

    fun event(trigger: Trigger, value: String) = _rules.value.filter { it.matches(trigger, value) }.forEach(::run)

    fun run(rule: Rule) {
        val ok = when (rule.action) {
            Action.OBS_SCENE -> obs.setScene(rule.actionValue)
            Action.OBS_STREAM -> obs.toggleStream()
            Action.OBS_RECORD -> obs.toggleRecord()
            Action.OBS_MUTE -> obs.toggleMute(rule.actionValue)
            Action.MEDIA_PLAY_PAUSE -> { if (link.play.value.source == SourceKind.FILES) link.togglePause() else mediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE); true }
            Action.MEDIA_NEXT -> { if (link.play.value.source == SourceKind.FILES) link.next() else mediaKey(KeyEvent.KEYCODE_MEDIA_NEXT); true }
            Action.LINK_VOLUME -> rule.actionValue.toIntOrNull()?.coerceIn(0, 100)?.let { v -> link.outputs.value.filter { it.selected }.forEach { link.setVolume(it.id, v, final = true) } } != null
            Action.LINK_STOP -> { link.stop(); true }
        }
        notify(if (ok) "Automação: ${rule.name}" else "“${rule.name}” não rodou: o OBS não está conectado.")
    }

    private fun mediaKey(code: Int) {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }
}
