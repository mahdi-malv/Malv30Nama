package wtf.mahdi.tv30nama

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable
import wtf.mahdi.tv30nama.domain.PlayerArgs

@Serializable data object Bootstrap : NavKey

@Serializable data object Login : NavKey

/** Destinations that show the navigation drawer. */
sealed interface TopLevel : NavKey

@Serializable data object Home : TopLevel

@Serializable data object Search : TopLevel

/** [slug] empty opens the category list. */
@Serializable data class Browse(val slug: String = "", val title: String = "Browse") : TopLevel

@Serializable data object MyLists : TopLevel

@Serializable data object Settings : TopLevel

@Serializable data class Detail(val postId: String, val season: Int? = null, val episode: Int? = null) : NavKey

@Serializable data class Player(val args: PlayerArgs) : NavKey
