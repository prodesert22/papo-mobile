## Messages

- While you type `@`, each person in the suggestions shows their status on
  the avatar: green when available, yellow when away, red when busy and grey
  when offline.

## Profile

- The status message and the description take emojis, both Unicode and the
  server's own: typing `:` shows the same suggestions as the message field, a
  button at the end of each field opens the emoji picker, and server emojis
  show as images in the field, in your profile and in the member list.

## Notifications

- A new message without a mention now puts a badge on the app icon too, in
  channels whose notification level is "all messages" (with "only mentions",
  the default, such a message does not notify, so there is nothing to badge).
  The badge comes from the notifications in the shade, and whether it shows a dot
  or a number is a setting of the phone: with numbers on, mentions add their
  count and each other conversation adds one. The "Mensagens" notification
  channel of each account is created again for this, so a custom sound set
  on it has to be chosen again.

## Fixes

- A picture the server left without a thumbnail (it skips them when busy or
  when a large photo takes too long) shows in the conversation and opens in
  the viewer, instead of appearing only as a file to download. Pictures up to
  8 MB load by themselves; larger ones show a frame and load when tapped.
- With the keyboard open, the "Alterações não salvas" bar no longer covers the
  field you are editing on the profile screen; "Salvar" stays at the top.
