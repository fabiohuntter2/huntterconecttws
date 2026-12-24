# Decisão 001: HUNTTER Link, áudio para dois dispositivos de qualquer marca

Data: 06/12/2026 · Status: **aprovada por Fabio Huntter**

## Objetivo do produto

No app HUNTTER CONNECT, o usuário escolhe **dois dispositivos de áudio (caixas ou fones), de qualquer marca ou modelo**, e o mesmo som toca nos dois ao mesmo tempo. Dentro do ecossistema HUNTTER, isso é obrigatório e não depende do celular nem da marca da caixa.

## Por que só o app não basta

- No Android, a conexão de áudio Bluetooth é controlada pelo sistema. Um app comum não pode abrir duas conexões de música (A2DP) com duas caixas.
- A maioria dos celulares manda música para um aparelho Bluetooth por vez. O Dual Audio da Samsung é uma função do fabricante, só em modelos compatíveis.
- Uma caixa de terceiros só executa o que o firmware dela permite. Nenhum app consegue obrigá-la a falar o Protocolo HUNTTER.

## Decisão

A obrigação fica num equipamento HUNTTER, o **HUNTTER Link**, e não na caixa de terceiros.

```
Celular (app HUNTTER CONNECT)
     │ Wi-Fi: Protocolo HUNTTER (autenticado, com relógio comum)
     ├──► HUNTTER Link 1 ──Bluetooth A2DP ou cabo P2──► dispositivo da marca A
     └──► HUNTTER Link 2 ──Bluetooth A2DP ou cabo P2──► dispositivo da marca B
```

- O **HUNTTER Link** é uma placa ESP32 com firmware HUNTTER.
- Ele recebe o áudio do app pelo Wi-Fi e entrega ao dispositivo comum como se fosse um celular, pelo Bluetooth A2DP (fonte), que é o perfil padrão de música, ou por cabo P2, usando um DAC.
- No app, o usuário escolhe os dispositivos, e cada Link se conecta ao seu.
- O Dual Audio da Samsung continua como opção auxiliar, sem o Link.

## Hardware escolhido para o protótipo

| Item | Qtd | Motivo |
|---|---|---|
| **ESP32-DevKitC com módulo ESP32-WROVER-E (8 MB PSRAM)** | 3 | **Precisa ser o ESP32 original**: ESP32-S3, C3 e C6 não têm Bluetooth Clássico (A2DP). **Precisa ser WROVER**, porque a memória PSRAM guarda o áudio em buffer; o WROOM não tem PSRAM. 2 Links + 1 reserva. |
| Módulo DAC I2S PCM5102A (saída P2) | 2 | Saída por cabo para caixas com entrada AUX, e base do plano B |
| Cabo USB de **dados** | 3 | Gravar o firmware e alimentar as placas |
| Caixas/fones Bluetooth de marcas diferentes | 2 | Os do próprio Fabio |

Cuidado na compra: anúncios de "ESP32-S3 N16R8" aparecem junto nas buscas, mas **não servem** (não têm Bluetooth Clássico).

## Riscos e como serão tratados

1. **Wi-Fi e Bluetooth no mesmo rádio.** O ESP32 tem um único rádio de 2,4 GHz, dividido no tempo entre Wi-Fi e Bluetooth. Há relatos de cortes no áudio Bluetooth com tráfego Wi-Fi intenso. O projeto aberto squeezelite-esp32 faz Wi-Fi → caixa Bluetooth em placas WROVER, o que indica que é viável, mas o primeiro teste precisa provar isso.
   - **Plano B:** o ESP32 entrega o áudio pelo DAC (I2S) a um transmissor Bluetooth dedicado, e o rádio do ESP32 fica só com o Wi-Fi.
2. **Sincronia entre marcas diferentes.** Cada caixa tem um atraso próprio no Bluetooth, normalmente de 0,1 a 0,3 s, e diferente entre modelos. Os Links tocam pelo mesmo relógio, e o app terá uma **calibração por dispositivo** (ajuste do atraso) para eliminar o eco.
3. **Origem do áudio.** Músicas tocadas pelo próprio app funcionam sempre. O áudio de outros apps exige captura com autorização do usuário (Android 10+), e muitos apps de streaming a bloqueiam. Isso é uma regra do Android e desses apps.
4. **Atraso total.** Será de algumas centenas de milissegundos. Serve para música, mas não para vídeo com fala.

## Plano revisado

| # | Etapa | Entrega verificável | Complexidade |
|---|---|---|---|
| 0 | Consertar a compilação (PR #1) | CI verde + APK no celular | Baixa |
| 1 | **Prova de viabilidade do Link** | 1 ESP32 recebe áudio pelo Wi-Fi e toca numa caixa Bluetooth comum por 30 min sem cortes. Se falhar → plano B | Média |
| 2 | Dois Links + sincronia | 2 caixas de marcas diferentes tocando juntas; diferença medida e corrigida pela calibração | Alta |
| 3 | Protocolo HUNTTER v0 + pareamento seguro | App descobre os Links, o usuário autoriza, os comandos são autenticados | Alta |
| 4 | App: tela "Escolher 2 dispositivos" | No app: escolher os Links e as caixas, tocar, volume, calibrar | Média |
| 5 | Captura do áudio de outros apps | Onde o Android e o app de origem permitirem | Média |
| 6 | Atualização de firmware segura (OTA assinada) | Link só aceita firmware HUNTTER assinado | Alta |

Toda etapa termina com o APK instalado no celular do Fabio para teste.

## Atualização de 24/12/2026: um celular também pode ser o Link

A versão 1.0.0 tem o **Modo Link**: um segundo Android com o app recebe o som pelo Wi-Fi e toca na caixa ligada a ele. As etapas 2 a 5 passam a existir em software, sem esperar a placa. O próprio celular central também é um destino, então **dois celulares bastam para duas caixas**.

| Etapa | Situação |
|---|---|
| 1, 6 (ESP32 e atualização de firmware) | Pendentes: exigem a placa na mão |
| 2 (sincronia) | Pronta e testada em simulação; falta medir com caixas reais |
| 3 (protocolo e pareamento) | Pronta |
| 4 (escolher destinos, volume, calibração) | Pronta |
| 5 (som de outros apps) | Pronta (Android 10+); depende de o app de origem permitir |

## Fontes consultadas

- squeezelite-esp32 (exige WROVER com PSRAM; saída para caixa Bluetooth): https://github.com/sle118/squeezelite-esp32
- Espressif: coexistência Wi-Fi/Bluetooth no ESP32: https://docs.espressif.com/projects/esp-faq/en/latest/software-framework/coexistence.html
- Relato de cortes A2DP com Wi-Fi: https://esp32.com/viewtopic.php?p=27914
- Bluetooth Clássico só no ESP32 original: https://applied-ee.github.io/embedded/docs/audio-projects/bluetooth-audio/bluetooth-classic-overview/
