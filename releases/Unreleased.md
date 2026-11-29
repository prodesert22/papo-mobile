## App

- The app tells you when a newer version is out: a strip at the top of the
  channel list, a line in "Sobre o Papo Mobile" with a "Verificar agora"
  button, and a dot on the settings icon. It asks GitHub for the project's
  latest release at most once a day and opens the release page in the
  browser; it does not download or install anything. "Avisar de novas
  versões", in the app settings, turns it off.

## Servers and accounts

- The server information screen has a clearer layout, with the server's icon
  and name at the top and each detail on its own line, and a "Copiar endereço"
  button that copies the server's full address to paste on another device.
  Without a connection it keeps what it already knew and offers "Tentar de
  novo".
- Server administration in the app: "Administração", in the server settings,
  shows the areas your account may manage. You can add and delete the
  server's emojis, give and take members' roles, ban and unban members and,
  as the server's owner, create a single-use password reset link. You can
  create, order, move between categories and delete channels and set who has
  access to each one by role; ordering and moving are a draft that is only
  sent when you tap "Salvar", and the saved order is the one other apps
  follow. You can create, edit and delete roles with their
  name, colour and permissions. You can create, rename and revoke webhooks,
  copying the token when one is created, and read the audit log with filters
  by action, person, kind and period. And you can change the server's name
  and picture and open or close it with a password; changing the password or
  the access signs everyone out of the server, and the app asks before.

## Messages

- A message you jump to (from a notification, a reply, the search, the pinned
  list or the inbox) is highlighted more clearly for a couple of seconds so
  you can find it. Tapping a push notification now goes to its message, not
  only to the conversation.
- New "Câmera" item in the clip menu: it opens the phone's camera app and the
  photo comes back as an attachment, kept only in memory until it is sent.
  While that camera is in front, the app lock waits for the photo (at most 3
  minutes) instead of locking at once, and a short "Aguardando a foto da
  câmera" notification keeps Android from closing the app.
- The location a JPEG photo carries is now removed when the photo is sent,
  from the gallery, a file, the keyboard or the camera. Before, the app only
  warned that the photo had it.
- Photos taken upright no longer show lying on their side in the conversation
  and in other apps: a JPEG marked as rotated is rewritten upright when it is
  attached.
- On a server that announces new emojis, an emoji created by anyone shows up
  at once in the emoji picker, in messages and in the administration, without
  reloading. Older servers keep working as before.
- Reply previews, the inbox, search results, the pinned list and the last
  message of a direct conversation show the server's emojis as images instead
  of `:name:`.

## Notifications

- The notifications the app shows while it is open now carry the server's
  name and picture, and two actions: "Marcar como lida", which marks the
  conversation read, and "Responder", which sends a message from the
  notification itself. A sender's picture that arrives late is added without
  ringing again. Push notifications, with the app closed or in the
  background, have the same two actions, and they follow the choice of what
  notifications show. With the app lock on and the app locked, an action asks
  for your fingerprint, acts without opening the app, and the app locks again.
  Reading a conversation clears its push notifications on any server.
- Push notifications of the same conversation now pile up as lines of one
  notification instead of one notification per message. When the app can
  reach the account without your fingerprint, it turns the push into the full
  notification: "Servidor #canal", the server's picture and the name and
  picture of who wrote, for people and webhooks. With the app locked, the
  same look comes from a small encrypted cache of what earlier notifications
  showed, for anyone who already appeared in one; hiding the notification
  content turns it off.
- Webhook messages that bring their own author picture from Discord (a bridge,
  for instance) now show it in conversations, the inbox, search and
  notifications. The phone downloads it straight from Discord's image servers;
  pictures on any other site still show initials.
- New option "Notificações em segundo plano", in the app settings, off by
  default: it keeps the connection open while the app is off the screen, so
  messages notify without push, with the server's name, pictures and the two
  actions. It is for servers without push for this app. While it is on,
  Android shows a permanent notification with a "Desligar" button, the app
  uses more battery and stops receiving push from the server, and the app
  lock locks only the screen: your accounts stay connected behind it.

## Fixes

- Turning the phone sideways in a conversation no longer opens the member
  list by itself. The list also keeps its intended width of at most 320 dp,
  instead of covering most of the screen in landscape.
- Push notifications come back by themselves when the server loses or turns
  off the phone's registration: the app now renews it about twice a day when
  it starts, and once right after this update. Before, it registered once and
  push with the app closed stayed off until Android changed the phone's push
  token.
- Reading a conversation now clears its older push notifications from the
  shade, not only the one you tapped.
- An empty notification group with the account's name no longer stays in the
  shade after its last conversation is read or its message is deleted.
- Messages deleted on the server while the app could not hear it (off the
  screen, without network, locked) no longer stay in the conversation
  history. When the app reloads the newest messages of a conversation,
  anything it had stored in the range that page covers and the server no
  longer has is removed, along with its notification, its entry in the
  notification inbox, its place in the pinned list and the last-message
  preview. A deleted message older than that newest page may still show until
  the app's stored history is trimmed.
