package dev.tessera.app.data

import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Small choices that are not secret. */
class AppSettings(private val preferences: SharedPreferences) {
    private val _galleryUrl by lazy { MutableStateFlow(preferences.getString(GALLERY_URL, null) ?: TESSERA_GALLERY) }

    /** The `index.json` of the community gallery, or blank for none. */
    val galleryUrl: StateFlow<String> get() = _galleryUrl

    fun setGalleryUrl(url: String) {
        _galleryUrl.value = url.trim()
        preferences.edit().putString(GALLERY_URL, url.trim()).apply()
    }

    companion object {
        /** Made from the `gallery` folder of this project. */
        const val TESSERA_GALLERY = "https://raw.githubusercontent.com/utkarsh-exelegent/Tessera/main/gallery/index.json"
        private const val GALLERY_URL = "galleryUrl"
    }
}
