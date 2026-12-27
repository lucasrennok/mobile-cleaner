package com.lucasrennok.cleaner.core.net;

interface IWifiShell {
    /** Número fixo que o Shizuku chama para encerrar o processo. */
    void destroy() = 16777114;

    /** Redes salvas, em JSON e sem as senhas. */
    String networks() = 1;

    /** Senha de uma rede, ou null se ela não tiver. */
    String password(int id) = 2;

    boolean forget(int id) = 3;
}
