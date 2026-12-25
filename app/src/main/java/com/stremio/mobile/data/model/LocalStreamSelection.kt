package com.stremio.mobile.data.model

data class LocalStreamSelection(
    val key: String,
    val addonTitle: String,
    val name: String,
    val description: String?,
    val quality: String?,
    val sourceId: String? = null,
) {
    /** [optionSourceId] says it best: the text of a source changes, for example with its seeds. */
    fun matches(option: StreamOption, optionSourceId: String?): Boolean {
        if (option.key == key) return true
        if (sourceId != null && sourceId == optionSourceId) return true
        return option.addonTitle == addonTitle &&
            option.name == name &&
            option.description == description &&
            option.quality == quality
    }
}
