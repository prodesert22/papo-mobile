- With the app lock on and the app locked, a push now shows the picture of who
  wrote it also the first time that person or webhook notifies, on servers that
  say in the push who wrote (`author_id`, or `webhook_id` and
  `author_avatar_url`). The app fetches the public picture from the server,
  without your session, and keeps it in the encrypted notification cache, which
  now also holds the server's address. In a direct conversation this works with
  any server.
