package com.lucasrennok.cleaner.core.files

import java.io.File
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StorageScannerTest {
    @get:Rule val folder = TemporaryFolder()
    private val volume by lazy { folder.newFolder("0") }
    private val now = System.currentTimeMillis()
    private val scanner by lazy { StorageScanner(PathGuard(listOf(volume))) { now } }

    private fun file(path: String, bytes: Int = 10, daysOld: Long = 0, fill: Byte = 1) = File(volume, path).apply {
        parentFile!!.mkdirs()
        writeBytes(ByteArray(bytes) { fill })
        setLastModified(now - TimeUnit.DAYS.toMillis(daysOld))
    }

    private fun StorageReport.names(category: CleanupCategory) = cleanup[category].orEmpty().map { it.name }.toSet()

    @Test fun `separa por categoria e respeita a idade`() {
        file("Download/velho.tmp", daysOld = 3)
        file("Download/novo.tmp")
        file("Download/baixando.crdownload", daysOld = 2)
        file("Download/parado.crdownload", daysOld = 10)
        file("Download/app.apk")
        file("Download/recibo.pdf", daysOld = 100)
        file("Documents/contrato.pdf", daysOld = 1000)
        file("DCIM/.thumbnails/1.jpg")
        file("DCIM/.thumbnails/.database_uuid")
        val report = scanner.scan()
        assertEquals(setOf("velho.tmp", "parado.crdownload"), report.names(CleanupCategory.TEMPORARY))
        assertEquals(setOf("app.apk"), report.names(CleanupCategory.APKS))
        assertEquals(setOf("recibo.pdf"), report.names(CleanupCategory.OLD_DOWNLOADS))
        assertEquals(setOf("1.jpg"), report.names(CleanupCategory.THUMBNAILS))
        assertEquals(9, report.totalFiles)
        assertEquals(90L, report.totalBytes)
    }

    @Test fun `duplicado exige conteudo igual e guarda o mais antigo`() {
        val size = 1_500_000
        file("Pictures/original.bin", size, daysOld = 30)
        file("Pictures/copia.bin", size, daysOld = 1)
        file("Pictures/diferente.bin", size, fill = 2)
        // Mesmo tamanho, mesmo começo e mesmo fim: só o conteúdo do meio muda.
        file("Pictures/quase.bin", size).let { quase ->
            java.io.RandomAccessFile(quase, "rw").use { it.seek(700_000); it.write(9) }
        }
        assertEquals(setOf("copia.bin"), scanner.scan().names(CleanupCategory.DUPLICATES))
    }

    @Test fun `um arquivo nunca aparece em duas categorias`() {
        file("Download/a.apk", 1_500_000, daysOld = 5)
        file("Download/b.apk", 1_500_000)
        val all = scanner.scan().cleanup.values.flatten().map { it.path }
        assertEquals(all.toSet().size, all.size)
    }

    @Test fun `so a pasta vazia de cima entra na lista`() {
        File(volume, "Sobra/a/b/c").mkdirs()
        File(volume, "Mista/vazia").mkdirs()
        file("Mista/cheia/x.txt")
        File(volume, "Music").mkdirs()
        val report = scanner.scan()
        assertEquals(setOf("Sobra", "vazia"), report.names(CleanupCategory.EMPTY_FOLDERS))
    }

    @Test fun `ignora a lixeira e os dados de outros apps`() {
        file(".MobileCleaner/lixeira/x/item/a.tmp", daysOld = 30)
        file("Android/data/com.app/cache/a.tmp", daysOld = 30)
        val report = scanner.scan()
        assertEquals(0, report.totalFiles)
        assertTrue(report.cleanup.isEmpty())
    }

    @Test fun `cancelar para a leitura`() {
        repeat(50) { file("Download/$it.txt") }
        var calls = 0
        val report = scanner.scan({ ++calls < 10 })
        assertTrue(report.totalFiles < 50)
    }

    @Test fun `a busca acha por parte do nome sem mostrar a lixeira`() {
        file("Documents/Contrato Final.pdf")
        file(".MobileCleaner/lixeira/x/item/contrato.pdf")
        val browser = FileBrowser(PathGuard(listOf(volume)))
        assertEquals(listOf("Contrato Final.pdf"), browser.search(volume, "contrato").map { it.name })
        assertTrue(browser.search(volume, "  ").isEmpty())
        val listing = browser.list(volume, SortBy.NAME, showHidden = false)
        assertFalse(listing.entries.any { it.name.startsWith(".") })
        assertNull(listing.note)
    }
}
