package chat.papo.mobile

import chat.papo.mobile.chat.AttachmentLabels
import chat.papo.mobile.chat.COUNT_MARK
import chat.papo.mobile.chat.CountedLabel
import chat.papo.mobile.chat.NAME_MARK
import chat.papo.mobile.chat.NotificationTexts

/** Os textos de notificação dos testes: os mesmos do `strings.xml`, escritos aqui para o teste não depender dos recursos. */
internal val TEST_LABELS = AttachmentLabels(
    photo = CountedLabel("📷 Foto", "📷 $COUNT_MARK fotos"),
    gif = CountedLabel("GIF", "$COUNT_MARK GIFs"),
    video = CountedLabel("🎥 Vídeo", "🎥 $COUNT_MARK vídeos"),
    voice = CountedLabel("🎤 Mensagem de voz", "🎤 $COUNT_MARK mensagens de voz"),
    audio = CountedLabel("🎵 Áudio", "🎵 $COUNT_MARK áudios"),
    file = CountedLabel("📄 Arquivo", "📄 $COUNT_MARK arquivos"),
    fileNamed = "📄 $NAME_MARK",
    mixed = "📎 $COUNT_MARK anexos",
    embed = "Embed",
    unknownContent = "Enviou um anexo ou embed",
)

internal fun testTexts(replyFailed: String = "Não saiu") =
    NotificationTexts(attachment = "Anexo", unknownUser = "usuário", you = "Você", replyFailed = replyFailed, labels = TEST_LABELS)
