package com.thsms.shared.database

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.thsms.shared.database.sqldelight.ThsmsDatabase
import java.io.File

actual class SqlDriverFactory(
  private val dbFilePath: String? = defaultDesktopDbPath(),
) {
  actual fun createDriver(): SqlDriver {
    val url = if (dbFilePath == null) {
      JdbcSqliteDriver.IN_MEMORY
    } else {
      val file = File(dbFilePath)
      file.parentFile?.mkdirs()
      "jdbc:sqlite:${file.absolutePath}"
    }
    val driver = JdbcSqliteDriver(url)
    runCatching {
      val currentVersion = driver.executeQuery(
        identifier = null,
        sql = "PRAGMA user_version;",
        mapper = { cursor ->
          app.cash.sqldelight.db.QueryResult.Value(
            if (cursor.next().value) (cursor.getLong(0) ?: 0L) else 0L
          )
        },
        parameters = 0,
      ).value
      if (currentVersion == 0L) {
        ThsmsDatabase.Schema.create(driver)
        driver.execute(null, "PRAGMA user_version = ${ThsmsDatabase.Schema.version};", 0)
      } else if (currentVersion < ThsmsDatabase.Schema.version) {
        ThsmsDatabase.Schema.migrate(driver, currentVersion, ThsmsDatabase.Schema.version)
        driver.execute(null, "PRAGMA user_version = ${ThsmsDatabase.Schema.version};", 0)
      }
    }.onFailure {
      runCatching { ThsmsDatabase.Schema.create(driver) }
    }
    return driver
  }

  companion object {
    fun inMemory(): SqlDriverFactory = SqlDriverFactory(dbFilePath = null)

    fun defaultDesktopDbPath(): String {
      val appData = System.getenv("LOCALAPPDATA")
        ?: System.getenv("APPDATA")
        ?: (System.getProperty("user.home") + File.separator + ".thsms")
      return File(File(appData, "THSMS"), "thsms_desktop.db").absolutePath
    }
  }
}
