package com.lucasrennok.cleaner.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.lucasrennok.cleaner.AppGraph
import com.lucasrennok.cleaner.CleanerApp
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

abstract class BaseViewModel(protected val graph: AppGraph) : ViewModel() {
    protected fun say(message: String) {
        graph.messages.tryEmit(message)
    }

    /** Roda fora da tela. Uma falha de arquivo vira aviso para o usuário e registro na aba Erros. */
    protected fun work(failure: String, onEnd: () -> Unit = {}, block: suspend CoroutineScope.() -> Unit): Job =
        viewModelScope.launch(Dispatchers.IO) {
            try {
                block()
            } catch (error: CancellationException) {
                throw error
            } catch (error: IOException) {
                say(error.message?.takeIf { it.endsWith(".") } ?: failure)
                graph.errors.record(failure, error)
            } catch (error: SecurityException) {
                say("$failure O Android negou o acesso.")
                graph.errors.record(failure, error)
            } finally {
                onEnd()
            }
        }
}

@Composable
inline fun <reified T : ViewModel> appViewModel(crossinline create: (AppGraph) -> T): T {
    val graph = (LocalContext.current.applicationContext as CleanerApp).graph
    return viewModel(factory = viewModelFactory { initializer { create(graph) } })
}
