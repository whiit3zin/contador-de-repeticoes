# Contador de Repetições

Aplicativo nativo e independente para Galaxy Watch4. O MVP acompanha uma série de 12 repetições de rosca direta pelo pulso que usa o relógio. A série termina com três pulsos hápticos. Calibração e ajustes ficam no relógio.

## No relógio

1. Prenda a pulseira e mantenha a mesma mão, orientação do relógio e pegada durante a calibração e a série.
2. Em **Calibrar**, capture o braço estendido ao lado do corpo. Mantenha o pulso parado após tocar no botão. Faça o mesmo no topo da flexão.
3. Em **Movimento**, volte à posição estendida e toque em **Começar**. Espere o aviso para flexionar. Suba, faça uma breve pausa no topo e desça devagar. Mantenha o braço estendido no final.
4. Toque em **Iniciar série**. Faça uma breve pausa na posição estendida entre repetições para rearmar o contador.
5. Use **Diagnóstico** durante a série para acompanhar os três eixos do acelerômetro e do giroscópio, o progresso em relação à calibração e o estado da contagem. O diagnóstico do menu inicial também mostra a IMU, com indicação de que a série está inativa.

Durante a calibração, a série e o diagnóstico, o app mantém a tela ligada enquanto está em primeiro plano. Ao sair do primeiro plano, a leitura para e o movimento em andamento é descartado. Ao retornar à mesma série, o total já contado é mantido enquanto a atividade continua em memória. **Encerrar** descarta a série atual.

## Referência e critérios

Os arquivos [CotoveleiraESP32-Serial.ino](https://github.com/whiit3zin/tcc-cotoveleira/blob/main/CotoveleiraESP32-Serial.ino), [README.md](https://github.com/whiit3zin/tcc-cotoveleira/blob/main/README.md) e [GATT.md](https://github.com/whiit3zin/tcc-cotoveleira/blob/main/GATT.md) foram lidos antes da implementação. O acesso direto de `git clone` falhou por resolução DNS neste ambiente. A revisão foi feita com os arquivos obtidos pelo GitHub. Blob do firmware consultado: `09a39d24bafdd93e86c148f74b805c686ed981ff`.

| Estado | Condição para avançar |
|---|---|
| `WAIT_STRAIGHT` | Estabilidade contínua na faixa estendida |
| `WAIT_BEND` | Estabilidade contínua na faixa flexionada |
| `WAIT_RETURN` | Retorno estável à faixa estendida, com duração e intervalo válidos |
| `WAIT_RESET` | Nova confirmação da posição estendida antes de outra flexão |

Como em `resetFlexState()`, interromper a aquisição volta à espera por extensão. A lógica de `repetitionCorrect()` equivale a incrementar a série e emitir o evento de conclusão na última repetição. O equivalente de `repetitionIncorrect()` registra a rejeição sem incrementar o total. A documentação GATT ajudou a conferir a correspondência de estados e eventos. A execução é local, com sensores do relógio, sem permissões de rede ou Bluetooth.

Os limiares iniciais de extensão e flexão são 20% e 80% da trajetória calibrada. Os cinco tempos são ajustáveis no relógio, em **Ajustes**, e podem ser restaurados.

| Parâmetro | Padrão |
|---|---:|
| Estabilidade em extensão | 100 ms |
| Estabilidade em flexão | 100 ms |
| Duração mínima | 350 ms |
| Duração máxima | 8.000 ms |
| Intervalo mínimo entre repetições aceitas | 1.000 ms |

A duração começa na primeira amostra da flexão estável e termina na primeira amostra do retorno estável, como no firmware. O máximo também limita a espera pela confirmação do retorno. A estabilidade exige permanência na faixa de ângulo durante várias amostras. Os números do ADC e o filtro do sensor flex não são usados.

### Como a IMU mede o movimento

- `WatchSensors` solicita aceleração e velocidade angular a cerca de 50 Hz. Usa o timestamp monotônico do giroscópio e descarta o par quando o acelerômetro estiver defasado em mais de 60 ms.
- `GravityFilter` integra a rotação do vetor de gravidade pelo giroscópio e corrige a estimativa com o acelerômetro quando a magnitude está próxima de 1 g. Uma interrupção superior a 250 ms força uma nova confirmação de extensão.
- `Calibration` usa duas poses estáveis para definir um arco de orientação. O ângulo projetado no plano do arco vira progresso normalizado de 0 a 1 entre as poses. A terceira etapa confirma um ciclo, observa as duas passagens intermediárias e ajusta a tolerância fora do plano. O diagnóstico pode mostrar valores além de 0% e 100%.
- `RepetitionCounter` usa progresso e trajetória para contar. `Session` coordena o fluxo, a persistência e os eventos de interface. Os módulos `core` e `app` separam a lógica Kotlin pura das integrações Android e Wear Compose.

### Limitações e validação física

A IMU mede orientação e movimento do pulso instrumentado. Ela não observa separadamente cotovelo, ombro, tronco ou outro braço e não mede o ângulo anatômico do cotovelo. Oscilar o tronco ou mover ombro e punho pode produzir uma trajetória semelhante. Supinação, pulseira frouxa, mudança de pegada, aceleração linear, giros em torno da vertical e curvas que se afastam do plano calibrado podem causar erros. Recalibre se trocar o relógio de braço ou mudar a pegada. A confirmação de 20%/80% usa bandas em torno das poses, sem exigir coincidência angular exata.

Os testes unitários em `core/src/test` usam **sequências sintéticas**. Eles exercitam os eventos do contador, os filtros e a calibração, sem estimar a precisão no Watch4. A suíte e o APK ficaram pendentes nesta sessão porque o terminal não encontrou JDK nem Android SDK e falhou ao resolver os hosts de download. Para um teste físico, compare uma série de 12 com contagem manual, faça movimentos parciais e repetições próximas, mude a posição do pulso de propósito, interrompa a série e confira se três pulsos ocorrem apenas ao atingir a meta. Use o diagnóstico para investigar divergências.

## Build no Windows

Abra esta pasta no Android Studio. Use JDK 17 para o Gradle ou configure um JDK 17 instalado para a toolchain. No SDK Manager instale Android SDK Platform 35, Build-Tools 35.0.0 e Platform-Tools. Se já tiver o `sdkmanager` no SDK padrão:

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

Abra **Diagnóstico** para amostras de aceleração, giro, progresso e estado em `RepCounter` a cada 500 ms. Mensagens de aceitação, rejeição e final de série são registradas durante o treino.

[SDK Manager](https://developer.android.com/tools/sdkmanager) · [Depuração Wear OS por Wi-Fi](https://developer.android.com/training/wearables/get-started/debug-wifi) · [Compose para Wear OS](https://developer.android.com/training/wearables/compose)
