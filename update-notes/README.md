# Update notes

The app shows these notes in the language of its interface:

- the notes of a new version, in the "New version" popup and in "Updates", in the app
  settings;
- the notes of the installed version, in "Updates". The build puts the file of its own
  version in the app, so they also show without a connection.

They are only a summary, written separately: the full notes, in English, stay in
[`releases/`](../releases/README.md) and are the ones shown on GitHub.

## Files

- `Unreleased.json`: what changed since the last final version. It has zero bytes while
  there is nothing to show.
- `vX.Y.Z.json`: the notes of a final version. When releasing it, move the content of
  `Unreleased.json` here and leave `Unreleased.json` empty. Betas use `Unreleased.json`.

Versions released before this folder existed (up to 0.12.3) have no file.

## Format

The three languages of the interface, with the same items in the same order:

```json
{
  "pt": ["Adicionado suporte para comprimir vídeos em diferentes tamanhos"],
  "en": ["Added support for compressing videos to different sizes"],
  "es": ["Se añadió la compresión de vídeos en diferentes tamaños"]
}
```

- From 1 to 8 items, each on one line and up to 140 characters long. `tools/release.py`
  checks this.
- Plain text: no Markdown and no links.
- Say what changes for the people who use the app, in simple words and without technical
  details.
- One sentence for each change. Put small fixes together in a single item.
