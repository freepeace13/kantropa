package dev.kinbasco.karaoke.domain

/** Where the YouTube settings in use came from. A downloaded copy counts as saved after a restart. */
enum class SettingsSource(val label: String) { BUILT_IN("built-in"), SAVED("saved"), DOWNLOADED("downloaded") }
