package com.bonsai.chat.net

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.okhttp.OkHttp

/**
 * Android: OkHttp engine. Its streaming response body is what makes the
 * resumable `.part` append work with byte-level progress (plan §Spike C).
 */
actual fun platformHttpClient(configure: HttpClientConfig<*>.() -> Unit): HttpClient =
    HttpClient(OkHttp) {
        configure()
    }
