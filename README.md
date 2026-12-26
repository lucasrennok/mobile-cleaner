# Mobile Cleaner

Aplicativo Android nativo em **Kotlin** e **Jetpack Compose** voltado para limpeza com confirmação, auditoria de erros, cofre com bloqueio de captura (`FLAG_SECURE`), monitoramento em segundo plano (**VigiaWorker** com deduplicação no Room), exportação via **SAF** (HTML e TXT) e exclusão por retenção (`cutoffMillis`) com migrações **Room** testadas.

## O que baixar / pré-requisitos
1. **Android Studio** com **Android SDK Platform 34+** e **Android SDK Build-Tools**.
2. **JDK 17** (Temurin ou distribuição incluída no Android Studio).
3. **Git** para versionar o código e os schemas JSON do Room.
4. *(Opcional)* **Aparelho Android físico** via USB com depuração ativa ou **emulador com KVM** para `MigrationTest`.

## Onde rodar os testes
- **JVM (`CleanerViewModelTest`):** `./gradlew :app:kspDebugKotlin :app:testDebugUnitTest :app:lintDebug` (ou clique direito no arquivo no Android Studio).
- **Celular físico:** conecte via USB (`adb devices`) e rode `./gradlew :app:installDebug` para testar UI, `FLAG_SECURE`, SAF e `VigiaWorker`.
- **Emulador / CI:** `./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.lucasrennok.cleaner.data.db.MigrationTest` (ou deixe para o job `migration-tests` no GitHub Actions).

## Pendências antes da tag `v*`
1. Gerar e commitar `app/schemas/` (`1.json` e `2.json`) via `:app:kspDebugKotlin`.
2. Configurar os secrets `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `KEY_ALIAS` e `KEY_PASSWORD`.
3. Conferir `signingConfigs` e o caminho do APK no `app/build.gradle.kts`.
