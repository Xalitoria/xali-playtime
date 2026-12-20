package net.xalitoria.playtime;

/** Whether a query or leaderboard covers the whole network or only this server. */
public enum PlaytimeScope {
    /** Across every server sharing the database. */
    NETWORK,
    /** Only on this server ({@code server-name}). */
    SERVER,
}
