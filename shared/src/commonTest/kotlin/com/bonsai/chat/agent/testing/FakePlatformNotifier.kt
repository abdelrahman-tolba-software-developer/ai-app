package com.bonsai.chat.agent.testing

import com.bonsai.chat.agent.platform.NotificationAction
import com.bonsai.chat.agent.platform.PlatformNotifier

/**
 * Hand-written [PlatformNotifier] that records every notification it was asked
 * to post, so "what the user would have been shown" is asserted in commonTest
 * without a device.
 *
 * It models notification actions and authorization, so the shared layer's
 * behaviour can be asserted without a device.
 */
class FakePlatformNotifier(
    /** When false, the system refuses every notification request. */
    var accepts: Boolean = true,
    /** When true, the platform reports authorization is already held. */
    var authorized: Boolean = true,
    /** When true, [requestAuthorization] returns true. */
    var grantsAuthorization: Boolean = true,
) : PlatformNotifier {

    /** One notification the app asked the system to show. */
    data class Posted(
        val id: String,
        val title: String,
        val body: String,
        val actions: List<NotificationAction> = emptyList(),
    )

    val posted = mutableListOf<Posted>()
    val cancelled = mutableListOf<String>()
    val authorizationRequests = mutableListOf<Unit>()

    override suspend fun post(id: String, title: String, body: String): Boolean {
        posted += Posted(id, title, body)
        return accepts
    }

    override suspend fun postWithActions(
        id: String,
        title: String,
        body: String,
        actions: List<NotificationAction>,
    ): Boolean {
        posted += Posted(id, title, body, actions)
        return accepts
    }

    override suspend fun cancel(id: String): Boolean {
        cancelled += id
        return true
    }

    override suspend fun isAuthorized(): Boolean = authorized

    override suspend fun requestAuthorization(): Boolean {
        authorizationRequests += Unit
        return grantsAuthorization
    }
}
