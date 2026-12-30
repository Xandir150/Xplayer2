package com.teleteh.xplayer2.util

import java.net.URI

// A share key can be in the path and even a CDN subdomain can be private. Emit only
// constants, including for malformed input. Never log the parser or HTTP exception message.
private val services = listOf(
    "ok.ru", "vk.com", "vk.ru", "vkvideo.ru", "youtube.com", "youtube-nocookie.com", "youtu.be",
    "cloud.mail.ru", "cloud-api.yandex.net", "disk.yandex.ru", "disk.yandex.com",
    "disk.yandex.kz", "disk.yandex.by", "disk.360.yandex.ru", "disk.360.yandex.com", "yadi.sk",
    "dropbox.com", "dropboxusercontent.com", "pcloud.com", "pcloud.link"
)

private fun serviceName(host: String?): String =
    services.firstOrNull { host == it || host?.endsWith(".$it") == true } ?: "unknown"

fun redactUrl(url: String?): String =
    serviceName(runCatching { url?.let { URI(it).host?.lowercase() } }.getOrNull())

fun redactUrl(uri: android.net.Uri?): String = serviceName(uri?.host?.lowercase())
