# Features

[Leia em português](features.pt-BR.md)

What the current version of Papo Mobile does, and what it does not do yet. The
release notes in [releases/](../releases/) describe each version's changes.

## Servers and accounts

- Several servers, each with its own address, and several accounts on the same
  server. Every account keeps its own session, history and media.
- A nickname and a color for each account, to tell them apart.
- Closed servers, which ask for the server password before you sign in.
- Sessions that renew themselves, and a list of connected devices to sign out.
- The server's details in the account settings: name, icon, whether it is
  public or closed, owner, how many members, channels and roles it has, and
  when it was created. "Copiar endereço" copies the server's full address,
  with `http://` or `https://`, to paste when adding the server on another
  device. Without a connection the screen shows what it already knew and a
  "Tentar de novo" button.
- Change your password from the account settings, or reset it with a link from
  the sign-in screen (**Reset password with a link**): paste the link the
  server owner generated, or just its token, and choose the new password. The
  app takes the token out of the link and sends it only to the server you are
  signing in to, which the screen names. The link's address does not need to
  match it (links can carry a website's address); when it is the server of
  another of your accounts, the app shows both and asks before sending.
  Resetting signs out every session of the account, so another phone, or this
  one, shows **Session ended** and asks for the password again.
- A quick switcher that finds any conversation of any of your accounts, with
  mentions and unread conversations first.
- Settings as lists with a short summary of every item, as in Android's own
  settings: the gear at the bottom of the server bar opens the app settings and
  the menu at the top of the channel list opens the server settings of the
  account. The server bar shows your avatar on each account, and a
  disconnected icon on a server without a connection, also next to its name
  above the channel list.
- Hold a server in the server bar and drag it up or down to put the servers in
  your own order, which stays after the app closes. Releasing it without moving
  opens its sheet, like the one of a channel, which closes when you leave the
  app or lock the phone:
  - "Marcar como lido", only when something is new, marks every channel and
    direct conversation of that account with something new as read, one
    request per conversation. The server has no request that reads them all at
    once; if one fails, the rest stays as it was and nothing is retried on its
    own.
  - "Notificações do servidor" opens the account's notifications: level,
    mute and mentions.
  - "Silenciar servidor" mutes the server for 15 minutes up to 24 hours or
    until you turn it back on, with "Reativar" while it is muted.
  - "Sair do servidor" signs out of the account and erases its messages and
    media from the phone, but keeps the server in the bar, with its nickname
    and color, so you can sign in again from there ("Entrar de novo").
  - "Apagar servidor" signs out and also removes the server from the bar.

  Screen readers get "Mover para cima" and "Mover para baixo" actions and open
  the sheet with the hold action. The server settings have the same "Sair desta
  conta" and "Apagar servidor".
- Without a connection, a conversation opens with the messages stored on the
  phone. One the phone has not downloaded yet says that there is no connection
  to the server and offers "Tentar reconectar"; its messages come in by
  themselves when the connection returns.
- Real time reconnects by itself, waiting from 2 to 30 seconds between
  attempts, and the button in the notice above the channel list tries right
  away. The open conversation fetches what it missed when the app comes
  back to the front and after every reconnection.
- The app paces its requests to each server (a burst of 25, then 10 per
  second), so that it stays under the server's request limit, and renews the
  session a few hours before it expires.

## Privacy on the device

- Lock the app behind your fingerprint or the phone's screen lock. The key that
  opens the stored data stays in the phone's secure hardware.
- Accounts, sessions, messages, drafts and cached media are stored encrypted and
  are left out of device backups.
- Lock right away or 1, 5 or 15 minutes or an hour after you leave the app.
- Allow or block screenshots and screen recording, which also hides the
  conversations in the recent apps list, with or without the app lock.
- Choose what notifications show: everything, nothing on the phone's lock
  screen, or only "Nova mensagem" everywhere. Push notifications follow the
  same choice, on top of the server's preview setting.
- The phone keeps only the 120 newest messages of the 3 conversations, channels
  or direct messages, you opened last on each account, with their images, GIFs
  and video posters. Videos are never stored. The rest of the history is
  removed from the phone and fetched from the server when you open the
  conversation.
- The in-app YouTube player is the one exception: while it is open, the phone's
  web component keeps its cookies and cache unencrypted in the app's folder.
  They are deleted when the player closes and when the app locks; a few empty
  databases named after YouTube stay until the app is next opened.
- The GIF and sticker tabs talk to KLIPY directly from the phone, not through
  your server, and only once you open one of them: KLIPY sees the phone's
  address and what you search, never your accounts, servers or messages. Sending
  one tells KLIPY which item was sent, with a random number drawn each time the
  app starts. The previews are kept only in memory, never on the phone's storage.

## Storage and data

- Choose what conversations download by themselves on each network, as in
  WhatsApp, in **Armazenamento e dados** (the app settings): **Com dados
  móveis**, **Com Wi-Fi** and **Em roaming**, each with photos and GIFs, video
  covers and link previews. By default Wi-Fi downloads everything, mobile data
  downloads photos and link previews, and roaming downloads nothing. A Wi-Fi
  that Android marks as metered (a phone's hotspot, for example) counts as
  mobile data, and with no network the mobile data choice applies. The screen
  shows which network the phone is on now.
- What does not download by itself shows its frame with a download button and,
  for attachments, the file size; a tap downloads it in place. A video without
  its cover shows its size, and its play button still plays it. What is already
  on the phone shows on any network, and switching to a network that allows it
  downloads the rest by itself.

## Appearance

- A theme for the whole app: follow the system, light, dark or OLED, with a
  black background and black list areas to save energy on OLED screens. Six
  presets (Papo, Oceano, Floresta, Ametista, Âmbar and Rosa) and a live
  preview of the channel list and a conversation.
- Change each color of a theme (accent, background, list areas, server bar,
  text, secondary text, mentions and the mention highlight) with a color
  wheel, a `#RRGGBB` code or quick swatches, with a warning when the text gets
  hard to read.
- A server can have its own theme, used while that account is selected; the
  lock screen and adding a server always use the app's theme.
- A background picture for the conversations: in **Appearance** for every
  server, and in **This server’s appearance** for one server, in place of the
  app's. Pick a photo from the gallery, change or remove it, and choose how much
  the theme's color covers it so the messages stay readable. It is reduced and
  kept encrypted on this phone (the app's with the account list, a server's in
  that account's data).
- On a wide screen (a tablet, or a phone held sideways), the channel list and
  the open conversation show side by side. With a physical keyboard, Enter
  sends the message, Shift+Enter starts a new line and Ctrl+K opens the
  conversation switcher; the on-screen keyboard keeps Enter for a new line.
- **Account preferences** (in the server settings) are kept on the server, so
  the same account has them in other Papo clients too: the theme (app
  setting, light or dark), notifications (on or off, mentions, sound and
  message preview) and messages (text size, spacing, time and pictures). A
  change applies at once and goes to the server a moment later; if the server
  refuses it, the setting goes back and a warning shows. The account reads
  them once each time it opens. Light or dark from the server changes the mode
  of the app's theme while that account is selected, a server theme chosen in
  the app still wins, and dark keeps an OLED theme.

## Language

- The interface is in Portuguese, English and Spanish. "Idioma", in the app
  settings, picks one of them for Papo alone, on any Android version, or
  "Idioma do aparelho" to follow the phone: with a phone language the app does
  not have, it stays in Portuguese. The screen is rebuilt when you change it.
  Dates and times follow the language you picked and the phone's 12 or 24-hour
  clock. The notification channels of each account (mentions and replies,
  direct messages, messages) are renamed when the language changes. Emoji
  names stay as they are (Portuguese and English).
- What other people write, the server's names and the names of the files the
  camera creates ("foto-…jpg", "video-…mp4") are not translated. A few messages
  of the server come in its own language.

## About the app

- "Sobre o Papo Mobile", in the app settings, shows the version and build,
  links to the project and the app's license, the GNU AGPL v3.0, to read in
  the app. "Licenças de terceiros" lists the libraries and the font and emoji
  data the app includes, with their licenses.
- Links open outside the app only when they use `http` or `https`.
- The app tells you when a newer final version is out: a popup, a strip at the
  top of the channel list that you can close, a dot on the settings icon, and
  the version with a "Verificar agora" button in "Atualizações", in the app
  settings. To know, it asks
  GitHub for the project's latest release when you open the app or it comes
  back from the background, at most once an hour; that request shows your phone's address to GitHub and carries
  nothing about your accounts.
- "Atualizações", in the app settings, has:
  - At the top, "Verificar agora" with the result of the last check.
  - "Avisar de novas versões", which turns the notices off; then no request is
    made, and "Verificar agora" is off too.
  - "Lembrar de atualizar": when the popup opens by itself again and the strip
    you closed comes back, until you update. It can be every time you open the
    app (the default), once a day, once a week or once per version. "Every
    time" means opening the app from scratch, not coming back to it from the
    background; the day and the week count from when the popup was last shown
    or the strip was closed, and also apply when you come back to the app. A
    newer version is always announced as soon as the app finds it. This does
    not change how often the app asks GitHub.
  - What's new in the installed version, which comes with the app and shows
    without a connection, and, when there is a new version, what's new in it
    and "Atualizar".
- The new version opens in a popup with short notes in the app's language. It
  opens by itself over the main screen and never during a call; the strip and
  "Atualizações" open it again. Nothing is
  downloaded until you tap "Atualizar": then the app downloads the APK for your
  phone (with progress, and you can cancel) and Android asks you to confirm.
  The first time, Android also asks you to allow installing apps from Papo (on
  Android 11, allowing it closes the app: go back, and Android still offers to
  install). The app closes to update; open it again afterwards. During a call you cannot
  start or install an update. Keep the app open while it downloads: if the
  download ends with the app off the screen, or after a call started, it waits
  for you to tap "Instalar".
- An update only goes ahead when it comes from the project: the app downloads
  only from the project's GitHub releases, shows the notes and downloads the
  APK only if the version's data is signed with the same key as the installed
  app, and installs only the exact APK listed there. Android then checks the
  APK's signature too. The APK goes straight into Android's install session,
  never into a file of the app. Canceling on Android's screen discards it, and
  trying again downloads it again. This covers updates made by the app, not APKs
  you install by hand.

## Messages

- A message you jump to (from a notification, the original of a reply, a
  search result, the pinned list or the inbox) is highlighted for a couple of
  seconds so you can find it, and then looks like the others.
- One-line previews of a message (the reply above a message, the inbox, search
  results, the pinned list and the last message of a direct conversation) show
  the server's emojis as images instead of `:name:`.

- Text channels grouped by category and direct messages, in real time, with
  unread markers and a count of the new messages that arrived while you read
  further up.
- The channel list has two tabs, "Canais" and "Conversas diretas", each with
  its mention count; without direct conversations, a button in the middle
  starts one. Hold a direct conversation to close it: it leaves the list and
  keeps its history, and a new message or starting it again brings it back.
  Hold a channel with something new and choose "Marcar como lido" to mark it
  as read without opening it: its dot, its mention count and its
  notifications go away.
- The channel list marks where you are: the conversation open in the panel,
  channel or direct conversation, has a gray background, and the voice channel
  of your call has the green of the call bar and a phone icon.
- Tap the description under a channel's name to read it in full. People
  allowed to manage channels can rename a channel and change its
  description, from the conversation menu, from the description or by
  holding the channel in the list; nobody else sees the option. The
  description shows the server's emojis as images, animated ones included,
  and editing it (here or when creating a channel in the administration)
  offers the same `:` suggestions as a message.
- Messages show as soon as you send them and go out one at a time; one that
  fails stays with the reason and a button to send it again, and is never sent
  again on its own. Text messages still waiting survive the app locking or
  closing (kept in the account's encrypted database): one that had not left
  goes out after you unlock, and one that was leaving comes back as unconfirmed,
  for you to send again or discard, because it may already be on the server.
- A draft for each conversation, with the message you were replying to.
- Attach photos and videos from the gallery, or any file, with a preview before
  sending; GIFs, stickers and images from the keyboard or pasted come in as
  attachments too. Up to 10 files, 100 MB each and 105 MB together; files upload
  as a stream, with progress and a cancel button. The location a JPEG photo
  carries (the GPS data in its EXIF) is removed when it is sent, whatever its
  origin; the attachment says so before you send. A JPEG photo marked as
  rotated (a picture taken upright is stored lying down, with a note to turn
  it) is rewritten upright when it is attached, so every app and the server's
  preview show it the right way; a photo over 20 MB is sent as it is.
- Share to Papo from other apps with Android's **Share** button: photos,
  videos, documents, music, links (a Spotify song, for example) and text. Papo
  opens **Enviar para**, after the app lock, with the conversations of every
  account grouped by server: its channels and its direct messages, a search by
  server, channel or person, and a filter per server when there is more than
  one. Channels where you cannot send, or cannot attach files when the share
  has files, are left out. The files and the text go to the conversation's
  composer, after what was already written, and nothing is sent until you tap
  send; the same limits of attaching apply.
- Compress the attached videos before sending, one by one by tapping the preview
  (a badge on it shows the size) or all at once with **Comprimir todos** (with
  two videos or more): pick 8, 10, 20, 50 or 100 MB, and each video ends up no
  larger than that. A size the video is already within is turned off (in
  **Comprimir todos**, one that all of them are within), and so is one the video
  is too long for. A video over 100 MB, or videos that go over 105 MB together,
  can be attached and compressed there; the message only goes out once
  everything is within the limits. Videos are compressed one at a time, with
  progress and cancel; the badge then shows the new size with a ✓, and the menu
  the size before. You can pick another size, always starting from the original
  video, or go back to it. The result is an MP4 (H.264 and AAC) of up to 1080p,
  with a lower resolution or 30 frames per second when the size calls for it,
  without the original's location, and is kept only in memory until it is sent,
  never in the phone's storage.
- Send an embed from the clip menu with **Embed**: a screen with every part of
  a card (title and its link, description, site name, colour, author with link
  and icon, up to 25 fields side by side or not, image or thumbnail from a
  link or the gallery, video link and footer), the server's limits counted as
  you type, and a live preview drawn like the card in the conversation. The
  text in the message field and its files go in the same message. Pictures
  given as a link are not loaded by the phone in the preview: the server
  downloads them when the message is sent. One embed per message.
- Record a video from the clip menu with **Vídeo**: it opens the phone's camera
  app for up to 150 seconds and 100 MB, and the video comes back as an
  attachment. The camera saves it in the phone's gallery, in `Movies/Papo`,
  like any video you record; giving up removes that entry.
- Take a photo from the clip menu with **Câmera**: it opens the phone's camera
  app, and the photo comes back as an attachment. The photo is kept only in
  memory until it is sent, never as a file on the phone, and may have up to
  20 MB. The app asks for the camera permission the first time. While that
  camera is in front, the app lock waits for the photo, for at most 3 minutes,
  instead of locking the moment the app leaves the screen, and Android shows
  an "Aguardando a foto da câmera" notification: it keeps the system from
  closing the app to free memory, which would lose the photo.
- Record a voice message from the clip menu: the app asks for the microphone,
  records up to 30 minutes, and after you stop you can listen, discard or send
  it. It goes out as its own message, answering the message you were replying
  to, and what you typed and the files you attached stay in the composer. It
  is sent as an audio file that plays in the message here and on the web, and
  it is kept only in memory: never written to the phone's storage.
- Replies, editing and deleting, reactions, pinned messages and
  mentions. Mentions find people by any part of their name, without caring about
  accents, and, last, by three or more of its letters in order even with
  letters missing in between (`cantr` finds "cantorvivo"); in a direct conversation, only
  its two people. While you type, a
  mention, and `@everyone` when you may use it, shows in the mention color in
  the message field, and messages that mention you or reply to you are
  highlighted. The suggestions show each person's status on the avatar
  (available, away, busy or offline in grey).
- Tap a reply to go to the original message, swipe a message to reply to it and
  double tap it to react with 👍. Copy a message or select part of its text.
- Choose what a double tap on a message does, in the app settings ("Toque duplo
  na mensagem"): react with an emoji, reply, copy the text or nothing. The
  reaction emoji is 👍 or any other Unicode emoji for all servers, and each
  signed-in server can have its own, including one of that server's emoji,
  kept in that account's encrypted database; a server emoji that was deleted
  falls back to the one for all servers. Where you cannot react or reply, a
  double tap does nothing.
- The conversation is a panel over the channel list, as in Discord. Swipe it to
  the right to see the channels, and the conversation hides completely; swipe
  the channel list to the left to return to it. The panel
  follows your finger and settles open or closed when you let go, and the back
  button and gesture close it too. Each account keeps its own last conversation,
  and after the app locks no conversation waits off screen. Opening the app,
  unlocking it or coming back to it with the channel list on screen opens a
  conversation of the selected account in the panel: the one you had open
  there, even after the app was closed (each account keeps it in its encrypted
  database), or else the first text channel of the list, as soon as the
  channels arrive from the server. A kept conversation that was deleted, or
  that you can no longer read, falls back to that first channel. Coming back to a conversation or another screen leaves
  you there; without a text channel you can read, without a connection or with
  the session ended, the channel list stays. Messages that
  arrive in a conversation waiting off screen stay unread.
  A message swiped to the left still replies, and areas that scroll sideways,
  such as the attachment previews, take the swipe first.
- Hold a reaction, or choose "Ver reações" in a message's actions, to see who
  reacted, with a list for each emoji. The list is read when it opens; open it
  again to refresh it. Reading it only needs permission to read the channel.
- The app follows the server's permissions: it hides channels you cannot read and
  offers only the actions you may take; `@everyone` is offered and highlighted for
  those allowed to use it.
- Message search on the server, by text and by conversation, author, mention,
  links, attachments and date. A result opens in its conversation, however old
  it is.
- Markdown formatting with lists and dividers, links (addresses that start with
  `www.` included), typing indicators and presence. Hold a message to see where
  each of its links goes, and a link whose text hides its address asks before
  opening. Messages from the same person within 10 minutes show under one name.
- Spoilers: text between `||`, as in Discord, or everything after a `spoiler:`
  label at the start of the message (or a `**spoiler:**` label anywhere, which
  the Discord bridge writes) shows as a bar until you tap it; the label itself
  is not shown, as in Discord. Links and mentions inside do nothing while it is
  hidden, hidden text cannot be selected, and while a link is hidden only the
  previews of the links in view show. Previews, replies, search, the
  notifications inbox and the notifications the app builds show `▇▇▇` instead,
  also when the server cut the text (512 characters) before the spoiler's end; a push that Android shows by itself, without the app,
  shows what the server sent. Other Papo clients may show the `||` as text.
- Formatting while writing: with text selected, a bar below the message box
  adds or removes spoiler, bold, italic, strikethrough, code, code block, quote,
  link and bulleted or numbered list. The box always shows the Markdown as text.
- Spoiler attachments: the eye on a file in the message box marks it as a
  spoiler, and received ones stay covered until you tap them. A file whose name
  starts with `SPOILER_`, Discord's convention, counts as a spoiler too, and the
  prefix is not shown; such a file starts marked in the message box, and
  unmarking it sends it without the prefix. The message menu offers to save or
  share a spoiler video only once it is uncovered. Marking needs a server that accepts
  `spoiler_attachments`; on an older one the file still goes with the
  `SPOILER_` name.
- Link previews with everything the server sends: color, author, title, fields
  and footer. GIF links from Tenor, GIPHY and KLIPY move in the message,
  on their own, without the site's name or the GIF's title; a message that is
  only such a link shows just the GIF, without the address.
- SVG attachments up to 1 MiB show as pictures in the message and the viewer,
  drawn on the phone without loading anything from outside the file. An SVG
  with an embedded picture, or one that repeats its shapes many times over,
  shows as a file instead, so a crafted file cannot tie up the phone.
- A viewer for a message's images, GIFs and videos, and the images of its link
  previews: swipe between them, zoom up to 5x, and save or share images and
  GIFs. Attached GIFs move in the list.
- Videos, attached or from a link, play in the message with a tap on the play
  button, without controls, and a tap on the playing video opens it full screen
  from the same point, keeping what the card already downloaded, and closing
  full screen gives the video back to the card, playing or paused as it was;
  full screen has the app's own controls, with 10-second jumps and seeking. They play while
  they download (kept only in memory) and their cards show a cover. YouTube links play inside the app the same way, and nothing is
  requested from YouTube before you tap play.
- Audio attachments, voice recordings from the web included, play in the
  message with seeking and 1x, 1.5x and 2x speed, and a bar at the top keeps the
  playing audio at hand when its message is out of view.
- Attachments removed by the server's moderation show a notice; sensitive ones
  stay hidden until you tap them.
- Emoji: a searchable picker with every Unicode emoji and the server's own,
  suggestions as you type `:name`, the server's emoji shown inside messages,
  and larger emoji in messages that have nothing else. The server's emoji in
  GIF and WebP move in messages, reactions and the picker; they stay on their
  first frame in the suggestions, and when the phone has animations removed. In
  the message box the server's emoji show as images too, and the text stays
  `:name:`: that is what is sent, saved and copied, and each emoji counts as one
  character when you move the cursor, delete or select.
- Favorite and hidden emoji: hold an emoji in the picker to see its name as you
  type it (`:joy:`, or `:name:` for a server emoji), add it to or remove it
  from the favorites (star) and hide or show it. "Favoritos" sits right
  above "Usados recentemente", and every favorite carries a small yellow star,
  in its own category too. Hidden emoji leave every category and the quick
  reactions and are kept in "Ocultos", at the end; a search by name still finds
  them. Both lists stay on the phone, per account, and are not synchronized
  with the server or other devices.
- GIFs and stickers from KLIPY: the emoji drawer has **GIFs** and
  **Figurinhas** tabs that show what is trending and search as you type, page
  after page. A tap sends the GIF or sticker right away as a message of its own
  (the KLIPY link, which the server turns into the moving picture), replying to
  the message you are replying to and leaving what you typed in the box. The
  tabs are not there while you edit a message.
- **GIFs and stickers** in the app settings takes a KLIPY API key of your own,
  from KLIPY's Partner Panel: the app checks it with KLIPY before saving it,
  keeps it encrypted on the phone for every account, uses it instead of the
  app's key (in a build made without one it is what turns the tabs on, see
  [development](development.md)) and never shows it again; you can remove it.

## People

- Tap a person's avatar or name in a conversation, or the title of a direct
  conversation, to open their profile: banner, avatar, presence, status, roles,
  description and the date they joined. From the profile you can open a direct
  conversation with them or copy their `@username`.
- Profile pictures change as soon as someone replaces theirs while the app is
  connected. A change made while the app was closed or offline shows up the
  next time that picture appears after its last check is an hour old: each
  picture is asked of the server at most once an hour, and a picture on screen
  stays until the new one arrives. Opening someone's profile also checks their
  picture, even within the hour.
- A member list for the channel: the button at the top of a channel opens a panel
  from the right edge with the people who can read that channel, grouped by
  presence, and a search by name. A channel open to everyone lists the whole
  server; a restricted one says "Quem pode ver #canal" and lists the owner and
  the roles allowed to read it, updated as roles change. While the app still
  does not know someone's roles, that person stays on the list. Tap a person to
  open their profile.
- Edit your own profile: nickname, status message, description and typing
  phrase, with your avatar and banner chosen from the gallery through a pencil button
  on each image, laid out like a profile card. A picked picture opens an editor where you
  move, zoom and rotate it under a fixed frame (square for the avatar, 3:1 for the
  banner); the app then crops and shrinks it on the phone, drops the location it carries, and
  shows the result of each change. You can also remove your banner, and choose
  Available, Away or Busy from the profile editor or from your own profile, each
  with a disc in the color of the status. The status message and the
  description take Unicode and server emojis, with the `:` suggestions and the
  emoji picker, and server emojis show as images wherever they appear.
- The top of the channel list shows your avatar, your name and the color of your
  status; tap it to edit your profile.
- Block people from their profile, and list or unblock them in the account
  settings. Blocking removes the direct conversation and stops direct messages
  in both directions; their messages in channels stay visible, and unblocking
  does not bring the conversation back. The new conversation list hides the
  people you blocked and says so when the other person blocked you.
- Messages sent by a webhook carry an **APP** badge next to the name and show
  the webhook's avatar.

## Voice, camera and screen sharing

- Join a voice channel, mute and switch cameras.
- Choose where the call plays: the speaker, the earpiece, a wired or USB
  headset, or a Bluetooth headset on Android 12 or newer. A headset that
  connects takes over; when the one in use goes away, the call moves to the
  earpiece.
- Share your camera or your screen, one at a time, and watch the ones other
  people share. The camera goes out the same way as a shared screen, so the web
  and terminal clients show it too; turning one on turns the other off, and
  the others keep seeing you while you switch. A shared screen goes out at up
  to 30 frames per second; when the connection or the phone cannot keep up it
  loses sharpness, not frames. The sound of a screen shared from another
  client plays too, up to two at a time.
- In landscape the tiles fit the screen without scrolling, and the header and
  buttons stay hidden: tap the dark area around the tiles to show them, and
  with them shown a tap anywhere in the middle, tiles included, hides them; you
  can also swipe up and down.
- Set the volume of each person and of their shared screen, from 0 to 200 %, or
  mute someone just for you: touch a tile without video or hold any tile. The
  phone keeps it for each account and the server is not told.
- Push to talk: turn it on in the call and hold the button to speak. The
  headset's play/pause button mutes and unmutes, even with the app in the
  background.
- While you share your screen, the phone's sound (videos, music, games) goes
  out too, together with your microphone; "Som do aparelho" in the call turns
  it off, and the choice holds for the rest of the call. Muting yourself then
  silences only your voice, and the phone's sound keeps going.
- Voice channels have their own chat, which you can open from the channel list
  or during the call. In the list, the channel of your call stays green with a
  phone icon until you leave it, and under each voice channel are the people in
  it: up to five, with picture and name, then how many more.
- A call continues when you leave the app. A floating window shows someone's
  shared screen, the camera of whoever is talking or their picture, with
  buttons to mute and hang up; it opens when you leave from the call screen,
  or from anywhere in the app while your camera or screen is on. The call
  notification shows the channel, the time and what is on, and its mute and
  hang-up buttons work on the lock screen without unlocking the phone; there it
  hides the channel name when the phone hides notification content.

## Notifications

- A notification inbox for each account, opened from the bell at the top of the
  channel list: mentions, replies to your messages, `@everyone` and direct
  messages, with the reason for each one. Opening one takes you to the message
  and marks it as read; you can also mark all the loaded ones as read.
- Mention counts in red next to each channel and direct conversation, on each
  account in the server bar and on the bell. A channel with new messages shows
  its name in white and a dot on the right.
- Notification settings for each server and, with "Use the server default" as
  the starting point, for each channel; hold a channel in the list or use the
  conversation menu. You choose which messages notify (all, mentions only or
  nothing), mute for 15 minutes up to 24 hours or until you turn it back on, and
  hide `@everyone` or direct mentions. Direct conversations can be muted too.
- Muting removes the new-message dot and dims the channel, but mentions still
  count. Hiding `@everyone` or mentions removes them from the count.
- A channel's notification level is saved on the server and shared with the
  other Papo clients. Turn off "Sincronizar com o servidor" for a channel or for
  the whole server to keep a different level on this phone.
- System notifications in the Android notification shade, one per conversation
  and grouped by account, following those settings. Android shows them as
  conversations: the title next to the time, who wrote and the message, with the
  conversation's picture. A channel's notification is titled with the server and
  the channel and carries the server's picture; a direct conversation's is
  titled with the server and carries the person's. How many lines a collapsed
  notification shows is up to the phone's system. For this, Android keeps the
  title and picture of the conversations that notified outside the app's
  encryption, never the messages; they do not show when you hold the app icon,
  and are erased with the account, when the local data is erased and when the
  notification content is always hidden. "Marcar como lida" marks the
  conversation read and removes the notification, and "Responder" sends a
  message from the notification itself, when you may write in that channel and
  the notification content is not hidden. Both ask for the phone to be unlocked.
  With the app lock on and the app locked, the two buttons stay and ask for your
  fingerprint before acting; the app does not open and locks again afterwards. A
  push shown with the app closed or in the background has the same two buttons,
  and the messages of a conversation pile up as lines of one notification. When
  the app can reach the account without you (it is open, or the app lock is
  off), it then turns the push, without ringing again, into the same
  notification it builds itself: "Servidor #canal" as the title, the server's
  picture, and the name and picture of who wrote each line, for people and
  webhooks. With the app lock on and the app locked it cannot read the account:
  a server that sets `PUBLIC_URL` sends in the push the server, channel and
  author names and the address of the author's public picture, and the app
  builds the same notification from that, with the server's picture from a
  small encrypted index of your accounts (server address, your user and the
  server's picture, nothing about conversations or people), which opens without
  the fingerprint. The author's picture is fetched without your session, only
  from that server's own picture addresses for the same author (an `http`
  server only if it is one of your accounts) or from an allowed avatar site,
  and is kept only in memory. A server without `PUBLIC_URL`, or with pushes set
  to hide the content, leaves the push as the server sent it. Hiding the notification
  content turns the index off and erases it. A message without text says what it brings
  ("📷 Foto", "🎥 Vídeo", "🎤 Mensagem de voz", "📄 file name", "📷 3 fotos", or the
  embed's title). A photo, GIF or video shows its picture in the notification:
  in place of the label when the message has no text, and above the text when
  it has, as in Discord (collapsed, a small picture on the right). The picture
  is kept only in the app's memory and not shown once the app locks; sensitive
  attachments never show it. When a push does not say who wrote (a server
  without that in the push, and no line in the inbox), the app reads the
  message itself to find the author's picture, if a session is open. A push without text that the app
  cannot resolve (app locked) says "Enviou um anexo ou embed". Tapping a
  notification opens the message, after the unlock when the app lock is on. Each
  account has its own Android notification channels (mentions and replies,
  direct messages, messages), where you can change the sound and vibration. All
  three put a badge on the app icon; whether it is a dot or a number is the
  phone's setting, and with numbers a conversation adds its mentions, or one
  when it has none (a message without a mention only notifies with the level set
  to all). Each message shows its author's picture, or the webhook's, when the
  app gets it within about two seconds; otherwise the notification shows the
  initial and does not wait. A picture on another site is never fetched.
- "Notificações em segundo plano", in the app settings, off by default: keeps
  the connection to your servers open while the app is off the screen, so
  messages notify without depending on push. It is for a server without push,
  or without the push credential of this app. While it is on, Android shows a
  permanent "Papo conectado para receber notificações" notification, with a
  "Desligar" button, and the app uses more battery. The app also removes this
  phone's push registration from each server, so a message notifies once;
  turning the option off registers again. The screen offers to ask Android not
  to restrict the app's battery use: without that, Android may cut the
  connection while the phone is idle and notifications arrive late. After the
  phone restarts, the connection comes back by itself only when the app lock
  is off; with the lock on, a notification asks you to open the app. With this
  option on, the app lock locks only the screen: your accounts stay connected
  and their keys stay in memory behind the lock, so notifications keep
  arriving and their buttons keep working, until you turn the option off.
- Push notifications with the app closed or in the background, when the server
  has push turned on and has the push credential of the Firebase project the app
  was built with: the app tells the server which project it belongs to when it
  registers, and a server without that credential refuses the registration.
  The app shows them from what the server sends, without opening the account,
  so mute, the notification level and hiding `@everyone` or mentions do not
  apply to them, and the text follows the server's preview setting. Reading
  the conversation clears its pushes. Tapping one opens the app, after the
  unlock when the app lock is on, and then the conversation at that message.
  As they arrive they have no author picture; the app adds it afterwards, as
  described above. The push does not
  say which server or account it is for, so the app opens the active account if
  it has that conversation and otherwise the first account that has it. Two
  accounts on the same server cannot both receive pushes on one phone: the
  server keeps one account per device, the last one that registered.

## Server administration

- "Administração", in the server settings, shows only the areas your account
  may manage, one change at a time.
- **Overview:** the server's name, picture, owner, creation date and counts.
  Change the name and the picture, and open or close the server with a
  password. Changing the password, closing the server or opening it signs
  everyone out of the server, this phone included: the app asks before
  saving, and afterwards the account shows as an expired session.
- **Emojis:** search by name, add one (name and picture, reduced to 512 px
  and 256 KB) and delete one. On a server that announces new emojis
  (`emoji_created`), an emoji created by anyone appears at once everywhere in
  the app; a deleted one is only noticed on the next reload.
- **Members:** give and take roles, ban and unban, and, for the server's
  owner, create a single-use password reset link. Banning also signs out the
  other accounts that used the same network address and refuses sign-in from
  it while the ban lasts.
- **Channels:** the channels under their categories, grouped as in the
  conversation list. Create a text channel, a voice channel or a category,
  order them with up and down buttons, move a channel to another category,
  delete, and set per role who reads, sends, deletes others' messages and
  joins the voice; a channel with no role set is open to everyone. Ordering
  and moving are a draft: nothing is sent until you tap **Salvar**, and
  **Descartar** undoes it; creating, deleting and editing wait while a draft
  is pending. Saving puts each channel inside its category's block in the
  server's order, so apps that follow only that order show the same tree, and
  moving a category takes its channels along. It can take several requests,
  with the progress shown; if one fails, the app reloads and keeps your draft.
  A channel that another app would show elsewhere is pointed out, with
  **Alinhar** to fix it.
- **Roles:** create, edit and delete, with name, colour and permissions.
- **Webhooks:** create one for a text or voice channel, change its display
  name and picture, and revoke it. The token is shown once, when the webhook
  is created, with buttons to copy it and the address to post to.
- **Audit log:** who did what and when, newest first, loaded as you scroll,
  with filters by action, person, kind and period; an action this version
  does not know is shown by its code.

## Current limitations

- The notifications that follow your settings (mute, level, hiding `@everyone`
  or mentions) arrive only while the app is open. With the app closed or in the
  background only the server's push arrives, and only if the server has it
  turned on.
- The title and picture Android keeps of a conversation that notified stay
  there after you dismiss the notification, also when the channel is gone or
  you lose access to it, until the system replaces them with others or they
  are erased. They leave the ones shown when you hold the app icon right after
  the notification; if the system takes long to keep them, they stay there. A
  push that arrives without the app knowing its conversation, and with no
  other notification of it, has no title.
- The app icon badge exists only while there are notifications in the shade:
  Android has no other way to badge the icon. The server's push carries no
  mention count, so in the background each push adds one, and reading on
  another device does not clear it.
- Mute, the server-wide level and hiding `@everyone` or mentions stay on this
  phone: the server does not store them, so they do not follow you to other Papo
  clients or to another phone. Direct conversations have no level on the server, only mute.
- The mention count reads up to 500 notifications per account and shows "99+"
  beyond that. Reading on another device reaches the phone only when the app
  reconnects or comes back to the front, because the server does not announce
  it. Push notifications of a conversation leave the shade when you read that
  conversation on this phone, on servers that tag each push with its
  conversation; on a server that does not, and when you read on another device,
  a push already in the shade stays until you open or dismiss it. A channel set
  to "nothing" on the server
  gets no notifications from it, so it shows no count.
- Server administration follows what the server offers. There is no role
  hierarchy: whoever manages roles can give any role to anyone. The server
  never checks the "ban members" permission, so the app shows it without
  letting you change it. Someone who loses a role is only told by the server
  on their next refused action or reload. A webhook's token cannot be shown
  again, and a webhook cannot move to another channel. Most of these changes
  have no event, so what another administrator changes appears when the
  screen is opened or reloaded.
- The server announces a deleted message only to who is connected at that
  moment. The app removes what it missed when it reloads the newest messages
  of a conversation (the last 40); a message deleted while the app was
  disconnected and older than those may stay in the stored history until that
  history is trimmed.
- Closing a direct conversation reaches your other devices only when they
  load the list again, because the server does not announce it.
- A server's own theme stays on this phone. The account preferences kept on the
  server for notifications apply to the notifications the app builds while it
  is connected; push notifications with the app closed or in the background
  arrive as the server sends them, since the server does not use these
  preferences itself.
- Your avatar cannot be removed once set, only replaced, and an animated avatar or
  banner is not cropped: it goes as it is when it fits the size limits and is
  refused otherwise; there is no "invisible"
  status.
- Changing your password ends every session of the account, this one included,
  and the server does not check the current password, so the app only asks you
  to confirm. The check on the new password in the app is basic (8 characters, a
  capital letter and a symbol); the server may ask for more.
- A webhook's avatar is shown when it is stored on the server or, for a message
  that brings its own author picture (a bridge from Discord, for instance), when
  that picture is on Discord's image servers (`cdn.discordapp.com`,
  `media.discordapp.net`). The phone then downloads it straight from Discord,
  without the Papo session, so Discord sees your address when the picture
  loads. A picture on any other site shows initials instead.
- In calls: the phone's sound goes out mixed into your microphone, not as
  the sound of a shared screen, because the WebRTC library on Android sends a
  single recording: the others hear it at the volume they set for you, and
  while it goes out they see your microphone as on even when you muted
  yourself, since the server only passes on the audio of whoever is not
  muted. Apps that forbid recording their sound, and calls, are left out by
  Android. Bluetooth headsets can be chosen
  on Android 12 or newer. With push to talk, the others can take up to about a
  second to hear you, since the server updates who is heard once a second.
  Calls exist only in voice channels: the server has none in direct messages.
  Your camera and your screen cannot be shared at the same time, and other
  people see your camera as a shared screen.
- Animated images (GIF, animated WebP and APNG) stay still when the phone has
  animations removed, and an APNG larger than 1024 × 1024 shows only its first
  frame.
- Videos and audio pause when you leave the app and do not keep playing in the
  background. A video playing in a message stops, and loses its place, when it
  scrolls off the screen.
- YouTube needs Android System WebView 133 or newer; with an older one, YouTube
  videos open outside the app. Opened full screen from the card, a YouTube video
  starts from the beginning.
- A link preview shows one image and no footer icon, because the server does not
  serve more: a custom preview with both a thumbnail and an image shows only the
  thumbnail.
- Save and share in the viewer cover images and GIFs, attached or from link
  previews, and attached videos (the viewer's top bar shows the file name with
  its size in smaller type below it); a video card in the conversation has no
  name or **Baixar** line; the video's **Baixar vídeo** and **Compartilhar
  vídeo** are in the menu you get by holding the message, and in the full-screen
  player's top bar. Audio is saved with **Baixar**. Videos from links are
  not in the viewer: they play in their card or full screen. In the viewer,
  while a file downloads to be saved or shared, its button turns into a ring
  that fills up and the top bar shows how much arrived ("12.3 MB of 33.1 MB").
  In a conversation, **Baixar** on a file or audio and **Baixar vídeo** or
  **Compartilhar vídeo** in the message menu show a floating popup with the
  file name, a bar of how much arrived and **Cancelar**; cancelling leaves
  nothing in Downloads. Saving goes straight to Downloads as the file arrives,
  so large files are saved too; sharing a video still reads it whole into
  memory, so a very large one may fail. A video card takes the proportion of
  the video's cover frame, so a video with no size from the server no longer
  shows side bars.
- A photo from **Câmera** over 20 MB is refused (use "Foto ou vídeo" for it).
  The location is removed from JPEG photos (the GPS data of the EXIF) and from
  MP4 and MOV videos (the `©xyz` and `loci` boxes of the `moov`, up to 16 MB of
  it): other formats, and location written elsewhere in the file (XMP, maker
  notes, iPhone `mdta` keys), go as they are.
  Items from the keyboard are limited to 20 MB each.
- Compression covers videos picked from the gallery or the files, or recorded
  from the clip; the ones that come from the keyboard or are pasted, and the
  ones whose size the phone does not tell, do not offer it. It stops when you
  leave the conversation for another one or the app closes or locks, does not
  start during a voice call, and may fail with a format the phone cannot
  decode. An HDR video loses its HDR. The compressed videos waiting to be sent
  take at most 210 MB of memory in all: past that, you have to send or remove
  one first.
- Messages with files waiting to be sent, and files attached to a draft, are
  lost when the app locks or closes; only text messages are kept.
- The media auto-download choices cover what conversations show. Avatars, server
  icons and the server's emoji always download, the full-screen viewer downloads
  what you open in it (and the images you swipe to), and notifications still
  show the photo's thumbnail. Audio, videos and
  files already downloaded only on a tap.
- Files shared from another app are read from that app when the message is
  sent, and only while Papo stays open: closing it with Back before they go
  out, or the system closing it, loses the access, and the file has to be
  shared again. A share whose conversation was not picked yet is lost when the
  app closes. The share sheet shows Papo only, not its conversations (no direct
  share targets).
- A voice message cannot be recorded during a voice call, and leaving the app
  stops the recording: it is kept to listen to and send when you come back. It
  is discarded when you leave the conversation or the app locks. The microphone
  permission you refuse for good has to be given in the phone's settings.
- The interface has Portuguese, English and Spanish only. The names of an
  account's notification channels change to the new language only the next time
  that account notifies, not at the moment the language changes. A mention of
  someone the app does not know shows as "@?" in copied text and "@usuário",
  "@user" or "@usuario" on screen.
