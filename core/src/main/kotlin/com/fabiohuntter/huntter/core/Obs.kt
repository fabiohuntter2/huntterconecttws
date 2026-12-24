package com.fabiohuntter.huntter.core

import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response as HttpResponse
import okhttp3.WebSocket
import okhttp3.WebSocketListener

data class ObsInput(val name: String, val muted: Boolean)

data class ObsState(
    val connected: Boolean = false,
    val connecting: Boolean = false,
    val error: String? = null,
    val scenes: List<String> = emptyList(),
    val currentScene: String? = null,
    val inputs: List<ObsInput> = emptyList(),
    val streaming: Boolean = false,
    val recording: Boolean = false,
)

/**
 * Controle remoto do OBS Studio pelo protocolo oficial obs-websocket 5.x, que ja vem no OBS 28 ou mais novo
 * (Ferramentas > Configuracoes do servidor WebSocket).
 */
class ObsClient(private val onState: (ObsState) -> Unit) {
    private val http = OkHttpClient.Builder().connectTimeout(5, TimeUnit.SECONDS).pingInterval(10, TimeUnit.SECONDS).build()
    private val ids = AtomicInteger()
    private val waiting = ConcurrentHashMap<String, (JsonObject) -> Unit>()
    private var socket: WebSocket? = null
    @Volatile var state = ObsState(); private set

    @Synchronized private fun update(change: (ObsState) -> ObsState) { state = change(state); onState(state) }

    @Synchronized
    fun connect(host: String, port: Int, password: String) {
        disconnect()
        val url = try { HttpUrl.Builder().scheme("http").host(host.trim()).port(port).build() } catch (_: IllegalArgumentException) {
            update { ObsState(error = "Endereço inválido.") }
            return
        }
        update { ObsState(connecting = true) }
        socket = http.newWebSocket(Request.Builder().url(url).header("Sec-WebSocket-Protocol", "obswebsocket.json").build(), Listener(password))
    }

    @Synchronized
    fun disconnect() {
        val old = socket
        socket = null
        waiting.clear()
        old?.close(1000, null)
        update { ObsState() }
    }

    private inner class Listener(private val password: String) : WebSocketListener() {
        private fun current(ws: WebSocket) = synchronized(this@ObsClient) { ws === socket }

        override fun onMessage(webSocket: WebSocket, text: String) {
            if (!current(webSocket)) return
            try { handle(webSocket, Json.parseToJsonElement(text).jsonObject) } catch (_: Exception) { /* mensagem que nao conhecemos */ }
        }

        private fun handle(ws: WebSocket, message: JsonObject) {
            val d = message["d"]!!.jsonObject
            when (message["op"]!!.jsonPrimitive.int) {
                0 -> { // Hello
                    val auth = d["authentication"] as? JsonObject
                    ws.send(buildJsonObject {
                        put("op", 1)
                        putJsonObject("d") {
                            put("rpcVersion", 1)
                            if (auth != null) put("authentication", authentication(password, auth["salt"]!!.jsonPrimitive.content, auth["challenge"]!!.jsonPrimitive.content))
                        }
                    }.toString())
                }
                2 -> { update { it.copy(connected = true, connecting = false, error = null) }; refresh() }
                5 -> event(d["eventType"]!!.jsonPrimitive.content, d["eventData"] as? JsonObject ?: JsonObject(emptyMap()))
                7 -> {
                    val callback = waiting.remove(d["requestId"]!!.jsonPrimitive.content)
                    val status = d["requestStatus"]!!.jsonObject
                    if (status["result"]!!.jsonPrimitive.boolean) callback?.invoke(d["responseData"] as? JsonObject ?: JsonObject(emptyMap()))
                    else update { it.copy(error = "O OBS recusou ${d["requestType"]!!.jsonPrimitive.content}: ${status["comment"]?.jsonPrimitive?.contentOrNull ?: "erro"}") }
                }
            }
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
            lost(webSocket, if (code == 4009) "Senha do OBS incorreta." else "O OBS encerrou a conexão.")
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: HttpResponse?) =
            lost(webSocket, "Não foi possível falar com o OBS (${t.message ?: "sem resposta"}). Confira o IP, a porta e se o servidor WebSocket está ativado.")

        private fun lost(ws: WebSocket, message: String) = synchronized(this@ObsClient) {
            if (ws === socket) { socket = null; waiting.clear(); update { ObsState(error = message) } }
        }
    }

    private fun event(type: String, d: JsonObject) {
        fun text(key: String) = d[key]?.jsonPrimitive?.contentOrNull
        fun flag(key: String) = d[key]?.jsonPrimitive?.booleanOrNull ?: false
        when (type) {
            "CurrentProgramSceneChanged" -> update { it.copy(currentScene = text("sceneName")) }
            "StreamStateChanged" -> update { it.copy(streaming = flag("outputActive")) }
            "RecordStateChanged" -> update { it.copy(recording = flag("outputActive")) }
            "InputMuteStateChanged" -> update { s -> s.copy(inputs = s.inputs.map { if (it.name == text("inputName")) it.copy(muted = flag("inputMuted")) else it }) }
            "SceneListChanged", "SceneNameChanged", "SceneCollectionList", "CurrentSceneCollectionChanged",
            "InputCreated", "InputRemoved", "InputNameChanged" -> refresh()
        }
    }

    private fun refresh() {
        send("GetSceneList") { r ->
            // O OBS lista de baixo para cima.
            val scenes = r["scenes"]!!.jsonArray.map { it.jsonObject["sceneName"]!!.jsonPrimitive.content }.reversed()
            update { it.copy(scenes = scenes, currentScene = r["currentProgramSceneName"]?.jsonPrimitive?.contentOrNull) }
        }
        send("GetStreamStatus") { r -> update { it.copy(streaming = r["outputActive"]!!.jsonPrimitive.boolean) } }
        send("GetRecordStatus") { r -> update { it.copy(recording = r["outputActive"]!!.jsonPrimitive.boolean) } }
        send("GetInputList") { r ->
            val audio = (r["inputs"] as JsonArray).map { it.jsonObject }
                .filter { i -> AUDIO_KINDS.any { i["inputKind"]?.jsonPrimitive?.contentOrNull.orEmpty().contains(it) } }
                .map { it["inputName"]!!.jsonPrimitive.content }
            update { s -> s.copy(inputs = s.inputs.filter { it.name in audio }) }
            audio.forEach { name ->
                send("GetInputMute", { put("inputName", name) }) { m ->
                    val input = ObsInput(name, m["inputMuted"]!!.jsonPrimitive.boolean)
                    update { s -> s.copy(inputs = (s.inputs.filter { it.name != name } + input).sortedBy { it.name }) }
                }
            }
        }
    }

    private fun send(type: String, data: (JsonObjectBuilder.() -> Unit)? = null, onReply: (JsonObject) -> Unit = {}): Boolean {
        val ws = synchronized(this) { socket } ?: return false
        if (!state.connected) return false
        val id = ids.incrementAndGet().toString()
        waiting[id] = onReply
        return ws.send(buildJsonObject {
            put("op", 6)
            putJsonObject("d") { put("requestType", type); put("requestId", id); if (data != null) putJsonObject("requestData", data) }
        }.toString())
    }

    fun setScene(name: String) = send("SetCurrentProgramScene", { put("sceneName", name) })
    fun toggleStream() = send("ToggleStream")
    fun toggleRecord() = send("ToggleRecord")
    fun toggleMute(input: String) = send("ToggleInputMute", { put("inputName", input) })
    fun clearError() = update { it.copy(error = null) }

    companion object {
        private val AUDIO_KINDS = listOf("wasapi", "pulse", "coreaudio", "alsa", "ffmpeg_source", "vlc", "browser_source", "dshow", "sck_audio")

        /** base64(sha256(base64(sha256(senha + salt)) + challenge)), conforme a especificacao do obs-websocket. */
        fun authentication(password: String, salt: String, challenge: String): String {
            fun hash(text: String) = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(text.toByteArray()))
            return hash(hash(password + salt) + challenge)
        }
    }
}
