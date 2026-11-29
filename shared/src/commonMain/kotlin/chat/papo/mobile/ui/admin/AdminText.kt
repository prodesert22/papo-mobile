package chat.papo.mobile.ui.admin

import androidx.compose.runtime.Composable
import chat.papo.mobile.admin.AdminArea
import chat.papo.mobile.admin.AdminConflict
import chat.papo.mobile.admin.AdminFailure
import chat.papo.mobile.resources.Res
import chat.papo.mobile.resources.admin_area_audit
import chat.papo.mobile.resources.admin_area_audit_summary
import chat.papo.mobile.resources.admin_area_channels
import chat.papo.mobile.resources.admin_area_channels_summary
import chat.papo.mobile.resources.admin_area_emojis
import chat.papo.mobile.resources.admin_area_emojis_summary
import chat.papo.mobile.resources.admin_area_members
import chat.papo.mobile.resources.admin_area_members_summary
import chat.papo.mobile.resources.admin_area_roles
import chat.papo.mobile.resources.admin_area_roles_summary
import chat.papo.mobile.resources.admin_area_server
import chat.papo.mobile.resources.admin_area_server_summary
import chat.papo.mobile.resources.admin_area_webhooks
import chat.papo.mobile.resources.admin_area_webhooks_summary
import chat.papo.mobile.resources.admin_error_bad_request
import chat.papo.mobile.resources.admin_error_channel_limit
import chat.papo.mobile.resources.admin_error_channel_name_taken
import chat.papo.mobile.resources.admin_error_channel_position
import chat.papo.mobile.resources.admin_error_conflict
import chat.papo.mobile.resources.admin_error_emoji_limit
import chat.papo.mobile.resources.admin_error_emoji_name_taken
import chat.papo.mobile.resources.admin_error_forbidden
import chat.papo.mobile.resources.admin_error_invalid_move
import chat.papo.mobile.resources.admin_error_not_found
import chat.papo.mobile.resources.admin_error_owner_protected
import chat.papo.mobile.resources.admin_error_rate_limited
import chat.papo.mobile.resources.admin_error_role_name_taken
import chat.papo.mobile.resources.admin_error_too_large
import chat.papo.mobile.resources.admin_error_uncertain
import chat.papo.mobile.resources.mutation_not_sent
import chat.papo.mobile.resources.mutation_rejected
import chat.papo.mobile.resources.mutation_unauthorized
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * O texto de uma falha de mudança de administração. Os textos de "sem conexão", "sessão terminou" e "recusou" são os de
 * [chat.papo.mobile.ui.components.failureText], para as telas de administração dizerem o mesmo que as outras. O detalhe que
 * o servidor mandou ([AdminFailure.BadRequest], [AdminFailure.Rejected]) é só para diagnóstico e nunca aparece.
 */
fun AdminFailure.textRes(): StringResource = when (this) {
    AdminFailure.SessionEnded -> Res.string.mutation_unauthorized
    AdminFailure.Forbidden -> Res.string.admin_error_forbidden
    AdminFailure.NotFound -> Res.string.admin_error_not_found
    is AdminFailure.Conflict -> kind.textRes()
    is AdminFailure.BadRequest -> Res.string.admin_error_bad_request
    AdminFailure.InvalidMove -> Res.string.admin_error_invalid_move
    AdminFailure.TooLarge -> Res.string.admin_error_too_large
    AdminFailure.RateLimited -> Res.string.admin_error_rate_limited
    AdminFailure.NotSent -> Res.string.mutation_not_sent
    AdminFailure.Uncertain -> Res.string.admin_error_uncertain
    is AdminFailure.Rejected -> Res.string.mutation_rejected
}

private fun AdminConflict.textRes(): StringResource = when (this) {
    AdminConflict.EmojiNameTaken -> Res.string.admin_error_emoji_name_taken
    AdminConflict.EmojiLimitReached -> Res.string.admin_error_emoji_limit
    AdminConflict.ChannelNameTaken -> Res.string.admin_error_channel_name_taken
    AdminConflict.ChannelLimitReached -> Res.string.admin_error_channel_limit
    AdminConflict.ChannelPositionConflict -> Res.string.admin_error_channel_position
    AdminConflict.RoleNameTaken -> Res.string.admin_error_role_name_taken
    AdminConflict.OwnerProtected -> Res.string.admin_error_owner_protected
    AdminConflict.Other -> Res.string.admin_error_conflict
}

@Composable
fun AdminFailure.text(): String = stringResource(textRes())

/** O nome da área, na aba e na linha que a abre. */
fun AdminArea.titleRes(): StringResource = when (this) {
    AdminArea.Server -> Res.string.admin_area_server
    AdminArea.Roles -> Res.string.admin_area_roles
    AdminArea.Channels -> Res.string.admin_area_channels
    AdminArea.Emojis -> Res.string.admin_area_emojis
    AdminArea.Webhooks -> Res.string.admin_area_webhooks
    AdminArea.Members -> Res.string.admin_area_members
    AdminArea.Audit -> Res.string.admin_area_audit
}

/** A frase curta embaixo do nome da área na linha que a abre. */
fun AdminArea.summaryRes(): StringResource = when (this) {
    AdminArea.Server -> Res.string.admin_area_server_summary
    AdminArea.Roles -> Res.string.admin_area_roles_summary
    AdminArea.Channels -> Res.string.admin_area_channels_summary
    AdminArea.Emojis -> Res.string.admin_area_emojis_summary
    AdminArea.Webhooks -> Res.string.admin_area_webhooks_summary
    AdminArea.Members -> Res.string.admin_area_members_summary
    AdminArea.Audit -> Res.string.admin_area_audit_summary
}
