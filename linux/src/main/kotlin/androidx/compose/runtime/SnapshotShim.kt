package androidx.compose.runtime

/**
 * Stand-in for the one Compose call the shared LanguageText makes. On Android it redraws screens when the
 * language changes. The Linux app draws its screens in a web view, so a plain holder is enough.
 */
class PlainState<T>(var value: T)

fun <T> mutableStateOf(value: T): PlainState<T> = PlainState(value)
