## New

- Spoilers in messages: text between `||` (as in Discord), or everything after a
  `spoiler:` label at the start of the message (or a `**spoiler:**` label
  anywhere, as the Discord bridge writes it), shows as a bar slightly different
  from the background until you tap it; the label itself is not shown, as in
  Discord. Links and mentions inside a hidden spoiler do nothing until it is
  shown, link previews wait for it, and hidden text cannot be selected or
  copied. Previews, replies, search, the notifications inbox and notifications
  built by the app show `▇▇▇` in its place, also when the server cut the text
  before the spoiler's end. The message box keeps the `||` as text.
- A formatting bar appears below the message box while text is selected:
  spoiler, bold, italic, strikethrough, code, code block, quote, link and
  bulleted and numbered lists. Each button adds the formatting, or removes it
  when the selection already has it.
- Spoiler attachments: the eye on a file in the message box marks it as a
  spoiler, and received spoiler attachments, also the ones whose name starts
  with `SPOILER_`, stay covered until you tap them. A file picked with that name
  starts marked, and unmarking it sends it without the prefix. The `SPOILER_`
  prefix is not shown in file names. Notifications never show a spoiler
  attachment, and a message's menu offers to save or share a spoiler video only
  after it is uncovered. Needs a
  server with spoiler attachments (`spoiler_attachments`); on an older server the
  file goes with the `SPOILER_` name, which apps that know the prefix still hide.
- Favorite emoji: hold an emoji in the picker to add it to "Favoritos", right
  above "Usados recentemente"; favorites carry a small yellow star everywhere in
  the picker. Hold it again to remove it.
- Hidden emoji: from the same menu, hide an emoji from the picker and the quick
  reactions; hidden ones are kept in "Ocultos", at the end, where you can show
  them again.
