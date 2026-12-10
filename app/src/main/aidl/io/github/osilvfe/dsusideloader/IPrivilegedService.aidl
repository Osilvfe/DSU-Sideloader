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

    // Logcat (runs as shell/root, avoiding the app side READ_LOGS consent dialog)
    void registerLogcatListener(ILogcatListener listener) = 5001;
    void startLogcat(String cmd) = 5002;
    void stopLogcat() = 5003;
    String runCommand(String cmd) = 5004;
}