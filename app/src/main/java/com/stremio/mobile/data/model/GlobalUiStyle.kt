package com.stremio.mobile.data.model

/** Values of the "Global UI Style" setting. */
object GlobalUiStyle {
    const val CLASSIC = "classic"
    const val MODERN = "modern"

    /** Made for a remote control: the only one on a television, optional on other devices. */
    const val TV = "tv"

    fun resolve(value: String?, isTelevision: Boolean): String = when {
        isTelevision -> TV
        value == MODERN || value == TV -> value
        else -> CLASSIC
    }

    fun options(isTelevision: Boolean): List<Pair<String, String>> {
        val tv = TV to "Android TV (remote control)"
        return if (isTelevision) listOf(tv) else listOf(CLASSIC to "Classic", MODERN to "Modern (Liquid Glass)", tv)
    }
}
