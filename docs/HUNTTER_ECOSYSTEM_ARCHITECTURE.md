# HUNTTER CONNECT — Arquitetura do ecossistema

## Visão do produto

O HUNTTER CONNECT é a central de um ecossistema próprio de dispositivos e comunicação. O aplicativo Android é uma interface de gerenciamento; não é o ecossistema inteiro.

O primeiro equipamento próprio será um sistema de áudio HUNTTER TWS, acompanhado da central de controle. A arquitetura deve permitir incorporar outros equipamentos sem recomeçar o projeto.

## Princípios

1. Identidade HUNTTER por dispositivo: identificador único, modelo, versão de firmware e capacidades anunciadas.
2. Pareamento e confiança: descoberta não concede controle. O usuário precisa autorizar e revogar dispositivos.
3. Protocolo independente da interface: comandos, respostas, eventos e erros pertencem ao protocolo, não às telas Android.
4. Transporte modular: BLE para descoberta, provisionamento e comandos de baixo consumo; Wi-Fi para áudio/dados de maior volume; USB quando o hardware suportar.
5. Compatibilidade explícita: cada dispositivo informa quais funções suporta. Não prometer controle universal de equipamentos Bluetooth de terceiros.
6. Segurança desde o início: autenticação entre dispositivos, chaves por dispositivo, proteção contra repetição de comandos e atualização segura de firmware.

## Arquitetura lógica

- HUNTTER CORE: identidade, autorização, sessão, descoberta, mensagens e eventos.
- HUNTTER LINK: adaptadores de transporte BLE, Wi-Fi e USB.
- HUNTTER AUDIO: grupos de áudio, seleção de fontes, volume, estado e sincronização.
- HUNTTER CONTROL: cadastro, estado, permissões e atualização dos equipamentos.
- HUNTTER STUDIO: futura integração com MIDI, OBS Studio e ferramentas de produção.

## Primeiro produto: HUNTTER AUDIO

A primeira entrega de hardware/software deve validar:
- uma unidade central/controladora HUNTTER;
- pelo menos um receptor/alto-falante compatível;
- descoberta e identificação;
- pareamento seguro;
- envio de comandos e confirmação de estado;
- reprodução e sincronização de áudio entre unidades compatíveis.

A definição do hardware, chipset, codec, topologia de rádio e firmware precisa preceder qualquer promessa de áudio TWS proprietário. Um aplicativo Android sozinho não transforma caixas Bluetooth comuns em dispositivos compatíveis com o protocolo HUNTTER.

## Plano de desenvolvimento

### Fase 0 — Especificação
Definir os papéis dos dispositivos, casos de uso, comandos, eventos, segurança, requisitos de latência e critérios de teste.

### Fase 1 — Protótipo do protocolo
Implementar descoberta BLE, identidade HUNTTER, pareamento/autorização e troca de mensagens entre dois protótipos de desenvolvimento. Nesta fase, ainda não prometer áudio sincronizado.

### Fase 2 — Protótipo de áudio
Escolher hardware e firmware capazes de transportar áudio e sincronizar dois ou mais receptores. Medir latência, estabilidade, alcance, reconexão e consumo.

### Fase 3 — Aplicativo central
Construir telas reais de adicionar dispositivo, autorizar, organizar grupos, monitorar estado e atualizar firmware. O app deve consumir o HUNTTER CORE, não ser um conjunto de atalhos do Android.

### Fase 4 — Expansão
Adicionar MIDI, OBS Studio, USB, computadores e automações como módulos independentes.

## Limites e decisões técnicas

- Bluetooth Dual Audio da Samsung é um recurso do sistema/fabricante e pode continuar como compatibilidade auxiliar; não é o protocolo proprietário HUNTTER.
- BLE é adequado para descoberta e controle, mas não deve ser tratado como solução automática para áudio de alta qualidade e baixa latência.
- Áudio próprio multi-receptor exige hardware/firmware compatível, escolha de codec/transporte e sincronização cuidadosamente testada.
- Equipamentos Bluetooth de terceiros só poderão oferecer as funções permitidas pelos seus perfis, firmware e pelo Android.

## Critério de sucesso do primeiro protótipo

Dois dispositivos HUNTTER de desenvolvimento conseguem se identificar, passar por autorização, trocar comandos autenticados e reportar estado de forma confiável. Em seguida, o protótipo de áudio demonstra reprodução sincronizada dentro de limites de latência definidos por testes reais.
