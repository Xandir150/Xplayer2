package com.teleteh.xplayer2.player

/** Render modes use the existing Recent codes, which differ from the source layout codes. */
internal enum class StereoMode(val code: Int) {
    Off(0), Ou(1), Sbs(2);

    companion object {
        fun restoreManual(code: Int, auto: Boolean): StereoMode? =
            if (auto) null else entries.firstOrNull { it.code == code }

        /** A missing size is still pending. The panel can only break a tie for an untagged frame. */
        fun resolve(manual: StereoMode?, metadata: StereoMode?, shape: Int, ultrawide: Boolean): StereoMode? =
            manual ?: metadata ?: when (shape) {
                SourceLayoutRule.SBS -> Sbs
                SourceLayoutRule.OU -> Ou
                SourceLayoutRule.MONO -> if (ultrawide) Sbs else Off
                else -> null
            }
    }
}

/** Each menu item is an absolute selection, independent of the previous mode or model status. */
internal enum class StereoChoice(val manual: StereoMode?, val depth: Boolean = false) {
    Auto(null), Flat(StereoMode.Off), Sbs(StereoMode.Sbs), Ou(StereoMode.Ou),
    Convert(StereoMode.Off, depth = true);

    companion object {
        fun current(manual: StereoMode?, depth: Boolean): StereoChoice =
            if (depth) Convert else entries.first { !it.depth && it.manual == manual }
    }
}
