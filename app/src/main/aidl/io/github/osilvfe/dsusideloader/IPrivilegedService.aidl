package io.github.osilvfe.dsusideloader;

import android.gsi.GsiProgress;
import io.github.osilvfe.dsusideloader.ILogcatListener;
import android.os.storage.VolumeInfo;

interface IPrivilegedService {
    void exit() = 1;
    void destroy() = 16777114;
    void setDynProp() = 100;
    int getUid() = 1000;

    // Service lifetime
    void connect(IBinder token) = 101;

    // Activity Manager
    void startActivity(in Intent intent) = 1001;
    void forceStopPackage(String packageName) = 1003;

    // Package Manager
    void grantPermission(String permission) = 2001;

    // Grants a runtime permission and relaunches the app, because permissions that map to a
    // supplementary group (e.g. READ_LOGS) make the system kill the app process.
    int grantPermissionAndRestart(String permission) = 2003;

    // Result codes for grantPermissionAndRestart
    const int GRANT_RESULT_OK = 0;
    const int GRANT_RESULT_SECURITY_ERROR = 1;
    const int GRANT_RESULT_ERROR = 2;

    // Power Manager
    void reboot() = 2002;

    // Storage Manager
    List<VolumeInfo> getVolumes() = 3001;
    void unmount(String volId) = 3002;
    void mount(String volId) = 3003;

    // Dynamic System
    GsiProgress getInstallationProgress() = 4001;
    boolean abort() = 4002;
    boolean isInUse() = 4003;
    boolean isInstalled() = 4004;
    boolean isEnabled() = 4005;
    boolean remove() = 4006;
    boolean setEnable(boolean enable, boolean oneShot) = 4007;
    boolean finishInstallation() = 4008;
    boolean startInstallation(String dsuSlot) = 4009;
    int createPartition(@utf8InCpp String name, long size, boolean readOnly) = 4010;
    boolean closePartition() = 4011;
    boolean setAshmem(in ParcelFileDescriptor fd, long size) = 4012;
    boolean submitFromAshmem(long bytes) = 4013;
    long suggestScratchSize() = 4014;

    // DSU slots (Android 12+). getActiveDsuSlot() works for shell too, listing does not.
    String getActiveDsuSlot() = 4015;
    List<String> getInstalledDsuSlots() = 4016;
    boolean isDsuSlotSupported() = 4017;
    // gsid accepts shell here, DynamicSystemManager always uses its own active slot
    boolean setEnableSlot(boolean enable, boolean oneShot, String slot) = 4018;
    // Removes one slot by deleting its files; gsid's remove() only ever drops the active slot
    boolean removeDsuSlot(String slot) = 4019;
    // Update support: an installation is updated one image at a time. What is updated is a
    // target: the set of backing images gsid keeps for one installation, addressed by the id its
    // image service knows it by (a slot name on Android 12+, DsuSlots.DEFAULT otherwise). An image
    // is reallocated by creating its backing image again at the size of the new one, which makes
    // gsid reallocate it, rewrite the target's lp_metadata around it and leave the other images
    // (userdata above all) where they are. Requires root, as gsid only hands out an image service
    // to AID_ROOT.
    boolean createDsuImage(String target, String partition, long size) = 4020;
    // The image is written in chunks: what the boot reads are the block ranges gsid recorded for
    // it, which an app cannot reach, so the privileged side does the writing.
    boolean writeDsuImage(String target, String partition, in byte[] data) = 4021;
    // Flushes the image and verifies that it landed in the target's own block ranges. False leaves
    // the installation with an incomplete image.
    boolean finishDsuImage(String target, String partition) = 4022;
    // Drops the writer of an update that was cancelled.
    void closeDsuImage(String target, String partition) = 4023;
    // The images an installation holds, as lp partition names: system_gsi, userdata_gsi, ...
    List<String> getDsuImages(String target) = 4024;
    // Removes one image of an installation, for a partition the new source no longer has. The
    // userdata image cannot be removed this way: keeping it is what an update is for.
    boolean deleteDsuImage(String target, String partition) = 4025;
    // first-stage init reads /metadata/gsi/dsu/lp_names, splits it and points every fstab entry
    // that names one of those images at /dev/block/mapper/<name>. A name left behind after its
    // image was dropped makes the boot mount a device that is not there. The file is refreshed by
    // the system that boots from the installation, which is too late for the first boot after an
    // update, so the list is brought up to date here.
    boolean syncDsuPartitionNames(String target) = 4026;

    // Logcat (runs as shell/root, avoiding the app side READ_LOGS consent dialog)
    void registerLogcatListener(ILogcatListener listener) = 5001;
    void startLogcat(String cmd) = 5002;
    void stopLogcat() = 5003;
    String runCommand(String cmd) = 5004;
}