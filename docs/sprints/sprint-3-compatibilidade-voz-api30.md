# Compatibilidade complementar de voz no Moto E20

Avaliação pós-Sprint em 29/11/2026. A Sprint 3 foi encerrada com 21/21 pontos.
Apresentação acadêmica em 30/11/2026.

## Prova de conceito — GO COM RESTRIÇÕES

No Moto E20 com Android 11/API 30 e ABI `armeabi-v7a`, a responsável
confirmou a transcrição online em pt-BR de “Comprar pão amanhã” e “Estudar
engenharia de software amanhã, prioridade alta”, com retorno ao React Native.
Confirmou duas capturas consecutivas sem duplicação e cancelamento sem perda da
transcrição anterior ou resultado adicional. O ensaio usou o serviço Google
instalado (`com.google.android.apps.speechservices`, versão `1.0.8.arm`) e o
APK release isolado do spike, sem Metro.

O teste offline do serviço convencional registrou
`No primary engine for mode: SERVICE_API` e `ERROR_NETWORK (2)` em 296 ms,
antes de o listener ficar pronto. A Activity de `RecognizerIntent` abriu,
mas o processo do Google registrou `UnsatisfiedLinkError` ao carregar
`libgoogle_recognizer_jni.so`. Voltar devolveu `RESULT_CANCELED (0)`. O
reconhecimento offline em pt-BR permanece indisponível na configuração testada.

As evidências do spike estão nos commits locais `e7c213a` (sondagem),
`e88022f` (diagnóstico offline e Activity) e `d451ad6` (ensaio online).

## Escopo funcional

O fluxo on-device existente continua a ser usado na API 31 ou superior
quando disponível. Somente na API 30, o aplicativo oferece o serviço
convencional do Android em `pt-BR`, com internet validada e autorização
explícita antes de cada captura. O provedor pode processar áudio remotamente.
A tela permite seguir digitando e mantém a transcrição anterior até receber
um novo resultado final. Uma transcrição preenche o formulário apenas após
revisão e ação explícita. A gravação e a criação automática de tarefas não
fazem parte do fluxo.
