## New

- Notifications of a message with text and a photo, GIF or video show the
  picture too, as in Discord: above the text when expanded, and small on the
  right when collapsed. Before, only messages without text showed it.

## Changes

- With the app lock on and the app locked, push notifications show the server
  and channel names, the author's display name and picture and the server's
  picture from what the server sends in the push, also for people and webhooks
  that never appeared in a notification before. This needs a Papo server with
  `PUBLIC_URL` set; with other servers, or with pushes set to hide the content,
  a push stays as the server sent it while the app is locked. The app no longer
  keeps names or pictures of people on the device for this: only your accounts'
  server addresses, users and server pictures, encrypted.

## Fixes

- Push notifications shown with the app closed or in the background now show the
  picture of who wrote when their name in the app is the same as in the push: people
  without a nickname, and webhooks. Android kept the initial it had drawn first.
- A push conversation no longer shows the same person twice, once without a
  picture and once with it, when an earlier message of theirs stayed as the
  server sent it and a later one got their name and picture.
