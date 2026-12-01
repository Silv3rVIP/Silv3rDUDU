package com.bt;

import android.os.Parcel;
import android.os.Parcelable;

public class BTDevice implements Parcelable {
    public static final Parcelable.Creator<BTDevice> CREATOR = new Parcelable.Creator<BTDevice>() {
        @Override
        public BTDevice createFromParcel(Parcel parcel) {
            return new BTDevice(parcel);
        }

        @Override
        public BTDevice[] newArray(int i) {
            return new BTDevice[i];
        }
    };

    private String mAddress;
    private String mName;
    private int mDeviceClass;
    private int mService;
    private boolean isPair;
    private int mPairRecordIndex;
    private String mObdPassword;
    private boolean isSinkDevice;
    private String mType;

    public BTDevice() {
    }

    protected BTDevice(Parcel parcel) {
        mAddress = parcel.readString();
        mName = parcel.readString();
        mDeviceClass = parcel.readInt();
        mService = parcel.readInt();
        isPair = parcel.readInt() != 0;
        mPairRecordIndex = parcel.readInt();
        mObdPassword = parcel.readString();
        isSinkDevice = parcel.readInt() != 0;
        mType = parcel.readString();
    }

    @Override
    public int describeContents() {
        return 0;
    }

    @Override
    public void writeToParcel(Parcel parcel, int flags) {
        parcel.writeString(mAddress);
        parcel.writeString(mName);
        parcel.writeInt(mDeviceClass);
        parcel.writeInt(mService);
        parcel.writeInt(isPair ? 1 : 0);
        parcel.writeInt(mPairRecordIndex);
        parcel.writeString(mObdPassword);
        parcel.writeInt(isSinkDevice ? 1 : 0);
        parcel.writeString(mType);
    }

    public String getAddress() { return mAddress; }
    public String getName() { return mName; }
    public boolean isPair() { return isPair; }
}
