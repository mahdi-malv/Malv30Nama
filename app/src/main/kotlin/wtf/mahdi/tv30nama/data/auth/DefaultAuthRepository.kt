package wtf.mahdi.tv30nama.data.auth

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import wtf.mahdi.tv30nama.BuildConfig
import wtf.mahdi.tv30nama.data.api.Retry
import wtf.mahdi.tv30nama.data.api.ThirtyNamaApiClient
import wtf.mahdi.tv30nama.data.api.get
import wtf.mahdi.tv30nama.data.api.qrLogin
import wtf.mahdi.tv30nama.data.api.sessionToken
import wtf.mahdi.tv30nama.data.api.userAccount
import wtf.mahdi.tv30nama.data.cache.JsonCache
import wtf.mahdi.tv30nama.domain.AppException
import wtf.mahdi.tv30nama.domain.AuthRepository
import wtf.mahdi.tv30nama.domain.AuthState
import wtf.mahdi.tv30nama.domain.PreferencesStore
import wtf.mahdi.tv30nama.domain.QrLogin
import wtf.mahdi.tv30nama.domain.UserAccount

/** Credentials compiled in from local.properties; empty when absent. Not a data class: toString must not leak them. */
class BuiltInCredentials(val token: String, val user: String, val password: String)

class DefaultAuthRepository(
  private val api: ThirtyNamaApiClient,
  private val preferences: PreferencesStore,
  private val builtIn: BuiltInCredentials =
    BuiltInCredentials(BuildConfig.THIRTYNAMA_TOKEN, BuildConfig.THIRTYNAMA_USER, BuildConfig.THIRTYNAMA_PASS),
  /** Holds the account next to the catalogue, so both disappear on sign-out. Null keeps nothing. */
  private val cache: JsonCache? = null,
  /** For checking a remembered account after [bootstrap] has returned. */
  private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) : AuthRepository {
  private val mutableState = MutableStateFlow<AuthState>(AuthState.Unknown)
  override val state: StateFlow<AuthState> = mutableState.asStateFlow()

  private val mutex = Mutex()

  /** A known account is signed in without waiting for the network, then checked in the background. */
  override suspend fun bootstrap(): AuthState =
    mutex.withLock {
      val settings = preferences.current()
      rememberedAccount(settings.authToken)?.let { user ->
        scope.launch { verify(settings.authToken) }
        return@withLock AuthState.SignedIn(user).also(::publish)
      }
      api.connect()
      signInWithStored(settings.authToken)
        ?: (if (settings.signedOut) null else signInWithBuiltIn(settings.authToken))
        ?: AuthState.Guest.also(::publish)
    }

  private suspend fun rememberedAccount(token: String): UserAccount? =
    if (token.isBlank()) null else cache?.read(token, ACCOUNT_KEY)?.let(::userAccount)

  /** Only a clear refusal ends the session; the network may simply be down. */
  private suspend fun verify(token: String) {
    val account =
      try {
        api.connect()
        fetchAccount(token)
      } catch (_: AppException.Unauthorized) {
        null
      } catch (_: AppException) {
        return
      }
    mutex.withLock {
      if (preferences.current().authToken != token) return
      try {
        if (account != null) {
          activate(token, account)
        } else {
          forget(token)
          signInWithBuiltIn(token) ?: publish(AuthState.Guest)
        }
      } catch (_: AppException) {
        if (account == null) publish(AuthState.Guest)
      }
    }
  }

  private suspend fun forget(token: String) {
    preferences.update { if (it.authToken == token) it.copy(authToken = "") else it }
    cache?.clear()
  }

  private suspend fun signInWithStored(token: String): AuthState? {
    if (token.isBlank()) return null
    return try {
      activate(token)
    } catch (_: AppException.Unauthorized) {
      forget(token)
      null
    }
  }

  private suspend fun signInWithBuiltIn(rejected: String): AuthState? {
    if (builtIn.token.isNotBlank() && builtIn.token != rejected) {
      try {
        return activate(builtIn.token)
      } catch (_: AppException.Unauthorized) {
        // Fall through to the password.
      }
    }
    if (builtIn.user.isBlank() || builtIn.password.isBlank()) return null
    return try {
      passwordLogin(builtIn.user, builtIn.password)
    } catch (_: AppException.Server) {
      // A refused password shouldn't block the app; the login screen will show the reason.
      null
    } catch (_: AppException.Unauthorized) {
      null
    }
  }

  override suspend fun login(user: String, password: String): AuthState.SignedIn =
    mutex.withLock { passwordLogin(user.trim(), password) }

  override suspend fun loginWithToken(token: String): AuthState.SignedIn =
    mutex.withLock {
      try {
        activate(token.trim())
      } catch (_: AppException.Unauthorized) {
        throw AppException.Unauthorized("The server did not accept this token.")
      }
    }

  override suspend fun startQrLogin(): QrLogin =
    qrLogin(api.call("qrlogin_code", token = "")) ?: throw AppException.Malformed()

  override suspend fun pollQrLogin(authCode: String): AuthState.SignedIn? {
    val answer = api.exchange("qrlogin_login", mapOf("auth_code" to authCode), token = "", retry = Retry.IF_UNSENT)
    val token = sessionToken(answer.result).takeIf { answer.success } ?: return null
    return mutex.withLock { activate(token) }
  }

  override suspend fun continueAsGuest() = mutex.withLock { publish(AuthState.Guest) }

  override suspend fun logout() =
    mutex.withLock {
      val token = preferences.current().authToken
      preferences.update { it.copy(authToken = "", signedOut = true) }
      cache?.clear()
      publish(AuthState.Guest)
      if (token.isNotEmpty()) {
        try {
          api.exchange("logout", token = token, retry = Retry.NEVER)
        } catch (_: AppException) {
          // Signed out on this device either way.
        }
      }
    }

  private suspend fun passwordLogin(user: String, password: String): AuthState.SignedIn {
    val answer =
      api.exchange(
        "login",
        mapOf("user_login" to user, "user_password" to password, "recaptcha_response" to ""),
        token = "",
        retry = Retry.IF_UNSENT,
      )
    if (!answer.success) {
      throw AppException.Server(answer.message ?: "The server refused the sign-in. Check the details, or use the QR code.")
    }
    val token = sessionToken(answer.result) ?: throw AppException.Malformed()
    return activate(token, answer.result?.let(::account))
  }

  /** Checks [token] unless the [account] is already known, then stores it. */
  private suspend fun activate(token: String, account: Account? = null): AuthState.SignedIn {
    // Header values can't carry anything else, and OkHttp would quote the token in its error.
    if (token.isEmpty() || token.any { it !in '!'..'~' }) throw AppException.Unauthorized()
    val known = account ?: fetchAccount(token)
    val stored = preferences.current()
    if (stored.authToken != token) cache?.clear()
    if (stored.authToken != token || stored.signedOut) {
      preferences.update { it.copy(authToken = token, signedOut = false) }
    }
    cache?.write(token, ACCOUNT_KEY, known.stored)
    return AuthState.SignedIn(known.user).also(::publish)
  }

  /** [stored] is what [userAccount] reads, less the session itself. */
  private class Account(val user: UserAccount, val stored: JsonElement)

  private fun account(json: JsonElement): Account? =
    userAccount(json)?.let { Account(it, if (json is JsonObject) JsonObject(json - SESSION_KEYS) else json) }

  private suspend fun fetchAccount(token: String): Account {
    val answer = api.exchange("user", token = token)
    if (!answer.success) {
      // The official app signs out on any `success: false` here. A server fault says nothing about the token.
      if (answer.isHttpSuccess || answer.status == 401) throw AppException.Unauthorized()
      throw AppException.Server(answer.message ?: "The server answered with an error (HTTP ${answer.status}).")
    }
    return answer.result?.let { account(it) ?: account(it["user"] ?: it) } ?: throw AppException.Malformed()
  }

  private fun publish(state: AuthState) {
    api.userId = (state as? AuthState.SignedIn)?.user?.id
    mutableState.value = state
  }

  private companion object {
    const val ACCOUNT_KEY = "account"
    val SESSION_KEYS = setOf("user_session", "token")
  }
}
