package com.lucasrennok.cleaner

import android.app.Application
import android.content.Context
import androidx.test.runner.AndroidJUnitRunner
import com.lucasrennok.cleaner.core.vault.KdfCost

/** App de teste: tudo real, só com o Argon2id no custo mínimo para o emulador não demorar. */
class TestApp : CleanerApp() {
    override val graph by lazy { AppGraph(this, kdfCost = KdfCost(memoryKib = 19 * 1024, iterations = 2)) }
}

class CleanerTestRunner : AndroidJUnitRunner() {
    override fun newApplication(loader: ClassLoader, name: String, context: Context): Application =
        super.newApplication(loader, TestApp::class.java.name, context)
}
