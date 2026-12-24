package com.fabiohuntter.huntterconnect

import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.fabiohuntter.huntter.core.Action
import com.fabiohuntter.huntter.core.AudioState
import com.fabiohuntter.huntter.core.Clock
import com.fabiohuntter.huntter.core.DeviceInfo
import com.fabiohuntter.huntter.core.DeviceState
import com.fabiohuntter.huntter.core.Identity
import com.fabiohuntter.huntter.core.MemoryPeerStore
import com.fabiohuntter.huntter.core.NodeClient
import com.fabiohuntter.huntter.core.NodeHandler
import com.fabiohuntter.huntter.core.NodeServer
import com.fabiohuntter.huntter.core.ObsInput
import com.fabiohuntter.huntter.core.ObsState
import com.fabiohuntter.huntter.core.Rule
import com.fabiohuntter.huntter.core.Trigger
import com.fabiohuntter.huntterconnect.data.Store
import com.fabiohuntter.huntterconnect.data.Vault
import com.fabiohuntter.huntterconnect.link.SourceKind
import com.github.takahirom.roborazzi.captureRoboImage
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule as JUnitRule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** O Android Keystore nao existe no computador; aqui basta ida e volta. */
class TestApp : HuntterApp() {
    public override fun vault() = object : Vault {
        override fun encrypt(data: ByteArray): String = Base64.getEncoder().encodeToString(data)
        override fun decrypt(text: String): ByteArray = Base64.getDecoder().decode(text)
    }
}

/** Link de mentira, com o servidor de verdade do :core. */
private class FakeLink : NodeHandler {
    val received = CopyOnWriteArrayList<Long>()
    @Volatile var volumeNow = 90
    @Volatile var code: String? = null
    override fun info() = DeviceInfo(0, 1, 0, 0, 2, "Teste")
    override fun name() = "Galaxy da Sala"
    override fun state() = DeviceState(1, false, false, 0)
    override fun setLed(on: Boolean) {}
    override fun confirmPairing(peerName: String, code: String): Boolean { this.code = code; return true }
    override fun audioStart() {}
    override fun audioStop() {}
    override fun audio(playAtUs: Long, pcm: ByteArray) { received += playAtUs }
    override fun setVolume(percent: Int) { volumeNow = percent }
    override fun setAdvance(ms: Int) {}
    override fun audioState() = AudioState(received.isNotEmpty(), volumeNow, 0, 0, 800, "JBL Flip 6")
}

@RunWith(RobolectricTestRunner::class)
class AppTest {
    @get:JUnitRule val rule = createAndroidComposeRule<MainActivity>()
    private val hub get() = (rule.activity.application as HuntterApp).hub
    private val fake = FakeLink()
    private var server: NodeServer? = null

    @After fun close() { server?.close(); hub.node.stop(); hub.controller.stop() }

    private fun until(what: String, check: () -> Boolean) {
        val limit = System.nanoTime() + 10_000_000_000
        while (!check()) { if (System.nanoTime() > limit) error("tempo esgotado: $what"); Thread.sleep(20); rule.waitForIdle() }
    }
    private fun shot(name: String) = rule.onRoot().captureRoboImage("build/telas/$name.png")

    @Test fun `pareia pela tela, transmite e muda o volume`() {
        server = NodeServer(Identity.generate(), MemoryPeerStore(), fake).also { it.start(0); it.allowPairing() }
        rule.onNodeWithText("Som").performClick()
        rule.onNodeWithText("Não apareceu? Digitar o endereço").performScrollTo().performClick()
        rule.onNode(hasSetTextAction()).performScrollTo().performTextInput("127.0.0.1:${server!!.port}")
        rule.onNodeWithText("Parear").performScrollTo().performClick()
        until("codigo") { hub.controller.prompt.value != null }
        val code = hub.controller.prompt.value!!.code
        until("codigo no link") { fake.code != null }
        assertEquals(fake.code, code)
        rule.onNodeWithText(code.chunked(3).joinToString(" ")).assertIsDisplayed()
        rule.onNode(isDialog()).captureRoboImage("build/telas/pareamento.png")
        rule.onNodeWithText("São iguais").performClick()
        until("link pronto") { hub.controller.outputs.value.any { !it.isLocal && it.online && it.selected } }

        val id = hub.controller.outputs.value.first { !it.isLocal }.id
        hub.controller.select(Store.LOCAL, false)
        hub.controller.playClicks()
        until("audio chegando") { fake.received.size > 20 }
        assertTrue(fake.received.zipWithNext().all { (a, b) -> b - a in 19_000..21_000 })
        hub.controller.setVolume(id, 40, final = true)
        until("volume") { fake.volumeNow == 40 }
        until("caixa") { hub.controller.outputs.value.first { it.id == id }.speaker == "JBL Flip 6" }
        rule.onNodeWithText("Galaxy da Sala").performScrollTo()
        shot("som")
        hub.controller.stop()
        until("parou") { hub.controller.play.value.source == null }
        hub.controller.forget(id)
        until("removido") { hub.controller.outputs.value.size == 1 }
        assertTrue(hub.store.links.all().isEmpty())
    }

    @Test fun `Modo Link aceita outro celular e revoga`() {
        hub.setLinkMode(true)
        assertTrue(hub.node.state.value.toString(), hub.node.state.value.on)
        rule.onNodeWithText("Som").performClick()
        rule.onNodeWithText("Permitir pareamento").performScrollTo().performClick()
        val port = hub.node.state.value.port
        var ok = false
        val client = NodeClient(Identity.generate(), "Celular da Ana")
        val t = thread { val p = client.pair("127.0.0.1", port) { _, _ -> true }; client.open("127.0.0.1", port, p).use { ok = it.ping() } }
        until("pedido") { hub.node.prompt.value != null }
        rule.onNodeWithText("Parear com Celular da Ana?").assertIsDisplayed()
        rule.onNodeWithText("São iguais").performClick()
        until("sessao") { ok }; t.join()
        rule.onNodeWithText("Celular da Ana").performScrollTo().assertIsDisplayed()
        shot("modo-link")
        hub.node.revoke(hub.node.state.value.controllers.single().id)
        assertTrue(hub.store.controllers.all().isEmpty())
        hub.setLinkMode(false)
        assertFalse(hub.node.state.value.on)
    }

    @Test fun `telas abrem com conteudo real`() {
        shot("inicio")
        hub.obsState.value = ObsState(connected = true, scenes = listOf("Câmera", "Tela do PC", "Intervalo"), currentScene = "Câmera", recording = true, inputs = listOf(ObsInput("Microfone", false), ObsInput("Desktop", true)))
        rule.onNodeWithText("Studio").performClick()
        rule.onNodeWithText("Tela do PC").assertIsDisplayed(); shot("studio-obs")
        rule.onNodeWithText("Iniciar live").performClick()
        rule.onNodeWithText("Começar a transmitir ao vivo?").assertIsDisplayed()
        rule.onNodeWithText("Cancelar").performClick()
        hub.obsState.value = ObsState(); rule.waitForIdle(); shot("studio")
        hub.automations.put(Rule("1", "Entrar ao vivo", Trigger.BLUETOOTH_CONNECTED, "JBL Flip 6", Action.OBS_SCENE, "Câmera"))
        rule.onNodeWithText("Automações").performScrollTo().performClick(); shot("automacoes")
        rule.onNodeWithText("Nova automação").performClick()
        shot("automacao-editor")
        rule.onNodeWithText("Cancelar").performScrollTo().performClick()
        rule.onNodeWithText("Aparelhos").performClick(); shot("aparelhos")
        rule.onNodeWithText("Ajustes").performClick(); shot("ajustes")
    }

    @Test fun `desconexao de quem ja estava conectado dispara a automacao uma vez`() {
        val app = rule.activity.application
        shadowOf(app).grantPermissions(android.Manifest.permission.BLUETOOTH_CONNECT, android.Manifest.permission.BLUETOOTH_SCAN)
        val device = app.getSystemService(BluetoothManager::class.java).adapter.getRemoteDevice("00:11:22:33:AA:BB")
        shadowOf(device).setName("JBL Flip 6")
        hub.automations.put(Rule("2", "Baixar", Trigger.BLUETOOTH_DISCONNECTED, "JBL Flip 6", Action.LINK_VOLUME, "33"))
        fun volume() = hub.controller.outputs.value.first { it.isLocal }.volume
        fun disconnect() { app.sendBroadcast(Intent(BluetoothDevice.ACTION_ACL_DISCONNECTED).putExtra(BluetoothDevice.EXTRA_DEVICE, device)); shadowOf(Looper.getMainLooper()).idle() }
        disconnect()
        assertEquals(33, volume())
        hub.controller.setVolume(Store.LOCAL, 80, final = true)
        disconnect() // aviso repetido, sem nova conexao
        assertEquals(80, volume())
    }

    @Test fun `identidade e regras continuam depois de reabrir`() {
        val key = hub.store.identity.publicKey.toList()
        hub.automations.put(Rule("9", "x", Trigger.MANUAL, "", Action.LINK_STOP, ""))
        val again = Store(rule.activity, TestApp().vault())
        assertEquals(key, again.identity.publicKey.toList())
        assertTrue(again.rules.any { it.id == "9" })
    }
}
