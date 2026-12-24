# Compilar o app

Requisitos: JDK 21 e Android SDK. O Gradle Wrapper baixa o resto.

```
./gradlew :app:assembleDebug        # APK de teste
./gradlew :core:test                # protocolo, criptografia, sincronia, OBS, MIDI
./gradlew :app:testDebugUnitTest    # telas (imagens em app/build/telas)
./gradlew :app:connectedDebugAndroidTest   # num celular ou emulador
```

O GitHub Actions faz tudo isso a cada Pull Request. O APK fica em Actions > execução concluída > Artifacts.

## Assinatura das versões de teste

As versões de teste (debug) são assinadas com uma chave fixa, `signing/huntter-debug.p12` (senha `android`, alias `huntterdebug`). Assim, cada APK novo instala por cima do anterior, sem precisar desinstalar.

Essa chave é pública e serve **somente para testes**. A publicação na Play Store vai usar outra chave, secreta, que nunca deve ser enviada ao repositório.

## Assinatura de publicação

`./gradlew :app:bundleRelease` assina com a sua chave quando estas variáveis existem: `HUNTTER_KEYSTORE` (caminho), `HUNTTER_KEYSTORE_PASSWORD`, `HUNTTER_KEY_ALIAS` e `HUNTTER_KEY_PASSWORD`. Sem elas, o pacote sai sem assinatura. Guarde a chave fora do repositório e com cópia de segurança.

## Módulos

- `:app`: telas (Compose), serviço de som, Bluetooth, MIDI, USB.
- `:core`: Kotlin puro, sem Android: protocolo, sessão segura, sincronia de áudio, cliente do OBS, MIDI e regras de automação.
