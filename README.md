# DSU Sideloader

**English** | [简体中文](README.zh-CN.md)

A simple app made to help users easily install GSIs via DSU's Android feature.
<div>
<img src="https://raw.githubusercontent.com/osilvfe/dsu-sideloader/master/other/preview_1.png" alt="preview" width="200"/>  
<img src="https://raw.githubusercontent.com/osilvfe/dsu-sideloader/master/other/preview_2.png" alt="preview" width="200"/>  
<img src="https://raw.githubusercontent.com/osilvfe/dsu-sideloader/master/other/preview_3.png" alt="preview" width="200"/>  
</div>

> **Fork note** — this is the fork maintained by [Osilvfe](https://github.com/osilvfe). The app was originally written by [VegaBobo](https://github.com/VegaBobo), all credit for the original work goes to him.

## Features

- Material 3 Expressive UI, with predictive back and shared axis transitions
- Multiple DSU slots: keep more than one installation around and pick which one boots (Android 12 or higher)
- In-place update: replace the images of an installation while keeping its `/data`, resizing partitions if needed
- Discard, update and reboot an installation straight from the app, no notification needed
- Operation modes from plain ADB up to a privileged system install (see [Operation modes](#operation-modes))

## Requirements
- Android 10 or higher
- Unlocked Bootloader
- Device with Dynamic Partitions
- A GSI you want to use!

Community GSIs: https://github.com/phhusson/treble_experimentations/wiki/Generic-System-Image-%28GSI%29-list

Google GSIs: https://developer.android.com/topic/generic-system-image/releases

**Remember to use GSIs compatible with your architecture and VNDK implementation.**

## Downloads

Download the latest APK from the [Releases Section](https://github.com/osilvfe/dsu-sideloader/releases/latest).
For testing builds, you can check the artifacts in the [Actions](https://github.com/osilvfe/dsu-sideloader/actions) tab.

## How to use?
1. Install app
2. When opening for the first time, you need to give read/write permission to a folder, create a new folder and allow access  
   *this folder will be used to store temporary files, like extracted GSIs from compressed files*
3. Select a GSI to install  
   *accepted formats are: gz, xz, img and zip (only DSU packages)*
4. You can customize installation as you want  
   *like changing userdata size for dynamic system*  
   *changing gsi file size is not recommended (let the app do it automatically)*
5. Tap on "Install"
6. Wait until it finishes! (it may take some time)
7. Once it finishes, next step may vary:
	- If built-in installer is enabled, no extra step is required.
	- When built-in installer is disabled, on rooted/system/shizuku operation mode, DSU screen will appear, prompting you to confirm installation, after that, check your notifications, DSU should start installing GSI.
	- On ADB operation mode, you will be prompted to run a command in adb, once you run, DSU screen will appear asking you to confirm installation, after that, DSU should start installing GSI.
8. Once dynamic system is ready, you can boot it through notifications, or, if operation mode is supported, directly from our app.
9. While an installation is present, the Installation card offers **Discard**, **Update** and **Reboot into DSU**. Update replaces the images and keeps your data (see [Slots and updates](#slots-and-updates)).

For more usage information, you can check [Operation modes](#operation-modes)

## Slots and updates

Both need **privileged root** and the built-in installer (see [Operation modes](#operation-modes)).

### Slots

A device can hold more than one DSU installation, `alpha` and `dsu` being the usual slot names. The **DSU slot** card lists the slots that are installed, the chips pick where the next installation goes, and **New slot** asks for a name and creates a target for it. Slots need Android 12 or higher: older releases cannot start an installation in a slot other than the default one.

### Updates

**Update** takes a package you pick and writes its images over the ones of the installation, keeping the image that holds your data. Every other image is reallocated at the size of the new one, so an update may grow or shrink a partition, and the metadata describing the block ranges is rewritten for them. Partitions the package no longer ships are dropped afterwards; the userdata image never is.

## Operation modes

DSU Sideloader supports multiple operation modes. They define what the app is allowed to do; the mode is detected automatically and cannot be changed inside the app, it follows what the root manager and the Sui/Shizuku manager hand to us. The most capable mode that is available is picked automatically (the list below is ordered by priority, the more features a mode allows, the higher it sits).

Some features need **privileged root**: native root, or a Sui/Shizuku grant backed by a root shell. A plain shell grant is enough to install, and to remove or reboot an installation through gsid, but not for the built-in installer, for DSU slots, or for updates.

Which permissions the app ends up with is decided in your root manager or in Sui/Shizuku, not here: granting root there is what turns a shell-backed mode into a root-backed one.

1. ADB: Default operation mode when other modes aren't available
- Only prepare selected image to be installed via DSU system-app
- Requires adb command to start installation (which will invoke DSU system-app to install the prepared file)
2. Shizuku: When running app with Shizuku (Obtained when Shizuku permission is granted)
- Same as ADB, however, it does not require to run any adb command
- Support tracking installation progress ¹ ² ³
- Support installation diagnostics (if a common error is detected, it may give you useful information) ¹ ³
- When the grant behind Sui/Shizuku is a root shell, the app is upgraded to Root mode.
3. Root: When running app with root permissions (Obtained when user grant root permission)
- All features available in Shizuku, however, it does not require any special permissions
- DynamicSystem API features (check if DSU is installed, reboot to DSU, discard..., everything directly from the app)
- Support built-in DSU installer ⁴ ⁵
- Multiple DSU slots, on Android 12 or higher
- Update an installation in place, keeping its userdata
4. System mode: When running as system-app (Obtained by installing our Magisk module)
- All features available in Shizuku
- Fixes for some common gsi/dsu-related SELinux denials
- Custom gsid binary (can fix some installation errors in some devices ⁵ ⁶
5. System/Root mode: When running as system-app with granted root permission (Obtained by installing our Magisk module and granting root permission)
- All features available in root and system operation mode

¹ Requires READ_LOGS permission.
<br>
² Partial support on Android 10 and 11.
<br>
³ Android 13 requires "One-time log access".
<br>
⁴ Feature not supported on Android 10.
<br>
⁵ Experimental feature, built-in installer code is [here](https://github.com/osilvfe/dsu-sideloader/blob/master/app/src/main/java/io/github/osilvfe/dsusideloader/installer/root/DSUInstaller.kt).
<br>
⁶ Module including custom gsid binary is optional, changes made to AOSP gsid binary can be found [here](https://github.com/osilvfe/dsu-sideloader/tree/master/magisk-module/src/main/resources/aosp_patches).

#### Recommendations

- For non-rooted devices, Shizuku is a pretty nice operation mode, it supports most features with no hassle, however, you need to install and set up [Shizuku](https://play.google.com/store/apps/details?id=moe.shizuku.privileged.api) on your device.
- For rooted devices, Root operation mode is more than ok for most people.
- If you're having issues with DSU feature, go with System/Root.
- Rooted devices via Magisk, should be running Magisk v24 or higher, older versions may break DSU feature.
- We highly recommend using this app with Stock ROM, some Custom ROM builds may also work fine.

## Common questions

1. DSU installation finishes with no errors, but device doesn't boot into installed DSU, what should i do?
- It is likely that AVB is preventing device from booting installed images, try flashing disabled vbmeta, check [this](https://developer.android.com/topic/generic-system-image#flash-gsi) for more info.
2. Why is it not possible to set a high userdata value?
- The more storage you have free, the more you can use to be your userdata, some Android versions limit the maximum allowed for allocation (this limitation is 40%, and is not our app limitation, it is a thing from Android itself, you can use our custom gsid binary, which reduces this limitation to 20%, is possible to eliminate it, but no clue if there is some implications, so, i just decided to decrease it).
3. Why "Unmount SD" option exists?
- If available, DSU prioritizes allocation on the sdcard, but allocating on the sdcard is not supported in some cases (it may depend on the filesystem present on the SD card, and on whether the OS itself allows it), and since allocating on the SD may cause installation errors on some devices, that option is here to enforce allocation in device storage.
4. Why built-in installer requires root?
- Because it uses Android's internal DynamicSystem API, which requires "MANAGE_DYNAMIC_SYSTEM", which is a signature protection level, the convenient way to circumvent it, is by using root. shell (2000) has "INSTALL_DYNAMIC_SYSTEM", which is able to call DSU system-app (this one has "MANAGE_DYNAMIC_SYSTEM") to install images.
5. How about updates?
- Our app comes with an updater, you can check updates in the "About" section.
6. Other question? problem?
- Feel free to open an issue; for troubleshooting, don't forget to send logs (logs can be obtained during the installation phase, directly in the app, when the operation mode supports installation diagnostics).

## About DSU
DSU (Dynamic System Updates) is a feature introduced on Android 10 that lets developers boot GSIs without touching the current system partition; it does so by creating new partitions to hold a GSI and a separate userdata, and booting on them when desired.

Unfortunately, DSU depends on Dynamic Partitions (your device needs to support them, otherwise it won't work), and most GSIs require an unlocked bootloader to boot properly (since only OEM-signed GSIs are allowed to boot on a locked bootloader).

GSIs can be installed via DSU without root access, using ADB, running some commands, you can read more about installation process here: https://developer.android.com/topic/dsu

Once the installation finishes, Android creates a persistent notification allowing you to boot into "Dynamic System" (GSI installed via DSU), and you can boot into installed GSI, without touching your system partition, or breaking the "real userdata" partition.

After booting Dynamic System, you can try and test whatever you want, when you need to switch back to device's original system image, everything you need to do, is just, a simple reboot!

When doing a long test, which may require lots of reboots, this can be a pain; however, it is possible to enable "sticky mode", that enforces dynamic system, instead of device's original system image, once tests are done, you can disable sticky mode and return to original system image.

That is basically a quick explanation of DSU, an amazing feature, like a "dual-boot" solution: limited, however, very safe (since no read-only partition will be modified, and if the GSI does not boot, a simple reboot will return you to the original device's system image).

You can read more about DSU here: https://source.android.com/devices/tech/ota/dynamic-system-updates

## How to enable Sticky Mode?

Reboot to Dynamic System, and:
- use this command in adb: `adb shell gsi_tool enable`
- or from local adb shell:  `gsi_tool enable`
- or from local rooted shell (eg. Termux on rooted GSI):  `su -c 'gsi_tool enable'`

When sticky mode is enabled, device will always boot into dynamic system, instead of device's original system image.

To disable, use the same command, instead of `enable` , use `disable`

## Other

App icon made by [WSTxda](https://github.com/WSTxda)  
Maintained by [Osilvfe](https://github.com/osilvfe), original app by [VegaBobo](https://github.com/VegaBobo)

Translations are welcome: add or fix a locale under `app/src/main/res/values-*/strings.xml` and open a pull request.
