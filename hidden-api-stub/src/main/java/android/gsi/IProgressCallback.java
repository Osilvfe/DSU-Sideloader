package android.gsi;

import android.os.IInterface;

public interface IProgressCallback extends IInterface {
    void onProgress(long current, long total);
}
