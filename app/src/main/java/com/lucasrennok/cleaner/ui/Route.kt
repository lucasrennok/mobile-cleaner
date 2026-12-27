package com.lucasrennok.cleaner.ui

import androidx.annotation.DrawableRes
import com.lucasrennok.cleaner.R

enum class Route(val id: String, val title: String, val description: String, @param:DrawableRes val icon: Int, val inBar: Boolean) {
    HOME("home", "Início", "", R.drawable.ic_home, true),
    FILES("files", "Arquivos", "Explorar, procurar, extrair e apagar", R.drawable.ic_folder, true),
    CLEANER("cleaner", "Limpeza", "O que ocupa espaço e o que dá para tirar", R.drawable.ic_clean, true),
    SECURITY("security", "Segurança", "Falhas do celular e como resolver", R.drawable.ic_shield, true),
    VAULT("vault", "Cofre", "Senhas e códigos de 6 dígitos", R.drawable.ic_lock, true),
    APPS("apps", "Apps", "Gerais, da Xiaomi e do sistema", R.drawable.ic_apps, false),
    RISKY_APPS("risky", "Apps com sinais de risco", "", R.drawable.ic_warning, false),
    CACHE("cache", "Cache dos apps", "Quanto cada app guarda e como limpar", R.drawable.ic_broom, false),
    NETWORK("network", "Rede", "Wi-Fi, aparelhos e bloqueio de internet", R.drawable.ic_wifi, false),
    INTEGRITY("integrity", "Integridade", "Avisa se um arquivo importante mudar", R.drawable.ic_fingerprint, false),
    TRASH("trash", "Lixeira", "Restaurar ou apagar de vez", R.drawable.ic_trash, false),
    LOGS("logs", "Alertas e erros", "O que o Vigia viu e o que deu errado", R.drawable.ic_bell, false),
    SETTINGS("settings", "Configurações", "Tema, Vigia, lixeira e cofre", R.drawable.ic_settings, false);

    companion object {
        /** A rota pode vir de fora, pelo intent da notificação: o que não for conhecido abre o Início. */
        fun of(id: String?): Route = entries.firstOrNull { it.id == id } ?: HOME
    }
}
