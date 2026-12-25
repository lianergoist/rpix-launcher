package dk.rpix.launcher.databases

import androidx.room.migration.Migration

/**
 * Every migration of [AppsDatabase], from version [AppsDatabase.BASE_VERSION] on.
 *
 * Version 5 is where Rpix Launcher started: Fossify removed its older migrations, and the new
 * app ID means nobody updates from those databases. For each schema change:
 *
 * 1. raise [AppsDatabase.VERSION] and build, so that Room exports the new schema to app/schemas,
 * 2. add a migration here, e.g. `Migration(5, 6) { db -> db.execSQL("ALTER TABLE ...") }`,
 * 3. run AppsDatabaseMigrationTest, which migrates every exported schema to the current one.
 *
 * Never use fallbackToDestructiveMigration: it would delete the users' home screens.
 */
object AppsDatabaseMigrations {
    /**
     * Work profiles (step 5.1 of the plan): every app, home screen item and hidden icon gets the
     * user it belongs to. What is stored so far belongs to the launcher's own user, 0.
     *
     * The apps table is only a cache of the drawer, rebuilt at every start. It is made again,
     * because its unique index changes from the package to package, activity and user: before,
     * an app with two launcher activities kept only one row.
     */
    private val MIGRATION_5_6 = Migration(5, 6) { db ->
        db.execSQL("ALTER TABLE `home_screen_grid_items` ADD COLUMN `user_serial` INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE `hidden_icons` ADD COLUMN `user_serial` INTEGER NOT NULL DEFAULT 0")
        db.execSQL("DROP TABLE `apps`")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `apps` (`id` INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "`title` TEXT NOT NULL, `package_name` TEXT NOT NULL, `activity_name` TEXT NOT NULL, " +
                "`order` INTEGER NOT NULL, `thumbnail_color` INTEGER NOT NULL, " +
                "`user_serial` INTEGER NOT NULL DEFAULT 0)"
        )
        db.execSQL(
            "CREATE UNIQUE INDEX IF NOT EXISTS `index_apps_package_name_activity_name_user_serial` " +
                "ON `apps` (`package_name`, `activity_name`, `user_serial`)"
        )
    }

    /**
     * Widgets get cells of their own in landscape, and remember the orientations they were placed
     * in and removed from. What is stored so far was placed in portrait; landscape starts from it.
     */
    @Suppress("MagicNumber")
    private val MIGRATION_6_7 = Migration(6, 7) { db ->
        listOf("landscape_left", "landscape_top", "landscape_right", "landscape_bottom").forEach {
            db.execSQL("ALTER TABLE `home_screen_grid_items` ADD COLUMN `$it` INTEGER NOT NULL DEFAULT -1")
        }
        db.execSQL("ALTER TABLE `home_screen_grid_items` ADD COLUMN `landscape_page` INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE `home_screen_grid_items` ADD COLUMN `placed_in` INTEGER NOT NULL DEFAULT 1")
        db.execSQL("ALTER TABLE `home_screen_grid_items` ADD COLUMN `removed_from` INTEGER NOT NULL DEFAULT 0")
    }

    /**
     * Apps, shortcuts and folders get a place of their own in landscape too, in the columns the
     * widgets have; only whether that is in the dock is new. They start from their portrait place.
     */
    @Suppress("MagicNumber")
    private val MIGRATION_7_8 = Migration(7, 8) { db ->
        db.execSQL("ALTER TABLE `home_screen_grid_items` ADD COLUMN `landscape_docked` INTEGER NOT NULL DEFAULT 0")
    }

    val ALL: Array<Migration> = arrayOf(MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8)
}
