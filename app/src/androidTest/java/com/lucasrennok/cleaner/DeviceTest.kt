package com.lucasrennok.cleaner

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.lucasrennok.cleaner.core.apps.AppGroup
import com.lucasrennok.cleaner.core.apps.RiskLevel
import com.lucasrennok.cleaner.core.net.NetworkReader
import com.lucasrennok.cleaner.core.security.DeviceAudit
import com.lucasrennok.cleaner.core.security.DeviceFactsReader
import com.lucasrennok.cleaner.core.vault.InvalidVaultFileException
import com.lucasrennok.cleaner.core.vault.KdfCost
import com.lucasrennok.cleaner.core.vault.KeystoreDeviceKey
import com.lucasrennok.cleaner.core.vault.PasswordItem
import com.lucasrennok.cleaner.core.vault.QrImage
import com.lucasrennok.cleaner.core.vault.VaultRepository
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** O que só existe em um Android de verdade: Keystore, PackageManager, configurações do sistema. */
@RunWith(AndroidJUnit4::class)
class DeviceTest {
    private val app: CleanerApp = ApplicationProvider.getApplicationContext()

    @Test fun cofreComAChaveDoAparelho() {
        val directory = File(app.cacheDir, "cofre").apply { deleteRecursively(); mkdirs() }
        val preferences = app.getSharedPreferences("cofre-teste", Context.MODE_PRIVATE)
        fun open() = VaultRepository(directory, preferences, KeystoreDeviceKey(), cost = KdfCost(19 * 1024, 2))
        val vault = open()
        vault.create("uma senha longa".toCharArray())
        vault.update { it.copy(passwords = listOf(PasswordItem("Banco", password = "123"))) }
        val again = open()
        again.unlock("uma senha longa".toCharArray())
        assertEquals("123", again.data.passwords.single().password)
        val file = File(directory, "cofre.bin")
        file.writeBytes(file.readBytes().also { it[20] = (it[20] + 1).toByte() })
        assertThrows(InvalidVaultFileException::class.java) { open().unlock("uma senha longa".toCharArray()) }
    }

    @Test fun listaSeparaEAnalisaOsApps() {
        val apps = app.graph.apps.load()
        assertTrue(apps.any { it.group == AppGroup.SYSTEM && it.packageName == "android" })
        assertTrue(apps.filter { it.isSystem }.all { it.risk.level == RiskLevel.LOW })
        assertTrue(apps.all { it.label.isNotEmpty() })
        assertTrue(apps.single { it.packageName == app.packageName }.sizeBytes > 0)
    }

    @Test fun analisaUmApkSolto() {
        val copy = File(app.cacheDir, "proprio.apk")
        File(app.applicationInfo.sourceDir).copyTo(copy, overwrite = true)
        val report = app.graph.apks.inspect(copy)
        assertNotNull(report)
        assertEquals(app.packageName, report!!.packageName)
        assertEquals(BuildConfig.VERSION_NAME, report.installedVersion)
        assertTrue(report.signers.isNotEmpty())
        assertTrue(report.risk.reasons.none { "assinatura é diferente" in it })
        copy.writeText("não sou um apk")
        assertNull(app.graph.apks.inspect(copy))
    }

    @Test fun leAsConfiguracoesDeSegurancaEARede() {
        val findings = DeviceAudit.evaluate(DeviceFactsReader(app).read(app.graph.apps.load(), emptySet()), LocalDate.now())
        assertTrue(findings.any { it.id == "bloqueio" } && findings.any { it.id == "patch" })
        // O emulador roda com a depuração ligada.
        assertTrue(findings.any { it.id == "depuracao" })
        NetworkReader(app).summary()
        NetworkReader(app).usbDevices()
    }

    @Test fun oProprioAppNaoSeAcusa() {
        val own = app.graph.apps.load().single { it.packageName == app.packageName }
        assertEquals(RiskLevel.LOW, own.risk.level)
        assertEquals(RiskLevel.LOW, app.graph.apks.inspect(File(app.applicationInfo.sourceDir))!!.risk.level)
    }

    @Test fun geraMiniaturas() = runBlocking {
        val previews = app.graph.previews
        val image = File(app.cacheDir, "foto.png").apply { outputStream().use { Bitmap.createBitmap(2000, 1000, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 90, it) } }
        val small = previews.load(image.path, 1)!!
        assertEquals(160, small.width)
        assertEquals(80, small.height)
        val apk = File(app.cacheDir, "icone.apk").also { File(app.applicationInfo.sourceDir).copyTo(it, overwrite = true) }
        assertNotNull(previews.load(apk.path, 1))
        val broken = File(app.cacheDir, "quebrada.jpg").apply { writeText("não sou imagem") }
        assertNull(previews.load(broken.path, 1))
        val video = File(app.cacheDir, "video.mp4").also { copy -> InstrumentationRegistry.getInstrumentation().context.assets.open("video.mp4").use { copy.outputStream().use(it::copyTo) } }
        assertNotNull(previews.load(video.path, 1))
    }

    @Test fun leQrCodeDeUmaImagem() {
        val text = "otpauth://totp/Site:ana?secret=JBSWY3DPEHPK3PXP"
        val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 400, 400)
        val bitmap = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888)
        for (x in 0 until 400) for (y in 0 until 400) bitmap.setPixel(x, y, if (matrix[x, y]) Color.BLACK else Color.WHITE)
        assertEquals(text, QrImage.read(bitmap))
        assertNull(QrImage.read(Bitmap.createBitmap(50, 50, Bitmap.Config.ARGB_8888)))
    }
}
