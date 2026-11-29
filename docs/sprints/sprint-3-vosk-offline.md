# Vosk offline no Android 11

[Issue #84](https://github.com/AlineRaquelC/gestor-diario/issues/84) é uma
melhoria complementar pós-Sprint. O gate `72d029f` do spike local
`spike/voice-vosk-offline` foi GO COM RESTRIÇÕES. No Moto E20, a primeira
carga levou 3,36 s. O processo isolado usou 102,3–130,1 MiB de PSS em
repouso e cinco das seis sessões processaram áudio abaixo do tempo real.
Houve erros de transcrição em parte da amostra. Esses dados justificam
uma validação controlada com React Native no mesmo processo.

## Fluxo e limites

Na API 30 em ARM, **Criar por voz offline** usa o Vosk com pt-BR quando o
modelo está incluído no APK. **Criar por voz** mantém a opção online
existente, com consentimento explícito a cada captura e comunicação do
possível processamento remoto pelo provedor. A API 31+ preserva o
reconhecedor on-device original. Falhar ou cancelar no Vosk não inicia
uma captura online.

O TurboModule Kotlin compartilha a exclusão mútua do microfone entre os
motores. O modelo é extraído uma vez para a pasta privada excluída de
backup e carregado por sessão, em um worker. Cancelamento e saída da
tela encerram a sessão. O microfone, o reconhecedor e o modelo em RAM
são liberados antes de entregar o resultado. O Vosk usa PCM de 16 kHz em
memória e não grava áudio nem usa a rede. A permissão de internet do
Gestor Diário continua disponível para a API e o modo online consentido.

Revise ou edite a transcrição antes de **Interpretar e preencher**.
O formulário canônico continua responsável por confirmar e salvar.
O parser segue aceitando prazos relativos e datas numéricas conforme
suas regras existentes. Uma data como “dia trinta de novembro” permanece
no título e deve ser ajustada manualmente.

## Build com modelo

Use os arquivos oficiais `vosk-android-0.3.47.aar`,
`jna-5.13.0.aar` e `vosk-model-small-pt-0.3.zip` em um diretório fora
do Git, renomeados para `vosk.aar`, `jna.aar` e `model.zip`. O
Gradle verifica os três SHA-256 antes de empacotar. Sem a propriedade
`voskInputs`, o Gradle resolve os AARs fixados pelo Maven Central e o
APK continua com os modos anteriores, sem modelo offline.

```sh
cd android
./gradlew :app:testDebugUnitTest :app:assembleDebug :app:assembleRelease \
  -PvoskInputs=/caminho/dos/arquivos \
  -PreactNativeArchitectures=armeabi-v7a,arm64-v8a
```

O [Vosk Android](https://central.sonatype.com/artifact/com.alphacephei/vosk-android/0.3.47)
e o [modelo português](https://alphacephei.com/vosk/models) têm licença
Apache 2.0. Para [JNA](https://github.com/java-native-access/jna/tree/5.13.0),
foi usada a opção Apache 2.0. Os avisos acompanham o APK.

## Teste físico USB

1. Com o backend local ativo, execute `adb -s SERIAL reverse tcp:3000 tcp:3000`.
2. Abra o APK USB complementar. Ative modo avião, desligue o Wi-Fi e
   mantenha o USB para o acesso à API local.
3. Em **Nova Tarefa**, toque em **Criar por voz offline**, autorize o
   microfone e aguarde a indicação **Ouvindo offline**. Diga “Comprar
   pão amanhã, prioridade alta” e toque em **Concluir captura**.
4. Revise a transcrição, edite uma palavra e toque em **Interpretar e
   preencher**. Confira título, prazo e prioridade sem salvar.
5. Repita uma captura e depois cancele outra durante a carga ou escuta.
   Confira que a transcrição anterior permanece. Repita saindo da tela.
6. Confirme a opção online separada e seu aviso com internet disponível.
   Preserve o fluxo API 31+ no aparelho compatível usado para regressão.

O log `TaskVoiceVosk` contém tempos de carga e finalização, sem áudio ou
texto. Para avaliar memória no aparelho, compare `dumpsys meminfo` em
repouso, durante a escuta e após finalizar. A presença das bibliotecas no
APK não substitui um teste em aparelho ARM64.
