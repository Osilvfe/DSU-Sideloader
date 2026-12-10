package io.github.osilvfe.dsusideloader.model

/**
 * DSU slots. From Android 12 on every installation lives in its own directory
 * (/data/gsi/dsu/<slot>) and the system installer accepts the slot name as a string extra.
 *
 * gsid never validates the name it is asked to enable - a wrong name is happily written to
 * /metadata/gsi/dsu/active - so every value that reaches the installer goes through [sanitize].
 */
object DsuSlots {
    const val DEFAULT = "dsu"

    /** Directories gsid uses for OTA/remount installs plus its own bookkeeping entry. */
    private val RESERVED = setOf("ota", "remount", "null")

    private val VALID_NAME = Regex("^[A-Za-z0-9_-]{1,32}$")

    fun isValid(name: String?): Boolean {
        val candidate = name?.trim().orEmpty()
        return VALID_NAME.matches(candidate) && candidate !in RESERVED
    }

    /** The trimmed name when it is usable as a slot, an empty string otherwise. */
    fun normalize(name: String?): String {
        val candidate = name?.trim().orEmpty()
        return if (isValid(candidate)) candidate else ""
    }

    fun sanitize(name: String?): String = normalize(name).ifEmpty { DEFAULT }
}
