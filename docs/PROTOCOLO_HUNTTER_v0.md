# Protocolo HUNTTER v0: especificação

Status: **implementado em Kotlin (`:core`) e no app; firmware ESP32 pendente** · Criado em 06/12/2026, revisado em 24/12/2026
Escopo: só o necessário para o primeiro objetivo (dois dispositivos HUNTTER se identificam, o usuário autoriza, trocam mensagens autenticadas, um envia comandos e recebe confirmação e estado). O áudio foi acrescentado na versão 1.0.0 do app (§13).

A §13 descreve o que a implementação fechou ou mudou em relação ao rascunho; onde houver diferença, **vale a §13**. Os itens **[A VALIDAR]** restantes dependem do ESP32.

---

## 1. Papéis

| Papel | Exemplo | O que faz |
|---|---|---|
| **Controller** | App HUNTTER CONNECT (Android) | Descobre, pareia, envia comandos, recebe estado |
| **Node** | HUNTTER Link (ESP32) | Anuncia-se, aceita pareamento, executa comandos, reporta estado |

Dois Nodes também precisam conversar entre si (Node↔Node, Etapa 5). Nesse caso um deles assume o papel de Controller naquela sessão. O protocolo é o mesmo.

## 2. Camadas

```
┌───────────────────────────────┐
│ Comandos e estado (aplicação) │  §8
├───────────────────────────────┤
│ Sessão segura (cifra + selo)  │  §7
├───────────────────────────────┤
│ Pareamento (autorização)      │  §6
├───────────────────────────────┤
│ Quadro (frame) HUNTTER        │  §5
├───────────────────────────────┤
│ Transporte: BLE | Wi-Fi | USB │  §4   (HUNTTER LINK)
└───────────────────────────────┘
```

A segurança está **na camada HUNTTER**, e não no pareamento do Bluetooth do sistema, porque Wi-Fi e USB não têm esse pareamento. Assim o mesmo protocolo vale nos três transportes.

## 3. Identidade

Cada Node e cada Controller tem:

- **Chave de identidade**: par **Ed25519**, gerado no aparelho, nunca sai dele. A chave privada fica em área protegida (Android Keystore no app; armazenamento cifrado/eFuse no ESP32, quando o hardware permitir).
- **`device_id`**: 16 bytes = os 16 primeiros bytes de SHA-256 da chave pública de identidade. Não é segredo; identifica o aparelho.
- **Metadados** (apenas informativos, nunca usados para decidir confiança): modelo, versão do firmware, versão do protocolo, lista de capacidades.

Regra: **descoberta não concede controle.** Saber o `device_id` não dá nenhuma permissão.

## 4. Transportes

| Transporte | Uso no v0 | Observações |
|---|---|---|
| **BLE** | Descoberta, pareamento, comandos e estado | Limite de ~20 bytes por pacote no padrão; com MTU negociado, até ~240. O quadro precisa caber em pacotes pequenos (§5) |
| **Wi-Fi (TCP)** | Mesmas mensagens, mais rápido; base do áudio (futuro) | Porta e descoberta (mDNS) definidas na Etapa 3 |
| **USB** | Fora do v0 | Reservado |

**Anúncio BLE (descoberta):** o Node anuncia um **UUID de serviço HUNTTER** próprio (gerado uma vez e fixado em `docs/`; **[A VALIDAR]**: gerar o UUID definitivo na Etapa 3) e um nome curto. Usar UUID de serviço evita o código de empresa pago do Bluetooth SIG. O app filtra a busca BLE **só** por esse UUID, e por isso deixa de listar aparelhos aleatórios.

O anúncio contém apenas: UUID do serviço, versão do protocolo, e se o Node está **aceitando pareamento** (bit). Nada de segredo, nada que permita rastrear o aparelho por muito tempo **[A VALIDAR]**: avaliar endereço BLE aleatório rotativo.

## 5. Quadro (frame)

Todas as mensagens têm o mesmo formato, em qualquer transporte. Inteiros em **little-endian**.

```
offset  tamanho  campo
0       1        versão do protocolo (0x00 = v0)
1       1        tipo (§5.1)
2       2        comprimento do corpo (N), máx. 1024 no v0
4       N        corpo
4+N     0 | 16   selo de autenticação (apenas em mensagens da sessão segura)
```

Em BLE, o quadro é fragmentado em pacotes do tamanho do MTU e remontado do outro lado. O comprimento no cabeçalho diz quando o quadro terminou. Quadro com versão desconhecida, tipo inválido, ou comprimento acima do limite é **descartado** e a conexão pode ser fechada.

### 5.1 Tipos

| Tipo | Nome | Camada |
|---|---|---|
| 0x01 | `HELLO` | descoberta/pareamento |
| 0x02 | `PAIR_REQUEST` | pareamento |
| 0x03 | `PAIR_RESPONSE` | pareamento |
| 0x04 | `PAIR_CONFIRM` | pareamento |
| 0x05 | `PAIR_RESULT` | pareamento |
| 0x10 | `SESSION_INIT` | sessão |
| 0x11 | `SESSION_ACCEPT` | sessão |
| 0x20 | `COMMAND` | aplicação (cifrado) |
| 0x21 | `RESPONSE` | aplicação (cifrado) |
| 0x22 | `EVENT` | aplicação (cifrado) |
| 0x7F | `ERROR` | qualquer |

## 6. Pareamento (autorização pelo usuário)

Objetivo: o usuário **autoriza explicitamente** que um Controller controle um Node, e os dois guardam a chave pública um do outro. Ataque a evitar: alguém no meio da conversa (man-in-the-middle) fingindo ser o Node.

Método: **troca de chaves + confirmação de código de 6 dígitos nos dois aparelhos** (SAS: Short Authentication String).

1. O Node entra em **modo de pareamento** por uma **ação física** (segurar um botão por 3 s; LED pisca). Fora desse modo, ele recusa `PAIR_REQUEST`. Modo de pareamento expira em **120 s**.
2. Controller envia `PAIR_REQUEST`: sua chave de identidade pública, uma chave **X25519 efêmera** e um nonce aleatório de 16 bytes.
3. Node responde `PAIR_RESPONSE`: sua chave de identidade pública, sua chave **X25519 efêmera** e seu nonce de 16 bytes.
4. Os dois calculam o segredo compartilhado X25519 e um **código de 6 dígitos** = derivado de `HKDF-SHA256` sobre (segredo compartilhado, as duas chaves de identidade, os dois nonces), reduzido a 6 dígitos decimais.
5. O **app mostra o código** e o **Node o mostra/indica** (display, ou o app pede ao usuário que confirme que o LED/tom correspondente foi dado; **[A VALIDAR]**: o ESP32 sem display não consegue mostrar 6 dígitos. Alternativas a decidir na Etapa 3: padrão de piscadas, código impresso na etiqueta com chave de pareamento por unidade, ou botão físico de confirmação).
6. O usuário confirma nos dois lados. Cada lado envia `PAIR_CONFIRM` com um **selo (MAC)** sobre toda a conversa de pareamento, usando uma chave derivada do segredo compartilhado.
7. Se os selos conferem, o `PAIR_RESULT` é positivo e cada lado **grava** a chave pública do outro (lista de aparelhos autorizados). Se algo falhar ou expirar, nada é gravado.

Revogação: o usuário remove o aparelho da lista no app (e o Node tem uma forma local de apagar todos os pareamentos: botão físico por 10 s, "reset de fábrica"). Mensagens de um aparelho revogado são recusadas.

Limite: um Node guarda até **8** Controllers autorizados no v0.

## 7. Sessão segura

Depois de pareados, toda conexão nova (BLE, Wi-Fi) abre uma **sessão** com chaves novas, sem pedir o usuário de novo.

1. Controller envia `SESSION_INIT`: seu `device_id`, uma chave **X25519 efêmera nova**, um nonce, e uma **assinatura Ed25519** de tudo isso com sua chave de identidade.
2. Node confere se o `device_id` está na lista de autorizados e a assinatura. Se não, responde `ERROR` e fecha.
3. Node responde `SESSION_ACCEPT` com a sua efêmera, nonce e assinatura Ed25519 (que cobre também os dados do Controller, para amarrar as duas pontas).
4. Os dois derivam, por **HKDF-SHA256**, duas chaves de 32 bytes (uma para cada direção) a partir do segredo X25519 e dos nonces.
5. A partir daí, todo `COMMAND`, `RESPONSE` e `EVENT` vai **cifrado e autenticado** com **ChaCha20-Poly1305** (selo de 16 bytes no fim do quadro). O cabeçalho do quadro entra como dado associado (autenticado, não cifrado).

**Anti-repetição:** cada direção tem um **contador de 64 bits** que começa em 0 e só cresce. O contador vira o nonce do ChaCha20-Poly1305. O receptor **recusa** qualquer mensagem com contador menor ou igual ao último aceito. Contador nunca é reutilizado numa mesma chave; ao chegar a 2^48, a sessão é encerrada e refeita.

**Sigilo futuro:** como as chaves efêmeras de cada sessão são descartadas, roubar uma chave de identidade depois não revela conversas antigas.

## 8. Comandos e estado (camada de aplicação)

O corpo (já decifrado) de `COMMAND`/`RESPONSE`/`EVENT` tem o formato:

```
0   2   id da mensagem (o RESPONSE repete o id do COMMAND)
2   2   código da operação (§8.1)
4   N   argumentos (formato fixo por operação)
```

### 8.1 Operações do v0 (mínimo para o primeiro objetivo)

| Código | Operação | Argumentos | Resposta |
|---|---|---|---|
| 0x0001 | `GET_INFO` | nenhum | modelo, firmware, versão do protocolo, capacidades |
| 0x0002 | `GET_STATE` | nenhum | estado atual (§8.2) |
| 0x0010 | `SET_LED` | 1 byte: 0 = desligado, 1 = ligado | `OK` |
| 0x0011 | `PING` | 4 bytes de eco | os mesmos 4 bytes |
| 0x0020 | `FORGET_PAIRING` | `device_id` do aparelho a revogar | `OK` |

`SET_LED` e `PING` existem para **provar a cadeia completa** (comando autenticado → execução → confirmação) antes de existir áudio. Comandos de áudio (volume, grupo, atraso de calibração) entram na Etapa 4 e 6.

`EVENT` (Node → Controller, sem pedido) informa mudança de estado, por exemplo, LED alterado localmente.

### 8.2 Estado do v0

`uptime_s` (4 bytes), `led` (1 byte), `pairing_mode` (1 byte), `paired_count` (1 byte). O estado cresce por versão do protocolo; campos novos só no fim.

### 8.3 Erros

| Código | Significado |
|---|---|
| 0x01 | versão não suportada |
| 0x02 | quadro inválido |
| 0x03 | não autorizado (não pareado) |
| 0x04 | autenticação falhou (selo/assinatura) |
| 0x05 | repetição (contador antigo) |
| 0x06 | operação desconhecida |
| 0x07 | argumentos inválidos |
| 0x08 | Node não está em modo de pareamento |
| 0x09 | limite de aparelhos pareados atingido |

Resposta de erro **nunca revela** por que a autenticação falhou além do código.

### 8.4 Formato exato das respostas e dos dados (fechado ao implementar o `:core`)

Inteiros em little-endian. O corpo do `RESPONSE` é `id (2) · operação (2) · status (1) · dados`. `status` = 0x00 quando deu certo; senão, um código de erro da tabela 8.3 e **sem dados**.

| Operação | Argumentos do `COMMAND` | Dados do `RESPONSE` (status 0) |
|---|---|---|
| `GET_INFO` | nenhum | `versão do protocolo (1)` · `firmware major (1), minor (1), patch (1)` · `capacidades (4, máscara de bits)` · `tamanho do modelo (1)` · `modelo (UTF-8, até 32 bytes)` |
| `GET_STATE` | nenhum | `uptime_s (4)` · `led (1)` · `pairing_mode (1)` · `paired_count (1)` |
| `SET_LED` | `valor (1)`: 0 ou 1 | nenhum |
| `PING` | `eco (4)` | os mesmos 4 bytes |
| `FORGET_PAIRING` | `device_id (16)` | nenhum |

Argumentos com tamanho ou valor fora do esperado geram erro `0x07`; operação desconhecida gera `0x06`.

## 9. Escolhas criptográficas e riscos de implementação

| Função | Escolha | Observação |
|---|---|---|
| Troca de chaves | X25519 | **[A VALIDAR]** disponibilidade no Android com `minSdk 26`: nativo só em versões recentes; nas antigas, é preciso uma biblioteca (por exemplo Tink ou BouncyCastle). Decidir ao implementar o `:core`. ESP32 (mbedTLS/ESP-IDF) suporta. |
| Assinatura | Ed25519 | mesma observação de disponibilidade |
| Derivação | HKDF-SHA256 | disponível nas duas pontas |
| Cifra + selo | ChaCha20-Poly1305 | **[A VALIDAR]** em Android antigo; alternativa: AES-256-GCM (aceleração por hardware no ESP32 e na maioria dos celulares) |

**Regra firme: não inventar criptografia.** Só primitivas padrão, de bibliotecas conhecidas, com **vetores de teste oficiais** (RFC 7748, RFC 8032, RFC 5869, RFC 8439). Os mesmos **vetores de teste do protocolo** serão usados pelo `:core` (Kotlin) e pelo firmware (C), para provar que os dois falam igual.

**Limites conhecidos do v0:**
1. O pareamento com SAS depende de o usuário **comparar o código de verdade**. Se o Node não tiver display, a alternativa escolhida (§6, passo 5) define a força real. Esse ponto precisa ser decidido antes da Etapa 3.
2. Chave de identidade no ESP32 sem proteção de hardware pode ser extraída por quem tiver acesso físico à placa. Para o protótipo é aceitável; para produto, habilitar **flash encryption e secure boot** do ESP32.
3. O v0 **não protege** contra negação de serviço (alguém bloqueando o rádio) nem contra análise de tráfego (tamanho e frequência das mensagens).
4. Não foi feita revisão por especialista em criptografia. **Antes de qualquer produto vendido**, o desenho e a implementação precisam ser revisados por uma.

## 10. Critérios de aceite do v0 (como saberemos que funciona)

Todos precisam passar, com a implementação no app e no ESP32 reais:

1. O app **lista só Nodes HUNTTER** (filtro pelo UUID), com nome, modelo e se está em modo de pareamento.
2. **Pareamento:** com o Node em modo de pareamento e o código confirmado, os dois gravam a chave um do outro. Com o código **errado** ou o tempo **expirado**, nada é gravado.
3. `GET_INFO`, `GET_STATE`, `SET_LED` e `PING` funcionam e voltam com confirmação.
4. **Mensagem adulterada** (1 bit trocado) é recusada, com erro `0x04`.
5. **Mensagem repetida** (reenvio de uma gravada) é recusada, com erro `0x05`.
6. **Controller não pareado** recebe `0x03` e não executa nada.
7. Depois de **revogar** o Controller, ele não consegue mais abrir sessão.
8. Os **vetores de teste** do protocolo dão o mesmo resultado em Kotlin e em C.
9. Reconexão: ao reconectar, a sessão se refaz sozinha, sem novo pareamento.

## 11. O que sai do v0 (de propósito)

Áudio e sincronização · atualização de firmware (OTA assinada) · USB · grupos de Nodes · nuvem · contas de usuário. Cada um terá o seu documento, quando a etapa chegar.

## 12. Decisões

1. **Confirmação do pareamento no Node sem tela: ACEITA por Fabio Huntter (06/12/2026).** No protótipo (ESP32 DevKit), o app mostra o código, o LED do Node pisca e o usuário aperta o **botão físico da placa** para confirmar. Isso garante presença física, mas é mais fraco que comparar um código nos dois lados; para produto, reavaliar (display, ou chave de pareamento por unidade).
2. **Limites (8 Controllers por Node, modo de pareamento de 120 s): valores propostos, sem objeção até agora.** Ficam como padrão do v0 e podem ser ajustados por teste.

## 13. Formato fechado na implementação (24/12/2026)

`tools/vetores_v0.py` é uma segunda implementação independente. Ela gera `core/src/test/resources/vetores-v0.txt`, que o `:core` confere a cada build. O firmware precisa reproduzir os mesmos bytes.

**Notação:** `|` é concatenação; `nome` = tamanho (1) + UTF-8 (até 32 bytes).

### 13.1 Correção de segurança no pareamento
O rascunho deixava um atacante no meio da conversa testar chaves até obter o mesmo código de 6 dígitos nos dois lados (cerca de 1 milhão de tentativas, viável em segundos). Agora o Controller **se compromete com o seu nonce antes de ver o do Node**, e o atacante só tem uma chance em um milhão por tentativa. Além disso, cada abertura do modo de pareamento aceita **uma única tentativa**.

| Ordem | Quadro | Corpo |
|---|---|---|
| 1 | `HELLO` (Node) | `device_id (16)` · `flags (1; bit 0 = aceitando pareamento)` · `nome` |
| 2 | `PAIR_REQUEST` | `identidade (32)` · `efêmera (32)` · `compromisso (32)` · `nome` |
| 3 | `PAIR_RESPONSE` | `identidade (32)` · `efêmera (32)` · `nonce (16)` · `nome` |
| 4 | `PAIR_REVEAL` (0x06, novo) | `nonce do Controller (16)` |
| 5 | `PAIR_CONFIRM` (Controller, depois Node) | `HMAC-SHA256 (32)` |
| 6 | `PAIR_RESULT` | `0` ou código de erro (1) |

- `compromisso = SHA256("HUNTTER v0 commit" | nonce | identidade | efêmera)`
- `conversa = SHA256(SHA256(corpo 2) | SHA256(corpo 3) | nonce do Controller)`
- `okm = HKDF-SHA256(X25519, salt = conversa, info = "HUNTTER v0 pair", 72 bytes)`
- código = `okm[0..8]` como inteiro sem sinal, módulo 1.000.000; chave do selo do Controller = `okm[8..40]`; do Node = `okm[40..72]`; selo = `HMAC(chave, conversa)`.

### 13.2 Sessão
- `SESSION_INIT` = `device_id (16)` · `efêmera (32)` · `nonce (16)` · `assinatura (64)` de `"HUNTTER v0 session init" | device_id | efêmera | nonce | device_id do Node`
- `SESSION_ACCEPT` = `efêmera (32)` · `nonce (16)` · `assinatura (64)` de `"HUNTTER v0 session accept" | SHA256(corpo do INIT) | efêmera | nonce | device_id do Node`
- `HKDF(X25519, salt = nonce C | nonce N, info = "HUNTTER v0 session" | SHA256(INIT | ACCEPT), 64)`: 32 bytes Controller→Node, 32 bytes Node→Controller.
- O corpo cifrado começa com o **contador (8)**, em claro e autenticado; o nonce do ChaCha20-Poly1305 é `4 zeros | contador`. É isso que permite responder `0x05` a uma repetição.
- `FORGET_PAIRING` só remove o próprio Controller. Os outros são removidos no Node. A revogação derruba sessões já abertas.
- Novo erro `0x0A`: recusado pelo usuário.

### 13.3 Transporte
TCP, porta 47800 (ou outra livre), anunciado por mDNS como `_huntter._tcp`, com `id` (device_id) e `v=0`. A descoberta por Wi-Fi substitui o BLE nesta versão, porque o áudio já exige Wi-Fi. O BLE continua reservado para configurar o Wi-Fi do ESP32.

### 13.4 Áudio
PCM 16 bits, 48 kHz, estéreo, blocos de 20 ms. Quadro `AUDIO` (0x30, cifrado, até 4096 bytes): `tocar_em (8, µs no relógio do Node)` · `PCM`.

| Código | Operação | Argumentos | Resposta |
|---|---|---|---|
| 0x0030 | `AUDIO_START` | nenhum | `OK`; esta sessão passa a ser a dona do áudio |
| 0x0031 | `AUDIO_STOP` | nenhum | `OK` |
| 0x0032 | `SET_VOLUME` | `0 a 100 (1)` | `OK` |
| 0x0033 | `SET_DELAY` | `ms a adiantar (2, com sinal, -500 a 500)` | `OK` |
| 0x0034 | `TIME_SYNC` | nenhum | `recebido (8)` · `respondido (8)`, em µs |
| 0x0035 | `GET_AUDIO` | nenhum | `tocando (1)` · `volume (1)` · `ajuste (2)` · `blocos atrasados (4)` · `erro de sincronia µs (4)` · `caixa (nome)` |

O Controller mede a diferença de relógio (como no NTP, usando a medida de menor ida e volta) e marca cada bloco com o instante de tocar. O Node corrige desvios pequenos esticando o som em até 0,5%, e os grandes de uma vez.

### 13.5 Critérios de aceite (§10)
Os itens 2 a 7 e 9 têm teste automático (`LinkTest`, `CryptoTest`), com rede TCP real entre as duas pontas em Kotlin. O item 1 é atendido por mDNS e precisa de teste em Wi-Fi real. O item 8 está pronto do lado Kotlin/Python; falta o C do ESP32. **Continua valendo:** antes de vender um produto, contratar revisão por especialista em criptografia.
