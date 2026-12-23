package com.nuvio.app.core.auth

import co.touchlab.kermit.Logger
import com.nuvio.app.core.network.SupabaseProvider
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.rpc
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

@Serializable
private data class DeviceLoginSessionInfoDto(
    @SerialName("user_code") val userCode: String = "",
    @SerialName("device_name") val deviceName: String = "Nuvio TV",
    @SerialName("device_type") val deviceType: String = "tv",
    val status: String = "",
)

@Serializable
private data class ApproveDeviceLoginResultDto(
    val approved: Boolean = false,
    val status: String = "",
    @SerialName("device_name") val deviceName: String = "Nuvio TV",
    val message: String = "",
)

sealed interface TvLoginApprovalState {
    data object Idle : TvLoginApprovalState

    data class Pending(
        val code: String,
        val deviceName: String? = null,
        val isLoadingInfo: Boolean = false,
        val isApproving: Boolean = false,
        val errorMessage: String? = null,
        val requiresSignIn: Boolean = false,
    ) : TvLoginApprovalState

    data class Approved(
        val code: String,
        val deviceName: String,
        val message: String,
    ) : TvLoginApprovalState
}

internal fun normalizeDeviceLinkCode(raw: String?): String =
    raw.orEmpty()
        .uppercase()
        .filter { it.isLetterOrDigit() }
        .take(6)

object TvLoginApprovalRepository {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val log = Logger.withTag("TvLoginApproval")

    private val _state = MutableStateFlow<TvLoginApprovalState>(TvLoginApprovalState.Idle)
    val state: StateFlow<TvLoginApprovalState> = _state.asStateFlow()

    fun requestApproval(rawCode: String) {
        val code = normalizeDeviceLinkCode(rawCode)
        if (code.length != 6) return
        val auth = AuthRepository.state.value
        val signedIn = auth is AuthState.Authenticated && !auth.isAnonymous
        _state.value = TvLoginApprovalState.Pending(
            code = code,
            isLoadingInfo = signedIn,
            requiresSignIn = !signedIn,
        )
        if (signedIn) {
            loadInfo(code)
        }
    }

    fun onAuthStateChanged(authState: AuthState) {
        val current = _state.value as? TvLoginApprovalState.Pending ?: return
        val signedIn = authState is AuthState.Authenticated && !authState.isAnonymous
        if (signedIn && current.requiresSignIn) {
            _state.value = current.copy(requiresSignIn = false, isLoadingInfo = true, errorMessage = null)
            loadInfo(current.code)
        }
    }

    private fun loadInfo(code: String) {
        scope.launch {
            runCatching {
                val params = buildJsonObject { put("p_user_code", code) }
                SupabaseProvider.client.postgrest
                    .rpc("get_device_login_session_info", params)
                    .decodeList<DeviceLoginSessionInfoDto>()
                    .firstOrNull()
            }.onSuccess { info ->
                val current = _state.value as? TvLoginApprovalState.Pending ?: return@onSuccess
                if (current.code != code) return@onSuccess
                if (info == null) {
                    _state.value = current.copy(
                        isLoadingInfo = false,
                        errorMessage = "Code not found. Check the code on your TV and try again.",
                    )
                } else if (info.status == "expired" || info.status == "used" || info.status == "cancelled") {
                    _state.value = current.copy(
                        deviceName = info.deviceName,
                        isLoadingInfo = false,
                        errorMessage = "This code has expired. Refresh the QR code on your TV.",
                    )
                } else if (info.status == "approved") {
                    _state.value = TvLoginApprovalState.Approved(
                        code = code,
                        deviceName = info.deviceName,
                        message = "Already approved! Your TV will sign in shortly.",
                    )
                } else {
                    _state.value = current.copy(
                        deviceName = info.deviceName,
                        isLoadingInfo = false,
                        errorMessage = null,
                    )
                }
            }.onFailure { error ->
                log.w(error) { "Failed to load device login info" }
                val current = _state.value as? TvLoginApprovalState.Pending ?: return@onFailure
                if (current.code != code) return@onFailure
                _state.value = current.copy(isLoadingInfo = false)
            }
        }
    }

    fun approve() {
        val current = _state.value as? TvLoginApprovalState.Pending ?: return
        if (current.isApproving || current.requiresSignIn) return
        _state.value = current.copy(isApproving = true, errorMessage = null)
        scope.launch {
            runCatching {
                val params = buildJsonObject { put("p_user_code", current.code) }
                SupabaseProvider.client.postgrest
                    .rpc("approve_device_login_session", params)
                    .decodeList<ApproveDeviceLoginResultDto>()
                    .firstOrNull()
            }.onSuccess { result ->
                if (result?.approved == true) {
                    _state.value = TvLoginApprovalState.Approved(
                        code = current.code,
                        deviceName = result.deviceName.ifBlank { current.deviceName ?: "Nuvio TV" },
                        message = result.message.ifBlank { "Approved! Your TV will sign in shortly." },
                    )
                } else {
                    _state.value = current.copy(
                        isApproving = false,
                        errorMessage = result?.message?.ifBlank { null }
                            ?: "Could not approve this code. Refresh the QR code on your TV.",
                    )
                }
            }.onFailure { error ->
                log.e(error) { "Failed to approve TV login" }
                _state.value = current.copy(
                    isApproving = false,
                    errorMessage = error.message ?: "Failed to approve TV sign-in.",
                )
            }
        }
    }

    fun dismiss() {
        _state.value = TvLoginApprovalState.Idle
    }
}
