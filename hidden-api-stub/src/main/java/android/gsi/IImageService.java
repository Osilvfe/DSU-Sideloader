package android.gsi;

import android.os.IInterface;

import java.util.List;

/**
 * Compile-time view of gsid's image service (system/gsid/aidl/android/gsi/IImageService.aidl).
 * Only the calls this app makes are declared; the runtime resolves the real interface.
 */
public interface IImageService extends IInterface {
    int CREATE_IMAGE_DEFAULT = 0x0;
    int CREATE_IMAGE_READONLY = 0x1;
    int CREATE_IMAGE_ZERO_FILL = 0x2;

    int IMAGE_OK = 0;
    int IMAGE_ERROR = 1;

    void createBackingImage(String name, long size, int flags, IProgressCallback onProgress);

    void deleteBackingImage(String name);

    void unmapImageDevice(String name);

    boolean backingImageExists(String name);

    boolean isImageMapped(String name);

    void mapImageDevice(String name, int timeoutMs, MappedImage out);

    String getMappedImageDevice(String name);

    List<String> getAllBackingImages();
}
