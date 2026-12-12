package com.polyphemus.core.common

import java.net.URI

/** The lower-case host of a plain `http://` URL; null for https, other schemes, or garbage. */
fun cleartextHostOf(url: String): String? {
    val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return null
    if (!uri.scheme.equals("http", ignoreCase = true)) return null
    return uri.host?.takeIf { it.isNotBlank() }?.lowercase()
}

/** `http(s)://host[:port][/path]`; userinfo, query and fragment are refused. */
fun serverUrlValid(url: String): Boolean {
    val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return false
    val scheme = uri.scheme?.lowercase()
    if (scheme != "http" && scheme != "https") return false
    if (uri.host.isNullOrBlank() || uri.rawUserInfo != null || uri.rawQuery != null || uri.rawFragment != null) {
        return false
    }
    if (uri.rawAuthority.endsWith(":") || (uri.port != -1 && uri.port !in 1..65535)) return false
    val path = uri.rawPath.orEmpty()
    return path.isEmpty() || path.startsWith("/")
}

/** Encrypted, or plain http to the one host the user opted in. Anything else is refused. */
fun transportAllowed(url: String, cleartextHost: String?): Boolean {
    if (url.trim().startsWith("https://", ignoreCase = true)) return true
    val host = cleartextHostOf(url) ?: return false
    return host == cleartextHost
}
