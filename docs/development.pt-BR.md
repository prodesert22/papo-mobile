# Desenvolvimento

[Read in English](development.md)

## Requisitos

- Um JDK, versão 17 ou mais nova, para iniciar o Gradle. O build em si usa o
  JDK 21 e o baixa quando ele não está instalado.
- O Android SDK. Aponte `ANDROID_HOME` para ele ou crie `local.properties` com
  `sdk.dir=/caminho/para/Android/Sdk`. O Gradle baixa os pacotes do SDK de que
  precisa, desde que as licenças do SDK estejam aceitas.

## Compilar e instalar

```sh
git clone https://github.com/prodesert22/papo-mobile.git
cd papo-mobile
./gradlew :androidApp:assembleDebug
adb install -r androidApp/build/outputs/apk/debug/androidApp-debug.apk
```

As notificações push com o app fechado precisam de `androidApp/google-services.json`,
a configuração do projeto Firebase do app. O arquivo não está no repositório (o
git o ignora). Sem ele o build funciona e o app roda com o push desligado; com ele
o Gradle aplica o plugin `google-services` sozinho. O CI o escreve a partir do
secret `GOOGLE_SERVICES_JSON`, quando ele existe. O app se registra com o ID do projeto
Firebase desse arquivo como `app_id`, então o servidor precisa ter o push ligado com a
credencial desse mesmo projeto. O backend falso só guarda o registro
(`/users/me/push-device`), sem mandar push nenhum; ele aceita qualquer `app_id`, a
menos que `FAKE_PUSH_APPS` liste os que aceitar.

A busca de GIFs e figurinhas da gaveta de emoji precisa de uma chave da API da KLIPY,
criada no [Partner Panel da KLIPY](https://partner.klipy.com/api-keys). Ponha-a no
`local.properties` como `papo.klipyApiKey=<chave>` ou na variável de ambiente
`KLIPY_API_KEY`; ela vai para o `BuildConfig` e nunca para o repositório. Sem ela o
build funciona e a gaveta tem só a aba de emoji até alguém salvar uma chave sua nas
configurações do app (**GIFs e figurinhas**). O workflow de release a lê do secret
`KLIPY_API_KEY` e avisa quando ele falta. Uma chave de teste permite cerca de 100
pedidos por minuto, divididos entre todos que usam o build.

## Verificações

```sh
./gradlew :shared:testAndroidHostTest          # testes de unidade
./gradlew :androidApp:lintDebug                # lint do Android
python3 -m unittest discover -s tools/tests    # testes do tools/release.py e do backend falso
tools/dev/run-device-tests.sh <serial>         # testes instrumentados em um aparelho
```

`adb devices` lista os seriais. Use o script para os testes instrumentados no
lugar de `connectedAndroidTest`: essa tarefa roda em todos os aparelhos
conectados e desinstala o app ao terminar.

## Servidores para testar

Num emulador, um servidor rodando no seu computador fica acessível em
`http://10.0.2.2:<porta>`. Sem servidor, `python3 tools/dev/fake_papo.py 8081`
sobe um falso que cobre login, chat de texto e busca de mensagens, com as
usuárias `ana` (`Senha@123`) e `bia` (`Senha@456`). Ele não substitui um
servidor de verdade e não tem chamadas de voz. Com `FAKE_PERMISSIONS=demo` ele também
tem cargos, permissões de canal e uma dona (`dona`, `Senha@000`); a docstring do
`fake_papo.py` descreve o cenário e como carregar o seu de um arquivo JSON.
`FAKE_VIDEO_DIR` aponta uma pasta de vídeos para semear (servidos com `Range`),
`FAKE_VIDEO_KBPS` limita a velocidade e `FAKE_VIDEO_401_ONCE=N` responde 401 ao
N-ésimo pedido de vídeo.
Uma mensagem com um link `https://videos.example.com/...` ganha um embed de vídeo cerca
de um segundo depois (`GET /embeds/{id}` e o relay `/embeds/{id}/video`, que serve um vídeo
semeado com `Range`), e `FAKE_RELAY_502=1` faz o relay responder 502. `FAKE_AUDIO_DIR`
semeia os áudios de uma pasta no canal `audio`, `FAKE_UPLOAD_KBPS` limita a velocidade dos
envios e `FAKE_YOUTUBE_ID` define o id do embed do YouTube semeado (um inventado por padrão,
que o YouTube responde como indisponível). Os canais `embeds` e `galeria` têm prévias de
links, GIFs, estados de moderação e mensagens com várias imagens e vídeos.

## Diagnóstico de chamadas

`adb shell setprop log.tag.PapoStats DEBUG` antes de entrar numa chamada faz o
app escrever no logcat, a cada dois segundos, uma linha por fluxo de áudio e de
vídeo com a resolução, os quadros por segundo, a taxa, o que limita a
qualidade, o codificador ou decodificador, os congelamentos, as contagens de
NACK e PLI, a perda e o tempo de ida e volta, e uma linha da conexão em uso
(tipos e protocolo dos candidatos, banda estimada). Leia com
`adb logcat -s PapoStats`. As linhas nunca levam endereços, portas, ids de
usuário nem credenciais. `adb shell setprop log.tag.PapoStats INFO` desliga na
próxima chamada.

## Diagnóstico do tempo real

`adb shell setprop log.tag.PapoWs DEBUG` faz o app escrever no logcat o que a
conexão em tempo real de cada conta faz: quando é ligada e desligada (o app
indo para o segundo plano e voltando), cada tentativa de conectar com o tempo
que levou, por que falhou (a classe do erro e, quando o servidor recusa o
handshake, o código HTTP), quanto o app espera até a tentativa seguinte, por
que uma conexão aberta fechou, e o código HTTP de cada renovação da sessão
(`POST /auth/refresh`). Cada linha começa com os primeiros caracteres do id
local da conta, sorteado no aparelho e que o servidor nunca vê. Leia com
`adb logcat -s PapoWs`. As linhas nunca levam cookies, endereços de servidor,
ids de usuário nem conteúdo de mensagem. A propriedade é lida a cada linha,
então dá para ligar com o app aberto; `adb shell setprop log.tag.PapoWs INFO`
desliga.

## iOS (experimental)

O app iOS fica em `iosApp/`. As telas são escritas em SwiftUI; tudo o que está abaixo
delas (contas, REST e WebSocket, os bancos cifrados, o armazenamento das conversas e os
ViewModels) é o mesmo código Kotlin do Android, compilado no framework estático
`Shared`. Ele só é compilado no macOS, com o Xcode e o
[XcodeGen](https://github.com/yonaskolb/XcodeGen) (`brew install xcodegen`):

```sh
iosApp/generate.sh                     # gera iosApp/Papo.xcodeproj a partir do project.yml
open iosApp/Papo.xcodeproj
```

Rode `iosApp/generate.sh` de novo depois de acrescentar ou remover arquivos do app.
Cada compilação do Xcode compila o framework Kotlin com o Gradle e converte as strings
de `shared/src/commonMain/composeResources` nos catálogos de strings do iOS com o
`tools/ios_strings.py`. Os bancos usam o SQLCipher do Swift Package Manager no lugar do
sqlite do sistema; o app se recusa a abrir um banco quando o SQLCipher não está ligado.

As verificações, também no macOS:

```sh
./gradlew :shared:iosSimulatorArm64Test   # testes Kotlin comuns e do iOS no simulador
xcodebuild test -project iosApp/Papo.xcodeproj -scheme Papo -destination 'platform=iOS Simulator,name=<iPhone>'
```

O esquema `PapoUITests` percorre o caminho principal (adicionar um servidor `http://`,
abrir um canal, tocar uma mensagem de voz e um vídeo, enviar uma mensagem) contra o backend
falso, semeado pelo `iosApp/scripts/seed_fake.py`; o
`.github/workflows/ios.yml` o liga, roda o caminho nos temas claro e escuro e guarda as
capturas. O mesmo workflow gera um `Papo-unsigned.ipa` sem assinatura para sideload, que
ferramentas como AltStore, SideStore ou Sideloader assinam com o Apple ID de quem instala.

Esta primeira versão tem servidores e contas, o bloqueio com Face ID, as listas de canais
e de conversas diretas, o chat de texto com imagens, arquivos e emojis do servidor, o
seletor de emoji para mensagens e reações, o perfil dos usuários com o botão da conversa
direta, a edição do próprio perfil e
as licenças de terceiros. A mídia no chat segue o Android: os vídeos tocam dentro da
mensagem, o áudio toca nela com o botão de velocidade e a barra no topo, as mensagens de
voz são gravadas no compositor, GIF, APNG e WebP animados se movem, o visualizador passa
pelas imagens da mensagem com zoom até 5× e salva em Fotos, e as imagens respeitam a
escolha do download automático para a rede atual.

A conversa também segue o Android: o compositor sugere menções e emojis no cursor,
formata o texto selecionado, escreve embeds, marca anexos como spoiler, aceita imagens
coladas e, num teclado físico, envia com Enter; as mensagens mostram a que respondem (o
toque vai até ela), os cartões de link, a marca de fixada e quem reagiu, e deslizar para
a esquerda responde enquanto o toque duplo faz o que os Ajustes escolheram. A linha de
quem está digitando, os separadores de dia, a lista de fixadas, os membros de um canal, o
nome e a descrição dele, o bloqueio pelo perfil e o próprio status vêm dos mesmos
ViewModels. Com uma chave da KLIPY (do build ou informada nos Ajustes) o botão de emoji
também oferece GIFs e figurinhas, e o avatar ou o banner escolhido passa pela tela de
recorte do `media/CropGeometry.kt`.
O início busca as mensagens no servidor com os filtros do Android, abre a caixa de
notificações, troca de conversa entre as contas (também com Cmd+K) e reabre a última
conversa da conta.
Os Ajustes têm o modo e as predefinições de tema do Android, os usuários bloqueados, a
troca de senha, o toque duplo, o download
automático por rede, a chave da KLIPY e a capa da prévia na lista de apps (o iOS não deixa
um app impedir capturas de tela); o idioma do app se escolhe nos Ajustes do próprio
iPhone, que lista português, inglês e espanhol para cada app.
As notificações são locais (`UNUserNotificationCenter`): o despacho comum, com as regras do
Android de silenciar, de nível e de conteúdo, mostra o que a sessão aberta recebe enquanto
o app está aberto ou nos poucos segundos que o iOS dá a ele em segundo plano, e o toque
abre a conversa na mensagem.

O AVFoundation não lê WebM nem Ogg, os contêineres das mensagens de voz que o web e o
Android gravam, então o `media/OpusContainers.kt` tira deles os pacotes Opus e o
decodificador do AudioToolbox no iOS os transforma em WAV na memória
(`iosApp/Papo/Platform/OpusWavDecoder.swift`). Nenhuma biblioteca Kotlin Multiplatform lê
esses contêineres, e as bibliotecas de mídia do iOS que leem (VLCKit, builds do FFmpeg) são
grandes e LGPL, para o único trabalho de ler uma faixa de áudio. O iOS não codifica Opus,
então as mensagens de voz gravadas no iOS são AAC (`audio_*.aac`), que os outros clientes
Papo tocam. O `:shared:exportLibraryDefinitions` lista as licenças a partir das
dependências do iOS, com o SQLCipher, que vem do Swift Package Manager, descrito em
`iosApp/aboutlibraries`.

O resto também segue o Android: fotos da câmera (mantidas na memória), duas colunas no
iPad, o nível de notificação de um canal, o apelido, a cor e os aparelhos conectados da
conta, o aviso de versão nova (o iOS não se instala sozinho, então ele abre a página da
versão), chamadas por WebRTC (stasel/WebRTC, um pacote Swift do libwebrtc do Google; veja
`shared/src/iosMain/.../platform/IosVoiceEngine.kt` e `iosApp/Papo/Platform/WebRtcBridge.swift`)
e as sete áreas de administração. Vídeos da câmera e da galeria podem ser comprimidos antes
do envio, os embeds do YouTube tocam dentro da mensagem (dados do WebKit só na memória),
"Compartilhar com o Papo" vem de uma Share Extension e as chamadas transmitem a tela por uma
Broadcast Upload Extension; as duas extensões só falam com o app pelo App Group, dentro da
exceção do iOS na regra 8 do `AGENTS.md`. O workflow de release também publica o `.ipa` sem
assinatura, com os entitlements gravados pelo `ldid` para o AltStore ou o SideStore
registrarem o App Group (cada extensão ocupa mais um App ID da conta de quem instala). Fora do
iOS: push (um app de sideload não tem APNs), buscar mensagens em segundo plano (decisão do
mantenedor) e o som do aparelho ao transmitir a tela. A barra de servidores no topo do
início mostra o ponto de não lidas e as menções de cada conta, troca de conta, reordena ao
arrastar e oferece as ações de servidor do Android ao segurar; os Ajustes editam as cores do
tema e dão a um servidor um tema próprio. Ainda não foi conferida num iPhone.

## Builds de release

O build de release é minificado e precisa de uma chave de assinatura; veja
[releases/README.md](../releases/README.md).

## Organização do projeto

`shared/` é o módulo Kotlin Multiplatform com quase todo o código, incluindo a
interface em Compose; `androidApp/` é o aplicativo Android e `iosApp/` o do iOS, com
telas próprias em SwiftUI sobre o código compartilhado. O contrato do serviço está em
[openapi.yml](../openapi.yml).

O [AGENTS.md](../AGENTS.md) (em inglês) descreve a organização em detalhe e as
regras para alterar o código.
