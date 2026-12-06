package mc.xalitoria.playtime.paper.data.constants

/** Permission node constants for XaliPlaytime commands and exemptions. */
object Permissions {
    /** `/xaliplaytime`, `top`, `servers`, `menu`, and the player's own `info`. */
    const val USE = "xaliplaytime.use"

    /** `/xaliplaytime info <player>` and `/xaliplaytime servers <player>`. */
    const val OTHERS = "xaliplaytime.others"

    /** `/xaliplaytime admin ...`. */
    const val ADMIN = "xaliplaytime.admin"

    /** Allows seeing vanished staff members in tab completion, live AFK/session stats, and XaliMenu online catalogs. */
    const val VANISH_BYPASS = "xaliplaytime.vanish.bypass"

    /** Leaves the player off every leaderboard. Nobody has it unless it is given, operators included. */
    const val LEADERBOARD_EXEMPT = "xaliplaytime.leaderboard.exempt"
}
