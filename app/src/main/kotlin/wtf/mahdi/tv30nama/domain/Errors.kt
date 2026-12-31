package wtf.mahdi.tv30nama.domain

import java.io.IOException

/** Every failure the data layer throws on purpose. [message] is always fit to show to the user. */
sealed class AppException(message: String, cause: Throwable? = null) : IOException(message, cause) {
  class Network(cause: Throwable? = null) :
    AppException("Can't reach the server. Check the connection and try again.", cause)

  /** The server's bot protection answered instead of the API. The app never tries to get around it. */
  class Blocked :
    AppException("The server's bot protection (Cloudflare) refused this app. Try another network, or try again later.")

  class Unauthorized(message: String = "Your session has expired. Sign in again.") : AppException(message)

  /** The API answered with an error of its own. */
  class Server(message: String) : AppException(message)

  /** The answer could not be understood. */
  class Malformed(cause: Throwable? = null) :
    AppException("The server sent an answer this app does not understand.", cause)
}

fun Throwable.userMessage(): String =
  (this as? AppException)?.message ?: "Something went wrong. ${message.orEmpty()}".trim()
