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

## Validação física da implementação integrada

A responsável relatou aprovação dos seguintes cenários no Moto E20, Android
11/API 30, `armeabi-v7a`, usando o release USB complementar:

| Área | Cenários informados |
| --- | --- |
| Voz | Reconhecimento online em pt-BR, consentimento explícito e aviso de necessidade de internet |
| Formulário | Interpretação de título, prazo e prioridade, edição da transcrição, datas na virada do mês, cancelamento e preservação do rascunho |
| Persistência | Criação, reabertura com a tarefa persistida e posterior exclusão das tarefas de QA |
| Regressões | Criação manual, QR Code com reentrada no leitor e atalho Android com preservação do rascunho |
| Limpeza visual | Home e Calendário limpos após a exclusão das tarefas de QA |

O backend e o encaminhamento `adb reverse` estavam inicialmente
indisponíveis. O acesso voltou após restabelecer o ambiente local, sem
alteração de código. A validação manual integrada cobre esse aparelho e
o provedor nele instalado. A preservação do fluxo on-device na API 31+
foi verificada por testes automatizados do formulário. O teste de
integração cobre serviço local disponível e indisponível na API 34 e
verifica que nenhuma das situações abre o fluxo online. A evidência
física offline anterior continua no Moto G23, registrada na #65.

## Auditoria de QA em modo somente leitura

A API retornou HTTP 200 para a lista comum, a lista com excluídas e Projects.
A lista comum e o SQLite apresentaram zero tarefas ativas `QA-E20`.
Os mesmos dois IDs aparecem como tombstones na API e no SQLite. A leitura
individual de cada um retornou HTTP 404. O histórico conservou dois eventos
`CREATED` e dois `DELETE`, confirmando persistência e posterior exclusão.
O SQLite retornou `integrity_check = ok` e zero violações de chaves
estrangeiras. Havia zero registros de lembretes vinculados às tarefas
`QA-E20`. A auditoria preservou Projects, histórico, tombstones e demais
dados ao usar apenas consultas.

A manutenção está registrada na [Issue #82](https://github.com/AlineRaquelC/gestor-diario/issues/82).
