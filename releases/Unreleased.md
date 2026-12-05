## New

- Search and send GIFs and stickers from KLIPY: the emoji drawer has **GIFs**
  and **Figurinhas** tabs with what is trending and a search, and a tap sends
  the item right away as a message of its own, replying to the message you are
  replying to and keeping what you typed. The search goes from the phone
  straight to KLIPY, only once you open one of the tabs; KLIPY sees the phone's
  address and the search, never your accounts or messages.

- **Account preferences**, in the server settings, kept on the server like on
  the web and in the TUI: theme (app setting, light or dark), notifications
  (on or off, mentions, sound, message preview) and messages (text size,
  spacing, time and pictures).

## Changes

- GIFs from Tenor, GIPHY and KLIPY show on their own, as in Discord, without
  the site's name and the GIF's title below them, and a message that is only a
  GIF link shows just the GIF, without the address above it.
- Searching for a name (mentions, members, the conversation switcher) also finds
  it with a letter missing, as long as three or more letters come in order:
  `cantr` finds "cantorvivo". These come after the exact matches.

## Fixes

- The app no longer follows a redirect from a Papo server. Before, a server
  answering with a redirect to another address made the app send your session
  to that address too.
- With a large system font, the conversation's top bar grows to fit the
  channel name and topic, so the topic no longer covers the first message.
- The buttons at the top of the channel list and the category tabs of the
  emoji drawer are now 48 dp, the minimum touch size of the accessibility
  guidelines.
