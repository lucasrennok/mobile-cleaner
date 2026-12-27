package com.lucasrennok.cleaner.core.net

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.ParcelFileDescriptor
import com.lucasrennok.cleaner.CleanerApp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Corta a internet dos apps escolhidos sem root. Só o tráfego deles entra em uma VPN que existe apenas dentro
 * do celular e não leva a lugar nenhum. Os outros apps nem passam por aqui, então não há custo de bateria.
 */
class FirewallService : VpnService() {
    private var tunnel: ParcelFileDescriptor? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stop()
            return START_NOT_STICKY
        }
        // Também chega aqui quando o Android liga a "VPN sempre ativa" depois de reiniciar.
        val blocked = (application as CleanerApp).graph.settings.current.blockedApps
        apply(blocked)
        return START_STICKY
    }

    private fun apply(blocked: Set<String>) {
        val builder = Builder().setSession("Bloqueio de internet").setBlocking(false)
            .addAddress("10.111.222.1", 32).addRoute("0.0.0.0", 0)
            .addAddress("fd00:6d63::1", 128).addRoute("::", 0)
        val applied = blocked.count { packageName ->
            try {
                builder.addAllowedApplication(packageName)
                true
            } catch (_: PackageManager.NameNotFoundException) {
                false
            }
        }
        // Sem nenhum app na lista, o Android colocaria o celular inteiro na VPN e cortaria tudo.
        if (applied == 0) return stop()
        val established = builder.establish()
        if (established == null) return stop()
        tunnel?.close()
        tunnel = established
        _active.value = true
    }

    private fun stop() {
        tunnel?.close()
        tunnel = null
        _active.value = false
        stopSelf()
    }

    /** Outra VPN assumiu ou o usuário revogou a permissão. */
    override fun onRevoke() = stop()

    override fun onDestroy() {
        tunnel?.close()
        _active.value = false
        super.onDestroy()
    }

    companion object {
        private const val ACTION_STOP = "com.lucasrennok.cleaner.PARAR_BLOQUEIO"
        private val _active = MutableStateFlow(false)
        val active: StateFlow<Boolean> = _active.asStateFlow()

        fun refresh(context: Context, blocked: Set<String>) {
            val intent = Intent(context, FirewallService::class.java)
            if (blocked.isEmpty()) intent.action = ACTION_STOP
            if (blocked.isNotEmpty() || _active.value) context.startService(intent)
        }
    }
}
