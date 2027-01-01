package tv.lobbycard

/** Categories remain visible while the user navigates within a section. */
internal enum class SettingsCategory(val title: String) {
    LIBRARY("Library"),
    APPEARANCE("Appearance"),
    ROTATION("Rotation"),
    CHANNELS("Channels"),
    SCREENSAVER("Screensaver"),
    MODE("Mode"),
    ACCOUNTS("Accounts"),
    GENERATE("Generate"),
    ABOUT("About")
}
