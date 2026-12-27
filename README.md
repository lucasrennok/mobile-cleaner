# Mobile Cleaner

App de Android para o dia a dia: explora, abre e edita os arquivos, mostra o que ocupa espaço, limpa com lixeira, analisa APKs e falhas de segurança, bloqueia a internet de apps e guarda senhas e códigos de 6 dígitos. Nada é apagado sem você escolher e confirmar. Não precisa de root.

É a versão de celular do [PC Cleaner](https://github.com/lucasrennok/pc-cleaner). Feito em Kotlin com Jetpack Compose, do Android 9 em diante.

| Início | Limpeza | Segurança | Tema claro |
| --- | --- | --- | --- |
| ![Tela inicial](docs/inicio.png) | ![Limpeza com itens marcados](docs/limpeza.png) | ![Falhas encontradas e como resolver](docs/seguranca.png) | ![Configurações no tema claro](docs/claro.png) |

As imagens são de um emulador, com arquivos inventados.

## O que faz

- **Arquivos:** navega, procura, copia, move, renomeia, compartilha e apaga. Abre e extrai zip (com senha também), 7z, tar, gz, bz2 e xz, e cria zip. Compara o código de um download com o do site. Mostra a miniatura de fotos, vídeos e apps. O lugar **Sistema** mostra a raiz do Android, só para leitura.
- **Abrir:** foto com zoom, vídeo, áudio, PDF, texto, zip por dentro (sem extrair), Word, Excel, PowerPoint e LibreOffice. Veja, volte para onde estava e decida se apaga. Também envia para qualquer app, como Drive, Gmail e WhatsApp.
- **Editar:** textos (`txt`, `md`, `csv`, `json`, código), `docx`, `pptx`, `odt`, `odp` e células de `xlsx`. **Salvar** grava por cima; **Salvar como** cria outro arquivo.
- **APKs:** ao tocar em um instalador, mostra versão, permissões perigosas, se a assinatura bate com a do app instalado e o nível de risco, com o motivo.
- **Limpeza:** cache dos apps, temporários, miniaturas, pastas vazias, instaladores, downloads antigos, duplicados e arquivos pesados. A aba **Espaço** separa por tipo e por pasta.
- **Lixeira:** restaura no lugar de origem sem passar por cima de nada. Também dá para apagar de vez ou sobrescrever antes de apagar.
- **Apps:** separa gerais, da Xiaomi e do sistema, com tamanho, último uso e risco. Desinstala os gerais. Para os do sistema, mostra o comando ADB, menos nos que podem impedir o celular de ligar.
- **Segurança:** bloqueio de tela, depuração USB, criptografia, correções atrasadas, sinais de root, apps que leem a tela ou as notificações, certificados instalados à mão e Wi-Fi. Cada problema vem com a solução e o atalho para a configuração.
- **Rede:**
  - **Conexão:** dados da rede, IP público com operadora e região, aparelhos conectados e os detalhes de cada um.
  - **Ao redor:** todas as redes Wi-Fi por perto, com sinal, proteção, BSSID, canal, WPS e os dados que o roteador anuncia. Busca por nome, ordena por distância ou nome e conecta.
  - **Salvas:** redes guardadas no celular, com a senha e a opção de apagar. Precisa do [Shizuku](https://shizuku.rikka.app/).
  - **Bloqueio:** corta a internet de um app ou de todos.
- **Integridade:** avisa se um arquivo que você marcou mudar ou sumir.
- **Cofre:** senhas, gerador de senhas e códigos de 6 dígitos (TOTP), com biometria e backup criptografado. Lê o QR Code pela câmera ou por uma imagem, e aceita a exportação do Google Authenticator.
- **Vigia:** opcional. Verifica em segundo plano a cada 6, 12 ou 24 horas e avisa só do que é novo.
- **Alertas, erros e relatório:** o que o Vigia viu e o que deu errado, com o texto técnico. Salva em HTML ou TXT.
- **Configurações:** tema escuro, claro ou do sistema, quatro cores, e os prazos do cofre e dos registros.

## O que o Android não deixa fazer sem root

| Limite | O que o app faz |
| --- | --- |
| Abrir `Android/data` e `Android/obb` de outros apps (Android 11 em diante) | Explica o motivo em vez de mostrar uma pasta vazia |
| Mudar ou apagar arquivos do sistema | Mostra só para leitura o que o Android libera |
| Limpar o cache dos apps direto | Pede a limpeza ao próprio Android (11 em diante), que confirma com você |
| Ler as redes Wi-Fi salvas e as senhas | Usa o Shizuku (Android 11 em diante). Sem ele, abre a tela do Android e lê a senha do QR Code de compartilhar |
| Entrar em uma rede Wi-Fi sem perguntar | Você digita a senha no app e o Android pede a confirmação |
| Ver o número de série de qualquer roteador | Mostra quando o roteador anuncia pelo WPS, ou responde na rede em que você está |
| Desinstalar apps do sistema | Mostra o comando para fazer pelo computador |
| Bloquear a internet junto com outra VPN | Avisa que o bloqueio está parado |
| Ver o endereço físico (MAC) dos aparelhos da rede | Mostra quando o próprio aparelho conta |

Nos documentos, o app mostra o texto e as imagens, sem o desenho da página. A edição troca as palavras e mantém a formatação do arquivo. PDF é só para ler, e os formatos antigos (`doc`, `xls`, `ppt`) abrem em outro app.

A análise de risco aponta sinais. Ela não substitui um antivírus.

## Como usar

### Instalar o APK

1. No GitHub, abra **Releases** e baixe o `.apk` da versão mais recente. Se ainda não houver nenhuma, use o APK de teste: em **Actions**, abra a última execução verde e baixe **mobile-cleaner-teste**, no fim da página. Ele vem dentro de um zip.
2. Abra o arquivo no celular e permita a instalação de fontes desconhecidas para o app que você usou para abrir.
3. Na primeira vez, permita o **acesso a todos os arquivos**.

O APK de teste é assinado com uma chave diferente a cada execução, então um novo não instala por cima do anterior. Desinstalar apaga o cofre: **faça o backup dele antes**. As versões da página Releases usam sempre a mesma chave e atualizam normalmente.

Em celulares Xiaomi, para o Vigia funcionar, libere o **Início automático** do app e tire a restrição de bateria.

### Compilar no computador

O jeito mais simples é o [Android Studio](https://developer.android.com/studio): abra a pasta, espere terminar de sincronizar, ligue o celular no USB com a depuração ativa e clique em **Run**.

Sem o Android Studio, precisa do JDK 17 ou mais novo e das [ferramentas de linha de comando do Android](https://developer.android.com/studio#command-line-tools-only), com a variável `ANDROID_HOME` apontando para a pasta do SDK. O Gradle vem no projeto. No PowerShell:

```powershell
.\gradlew.bat :app:installDebug
```

No Linux, macOS ou Git Bash, troque `.\gradlew.bat` por `./gradlew`.

| Comando | O que faz | Precisa de |
| --- | --- | --- |
| `:app:testDebugUnitTest` | Testes da lógica: arquivos, zips maliciosos, documentos, Wi-Fi, cofre, backup forjado, regras de risco | Só o computador |
| `:app:lintDebug` | Procura erros comuns de Android | Só o computador |
| `:app:assembleDebug` | Gera o APK em `app/build/outputs/apk/debug` | Só o computador |
| `:app:connectedDebugAndroidTest` | Testa as telas, a chave do aparelho, o banco, o Vigia e o bloqueio de internet | Emulador |

Rode os testes de aparelho em um **emulador**, nunca no seu celular: eles apagam os dados do APK de teste, inclusive o cofre.

## Segurança

- **Cofre:** cifrado com AES-256-GCM por uma chave aleatória. A senha mestra protege essa chave com Argon2id (64 MB por tentativa). Por cima há uma chave do Android Keystore, presa ao aparelho: copiar o arquivo do cofre não serve para nada.
- **Sem recuperação:** a senha mestra não fica gravada. Se você esquecer, o conteúdo se perde.
- **Tentativas:** depois de cinco erros, cada novo erro aumenta a espera, até uma hora.
- **Backup falso:** mudar um byte faz o arquivo ser recusado, e um backup feito por outra pessoa não abre com a sua senha. Antes de somar, o app mostra a data e se o backup saiu de outro cofre. Ele nunca troca nem apaga o que você já tem.
- **Tela:** com o cofre aberto, capturas e gravações saem em branco. Senhas copiadas somem em 30 segundos.
- **Apagar:** um só lugar do código, [`PathGuard.kt`](app/src/main/java/com/lucasrennok/cleaner/core/files/PathGuard.kt), decide o que pode sair. Pastas padrão, dados de outros apps e atalhos são barrados. O que mudou depois da análise é pulado.
- **Salvar:** a edição é gravada em um arquivo ao lado e só depois troca de lugar com o original. Se faltar espaço ou bateria no meio, nada se perde.
- **Documentos:** XML com DOCTYPE, usado em ataques que leem arquivos do celular, é recusado.
- **Senha de Wi-Fi:** só aparece depois de confirmar e passar pelo bloqueio de tela. Não é gravada, e a captura sai preta.
- **Shizuku:** o processo com acesso maior só lê e apaga redes salvas, e fecha depois de cada operação.
- **Zips:** nomes que tentam gravar fora da pasta, atalhos e bombas zip são recusados.
- **Sobrescrever e apagar:** a memória do celular pode guardar cópias em outros blocos. Isso dificulta a recuperação, mas não garante que ela seja impossível.

Isso não protege de um vírus que já esteja no celular enquanto o cofre está aberto.

### O que sai para a internet

Nada sai sozinho. O app não tem servidor, conta nem coleta de dados. A tela Rede procura aparelhos só na sua rede local. O botão **Consultar meu IP** pergunta ao serviço [ipwho.is](https://ipwho.is), que vê só o endereço da sua conexão. O botão do VirusTotal abre o navegador com o código do arquivo, nunca o arquivo.

### Para que serve cada permissão

| Permissão | Uso |
| --- | --- |
| Acesso a todos os arquivos | Explorar e limpar |
| Ver todos os apps, acesso de uso | Tela Apps. O acesso de uso é opcional |
| Instalar e desinstalar | Botões Instalar e Desinstalar. O Android sempre confirma |
| Internet, estado da rede e do Wi-Fi | Tela Rede |
| Localização, mudar o Wi-Fi | Aba Ao redor. O Android só mostra as redes a quem tem localização. O app não lê onde você está |
| Shizuku | Aba Salvas. Só vale se você instalar o Shizuku e autorizar |
| VPN | Só se você bloquear a internet de algum app |
| Notificações | Avisos do Vigia |
| Câmera, biometria | Ler QR Code e abrir o cofre |
| Esconder janelas por cima | Impede outro app de imitar a tela do cofre |

## Publicar uma versão

O workflow testa, assina e publica quando você envia uma tag `v*`. Antes, uma única vez, crie a chave de assinatura:

```powershell
keytool -genkeypair -v -keystore release.keystore -alias mobile-cleaner -keyalg RSA -keysize 4096 -validity 10000
[Convert]::ToBase64String([IO.File]::ReadAllBytes("$PWD\release.keystore")) | Set-Clipboard
```

Em **Settings > Secrets and variables > Actions**, crie:

| Secret | Valor |
| --- | --- |
| `ANDROID_KEYSTORE_BASE64` | O que ficou na área de transferência |
| `ANDROID_KEYSTORE_PASSWORD` | A senha da chave |
| `KEY_ALIAS` | `mobile-cleaner` |
| `KEY_PASSWORD` | A mesma senha |

Guarde o `release.keystore` fora do repositório. Sem ele não dá para atualizar o app de quem já instalou.

Depois, para cada versão, aumente `versionCode` e `versionName` em `app/build.gradle.kts` e envie a tag:

```sh
git tag v0.2.0
git push origin v0.2.0
```

## Código

| Pasta em `app/src/main/java/com/lucasrennok/cleaner` | Conteúdo |
| --- | --- |
| `core/files` | Explorador, análise de espaço, zips, lixeira e proteções |
| `core/vault` | Cofre, códigos de 6 dígitos e backup |
| `core/apps`, `core/security` | Apps, APKs, risco e falhas do celular |
| `core/docs` | Leitura e edição de documentos do Office e LibreOffice |
| `core/net` | Rede, Wi-Fi e bloqueio de internet |
| `core/vigia`, `core/integrity` | Verificação em segundo plano |
| `data/db` | Banco Room, só com alertas, erros e arquivos vigiados. O cofre fica fora dele |
| `ui` | Telas em Jetpack Compose. `ui/viewer` abre e edita os arquivos |

Ao mudar uma tabela, aumente a versão em `AppDatabase.kt`, escreva a migração e envie o novo JSON que aparece em `app/schemas`. O `MigrationTest` confere.

Os ícones são do [Material Symbols](https://fonts.google.com/icons), sob a licença Apache 2.0.
