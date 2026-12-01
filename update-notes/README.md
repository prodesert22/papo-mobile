# Notas do popup de atualização

O popup "Nova versão" do app mostra estas notas, no idioma da interface. Elas são só um
resumo, escrito à parte: as notas completas, em inglês, continuam em
[`releases/`](../releases/README.md) e são as que aparecem no GitHub.

## Arquivos

- `Unreleased.json` — o que mudou desde a última versão final. Fica com zero bytes
  enquanto não há nada.
- `vX.Y.Z.json` — as notas da versão final. Ao lançar, mova para ele o conteúdo do
  `Unreleased.json` e deixe o `Unreleased.json` vazio. Betas usam o `Unreleased.json`.

As versões lançadas antes desta pasta (até a 0.12.3) não têm arquivo.

## Formato

Os três idiomas da interface, com os mesmos itens na mesma ordem:

```json
{
  "pt": ["Adicionado suporte para comprimir vídeos em diferentes tamanhos"],
  "en": ["Added support for compressing videos to different sizes"],
  "es": ["Se añadió la compresión de vídeos en diferentes tamaños"]
}
```

- De 1 a 8 itens, cada um numa linha, com até 140 caracteres. `tools/release.py` confere.
- Texto puro: sem Markdown, sem links.
- Diga o que muda para quem usa o app, em palavras simples e sem detalhe técnico.
- Uma frase por novidade. Junte as correções pequenas numa só.
