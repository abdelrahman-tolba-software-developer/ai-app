package com.bonsai.chat.net

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.darwin.Darwin

/**
 * iOS: Darwin (NSURLSession) engine. Configured for incremental streaming so
 * large model downloads are not buffered fully in memory (plan risk item:
 * "Ktor darwin buffering"); KMP default `URLSessionConfiguration.default`
 * plus HTTP/2 handles Range requests natively.
 */
actual fun platformHttpClient(configure: HttpClientConfig<*>.() -> Unit): HttpClient =
    HttpClient(Darwin) {
        configure()
        engine {
            // Ktor 3.x Darwin has no handleRedirects; NSURLSession follows
            // redirects by default via URLSessionConfiguration.default.
            configureRequest {
                setAllowsCellularAccess(true)
                setTimeoutInterval(120.0)
            }
        }
    }
