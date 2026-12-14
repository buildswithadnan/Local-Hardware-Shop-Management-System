package com.thsms.shared.database

import android.content.Context
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import com.thsms.shared.database.sqldelight.ThsmsDatabase

actual class SqlDriverFactory(private val context: Context) {
  actual fun createDriver(): SqlDriver =
    AndroidSqliteDriver(
      schema = ThsmsDatabase.Schema,
      context = context.applicationContext,
      name = "thsms.db",
    )
}
