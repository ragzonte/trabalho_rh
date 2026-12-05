# 📺 Controle Aiwa

Controle remoto no celular para a **TV Aiwa 43"** com Android TV ou Google TV (as Smart TVs Aiwa
vendidas no Brasil). App Android independente, **não oficial** da Aiwa.

## Como usar

1. Ligue a TV e deixe o celular **no mesmo Wi-Fi** dela.
2. Abra o app e toque em **Parear com a TV**. O app procura a TV sozinho e pede o pareamento.
3. A TV mostra um **código de 6 caracteres** (números e letras de A a F). Digite no celular: ao
   completar o sexto caractere o app confirma sozinho.
4. Pronto: os botões do app comandam a TV. Das próximas vezes o app **conecta sozinho** ao abrir.

O código na tela da TV é obrigatório: é a segurança da própria TV, para que nenhum aparelho da
rede vire controle sem alguém ver a TV. O resto (achar a TV, pedir o pareamento, conferir o
código, conectar, reconectar) o botão faz sozinho.

Sem TV pareada, o app funciona em **modo simulação**: os botões comandam uma TV Aiwa de mentira
mostrada no alto da tela (liga, volume, mudo, canais, fontes, Netflix, YouTube...).

### Botões

Liga/desliga · Fonte · Google Assistente · Ajustes · teclado numérico · Guia · Info · Netflix ·
YouTube · Prime Video · Globoplay · direcional com OK · Voltar · Início · Menu · Volume ± ·
Mudo · Canal ± · voltar/play-pausa/avançar · teclas vermelha, verde, amarela e azul. Volume,
canal e as setas repetem enquanto o dedo fica no botão.

### Se o app não achar a TV

- Confira se a TV está ligada (ou em espera com a rede ativa) e no mesmo Wi-Fi do celular.
- O app procura primeiro pelo anúncio da TV na rede e, se o roteador bloquear esse anúncio,
  testa endereço por endereço. Se mesmo assim não achar, ele pergunta o **endereço IP** da TV:
  na TV, abra **Configurações › Rede e Internet ›** sua rede.
- Redes de visitantes e roteadores com "isolamento de clientes" impedem o celular de ver a TV.
- Se a TV foi resetada, o app avisa e pede para parear de novo (menu ⋮ › Parear com outra TV).

## Instalar

Baixe o `controle-aiwa.apk` no celular (Android 7 ou mais novo) e toque para instalar,
permitindo a instalação de apps desta fonte quando o Android pedir.

## Como funciona por dentro

As TVs com Android TV/Google TV aceitam o protocolo de controle remoto **v2** do Google (o mesmo
do app Google TV), por TLS na rede local:

| Porta | Para quê |
|---|---|
| 6467 | Pareamento ("polo"): o celular pede, a TV mostra o código, o celular prova que viu o código |
| 6466 | Controle: teclas (códigos de tecla do Android), abrir apps por link, "ainda está aí?" a cada 5 s |

- O celular tem um certificado próprio, criado uma vez no **AndroidKeyStore** (a chave não sai do
  aparelho). É esse certificado que a TV passa a reconhecer depois do código.
- O segredo do pareamento é `SHA-256(módulo e expoente da chave do celular, módulo e expoente da
  chave da TV, 2 últimos bytes do código)`; o 1º byte do código confere o hash, então código
  digitado errado é detectado antes de ir para a TV.
- O certificado da TV é auto-assinado. No pareamento o app guarda a impressão digital dele e, nas
  conexões seguintes, só aceita a TV com aquela impressão digital.
- A TV é achada pelo anúncio mDNS `_androidtvremote2._tcp` ou, sem ele, testando a porta 6466 nos
  endereços da rede do celular.
- O app não usa a internet: só a rede local. Não pede localização nem outras permissões.

Código: `android/app/src/main/java/com/controleaiwa/`
- `tv/` — protocolo, sem dependência do Android: `Proto` (protobuf mínimo), `PairingSession`,
  `RemoteSession`, `TvConnector` (TLS, impressão digital, erros com motivo), `Keys`, `VirtualTv`.
- `app/` — `MainActivity` (o controle), `TvController` (procura, pareia, conecta, reconecta),
  `TvFinder` (mDNS e varredura), `AndroidIdentity` (certificado no AndroidKeyStore), `TvStore`.

## Desenvolvimento

```bash
cd controle-aiwa/android
./gradlew testDebugUnitTest lintDebug assembleDebug
```

Os testes conferem byte a byte as mensagens com as geradas pelas definições protobuf oficiais do
protocolo, fazem pareamento e controle de ponta a ponta por TLS contra uma TV de mentira (inclusive
celular não pareado, TV trocada no mesmo endereço e TV fora do ar) e abrem a tela com Robolectric.

### O que foi testado (e o que não foi)

- ✅ Testes de unidade e de ponta a ponta (22), lint sem erros.
- ✅ No emulador Android 11, com o APK final, contra uma TV de mentira na rede: o botão achou a
  TV sozinho, o pareamento por TLS com o certificado do AndroidKeyStore funcionou, código errado
  foi recusado com explicação, as teclas e os apps chegaram com os códigos certos, o app reconectou
  sozinho ao reabrir e avisou quando a TV "esqueceu" o celular.
- ⚠️ **Não foi testado numa TV Aiwa de verdade** (não havia uma disponível). O protocolo é o
  mesmo que o app Google TV usa com qualquer Android TV/Google TV, mas modelos com outro sistema
  (por exemplo Roku TV ou VIDAA) não funcionam com este app.
