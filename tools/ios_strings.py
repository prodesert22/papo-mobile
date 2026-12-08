"""Gera os catálogos de strings do app iOS a partir das strings do Compose (AGENTS.md, regra 10: o texto mora no strings.xml).

Uso: python3 -I tools/ios_strings.py <pasta composeResources> <pasta de saída>

Escreve `Localizable.xcstrings` (todas as strings, com os plurais) e `InfoPlist.xcstrings` (os textos que o sistema mostra a
partir do Info.plist). Cada extensão do app (compartilhar, transmitir a tela) ganha, numa subpasta com o nome dela, um par de
catálogos só com as strings que usa (`EXTENSIONS`): o processo da extensão não carrega as mais de mil do app. A pasta `values` é
o português, o idioma de origem; `values-en` e `values-es` são as traduções. Os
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

# As extensões do app: a subpasta de saída, as strings que ela usa e os textos do Info.plist dela. A extensão lê as strings direto
# do catálogo (`NSLocalizedString`, sem formatador), por isso o texto não pode ter marcador nem `%`.
EXTENSIONS = {
    "Share": {
        "strings": ["action_close", "ios_share_preparing", "ios_share_open_papo", "ios_share_failed"],
        "info": {"CFBundleDisplayName": "app_name"},
    },
    "Broadcast": {
        "strings": ["ios_broadcast_not_in_call", "ios_broadcast_ended"],
        "info": {"CFBundleDisplayName": "app_name"},
    },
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


def load(resources):
    """Os textos de cada idioma que existe em [resources]: {idioma: (strings, plurais)}; o português é obrigatório."""
    by_language = {}
    for folder, language in LANGUAGES.items():
        path = Path(resources) / folder
        if (path / "strings.xml").exists():
            by_language[language] = read_values(path)
    if SOURCE_LANGUAGE not in by_language:
        raise StringsError(f"{resources}/values/strings.xml não existe")
    return by_language


def catalog(strings):
    return {"sourceLanguage": SOURCE_LANGUAGE, "strings": dict(sorted(strings.items())), "version": "1.0"}


def info_entries(by_language, mapping):
    """As entradas do catálogo do Info.plist: {chave do plist: string}. Os textos do Info.plist não passam pelo formatador."""
    source_strings, _ = by_language[SOURCE_LANGUAGE]
    info = {}
    for plist_key, string_key in mapping.items():
        if string_key not in source_strings:
            raise StringsError(f"o Info.plist usa a string {string_key}, que não existe")
        for language, (strings, _) in by_language.items():
            if "%" in strings.get(string_key, ""):
                raise StringsError(f"{string_key} ({language}): o Info.plist não formata, e o texto tem %")
        localizations = {
            language: unit(strings[string_key]) for language, (strings, _) in by_language.items() if string_key in strings
        }
        info[plist_key] = {"extractionState": "manual", "localizations": localizations}
    return info


def build(resources):
    """Os dois catálogos do app, como dicionários prontos para virar JSON."""
    by_language = load(resources)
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

    return catalog(entries), catalog(info_entries(by_language, INFO_PLIST))


def build_extension(resources, name):
    """Os dois catálogos da extensão [name] de `EXTENSIONS`: só as strings dela, que a extensão lê sem formatador."""
    spec = EXTENSIONS[name]
    by_language = load(resources)
    source_strings, _ = by_language[SOURCE_LANGUAGE]
    entries = {}
    for key in spec["strings"]:
        if key not in source_strings:
            raise StringsError(f"a extensão {name} usa a string {key}, que não existe")
        localizations = {}
        for language, (strings, _) in by_language.items():
            if "%" in strings.get(key, ""):
                raise StringsError(f"{key} ({language}): a extensão {name} não formata, e o texto tem %")
            if key in strings:
                localizations[language] = unit(strings[key])
        entries[key] = {"extractionState": "manual", "localizations": localizations}
    return catalog(entries), catalog(info_entries(by_language, spec["info"]))


def write_catalogs(folder, localizable, info):
    folder.mkdir(parents=True, exist_ok=True)
    for name, data in (("Localizable.xcstrings", localizable), ("InfoPlist.xcstrings", info)):
        text = json.dumps(data, ensure_ascii=False, indent=2, sort_keys=False) + "\n"
        target = folder / name
        # Só reescreve o que mudou, para o Xcode não recompilar os catálogos a cada build.
        if not target.exists() or target.read_text(encoding="utf-8") != text:
            target.write_text(text, encoding="utf-8")


def write(resources, out):
    out = Path(out)
    write_catalogs(out, *build(resources))
    for name in EXTENSIONS:
        write_catalogs(out / name, *build_extension(resources, name))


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
