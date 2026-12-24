package com.nuvio.app.core.auth

import co.touchlab.kermit.Logger
import com.nuvio.app.core.network.SupabaseProvider
import io.github.jan.supabase.functions.functions
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

@Serializable
data class InviteCodeItem(
    val id: String,
    val code: String,
    val note: String? = null,
    @SerialName("max_uses") val maxUses: Int = 1,
    @SerialName("uses_count") val usesCount: Int = 0,
    @SerialName("expires_at") val expiresAt: String? = null,
    val revoked: Boolean = false,
    @SerialName("used_by") val usedBy: String? = null,
    @SerialName("used_at") val usedAt: String? = null,
    @SerialName("created_at") val createdAt: String? = null,
)

@Serializable
private data class CheckAdminResponse(val isAdmin: Boolean = false)

@Serializable
private data class ListInvitesResponse(val invites: List<InviteCodeItem> = emptyList())

@Serializable
private data class CreateInviteResponse(val invite: InviteCodeItem? = null)

@Serializable
private data class ErrorResponse(val error: String? = null)

object InviteRepository {
    const val INVITE_SITE_URL = "https://nuvio-link.pages.dev"

    private val log = Logger.withTag("InviteRepository")
    private val json = Json { ignoreUnknownKeys = true }

    private val _isAdmin = MutableStateFlow(false)
    val isAdmin: StateFlow<Boolean> = _isAdmin.asStateFlow()

    private val _invites = MutableStateFlow<List<InviteCodeItem>>(emptyList())
    val invites: StateFlow<List<InviteCodeItem>> = _invites.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    fun buildInviteSignupUrl(code: String): String {
        val cleaned = code.trim().uppercase()
        val encoded = encodeQueryValue(cleaned)
        return "$INVITE_SITE_URL/?invite=$encoded&mode=signup"
    }

    fun buildInviteShareMessage(code: String): String {
        val cleaned = code.trim().uppercase()
        val url = buildInviteSignupUrl(cleaned)
        return buildString {
            append("You're invited to Nuvio!\n\n")
            append("Use this invite code to create your account on the website or in the Nuvio Mobile app:\n")
            append("Invite Code: ").append(cleaned).append("\n\n")
            append("Sign up with the code pre-filled:\n")
            append(url)
        }
    }

    private fun encodeQueryValue(value: String): String = buildString(value.length) {
        for (byte in value.encodeToByteArray()) {
            val ch = byte.toInt() and 0xFF
            val isUnreserved = ch in 'A'.code..'Z'.code ||
                ch in 'a'.code..'z'.code ||
                ch in '0'.code..'9'.code ||
                ch == '-'.code || ch == '_'.code || ch == '.'.code || ch == '~'.code
            if (isUnreserved) {
                append(ch.toChar())
            } else {
                append('%')
                append(ch.toString(16).uppercase().padStart(2, '0'))
            }
        }
    }

    suspend fun refreshAdminStatus(): Boolean {
        val auth = AuthRepository.state.value as? AuthState.Authenticated
        if (auth == null || auth.isAnonymous) {
            _isAdmin.value = false
            _invites.value = emptyList()
            return false
        }
        return runCatching {
            val res = SupabaseProvider.client.functions.invoke(
                "manage-invites",
                buildJsonObject { put("action", "check_admin") },
            )
            if (!res.status.isSuccess()) return@runCatching false
            val parsed = json.decodeFromString<CheckAdminResponse>(res.bodyAsText())
            _isAdmin.value = parsed.isAdmin
            parsed.isAdmin
        }.getOrElse { e ->
            log.d { "check_admin failed: ${e.message}" }
            _isAdmin.value = false
            false
        }
    }

    suspend fun loadInvites(): Result<List<InviteCodeItem>> = runCatching {
        _isLoading.value = true
        try {
            val res = SupabaseProvider.client.functions.invoke(
                "manage-invites",
                buildJsonObject { put("action", "list") },
            )
            val text = res.bodyAsText()
            if (!res.status.isSuccess()) {
                val err = runCatching { json.decodeFromString<ErrorResponse>(text).error }.getOrNull()
                throw IllegalStateException(err ?: "Failed to load invites")
            }
            val list = json.decodeFromString<ListInvitesResponse>(text).invites
            _invites.value = list
            list
        } finally {
            _isLoading.value = false
        }
    }

    suspend fun createInvite(
        note: String,
        maxUses: Int = 1,
        expiresInDays: Int? = 7,
    ): Result<InviteCodeItem> = runCatching {
        _isLoading.value = true
        try {
            val res = SupabaseProvider.client.functions.invoke(
                "manage-invites",
                buildJsonObject {
                    put("action", "create")
                    put("note", note.trim())
                    put("maxUses", maxUses.coerceIn(1, 100))
                    if (expiresInDays != null && expiresInDays > 0) {
                        put("expiresInDays", expiresInDays)
                    }
                },
            )
            val text = res.bodyAsText()
            if (!res.status.isSuccess()) {
                val err = runCatching { json.decodeFromString<ErrorResponse>(text).error }.getOrNull()
                throw IllegalStateException(err ?: "Failed to create invite")
            }
            val created = json.decodeFromString<CreateInviteResponse>(text).invite
                ?: throw IllegalStateException("Missing invite in response")
            _invites.value = listOf(created) + _invites.value
            created
        } finally {
            _isLoading.value = false
        }
    }

    suspend fun revokeInvite(id: String): Result<Unit> = runCatching {
        val res = SupabaseProvider.client.functions.invoke(
            "manage-invites",
            buildJsonObject {
                put("action", "revoke")
                put("id", id)
            },
        )
        val text = res.bodyAsText()
        if (!res.status.isSuccess()) {
            val err = runCatching { json.decodeFromString<ErrorResponse>(text).error }.getOrNull()
            throw IllegalStateException(err ?: "Failed to revoke invite")
        }
        _invites.value = _invites.value.map { item ->
            if (item.id == id) item.copy(revoked = true) else item
        }
        Unit
    }
}
