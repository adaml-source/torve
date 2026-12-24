package com.torve.db

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver

/** Prerequisites from 4.sqm and 6.sqm for tests starting partway through the migration chain. */
internal fun prepareMigrationFixture(driver: JdbcSqliteDriver, from: Long) {
    require(from in 6L..10L)
    // Preferences predate the tested migrations. The later outbox migration reads this table.
    driver.execute(
        null,
        "CREATE TABLE preference (user_id TEXT NOT NULL DEFAULT '', key TEXT NOT NULL, " +
            "value TEXT NOT NULL, PRIMARY KEY (user_id, key))",
        0,
    )
    // Build the real scoped guide tables before applying the subsequent column additions.
    if (from > 6L) TorveDatabase.Schema.migrate(driver, 6L, from)
}
