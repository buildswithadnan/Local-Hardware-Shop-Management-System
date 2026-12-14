package com.thsms.shared.data.remote

import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.cio.CIO

actual fun createPlatformHttpClientEngine(): HttpClientEngine = CIO.create()
