package com.rommmobile.app.feature.main

/** One order for the bottom bar, rail and mapped shoulder buttons, even with no downloads. */
internal enum class Section {
    PLATFORMS, COLLECTIONS, LOCAL, SEARCH, DOWNLOADS, SETTINGS;

    val isUtility get() = this == DOWNLOADS || this == SETTINGS
}

/** The home entry holds a selection and a single return tab. Cycling never grows the back stack. */
internal data class HomeTabs(
    val section: Section = Section.PLATFORMS,
    private val returnTo: Section = Section.PLATFORMS,
) : java.io.Serializable {
    fun select(next: Section): HomeTabs = when {
        next == section -> this
        !next.isUtility -> HomeTabs(next)
        section.isUtility -> HomeTabs(next, returnTo)
        else -> HomeTabs(next, section)
    }

    fun next() = select(Section.entries[(section.ordinal + 1) % Section.entries.size])
    fun previous() = select(Section.entries[(section.ordinal + Section.entries.size - 1) % Section.entries.size])
    fun back() = HomeTabs(returnTo)
}
