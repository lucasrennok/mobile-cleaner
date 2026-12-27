package com.lucasrennok.cleaner.core.files

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PathGuardTest {
    @get:Rule val folder = TemporaryFolder()
    private val volume by lazy { folder.newFolder("0") }
    private val guard by lazy { PathGuard(listOf(volume)) }

    private fun inside(path: String) = File(volume, path).apply { parentFile!!.mkdirs(); writeText("x") }

    @Test fun `arquivos comuns podem ser apagados`() {
        assertTrue(guard.canRemove(inside("Download/a.zip")))
        assertTrue(guard.canRemove(inside("DCIM/Camera/foto.jpg")))
        assertTrue(guard.canRemove(inside("Android/media/com.whatsapp/video.mp4")))
    }

    @Test fun `a raiz e as pastas padrao nunca saem`() {
        assertFalse(guard.canRemove(volume))
        listOf("DCIM", "Download", "download", "Android", "Pictures").forEach { assertFalse(it, guard.canRemove(File(volume, it).apply { mkdirs() })) }
    }

    @Test fun `dados de outros apps e a lixeira sao reservados`() {
        assertFalse(guard.canRemove(inside("Android/data/com.app/x")))
        assertFalse(guard.canRemove(inside("Android/obb/com.app/x")))
        assertFalse(guard.canRemove(inside("Android/media")))
        assertFalse(guard.canRemove(inside(".MobileCleaner/lixeira/x")))
        assertFalse(guard.canWriteInto(File(volume, ".MobileCleaner")))
    }

    @Test fun `nada fora do armazenamento e aceito`() {
        assertFalse(guard.canRemove(File("/system/build.prop")))
        assertFalse(guard.canRemove(File(volume, "../fora.txt")))
        assertFalse(guard.canRemove(File(volume.path + "0/fora.txt")))
        assertFalse(guard.canWriteInto(File("/data/local/tmp")))
    }

    @Test fun `links que apontam para fora sao recusados`() {
        val outside = folder.newFolder("fora")
        val link = File(volume, "atalho")
        Files.createSymbolicLink(link.toPath(), outside.toPath())
        assertFalse(guard.canRemove(link))
        assertFalse(guard.canRemove(File(link, "arquivo")))
        assertFalse(guard.canWriteInto(link))
    }
}
