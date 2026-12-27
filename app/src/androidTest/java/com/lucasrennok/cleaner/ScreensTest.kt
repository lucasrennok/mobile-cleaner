package com.lucasrennok.cleaner

import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.view.WindowManager
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.core.content.edit
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.lucasrennok.cleaner.core.docs.Spreadsheet
import com.lucasrennok.cleaner.core.docs.TextDocument
import com.lucasrennok.cleaner.ui.MainViewModel
import com.lucasrennok.cleaner.ui.Route
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/** Usa o app como uma pessoa usaria, com arquivos inventados em uma pasta própria do emulador. */
@RunWith(AndroidJUnit4::class)
class ScreensTest {
    private val app: CleanerApp = ApplicationProvider.getApplicationContext()
    private val compose = createAndroidComposeRule<MainActivity>()
    private val volume get() = app.graph.guard.volumes.first()

    private val setup = object : ExternalResource() {
        override fun before() {
            assumeTrue("O teste cria e apaga arquivos: só roda em emulador.", Build.FINGERPRINT.contains("generic") || Build.HARDWARE in setOf("ranchu", "goldfish"))
            shell("appops set --uid ${app.packageName} MANAGE_EXTERNAL_STORAGE allow")
            File(app.filesDir, "cofre.bin").delete()
            app.getSharedPreferences("vault", Context.MODE_PRIVATE).edit(commit = true) { clear() }
            File(volume, "Teste").deleteRecursively()
            File(volume, ".MobileCleaner").deleteRecursively()
        }
    }

    @get:Rule val rules: RuleChain = RuleChain.outerRule(setup).around(compose)

    private fun shell(command: String) =
        InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command).let { android.os.ParcelFileDescriptor.AutoCloseInputStream(it).readBytes() }

    private fun open(route: Route) = compose.runOnUiThread { ViewModelProvider(compose.activity)[MainViewModel::class.java].open(route) }

    private fun waitFor(text: String) = compose.waitUntil(WAIT) { compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty() }

    private fun tap(text: String) {
        waitFor(text)
        compose.onAllNodesWithText(text).onFirst().performClick()
    }

    @Test fun todasAsTelasAbrem() {
        val expected = mapOf(
            Route.FILES to "Interno", Route.CLEANER to "Veja o que ocupa espaço", Route.SECURITY to "loqueio de tela", Route.VAULT to "Criar o cofre",
            Route.APPS to "Sistema (", Route.RISKY_APPS to "Sinal não é prova", Route.CACHE to "acesso de uso", Route.NETWORK to "Conexão", Route.INTEGRITY to "vigiado", Route.TRASH to "lixeira", Route.LOGS to "Apagar antigos",
            Route.SETTINGS to "Aparência", Route.HOME to "Ferramentas"
        )
        assertEquals(Route.entries.toSet(), expected.keys)
        expected.forEach { (route, text) ->
            open(route)
            waitFor(text)
        }
    }

    @Test fun trocarDeTelaRapidoEGirarNaoDerruba() {
        repeat(3) {
            Route.entries.forEach { route ->
                open(route)
                compose.waitForIdle()
            }
            compose.activityRule.scenario.recreate()
        }
        open(Route.HOME)
        waitFor("Ferramentas")
    }

    @Test fun limparMandaParaALixeiraERestaurarTrazDeVolta() {
        val old = File(volume, "Teste/sobra.tmp").apply { parentFile!!.mkdirs(); writeText("x".repeat(5000)); setLastModified(OLD_WITH_FRACTION) }
        val kept = File(volume, "Teste/foto.jpg").apply { writeText("fica") }
        open(Route.CLEANER)
        tap("Analisar")
        waitFor("Temporários")
        tap("Limpar")
        waitFor("Dá para restaurar")
        assertTrue("Nada sai antes de confirmar", old.exists())
        compose.onNodeWithText("Cancelar").performClick()
        assertTrue(old.exists())
        tap("Limpar")
        waitFor("Dá para restaurar")
        compose.onAllNodesWithText("Mover para a lixeira").onFirst().performClick()
        compose.onAllNodesWithText("Mover para a lixeira")[1].performClick()
        compose.waitUntil(WAIT) { !old.exists() }
        assertTrue(kept.exists())
        open(Route.TRASH)
        waitFor("sobra.tmp")
        compose.onNodeWithContentDescription("Restaurar sobra.tmp").performClick()
        compose.waitUntil(WAIT) { old.exists() }
    }

    private fun openTestFolder() {
        open(Route.FILES)
        waitFor("Interno")
        compose.waitUntil(WAIT) { runCatching { compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Teste")) }.isSuccess }
        tap("Teste")
    }

    @Test fun verUmZipPorDentroEExtrair() {
        val zip = File(volume, "Teste/dados.zip").apply { parentFile!!.mkdirs() }
        ZipOutputStream(zip.outputStream()).use { it.putNextEntry(ZipEntry("pasta/dentro.txt")); it.write("conteúdo secreto".toByteArray()); it.closeEntry() }
        openTestFolder()
        tap("dados.zip")
        tap("pasta")
        tap("dentro.txt")
        waitFor("conteúdo secreto")
        assertFalse("Ver não pode extrair", File(volume, "Teste/dentro.txt").exists())
        tap("Extrair")
        compose.waitUntil(WAIT) { File(volume, "Teste/dentro.txt").exists() }
        compose.onNodeWithContentDescription("Voltar").performClick()
        waitFor("Voltar uma pasta")
        tap("Extrair tudo")
        val extracted = File(volume, "Teste/dados/pasta/dentro.txt")
        compose.waitUntil(WAIT) { extracted.exists() && extracted.readText() == "conteúdo secreto" }
    }

    @Test fun verAImagemAntesDeApagarEVoltar() {
        val photo = File(volume, "Teste/foto.png").apply { parentFile!!.mkdirs() }
        photo.outputStream().use { Bitmap.createBitmap(300, 200, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 90, it) }
        openTestFolder()
        tap("foto.png")
        compose.waitUntil(WAIT) { compose.onAllNodes(hasContentDescription("Imagem aberta")).fetchSemanticsNodes().isNotEmpty() }
        tap("Apagar")
        waitFor("Dá para restaurar")
        compose.onNodeWithText("Cancelar").performClick()
        assertTrue(photo.exists())
        compose.onNodeWithContentDescription("Imagem aberta").assertExists()
        tap("Apagar")
        waitFor("Dá para restaurar")
        compose.onAllNodesWithText("Mover para a lixeira")[1].performClick()
        compose.waitUntil(WAIT) { !photo.exists() }
        waitFor("Pasta vazia")
    }

    @Test fun oPlayerAbreOVideo() {
        val video = File(volume, "Teste/video.mp4").apply { parentFile!!.mkdirs() }
        InstrumentationRegistry.getInstrumentation().context.assets.open("video.mp4").use { input -> video.outputStream().use(input::copyTo) }
        openTestFolder()
        tap("video.mp4")
        waitFor("Abrir com")
        // Se o vídeo não abrisse, a tela trocaria para "Sem visualização".
        Thread.sleep(8_000)
        compose.onAllNodesWithText("Sem visualização").assertCountEquals(0)
        compose.onNodeWithContentDescription("Voltar").performClick()
        waitFor("Interno")
    }

    @Test fun editarUmTextoESalvar() {
        val note = File(volume, "Teste/nota.txt").apply { parentFile!!.mkdirs(); writeText("primeira\r\nsegunda") }
        openTestFolder()
        tap("nota.txt")
        tap("Editar")
        waitForDescription("Texto do arquivo")
        compose.onNodeWithContentDescription("Texto do arquivo").performTextReplacement("primeira\noutra")
        compose.onNodeWithText("Fechar").performClick()
        waitFor("Sair sem salvar?")
        compose.onNodeWithText("Cancelar").performClick()
        assertEquals("Nada muda antes de salvar", "primeira\r\nsegunda", note.readText())
        tap("Salvar")
        compose.waitUntil(WAIT) { note.readText() == "primeira\r\noutra" }
        waitFor("Editar")
        assertEquals("O temporário não pode sobrar", listOf("nota.txt"), note.parentFile!!.list()!!.toList())
    }

    @Test fun editarUmDocxEUmaPlanilha() {
        val folder = File(volume, "Teste").apply { mkdirs() }
        listOf("contrato.docx", "gastos.xlsx").forEach { name ->
            InstrumentationRegistry.getInstrumentation().context.assets.open(name).use { input -> File(folder, name).outputStream().use(input::copyTo) }
        }
        openTestFolder()
        tap("contrato.docx")
        waitFor("Contrato de aluguel")
        tap("Editar")
        waitForDescription("Parágrafo")
        compose.onAllNodes(hasContentDescription("Parágrafo")).onFirst().performTextReplacement("Contrato novo")
        tap("Salvar")
        compose.waitUntil(WAIT) { TextDocument(File(folder, "contrato.docx")).read().first().text == "Contrato novo" }
        waitFor("Editar")
        compose.onNodeWithContentDescription("Voltar").performClick()
        tap("gastos.xlsx")
        waitFor("120,5")
        tap("Editar")
        tap("120,5")
        waitFor("Conteúdo")
        compose.onNodeWithText("Conteúdo").performTextReplacement("99")
        tap("Mudar")
        tap("Salvar")
        compose.waitUntil(WAIT) { Spreadsheet(File(folder, "gastos.xlsx")).read().first().cell(1, 1)?.text == "99" }
    }

    @Test fun asAbasDaRedeAbrem() {
        open(Route.NETWORK)
        waitFor("IP público")
        tap("Ao redor")
        compose.waitUntil(WAIT) { listOf("O Android pede a localização", "Procurar rede", "A localização está desligada", "O Wi-Fi está desligado").any { compose.onAllNodesWithText(it).fetchSemanticsNodes().isNotEmpty() } }
        tap("Salvas")
        waitFor("Ver as redes salvas aqui")
        // Em tela pequena o segundo cartão fica abaixo do que aparece, e a lista só cria o que está visível.
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Ler QR Code de uma imagem"))
    }

    private fun waitForDescription(text: String) = compose.waitUntil(WAIT) { compose.onAllNodes(hasContentDescription(text)).fetchSemanticsNodes().isNotEmpty() }

    @Test fun procurarNoBloqueioDeInternet() {
        open(Route.NETWORK)
        waitFor("Bloqueio")
        compose.onNodeWithText("Bloqueio").performScrollTo().performClick()
        waitFor("Bloqueio de internet")
        compose.waitUntil(WAIT) { runCatching { compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Procurar app")) }.isSuccess }
        compose.onNode(hasText("Procurar app")).performTextInput("zzzz")
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Nenhum app", substring = true))
    }

    @Test fun cofreCriaGuardaETranca() {
        open(Route.VAULT)
        waitFor("Criar o cofre")
        assertTrue(isSecure())
        compose.onNodeWithText("Senha mestra").performTextInput(MASTER)
        compose.onNodeWithText("Repita a senha mestra").performTextInput(MASTER)
        compose.onNodeWithText("Criar cofre").performScrollTo().performClick()
        waitFor("Nenhuma senha ainda")
        tap("Adicionar senha")
        compose.onNodeWithText("Nome").performTextInput("Banco Exemplo")
        compose.onNodeWithText("Senha").performTextInput("segredo-123")
        tap("Salvar")
        waitFor("Banco Exemplo")
        compose.onNodeWithContentDescription("Trancar").performClick()
        waitFor("Cofre trancado")
        compose.onAllNodesWithText("Banco Exemplo").assertCountEquals(0)
        compose.onNodeWithText("Senha mestra").performTextInput("errada errada")
        tap("Abrir")
        waitFor("Senha mestra incorreta")
        open(Route.HOME)
        waitFor("Ferramentas")
        assertFalse(isSecure())
    }

    private fun isSecure() = compose.activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0

    private companion object {
        /** Cinco dias atrás e com fração de segundo, como nos arquivos de verdade. */
        val OLD_WITH_FRACTION = (System.currentTimeMillis() - TimeUnit.DAYS.toMillis(5)) / 1000 * 1000 + 457

        const val WAIT = 60_000L
        const val MASTER = "quatro palavras bem longas"
    }
}
