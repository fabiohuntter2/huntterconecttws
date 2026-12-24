package com.fabiohuntter.huntterconnect

import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.fabiohuntter.huntter.core.AudioFanout
import com.fabiohuntter.huntter.core.Clock
import com.fabiohuntter.huntter.core.Identity
import com.fabiohuntter.huntter.core.NodeClient
import com.fabiohuntter.huntter.core.Pcm
import com.fabiohuntter.huntter.core.RemoteTarget
import com.fabiohuntter.huntterconnect.data.KeystoreVault
import com.fabiohuntter.huntterconnect.data.Store
import kotlin.concurrent.thread
import kotlin.math.abs
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Usa o que so existe num Android de verdade: Keystore, servico em primeiro plano e saida de audio. */
@RunWith(AndroidJUnit4::class)
class RealAndroidTest {
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as HuntterApp

    private fun until(what: String, check: () -> Boolean) {
        val limit = System.nanoTime() + 20_000_000_000
        while (!check()) { if (System.nanoTime() > limit) error("tempo esgotado: $what"); Thread.sleep(50) }
    }

    @Test fun identidadeCifradaPeloKeystore() {
        val secret = byteArrayOf(1, 2, 3)
        assertArrayEquals(secret, KeystoreVault().run { decrypt(encrypt(secret)) })
        assertArrayEquals(app.hub.store.identity.publicKey, Store(app, KeystoreVault()).identity.publicKey)
    }

    @Test fun modoLinkTocaDeVerdadeESincronizado() {
        ActivityScenario.launch(MainActivity::class.java).use { screen ->
            val hub = app.hub
            screen.onActivity { hub.setLinkMode(true) }
            hub.node.allowPairing()
            val client = NodeClient(Identity.generate(), "Teste")
            val port = hub.node.state.value.port
            thread { until("pedido") { hub.node.prompt.value != null }; hub.node.prompt.value!!.reply(true) }
            val peer = client.pair("127.0.0.1", port) { _, _ -> true }
            val fanout = AudioFanout(Clock.SYSTEM).apply { setTargets(listOf(RemoteTarget(Clock.SYSTEM) { client.open("127.0.0.1", port, peer) })) }
            for (i in 0 until 400L) fanout.push(Pcm.clickBlock(i), live = false) // 8 s
            val s = hub.node.audioState()
            println("HUNTTER estado do som: $s")
            assertTrue("$s", s.playing)
            assertTrue("fora de sincronia: $s", abs(s.syncErrorUs) < 20_000)
            // Com a tela fechada o som precisa continuar.
            screen.moveToState(Lifecycle.State.CREATED)
            for (i in 0 until 100L) fanout.push(Pcm.clickBlock(i), live = false)
            assertTrue(hub.node.audioState().playing)
            fanout.close()
            until("parou") { !hub.node.audioState().playing }
            screen.moveToState(Lifecycle.State.RESUMED)
            screen.onActivity { hub.setLinkMode(false) }
            assertEquals(false, hub.node.state.value.on)
        }
    }
}
