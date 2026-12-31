package wtf.mahdi.tv30nama.data.cache

import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/**
 * Server answers on disk, so that screens can show the last known state before the network replies.
 * Every entry belongs to one session token. Storage trouble only means a miss; nothing here throws.
 */
class JsonCache(private val directory: File, private val maxFiles: Int = 40) {
  private val mutex = Mutex()

  suspend fun read(token: String, key: String): JsonElement? = locked { read(file(token, key)) }

  suspend fun write(token: String, key: String, value: JsonElement) {
    locked { write(file(token, key), value) }
  }

  /** Changes a stored entry; does nothing when there is none. */
  suspend fun update(token: String, key: String, transform: (JsonElement) -> JsonElement) {
    locked {
      val file = file(token, key)
      read(file)?.let { write(file, transform(it)) }
    }
  }

  suspend fun clear() {
    locked { directory.listFiles().orEmpty().forEach { it.delete() } }
  }

  private fun read(file: File): JsonElement? {
    if (!file.exists()) return null
    val value =
      try {
        Json.parseToJsonElement(file.readText())
      } catch (_: SerializationException) {
        file.delete()
        return null
      }
    // Marks it as recently used for prune().
    file.setLastModified(System.currentTimeMillis())
    return value
  }

  private fun write(target: File, value: JsonElement) {
    directory.mkdirs()
    val temp = File.createTempFile("write", TEMP_SUFFIX, directory)
    try {
      temp.writeText(value.toString())
      if (temp.renameTo(target)) prune(target)
    } finally {
      temp.delete()
    }
  }

  private fun prune(keep: File) {
    // The mutex is held, so any temporary file is left over from a killed process.
    val (temporary, entries) = directory.listFiles().orEmpty().partition { it.name.endsWith(TEMP_SUFFIX) }
    temporary.forEach { it.delete() }
    entries.filter { it != keep }.sortedByDescending { it.lastModified() }.drop(maxFiles - 1).forEach { it.delete() }
  }

  /** Hashed, because the token must not end up in a file name. */
  private fun file(token: String, key: String): File {
    val digest = MessageDigest.getInstance("SHA-256").digest("$token|$key".toByteArray())
    return File(directory, digest.take(16).joinToString("") { "%02x".format(it) } + ".json")
  }

  private suspend fun <T> locked(block: () -> T): T? =
    withContext(Dispatchers.IO) {
      mutex.withLock {
        try {
          block()
        } catch (_: IOException) {
          null
        }
      }
    }

  private companion object {
    const val TEMP_SUFFIX = ".tmp"
  }
}
