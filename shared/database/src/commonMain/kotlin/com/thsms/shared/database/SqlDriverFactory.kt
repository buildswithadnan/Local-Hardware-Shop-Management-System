package com.thsms.shared.database

import app.cash.sqldelight.db.SqlDriver

expect class SqlDriverFactory {
  fun createDriver(): SqlDriver
}
