package chat.papo.mobile

import chat.papo.mobile.chat.Channel
import chat.papo.mobile.chat.ChannelType
import chat.papo.mobile.chat.encodeMentions
import chat.papo.mobile.chat.groupChannels
import chat.papo.mobile.chat.mentionedIds
import chat.papo.mobile.chat.renderMentions
import chat.papo.mobile.data.api.EmojiDto
import chat.papo.mobile.data.ws.WsCommand
import chat.papo.mobile.data.ws.WsEvent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class WsEventTest {
    @Test
    fun mensagemComCamposOpcionaisAusentesOuNulos() {
        val event = WsEvent.parse(
            """{"type":"message","id":"m1","channel_id":"c1","author_id":"u1","content":"oi","reply_to":null,
               "attachments":[{"id":"a1","mime_type":"image/png","original_file_name":"f.png","size_bytes":10,"thumbnail_id":"t1"}],
               "created_at":"2026-01-02T03:04:05.123456Z","campo_novo":true}""",
        )
        val message = assertIs<WsEvent.MessageCreated>(event)
        assertEquals("c1", message.channelId)
        assertNull(message.replyTo)
        assertEquals("f.png", message.attachments.single().fileName)
    }

    @Test
    fun eventosDeConversa() {
        assertEquals(
            WsEvent.MessageEdited("m1", "c1", "novo", "2026-01-02T03:04:05Z"),
            WsEvent.parse("""{"type":"message_edit","id":"m1","channel_id":"c1","content":"novo","edited_at":"2026-01-02T03:04:05Z"}"""),
        )
        assertEquals(WsEvent.MessageDeleted("m1", "c1"), WsEvent.parse("""{"type":"message_delete","id":"m1","channel_id":"c1"}"""))
        assertEquals(WsEvent.MessagePinned("m1", true), WsEvent.parse("""{"type":"message_pin","message_id":"m1","is_pinned":true}"""))
        assertEquals(
            WsEvent.ReactionUpdated("m1", null, "👍", 2),
            WsEvent.parse("""{"type":"react_update","message_id":"m1","emoji_id":null,"unicode":"👍","count":2}"""),
        )
        assertEquals(
            WsEvent.Typing("c1", "u2", false),
            WsEvent.parse("""{"type":"typing","channel_id":"c1","user_id":"u2","is_typing":false}"""),
        )
        assertEquals(
            WsEvent.ChannelCreated("c9", "geral", "voice", 3, null, "cat"),
            WsEvent.parse("""{"type":"channel_create","channel_id":"c9","name":"geral","channel_type":"voice","position":3,"topic":null,"parent_id":"cat"}"""),
        )
        assertEquals(WsEvent.HeartbeatAck, WsEvent.parse("""{"type":"heartbeat_ack"}"""))
    }

    @Test
    fun presencaEVoz() {
        val sync = assertIs<WsEvent.PresenceSync>(
            WsEvent.parse("""{"type":"presence_sync","members":[{"user_id":"u1","status":"busy","status_message":null,"user_voice":["v1"]}]}"""),
        )
        assertEquals(listOf("v1"), sync.members.single().voiceChannels)

        val joined = assertIs<WsEvent.VoiceJoined>(
            WsEvent.parse("""{"type":"voice_joined","channel_id":"v1","members":[{"user_id":"u1","muted":true,"camera_on":false,"screen_sharing":true}],"active_speakers":["u1"]}"""),
        )
        assertEquals(true, joined.members.single().screenSharing)

        assertEquals(
            WsEvent.VoiceIceCandidate("v1", "candidate:1", "0", 0),
            WsEvent.parse("""{"type":"voice_ice_candidate","channel_id":"v1","candidate":"candidate:1","sdp_mid":"0","sdp_mline_index":0}"""),
        )
        val routes = assertIs<WsEvent.VoiceAudioRoutes>(
            WsEvent.parse("""{"type":"voice_audio_routes","channel_id":"v1","routes":[{"track_id":"papo-audio-0","user_id":"u2"}]}"""),
        )
        assertEquals("papo-audio-0", routes.routes.single().trackId)
        // Servidor que ainda não manda peer_id nem revision.
        assertNull(joined.peerId)
        assertNull(routes.revision)
    }

    @Test
    fun eventosDeVozComAEntradaEAsRotasNumeradas() {
        val joined = assertIs<WsEvent.VoiceJoined>(
            WsEvent.parse("""{"type":"voice_joined","channel_id":"v1","peer_id":"p1","video_codec":"vp8","members":[],"active_speakers":[]}"""),
        )
        assertEquals("p1", joined.peerId)
        assertEquals(
            WsEvent.VoiceAnswer("v1", "sdp", "p1"),
            WsEvent.parse("""{"type":"voice_answer","channel_id":"v1","peer_id":"p1","sdp":"sdp"}"""),
        )
        assertEquals(
            WsEvent.VoiceIceCandidate("v1", "candidate:1", "0", 0, "p1"),
            WsEvent.parse("""{"type":"voice_ice_candidate","channel_id":"v1","peer_id":"p1","candidate":"candidate:1","sdp_mid":"0","sdp_mline_index":0}"""),
        )
        assertEquals(
            WsEvent.VoiceLeft("v1", "u1", "p1"),
            WsEvent.parse("""{"type":"voice_leave","channel_id":"v1","user_id":"u1","peer_id":"p1"}"""),
        )
        assertEquals(
            WsEvent.VoiceAudioRoutes("v1", listOf(WsEvent.AudioRoute("papo-audio-0", "u2")), "p1", 12),
            WsEvent.parse("""{"type":"voice_audio_routes","channel_id":"v1","peer_id":"p1","revision":12,"routes":[{"track_id":"papo-audio-0","user_id":"u2","kind":"audio"}]}"""),
        )
        assertEquals(
            WsEvent.VoiceVideoRoutes("v1", listOf(WsEvent.VideoRoute("papo-video-0", "u2", "screen")), "p1", 13),
            WsEvent.parse(
                """{"type":"voice_video_routes","channel_id":"v1","peer_id":"p1","revision":13,"routes":[{"track_id":"papo-video-0","user_id":"u2","kind":"screen","rtp_route_id":3735928559}]}""",
            ),
        )
        assertEquals(
            WsEvent.VoiceVideoRoutes("v1", emptyList(), "p1", 14),
            WsEvent.parse("""{"type":"voice_video_routes","channel_id":"v1","peer_id":"p1","revision":14,"routes":[]}"""),
        )
        assertEquals(
            WsEvent.ServerError("sala de voz encerrada", "voice-room-closed", "v1"),
            WsEvent.parse("""{"type":"error","message":"sala de voz encerrada","code":"voice-room-closed","channel_id":"v1"}"""),
        )
        assertEquals(
            WsEvent.ServerError("SDP inválido", "voice-invalid-sdp", "v1", "p1"),
            WsEvent.parse("""{"type":"error","message":"SDP inválido","code":"voice-invalid-sdp","channel_id":"v1","peer_id":"p1"}"""),
        )
    }

    @Test
    fun tipoDesconhecidoOuLixoViraNull() {
        assertNull(WsEvent.parse("""{"type":"evento_do_futuro","x":1}"""))
        assertNull(WsEvent.parse("""{"sem_tipo":1}"""))
        assertNull(WsEvent.parse("não é json"))
        assertNull(WsEvent.parse("""{"type":"message","id":"m1"}"""))
    }

    @Test
    fun emojiCriadoComOPayloadCompleto() {
        val event = assertIs<WsEvent.EmojiCreated>(
            WsEvent.parse(
                """{"type":"emoji_created","emoji":{"id":"e1","name":"festa","format":"PNG","created_by":"u1","created_at":"2026-01-02T03:04:05.123456Z","campo_novo":1},"outro":true}""",
            ),
        )
        assertEquals(EmojiDto("e1", "festa", "PNG", null, "u1", "2026-01-02T03:04:05.123456Z"), event.emoji)
    }

    @Test
    fun emojiCriadoComoOBackendManda() {
        // Copiado da saída do teste do backend (`TestCreateEmojiBroadcastsEmojiCreated`): data com fração e o fuso do driver.
        val json = """{"type":"emoji_created","emoji":{"id":"257d6911-d31e-4514-a23f-196add1584af","name":"emoji_7ff95c128453460c",""" +
            """"format":"PNG","created_by":"b179bc52-9ffa-4951-b81f-4e1a0108e2ae","created_at":"2026-11-29T15:32:51.227984-04:00"}}"""
        val event = assertIs<WsEvent.EmojiCreated>(WsEvent.parse(json))
        assertEquals("257d6911-d31e-4514-a23f-196add1584af", event.emoji.id)
        assertEquals("emoji_7ff95c128453460c", event.emoji.name)
        assertEquals("PNG", event.emoji.format)
        assertEquals("b179bc52-9ffa-4951-b81f-4e1a0108e2ae", event.emoji.createdBy)
        assertNull(event.emoji.imageBlob)
    }

    @Test
    fun emojiCriadoSemAutorMantemOCriadorNulo() {
        val semAutor = assertIs<WsEvent.EmojiCreated>(
            WsEvent.parse("""{"type":"emoji_created","emoji":{"id":"e1","name":"festa","format":"GIF","created_by":null,"created_at":"2026-01-02T03:04:05Z"}}"""),
        )
        assertNull(semAutor.emoji.createdBy)
        val campoAusente = assertIs<WsEvent.EmojiCreated>(
            WsEvent.parse("""{"type":"emoji_created","emoji":{"id":"e1","name":"festa","format":"GIF","created_at":"2026-01-02T03:04:05Z"}}"""),
        )
        assertNull(campoAusente.emoji.createdBy)
    }

    @Test
    fun emojiCriadoSemObjetoOuMalFormadoEDescartado() {
        assertNull(WsEvent.parse("""{"type":"emoji_created"}"""))
        assertNull(WsEvent.parse("""{"type":"emoji_created","emoji":null}"""))
        assertNull(WsEvent.parse("""{"type":"emoji_created","emoji":"festa"}"""))
        assertNull(WsEvent.parse("""{"type":"emoji_created","emoji":[]}"""))
        assertNull(WsEvent.parse("""{"type":"emoji_created","emoji":{"name":"festa","format":"PNG"}}"""))
        assertNull(WsEvent.parse("""{"type":"emoji_created","emoji":{"id":{"x":1},"name":"festa"}}"""))
    }

    @Test
    fun comandosLevamOTipoNoFormatoDoBackend() {
        assertEquals("""{"type":"heartbeat"}""", WsCommand.encode(WsCommand.Heartbeat))
        assertEquals("""{"type":"typing","channel_id":"c1"}""", WsCommand.encode(WsCommand.Typing("c1")))
        assertEquals("""{"type":"voice_mute","channel_id":"v1","muted":false}""", WsCommand.encode(WsCommand.VoiceMute("v1", false)))
        assertEquals(
            """{"type":"track_subscribe","channel_id":"v1","publisher_id":"u2","kind":"screen"}""",
            WsCommand.encode(WsCommand.TrackSubscribe("v1", "u2", "screen")),
        )
        assertEquals(
            """{"type":"voice_ice_candidate","channel_id":"v1","candidate":"c"}""",
            WsCommand.encode(WsCommand.VoiceIceCandidate("v1", "c")),
        )
    }

    private fun channel(id: String, type: ChannelType, position: Int, parent: String? = null) =
        Channel(id, id, type, position, null, parent, null, null, null, null, null, null)

    @Test
    fun agrupaCanaisPorCategoriaComParentIdOuPelaOrdem() {
        val groups = groupChannels(
            listOf(
                channel("solto", ChannelType.Text, 1),
                channel("cat-a", ChannelType.Category, 2),
                channel("antigo", ChannelType.Text, 3), // sem parent_id: fica na categoria anterior
                channel("cat-b", ChannelType.Category, 4),
                channel("voz", ChannelType.Voice, 5, parent = "cat-a"), // parent_id vence a ordem
                channel("b1", ChannelType.Text, 6, parent = "cat-b"),
            ),
        )
        assertEquals(
            listOf(null to listOf("solto"), "cat-a" to listOf("antigo", "voz"), "cat-b" to listOf("b1")),
            groups.map { it.category?.id to it.channels.map { c -> c.id } },
        )
    }

    @Test
    fun mencoes() {
        val id = "0b0e7c1e-1111-2222-3333-444455556666"
        val raw = "oi @mention(<@$id>), tudo bem?"
        assertEquals("oi @Ana, tudo bem?", renderMentions(raw) { if (it == id) "Ana" else null })
        assertEquals("oi @?, tudo bem?", renderMentions(raw) { null })
        assertEquals(listOf(id), mentionedIds(raw))
        assertEquals(raw, encodeMentions("oi @ana, tudo bem?", mapOf("ana" to id), emptyList()))
        // Não confunde um nome que é prefixo de outro, nem e-mails.
        assertEquals("@anabela e @mention(<@$id>)", encodeMentions("@anabela e @ana", mapOf("ana" to id), emptyList()))
    }
}
