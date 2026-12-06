# HUNTTER CONNECT — Android

Central mobile em Kotlin para atalhos e descoberta de dispositivos.

## Versão 0.2.0

### Recursos disponíveis
- Painel mobile reorganizado com identidade visual escura.
- Solicitação de permissões Bluetooth conforme a versão do Android.
- Listagem de dispositivos Bluetooth já pareados.
- Busca de anúncios Bluetooth Low Energy (BLE) próximos por até 12 segundos.
- Abertura das configurações Bluetooth e Wi-Fi do Android.
- Atalho para o painel de saída de áudio; em aparelhos Samsung compatíveis, o usuário pode selecionar o Dual Audio pelo painel do sistema.
- Atalho para aplicativos de música instalados.
- Módulo de automações com atalhos rápidos para configurações do aparelho.

### Limites importantes
Os atalhos abrem recursos do próprio Android; não substituem uma integração nativa. O aplicativo não força o áudio para duas caixas, não conecta diretamente todo dispositivo Bluetooth, e ainda não controla OBS Studio, MIDI ou acessórios USB. Essas integrações exigem desenvolvimento específico, permissões e testes com os equipamentos compatíveis. A busca BLE não encontra necessariamente fones que não anunciam BLE.

## Compilação
O workflow em `.github/workflows/android-apk.yml` compila o APK de depuração a cada envio para `main`. O APK fica em Actions > execução concluída > Artifacts.

Esta versão ainda não é uma versão assinada para publicação na Play Store. A publicação exige chave de assinatura, testes em aparelhos reais, política de privacidade e revisão dos requisitos do Google Play.
