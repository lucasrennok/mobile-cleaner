package com.lucasrennok.cleaner.ui

import com.lucasrennok.cleaner.AppGraph
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

class MainViewModel(graph: AppGraph) : BaseViewModel(graph) {
    val messages = graph.messages
    val settings = graph.settings.state

    private val _stack = MutableStateFlow(listOf(Route.HOME))
    val stack: StateFlow<List<Route>> = _stack.asStateFlow()

    /** Abas de baixo recomeçam a pilha; as outras telas abrem por cima e voltam para onde estavam. */
    fun open(route: Route) = _stack.update { stack ->
        when {
            route == stack.last() -> stack
            route == Route.HOME -> listOf(Route.HOME)
            route.inBar -> listOf(Route.HOME, route)
            else -> stack - route + route
        }
    }

    fun back() = _stack.update { if (it.size > 1) it.dropLast(1) else it }
}
