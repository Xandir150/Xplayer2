package com.teleteh.xplayer2.player

/** Render modes use the existing Recent codes, which differ from the source layout codes. */
internal enum class StereoMode(val code: Int) {
    Off(0), Ou(1), Sbs(2);

    companion object {
        fun restoreManual(code: Int, auto: Boolean): StereoMode? =
            if (auto) null else entries.firstOrNull { it.code == code }

        /**
         * A missing size is still pending. An ordinary shape says little, since a half-width pair
         * has it too: [seen] is what the picture itself says ([StereoFrameDetector]), [named] what
         * the name says. Until one of them speaks the film is shown whole.
         */
        fun resolve(
            manual: StereoMode?, metadata: StereoMode?, shape: Int,
            seen: StereoMode? = null, named: StereoMode? = null,
        ): StereoMode? =
            manual ?: metadata.takeIf { it != Off } ?: seen ?: metadata ?: when (shape) {
                SourceLayoutRule.SBS -> Sbs
                SourceLayoutRule.OU -> Ou
                SourceLayoutRule.MONO -> named ?: Off
                else -> null
            }

        private val PAIR_NAME = Regex(
            "(?<![a-z0-9])(?:3d[ ._-]*)?(?:(?:h|half|f|full)[ ._-]*)?(sbs)(?![a-z])" +
                "|(?<![a-z0-9])(?:3d[ ._-]*(?:half|full)?|half|full)[ ._-]*(side[ ._-]by[ ._-]side)(?![a-z])" +
                "|(?<![a-z0-9])(?:3d[ ._-]*(?:h|half|f|full)?|(?:h|half|full)[ ._-]*)[ ._-]*(?:ou|tab|over[ ._-]*under|top[ ._-]*bottom)(?![a-z])",
            RegexOption.IGNORE_CASE
        )

        /** "Film.2017.3D.Half-OU.mkv" says it. A bare "ou", "tab" or "side by side" is only words. */
        fun fromName(name: String?): StereoMode? {
            val m = PAIR_NAME.find(name ?: return null) ?: return null
            return if (m.groupValues[1].isNotEmpty() || m.groupValues[2].isNotEmpty()) Sbs else Ou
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
