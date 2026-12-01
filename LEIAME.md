# Astra OBD — app Android próprio (cabo KKL / K-Line)

Lê parâmetros do motor do Astra 99 pela linha K (pino 7 do OBD2) usando o seu cabo KKL ligado ao celular por um adaptador **OTG**.

## O que o app faz
- **Conectar KKL**: inicialização lenta de 5 baud (endereço 0x33), ISO 9141-2 ou KWP2000 (automático ou escolhido na lista).
- **Tempo real** (modo 01): rotação, velocidade, temperatura do motor, ar de admissão, MAP, borboleta, carga, avanço, correções de combustível, lambda B1S1 e tensão da bateria. Só aparecem os que a ECU informa que suporta.
- **Falhas**: lê os códigos de falha (DTC). **Apagar**: limpa a memória de falhas (pede confirmação).
- **Demo**: valores simulados para testar a tela sem o carro.
- **Endereço da ECU e tipo de início**: campo de endereço (hex, padrão 33) e início por 5 baud ou fast init.
- **Autodetectar**: testa em sequência os endereços 33/10/11/01 no baud escolhido e no outro baud usual (10400 ou 9600), mais fast init, até a ECU responder (cerca de 1 minuto). A combinação que funcionar fica salva.
- **Baud manual**: campo numérico na tela (padrão 10400) e uma lista de predefinições (10400, 9600, 4800, 19200...). O valor fica salvo. A inicialização de 5 baud é sempre a 5 bps; o baud ajustado vale para a comunicação depois dela.
- **Terminal** (botão na tela principal): abre a porta serial sem iniciar a ECU e abre a tela RX / TX com um painel para **enviar o que você quiser**: bytes em hex (com ou sem checksum automático, com atraso entre bytes), predefinidos (StartCommunication, OBD 01 00, ...), repetição a cada N ms, break de N ms, endereço a 5 baud e troca de baud na hora. Tudo o que chega aparece como RX.
- **RX / TX** (botão na tela principal): tela separada com os bytes enviados (azul) e recebidos (verde) em tempo real, com horário. Tem Pausar, Copiar, Enviar (compartilhar) e Limpar.

## Como gerar o APK (escolha um caminho)

### Caminho A — sem instalar nada (GitHub)
1. Crie uma conta gratuita em github.com e um repositório novo (pode ser privado).
2. Envie **todo o conteúdo desta pasta** para o repositório (inclusive a pasta `.github`). Pelo site: *Add file > Upload files*.
3. Abra a aba **Actions**, escolha **Build APK** e clique em **Run workflow** (ele também roda sozinho a cada envio).
4. Quando terminar (uns 5 a 10 minutos), abra a execução e baixe o arquivo **AstraOBD-apk**. Dentro dele está o `app-debug.apk`.

### Caminho B — Android Studio
1. Instale o Android Studio e abra esta pasta (*Open*). Aceite instalar o que ele pedir (SDK e Gradle).
2. Menu *Build > Build APK(s)*. O arquivo fica em `app/build/outputs/apk/debug/app-debug.apk`.

## Instalar no celular
1. Copie o `app-debug.apk` para o celular e abra o arquivo.
2. Permita "instalar apps de fontes desconhecidas" quando o Android pedir.

## Usar no carro
1. Cabo KKL no conector OBD2 do carro e no celular (adaptador OTG). **Ignição ligada.**
2. Abra o app, toque em **Conectar KKL** e autorize o acesso USB. Se pedir, toque em **Conectar KKL** de novo.
3. Aguarde cerca de 4 segundos da inicialização. O status mostra o protocolo encontrado.

## Se não conectar
- "Nenhum cabo USB": o celular precisa suportar OTG; teste outro adaptador ou cabo.
- "A ECU não respondeu (sem 0x55)": confirme ignição ligada, cabo bem encaixado e se o cabo realmente liga o pino 7 (K-Line). Cabos com chip CH340 baratos às vezes não aceitam a inicialização de 5 baud.
- "Este cabo USB não permite a inicialização de 5 baud": o chip do cabo não suporta o comando de break; o app precisaria de outro caminho (ELM327).
- Abra a tela **RX / TX**, toque em **Copiar** e mande o texto para eu ajustar.

## Limitações desta primeira versão
- Feito sem poder testar no carro nem compilar no ambiente em que foi escrito: pode haver ajustes na primeira compilação.
- Só lê modo 01 (tempo real), modo 03 (falhas) e modo 04 (apagar), padrão OBD2 genérico. Dados específicos da Opel/GM (outras centrais, como ABS e airbag) não estão incluídos.
- Com mais de 3 falhas, só aparecem as do primeiro pacote de resposta.
- O baud padrão é 10400. Se a ECU não responder, tente 9600 no campo Baud.
