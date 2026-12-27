package com.lucasrennok.cleaner

import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.lucasrennok.cleaner.core.net.SavedNetwork
import com.lucasrennok.cleaner.core.net.WifiShell
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Ponto de entrada para rodar o WifiShell como o Shizuku roda: em um processo do usuário "shell". */
object WifiShellMain {
    @JvmStatic
    fun main(arguments: Array<String>) {
        val shell = WifiShell()
        println(
            when (arguments[0]) {
                "networks" -> shell.networks()
                "password" -> shell.password(arguments[1].toInt()).orEmpty()
                else -> shell.forget(arguments[1].toInt()).toString()
            }
        )
        System.out.flush()
        Runtime.getRuntime().halt(0)
    }
}

@RunWith(AndroidJUnit4::class)
class WifiShellTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    private fun run(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).use { it.readBytes().decodeToString().trim() }

    private fun shell(vararg arguments: String): String {
        val path = "${instrumentation.targetContext.packageCodePath}:${instrumentation.context.packageCodePath}"
        return run("env CLASSPATH=$path app_process /system/bin ${WifiShellMain::class.java.name} ${arguments.joinToString(" ")}")
    }

    private fun networks() = SavedNetwork.parse(shell("networks"))

    @Before fun saveNetwork() {
        assumeTrue(Build.VERSION.SDK_INT >= 30)
        // Criar uma rede pelo shell exige root, que só o emulador tem. Ler e apagar, não: é isso que o app faz.
        assumeTrue("Emulador sem root", "uid=0" in run("su 0 id"))
        run("su 0 cmd wifi connect-network RedeDeTeste wpa2 senha-de-teste")
    }

    @After fun clean() {
        if (Build.VERSION.SDK_INT >= 30) networks().filter { it.name == "RedeDeTeste" }.forEach { shell("forget", "${it.id}") }
    }

    @Test fun listaMostraASenhaEApaga() {
        val saved = networks().firstOrNull { it.name == "RedeDeTeste" }
        assertNotNull(saved)
        assertEquals(listOf("WPA2"), saved!!.security.filter { it != "WPA3" })
        assertEquals("senha-de-teste", SavedNetwork.plainPassword(shell("password", "${saved.id}")))
        assertEquals("true", shell("forget", "${saved.id}"))
        assertFalse(networks().any { it.name == "RedeDeTeste" })
    }
}
