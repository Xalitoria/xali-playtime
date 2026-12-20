package net.xalitoria.playtime;

/**
 * The stretches of time a leaderboard is made over, on the clock of the server (its time zone, or the one in its configuration, and
 * the day its week begins on). The calendar periods are the current day, week, month and year, so they start over at midnight, on the
 * first day of the week and so on; the rolling ones look back from now.
 */
public enum PlaytimePeriod {
    /** Today, from midnight. */
    DAY,
    /** This calendar week, from its first day. */
    WEEK,
    /** This calendar month, from the 1st. */
    MONTH,
    /** This calendar year, from January 1. */
    YEAR,
    /** The last 24 hours. */
    ROLLING_DAY,
    /** The last 7 days. */
    ROLLING_WEEK,
    /** The last 30 days. */
    ROLLING_MONTH,
    /** The last 365 days. */
    ROLLING_YEAR,
    /** Since the plugin began to count. */
    ALL,
}
