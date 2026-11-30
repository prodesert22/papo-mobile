"""Testes das rotas de administração de tools/dev/fake_papo.py: emojis, banir, canais, webhooks, auditoria e `PATCH /server`.
Rode com: python3 -m unittest discover -s tools/tests -v

Cada teste sobe um fake novo numa porta livre (ver `FakeTestCase`), então nenhum depende do estado deixado por outro. As regras
vêm do código do servidor real (handlers e services), não de uma execução dele.
"""

import json
import queue
import tempfile
import unittest
import uuid
from datetime import datetime, timedelta, timezone
from pathlib import Path

from test_fake_papo import FakeTestCase, raw_call
from test_fake_profile_edit import b64, gif, jpeg, png, webp_lossless

HEX64 = set("0123456789abcdef")


def write_permissions(test):
    """Dono `dona`; `ana` gerencia o servidor, `bia` os canais, `caio` os webhooks; cada um só tem a sua flag."""
    folder = tempfile.TemporaryDirectory()
    test.addCleanup(folder.cleanup)
    path = Path(folder.name) / "permissoes.json"
    path.write_text(json.dumps({
        "owner": "dona",
        "roles": [{"name": "Servidor", "permissions": ["manage_server"]},
                  {"name": "Canais", "permissions": ["manage_channels"]},
                  {"name": "Webhooks", "permissions": ["manage_webhooks"]},
                  {"name": "Cargos", "permissions": ["manage_roles"]}],
        "users": {"ana": ["Servidor"], "bia": ["Canais"], "caio": ["Webhooks"]},
    }))
    test.permissions = str(path)


class AdminTestCase(FakeTestCase):
    def setUp(self):
        write_permissions(self)
        super().setUp()
        self.dona, self.ana, self.bia, self.caio = (self.login(n) for n in ("dona", "ana", "bia", "caio"))

    def emojis(self, who):
        """Todos os emojis, página a página, como o app lê."""
        out, last = [], None
        while True:
            status, page = who.call("GET", "/emojis" + (f"?last_id={last}" if last else ""))
            self.assertEqual(200, status)
            out += page["emojis"]
            if not page["has_more"]:
                return out
            last = page["emojis"][-1]["id"]

    def slug(self, body):
        return body["type"].rsplit("/", 1)[-1]

    def probe(self, who):
        """200 se a sessão de `who` vale, 401 se foi revogada."""
        return who.call("GET", "/auth/whoami")[0]

    def audit(self, who=None, query=""):
        status, body = (who or self.dona).call("GET", "/admin/audit-logs" + query)
        self.assertEqual(200, status, body)
        return body


class EmojisTest(AdminTestCase):
    def create(self, who, name="parrot", fmt="PNG", data=None):
        return who.call("POST", "/emojis", {"name": name, "format": fmt, "image_blob": b64(png(64, 64) if data is None else data)})

    def test_criar_com_manage_server_devolve_o_emoji_com_o_autor(self):
        status, body = self.create(self.ana)
        self.assertEqual(201, status)
        self.assertEqual(("parrot", "PNG", self.ana.id), (body["name"], body["format"], body["created_by"]))
        self.assertEqual(b64(png(64, 64)), body["image_blob"])
        listed = next(e for e in self.emojis(self.bia) if e["id"] == body["id"])
        self.assertEqual(self.ana.id, listed["created_by"])

    def test_o_dono_cria_e_quem_nao_tem_manage_server_leva_403_antes_da_validacao(self):
        self.assertEqual(201, self.create(self.dona)[0])
        self.assertEqual(403, self.create(self.bia)[0])
        self.assertEqual(403, self.bia.call("POST", "/emojis", {})[0])

    def test_emojis_semeados_vem_sem_autor(self):
        self.assertIsNone(self.emojis(self.ana)[0]["created_by"])

    def test_formato_em_minusculas_e_jpg_valem_e_o_formato_guardado_e_o_real(self):
        self.assertEqual("JPEG", self.create(self.ana, "a", "jpg", jpeg(64, 64))[1]["format"])
        self.assertEqual("PNG", self.create(self.ana, "b", "png")[1]["format"])
        self.assertEqual("GIF", self.create(self.ana, "c", "GIF", gif(64, 64))[1]["format"])
        self.assertEqual("WEBP", self.create(self.ana, "d", "WEBP", webp_lossless(64, 64))[1]["format"])

    def test_corpo_invalido_e_400(self):
        wrong = [
            ("nome vazio", {"name": "", "format": "PNG", "image_blob": b64(png())}),
            ("nome longo", {"name": "n" * 33, "format": "PNG", "image_blob": b64(png())}),
            ("sem formato", {"name": "a", "image_blob": b64(png())}),
            ("formato desconhecido", {"name": "a", "format": "BMP", "image_blob": b64(png())}),
            ("sem imagem", {"name": "a", "format": "PNG"}),
            ("não é base64", {"name": "a", "format": "PNG", "image_blob": "isto não é base64!!"}),
            ("bytes de outro formato", {"name": "a", "format": "GIF", "image_blob": b64(png())}),
            ("não é imagem", {"name": "a", "format": "PNG", "image_blob": b64(b"texto qualquer")}),
            ("512 px é o teto", {"name": "a", "format": "PNG", "image_blob": b64(png(513, 100))}),
            ("passa de 256 KiB", {"name": "a", "format": "PNG", "image_blob": b64(png(64, 64, extra=256 * 1024))}),
        ]
        for what, body in wrong:
            status, answer = self.ana.call("POST", "/emojis", body)
            self.assertEqual(400, status, what)
            self.assertEqual("Parâmetro inválido", answer["title"], what)
        self.assertEqual(400, self.ana.call("POST", "/emojis", {"name": 5, "format": "PNG", "image_blob": b64(png())})[0])

    def test_limites_do_servidor_passam(self):
        self.assertEqual(201, self.create(self.ana, "n" * 32, data=png(512, 512))[0])
        self.assertEqual(201, self.create(self.ana, "grande", data=png(64, 64, extra=256 * 1024 - 33))[0])

    def test_nome_repetido_e_409_emoji_name_taken(self):
        self.assertEqual(201, self.create(self.ana)[0])
        status, body = self.create(self.ana)
        self.assertEqual(409, status)
        self.assertEqual("emoji-name-taken", self.slug(body))

    def test_limite_de_500_emojis_e_409_emoji_limit_reached(self):
        for i in range(500 - len(self.emojis(self.ana))):
            self.assertEqual(201, self.create(self.ana, "novo_%03d" % i)[0])
        status, body = self.create(self.ana, "um_a_mais")
        self.assertEqual(409, status)
        self.assertEqual("emoji-limit-reached", self.slug(body))

    def test_excluir_quem_criou_o_dono_e_manage_server_podem_outro_nao(self):
        mine = self.create(self.ana, "da_ana")[1]["id"]
        self.assertEqual(403, self.bia.call("DELETE", f"/emojis/{mine}")[0])
        self.assertEqual(204, self.ana.call("DELETE", f"/emojis/{mine}")[0])
        other = self.create(self.ana, "outro")[1]["id"]
        self.assertEqual(204, self.dona.call("DELETE", f"/emojis/{other}")[0])
        self.assertEqual({}, {e["id"]: e for e in self.emojis(self.ana) if e["id"] in (mine, other)})

    def test_o_autor_exclui_o_proprio_mesmo_sem_manage_server(self):
        # `manage_server` só vale para criar; excluir o que se criou não pede nada (o autor pode ter perdido o cargo).
        emoji = self.create(self.ana, "da_ana")[1]["id"]
        self.assertEqual(204, self.ana.call("DELETE", f"/emojis/{emoji}")[0])

    def test_excluir_um_que_nao_existe_e_404_antes_de_403(self):
        self.assertEqual(404, self.bia.call("DELETE", f"/emojis/{uuid.uuid4()}")[0])
        emoji = self.create(self.ana)[1]["id"]
        self.assertEqual(204, self.ana.call("DELETE", f"/emojis/{emoji}")[0])
        self.assertEqual(404, self.ana.call("DELETE", f"/emojis/{emoji}")[0])

    def test_sem_sessao_e_401(self):
        self.assertEqual(401, raw_call(self.port, "POST", "/emojis", body={"name": "a"})[0])


class SemPermissoesTest(FakeTestCase):
    def test_sem_FAKE_PERMISSIONS_qualquer_um_administra(self):
        caio = self.login("caio")
        self.assertEqual(201, caio.call("POST", "/emojis", {"name": "x", "format": "PNG", "image_blob": b64(png())})[0])
        self.assertEqual(200, caio.call("PATCH", "/server", {"name": "Outro"})[0])
        self.assertEqual(200, caio.call("GET", "/admin/audit-logs")[0])


class BanirTest(AdminTestCase):
    def ban(self, who, target, state=True):
        return who.call("PUT", f"/users/{target.id}/ban", {"ban_state": state})

    def test_banir_revoga_as_sessoes_do_alvo_e_ele_nao_entra_de_novo(self):
        status, body = self.ban(self.ana, self.caio)
        self.assertEqual((200, "User state changed successfully"), (status, body["response"]))
        self.assertEqual(401, self.probe(self.caio))
        status, body = raw_call(self.port, "POST", "/auth/login", body={"username": "caio", "password": "Senha@789"})[::2]
        self.assertEqual(403, status)
        self.assertEqual("banned", body["type"].rsplit("/", 1)[-1])
        users = self.ana.call("GET", "/users")[1]["users"]
        self.assertTrue(next(u for u in users if u["username"] == "caio")["banned"])
        self.assertFalse(next(u for u in users if u["username"] == "bia")["banned"])

    def test_banir_nao_derruba_os_outros_por_padrao(self):
        self.ban(self.ana, self.caio)
        self.assertEqual(200, self.probe(self.bia))

    def test_desbanir_deixa_entrar_de_novo_mas_nao_devolve_a_sessao(self):
        self.ban(self.ana, self.caio)
        self.assertEqual(200, self.ban(self.ana, self.caio, False)[0])
        self.assertEqual(401, self.probe(self.caio))
        self.assertEqual(200, self.probe(self.login("caio")))
        self.assertFalse(next(u for u in self.ana.call("GET", "/users")[1]["users"] if u["username"] == "caio")["banned"])

    def test_ban_state_false_vai_no_corpo_e_sem_ele_e_400(self):
        self.assertEqual(200, self.ban(self.ana, self.bia, False)[0])
        self.assertEqual(400, self.ana.call("PUT", f"/users/{self.bia.id}/ban", {})[0])
        self.assertEqual(400, self.ana.call("PUT", f"/users/{self.bia.id}/ban", {"ban_state": None})[0])
        status, body = self.ana.call("PUT", f"/users/{self.bia.id}/ban", {"ban_state": "sim"})
        self.assertEqual((400, "corpo da requisição inválido"), (status, body["detail"]))

    def test_o_dono_nao_e_banivel_e_o_usuario_inexistente_e_404(self):
        status, body = self.ban(self.ana, self.dona)
        self.assertEqual((409, "conflict"), (status, self.slug(body)))
        self.assertEqual(404, self.ana.call("PUT", f"/users/{uuid.uuid4()}/ban", {"ban_state": True})[0])

    def test_so_o_dono_e_manage_server_banem(self):
        self.assertEqual(403, self.ban(self.bia, self.caio)[0])
        self.assertEqual(403, self.bia.call("PUT", f"/users/{self.caio.id}/ban", {})[0])   # o 403 vem antes da validação
        self.assertEqual(200, self.ban(self.dona, self.caio)[0])

    def test_quem_gerencia_o_servidor_pode_banir_a_si_mesmo(self):
        # O servidor só protege o dono: banir a si mesmo derruba a própria sessão.
        self.assertEqual(200, self.ban(self.ana, self.ana)[0])
        self.assertEqual(401, self.probe(self.ana))


class BanirMesmoEnderecoTest(AdminTestCase):
    env = {"FAKE_BAN_SAME_IP": "1"}

    def test_banir_derruba_quem_entrou_pelo_mesmo_endereco_e_fecha_o_login_e_o_cadastro(self):
        self.assertEqual(200, self.ana.call("PUT", f"/users/{self.caio.id}/ban", {"ban_state": True})[0])
        self.assertEqual(401, self.probe(self.bia))
        for path, body in (("/auth/login", {"username": "bia", "password": "Senha@456"}),
                           ("/auth/register", {"username": "novo", "password": "Senha@123"})):
            status, _, answer = raw_call(self.port, "POST", path, body=body)
            self.assertEqual((403, "banned"), (status, answer["type"].rsplit("/", 1)[-1]), path)


class CanaisTest(AdminTestCase):
    def setUp(self):
        super().setUp()
        self.geral = self.channel("Geral", self.dona)
        self.papo = self.channel("papo", self.dona)
        self.total = len(self.names())   # além dos quatro primeiros, o fake semeia `embeds`, `galeria` e `audio`

    def create(self, body, who=None):
        return (who or self.bia).call("POST", "/channels", body)

    def names(self):
        return [c["name"] for c in self.dona.call("GET", "/channels")[1]["channels"]]

    def test_criar_canal_de_texto_numa_categoria_com_topico(self):
        watcher = self.watch(self.caio)
        status, body = self.create({"name": "novo", "type": "text", "topic": "Assunto", "parent_id": self.geral["id"]})
        self.assertEqual(201, status)
        self.assertEqual(("novo", "text", "Assunto", self.geral["id"]), (body["name"], body["type"], body["topic"], body["parent_id"]))
        self.assertEqual(max(c["position"] for c in self.dona.call("GET", "/channels")[1]["channels"]), body["position"])
        self.assertIn("last_message", body)
        self.assertEqual([], body["permissions"])
        event = watcher.wait(lambda e: e["type"] == "channel_create")[-1]
        self.assertEqual({"type": "channel_create", "channel_id": body["id"], "name": "novo", "position": body["position"],
                          "channel_type": "text", "topic": "Assunto", "parent_id": self.geral["id"]}, event)
        self.assertIn("novo", self.names())

    def test_tipo_ausente_vale_text_e_sem_categoria_o_pai_e_nulo(self):
        status, body = self.create({"name": "solto"})
        self.assertEqual((201, "text"), (status, body["type"]))
        self.assertIsNone(body["parent_id"])
        self.assertIsNone(body["topic"])
        self.assertEqual(201, self.create({"name": "solto2", "parent_id": ""})[0])

    def test_categoria_e_canal_de_voz(self):
        self.assertEqual("category", self.create({"name": "Nova", "type": "category"})[1]["type"])
        self.assertEqual("voice", self.create({"name": "Sala", "type": "voice"})[1]["type"])

    def test_corpo_invalido_e_400(self):
        wrong = [
            {"name": ""}, {"name": "n" * 33}, {"type": "text"}, {"name": "a", "type": "dm"}, {"name": "a", "topic": "t" * 513},
            {"name": "a", "type": "category", "topic": "texto"},
            {"name": "a", "type": "category", "parent_id": self.geral["id"]},
        ]
        for body in wrong:
            self.assertEqual(400, self.create(body)[0], body)
        for body in ({"name": 5}, {"name": "a", "access_roles": "r"}, {"name": "a", "topic": 3}):
            self.assertEqual(400, self.create(body)[0], body)

    def test_nome_repetido_e_409_channel_name_taken(self):
        status, body = self.create({"name": "papo"})
        self.assertEqual((409, "channel-name-taken"), (status, self.slug(body)))

    def test_categoria_ou_cargo_inexistente_e_404_e_nada_e_criado(self):
        self.assertEqual(404, self.create({"name": "a", "parent_id": str(uuid.uuid4())})[0])
        self.assertEqual(404, self.create({"name": "b", "parent_id": self.papo["id"]})[0])   # um canal de texto não é categoria
        self.assertEqual(404, self.create({"name": "c", "access_roles": [str(uuid.uuid4())]})[0])
        self.assertTrue({"a", "b", "c"}.isdisjoint(self.names()))

    def test_access_roles_dao_ler_enviar_e_voz_mas_nao_excluir(self):
        role = next(r for r in self.dona.call("GET", "/roles")[1]["roles"] if r["name"] == "Servidor")
        status, body = self.create({"name": "fechado", "access_roles": [role["id"]]})
        self.assertEqual(201, status)
        self.assertEqual([{"role_id": role["id"], "role_name": "Servidor",
                           "permissions": {"read_channel": True, "send_messages": True, "delete_messages": False, "connect_voice": True}}],
                         body["permissions"])

    def test_limite_de_500_canais_e_409_channel_limit_reached(self):
        for i in range(500 - len(self.names())):
            self.assertEqual(201, self.create({"name": "c%03d" % i})[0])
        status, body = self.create({"name": "demais"})
        self.assertEqual((409, "channel-limit-reached"), (status, self.slug(body)))

    def test_so_o_dono_e_manage_channels_criam_e_o_403_vem_antes(self):
        self.assertEqual(403, self.create({"name": "a"}, self.ana)[0])
        self.assertEqual(403, self.create({}, self.caio)[0])
        self.assertEqual(201, self.create({"name": "a"}, self.dona)[0])

    def test_excluir_tira_o_canal_deixa_os_filhos_sem_categoria_e_manda_o_evento(self):
        watcher = self.watch(self.caio)
        self.assertEqual(204, self.bia.call("DELETE", f"/channels/{self.geral['id']}")[0])
        self.assertNotIn("Geral", self.names())
        self.assertIsNone(self.channel("papo", self.dona).get("parent_id"))
        event = watcher.wait(lambda e: e["type"] == "channel_delete")[-1]
        self.assertEqual({"type": "channel_delete", "channel_id": self.geral["id"]}, event)

    def test_excluir_nao_compacta_as_posicoes(self):
        before = {c["name"]: c["position"] for c in self.dona.call("GET", "/channels")[1]["channels"]}
        self.assertEqual(204, self.bia.call("DELETE", f"/channels/{self.papo['id']}")[0])
        after = {c["name"]: c["position"] for c in self.dona.call("GET", "/channels")[1]["channels"]}
        self.assertEqual({k: v for k, v in before.items() if k != "papo"}, after)

    def test_excluir_inexistente_e_404_e_sem_permissao_403(self):
        self.assertEqual(404, self.bia.call("DELETE", f"/channels/{uuid.uuid4()}")[0])
        self.assertEqual(403, self.ana.call("DELETE", f"/channels/{self.papo['id']}")[0])
        self.assertEqual(403, self.ana.call("DELETE", f"/channels/{uuid.uuid4()}")[0])

    def move(self, channel, old, new, **extra):
        return self.bia.call("PUT", f"/channels/{channel['id']}/change_position", {"old_position": old, "new_position": new, **extra})

    def order(self):
        return [c["name"] for c in sorted(self.dona.call("GET", "/channels")[1]["channels"], key=lambda c: c["position"])]

    def test_subir_e_descer_desloca_os_vizinhos_e_manda_channel_update_com_a_categoria(self):
        self.assertEqual(["Geral", "papo", "avisos", "Sala de voz"], self.order()[:4])
        watcher = self.watch(self.caio)
        status, body = self.move(self.papo, 2, 3)
        self.assertEqual((200, 3), (status, body["position"]))
        self.assertEqual(["Geral", "avisos", "papo", "Sala de voz"], self.order()[:4])
        self.assertEqual(self.geral["id"], body["parent_id"])   # sem `parent_id` no corpo, a categoria fica
        event = watcher.wait(lambda e: e["type"] == "channel_update")[-1]
        self.assertEqual((self.papo["id"], 3, self.geral["id"]), (event["channel_id"], event["position"], event["parent_id"]))
        self.assertEqual(200, self.move(self.papo, 3, 1)[0])
        self.assertEqual(["papo", "Geral", "avisos", "Sala de voz"], self.order()[:4])

    def test_old_position_desatualizada_e_409_channel_position_conflict(self):
        status, body = self.move(self.papo, 3, 1)
        self.assertEqual((409, "channel-position-conflict"), (status, self.slug(body)))
        self.assertEqual(["Geral", "papo", "avisos", "Sala de voz"], self.order()[:4])

    def test_posicao_alem_do_total_ou_menor_que_um_e_400(self):
        for old, new in ((2, self.total + 1), (2, 0), (0, 2), (-1, 2)):
            self.assertEqual(400, self.move(self.papo, old, new)[0], (old, new))
        self.assertEqual(400, self.bia.call("PUT", f"/channels/{self.papo['id']}/change_position", {})[0])

    def test_excluir_deixa_buracos_e_o_total_e_o_teto_da_nova_posicao(self):
        self.assertEqual(204, self.bia.call("DELETE", f"/channels/{self.geral['id']}")[0])
        positions = sorted(c["position"] for c in self.dona.call("GET", "/channels")[1]["channels"])
        self.assertEqual(list(range(2, self.total + 1)), positions)   # a posição 1 sumiu e as outras não se compactaram
        papo = self.channel("papo", self.dona)
        self.assertEqual(400, self.move(papo, 2, self.total)[0])   # o total é um a menos: a última posição já não existe
        self.assertEqual(200, self.move(papo, 2, self.total - 1)[0])

    def test_parent_id_vazio_tira_da_categoria_e_um_id_coloca(self):
        status, body = self.move(self.papo, 2, 2, parent_id="")
        self.assertEqual((200, None), (status, body["parent_id"]))
        category = self.bia.call("POST", "/channels", {"name": "Outra", "type": "category"})[1]
        status, body = self.move(self.papo, 2, 2, parent_id=category["id"])
        self.assertEqual((200, category["id"]), (status, body["parent_id"]))
        self.assertEqual(category["id"], self.channel("papo", self.dona)["parent_id"])

    def test_categoria_nao_entra_em_categoria_e_categoria_inexistente_e_404(self):
        self.assertEqual(400, self.move(self.geral, 1, 1, parent_id=self.geral["id"])[0])
        self.assertEqual(404, self.move(self.papo, 2, 2, parent_id=str(uuid.uuid4()))[0])
        self.assertEqual(404, self.move(self.papo, 2, 2, parent_id=self.papo["id"])[0])   # canal de texto não é categoria
        self.assertEqual(self.geral["id"], self.channel("papo", self.dona)["parent_id"])

    def test_mover_canal_inexistente_e_404_e_sem_permissao_403(self):
        self.assertEqual(404, self.move({"id": str(uuid.uuid4())}, 2, 3)[0])
        self.assertEqual(403, self.ana.call("PUT", f"/channels/{self.papo['id']}/change_position", {"old_position": 2, "new_position": 3})[0])


class WebhooksTest(AdminTestCase):
    def setUp(self):
        super().setUp()
        self.papo = self.channel("papo", self.dona)

    def create(self, body, who=None):
        return (who or self.caio).call("POST", "/webhooks", body)

    def listed(self):
        status, body = self.caio.call("GET", "/webhooks")
        self.assertEqual(200, status)
        return body["webhooks"]

    def test_a_lista_traz_os_webhooks_semeados_dos_mensagens(self):
        names = {w["name"] for w in self.listed()}
        self.assertEqual({"Robô de Deploy", "Monitor de Status", "Maria da Ponte"}, names)
        self.assertTrue(all(w["channel_id"] == self.papo["id"] and "token" not in w for w in self.listed()))

    def test_criar_devolve_o_token_uma_vez_em_64_hexadecimais(self):
        status, body = self.create({"channel_id": self.papo["id"], "name": "Deploy"})
        self.assertEqual(201, status)
        self.assertEqual(64, len(body["token"]))
        self.assertTrue(set(body["token"]) <= HEX64)
        self.assertEqual((self.papo["id"], "Deploy", self.caio.id), (body["channel_id"], body["name"], body["created_by"]))
        self.assertNotIn("display_name", body)
        mine = next(w for w in self.listed() if w["id"] == body["id"])
        self.assertNotIn("token", mine)
        self.assertEqual(body["created_at"], mine["created_at"])

    def test_a_lista_vem_do_mais_novo_ao_mais_antigo_e_so_os_ativos(self):
        first = self.create({"channel_id": self.papo["id"], "name": "Um"})[1]
        second = self.create({"channel_id": self.papo["id"], "name": "Dois"})[1]
        self.assertEqual([second["id"], first["id"]], [w["id"] for w in self.listed()][:2])
        self.assertEqual(204, self.caio.call("DELETE", f"/webhooks/{second['id']}")[0])
        self.assertNotIn(second["id"], [w["id"] for w in self.listed()])

    def test_canal_de_voz_serve_mas_categoria_responde_403_e_o_nome_tem_ate_80(self):
        voice = self.channel("Sala de voz", self.dona)
        geral = self.channel("Geral", self.dona)
        self.assertEqual(201, self.create({"channel_id": voice["id"], "name": "Voz"})[0])
        self.assertEqual(403, self.create({"channel_id": geral["id"], "name": "Cat"})[0])
        self.assertEqual(201, self.create({"channel_id": self.papo["id"], "name": "n" * 80})[0])
        self.assertEqual(400, self.create({"channel_id": self.papo["id"], "name": "n" * 81})[0])
        self.assertEqual(400, self.create({"channel_id": self.papo["id"], "name": "   "})[0])
        self.assertEqual(404, self.create({"channel_id": str(uuid.uuid4()), "name": "x"})[0])

    def test_sem_manage_webhooks_e_403_em_tudo(self):
        webhook = self.create({"channel_id": self.papo["id"], "name": "Deploy"})[1]
        self.assertEqual(403, self.ana.call("GET", "/webhooks")[0])
        self.assertEqual(403, self.ana.call("POST", "/webhooks", {})[0])
        self.assertEqual(403, self.ana.call("PATCH", f"/webhooks/{webhook['id']}", {"display_name": "x"})[0])
        self.assertEqual(403, self.ana.call("DELETE", f"/webhooks/{webhook['id']}")[0])

    def patch(self, webhook, body):
        return self.caio.call("PATCH", f"/webhooks/{webhook['id']}", body)

    def test_editar_o_nome_de_exibicao_e_voltar_ao_nome_com_vazio(self):
        webhook = self.create({"channel_id": self.papo["id"], "name": "Deploy"})[1]
        self.assertEqual("Bot", self.patch(webhook, {"display_name": "  Bot  "})[1]["display_name"])
        self.assertEqual("Bot", self.patch(webhook, {})[1]["display_name"])   # ausente mantém
        status, body = self.patch(webhook, {"display_name": ""})
        self.assertEqual(200, status)
        self.assertNotIn("display_name", body)   # o servidor omite o que é nulo
        self.assertEqual(400, self.patch(webhook, {"display_name": "d" * 101})[0])
        self.assertEqual(200, self.patch(webhook, {"display_name": "d" * 100})[0])

    def test_avatar_novo_e_servido_com_o_tipo_dele_e_vazio_remove(self):
        webhook = self.create({"channel_id": self.papo["id"], "name": "Deploy"})[1]
        self.assertEqual(404, self.caio.fetch(f"/webhooks/{webhook['id']}/avatar")[0])
        self.assertEqual(200, self.patch(webhook, {"avatar": b64(jpeg(64, 64)), "avatar_format": "jpg"})[0])
        status, headers, data = self.caio.fetch(f"/webhooks/{webhook['id']}/avatar")
        self.assertEqual((200, "image/jpeg", jpeg(64, 64)), (status, headers["Content-Type"], data))
        self.assertEqual(200, self.patch(webhook, {"avatar": ""})[0])
        self.assertEqual(404, self.caio.fetch(f"/webhooks/{webhook['id']}/avatar")[0])

    def test_avatar_invalido_e_400_e_nao_muda_nada(self):
        webhook = self.create({"channel_id": self.papo["id"], "name": "Deploy"})[1]
        for body in ({"avatar": b64(png()), "avatar_format": "GIF"}, {"avatar": b64(png())}, {"avatar": "!!", "avatar_format": "PNG"},
                     {"avatar": b64(png(513, 10)), "avatar_format": "PNG"}, {"display_name": "novo", "avatar": b64(b"x"), "avatar_format": "PNG"}):
            self.assertEqual(400, self.patch(webhook, body)[0], body)
        self.assertNotIn("display_name", next(w for w in self.listed() if w["id"] == webhook["id"]))

    def test_revogar_tira_da_lista_e_revogar_de_novo_ou_editar_e_404(self):
        webhook = self.create({"channel_id": self.papo["id"], "name": "Deploy"})[1]
        self.assertEqual(204, self.caio.call("DELETE", f"/webhooks/{webhook['id']}")[0])
        self.assertEqual(404, self.caio.call("DELETE", f"/webhooks/{webhook['id']}")[0])
        self.assertEqual(404, self.patch(webhook, {"display_name": "x"})[0])
        self.assertEqual(404, self.patch({"id": str(uuid.uuid4())}, {"display_name": "x"})[0])

    def test_excluir_o_canal_revoga_os_webhooks_dele(self):
        category_free = self.bia.call("POST", "/channels", {"name": "temp"})[1]
        webhook = self.create({"channel_id": category_free["id"], "name": "Do canal"})[1]
        self.assertEqual(204, self.bia.call("DELETE", f"/channels/{category_free['id']}")[0])
        self.assertNotIn(webhook["id"], [w["id"] for w in self.listed()])


class AuditoriaTest(AdminTestCase):
    env = {"FAKE_AUDIT_PAGE": "2"}

    def act(self, count):
        """`count` ações na ordem: cada uma cria um emoji, e a auditoria as guarda na mesma ordem."""
        ids = []
        for i in range(count):
            _, body = self.ana.call("POST", "/emojis", {"name": "aud_%d" % i, "format": "PNG", "image_blob": b64(png())})
            ids.append(body["id"])
        return ids

    def test_registra_o_que_a_administracao_faz_do_mais_novo_ao_mais_antigo(self):
        emoji = self.act(1)[0]
        self.ana.call("DELETE", f"/emojis/{emoji}")
        logs = self.audit()["logs"]
        self.assertEqual(["emoji.delete", "emoji.create"], [l["action"] for l in logs])
        self.assertEqual(("ana", "emoji"), (logs[0]["actor_username"], logs[0]["entity_type"]))
        self.assertEqual({"name": "aud_0", "format": "PNG"}, logs[1]["metadata"])
        self.assertTrue(set(logs[0]) == {"id", "actor_username", "action", "entity_type", "target_user_id", "metadata", "created_at"})
        self.assertIsNone(logs[0]["target_user_id"])

    def test_banir_e_o_link_de_redefinicao_guardam_o_alvo(self):
        self.ana.call("PUT", f"/users/{self.bia.id}/ban", {"ban_state": True})
        self.dona.call("POST", f"/users/{self.caio.id}/reset")
        logs = self.audit()["logs"]
        self.assertEqual([("user.reset_password", self.caio.id), ("user.ban", self.bia.id)], [(l["action"], l["target_user_id"]) for l in logs])
        self.assertEqual({"method": "admin_reset_link"}, logs[0]["metadata"])
        self.assertEqual({"banned": True}, logs[1]["metadata"])

    def test_cargos_canais_e_servidor_tambem_entram(self):
        role = self.dona.call("POST", "/roles", {"name": "Novo", "permissions": {}})[1]
        self.dona.call("POST", f"/users/{self.bia.id}/roles", {"role_id": role["id"]})
        channel = self.bia.call("POST", "/channels", {"name": "x"})[1]
        self.bia.call("PUT", f"/channels/{channel['id']}/permissions/{role['id']}", {"permissions": {"read_channel": True}})
        self.ana.call("PATCH", "/server", {"name": "Novo nome"})
        actions = [l["action"] for l in self.audit(query="?order=asc&last_id=" + str(uuid.uuid4()))["logs"]]
        self.assertEqual([], actions)   # `last_id` desconhecido devolve vazio
        everything = []
        last = None
        while True:
            page = self.audit(query="?order=asc" + (f"&last_id={last}" if last else ""))
            everything += [l["action"] for l in page["logs"]]
            if not page["has_more"]:
                break
            last = page["logs"][-1]["id"]
        self.assertEqual(["role.create", "user_role.assign", "channel.create", "channel.permissions_update", "server.update"], everything)

    def test_pagina_de_dois_e_o_cursor_e_so_o_last_id(self):
        self.act(5)
        first = self.audit()
        self.assertTrue(first["has_more"])
        self.assertEqual(["aud_4", "aud_3"], [l["metadata"]["name"] for l in first["logs"]])
        second = self.audit(query="?last_id=" + first["logs"][-1]["id"])
        self.assertEqual(["aud_2", "aud_1"], [l["metadata"]["name"] for l in second["logs"]])
        last = self.audit(query="?last_id=" + second["logs"][-1]["id"])
        self.assertEqual((["aud_0"], False), ([l["metadata"]["name"] for l in last["logs"]], last["has_more"]))

    def test_ascendente_e_ultimo_id_desconhecido(self):
        self.act(3)
        page = self.audit(query="?order=asc")
        self.assertEqual(["aud_0", "aud_1"], [l["metadata"]["name"] for l in page["logs"]])
        self.assertEqual({"logs": [], "has_more": False}, self.audit(query=f"?last_id={uuid.uuid4()}"))

    def test_filtros_por_acao_tipo_e_quem_fez(self):
        emojis = self.act(2)
        self.ana.call("DELETE", f"/emojis/{emojis[0]}")
        self.dona.call("POST", "/roles", {"name": "R", "permissions": {}})
        self.assertEqual(["emoji.delete"], [l["action"] for l in self.audit(query="?action=emoji.delete")["logs"]])
        self.assertEqual(["role.create"], [l["action"] for l in self.audit(query="?entity_type=role")["logs"]])
        self.assertEqual(["role.create"], [l["action"] for l in self.audit(query=f"?actor_id={self.dona.id}")["logs"]])
        self.assertEqual({"ana"}, {l["actor_username"] for l in self.audit(query=f"?actor_id={self.ana.id}&order=asc&action=emoji.create")["logs"]})

    def test_since_e_until_filtram_o_instante_e_nao_sao_o_cursor(self):
        self.act(3)
        now = datetime.now(timezone.utc)
        past, future = (now - timedelta(hours=1)).strftime("%Y-%m-%dT%H:%M:%SZ"), (now + timedelta(hours=1)).strftime("%Y-%m-%dT%H:%M:%SZ")
        self.assertEqual(2, len(self.audit(query=f"?since={past}")["logs"]))
        self.assertEqual([], self.audit(query=f"?since={future}")["logs"])
        self.assertEqual([], self.audit(query=f"?until={past}")["logs"])
        self.assertEqual(2, len(self.audit(query=f"?since={past}&until={future}")["logs"]))
        with_offset = (now - timedelta(hours=1)).astimezone(timezone(timedelta(hours=-3))).isoformat()
        self.assertEqual(2, len(self.audit(query="?since=" + with_offset.replace("+", "%2B"))["logs"]))

    def test_parametro_invalido_e_400_e_sem_manage_server_403(self):
        for query in ("?since=ontem", "?until=2026-01-01", "?order=sideways"):
            self.assertEqual(400, self.dona.call("GET", "/admin/audit-logs" + query)[0], query)
        self.assertEqual(403, self.bia.call("GET", "/admin/audit-logs")[0])
        self.assertEqual(403, self.bia.call("GET", "/admin/audit-logs?since=ontem")[0])
        self.assertEqual(401, raw_call(self.port, "GET", "/admin/audit-logs")[0])


class ServidorTest(AdminTestCase):
    def patch(self, body, who=None):
        return (who or self.ana).call("PATCH", "/server", body)

    def server(self):
        return raw_call(self.port, "GET", "/server")[2]

    def test_muda_so_o_que_veio_e_responde_como_get_server(self):
        status, body = self.patch({"name": "Novo nome"})
        self.assertEqual((200, "Novo nome", True), (status, body["name"], body["public"]))
        self.assertEqual("Novo nome", self.server()["name"])
        self.assertEqual(200, self.patch({})[0])   # nada para mudar é 200
        self.assertEqual("Novo nome", self.server()["name"])
        for key in ("member_count", "channel_count", "role_count", "created_at"):
            self.assertIn(key, body)

    def test_so_o_dono_e_manage_server_editam(self):
        self.assertEqual(403, self.patch({"name": "x"}, self.bia)[0])
        self.assertEqual(403, self.patch({"name": ""}, self.caio)[0])
        self.assertEqual(200, self.patch({"name": "do dono"}, self.dona)[0])

    def test_nome_de_um_a_trinta_e_dois_caracteres(self):
        self.assertEqual(200, self.patch({"name": "n" * 32})[0])
        for name in ("", "n" * 33):
            self.assertEqual(400, self.patch({"name": name})[0], name)
        self.assertEqual(400, self.patch({"name": 5})[0])

    def test_icone_novo_aparece_em_get_server_e_vazio_remove(self):
        self.assertNotIn("icon_blob", self.server())
        status, body = self.patch({"icon_blob": b64(png(64, 64)), "icon_format": "PNG"})
        self.assertEqual((200, b64(png(64, 64)), "PNG"), (status, body["icon_blob"], body["icon_format"]))
        self.assertEqual(b64(png(64, 64)), self.server()["icon_blob"])
        self.assertEqual(200, self.patch({"icon_blob": ""})[0])
        self.assertNotIn("icon_blob", self.server())
        self.assertEqual(200, self.patch({"icon_blob": "", "icon_format": ""})[0])

    def test_icone_invalido_e_400(self):
        for body in ({"icon_blob": b64(png())}, {"icon_format": "PNG"}, {"icon_blob": b64(png()), "icon_format": "GIF"},
                     {"icon_blob": b64(png(513, 10)), "icon_format": "PNG"}, {"icon_blob": "!!", "icon_format": "PNG"},
                     {"icon_blob": "", "icon_format": "PNG"}):
            self.assertEqual(400, self.patch(body)[0], body)

    def test_nome_ou_icone_nao_derrubam_as_sessoes(self):
        self.patch({"name": "x", "icon_blob": b64(png()), "icon_format": "PNG"})
        self.assertEqual(200, self.probe(self.ana))
        self.assertEqual(200, self.probe(self.bia))

    def test_tornar_privado_pede_senha_dentro_da_politica(self):
        self.assertEqual(400, self.patch({"public": False})[0])
        self.assertEqual(400, self.patch({"public": False, "password": "fraca"})[0])
        self.assertEqual(400, self.patch({"public": False, "password": "semmaiuscula#1"})[0])
        self.assertTrue(self.server()["public"])
        self.assertEqual(200, self.probe(self.ana))

    def test_tornar_privado_revoga_as_sessoes_de_todos_a_de_quem_pediu_inclusive(self):
        status, body = self.patch({"public": False, "password": "Senha@nova1"})
        self.assertEqual((200, False), (status, body["public"]))
        self.assertFalse(self.server()["public"])
        for who in (self.ana, self.bia, self.dona):
            self.assertEqual(401, self.probe(who))

    def test_com_o_servidor_privado_a_senha_nova_revoga_mas_a_mesma_nao(self):
        self.patch({"public": False, "password": "Senha@nova1"})
        dona = self.private_login("dona", "Senha@nova1", "Senha@000")
        self.assertEqual(200, dona.call("PATCH", "/server", {"password": "Senha@nova1"})[0])   # a mesma senha: nada muda
        self.assertEqual(200, dona.call("GET", "/auth/whoami")[0])
        self.assertEqual(200, dona.call("PATCH", "/server", {"name": "Privado"})[0])           # sem senha: mantém
        self.assertEqual(200, dona.call("GET", "/auth/whoami")[0])
        self.assertEqual(200, dona.call("PATCH", "/server", {"password": "Outra@senha2"})[0])  # outra senha
        self.assertEqual(401, dona.call("GET", "/auth/whoami")[0])

    def test_tornar_publico_de_novo_tambem_revoga_e_ignora_a_senha_enviada(self):
        self.patch({"public": False, "password": "Senha@nova1"})
        dona = self.private_login("dona", "Senha@nova1", "Senha@000")
        status, body = dona.call("PATCH", "/server", {"public": True, "password": "ignorada"})
        self.assertEqual((200, True), (status, body["public"]))
        self.assertEqual(401, dona.call("GET", "/auth/whoami")[0])
        self.assertTrue(self.server()["public"])

    def test_publico_com_senha_no_corpo_continua_publico_sem_revogar(self):
        self.assertEqual(200, self.patch({"public": True, "password": "ignorada"})[0])
        self.assertEqual(200, self.probe(self.ana))

    def private_login(self, username, server_password, user_password):
        """Entra num servidor privado: a senha dele dá o cookie temporário, e com ele o login comum funciona."""
        _, headers, _ = raw_call(self.port, "POST", "/auth/login_server", body={"server_password": server_password})
        temp = headers["Set-Cookie"].split(";")[0].split("=", 1)[1]
        status, headers, body = raw_call(self.port, "POST", "/auth/login", token=temp, body={"username": username, "password": user_password})
        self.assertEqual(200, status, body)
        session = self.login_with(headers.get_all("Set-Cookie")[0].split(";")[0].split("=", 1)[1])
        return session

    def login_with(self, token):
        """Uma sessão do jar com o `Auth` dado (o `Session` normal entraria sem a senha do servidor)."""
        class Bearer:
            def __init__(self, port, auth):
                self.port, self.auth = port, auth

            def call(self, method, path, body=None):
                status, _, answer = raw_call(self.port, method, path, token=self.auth, body=body)
                return status, answer

        return Bearer(self.port, token)


if __name__ == "__main__":
    unittest.main()
