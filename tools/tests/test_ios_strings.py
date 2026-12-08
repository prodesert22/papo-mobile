"""Testes de tools/ios_strings.py, que gera os catálogos de strings do app iOS a partir das strings do Compose.
Rode com: python3 -m unittest discover -s tools/tests -v
"""

import json
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

import ios_strings  # noqa: E402
from ios_strings import StringsError  # noqa: E402

REPO = Path(__file__).resolve().parents[2]
RESOURCES = REPO / "shared/src/commonMain/composeResources"


def xml(body):
    return f'<?xml version="1.0" encoding="utf-8"?>\n<resources>\n{body}\n</resources>\n'


class ConvertTest(unittest.TestCase):
    def test_android_placeholders_become_foundation_ones(self):
        self.assertEqual("Olá, %1$@: %2$lld novas", ios_strings.convert("Olá, %1$s: %2$d novas", "k"))
        self.assertEqual("%@ e %lld", ios_strings.convert("%s e %d", "k"))

    def test_a_lone_percent_is_escaped(self):
        self.assertEqual("Voz: %1$lld %%", ios_strings.convert("Voz: %1$d %", "k"))
        self.assertEqual("100%% certo", ios_strings.convert("100% certo", "k"))

    def test_plain_text_is_unchanged(self):
        self.assertEqual("Papo está bloqueado", ios_strings.convert("Papo está bloqueado", "k"))

    def test_escapes_are_refused(self):
        with self.assertRaises(StringsError):
            ios_strings.convert("linha\\nnova", "k")


class BuildTest(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.root = Path(folder.name)

    def values(self, folder, body):
        path = self.root / folder
        path.mkdir(parents=True, exist_ok=True)
        (path / "strings.xml").write_text(xml(body), encoding="utf-8")

    def base(self, extra=""):
        self.values("values", f"""
    <string name="app_name">Papo</string>
    <string name="ios_face_id_usage">Use o Face ID</string>
    <string name="ios_camera_usage">Tire fotos</string>
    <string name="ios_microphone_usage">Grave áudios</string>
    <string name="ios_photo_add_usage">Salve fotos</string>
    <string name="hello">Olá, %1$s</string>
    <plurals name="channels">
        <item quantity="one">%1$d canal</item>
        <item quantity="other">%1$d canais</item>
    </plurals>{extra}""")

    def test_strings_and_plurals_carry_every_language(self):
        self.base()
        self.values("values-en", """
    <string name="app_name">Papo</string>
    <string name="hello">Hi, %1$s</string>
    <plurals name="channels">
        <item quantity="one">%1$d channel</item>
        <item quantity="other">%1$d channels</item>
    </plurals>""")
        localizable, info = ios_strings.build(self.root)

        self.assertEqual("pt-BR", localizable["sourceLanguage"])
        hello = localizable["strings"]["hello"]["localizations"]
        self.assertEqual("Olá, %1$@", hello["pt-BR"]["stringUnit"]["value"])
        self.assertEqual("Hi, %1$@", hello["en"]["stringUnit"]["value"])
        plural = localizable["strings"]["channels"]["localizations"]["en"]["variations"]["plural"]
        self.assertEqual("%1$lld channel", plural["one"]["stringUnit"]["value"])
        self.assertEqual("%1$lld channels", plural["other"]["stringUnit"]["value"])
        # Uma tradução que falta fica de fora; o iOS mostra o português.
        self.assertNotIn("en", localizable["strings"]["ios_face_id_usage"]["localizations"])

        self.assertEqual(sorted(ios_strings.INFO_PLIST), sorted(info["strings"]))
        face = info["strings"]["NSFaceIDUsageDescription"]["localizations"]["pt-BR"]["stringUnit"]["value"]
        self.assertEqual("Use o Face ID", face)

    def test_missing_info_plist_string_fails(self):
        self.values("values", '<string name="app_name">Papo</string>')
        with self.assertRaises(StringsError):
            ios_strings.build(self.root)

    def test_info_plist_text_cannot_carry_a_percent(self):
        self.values("values", """
    <string name="app_name">Papo</string>
    <string name="ios_face_id_usage">100% seguro</string>
    <string name="ios_camera_usage">Tire fotos</string>
    <string name="ios_microphone_usage">Grave áudios</string>
    <string name="ios_photo_add_usage">Salve fotos</string>""")
        with self.assertRaises(StringsError):
            ios_strings.build(self.root)

    def test_markup_inside_a_string_fails(self):
        self.base('\n    <string name="bold">Um <b>negrito</b></string>')
        with self.assertRaises(StringsError):
            ios_strings.build(self.root)

    def test_write_keeps_an_unchanged_file_untouched(self):
        self.base()
        out = self.root / "out"
        ios_strings.write(self.root, out)
        catalog = out / "Localizable.xcstrings"
        first = catalog.stat().st_mtime_ns
        json.loads(catalog.read_text(encoding="utf-8"))
        ios_strings.write(self.root, out)
        self.assertEqual(first, catalog.stat().st_mtime_ns)

    def test_main_reports_errors_without_a_traceback(self):
        self.values("values", "<string name=\"app_name\">Papo</string>")
        self.assertEqual(1, ios_strings.main(["ios_strings.py", str(self.root), str(self.root / "out")]))
        self.assertEqual(2, ios_strings.main(["ios_strings.py"]))


class RealResourcesTest(unittest.TestCase):
    """As strings do app convertem sem erro, e cada idioma tem as mesmas chaves que o português."""

    def test_the_app_strings_convert(self):
        localizable, info = ios_strings.build(RESOURCES)
        self.assertGreater(len(localizable["strings"]), 1000)
        for key, entry in localizable["strings"].items():
            self.assertIn("pt-BR", entry["localizations"], key)
        self.assertIn("NSFaceIDUsageDescription", info["strings"])


if __name__ == "__main__":
    unittest.main()
