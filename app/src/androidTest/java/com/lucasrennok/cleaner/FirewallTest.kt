package com.lucasrennok.cleaner

import android.net.VpnService
import android.os.ParcelFileDescriptor
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.lucasrennok.cleaner.core.net.FirewallService
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** O shell do Android faz o papel do app bloqueado: ele tem o próprio pacote e consegue usar o ping. */
@RunWith(AndroidJUnit4::class)
class FirewallTest {
    private val app: CleanerApp = ApplicationProvider.getApplicationContext()

    private fun shell(command: String) = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command)
        .let { ParcelFileDescriptor.AutoCloseInputStream(it).readBytes().decodeToString() }

    private fun shellHasNetwork() = " 1 received" in shell("ping -c 1 -W 5 10.0.2.2")

    private fun block(packages: Set<String>) = runBlocking {
        app.graph.settings.update { it.copy(blockedApps = packages) }
        FirewallService.refresh(app, packages)
        withTimeout(30_000) { FirewallService.active.first { it == packages.isNotEmpty() } }
        Thread.sleep(2_000)
    }

    @After fun release() = block(emptySet())

    @Test fun cortaEDevolveAInternetSoDeQuemFoiMarcado() {
        assumeTrue("Emulador sem rede", shellHasNetwork())
        shell("appops set ${app.packageName} ACTIVATE_VPN allow")
        assertNull("O Android não aceitou a permissão de VPN", VpnService.prepare(app))
        block(setOf("com.android.shell"))
        assertFalse("O app marcado ainda tem internet", shellHasNetwork())
        block(setOf(app.packageName))
        assertTrue("Quem não está marcado perdeu a internet", shellHasNetwork())
        // "Todos" é a lista inteira de uma vez.
        block(app.graph.apps.load().mapTo(HashSet()) { it.packageName } - app.packageName)
        assertFalse("Com todos marcados, ainda há internet", shellHasNetwork())
        block(emptySet())
        assertTrue("A internet não voltou", shellHasNetwork())
    }
}
