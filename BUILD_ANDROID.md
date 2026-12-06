# Android build

GitHub Actions compiles the debug APK automatically. Open Actions, select the latest Android APK run, and download the HUNTTER-CONNECT-Android-APK artifact after it succeeds.

This debug APK is for testing; Play Store release requires a separately configured signing key and device testing.

## Assinatura das versões de teste

As versões de teste (debug) são assinadas com uma chave fixa, `signing/huntter-debug.p12` (senha `android`, alias `huntterdebug`). Assim, cada APK novo instala por cima do anterior, sem precisar desinstalar.

Essa chave é pública e serve **somente para testes**. A publicação na Play Store vai usar outra chave, secreta, que nunca deve ser enviada ao repositório.

## Módulos

- `:app`: o aplicativo Android (telas, Bluetooth, atalhos).
- `:core`: HUNTTER CORE, em Kotlin puro, sem Android. Hoje contém o **quadro do Protocolo HUNTTER v0** (`docs/PROTOCOLO_HUNTTER_v0.md`, seção 5) e seus testes. O CI roda `gradle :core:test` antes de gerar o APK.
