## New

- Notifications of a message with text and a photo, GIF or video show the
  picture too, as in Discord: above the text when expanded, and small on the
  right when collapsed. Before, only messages without text showed it.

## Fixes

- Push notifications shown with the app closed or in the background now show the
  picture of who wrote when their name in the app is the same as in the push: people
  without a nickname, and webhooks. Android kept the initial it had drawn first.
- With a session open, a push that does not say who wrote (servers that do not
  send it, channels notifying every message) now shows the author's picture: the
  app reads the message to find them.
- With the app locked, pushes from people the Discord bridge posts (one webhook
  per person in each channel, all with the same name) kept their picture only
  until the same person wrote in a second channel; after that they showed the
  initial. The app now tells them apart by the channel.
