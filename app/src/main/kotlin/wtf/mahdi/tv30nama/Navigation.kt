package wtf.mahdi.tv30nama

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import wtf.mahdi.tv30nama.domain.AuthState
import wtf.mahdi.tv30nama.domain.ContinueItem
import wtf.mahdi.tv30nama.ui.bootstrap.BootstrapScreen
import wtf.mahdi.tv30nama.ui.browse.BrowseScreen
import wtf.mahdi.tv30nama.ui.detail.DetailScreen
import wtf.mahdi.tv30nama.ui.home.HomeScreen
import wtf.mahdi.tv30nama.ui.lists.MyListsScreen
import wtf.mahdi.tv30nama.ui.login.LoginScreen
import wtf.mahdi.tv30nama.ui.player.PlayerScreen
import wtf.mahdi.tv30nama.ui.search.SearchScreen
import wtf.mahdi.tv30nama.ui.settings.SettingsScreen
import wtf.mahdi.tv30nama.ui.shell.TopLevelShell

@Composable
fun MainNavigation() {
  val backStack = rememberNavBackStack(Bootstrap)
  val auth = LocalAppContainer.current.auth
  // Android can restore the stack in a new process, where nobody has signed in or found an endpoint yet.
  var stale by remember {
    mutableStateOf(auth.state.value == AuthState.Unknown && backStack.firstOrNull() != Bootstrap)
  }
  if (stale) {
    SideEffect {
      backStack.clear()
      backStack.add(Bootstrap)
      stale = false
    }
    return
  }

  fun resetTo(key: NavKey) {
    backStack.add(key)
    while (backStack.size > 1) backStack.removeAt(0)
  }
  // The session is checked after the start, so it can turn out to have ended while any screen is open.
  LaunchedEffect(auth) {
    var signedIn = false
    auth.state.collect {
      if (signedIn && it == AuthState.Guest && backStack.firstOrNull() != Login) resetTo(Login)
      signedIn = it is AuthState.SignedIn
    }
  }
  // Home stays at the bottom, so Back from any other section returns there.
  fun openTopLevel(key: TopLevel) {
    if (backStack.lastOrNull() == key) return
    resetTo(Home)
    if (key != Home) backStack.add(key)
  }
  val openDetail: (String) -> Unit = { backStack.add(Detail(it)) }
  // Opens at the episode the viewer was watching; resuming starts from there.
  val openContinue: (ContinueItem) -> Unit = { backStack.add(Detail(it.title.id, it.season, it.episode)) }
  val pop: () -> Unit = { if (backStack.size > 1) backStack.removeAt(backStack.lastIndex) }

  @Composable
  fun Shell(current: TopLevel, content: @Composable () -> Unit) =
    TopLevelShell(current = current, onNavigate = ::openTopLevel, content = content)

  NavDisplay(
    backStack = backStack,
    onBack = pop,
    entryDecorators =
      listOf(rememberSaveableStateHolderNavEntryDecorator(), rememberViewModelStoreNavEntryDecorator()),
    entryProvider =
      entryProvider {
        entry<Bootstrap> {
          BootstrapScreen(onSignedIn = { resetTo(Home) }, onNeedsLogin = { resetTo(Login) })
        }
        entry<Login> { LoginScreen(onDone = { resetTo(Home) }) }
        entry<Home> {
          Shell(Home) {
            HomeScreen(
              onOpenDetail = openDetail,
              onOpenContinue = openContinue,
              onPlay = { backStack.add(Player(it)) },
              onBrowse = { slug, title -> backStack.add(Browse(slug, title)) },
            )
          }
        }
        entry<Search> { Shell(Search) { SearchScreen(onOpenDetail = openDetail) } }
        entry<Browse> { key ->
          Shell(key) {
            BrowseScreen(
              slug = key.slug,
              title = key.title,
              onOpenDetail = openDetail,
              onBrowse = { slug, title -> backStack.add(Browse(slug, title)) },
            )
          }
        }
        entry<MyLists> {
          Shell(MyLists) {
            MyListsScreen(onOpenDetail = openDetail, onOpenContinue = openContinue)
          }
        }
        entry<Settings> { Shell(Settings) { SettingsScreen(onSignedOut = { resetTo(Login) }) } }
        entry<Detail> { key ->
          DetailScreen(postId = key.postId, season = key.season, episode = key.episode, onPlay = { backStack.add(Player(it)) })
        }
        entry<Player> { key -> PlayerScreen(args = key.args, onExit = pop) }
      },
  )
}
