package android.gsi;

import android.os.Parcel;
import android.os.Parcelable;

/**
 * Compile-time view of the parcelable gsid hands out in
 * IImageService.mapImageDevice(String, int, MappedImage). A mapped image carries nothing but the
 * path of the device-mapper device that was created for it.
 */
public class MappedImage implements Parcelable {

    public String path;

    public MappedImage() {
    }

    protected MappedImage(Parcel in) {
        readFromParcel(in);
    }

    public static final Creator<MappedImage> CREATOR = new Creator<MappedImage>() {
        @Override
        public MappedImage createFromParcel(Parcel in) {
            return new MappedImage(in);
        }

        @Override
        public MappedImage[] newArray(int size) {
            return new MappedImage[size];
        }
    };

    public void readFromParcel(Parcel in) {
        path = in.readString();
    }

    @Override
    public void writeToParcel(Parcel dest, int flags) {
        dest.writeString(path);
    }

    @Override
    public int describeContents() {
        return 0;
    }
}
