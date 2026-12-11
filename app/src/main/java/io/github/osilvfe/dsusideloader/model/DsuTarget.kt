package io.github.osilvfe.dsusideloader.model

/**
 * One installation of a DSU, addressed the way gsid's image service knows it.
 *
 * Updates replace the bare images of an installation and modifications will change them, and
 * neither needs to know about slots: the slot machinery exists to answer *which* installations
 * there are, which one boots next and which can be removed, while an operation on the images only
 * needs one installation that is already there. On a device without slots there is exactly one,
 * and it is still a target - gsid addresses it as [DsuSlots.DEFAULT].
 *
 * The id is a slot name on Android 12+ because that is how gsid names the directory the images
 * live in; nothing else of the slot concept leaks through it.
 */
@JvmInline
value class DsuTarget(val id: String) {

    override fun toString(): String = id

    companion object {
        /** The target [id] names, or null when it cannot name one. */
        fun of(id: String?): DsuTarget? =
            DsuSlots.normalize(id).ifEmpty { null }?.let(::DsuTarget)
    }
}
