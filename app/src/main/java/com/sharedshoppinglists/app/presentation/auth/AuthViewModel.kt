package com.sharedshoppinglists.app.presentation.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sharedshoppinglists.app.domain.repository.AuthRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class AuthViewModel @Inject constructor(
    private val authRepository: AuthRepository,
    private val shareApi: com.sharedshoppinglists.app.data.remote.ShareApiClient,
    @dagger.hilt.android.qualifiers.ApplicationContext private val context: android.content.Context,
) : ViewModel() {

    private val _authState = MutableStateFlow<AuthState>(AuthState.Idle)
    val authState: StateFlow<AuthState> = _authState.asStateFlow()

    val currentUser = authRepository.getCurrentUser()

    /** Usuario actual sin esperar al listener: evita arrancar en Login y saltar a Listas. */
    fun currentUserNow() = authRepository.currentUserNow()

    /** Cierra la sesion de verdad (Firebase + datos locales + cuenta de Google elegida). */
    fun logout(onDone: () -> Unit) {
        viewModelScope.launch {
            runCatching { authRepository.logout() }
            onDone()
        }
    }

    /** Borra la cuenta en el servidor y despues todo lo local (base, promos, preferencias de compra). */
    fun deleteAccount(onDone: () -> Unit, onError: (String) -> Unit) {
        viewModelScope.launch {
            runCatching { shareApi.deleteAccount() }
                .onFailure { onError(it.message ?: "No se pudo borrar la cuenta.") }
                .onSuccess {
                    listOf("own_promos", "bank_promos", "payment_methods", "promo_migration", "chain_prefs")
                        .forEach { context.getSharedPreferences(it, android.content.Context.MODE_PRIVATE).edit().clear().apply() }
                    runCatching { authRepository.logout() }
                    onDone()
                }
        }
    }

    fun login(email: String, password: String) {
        _authState.value = AuthState.Loading
        viewModelScope.launch {
            authRepository.loginWithEmail(email, password)
                .onSuccess { user -> _authState.value = AuthState.Success(user) }
                .onFailure { error ->
                    _authState.value = AuthState.Error(
                        error.message ?: GENERIC_ERROR
                    )
                }
        }
    }

    fun register(email: String, password: String) {
        _authState.value = AuthState.Loading
        viewModelScope.launch {
            authRepository.registerWithEmail(email, password)
                .onSuccess { user -> _authState.value = AuthState.Success(user) }
                .onFailure { error ->
                    _authState.value = AuthState.Error(
                        error.message ?: GENERIC_ERROR
                    )
                }
        }
    }

    fun loginWithGoogle(idToken: String) {
        _authState.value = AuthState.Loading
        viewModelScope.launch {
            authRepository.loginWithGoogle(idToken)
                .onSuccess { user -> _authState.value = AuthState.Success(user) }
                .onFailure { error ->
                    _authState.value = AuthState.Error(
                        error.message ?: GENERIC_ERROR
                    )
                }
        }
    }

    fun resetState() {
        _authState.value = AuthState.Idle
    }

    private val _passwordResetMessage = MutableStateFlow<String?>(null)
    val passwordResetMessage: StateFlow<String?> = _passwordResetMessage.asStateFlow()

    fun sendPasswordReset(email: String) {
        viewModelScope.launch {
            _passwordResetMessage.value = try {
                authRepository.sendPasswordResetEmail(email)
                "Te enviamos un correo a $email para restablecer tu contrase\u00f1a."
            } catch (e: Exception) {
                e.localizedMessage ?: "No se pudo enviar el correo. Verific\u00e1 el email e intent\u00e1 de nuevo."
            }
        }
    }

    companion object {
        internal const val GENERIC_ERROR =
            "Las credenciales proporcionadas no son válidas. Por favor, intente nuevamente."
    }
}
