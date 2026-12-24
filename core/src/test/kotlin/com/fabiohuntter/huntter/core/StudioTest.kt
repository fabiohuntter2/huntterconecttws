package com.fabiohuntter.huntter.core

import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Response as HttpResponse
import okhttp3.WebSocket
import okhttp3.WebSocketListener

class StudioTest {
    private val received = LinkedBlockingQueue<String>()

    /** OBS de mentira que segue a especificacao do obs-websocket 5. */
    private fun fakeObs(password: String) = MockWebServer().apply {
        enqueue(MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: HttpResponse) {
                webSocket.send("""{"op":0,"d":{"obsWebSocketVersion":"5.5.0","rpcVersion":1,"authentication":{"challenge":"ch","salt":"sa"}}}""")
            }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(code, reason) }
            override fun onMessage(webSocket: WebSocket, text: String) {
                received += text
                if ("\"op\":1" in text) {
                    if (ObsClient.authentication(password, "sa", "ch") in text) webSocket.send("""{"op":2,"d":{"negotiatedRpcVersion":1}}""")
                    else webSocket.close(4009, "Authentication failed.")
                    return
                }
                val id = Regex("\"requestId\":\"(\\d+)\"").find(text)!!.groupValues[1]
                val type = Regex("\"requestType\":\"(\\w+)\"").find(text)!!.groupValues[1]
                val data = when (type) {
                    "GetSceneList" -> """{"currentProgramSceneName":"Câmera","scenes":[{"sceneName":"Intervalo"},{"sceneName":"Câmera"}]}"""
                    "GetStreamStatus" -> """{"outputActive":false}"""
                    "GetRecordStatus" -> """{"outputActive":true}"""
                    "GetInputList" -> """{"inputs":[{"inputName":"Mic","inputKind":"wasapi_input_capture"},{"inputName":"Imagem","inputKind":"image_source"}]}"""
                    "GetInputMute" -> """{"inputMuted":true}"""
                    else -> "{}"
                }
                webSocket.send("""{"op":7,"d":{"requestType":"$type","requestId":"$id","requestStatus":{"result":true,"code":100},"responseData":$data}}""")
                if (type == "SetCurrentProgramScene") webSocket.send("""{"op":5,"d":{"eventType":"CurrentProgramSceneChanged","eventIntent":4,"eventData":{"sceneName":"Intervalo"}}}""")
            }
        }).build())
        start()
    }

    private fun waitFor(what: String, check: () -> Boolean) {
        repeat(100) { if (check()) return; Thread.sleep(30) }
        error("tempo esgotado: $what")
    }

    @Test fun `OBS autentica, le o estado e troca a cena`() {
        val server = fakeObs("segredo"); val obs = ObsClient {}
        obs.connect("127.0.0.1", server.port, "segredo")
        waitFor("estado") { obs.state.inputs.isNotEmpty() && obs.state.recording }
        assertEquals(listOf("Câmera", "Intervalo"), obs.state.scenes)
        assertEquals(listOf(ObsInput("Mic", true)), obs.state.inputs)
        assertTrue(obs.setScene("Intervalo"))
        waitFor("cena") { obs.state.currentScene == "Intervalo" }
        obs.disconnect(); server.close()
        assertFalse(obs.toggleStream())
    }

    @Test fun `OBS com senha errada explica o motivo`() {
        val server = fakeObs("certa"); val obs = ObsClient {}
        obs.connect("127.0.0.1", server.port, "errada")
        waitFor("erro") { obs.state.error != null }
        assertEquals("Senha do OBS incorreta.", obs.state.error)
        received.poll(1, TimeUnit.SECONDS)
        server.close()
    }

    @Test fun `MIDI com running status, tempo real e SysEx`() {
        val bytes = "903c64f8403c00f07e01f7b0077fc205".hexToBytes()
        assertEquals(
            listOf(MidiMessage.NoteOn(0, 60, 100), MidiMessage.NoteOn(0, 64, 60)), MidiParser().feed(bytes, 0, 6),
        )
        val rest = MidiParser().feed("903c00f07e01f7b0077fc205".hexToBytes())
        assertEquals(listOf(MidiMessage.NoteOff(0, 60), MidiMessage.Control(0, 7, 127), MidiMessage.Program(2, 5)), rest)
        assertEquals("Dó4", MidiMessage.noteName(60))
        assertEquals(listOf<MidiMessage>(MidiMessage.NoteOn(9, 36, 127)), MidiParser().feed(MidiMessage.NoteOn(9, 36, 127).toBytes()))
    }

    @Test fun `automacoes guardam, leem e disparam`() {
        val r = Rule("1", "Live \"noite\"", Trigger.BLUETOOTH_CONNECTED, "JBL", Action.OBS_SCENE, "Câmera")
        assertEquals(listOf(r), Rule.decode(Rule.encode(listOf(r))))
        assertTrue(Rule.decode("lixo").isEmpty())
        assertTrue(r.matches(Trigger.BLUETOOTH_CONNECTED, "jbl")); assertFalse(r.matches(Trigger.BLUETOOTH_CONNECTED, "Sony"))
        assertTrue(r.copy(triggerValue = "").matches(Trigger.BLUETOOTH_CONNECTED, "Sony"))
        assertFalse(r.copy(enabled = false).matches(Trigger.BLUETOOTH_CONNECTED, "JBL"))
    }
}
