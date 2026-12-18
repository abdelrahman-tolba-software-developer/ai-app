package com.bonsai.chat.agent.platform

/**
 * Android binding for the agent platform seam.
 *
 * No Android integration is implemented yet, so every capability is reported
 * absent: a tool gets a truthful failure instead of an exception, and nothing
 * calls this until the agent layer is wired in.
 */
actual fun platformIntegrations(): PlatformIntegrations = AbsentPlatformIntegrations
