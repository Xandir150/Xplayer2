package com.teleteh.xplayer2.data.mediaserver

/** How the app names itself to a server. [deviceId] is made up once and kept. */
data class ClientIdentity(val deviceId: String, val device: String, val version: String) {
    companion object {
        const val PRODUCT = "XPlayer2"

        /** Fit for a header: plain ASCII, without what would end a quoted value. */
        fun header(text: String): String =
            text.filter { it in ' '..'~' && it != '"' && it != ',' && it != '\\' }.trim().take(64).ifEmpty { "Android" }
    }
}
