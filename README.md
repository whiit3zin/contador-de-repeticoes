# Contador de Repetições para Galaxy Watch4

App nativo e offline para Wear OS em Kotlin e Jetpack Compose. A série tem 12 repetições e termina com três pulsos hápticos. A rosca direta preserva a máquina de estados do MVP e o perfil salvo pelos usuários da versão anterior. Os demais modos automáticos são **experimentais** e precisam de validação física.

## Uso e exercícios

Em **Trocar exercício**, selecione o movimento. Escolha **Calibrar** para preparar o detector ou **Iniciar manual** para contar por toque. Em uma série, use **+1** e **−1** para corrigir a contagem e **Modo manual** para desligar a contagem automática. Os tempos do contador original seguem ajustáveis em **Ajustes**.

| Exercício | Detector inicial | Situação |
| --- | --- | --- |
| Rosca direta | Angular | Mantém o detector do MVP |
| Rosca martelo | Angular | Experimental |
| Elevação lateral | Angular | Experimental |
| Desenvolvimento | Angular + linear | Experimental |
| Supino | Linear + angular | Experimental |
| Agachamento | Linear | Experimental |
| Levantamento terra | Linear | Experimental |
| Barra fixa | Padrão | Experimental |
| Abdominal | Linear + angular | Experimental |
| Flexão de braço | Padrão | Experimental |
| Panturrilha em pé | Linear | Experimental |
| Leg press | Manual | Contagem por toque |
| Cadeira extensora | Manual | Contagem por toque |
| Mesa flexora | Manual | Contagem por toque |

Para a calibração angular, capture as duas poses e demonstre um ciclo completo, com uma breve pausa em cada extremo. Para aceleração ou padrão, fique 2,5 s em repouso. Depois faça três repetições, retornando ao início, ficando parado brevemente e marcando cada uma após terminar. Os híbridos exigem as duas etapas. Se a calibração falhar por sinal fraco ou inconsistente, você pode refazê-la ou seguir em manual. Os perfis ficam no relógio e podem ser substituídos com **Recalibrar**.

## Arquitetura

- **Aquisição** — `MotionSensorSource` define o contrato. `WatchSensorSource` registra acelerômetro, giroscópio, aceleração linear, vetor de rotação e gravidade pelo `SensorManager`, quando disponíveis. Solicita 50, 75 ou 100 Hz. A cadência real depende do dispositivo. Eventos são alinhados ao timestamp monotônico do sensor principal, com campos vazios quando um canal falta ou está defasado. `ExternalBleSensorSource` reserva o ponto de integração. O transporte BLE e o firmware externo ficam para uma etapa futura.
- **Processamento** — `MotionProcessor` usa quaternion, sensor de gravidade ou orientação estimada para projetar a aceleração linear no eixo vertical. Na falta de aceleração linear nativa, estima-a removendo a gravidade do acelerômetro. Filtra a projeção e o módulo do giroscópio. A contagem linear usa ciclos do sinal de aceleração sem dupla integração.
- **Angular** — o filtro complementar e as poses calibradas alimentam o `RepetitionCounter` original. Os estados `WAIT_STRAIGHT`, `WAIT_BEND`, `WAIT_RETURN` e `WAIT_RESET` e os padrões de 100/100 ms de estabilidade, 350–8.000 ms de duração e 1.000 ms de intervalo foram preservados. A referência histórica está em [CotoveleiraESP32-Serial.ino](https://github.com/whiit3zin/tcc-cotoveleira/blob/main/CotoveleiraESP32-Serial.ino).
- **Linear** — exige um ciclo com polaridade calibrada, lobo oposto e retorno estável. Estima amplitude, ruído e duração nas três repetições e adapta a linha de base em repouso. A histerese e o intervalo mínimo reduzem duplicações.
- **Padrão** — seleciona projeção vertical ou módulo filtrado do giroscópio de acordo com o sinal observado. Compara o ciclo com o perfil por correlação e usa autocorrelação em atraso de um ciclo normalizado quando existe ciclo anterior. O escore representa semelhança e amplitude relativa ao perfil. Não é uma probabilidade de acerto.
- **Híbridos e manual** — o híbrido consome uma evidência de cada detector dentro de uma janela proporcional ao período calibrado. O manual aceita toques. Amostras interrompidas descartam o ciclo em andamento.

Punho fixo em flexões e exercícios de perna pode tornar a amplitude pequena demais para distinguir repetições de ruído. Nesses casos, use a correção ou a contagem manual. O relógio mede o pulso instrumentado. Ele não observa separadamente joelhos, cotovelos, ombros ou tronco. Mudanças de pegada ou posição do relógio podem exigir recalibração. Em segundo plano a aquisição para, e uma gravação aberta é encerrada. O treino mantém as repetições já contadas enquanto a atividade está em memória.

## Gravação e extração de CSV

Em **Ajustes**, defina a frequência e abra **Modo desenvolvedor**. Selecione o exercício, toque em **Gravar CSV**, fique em repouso no início e marque cada repetição real imediatamente após o retorno. Encerre a gravação e espere **CSV salvo**. A tela exibe estado, confiança, valores dos sensores e gráficos recentes da projeção vertical bruta/filtrada e do giro filtrado. Também é possível gravar em **Diagnóstico** durante uma série. Para avaliar uma série completa, inicie a gravação no modo desenvolvedor ou antes da primeira repetição.

O CSV inclui timestamp monotônico em nanossegundos, frequência solicitada, exercício, tipo de linha, eixos brutos, quaternion W/X/Y/Z, grandezas filtradas, contagem automática, marcações, estado, confiança e progresso. Os canais indisponíveis ficam vazios. Linhas `ground_truth` registram o instante do toque e têm campos de sensor vazios. A aceleração vertical ainda pode ser calculada quando as colunas de aceleração linear nativa estiverem vazias. Uma sessão marcada como incompleta não deve ser usada para avaliar precisão.

Após conectar por ADB conforme as instruções no fim deste README, liste os CSVs com o pacote de debug. Substitua o nome da sessão no segundo comando. No Windows, o comando abaixo funciona também no Windows PowerShell 5.1.

```powershell
& $adb -s $relogio shell run-as br.com.contadorderepeticoes ls -t files/sessions
$sessao = 'sessao-SUBSTITUA.csv'
Start-Process -FilePath $adb -ArgumentList @('-s', $relogio, 'exec-out', 'run-as', `
  'br.com.contadorderepeticoes', 'cat', "files/sessions/$sessao") `
  -RedirectStandardOutput $sessao -NoNewWindow -Wait
```

Os arquivos são privados do aplicativo e o fluxo `run-as` requer o APK de debug. As sessões permanecem no dispositivo até que os dados do app sejam limpos.

## Validação e métricas

Os testes sintéticos cobrem a rosca direta, detecção linear em velocidades diferentes, movimentos parciais, ausência de sinal, padrões, fusão híbrida, duplicações e compensação da orientação. Para avaliar um CSV físico:

```powershell
.\gradlew.bat :core:test --rerun-tasks "-PwatchCsv=C:/dados/sessao.csv"
```

O relatório mostra erro absoluto, repetições perdidas, falsos positivos, duplicações e latências assinadas em milissegundos. O pareamento associa cada marcação a uma detecção dentro de 450 ms. Duplicações são falsos positivos perto de uma marcação já pareada. A latência inclui a reação de quem marcou a repetição. Sem o parâmetro, o teste de CSV físico é pulado e o teste com CSV sintético continua na suíte.

No Watch4, registre cada exercício em ritmo lento, normal e rápido. Inclua pausas, movimentos parciais e séries com o pulso apoiado. Compare a contagem com as marcações e revise os falsos positivos. Para medir bateria, compare sessões equivalentes na mesma condição de tela, com e sem gravação, a 50/75/100 Hz. Registre duração, nível antes/depois e o resultado de `adb shell dumpsys batterystats br.com.contadorderepeticoes`. As métricas físicas e o consumo não podem ser estimados pelos testes sintéticos.

## Build no Windows

No GitHub, abra **Actions → Android APK**. Se o build passar, baixe **ContadorDeRepeticoes-debug** em **Artifacts**. Para compilar no Windows, abra esta pasta no Android Studio. Use JDK 17 para o Gradle ou configure um JDK 17 instalado para a toolchain. No SDK Manager instale Android SDK Platform 35, Build-Tools 35.0.0 e Platform-Tools. Se já tiver o `sdkmanager` no SDK padrão:

```powershell
$env:ANDROID_HOME = Join-Path $env:LOCALAPPDATA 'Android\Sdk'
$sdkmanager = Join-Path $env:ANDROID_HOME 'cmdline-tools\latest\bin\sdkmanager.bat'
& $sdkmanager '--licenses'
& $sdkmanager 'platforms;android-35' 'build-tools;35.0.0' 'platform-tools'
```

Na pasta do projeto, com `JAVA_HOME` apontando para o JDK 17:

```powershell
.\gradlew.bat :core:test :app:lintDebug :app:assembleDebug
```

APK esperado em `app\build\outputs\apk\debug\app-debug.apk`. Relatório dos testes em `core\build\reports\tests\test\index.html`.

## ADB por Wi-Fi

Coloque computador e relógio na mesma rede. No Watch4, habilite as opções do desenvolvedor tocando repetidamente em **Configurações → Sobre o relógio → Informações de software → Versão do software**. Depois ative **Depuração ADB** e **Depuração sem fio**. Em **Parear novo dispositivo**, use a porta de pareamento. Depois, volte à tela principal da depuração sem fio e use a porta de conexão exibida ali.

```powershell
$adb = Join-Path $env:LOCALAPPDATA 'Android\Sdk\platform-tools\adb.exe'
$pareamento = Read-Host 'IP:porta exibidos em Parear novo dispositivo'
& $adb pair $pareamento
$relogio = Read-Host 'IP:porta exibidos na tela principal da Depuração sem fio'
& $adb connect $relogio
& $adb devices -l
& $adb -s $relogio install -r '.\app\build\outputs\apk\debug\app-debug.apk'
& $adb -s $relogio shell am start -n 'br.com.contadorderepeticoes/.MainActivity'
& $adb -s $relogio logcat -v time 'RepCounter:D' 'AndroidRuntime:E' '*:S'
```

Em versões antigas com **Depurar por Wi-Fi** e sem opção de pareamento, pule `adb pair`. Use em `$relogio` o IP e a porta mostrados no relógio e aceite a autorização ADB quando solicitada. Caso o SDK esteja em outra pasta, ajuste o caminho de `$adb`.

Abra **Modo desenvolvedor** ou o diagnóstico da série para amostras da IMU em `RepCounter` a cada 500 ms. A contagem e os eventos da série também são registrados no log.

[SDK Manager](https://developer.android.com/tools/sdkmanager) · [Depuração Wear OS por Wi-Fi](https://developer.android.com/training/wearables/get-started/debug-wifi) · [Compose para Wear OS](https://developer.android.com/training/wearables/compose)
