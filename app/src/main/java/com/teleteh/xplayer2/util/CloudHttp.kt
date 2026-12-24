package com.teleteh.xplayer2.util

import java.net.HttpURLConnection
import java.net.URL

/** Where the requests to the cloud services go out. A test answers them itself. */
internal object CloudHttp {
    @Volatile
    var open: (String) -> HttpURLConnection = { URL(it).openConnection() as HttpURLConnection }
}
