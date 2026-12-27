# Room, WorkManager e Compose já trazem as próprias regras.

# Mantém o número das linhas para o texto técnico da tela Alertas e erros continuar útil.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Formatos opcionais do commons-compress que o app não usa.
-dontwarn org.apache.commons.compress.**
-dontwarn org.objectweb.asm.**
-dontwarn com.github.luben.zstd.**
-dontwarn org.brotli.dec.**

# O BouncyCastle cita classes de servidor (LDAP) que não existem no Android. O app usa só o Argon2id.
-dontwarn javax.naming.**

# O Shizuku cria esta classe pelo nome, em outro processo.
-keep class com.lucasrennok.cleaner.core.net.WifiShell { public <init>(); }
