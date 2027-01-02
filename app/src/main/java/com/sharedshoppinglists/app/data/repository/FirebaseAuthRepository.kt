package com.sharedshoppinglists.app.data.repository

import androidx.core.content.edit
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.sharedshoppinglists.app.data.local.AppDatabase
import com.sharedshoppinglists.app.domain.model.AuthProvider
import com.sharedshoppinglists.app.domain.model.User
import com.sharedshoppinglists.app.domain.repository.AuthRepository
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import javax.inject.Inject

class FirebaseAuthRepository @Inject constructor(
    private val firebaseAuth: FirebaseAuth,
    private val appDatabase: AppDatabase,
    private val context: android.content.Context
) : AuthRepository {

    override suspend fun registerWithEmail(email: String, password: String): Result<User> {
        return try {
            val result = firebaseAuth.createUserWithEmailAndPassword(email, password).await()
            val firebaseUser = result.user
                ?: return Result.failure(Exception(GENERIC_AUTH_ERROR))
            forgetOtherUser(firebaseUser.uid)
            Result.success(firebaseUser.toDomainUser(AuthProvider.EMAIL))
        } catch (e: FirebaseAuthException) {
            val msg = when (e.errorCode) {
                "ERROR_WEAK_PASSWORD" -> "La contraseña debe tener al menos 6 caracteres."
                "ERROR_INVALID_EMAIL" -> "El correo electrónico no es válido."
                "ERROR_EMAIL_ALREADY_IN_USE" -> "Ya existe una cuenta con este correo."
                "ERROR_INVALID_CREDENTIAL" -> "El correo o la contraseña no son correctos."
                else -> GENERIC_AUTH_ERROR
            }
            Result.failure(Exception(msg))
        } catch (e: com.google.firebase.FirebaseNetworkException) {
            Result.failure(Exception(NETWORK_ERROR))
        } catch (e: Exception) {
            Result.failure(Exception(GENERIC_AUTH_ERROR))
        }
    }

    override suspend fun loginWithEmail(email: String, password: String): Result<User> {
        return try {
            val result = firebaseAuth.signInWithEmailAndPassword(email, password).await()
            val firebaseUser = result.user
                ?: return Result.failure(Exception(GENERIC_AUTH_ERROR))
            forgetOtherUser(firebaseUser.uid)
            Result.success(firebaseUser.toDomainUser(AuthProvider.EMAIL))
        } catch (e: FirebaseAuthException) {
            val msg = when (e.errorCode) {
                "ERROR_USER_NOT_FOUND" -> "No existe una cuenta con este correo."
                "ERROR_WRONG_PASSWORD" -> "La contraseña es incorrecta."
                "ERROR_INVALID_EMAIL" -> "El correo electrónico no es válido."
                "ERROR_USER_DISABLED" -> "Esta cuenta fue deshabilitada."
                "ERROR_TOO_MANY_REQUESTS" -> "Demasiados intentos. Intentá más tarde."
                "ERROR_INVALID_CREDENTIAL" -> "El correo o la contraseña no son correctos."
                else -> GENERIC_AUTH_ERROR
            }
            Result.failure(Exception(msg))
        } catch (e: com.google.firebase.FirebaseNetworkException) {
            Result.failure(Exception(NETWORK_ERROR))
        } catch (e: Exception) {
            Result.failure(Exception(GENERIC_AUTH_ERROR))
        }
    }

    override suspend fun loginWithGoogle(idToken: String): Result<User> {
        return try {
            val credential = GoogleAuthProvider.getCredential(idToken, null)
            val result = firebaseAuth.signInWithCredential(credential).await()
            val firebaseUser = result.user
                ?: return Result.failure(Exception(GENERIC_AUTH_ERROR))
            forgetOtherUser(firebaseUser.uid)
            Result.success(firebaseUser.toDomainUser(AuthProvider.GOOGLE))
        } catch (e: FirebaseAuthException) {
            Result.failure(Exception(GENERIC_AUTH_ERROR))
        } catch (e: Exception) {
            Result.failure(Exception(GENERIC_AUTH_ERROR))
        }
    }

    /**
     * Si la sesion anterior se corto sola (cuenta borrada o deshabilitada desde el servidor), el cierre de
     * sesion no llego a limpiar nada: al entrar otro usuario se borran las listas locales, los cambios
     * pendientes de sincronizar y las preferencias de la cuenta anterior.
     */
    private suspend fun forgetOtherUser(uid: String) {
        val prefs = context.getSharedPreferences(SESSION_PREFS, android.content.Context.MODE_PRIVATE)
        val last = prefs.getString(KEY_LAST_UID, null)
        if (last != null && last != uid) {
            withContext(Dispatchers.IO) { appDatabase.clearAllTables() }
            clearUserPrefs(context)
        }
        prefs.edit { putString(KEY_LAST_UID, uid) }
    }

    /** Quien usaba la app antes de esta version queda registrado al abrirla, sin volver a iniciar sesion. */
    private fun rememberUid(uid: String) {
        val prefs = context.getSharedPreferences(SESSION_PREFS, android.content.Context.MODE_PRIVATE)
        if (prefs.getString(KEY_LAST_UID, null) == null) prefs.edit { putString(KEY_LAST_UID, uid) }
    }

    override suspend fun logout() {
        firebaseAuth.signOut()
        // Olvida la cuenta de Google elegida: el proximo "Continuar con Google" vuelve a preguntar.
        runCatching {
            androidx.credentials.CredentialManager.create(context)
                .clearCredentialState(androidx.credentials.ClearCredentialStateRequest())
        }
        withContext(Dispatchers.IO) { appDatabase.clearAllTables() }
    }

    override suspend fun sendPasswordResetEmail(email: String) {
        firebaseAuth.sendPasswordResetEmail(email).await()
    }

    override fun currentUserNow(): User? = firebaseAuth.currentUser?.toDomainUser()

    override fun getCurrentUser(): Flow<User?> = callbackFlow {
        val listener = FirebaseAuth.AuthStateListener { auth ->
            auth.currentUser?.let { rememberUid(it.uid) }
            trySend(auth.currentUser?.toDomainUser())
        }
        firebaseAuth.addAuthStateListener(listener)
        awaitClose { firebaseAuth.removeAuthStateListener(listener) }
    }

    private fun FirebaseUser.toDomainUser(
        provider: AuthProvider? = null
    ): User {
        val authProvider = provider ?: when {
            providerData.any { it.providerId == GoogleAuthProvider.PROVIDER_ID } -> AuthProvider.GOOGLE
            else -> AuthProvider.EMAIL
        }
        return User(
            id = uid,
            email = email.orEmpty(),
            displayName = displayName.orEmpty(),
            authProvider = authProvider
        )
    }

    companion object {
        internal const val NETWORK_ERROR = "No hay conexión a internet. Revisala e intentá de nuevo."
        internal const val GENERIC_AUTH_ERROR = "No se pudo completar. Revisá los datos y probá de nuevo."
    }
}

private const val SESSION_PREFS = "session"
private const val KEY_LAST_UID = "last_uid"

/** Preferencias que son de la cuenta (no del telefono): se borran al eliminar la cuenta o al cambiar de usuario. */
private val USER_PREFS = listOf("own_promos", "bank_promos", "payment_methods", "promo_migration", "chain_prefs")

fun clearUserPrefs(context: android.content.Context) {
    USER_PREFS.forEach { context.getSharedPreferences(it, android.content.Context.MODE_PRIVATE).edit { clear() } }
}
