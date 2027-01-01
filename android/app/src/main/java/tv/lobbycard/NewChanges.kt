package tv.lobbycard

/** Unseen release changes that can show a blue dot until the matching screen is opened. */
internal object NewChanges {
    /** Bump only for new notes. Maintenance updates share the previous feature release's dots. */
    const val NOTES_VERSION = "2.0.0"

    /** Version that introduced artwork controls in Appearance. */
    const val APPEARANCE_VERSION = "1.4.0"

    const val PREFS_WHATS_NEW_SEEN = "whatsNewSeen"
    const val PREFS_APPEARANCE_SEEN = "appearanceSeen"
    const val PREFS_LIBRARY_SEEN = "librarySeen"
    const val PREFS_STORAGE_SEEN = "storageSeen"

    private val ARCHIVED_NOTES = mapOf(
        "1.2.1" to "1.2.1", "1.2.2" to "1.2.2",
        "1.3.0" to "1.3.0", "1.3.1" to "1.3.0",
        "1.4.0" to "1.4.0", "1.5.0" to "1.5.0", "1.6.0" to "1.6.0", "1.6.1" to "1.6.1",
        "1.7.0" to "1.7.0", "1.7.1" to "1.7.1", "1.7.2" to "1.7.2"
    )

    fun baseVersion(versionName: String = BuildConfig.VERSION_NAME) = versionName.substringBefore("-")

    fun notesVersion(versionName: String = BuildConfig.VERSION_NAME): String =
        ARCHIVED_NOTES[baseVersion(versionName)] ?: NOTES_VERSION

    fun unseenWhatsNew(seen: String?, versionName: String = BuildConfig.VERSION_NAME) =
        seen != notesVersion(versionName)

    fun appearanceHasNew(versionName: String = BuildConfig.VERSION_NAME) =
        notesVersion(versionName) in setOf("1.3.0", APPEARANCE_VERSION)

    fun unseenAppearance(seen: String?, versionName: String = BuildConfig.VERSION_NAME) =
        appearanceHasNew(versionName) && seen != notesVersion(versionName)

    fun unseenLibrary(seen: String?, versionName: String = BuildConfig.VERSION_NAME) =
        notesVersion(versionName) in setOf("1.6.1", "2.0.0") && seen != notesVersion(versionName)

    fun unseenStorage(seen: String?, versionName: String = BuildConfig.VERSION_NAME) =
        notesVersion(versionName) == "1.7.0" && seen != notesVersion(versionName)
}
