# Recursos

[Read in English](features.md)

O que a versão atual do Papo Mobile faz e o que ainda não faz. As notas de cada
versão, em [releases/](../releases/) (em inglês), descrevem o que mudou nela.

## Servidores e contas

- Vários servidores, cada um com o próprio endereço, e várias contas no mesmo
  servidor. Cada conta tem a própria sessão, histórico e mídia.
- Apelido e cor para cada conta, para diferenciá-las.
- Servidores fechados, que pedem a senha do servidor antes do login.
- Sessões que se renovam sozinhas e uma lista de dispositivos conectados para
  encerrar sessões.
- As informações do servidor nas configurações da conta: nome, ícone, se é
  público ou fechado, dono, quantos membros, canais e cargos tem, e quando foi
  criado. "Copiar endereço" copia o endereço completo do servidor, com
  `http://` ou `https://`, para colar ao adicionar o servidor em outro
  aparelho. Sem conexão, a tela mostra o que já sabia e o botão "Tentar de
  novo".
- Troca de senha pelas configurações da conta, ou redefinição por um link na
  tela de entrada (**Redefinir senha com um link**): cole o link que o dono do
  servidor gerou, ou só o token dele, e escolha a senha nova. O app tira o token
  do link e o envia só ao servidor em que você está entrando, que a tela nomeia.
  O endereço do link não precisa ser o dele (links podem levar o endereço de um
  site); quando é o servidor de outra conta sua, o app mostra os dois e pede
  confirmação antes de enviar. Redefinir encerra todas as sessões da conta,
  então outro celular, ou este, mostra **Sessão encerrada** e pede a senha de
  novo.
- Troca rápida que acha qualquer conversa de qualquer uma das suas contas, com
  menções e conversas não lidas primeiro.
- Configurações em listas com um resumo curto de cada item, como as do próprio
  Android: a engrenagem no pé da barra de servidores abre as configurações do
  app e o menu no topo da lista de canais abre as configurações do servidor da
  conta. A barra de servidores mostra o seu avatar em cada conta e um ícone de
  desconectado no servidor sem conexão, que também aparece ao lado do nome dele
  acima da lista de canais.
- Segure um servidor na barra de servidores e arraste para cima ou para baixo
  para pôr os servidores na sua ordem, que fica depois de fechar o app. Soltar
  sem mover abre a folha dele, como a de um canal, que fecha quando você sai do
  app ou bloqueia o celular:
  - "Marcar como lido", só quando há algo novo, marca como lidos todos os
    canais e conversas diretas da conta com algo novo, um pedido por conversa.
    O servidor não tem um pedido que leia tudo de uma vez; se um falha, o resto
    fica como estava e nada é repetido sozinho.
  - "Notificações do servidor" abre as notificações da conta: nível, silêncio
    e menções.
  - "Silenciar servidor" silencia o servidor de 15 minutos a 24 horas ou até
    reativar, com "Reativar" enquanto ele está silenciado.
  - "Sair do servidor" sai da conta e apaga as mensagens e a mídia dela do
    aparelho, mas mantém o servidor na barra, com o apelido e a cor, para entrar
    de novo por ali ("Entrar de novo").
  - "Apagar servidor" sai da conta e também tira o servidor da barra.

  Leitores de tela ganham as ações "Mover para cima" e "Mover para baixo" e
  abrem a folha com a ação de segurar. As configurações do servidor têm os
  mesmos "Sair desta conta" e "Apagar servidor".
- Sem conexão, a conversa abre com as mensagens guardadas no aparelho. Uma que
  o aparelho ainda não baixou avisa que não há conexão com o servidor e oferece
  "Tentar reconectar"; as mensagens dela chegam sozinhas quando a conexão volta.
- O tempo real reconecta sozinho, esperando de 2 a 30 segundos entre as
  tentativas, e o botão do aviso acima da lista de canais tenta na hora. A conversa aberta busca o que perdeu quando o app volta para a tela e
  depois de cada reconexão.
- O app controla o ritmo dos próprios pedidos a cada servidor (uma rajada de
  25, depois 10 por segundo), para ficar abaixo do limite de pedidos do
  servidor, e renova a sessão algumas horas antes de ela vencer.

## Privacidade no aparelho

- Bloqueie o app com a digital ou com o bloqueio de tela do celular. A chave que
  abre os dados guardados fica no hardware seguro do celular.
- Contas, sessões, mensagens, rascunhos e mídia em cache ficam cifrados e fora
  dos backups do aparelho.
- Bloqueio na hora ou 1, 5 ou 15 minutos ou uma hora depois de sair do app.
- Permita ou bloqueie capturas e gravação de tela, o que também esconde as
  conversas na lista de apps recentes, com ou sem o bloqueio do app.
- Escolha o que as notificações mostram: tudo, nada na tela de bloqueio do
  celular, ou só "Nova mensagem" em todo lugar. As notificações push seguem a
  mesma escolha, além da configuração de prévia do servidor.
- O celular guarda só as 120 mensagens mais novas das 3 conversas, canais ou
  mensagens diretas, que você abriu por último em cada conta, com as imagens,
  os GIFs e as capas de vídeo delas. Vídeos nunca são guardados. O resto do
  histórico sai do celular e vem do servidor quando você abre a conversa.
- O player do YouTube dentro do app é a única exceção: enquanto ele está aberto,
  o componente web do celular guarda cookies e cache sem cifrar na pasta do app.
  Eles são apagados quando o player fecha e quando o app trava; algumas bases
  vazias com o nome do YouTube ficam até a próxima vez que o app abrir.
- As abas de GIFs e figurinhas falam com a KLIPY direto do celular, não pelo
  seu servidor, e só depois que você abre uma delas: a KLIPY vê o endereço do
  celular e o que você busca, nunca suas contas, servidores ou mensagens. Enviar
  um item avisa à KLIPY qual foi enviado, com um número aleatório sorteado cada
  vez que o app abre. As prévias ficam só na memória, nunca no armazenamento do celular.

## Armazenamento e dados

- Escolha o que as conversas baixam sozinhas em cada rede, como no WhatsApp, em
  **Armazenamento e dados** (nas configurações do app): **Com dados móveis**,
  **Com Wi-Fi** e **Em roaming**, cada uma com fotos e GIFs, capas de vídeos e
  prévias de links. Por padrão o Wi-Fi baixa tudo, os dados móveis baixam fotos
  e prévias de links, e o roaming não baixa nada. Um Wi-Fi que o Android marca
  como limitado (o roteador de um celular, por exemplo) conta como dados móveis,
  e sem rede vale a escolha dos dados móveis. A tela mostra em que rede o
  celular está agora.
- O que não baixa sozinho mostra o quadro com um botão de baixar e, nos anexos,
  o tamanho do arquivo; um toque baixa ali mesmo. Um vídeo sem capa mostra o
  tamanho, e o botão de tocar ainda o toca. O que já está no celular aparece em
  qualquer rede, e passar para uma rede que permite baixa o resto sozinho.

## Aparência

- Um tema para o app inteiro: seguir o sistema, claro, escuro ou OLED, com
  fundo e áreas da lista em preto para economizar energia em telas OLED. Seis
  predefinições (Papo, Oceano, Floresta, Ametista, Âmbar e Rosa) e uma prévia
  ao vivo da lista de canais e de uma conversa.
- Mude cada cor de um tema (destaque, fundo, áreas da lista, barra de
  servidores, texto, texto secundário, menções e o destaque da menção) com uma
  roda de cores, um código `#RRGGBB` ou amostras rápidas, com um aviso quando o
  texto fica difícil de ler.
- Um servidor pode ter o próprio tema, usado enquanto aquela conta está
  selecionada; a tela de bloqueio e a de adicionar servidor usam sempre o
  tema do app.
- Uma foto de fundo para as conversas: em **Aparência** para todos os
  servidores, e em **Aparência deste servidor** para um só, no lugar da do app.
  Escolha uma foto da galeria, troque ou tire, e ajuste quanto a cor do tema a
  cobre para as mensagens continuarem legíveis. Ela é reduzida e fica cifrada
  neste celular (a do app junto da lista de contas, a de um servidor nos dados
  daquela conta).
- Numa tela larga (tablet, ou o celular deitado), a lista de canais e a
  conversa aberta ficam lado a lado. Com um teclado físico, Enter envia a
  mensagem, Shift+Enter começa outra linha e Ctrl+K abre a troca de conversa; o
  teclado da tela continua usando o Enter para outra linha.
- As **Preferências da conta** (nas configurações do servidor) ficam no
  servidor, então a mesma conta as tem também em outros clientes Papo: o tema (do app,
  claro ou escuro), as notificações (ligadas ou não, menções, som e prévia da
  mensagem) e as mensagens (tamanho do texto, espaçamento, horário e fotos).
  Uma mudança vale na hora e vai ao servidor logo depois; se ele a recusa, a
  opção volta e um aviso aparece. A conta as lê uma vez cada vez que abre.
  Claro ou escuro do servidor mudam o modo do tema do app enquanto aquela conta
  está selecionada, um tema do servidor escolhido no app continua valendo, e o
  escuro mantém um tema OLED.

## Idioma

- A interface está em português, inglês e espanhol. "Idioma", nas configurações
  do app, escolhe um deles só para o Papo, em qualquer versão do Android, ou
  "Idioma do aparelho" para seguir o celular: com um idioma do celular que o app
  não tem, ele fica em português. A tela é refeita quando você troca. Datas e
  horas seguem o idioma escolhido e o relógio de 12 ou 24 horas do celular. Os
  canais de notificação de cada conta (menções e respostas, mensagens diretas,
  mensagens) são renomeados quando o idioma muda. Os nomes dos emojis ficam como
  estão (português e inglês).
- O que as outras pessoas escrevem, os nomes do servidor e os nomes dos
  arquivos que a câmera cria ("foto-…jpg", "video-…mp4") não são traduzidos.
  Algumas mensagens do servidor vêm no idioma dele.

## Sobre o app

- "Sobre o Papo Mobile", nas configurações do app, mostra a versão e o build,
  links do projeto e a licença do app, a GNU AGPL v3.0, para ler no app.
  "Licenças de terceiros" lista as bibliotecas e os dados de fonte e de emoji
  que o app inclui, com as licenças.
- Links só abrem fora do app quando usam `http` ou `https`.
- O app avisa quando sai uma versão final mais nova: um popup, uma faixa no topo
  da lista de canais, que dá para fechar, um ponto no ícone de configurações e a
  versão, com o botão "Verificar agora", em "Atualizações", nas configurações do
  app. Para saber, ele
  pergunta ao GitHub qual é a última release do projeto quando você abre o app
  ou ele volta do segundo plano, no máximo uma vez por hora; esse pedido mostra o endereço do seu celular ao
  GitHub e não leva nada das suas contas.
- "Atualizações", nas configurações do app, tem:
  - No topo, o "Verificar agora", com o resultado da última verificação.
  - "Avisar de novas versões", que desliga os avisos; aí nenhum pedido é feito,
    e o "Verificar agora" também fica desligado.
  - "Lembrar de atualizar": quando o popup volta a abrir sozinho e a faixa que
    você fechou volta a aparecer, até você atualizar. Pode ser toda vez que
    abrir o app (o padrão), uma vez por dia, uma vez por semana ou uma vez por
    versão. "Toda vez" é abrir o app do zero, não voltar a ele do segundo plano;
    o dia e a semana contam da última vez que o popup apareceu ou a faixa foi
    fechada, e também valem quando você volta ao app. Uma versão mais nova avisa
    assim que o app a encontra. Isso não muda de quanto em quanto tempo o app
    pergunta ao GitHub.
  - As novidades da versão instalada, que vêm com o app e aparecem sem conexão,
    e, quando há uma versão nova, as dela e "Atualizar".
- A versão nova abre num popup com notas curtas no idioma do app. Ele abre
  sozinho por cima da tela principal e nunca numa chamada; a faixa e
  "Atualizações" o abrem de novo. Nada é baixado até você tocar
  em "Atualizar": aí o app baixa o APK do seu celular (com o progresso, e dá
  para cancelar) e o Android pede a sua confirmação. Na primeira vez, o Android
  também pede para permitir que o Papo instale apps (no Android 11, permitir
  fecha o app: volte, e o Android ainda oferece a instalação). O app fecha para
  atualizar; abra-o de novo depois. Numa chamada não dá para começar nem instalar uma
  atualização. Deixe o app aberto enquanto ele baixa: se o download terminar com
  o app fora da tela, ou depois de uma chamada começar, ele espera você tocar em
  "Instalar".
- Uma atualização só segue se vier do projeto: o app só baixa das releases do
  projeto no GitHub, só mostra as notas e baixa o APK se os dados da versão
  estiverem assinados com a mesma chave do app instalado, e só instala o APK
  exato que está neles. Depois, o Android também confere a assinatura do APK. O
  APK vai direto para a sessão de instalação do Android, nunca para um arquivo
  do app. Cancelar na tela do Android o descarta, e tentar de novo o baixa outra
  vez. Isso vale para as atualizações feitas pelo app, não para os APKs que você
  instala por conta própria.

## Mensagens

- Uma mensagem aberta por um salto (de uma notificação, da original de uma
  resposta, de um resultado da busca, das fixadas ou da caixa de notificações)
  fica destacada por alguns segundos para você achá-la e depois fica como as
  outras.
- As prévias de uma linha de uma mensagem (a resposta acima de uma mensagem, a
  caixa de notificações, os resultados da busca, as fixadas e a última mensagem
  de uma conversa direta) mostram os emojis do servidor como imagem, em vez de
  `:nome:`.

- Canais de texto agrupados por categoria e mensagens diretas, em tempo real,
  com marcação de não lidas e a contagem das mensagens novas que chegaram
  enquanto você lia mais acima.
- A lista de canais tem duas abas, "Canais" e "Conversas diretas", cada uma
  com a sua contagem de menções; sem conversas diretas, um botão no meio
  começa uma. Segure uma conversa direta para fechá-la: ela sai da lista e
  guarda o histórico, e uma mensagem nova ou começá-la de novo a traz de volta.
  Segure um canal com algo novo e escolha "Marcar como lido" para marcá-lo
  como lido sem abri-lo: o ponto, a contagem de menções e as notificações dele
  somem.
- A lista de canais marca onde você está: a conversa aberta no painel, canal ou
  conversa direta, fica com fundo cinza, e o canal de voz da sua chamada fica
  com o verde da faixa de chamada e um ícone de telefone.
- Toque na descrição abaixo do nome de um canal para lê-la inteira. Quem pode
  gerenciar canais muda o nome e a descrição de um canal pelo menu da
  conversa, pela descrição ou segurando o canal na lista; ninguém mais vê a
  opção. A descrição mostra os emojis do servidor como imagem, inclusive os
  animados, e editá-la (aqui ou ao criar um canal na administração) oferece as
  mesmas sugestões com `:` de uma mensagem.
- As mensagens aparecem assim que você as envia e saem uma de cada vez; a que
  falha fica com o motivo e um botão para reenviar, e nunca é reenviada sozinha.
  As mensagens de texto que ainda esperam sobrevivem ao app travar ou fechar
  (guardadas no banco cifrado da conta): a que não tinha saído sai depois que
  você desbloqueia, e a que estava saindo volta sem confirmação, para você
  reenviar ou descartar, porque ela pode já estar no servidor.
- Um rascunho para cada conversa, com a mensagem que você estava respondendo.
- Anexe fotos e vídeos da galeria, ou qualquer arquivo, com prévia antes de
  enviar; GIFs, figurinhas e imagens do teclado ou coladas também entram como
  anexo. Até 10 arquivos, 100 MB cada e 105 MB somados; os arquivos sobem em
  fluxo, com progresso e botão de cancelar. A localização que uma foto JPEG
  leva (os dados de GPS do EXIF) é tirada no envio, venha a foto de onde vier;
  o anexo avisa disso antes de você enviar. Uma foto JPEG marcada como girada
  (a foto tirada em pé fica gravada deitada, com uma nota para girar) é
  regravada em pé ao ser anexada, para todos os apps e a prévia do servidor a
  mostrarem do jeito certo; uma foto acima de 20 MB vai como está.
- Compartilhe com o Papo a partir de outros apps, pelo botão **Compartilhar** do
  Android: fotos, vídeos, documentos, músicas, links (uma música do Spotify, por
  exemplo) e texto. O Papo abre **Enviar para**, depois do bloqueio do app, com
  as conversas de todas as contas separadas por servidor: os canais e as
  mensagens diretas de cada um, uma busca por servidor, canal ou pessoa e um
  filtro por servidor quando há mais de um. Ficam de fora os canais onde você
  não pode enviar, ou não pode anexar quando o compartilhamento tem arquivos. Os
  arquivos e o texto vão para o compositor da conversa, depois do que já estava
  escrito, e nada é enviado até você tocar em enviar; valem os mesmos limites
  dos anexos.
- Comprima os vídeos anexados antes de enviar, um por um tocando na prévia (que
  mostra o tamanho num selo) ou todos de uma vez com **Comprimir todos** (com
  dois vídeos ou mais): escolha 8, 10, 20, 50 ou 100 MB, e cada vídeo fica com
  no máximo esse tamanho. A opção que o vídeo já respeita fica desligada (em
  **Comprimir todos**, a que todos já respeitam), e também a de um vídeo longo
  demais para ela. Um vídeo acima de 100 MB, ou vídeos que juntos passam de 105
  MB, podem ser anexados e comprimidos ali; a mensagem só sai depois que tudo
  cabe nos limites. Os vídeos são comprimidos um de cada vez, com progresso e
  cancelar; o selo passa a mostrar o tamanho novo com um ✓, e o de antes está no
  menu. Dá para escolher outro tamanho, que parte sempre do vídeo original, ou
  voltar a ele. O resultado é um MP4 (H.264 e AAC) de até 1080p, com menos
  resolução ou 30 quadros por segundo quando o tamanho pede, sem a localização
  do original, e fica só na memória até ser enviado, nunca no armazenamento do
  celular.
- Envie um embed pelo menu do clipe com **Embed**: uma tela com todas as
  partes de um cartão (título e o link dele, descrição, nome do site, cor,
  autor com link e ícone, até 25 campos lado a lado ou não, imagem ou miniatura
  por link ou da galeria, link de vídeo e rodapé), os limites do servidor
  contados enquanto você digita e uma prévia ao vivo desenhada como o cartão da
  conversa. O texto do campo de mensagem e os arquivos dele vão na mesma
  mensagem. Imagens dadas por link não são carregadas pelo celular na prévia:
  o servidor as baixa quando a mensagem é enviada. Um embed por mensagem.
- Grave um vídeo pelo menu do clipe com **Vídeo**: abre o app de câmera do
  celular por até 150 segundos e 100 MB, e o vídeo volta como anexo. A câmera o
  salva na galeria do celular, em `Movies/Papo`, como qualquer vídeo que você
  grava; desistir apaga essa entrada.
- Tire uma foto pelo menu do clipe com **Câmera**: abre o app de câmera do
  celular, e a foto volta como anexo. Ela fica só na memória até ser enviada,
  nunca como arquivo no celular, e pode ter até 20 MB. O app pede a permissão
  da câmera na primeira vez. Enquanto essa câmera está na frente, o bloqueio
  do app espera pela foto, por no máximo 3 minutos, em vez de bloquear na hora
  em que o app sai da tela, e o Android mostra a notificação "Aguardando a
  foto da câmera": ela impede o sistema de fechar o app para liberar memória,
  o que perderia a foto.
- Grave uma mensagem de voz no menu do clipe: o app pede o microfone, grava até
  30 minutos e, depois de parar, você pode ouvir, descartar ou enviar. Ela sai
  como uma mensagem só dela, respondendo à mensagem que você estava
  respondendo, e o que você digitou e os arquivos que anexou ficam no
  compositor. É enviada como um arquivo de áudio que toca na mensagem aqui e no
  web, e fica só na memória: nunca é gravada no armazenamento do celular.
- Respostas, edição e exclusão, reações, mensagens fixadas e menções. As
  menções acham as pessoas por qualquer parte do nome, sem se importar com
  acentos, e, por último, por três ou mais letras dele na ordem, mesmo faltando
  letras entre elas (`cantr` acha "cantorvivo"); numa conversa direta, só as duas pessoas
  dela. Enquanto você
  digita, a menção, e o `@everyone` quando você pode usá-lo, aparece na cor das
  menções no campo de mensagem, e as mensagens que mencionam você ou respondem
  a você ficam destacadas. As sugestões mostram o status de cada pessoa no
  avatar (disponível, ausente, ocupado ou offline em cinza).
- Toque numa resposta para ir à mensagem original, deslize uma mensagem para
  respondê-la e toque duas vezes para reagir com 👍. Copie uma mensagem ou
  selecione parte do texto.
- Escolha o que o toque duplo numa mensagem faz, nas configurações do app ("Toque
  duplo na mensagem"): reagir com um emoji, responder, copiar o texto ou nada. O
  emoji da reação é 👍 ou qualquer outro emoji Unicode em todos os servidores, e
  cada servidor conectado pode ter o seu, também um emoji do próprio servidor,
  guardado no banco cifrado daquela conta; um emoji do servidor que foi apagado
  volta ao de todos os servidores. Onde você não pode reagir ou responder, o
  toque duplo não faz nada.
- A conversa é um painel por cima da lista de canais, como no Discord. Deslize-a
  para a direita para ver os canais, e a conversa se esconde por completo;
  deslize a lista de canais para a esquerda para voltar a ela. O painel
  acompanha o dedo e, ao soltar, assenta aberto ou fechado; o botão e o gesto de
  voltar também o fecham. Cada conta guarda a sua última conversa, e depois que o
  app trava nenhuma conversa fica esperando fora da tela. Ao abrir o app,
  destravá-lo ou voltar a ele com a lista de canais à vista, uma conversa da
  conta selecionada aparece no painel: a que estava aberta nela, mesmo depois
  de o app ser fechado (cada conta a guarda no seu banco cifrado), ou então o
  primeiro canal de texto da lista, assim que os canais chegam do servidor. Uma
  conversa guardada que foi apagada, ou que você não pode mais ler, cai nesse
  primeiro canal.
  Quem volta numa conversa ou noutra tela fica nela; sem canal de texto que você
  possa ler, sem conexão ou com a sessão encerrada, a lista de canais fica. As mensagens que chegam numa
  conversa esperando fora da tela continuam não lidas.
  Deslizar uma mensagem para a esquerda continua respondendo, e as áreas que
  rolam para o lado, como as prévias de anexos, ficam com o deslize primeiro.
- Segure uma reação, ou escolha "Ver reações" nas ações de uma mensagem, para ver
  quem reagiu, com uma lista para cada emoji. A lista é lida quando abre; abra de
  novo para atualizá-la. Para vê-la basta poder ler o canal.
- O app segue as permissões do servidor: esconde os canais que você não pode ler e
  só oferece as ações que você pode fazer; o `@everyone` aparece e é destacado para
  quem tem permissão.
- Busca de mensagens no servidor, por texto e por conversa, autor, menção, link,
  anexos e data. O resultado abre na conversa, por mais antigo que seja.
- Formatação Markdown com listas e divisórias, links (inclusive endereços que
  começam com `www.`), indicador de digitação e presença. Segure uma mensagem
  para ver para onde vai cada link dela, e um link cujo texto esconde o endereço
  pergunta antes de abrir. Mensagens da mesma pessoa em até 10 minutos aparecem
  sob um só nome.
- Spoilers: texto entre `||`, como no Discord, ou tudo depois de um rótulo
  `spoiler:` no começo da mensagem (ou de um rótulo `**spoiler:**` em qualquer
  lugar, que a ponte do Discord escreve) aparece como uma barra até você tocar;
  o rótulo em si não aparece, como no Discord. Links e menções dentro não fazem
  nada enquanto ele está escondido, o texto escondido não pode ser selecionado,
  e enquanto um link está escondido só aparecem as prévias dos links à vista.
  Prévias, respostas, busca, a caixa de notificações e as notificações que o app
  monta mostram `▇▇▇` no lugar, também quando o servidor cortou o texto (512
  caracteres) antes do fim do spoiler; um push que o Android mostra sozinho, sem o app,
  mostra o que o servidor mandou. Outros clientes do Papo podem mostrar os `||`
  como texto.
- Formatação ao escrever: com um texto selecionado, uma barra abaixo do campo de
  mensagem põe ou tira spoiler, negrito, itálico, riscado, código, bloco de
  código, citação, link e lista com marcadores ou numerada. O campo sempre mostra
  o Markdown como texto.
- Anexos com spoiler: o olho num arquivo do campo de mensagem o marca como
  spoiler, e os recebidos ficam cobertos até você tocar. Um arquivo cujo nome
  começa com `SPOILER_`, a convenção do Discord, também conta como spoiler, e o
  prefixo não aparece; um arquivo assim já entra marcado no campo de mensagem, e
  desmarcá-lo o envia sem o prefixo. O menu da mensagem só oferece salvar ou
  compartilhar um vídeo com spoiler depois de ele ser descoberto. Marcar precisa de um servidor que aceite
  `spoiler_attachments`; num mais antigo o arquivo vai mesmo assim com o nome
  `SPOILER_`.
- Prévias de links com tudo o que o servidor manda: cor, autor, título, campos e
  rodapé. Links de GIF do Tenor, GIPHY e KLIPY se mexem na mensagem,
  sozinhos, sem o nome do site nem o título do GIF; uma mensagem que é só um link
  assim mostra só o GIF, sem o endereço.
- Anexos SVG de até 1 MiB aparecem como imagem na mensagem e no visualizador,
  desenhados no celular sem carregar nada de fora do arquivo. Um SVG com uma
  imagem embutida, ou que repete suas formas muitas vezes, aparece como arquivo,
  para que um arquivo feito de propósito não trave o celular.
- Um visualizador para as imagens, GIFs e vídeos de uma mensagem, e as imagens
  das prévias de links dela: deslize entre eles, dê zoom de até 5x e salve ou
  compartilhe imagens e GIFs. GIFs anexados se mexem na lista.
- Vídeos, anexados ou de links, tocam na própria mensagem com um toque no botão
  de play, sem controles, e um toque no vídeo tocando abre a tela cheia do mesmo
  ponto, aproveitando o que o cartão já baixou, e fechar a tela cheia devolve o
  vídeo ao cartão, tocando ou pausado como estava; a tela cheia tem controles
  próprios do app, com saltos de 10 segundos e busca. Tocam enquanto baixam (só
  na memória) e os cartões mostram uma capa. Links do YouTube
  tocam dentro do app do mesmo jeito, e nada é pedido ao YouTube antes do toque
  no play.
- Áudios anexados, inclusive gravações de voz feitas no web, tocam na própria
  mensagem com busca e velocidade de 1x, 1,5x e 2x, e uma barra no topo mantém o
  áudio à mão quando a mensagem sai da tela.
- Anexos removidos pela moderação do servidor mostram um aviso; os sensíveis
  ficam escondidos até você tocar.
- Emojis: seletor com busca com todos os emojis Unicode e os do servidor,
  sugestões ao digitar `:nome`, emojis do servidor dentro das mensagens e emojis
  maiores nas mensagens que só têm emojis. Os emojis do servidor em GIF e WebP se
  mexem nas mensagens, nas reações e no seletor; ficam no primeiro quadro nas
  sugestões, e quando o celular está com as animações removidas. No campo de
  mensagem os emojis do servidor também aparecem como imagem, e o texto continua
  `:nome:`: é o que se envia, se guarda e se copia, e cada emoji conta como um
  caractere ao mover o cursor, apagar ou selecionar.
- Emojis favoritos e ocultos: segure um emoji no seletor para ver o nome dele
  como se digita (`:joy:`, ou `:nome:` num emoji do servidor), adicioná-lo aos
  favoritos ou tirá-lo de lá (estrela) e ocultá-lo ou mostrá-lo.
  "Favoritos" fica logo acima de "Usados recentemente", e cada favorito leva uma
  pequena estrela amarela, também na sua própria categoria. Os ocultos saem de
  todas as categorias e das reações rápidas e ficam em "Ocultos", no fim; a busca
  pelo nome ainda os encontra. As duas listas ficam no celular, por conta, e não
  são sincronizadas com o servidor nem com outros aparelhos.
- GIFs e figurinhas da KLIPY: a gaveta de emoji tem as abas **GIFs** e
  **Figurinhas**, que mostram o que está em alta e buscam enquanto você digita,
  página após página. Um toque envia o GIF ou a figurinha na hora, numa mensagem
  só deles (o link da KLIPY, que o servidor transforma na imagem animada),
  respondendo à mensagem que você está respondendo e deixando no campo o que você
  digitou. As abas não aparecem enquanto você edita uma mensagem.
- **GIFs e figurinhas**, nas configurações do app, recebe uma chave da API da
  KLIPY sua, do Partner Panel da KLIPY: o app a confere com a KLIPY antes de
  salvar, guarda cifrada no celular para todas as contas, usa no lugar da chave
  do app (num build feito sem uma é ela que liga as abas, veja
  [desenvolvimento](development.pt-BR.md)) e nunca a mostra de novo; dá para
  removê-la.

## Pessoas

- Toque no avatar ou no nome de alguém numa conversa, ou no título de uma
  conversa direta, para abrir o perfil: banner, avatar, presença, recado, cargos,
  descrição e a data em que a pessoa entrou. Do perfil dá para abrir uma conversa
  direta com ela ou copiar o `@usuário`.
- As fotos de perfil mudam assim que alguém troca a sua, com o app conectado. Uma
  troca feita com o app fechado ou sem conexão aparece na próxima vez que a foto
  for mostrada depois de a última conferência dela ter uma hora: cada foto é
  pedida ao servidor no máximo uma vez por hora, e a foto que está na tela fica até a
  nova chegar. Abrir o perfil de alguém também confere a foto dessa pessoa, mesmo
  dentro da hora.
- Lista de membros do canal: o botão no topo de um canal abre um painel que
  entra pela borda direita, com quem pode ler aquele canal, agrupado por
  presença, e busca por nome. Um canal aberto a todos lista o servidor inteiro;
  um restrito diz "Quem pode ver #canal" e lista o dono e os cargos que podem
  lê-lo, atualizado quando os cargos mudam. Enquanto o app ainda não sabe os
  cargos de alguém, a pessoa fica na lista. Toque em alguém para abrir o perfil.
- Edição do próprio perfil: apelido, recado, descrição e frase de digitação, com
  avatar e banner escolhidos da galeria por um lápis sobre cada imagem, no formato
  de um cartão de perfil. A imagem escolhida abre um editor em que você move, amplia
  e gira a foto sob uma moldura fixa (quadrada no avatar, 3:1 no banner); depois o
  app a corta e reduz no celular, tira a localização que ela carrega e mostra o resultado de cada
  mudança. Também dá para remover o banner e escolher Disponível, Ausente ou
  Ocupado pelo editor de perfil ou pelo seu próprio perfil, cada um com um disco
  na cor do status. O recado e a descrição aceitam emojis Unicode e do servidor,
  com as sugestões do `:` e o seletor de emojis, e os do servidor aparecem como
  imagem onde o texto aparece.
- O topo da lista de canais mostra seu avatar, seu nome e a cor do seu status;
  toque nele para editar o perfil.
- Bloqueio de pessoas pelo perfil, com lista e desbloqueio nas configurações da
  conta. Bloquear remove a conversa direta e impede mensagens diretas nos dois
  sentidos; as mensagens da pessoa nos canais continuam visíveis, e desbloquear
  não traz a conversa de volta. A lista de nova conversa esconde quem você
  bloqueou e avisa quando foi a outra pessoa que bloqueou você.
- Mensagens enviadas por webhook levam o selo **APP** ao lado do nome e mostram o
  avatar do webhook.

## Voz, câmera e transmissão de tela

- Entre num canal de voz, silencie o microfone e troque de câmera.
- Escolha por onde sai a chamada: alto-falante, fone do aparelho, fone com fio
  ou USB, ou fone Bluetooth no Android 12 ou mais novo. Um fone que conecta
  assume; quando o que está em uso some, a chamada passa para o fone do
  aparelho.
- Transmita sua câmera ou sua tela, uma de cada vez, e veja as que os outros
  transmitem. A câmera sai do mesmo jeito que uma tela transmitida, então os
  clientes web e de terminal também a mostram; ligar uma desliga a outra, e os
  outros continuam vendo você durante a troca. A tela transmitida sai com até 30
  quadros por segundo; quando a conexão ou o aparelho não dão conta, ela perde
  nitidez, não quadros. O som de uma tela transmitida por outro cliente também
  toca, até duas ao mesmo tempo.
- Na horizontal os quadros cabem na tela sem rolagem, e o cabeçalho e os botões
  ficam escondidos: toque na área escura em volta dos quadros para mostrá-los,
  e com eles à vista um toque em qualquer lugar do meio, quadros inclusive, os
  esconde; também dá para puxar para cima e para baixo.
- Ajuste o volume de cada pessoa e da tela que ela transmite, de 0 a 200 %, ou
  silencie alguém só para você: toque num quadro sem vídeo ou segure qualquer
  quadro. O celular guarda isso por conta e o servidor não fica sabendo.
- Apertar para falar: ligue na chamada e segure o botão para falar. O botão de
  tocar/pausar do fone liga e desliga o microfone, mesmo com o app em segundo
  plano.
- Enquanto você transmite a tela, o som do aparelho (vídeos, música, jogos)
  sai junto com o seu microfone; "Som do aparelho" na chamada desliga, e a
  escolha vale até o fim da chamada. Silenciar, então, cala só a sua voz, e o
  som do aparelho continua saindo.
- Os canais de voz têm chat próprio, que abre pela lista de canais ou durante a
  chamada. Na lista, o canal da sua chamada fica verde, com um ícone de
  telefone, até você sair dela, e embaixo de cada canal de voz ficam as pessoas
  que estão nele: até cinco, com foto e nome, e depois quantas mais.
- A chamada continua quando você sai do app. Uma janela flutuante mostra a tela
  que alguém transmite, a câmera de quem está falando ou a foto da pessoa, com
  botões para silenciar e desligar; ela abre quando você sai pela tela da
  chamada, ou de qualquer lugar do app enquanto sua câmera ou sua tela está
  ligada. A notificação da chamada mostra o canal, o tempo e o que está ligado,
  e os botões de silenciar e desligar funcionam na tela de bloqueio sem
  desbloquear o celular; lá ela esconde o nome do canal quando o celular
  esconde o conteúdo das notificações.

## Notificações

- Caixa de notificações para cada conta, aberta pelo sino no topo da lista de
  canais: menções, respostas às suas mensagens, `@everyone` e mensagens diretas,
  com o motivo de cada uma. Abrir uma leva à mensagem e a marca como lida; dá
  também para marcar como lidas todas as carregadas.
- Número de menções em vermelho ao lado de cada canal e conversa direta, em cada
  conta na barra de servidores e no sino. Um canal com mensagens novas mostra o
  nome em branco e um círculo à direita.
- Configurações de notificação para cada servidor e, partindo de "Usar padrão do
  servidor", para cada canal; segure o canal na lista ou use o menu da conversa.
  Você escolhe quais mensagens notificam (todas, só menções ou nada), silencia
  de 15 minutos a 24 horas ou até reativar, e suprime `@everyone` ou as menções
  diretas. As conversas diretas também podem ser silenciadas.
- Silenciar tira o círculo de mensagem nova e esmaece o canal, mas as menções
  continuam contando. Suprimir `@everyone` ou as menções as tira da contagem.
- O nível de notificação do canal fica salvo no servidor e é o mesmo nos outros
  clientes do Papo. Desligue "Sincronizar com o servidor" num canal ou no
  servidor inteiro para manter um nível diferente neste celular.
- Notificações do sistema na barra do Android, uma por conversa e agrupadas por
  conta, seguindo essas configurações. O Android as mostra como conversas: o
  título ao lado da hora, quem escreveu e a mensagem, com a imagem da conversa.
  A notificação de um canal tem o servidor e o canal no título e leva a imagem
  do servidor; a de uma conversa direta tem o servidor no título e leva a foto
  da pessoa. Quantas linhas aparecem com a notificação fechada é escolha do
  sistema do aparelho. Para isso o Android guarda, fora da criptografia do app,
  o título e a imagem das conversas que notificaram, nunca as mensagens; eles
  não aparecem ao segurar o ícone do app e são apagados com a conta, ao apagar
  os dados locais e ao ocultar sempre o conteúdo das notificações. "Marcar como
  lida" marca a conversa como lida e tira a notificação, e "Responder" envia uma
  mensagem pela própria notificação, quando você pode escrever naquele canal e o
  conteúdo das notificações não está oculto. As duas pedem o celular
  desbloqueado. Com o bloqueio do app ligado e o app bloqueado, os dois botões
  continuam e pedem a sua digital antes de agir; o app não abre e volta a ficar
  bloqueado depois. O push mostrado com o app fechado ou em segundo plano tem os
  mesmos dois botões, e as mensagens de uma conversa se juntam em linhas de uma
  notificação só. Quando o app alcança a conta sem você (está aberto, ou o
  bloqueio do app está desligado), ele depois transforma o push, sem tocar de
  novo, na mesma notificação que ele monta: título "Servidor #canal", a foto do
  servidor e o nome e a foto de quem escreveu cada linha, para pessoas e
  webhooks. Com o bloqueio do app ligado e o app bloqueado ele não consegue ler
  a conta: um servidor com `PUBLIC_URL` manda no push os nomes do servidor, do
  canal e de quem escreveu e o endereço da foto pública do autor, e o app monta
  a mesma notificação com isso, com a foto do servidor tirada de um pequeno
  índice cifrado das suas contas (endereço do servidor, o seu usuário e a foto
  do servidor, nada de conversas ou pessoas), que abre sem a digital. A foto
  de quem escreveu é buscada sem a sua sessão, só nos endereços de foto do
  próprio servidor para o mesmo autor (um servidor `http` só se for de uma das
  suas contas) ou num site de avatares permitido, e fica só na memória. Um
  servidor sem `PUBLIC_URL`, ou com o push escondendo o conteúdo, deixa o push
  como o servidor mandou. Ocultar o conteúdo das notificações desliga
  e apaga o índice. Uma mensagem sem texto diz o que ela
  traz ("📷 Foto", "🎥 Vídeo", "🎤 Mensagem de voz", "📄 nome do arquivo", "📷 3
  fotos" ou o título do embed). Uma foto, GIF ou vídeo mostra a imagem na
  notificação: no lugar do rótulo quando a mensagem não tem texto, e acima do
  texto quando tem, como no Discord (recolhida, uma imagem pequena à direita). A
  imagem fica só na memória do app e não aparece depois que o app trava; anexos
  sensíveis nunca a mostram. Quando o push não diz quem escreveu (um servidor
  que não manda isso no push, e sem linha na caixa), o app lê a própria
  mensagem para achar a foto do autor, se há uma sessão aberta. Um push sem texto que o app não
  consegue resolver (app travado) diz "Enviou um anexo ou embed". Tocar numa
  notificação abre a mensagem, depois do desbloqueio quando o bloqueio do app
  está ligado. Cada conta tem os próprios canais de notificação do Android
  (menções e respostas, mensagens diretas, mensagens), onde dá para mudar o som
  e a vibração. Os três põem selo no ícone do app; se ele é um ponto ou um
  número é configuração do aparelho, e com número cada conversa soma as menções
  dela, ou um quando não tem menção (mensagem sem menção só notifica com o nível
  em todas). Cada mensagem mostra a foto do autor, ou a do webhook, quando o app
  a obtém em cerca de dois segundos; senão a notificação mostra a inicial e não
  espera. Uma foto de outro site nunca é buscada.
- "Notificações em segundo plano", nas configurações do app, desligada por
  padrão: mantém a conexão com os seus servidores aberta com o app fora da
  tela, para as mensagens avisarem sem depender de push. Serve para um servidor
  sem push, ou sem a credencial de push deste app. Enquanto está ligada, o
  Android mostra a notificação permanente "Papo conectado para receber
  notificações", com o botão "Desligar", e o app gasta mais bateria. O app
  também tira de cada servidor o registro de push deste celular, para cada
  mensagem avisar uma vez só; desligar a opção registra de novo. A tela oferece
  pedir ao Android para não restringir a bateria do app: sem isso o Android
  pode cortar a conexão com o celular parado, e as notificações atrasam.
  Depois de reiniciar o celular, a conexão volta sozinha só quando o bloqueio
  do app está desligado; com o bloqueio ligado, uma notificação pede para abrir
  o app. Com esta opção ligada, o bloqueio do app tranca só a tela: as suas
  contas continuam conectadas e as chaves delas ficam na memória atrás do
  bloqueio, então as notificações continuam chegando e os botões delas
  continuam funcionando, até você desligar a opção.
- Notificações push com o app fechado ou em segundo plano, quando o servidor tem
  o push ligado e tem a credencial de push do projeto Firebase com que o app foi
  compilado: o app diz ao servidor a que projeto pertence ao se registrar, e um
  servidor sem essa credencial recusa o registro. O app as mostra a partir do
  que o servidor manda, sem abrir a conta, então silenciar, o nível de
  notificação e suprimir `@everyone` ou as menções não valem para elas, e o
  texto segue a configuração de prévia do servidor. Ler a conversa tira os
  pushes dela.
  Tocar numa delas abre o app, depois do desbloqueio quando o bloqueio do app
  está ligado, e então a conversa, na mensagem.
  Elas chegam sem a foto do autor; o app a acrescenta depois, como descrito
  acima.
  O push não diz de que servidor nem de que conta é, então o app abre a conta
  ativa se ela tem aquela conversa e, senão, a primeira conta que a tem. Duas
  contas do mesmo servidor não recebem push as duas no mesmo celular: o servidor
  guarda uma conta por aparelho, a última que se registrou.

## Administração do servidor

- "Administração", nas configurações do servidor, mostra só as áreas que a sua
  conta pode gerenciar, uma mudança de cada vez.
- **Visão geral:** o nome, a imagem, o dono, a data de criação e as contagens
  do servidor. Mude o nome e a imagem, e abra ou feche o servidor com uma
  senha. Trocar a senha, fechar o servidor ou abri-lo tira todo mundo do
  servidor, inclusive este celular: o app pergunta antes de salvar, e depois
  a conta aparece como sessão expirada.
- **Emojis:** buscar pelo nome, adicionar (nome e imagem, reduzida para
  512 px e 256 KB) e excluir. Num servidor que avisa dos emojis novos
  (`emoji_created`), um emoji criado por qualquer pessoa aparece na hora em
  todo o app; um excluído só é notado na próxima releitura.
- **Membros:** dar e tirar cargos, banir e desbanir e, para o dono do
  servidor, gerar um link de redefinição de senha de uso único. Banir também
  tira do servidor as outras contas que usaram o mesmo endereço de rede e
  recusa a entrada por ele enquanto o banimento durar.
- **Canais:** os canais sob as categorias deles, agrupados como na lista de
  conversas. Criar canal de texto, canal de voz ou categoria, ordenar com os
  botões de subir e descer, mover um canal para outra categoria, excluir, e
  definir por cargo quem lê, envia, exclui mensagens dos outros e entra na
  voz; um canal sem nenhum cargo definido fica aberto a todos. Ordenar e mover
  são um rascunho: nada é enviado até você tocar em **Salvar**, e
  **Descartar** desfaz; criar, excluir e editar esperam enquanto há rascunho
  pendente. Salvar põe cada canal dentro do bloco da categoria dele na ordem
  do servidor, então os apps que seguem só essa ordem mostram a mesma árvore,
  e mover uma categoria leva os canais dela junto. Pode levar vários pedidos,
  com o andamento na tela; se um falhar, o app relê e mantém o seu rascunho.
  Um canal que outro app mostraria em outro lugar é apontado, com **Alinhar**
  para corrigir.
- **Cargos:** criar, editar e excluir, com nome, cor e permissões.
- **Webhooks:** criar um para um canal de texto ou de voz, mudar o nome de
  exibição e a imagem, e revogar. O token aparece uma vez só, quando o
  webhook é criado, com botões para copiar o token e o endereço de envio.
- **Auditoria:** quem fez o quê e quando, do mais novo ao mais antigo,
  carregada conforme você rola, com filtros por ação, pessoa, tipo e período;
  uma ação que esta versão não conhece aparece pelo código dela.

## Limitações atuais

- As notificações que seguem as suas configurações (silenciar, nível,
  suprimir `@everyone` ou menções) só chegam com o app aberto. Com o app
  fechado ou em segundo plano chega só o push do servidor, e só se o servidor o
  tiver ligado.
- O título e a imagem que o Android guarda de uma conversa que notificou ficam
  nele depois que você dispensa a notificação, também quando o canal deixa de
  existir ou você perde o acesso a ele, até o sistema os trocar por outros ou
  eles serem apagados. Eles saem dos que aparecem ao segurar o ícone do app
  logo depois da notificação; se o sistema demora a guardá-los, ficam ali. Um
  push que chega sem o app saber de que conversa é, e sem outra notificação
  dela, não tem o título.
- O selo no ícone do app só existe enquanto há notificações na barra: o Android
  não tem outro jeito de pôr selo no ícone. O push do servidor não traz a
  contagem de menções, então em segundo plano cada push soma um, e ler em outro
  aparelho não o tira.
- Silenciar, o nível geral do servidor e suprimir `@everyone` ou as menções
  ficam neste celular: o servidor não os guarda, então eles não seguem você em
  outros clientes Papo nem em outro celular. Conversas diretas não têm nível no servidor, só
  silenciar.
- A contagem de menções lê até 500 notificações por conta e mostra "99+" além
  disso. O que você lê em outro aparelho só chega ao celular quando o app
  reconecta ou volta para a frente, porque o servidor não avisa. As notificações
  de push de uma conversa saem da barra quando você lê essa conversa neste
  celular, nos servidores que marcam cada push com a conversa; num servidor que
  não marca, e quando você lê em outro aparelho, um push que já está na barra
  fica lá até você abrir ou dispensar. Um canal em "nada" no servidor não recebe
  notificações dele, então fica sem número.
- A administração do servidor segue o que o servidor oferece. Não há
  hierarquia de cargos: quem gerencia cargos dá qualquer cargo a qualquer
  pessoa. O servidor nunca confere a permissão "banir membros", então o app a
  mostra sem deixar mudar. Quem perde um cargo só fica sabendo pelo servidor
  na próxima ação recusada ou releitura. O token de um webhook não pode ser
  mostrado de novo, e um webhook não passa para outro canal. A maioria dessas
  mudanças não tem evento, então o que outro administrador muda aparece
  quando a tela é aberta ou relida.
- O servidor só avisa de uma mensagem apagada a quem está conectado naquele
  momento. O app tira o que perdeu quando relê as mensagens mais novas de uma
  conversa (as últimas 40); uma mensagem apagada com o app desconectado e mais
  antiga que essas pode continuar no histórico guardado até ele ser podado.
- Fechar uma conversa direta só chega aos seus outros aparelhos quando eles
  carregam a lista de novo, porque o servidor não avisa.
- O tema próprio de um servidor fica só neste celular. As preferências de
  notificação da conta guardadas no servidor valem para as notificações que o
  app monta enquanto está conectado; as de push, com o app fechado ou em
  segundo plano, chegam como o servidor as manda, porque o próprio servidor não
  usa essas preferências.
- O avatar não pode ser removido depois de definido, só trocado, e avatar ou banner
  animado não é recortado: vai como está quando cabe nos limites de tamanho e é
  recusado quando não cabe; não há status
  "invisível".
- Trocar a senha encerra todas as sessões da conta, inclusive esta, e o servidor
  não confere a senha atual, então o app só pede confirmação. A checagem da senha
  nova no app é básica (8 caracteres, uma maiúscula e um símbolo); o servidor pode
  exigir mais.
- O avatar de um webhook aparece quando está guardado no servidor ou, numa
  mensagem que traz a própria imagem de autor (uma ponte do Discord, por
  exemplo), quando essa imagem está nos servidores de imagens do Discord
  (`cdn.discordapp.com`, `media.discordapp.net`). O celular então a baixa direto
  do Discord, sem a sessão do Papo, e o Discord vê o seu endereço quando a
  imagem carrega. Uma imagem em qualquer outro site mostra as iniciais.
- Nas chamadas: o som do aparelho sai misturado ao seu microfone, não como o
  som de uma tela transmitida, porque a biblioteca de WebRTC no Android envia
  uma única gravação: os outros o ouvem no volume que deram para você, e,
  enquanto ele sai, veem o seu microfone ligado mesmo com você silenciado,
  porque o servidor só repassa o áudio de quem não está mutado. Apps que
  proíbem gravar o próprio som, e as chamadas, ficam de fora por regra do
  Android. O fone Bluetooth pode ser escolhido
  no Android 12 ou mais novo. Com o apertar para falar, os outros podem levar
  até cerca de um segundo para ouvir você, porque o servidor atualiza quem é
  ouvido uma vez por segundo. Só há chamadas em canais de voz: o servidor não
  tem chamadas em conversas diretas. Sua câmera e sua tela não podem ser
  transmitidas ao mesmo tempo, e os outros veem a sua câmera como uma tela
  transmitida.
- Imagens animadas (GIF, WebP animado e APNG) ficam paradas quando o celular
  está com as animações removidas, e um APNG maior que 1024 × 1024 mostra só o
  primeiro quadro.
- Vídeos e áudios pausam quando você sai do app e não continuam em segundo plano.
  Um vídeo tocando na mensagem para, e perde o ponto, quando sai da tela.
- O YouTube precisa do WebView do sistema Android 133 ou mais novo; com um mais
  antigo, os vídeos do YouTube abrem fora do app. Aberto em tela cheia pelo
  cartão, o vídeo do YouTube começa do início.
- A prévia de link mostra uma imagem só e não mostra o ícone do rodapé, porque o
  servidor não serve mais que isso: uma prévia personalizada com miniatura e
  imagem mostra só a miniatura.
- Salvar e compartilhar no visualizador valem para imagens e GIFs, anexados ou
  de prévias de links, e para vídeos anexados (a barra de cima do visualizador
  mostra o nome do arquivo com o tamanho em letra menor logo abaixo); o cartão
  de um vídeo na conversa não tem a linha com o nome e **Baixar**; o **Baixar
  vídeo** e o **Compartilhar vídeo** estão no menu de quando você segura a
  mensagem e na barra de cima do player em tela cheia. Áudios se
  salvam com **Baixar**. Vídeos de links não entram no visualizador: tocam no
  cartão ou em tela cheia. No visualizador, enquanto um arquivo baixa para ser
  salvo ou compartilhado, o botão vira um anel que enche e a barra de cima
  mostra quanto já chegou ("12,3 MB de 33,1 MB"). Numa conversa, o **Baixar** de
  um arquivo ou áudio e o **Baixar vídeo** ou **Compartilhar vídeo** do menu da
  mensagem mostram um popup flutuante com o nome do arquivo, uma barra de quanto
  já chegou e **Cancelar**; cancelar não deixa nada em Downloads. Salvar grava
  direto em Downloads conforme o arquivo chega, então arquivos grandes também se
  salvam; compartilhar um vídeo ainda o lê inteiro para a memória, então um muito
  grande pode falhar. O cartão de um vídeo
  segue a proporção do quadro da capa, então um vídeo sem tamanho vindo do
  servidor não mostra mais barras dos lados.
- Uma foto da **Câmera** acima de 20 MB é recusada (use "Foto ou vídeo" para
  ela). A localização é tirada de fotos JPEG (os dados de GPS do EXIF) e de
  vídeos MP4 e MOV (as caixas `©xyz` e `loci` da `moov`, até 16 MB dela):
  outros formatos, e a localização escrita em outro lugar do arquivo (XMP,
  notas do fabricante, chaves `mdta` do iPhone), vão como estão.
  O que vem do teclado tem limite de 20 MB por item.
- A compressão vale para os vídeos escolhidos da galeria, dos arquivos ou
  gravados pelo clipe; os que vêm do teclado ou são colados, e os que o celular
  não diz de que tamanho são, não a oferecem. Ela para quando você sai da
  conversa para outra, o app fecha ou trava, não começa durante uma chamada de
  voz e pode falhar com um formato que o celular não decodifica. Um vídeo HDR
  perde o HDR. Os vídeos comprimidos que esperam o envio ocupam no máximo 210 MB
  da memória, somados: passando disso, é preciso enviar ou tirar algum antes.
- Mensagens com arquivos que esperam para sair e arquivos anexados a um
  rascunho se perdem quando o app trava ou fecha; só as mensagens de texto
  ficam guardadas.
- As escolhas do download automático de mídia valem para o que as conversas
  mostram. Avatares, ícones de servidor e emojis do servidor sempre baixam, o
  visualizador em tela cheia baixa o que você abre nele (e as imagens para as
  quais você desliza), e as notificações ainda mostram a miniatura da foto. Áudios, vídeos e arquivos já só baixavam com um toque.
- Os arquivos compartilhados de outro app são lidos desse app no envio, e só
  enquanto o Papo fica aberto: fechá-lo com Voltar antes de saírem, ou o
  sistema fechá-lo, perde o acesso, e é preciso compartilhar o arquivo de novo.
  Um compartilhamento cuja conversa ainda não foi escolhida se perde quando o
  app fecha. A folha de compartilhar mostra só o Papo, não as conversas dele
  (sem atalhos de compartilhamento direto).
- Não dá para gravar uma mensagem de voz durante uma chamada de voz, e sair do
  app para a gravação: ela fica guardada para você ouvir e enviar quando voltar.
  Ela é descartada quando você sai da conversa ou o app trava. A permissão do
  microfone recusada de vez precisa ser dada nas configurações do celular.
- A interface tem só português, inglês e espanhol. Os nomes dos canais de
  notificação de uma conta mudam para o idioma novo só na próxima vez que a
  conta notifica, não na hora em que o idioma muda. Uma menção a alguém que o
  app não conhece aparece como "@?" no texto copiado e como "@usuário",
  "@user" ou "@usuario" na tela.
