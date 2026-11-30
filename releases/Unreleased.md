## Language

- The interface is now in Portuguese, English and Spanish, and follows the
  phone's language (any other language stays in Portuguese). On Android 13 or
  newer you can also pick a language for Papo alone in the phone's settings.
- Dates and times follow the language and the phone's 12 or 24-hour clock.
- The emoji picker names each emoji in the interface language, and the search
  finds emojis by name or keyword in Portuguese, English or Spanish.
- The notification channels of each account are renamed when the language
  changes.

## Channels

- Opening the app after it was closed goes back to the conversation you had
  open in that account, channel or direct conversation, instead of the first
  channel of the list. If it was deleted or you can no longer read it, the app
  opens the first channel as before.
- The member list of a channel shows only the people who can read it: the
  owner and the roles allowed in a restricted channel, with a "Quem pode ver
  #canal" line, and everyone in a channel open to all. It follows role changes
  while it is open.

## Messages

- Text messages waiting to be sent are no longer lost when the app locks or
  closes. One that had not left goes out after you unlock; one that was
  leaving comes back as unconfirmed, for you to send again or discard.
  Messages with files are still lost.
- APNG emojis and images now animate, like GIFs.
- New "Vídeo" item in the clip menu: it records with the phone's camera (up
  to 150 seconds and 100 MB) and attaches the video. The camera saves it in
  the gallery, in Movies/Papo; giving up leaves nothing there.
- The location an MP4 or MOV video carries is now removed when it is sent,
  recorded with "Vídeo" or picked from the gallery.
- New "Embed" item in the clip menu: a screen to build a card with every part
  the server accepts (title, link, description, colour, author, fields,
  image, thumbnail, video, footer), with the limits counted as you type and a
  live preview that looks like the sent message.

## Notifications

- A message with only a photo, video, audio, file or embed no longer shows an
  empty notification: it says what was sent ("📷 Foto", "🎥 Vídeo", "🎤
  Mensagem de voz", the file name, the embed's title), and a photo, GIF or
  video shows its picture, like WhatsApp. With the app locked, a push without
  text says "Enviou um anexo ou embed".

## Fixes

- The clip menu opens right above the clip button instead of floating higher
  up the screen.
- The same animated emoji repeated on screen (twice in a message, for
  instance) now animates in every copy; before, only one of them did, or
  none.
- Taking a photo with "Câmera" could close the app by itself: on Android 11
  to 13, and on any phone when the photo ended right after it started (for
  instance with no camera app to open). The camera's waiting notice no
  longer does that.
