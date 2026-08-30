# Omin USB Mirror

Aplicativo Android nativo para espelhamento momentâneo da tela inteira em um notebook Windows por cabo USB. O vídeo é capturado pela API `MediaProjection`, codificado em H.264 por `MediaCodec` e encaminhado por um túnel TCP criado pelo ADB. O receptor Windows entrega o fluxo diretamente ao `ffplay`, sem reencodificação.

> **Importante:** o app não consegue ativar a Depuração USB sozinho. Essa configuração pertence ao sistema Android e precisa ser habilitada manualmente nas Opções do desenvolvedor. O app oferece um atalho para essa tela, mas a ativação e a confirmação da chave RSA continuam sendo decisões do usuário.

## Estrutura

| Diretório | Conteúdo |
|---|---|
| `android/` | Projeto Gradle Android nativo, com Java e `MediaProjection`. |
| `windows/receiver.py` | Receptor do fluxo H.264 e integração com ADB/ffplay. |
| `windows/start-mirror.bat` | Inicialização de uma sessão no Windows. |
| `windows/install-apk.bat` | Instalação do APK por ADB. |
| `windows/setup-windows.ps1` | Download do Platform-Tools e do FFmpeg Essentials. |

## Requisitos

O celular deve usar Android 5.0 ou superior, ter Opções do desenvolvedor visíveis, Depuração USB ativada e um cabo USB que transporte dados. No Windows, o pacote usa o Android Platform-Tools (`adb.exe`), Python 3.10 ou superior e `ffplay.exe` do FFmpeg Essentials.

A captura não é silenciosa: o Android mostra o diálogo de consentimento antes de cada sessão. Em Android 14 ou superior, o projeto solicita a configuração de tela física inteira; o usuário deve confirmar a opção apresentada pelo sistema. O serviço é declarado como `mediaProjection` e permanece em primeiro plano enquanto a sessão estiver ativa.

## Instalação no Windows

Abra o PowerShell na pasta `windows/` e execute:

```powershell
Set-ExecutionPolicy -Scope Process Bypass
.\setup-windows.ps1
```

O script baixa o Platform-Tools oficial do Google e uma distribuição FFmpeg Essentials para uso local. Depois, conecte o celular por um cabo de dados e execute `install-apk.bat` para instalar o APK de debug compilado em `android/app/build/outputs/apk/debug/app-debug.apk`.

Se o Windows exibir um aviso de driver, instale o driver USB do fabricante do aparelho. A implementação não tenta contornar a confirmação RSA do Android.

## Primeira sessão

Primeiro, no celular, abra **Opções do desenvolvedor** pelo atalho do app ou pelas configurações do sistema e ative **Depuração USB**. Conecte o cabo, desbloqueie o aparelho e aceite a janela **Permitir depuração USB?**. No Windows, execute `start-mirror.bat`; ele deve listar o aparelho com estado `device`.

Com o receptor aguardando, toque em **Iniciar captura** no celular e confirme a permissão de captura de tela. O receptor tolera o estado temporário `unauthorized` enquanto você aceita a chave RSA e aguarda até dois minutos pela captura. Em seguida, a janela **Omin USB Mirror** será aberta no Windows. Para encerrar, feche a janela de vídeo ou toque em **Parar captura** no app. A janela do `start-mirror.bat` permanece aberta ao final para mostrar a causa caso ocorra algum erro.

Se houver vários celulares conectados, use:

```bat
start-mirror.bat --serial SERIAL_DO_APARELHO
```

O serial pode ser obtido com `tools\platform-tools\adb.exe devices`.

## Perfis de qualidade

| Perfil | Dimensão máxima | Bitrate | Quadros por segundo | Uso recomendado |
|---|---:|---:|---:|---|
| Baixa latência | 1280 px no maior lado | 4 Mbps | 60 | Interação rápida e menor consumo. |
| Equilibrado | 1600 px no maior lado | 8 Mbps | 60 | Uso geral. |
| Alta qualidade | Resolução da tela | 12 Mbps | 30 | Texto e detalhes, aceitando maior latência. |

O transporte usa `adb forward` para expor a porta local `27183` no socket do app Android. O receptor não abre uma porta de rede externa e o fluxo não sai do cabo USB.

## Protocolo e segurança

O primeiro pacote possui a assinatura `OMN1`, versão, largura, altura, frame rate e bitrate. Cada frame contém tamanho, timestamp em microssegundos, flags do `MediaCodec` e bytes H.264. O receptor impõe limite de 32 MiB por frame e valida dimensões e frame rate antes de abrir o player.

A autorização da captura é criada pelo sistema Android para cada sessão; o token `MediaProjection` é usado uma única vez para criar o display virtual. O app declara apenas as permissões necessárias para o serviço de projeção em primeiro plano e a notificação de estado. Não há permissão de contatos, armazenamento, localização, microfone ou câmera.

## Compilação do APK

No Linux de desenvolvimento, com JDK 17 ou superior e Android SDK instalado:

```bash
cd android
./gradlew :app:assembleDebug
```

No ambiente deste repositório, a compilação pode ser feita com Gradle 8.11.1 e `compileSdk 35`. O artefato é criado em `android/app/build/outputs/apk/debug/app-debug.apk`.

## Limitações conhecidas

O app precisa de um receptor no notebook; o Android não cria uma janela de vídeo no Windows por conta própria. A orientação da tela deve ser definida antes de iniciar a sessão; para mudar orientação durante uma sessão, pare e inicie novamente. Alguns fabricantes podem alterar a aparência ou as opções do diálogo de projeção. O desempenho final depende do encoder H.264 do aparelho, do cabo e do driver USB.

### Referências

[1]: https://developer.android.com/media/grow/media-projection "Android Developers — Media projection"
[2]: https://developer.android.com/about/versions/14/changes/fgs-types-required "Android Developers — Foreground service types are required"
[3]: https://developer.android.com/tools/adb "Android Developers — Android Debug Bridge (adb)"
