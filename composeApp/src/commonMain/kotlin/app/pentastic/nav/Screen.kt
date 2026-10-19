package app.pentastic.nav

sealed class Screen(val route: String) {
    data object Home : Screen(route = "home")
    data object Timeline : Screen(route = "timeline")
    data object Settings : Screen(route = "settings")
    data object RemoteEdit : Screen(route = "remote_edit")
    data object Trash : Screen(route = "trash")
    data object ArchivedNotes : Screen(route = "archived_notes/{pageId}") {
        fun createRoute(pageId: Long) = "archived_notes/$pageId"
    }
}
