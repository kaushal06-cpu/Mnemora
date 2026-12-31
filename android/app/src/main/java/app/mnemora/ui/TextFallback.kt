package app.mnemora.ui

/**
 * Build fix: MnemoraApp.kt (CaptureCheckCard) calls getOrDefault with a String? fallback,
 * which made the result String? and failed to compile inside Text().
 *
 * This always returns a non-null String. It can be removed once that call is changed to
 * getOrDefault(rawReport.orEmpty()).
 */
internal fun Result<String>.getOrDefault(defaultValue: String?): String =
    getOrNull() ?: defaultValue.orEmpty()
