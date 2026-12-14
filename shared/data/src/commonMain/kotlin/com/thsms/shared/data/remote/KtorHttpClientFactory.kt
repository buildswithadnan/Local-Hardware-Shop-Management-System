package com.thsms.shared.data.remote

import com.thsms.shared.core.AppLogger
import com.thsms.shared.core.ThsmsJson
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.logging.LogLevel
import io.ktor.client.plugins.logging.Logger
import io.ktor.client.plugins.logging.Logging
import io.ktor.http.HttpHeaders
import io.ktor.serialization.kotlinx.json.json

expect fun createPlatformHttpClientEngine(): HttpClientEngine

fun createThsmsHttpClient(
  engine: HttpClientEngine = createPlatformHttpClientEngine(),
): HttpClient = HttpClient(engine) {
  install(ContentNegotiation) {
    json(ThsmsJson)
  }
  install(HttpTimeout) {
    requestTimeoutMillis = 20_000
    connectTimeoutMillis = 15_000
    socketTimeoutMillis = 20_000
  }
  install(Logging) {
    logger = object : Logger {
      override fun log(message: String) {
        AppLogger.info("KtorHttp", message)
      }
    }
    level = LogLevel.INFO
    sanitizeHeader { header -> header == HttpHeaders.Authorization }
  }
}
