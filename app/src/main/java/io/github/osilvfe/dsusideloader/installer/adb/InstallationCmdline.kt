package io.github.osilvfe.dsusideloader.installer.adb

import io.github.osilvfe.dsusideloader.model.DSUConstants

class InstallationCmdline(
    private val parameters: Triple<Long, String, Long>,
) {

    fun getCmd(): String {
        return "am start-activity " +
            "-n com.android.dynsystem/com.android.dynsystem.VerificationActivity " +
            "-a android.os.image.action.START_INSTALL " +
            "" + genInstallationArguments()
    }

    private fun genInstallationArguments(): String {
        val userdataSize = parameters.first
        val gsiFileAbsolutePath = parameters.second
        val imageFileSize = parameters.third

        var arguments = ""

        arguments += addArgument("-d", quote(gsiFileAbsolutePath))
        arguments += addArgument("--el", "KEY_USERDATA_SIZE", userdataSize)
        if (imageFileSize != DSUConstants.DEFAULT_IMAGE_SIZE) {
            arguments += addArgument("--el", "KEY_SYSTEM_SIZE", imageFileSize)
        }

        return arguments.trim()
    }

    private fun quote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    private fun addArgument(argument: String, property: String, value: Any?): String {
        return "$argument $property $value "
    }

    private fun addArgument(argument: String, value: Any?): String {
        return "$argument $value "
    }
}
