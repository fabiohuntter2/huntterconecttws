package com.fabiohuntter.huntter.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Quando a automacao dispara. MANUAL: so pelo botao "Executar". */
enum class Trigger { MANUAL, BLUETOOTH_CONNECTED, BLUETOOTH_DISCONNECTED, MIDI_NOTE }

/** O que ela faz. */
enum class Action { OBS_SCENE, OBS_STREAM, OBS_RECORD, OBS_MUTE, MEDIA_PLAY_PAUSE, MEDIA_NEXT, LINK_VOLUME, LINK_STOP }

data class Rule(
    val id: String,
    val name: String,
    val trigger: Trigger,
    /** Nome do aparelho Bluetooth (vazio = qualquer um) ou numero da nota MIDI. */
    val triggerValue: String,
    val action: Action,
    /** Cena, fonte de audio ou volume, conforme a acao. */
    val actionValue: String,
    val enabled: Boolean = true,
) {
    fun matches(event: Trigger, value: String): Boolean = enabled && trigger == event && when (trigger) {
        Trigger.MANUAL -> false
        Trigger.MIDI_NOTE -> triggerValue == value
        else -> triggerValue.isBlank() || triggerValue.equals(value, ignoreCase = true)
    }

    companion object {
        fun encode(rules: List<Rule>): String = JsonArray(rules.map {
            JsonObject(mapOf(
                "id" to JsonPrimitive(it.id), "name" to JsonPrimitive(it.name),
                "trigger" to JsonPrimitive(it.trigger.name), "triggerValue" to JsonPrimitive(it.triggerValue),
                "action" to JsonPrimitive(it.action.name), "actionValue" to JsonPrimitive(it.actionValue),
                "enabled" to JsonPrimitive(it.enabled),
            ))
        }).toString()

        /** Ignora regras que esta versao nao conhece, em vez de perder a lista toda. */
        fun decode(text: String): List<Rule> = runCatching { Json.parseToJsonElement(text).jsonArray }.getOrNull().orEmpty().mapNotNull { e ->
            runCatching {
                val o = e.jsonObject
                fun s(k: String) = o.getValue(k).jsonPrimitive.content
                Rule(s("id"), s("name"), Trigger.valueOf(s("trigger")), s("triggerValue"), Action.valueOf(s("action")), s("actionValue"), s("enabled").toBoolean())
            }.getOrNull()
        }
    }
}
