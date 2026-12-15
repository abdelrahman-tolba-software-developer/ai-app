package com.bonsai.chat.net

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig

/**
 * Ktor client shared by downloader and search. Engines differ per platform
 * (okhttp on Android, darwin on iOS); [configure] lets callers tune timeouts
 * and content negotiation without leaking engine types upward.
 */
expect fun platformHttpClient(configure: HttpClientConfig<*>.() -> Unit = {}): HttpClient
