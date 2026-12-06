# HUNTTER CONNECT — Android

Aplicativo Android nativo em Kotlin para iniciar a central mobile HUNTTER CONNECT.

## Recursos incluídos nesta versão 0.1.0
- Interface mobile escura.
- Solicitação de permissões Bluetooth conforme a versão do Android.
- Listagem de dispositivos Bluetooth já pareados.
- Busca de anúncios Bluetooth Low Energy (BLE) próximos por até 12 segundos.
- Exibição do nome, endereço e intensidade do sinal quando informados.

## Limites desta versão
Esta é uma primeira versão de descoberta. Ela ainda não realiza pareamento, conexão de áudio A2DP, controle individual dos lados TWS ou integração com OBS, MIDI, USB, rede e automações. Muitos fones não anunciam BLE e podem não aparecer na busca; dispositivos pareados são exibidos separadamente.

## Compilar
Abra esta pasta no Android Studio recente, instale Android SDK Platform 35 e sincronize o Gradle. Para gerar o APK localmente use Build > Build Bundle(s) / APK(s) > Build APK(s).

## Compilação automática
O workflow em `.github/workflows/android-apk.yml` compila o APK a cada envio para `main` e permite execução manual. O arquivo APK fica disponível na seção Actions > execução concluída > Artifacts.

Não há APK assinado para publicação na Play Store nesta etapa. Para distribuição pública será necessário configurar uma chave de assinatura privada e testar em aparelhos reais.
