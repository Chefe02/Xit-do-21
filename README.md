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

## Calibrar regiões

1. Com o jogo visível, carrega em **⚙** no selo. O último frame do jogo é congelado e mostrado com retângulos:
   verde = crupiê, ciano = jogador (linhas = slots), amarelo = banner de espera.
2. Ajusta X/Y/largura/altura (píxeis **do frame**, tamanho indicado no topo) e carrega em *Atualizar pré-visualização*.
3. **Guardar e voltar ao jogo.** Os valores ficam em SharedPreferences (`regions`).
4. *Slots do jogador*: nº de posições (esquerda→direita) em que a região do jogador é dividida (máx. 8).
   *Intervalo*: milissegundos entre leituras (200–5000, por omissão 500).

Os valores padrão são só uma estimativa; **têm de ser calibrados no teu aparelho**.

## Construir os templates (obrigatório)

1. Na calibração usa **Guardar recortes (dataset PNG)** em várias rondas. Os ficheiros ficam em
   `Android/data/com.exemplo.overlay/files/crops/` (acessíveis com `adb pull`):
   ```
   adb pull /sdcard/Android/data/com.exemplo.overlay/files/crops ./crops
   ```
2. Guarda **30–50 recortes reais** da carta do crupiê e do bloco do jogador, em diferentes momentos e (se usas mais do
   que um aparelho/resolução) em diferentes resoluções.
3. Renomeia e copia para `app/src/main/assets/templates/`:
   - `dealer/` – recorte exato da região do crupiê: `A.png, 2.png … 10.png, J.png, Q.png, K.png`
     (variantes: `7_a.png`, `7_b.png`; o texto antes do primeiro `_` é a etiqueta).
   - `player/` – recorte de **um slot**: mesmos nomes.
   - `waiting/` – recorte do banner "AGUARDE O PRÓXIMO JOGO" (nome livre).
4. Faz push, deixa o Actions gerar o APK novo e reinstala.

O leitor usa correlação normalizada (imagem reduzida a 24×32 em cinzento). Aceita uma carta só se a pontuação for
≥ 0,85 **e** estiver ≥ 0,05 acima da 2.ª melhor etiqueta; senão devolve SEM LEITURA. Os limiares estão em
`TemplateCardRegionParser.Config`.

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
