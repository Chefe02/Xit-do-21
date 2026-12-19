# BlackjackOverlayAdvisor

App Android (Kotlin, Gradle KTS) que captura o ecrã com **MediaProjection**, lê duas/três regiões calibráveis
(carta do crupiê, cartas do jogador, banner de espera) e mostra num **selo flutuante** (`TYPE_APPLICATION_OVERLAY`)
uma recomendação de estratégia básica: **PEDIR, PARAR, DUPLICAR, AGUARDAR** ou **SEM LEITURA**.

Pensado para mesas ao vivo em retrato (ex.: ONE Blackjack Brasileiro): crupiê compra até 16 e **pára em todos os 17**,
blackjack paga 3:2, vitória com 6 cartas.

> **Aviso honesto:** esta app **não garante 0% de erros**. Cartas sobrepostas, movimento, compressão de vídeo e
> bloqueio de captura (DRM / `FLAG_SECURE`) impedem-no. Quando há dúvida, o comportamento correto é **SEM LEITURA**.
> A estratégia básica reduz a vantagem da casa mas não a elimina, e muitas plataformas proíbem ferramentas de
> assistência nos termos de uso. Confirma as regras da tua plataforma e joga com responsabilidade.

## Estrutura

```
.github/workflows/android.yml          build + upload de app-debug.apk
app/build.gradle.kts
app/src/main/AndroidManifest.xml
app/src/main/assets/templates/{dealer,player,waiting}/   <- coloca aqui os PNG reais
app/src/main/java/com/exemplo/overlay/
  MainActivity.kt           pede overlay, inicia captura
  ScreenCaptureService.kt   ForegroundService + MediaProjection + VirtualDisplay
  OverlayService.kt         selo flutuante, botão ⚙ (calibrar) e ✕ (fechar)
  CalibrationActivity.kt    editar X/Y/largura/altura, pré-visualização, guardar recortes
  CardRegionParser.kt       interface + leitor por templates (fallback SEM LEITURA)
  BasicStrategyEngine.kt    lógica pura de decisão
  RegionStore.kt, AdviceBus.kt, FrameStore.kt, Ui.kt
app/src/test/.../BasicStrategyEngineTest.kt
```

## Compilar

**GitHub Actions:** faz push para `main`. O workflow usa Java 17, `setup-android` e `setup-gradle` (Gradle 8.9),
corre `gradle assembleDebug` e publica `app-debug.apk` em *Actions → run → Artifacts*.
Os testes unitários correm antes, mas não bloqueiam o APK.

**Local:** Android Studio (Koala+) ou `gradle assembleDebug`. Para gerar o wrapper: `gradle wrapper --gradle-version 8.9`.

## Utilização

1. Instala o APK. Abre a app, concede **overlay** e carrega em **Iniciar captura**.
2. No diálogo do sistema escolhe **Ecrã inteiro** (a opção "uma só app" pode não incluir o overlay/jogo como esperas).
3. Abre o jogo. O selo aparece; arrasta-o para fora das regiões lidas (o selo também é capturado!).
4. Sem templates o selo mostra **SEM LEITURA** — é o comportamento seguro. Segue as secções abaixo.

## Atualizar o APK sem perder dados

O APK debug agora usa uma chave fixa (`app/debug.keystore`), por isso atualizações instalam por cima e mantêm calibração e templates. Só a primeira vez após esta mudança exige desinstalar a versão antiga.

## Calibrar regiões

1. Com o jogo visível, carrega em **⚙** no selo. O último frame do jogo é congelado e mostrado com retângulos:
   verde = crupiê, ciano = jogador (linhas = slots), amarelo = banner de espera.
2. Ajusta X/Y/largura/altura (píxeis **do frame**, tamanho indicado no topo) e carrega em *Atualizar pré-visualização*.
3. **Guardar e voltar ao jogo.** Os valores ficam em SharedPreferences (`regions`).
4. *Slots do jogador*: nº de posições (esquerda→direita) em que a região do jogador é dividida (máx. 8).
   *Intervalo*: milissegundos entre leituras (200–5000, por omissão 500).

Os valores padrão são só uma estimativa; **têm de ser calibrados no teu aparelho**.

## Templates (obrigatório) — tudo dentro do app, sem mover ficheiros

Sem templates a leitura fica em **SEM LEITURA** (comportamento seguro).

1. Com o jogo à vista e uma carta visível, toca em **⚙** no selo (congela o frame).
2. Alinha as caixas (ver pré-visualização). Na secção **Guardar como template** escolhe:
   - o **valor da carta** (A, 2…10, J, Q, K) e
   - o **alvo**: *Crupiê*, *Banner de espera* ou *Jogador – slot N*.
3. Toca em **Guardar template**. O PNG fica em `files/templates/{dealer,player,waiting}/` **dentro do app**
   (nome `<etiqueta>_<tempo>.png`) e é usado logo, sem recompilar.
4. Repete com cartas/variações diferentes (várias por valor ajudam). Para cada nova carta volta a abrir o ⚙.
5. **Guardar e voltar ao jogo** grava as regiões. Não mudes as caixas depois de criares templates:
   os templates foram recortados com aquela geometria exata.

Convenção: ficheiro `<ETIQUETA>[_variante].png`; etiqueta = texto antes do primeiro `_`, em maiúsculas
(`A`, `2`–`10`, `J`, `Q`, `K`; J/Q/K valem 10, A vale 1). Qualquer tamanho de PNG serve: a imagem é reduzida a
24×32 em cinzento e comparada por correlação (aceita ≥ 0,85 e ≥ 0,05 acima da 2.ª melhor etiqueta).
O recorte tem de ter a mesma região que será lida: crupiê = região inteira; jogador = **um slot**
(largura da região ÷ nº de slots); banner = região inteira.

Alternativa avançada: PNGs em `app/src/main/assets/templates/...` ficam embutidos no APK.

**Dica:** aperta a caixa do crupiê só ao canto de cima da carta (número + naipe); discrimina melhor do que a carta toda.

## Testar com recortes reais antes de confiar

1. **Modo observação:** joga/observa sem seguir o selo. Segue em tempo real com `adb logcat -s BJAdvisor`
   (cada decisão publicada e o motivo de cada SEM LEITURA).
2. Anota numa folha, por ronda: cartas reais, leitura da app, conselho. Mínimo sugerido: **200 mãos**.
3. Qualquer leitura errada (não "SEM LEITURA", mas **errada**) é um defeito: acrescenta templates dessa carta,
   sobe `matchThreshold`/`marginThreshold` ou ajusta a região. Só confies quando não houver leituras erradas
   numa amostra grande e nas várias condições de luz/compressão/rede.
4. Repete sempre que mudar a resolução, a app do casino, o layout da mesa ou a qualidade do stream.

## Limitações conhecidas

- **DRM / FLAG_SECURE:** se o stream ficar preto, a app deteta-o (≈2 s) e mostra SEM LEITURA. Não há contorno
  legítimo sem root/módulo de sistema.
- **Cartas sobrepostas:** o leitor por slots assume uma carta por slot com o canto visível; empilhamento, animações e
  mini-ícones que mudam de tamanho causam SEM LEITURA (ou, no pior caso, confusões — daí o teste de observação).
- **Só retrato.** Se rodares o aparelho, recalibra.
- **Não modelado:** separar pares (pares tratam-se como totais normais; A-A = pedir), rendição e a regra
  "6 cartas ganham". A tabela é a estratégia básica para S17 multi-baralho; DUPLICAR só com as 2 cartas iniciais.
- Mão com total > 21 devolve AGUARDAR (não há decisão a tomar).
- Latência típica ≈ 1 s (intervalo 500 ms × 2 leituras iguais antes de publicar).

## APIs

`TYPE_APPLICATION_OVERLAY`, `ServiceCompat.startForeground` com tipo `mediaProjection` (obrigatório no Android 14),
`MediaProjection.Callback` registado antes do `VirtualDisplay`, `WindowManager.currentWindowMetrics` (com fallback
para API < 30), `ActivityResultContracts`, `IntentCompat.getParcelableExtra`. `minSdk 26`, `targetSdk 34`.
