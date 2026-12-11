package io.github.osilvfe.dsusideloader.installer.root

import android.app.Application
import android.util.Log
import io.github.osilvfe.dsusideloader.R
import io.github.osilvfe.dsusideloader.model.DSUInstallationSource
import io.github.osilvfe.dsusideloader.model.DsuTarget
import io.github.osilvfe.dsusideloader.model.ImagePartition
import io.github.osilvfe.dsusideloader.model.Type
import io.github.osilvfe.dsusideloader.preparation.InstallationStep
import io.github.osilvfe.dsusideloader.service.PrivilegedProvider
import java.io.BufferedInputStream
import java.io.InputStream
import java.net.URL
import java.util.zip.ZipInputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Updates an installed DSU: the images of the picked source replace the ones the installation
 * holds, and its data is kept.
 *
 * The work is done on a [DsuTarget], which is one set of backing images and nothing else: no slot
 * is needed to update an installation, and a device without slots has exactly one target. gsid
 * cannot run the update itself: its install session drops the whole directory, userdata
 * included. What it can do is recreate a single backing image of that target, which is what an
 * update needs per partition: the image is reallocated at the size of the new one (so an update
 * may grow or shrink a partition), the target's lp_metadata is rewritten for the new block ranges,
 * and every other image is carried over untouched. The content is then written into the new image.
 * The images the source no longer has are dropped afterwards, and the userdata image never is.
 */
class DsuUpdater(
    private val application: Application,
    private val target: DsuTarget,
    private val dsuInstallation: DSUInstallationSource,
    private val installationJob: Job,
    private val onInstallationStepUpdate: (InstallationStep) -> Unit,
    private val onInstallationProgressUpdate: (progress: Float, partition: String) -> Unit,
    private val onInstallationError: (error: InstallationStep, errorInfo: String) -> Unit,
    private val onInstallationSuccess: () -> Unit,
) {

    private val tag = this.javaClass.simpleName

    object Constants {
        /**
         * Binder transactions carry at most 1 MiB, and libbinder starts warning about every
         * transaction above 512 KiB. The warning is written by the service process, where it
         * floods the log buffer the app shows and drops the lines that belong to the update.
         */
        const val CHUNK_SIZE: Int = 1 shl 18
        const val PROGRESS_STEPS: Int = 100
    }

    /**
     * Entries of a package that an update has to leave alone. The userdata image above all: it is
     * what the update keeps, so a package that ships one does not overwrite it.
     */
    private val SKIPPED_PARTITIONS: List<String> = listOf(
        "userdata",
        "vbmeta",
        "boot",
        "dtbo",
        "super_empty",
        "system_other",
        "scratch",
    )

    private val service
        get() = PrivilegedProvider.getService()

    fun invoke() {
        onInstallationStepUpdate(InstallationStep.INSTALLING)
        CoroutineScope(Dispatchers.IO + installationJob).launch {
            try {
                update()
            } catch (t: Throwable) {
                if (installationJob.isCancelled) {
                    Log.w(tag, "Update of $target was cancelled", t)
                    return@launch
                }
                Log.e(tag, "Failed to update target $target", t)
                closeImages()
                onInstallationError(
                    InstallationStep.ERROR,
                    t.message ?: application.getString(R.string.unknown_error),
                )
            }
        }
    }

    private fun update() {
        // What the installation holds now decides what has to go afterwards; one gsid cannot list
        // is treated as holding nothing, which leaves its images alone.
        val installed = runCatching { service.getDsuImages(target.id) }.onFailure {
            Log.w(tag, "Cannot list the images of $target", it)
        }.getOrDefault(emptyList())
        val updated = linkedSetOf<String>()
        Log.i(tag, "Updating target $target, it holds ${installed.joinToString()}")

        val done = when (dsuInstallation.type) {
            Type.SINGLE_SYSTEM_IMAGE -> writePartition("system", dsuInstallation.fileSize, updated) {
                application.contentResolver.openInputStream(dsuInstallation.uri) ?: missingSource()
            }

            Type.MULTIPLE_IMAGES -> writePartitions(dsuInstallation.images, updated)

            Type.DSU_PACKAGE, Type.URL -> writeArchive(updated)

            Type.NONE -> false
        }
        if (!done) {
            closeImages()
            return
        }
        if (updated.none { it == SYSTEM_IMAGE }) {
            closeImages()
            onInstallationError(
                InstallationStep.ERROR,
                application.getString(R.string.error_update_no_system_image),
            )
            return
        }
        if (!dropStaleImages(installed, updated)) {
            closeImages()
            return
        }
        if (!syncPartitionNames()) {
            closeImages()
            onInstallationError(
                InstallationStep.ERROR,
                application.getString(R.string.error_update_partition_names_failed),
            )
            return
        }
        onInstallationProgressUpdate(1F, updated.last())
        Log.i(tag, "Target $target updated: ${updated.joinToString()}")
        onInstallationSuccess()
    }

    /**
     * Drops the images the installation no longer needs: the ones it has and this source does not.
     * The partitions of the source that are skipped are the ones that were never replaced, so an
     * installation that holds an image for them keeps it.
     */
    private fun dropStaleImages(installed: List<String>, updated: Set<String>): Boolean {
        val stale = installed.filter { it != USERDATA_IMAGE && it !in updated }
        for (image in stale) {
            val dropped = runCatching { service.deleteDsuImage(target.id, image) }
                .getOrDefault(false)
            if (!dropped) {
                Log.e(tag, "Failed to delete $image of target $target")
                onInstallationError(
                    InstallationStep.ERROR,
                    application.getString(R.string.error_update_delete_failed, image),
                )
                return false
            }
            Log.i(tag, "Deleted $image of target $target, this source has no such partition")
        }
        return true
    }

    /**
     * Points the list first-stage init reads at what the installation holds now: an image that is
     * gone
     * must not be named there any more, or the next boot mounts a device that is not there.
     */
    private fun syncPartitionNames(): Boolean {
        val synced = runCatching { service.syncDsuPartitionNames(target.id) }.getOrDefault(false)
        if (!synced) {
            Log.e(tag, "Failed to bring the partition names of $target up to date")
        }
        return synced
    }

    private fun writePartitions(images: List<ImagePartition>, updated: MutableSet<String>): Boolean {
        for (image in images) {
            if (!isUpdatable(image.partitionName)) {
                Log.d(tag, "Skipping ${image.partitionName}, an update does not touch it")
                continue
            }
            val written = writePartition(image.partitionName, image.fileSize, updated) {
                application.contentResolver.openInputStream(image.uri) ?: missingSource()
            }
            if (!written) {
                return false
            }
            if (installationJob.isCancelled) {
                return false
            }
        }
        return true
    }

    /**
     * Streams a DSU package, one image at a time: the archive is read in order, so an entry is
     * written into its image before the next one is read.
     */
    private fun writeArchive(updated: MutableSet<String>): Boolean {
        val raw = when (dsuInstallation.type) {
            Type.URL -> URL(dsuInstallation.uri.toString()).openStream()
            else -> application.contentResolver.openInputStream(dsuInstallation.uri)
                ?: missingSource()
        }
        val archive = ZipInputStream(BufferedInputStream(raw))
        while (true) {
            val entry = archive.nextEntry ?: break
            val fileName = entry.name.substringAfterLast('/')
            if (!fileName.endsWith(".img")) {
                continue
            }
            val partition = fileName.removeSuffix(".img")
            if (!isUpdatable(partition)) {
                Log.d(tag, "Skipping ${entry.name}, an update does not touch it")
                continue
            }
            Log.d(tag, "Writing $fileName into the ${imageName(partition)} image of $target")
            if (!writePartition(partition, entry.size, updated) { archive }) {
                return false
            }
            if (installationJob.isCancelled) {
                return false
            }
        }
        return true
    }

    /** Replaces one image of the installation with the content of [open]. */
    private fun writePartition(
        partition: String,
        declaredSize: Long,
        updated: MutableSet<String>,
        open: () -> InputStream,
    ): Boolean {
        val image = imageName(partition)
        val input = SparseInputStream(BufferedInputStream(open()))
        // The size has to be known before the image is created, and a sparse image only says so
        // in its own header.
        val size = input.unsparseSize.takeIf { it > 0 } ?: declaredSize
        if (size <= 0) {
            onInstallationError(
                InstallationStep.ERROR,
                application.getString(R.string.error_update_size_unknown),
            )
            return false
        }
        Log.i(tag, "Updating $image of $target, $size bytes")
        if (!createImage(image, size)) {
            return false
        }
        val written = writeImage(image, input, size)
        if (written < 0) {
            return false
        }
        if (!finishImage(image, written, size)) {
            return false
        }
        updated += image
        return true
    }

    private fun createImage(image: String, size: Long): Boolean {
        val created = runCatching { service.createDsuImage(target.id, image, size) }
            .getOrDefault(false)
        if (!created) {
            Log.e(tag, "Failed to create $image of target $target")
            onInstallationError(
                InstallationStep.ERROR,
                application.getString(R.string.error_update_image_failed),
            )
        }
        return created
    }

    /** Streams one image into the installation, one binder transaction per chunk. */
    private fun writeImage(image: String, input: InputStream, size: Long): Long {
        val buffer = ByteArray(Constants.CHUNK_SIZE)
        val step = (size / Constants.PROGRESS_STEPS).coerceAtLeast(1)
        var published = 0L
        var written = 0L
        while (written < size && !installationJob.isCancelled) {
            val read = input.read(buffer, 0, minOf(buffer.size.toLong(), size - written).toInt())
            if (read < 0) {
                break
            }
            val chunk = if (read == buffer.size) buffer else buffer.copyOf(read)
            val accepted = runCatching { service.writeDsuImage(target.id, image, chunk) }
                .getOrDefault(false)
            if (!accepted) {
                Log.e(tag, "Failed to write $image of target $target")
                onInstallationError(
                    InstallationStep.ERROR,
                    application.getString(R.string.error_update_image_failed),
                )
                return -1
            }
            written += read
            if (written - published >= step) {
                published = written
                onInstallationProgressUpdate(written.toFloat() / size, partitionOf(image))
            }
        }
        return if (installationJob.isCancelled) -1 else written
    }

    private fun finishImage(image: String, written: Long, size: Long): Boolean {
        if (written != size) {
            Log.w(tag, "$image of target $target holds $written of $size bytes")
            closeImage(image)
            onInstallationError(
                InstallationStep.ERROR,
                application.getString(R.string.error_update_size_mismatch, size, written),
            )
            return false
        }
        val finished = runCatching { service.finishDsuImage(target.id, image) }.getOrDefault(false)
        if (!finished) {
            Log.e(tag, "$image of target $target did not land in its own block ranges")
            onInstallationError(
                InstallationStep.ERROR,
                application.getString(R.string.error_update_image_failed),
            )
        }
        return finished
    }

    private fun closeImage(image: String) {
        runCatching { service.closeDsuImage(target.id, image) }
    }

    /**
     * Drops the writers of an update that failed: gsid keeps its mappings otherwise. The data
     * image is left alone - nothing of the update ever writes to it.
     */
    private fun closeImages() {
        val images = runCatching { service.getDsuImages(target.id) }.getOrDefault(emptyList())
        images.filter { it != USERDATA_IMAGE }.forEach { closeImage(it) }
    }

    private fun imageName(partition: String): String {
        val name = partition.trim().lowercase()
        return if (name.endsWith(GSI_SUFFIX)) name else name + GSI_SUFFIX
    }

    private fun partitionOf(image: String): String = image.removeSuffix(GSI_SUFFIX)

    private fun isUpdatable(partition: String): Boolean =
        partition.isNotEmpty() && partition !in SKIPPED_PARTITIONS

    private fun missingSource(): Nothing = throw IllegalStateException(
        application.getString(R.string.error_update_no_system_image),
    )

    private companion object {
        const val GSI_SUFFIX = "_gsi"
        const val SYSTEM_IMAGE = "system_gsi"
        const val USERDATA_IMAGE = "userdata_gsi"
    }
}
