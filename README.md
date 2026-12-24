# HUNTTER CONNECT para Android

Central de áudio, controle e automação do ecossistema HUNTTER. Kotlin e Jetpack Compose, Android 8.0 ou mais novo.

## Versão 1.0.0

- **Som em várias caixas:** a mesma música neste celular e em outros Androids com o **Modo Link**, cada um com a sua caixa, de qualquer marca. Volume e ajuste de atraso por caixa.
- **Origem do som:** suas músicas ou o som de outros apps (Android 10+; apps que bloqueiam a captura saem mudos).
- **Pareamento seguro:** código de 6 dígitos nos dois aparelhos e tráfego cifrado. Sem servidor na internet.
- **OBS Studio:** cenas, live, gravação e mudo pelo servidor WebSocket que já vem no OBS 28+.
- **MIDI:** teclados e controladores por USB, com 16 pads na tela e monitor de mensagens.
- **Automações:** um Bluetooth que conecta, uma nota MIDI ou um botão disparam ações no OBS, na música ou nas caixas.
- **Aparelhos:** busca Bluetooth clássico e LE, pareamento e lista de acessórios USB.

### Tocar em duas caixas
1. Conecte uma caixa em cada celular e deixe os dois no mesmo Wi-Fi.
2. No segundo celular: **Som > Modo Link > Permitir pareamento**.
3. No principal: **Som > Adicionar um Link > Parear** e confira o código nos dois.
4. Marque os dois em **Onde tocar** e toque a música.
5. Se ouvir eco, use **Ajustar atraso** com o clique de teste.

### Limites
- O som sai com cerca de 0,7 s de atraso: serve para música, não para vídeo.
- Um celular não toca sozinho em duas caixas Bluetooth, exceto com o Dual Audio da Samsung.
- As automações funcionam com o app aberto, ou enquanto o som ou o Modo Link estiver ativo.
- O **HUNTTER Link em ESP32** ainda não tem firmware: depende da placa para ser testado (`docs/DECISAO_001_HUNTTER_LINK.md`).

Compilação e assinatura: `BUILD_ANDROID.md`. Protocolo: `docs/PROTOCOLO_HUNTTER_v0.md`.
