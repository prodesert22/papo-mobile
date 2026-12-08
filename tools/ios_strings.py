"""Gera os catálogos de strings do app iOS a partir das strings do Compose (AGENTS.md, regra 10: o texto mora no strings.xml).

Uso: python3 -I tools/ios_strings.py <pasta composeResources> <pasta de saída>

Escreve `Localizable.xcstrings` (todas as strings, com os plurais) e `InfoPlist.xcstrings` (os textos que o sistema mostra a
partir do Info.plist). A pasta `values` é o português, o idioma de origem; `values-en` e `values-es` são as traduções. Os
marcadores do Android viram os do Foundation: `%1$s` vira `%1$@`, `%1$d` vira `%1$lld` (o `Int` do Swift tem 64 bits) e um `%`
literal vira `%%`. Uma string com escape (`\n`, `\'`) ou marcação faz o script falhar, em vez de gerar um catálogo que mostra
outra coisa. Os textos do Info.plist não passam pelo formatador e não podem ter `%`.
"""

import json
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

SOURCE_LANGUAGE = "pt-BR"
LANGUAGES = {"values": SOURCE_LANGUAGE, "values-en": "en", "values-es": "es"}

# Chaves do Info.plist e a string que cada uma usa.
INFO_PLIST = {
    "CFBundleDisplayName": "app_name",
    "NSFaceIDUsageDescription": "ios_face_id_usage",
    "NSCameraUsageDescription": "ios_camera_usage",
    "NSMicrophoneUsageDescription": "ios_microphone_usage",
    "NSPhotoLibraryAddUsageDescription": "ios_photo_add_usage",
}

# Um marcador do Android (`%1$s`, `%2$d`, `%s`) ou um `%` solto.
TOKEN = re.compile(r"%(\d+\$)?([sd])?")


class StringsError(Exception):
    pass


def convert(text, key):
    """
    O texto de uma string como formato do Foundation. Um `%` que não abre marcador é literal no Compose (`Voz: %1$d %`) e
    vira `%%`: por isso o app iOS passa toda string pelo formatador, mesmo sem argumentos.
    """
    if "\\" in text:
        raise StringsError(f"{key}: escape que o conversor não trata em {text!r}")

    def replace(match):
        if match.group(2) is None:
            return "%%"
        return f"%{match.group(1) or ''}{'@' if match.group(2) == 's' else 'lld'}"

    return TOKEN.sub(replace, text)


def read_values(folder):
    """As strings e os plurais de uma pasta `values*`: {chave: texto} e {chave: {quantidade: texto}}."""
    path = Path(folder) / "strings.xml"
    # O arquivo é do próprio repositório; o ElementTree não busca entidades externas.
    root = ET.parse(path).getroot()
    strings, plurals = {}, {}
    for element in root:
        key = element.get("name")
        if element.tag == "string":
            if len(element):
                raise StringsError(f"{key}: marcação dentro da string")
            strings[key] = convert(element.text or "", key)
        elif element.tag == "plurals":
            plurals[key] = {item.get("quantity"): convert(item.text or "", key) for item in element.findall("item")}
        else:
            raise StringsError(f"{path}: elemento {element.tag} desconhecido")
    return strings, plurals


def unit(value):
    return {"stringUnit": {"state": "translated", "value": value}}


def build(resources):
    """Os dois catálogos, como dicionários prontos para virar JSON."""
    by_language = {}
    for folder, language in LANGUAGES.items():
        path = Path(resources) / folder
        if (path / "strings.xml").exists():
            by_language[language] = read_values(path)
    if SOURCE_LANGUAGE not in by_language:
        raise StringsError(f"{resources}/values/strings.xml não existe")

    source_strings, source_plurals = by_language[SOURCE_LANGUAGE]
    entries = {}
    for key in sorted(source_strings):
        localizations = {}
        for language, (strings, _) in by_language.items():
            if key in strings:
                localizations[language] = unit(strings[key])
        entries[key] = {"extractionState": "manual", "localizations": localizations}
    for key in sorted(source_plurals):
        localizations = {}
        for language, (_, plurals) in by_language.items():
            if key in plurals:
                variants = {quantity: unit(text) for quantity, text in sorted(plurals[key].items())}
                localizations[language] = {"variations": {"plural": variants}}
        entries[key] = {"extractionState": "manual", "localizations": localizations}

    info = {}
    for plist_key, string_key in INFO_PLIST.items():
        if string_key not in source_strings:
            raise StringsError(f"o Info.plist usa a string {string_key}, que não existe")
        for language, (strings, _) in by_language.items():
            if "%" in strings.get(string_key, ""):
                raise StringsError(f"{string_key} ({language}): o Info.plist não formata, e o texto tem %")
        localizations = {
            language: unit(strings[string_key]) for language, (strings, _) in by_language.items() if string_key in strings
        }
        info[plist_key] = {"extractionState": "manual", "localizations": localizations}

    def catalog(strings):
        return {"sourceLanguage": SOURCE_LANGUAGE, "strings": dict(sorted(strings.items())), "version": "1.0"}

    return catalog(entries), catalog(info)


def write(resources, out):
    localizable, info = build(resources)
    out = Path(out)
    out.mkdir(parents=True, exist_ok=True)
    for name, data in (("Localizable.xcstrings", localizable), ("InfoPlist.xcstrings", info)):
        text = json.dumps(data, ensure_ascii=False, indent=2, sort_keys=False) + "\n"
        target = out / name
        # Só reescreve o que mudou, para o Xcode não recompilar os catálogos a cada build.
        if not target.exists() or target.read_text(encoding="utf-8") != text:
            target.write_text(text, encoding="utf-8")


def main(argv):
    if len(argv) != 3:
        print(__doc__.strip().splitlines()[2], file=sys.stderr)
        return 2
    try:
        write(argv[1], argv[2])
    except (StringsError, ET.ParseError) as error:
        print(f"ios_strings: {error}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
