- Papo now shows up in Android's Share sheet: photos, videos, documents, music,
  links (a Spotify song, for example) and text from any app can be shared to a
  conversation. After the app lock, "Enviar para" lists the conversations of
  every account grouped by server, with its channels and direct messages, a
  search by server, channel or person and a filter per server. The files and
  the text go to the composer of the conversation you pick, for you to review
  and send.
- With the app lock on and the app locked, a push now shows the picture of who
  wrote it also the first time that person or webhook notifies, on servers that
  say in the push who wrote (`author_id`, or `webhook_id` and
  `author_avatar_url`). The app fetches the public picture from the server,
  without your session, and keeps it in the encrypted notification cache, which
  now also holds the server's address. In a direct conversation this works with
  any server.
- A call no longer ends by itself right after you join a voice channel you had
  just left, or had just left on another device: the server's notice that the
  earlier call ended could arrive after the new one started, and the app took
  it for the new call. It needs a server that tells the two apart.
- A call no longer ends when the voice channel of a call you are in on another
  device is closed, on a server that says which channel was closed.
- In a call, each camera and shared screen is now shown in the place the
  server says it is sent to, on a server that says so, instead of the place
  the app worked out by itself.
