package com.bt;

import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;

/** Thin AIDL proxy matching com.bt.bc03.BTService (com.bt.BTFeature) exact transaction IDs. */
public class BTFeatureProxy {
    private static final String DESCRIPTOR = "com.bt.BTFeature";

    private static final int TX_IS_BT_ON = 3;
    private static final int TX_DIAL = 13;
    private static final int TX_ANSWER = 14;
    private static final int TX_CANCEL = 15;
    private static final int TX_SEND_DTMF = 22;
    private static final int TX_GET_CONTACT_CB = 25;
    private static final int TX_GET_CALLLOG_CB = 26;
    private static final int TX_CHANGE_SOUND_CHANNEL = 28;
    private static final int TX_REG_PIM_CB = 33;
    private static final int TX_UNREG_PIM_CB = 34;
    private static final int TX_IS_CONNECT_HFP = 35;
    private static final int TX_GET_CONNECT_DEVICE = 38;
    private static final int TX_GET_CALL_STATE = 52;
    private static final int TX_SET_MUTE = 58;
    private static final int TX_LOAD_CONTACT_FROM_PHONE = 62;

    private final IBinder mRemote;

    public BTFeatureProxy(IBinder remote) {
        mRemote = remote;
    }

    public boolean isAlive() {
        return mRemote != null && mRemote.pingBinder();
    }

    public boolean isBlueToothPowerOn() throws RemoteException {
        return callBool(TX_IS_BT_ON);
    }

    public boolean isConnectHFP() throws RemoteException {
        return callBool(TX_IS_CONNECT_HFP);
    }

    public int getCallState() throws RemoteException {
        Parcel in = Parcel.obtain();
        Parcel out = Parcel.obtain();
        try {
            in.writeInterfaceToken(DESCRIPTOR);
            mRemote.transact(TX_GET_CALL_STATE, in, out, 0);
            out.readException();
            return out.readInt();
        } finally {
            out.recycle();
            in.recycle();
        }
    }

    public BTDevice getConnectDevice() throws RemoteException {
        Parcel in = Parcel.obtain();
        Parcel out = Parcel.obtain();
        try {
            in.writeInterfaceToken(DESCRIPTOR);
            mRemote.transact(TX_GET_CONNECT_DEVICE, in, out, 0);
            out.readException();
            return out.readInt() != 0 ? BTDevice.CREATOR.createFromParcel(out) : null;
        } finally {
            out.recycle();
            in.recycle();
        }
    }

    public boolean dial(String number) throws RemoteException {
        Parcel in = Parcel.obtain();
        Parcel out = Parcel.obtain();
        try {
            in.writeInterfaceToken(DESCRIPTOR);
            in.writeString(number);
            mRemote.transact(TX_DIAL, in, out, 0);
            out.readException();
            return out.readInt() != 0;
        } finally {
            out.recycle();
            in.recycle();
        }
    }

    public boolean answerCall() throws RemoteException {
        return callBool(TX_ANSWER);
    }

    public boolean cancelCall() throws RemoteException {
        return callBool(TX_CANCEL);
    }

    public int changeSoundChannel() throws RemoteException {
        Parcel in = Parcel.obtain();
        Parcel out = Parcel.obtain();
        try {
            in.writeInterfaceToken(DESCRIPTOR);
            mRemote.transact(TX_CHANGE_SOUND_CHANNEL, in, out, 0);
            out.readException();
            return out.readInt();
        } finally {
            out.recycle();
            in.recycle();
        }
    }

    public void setMute(boolean mute) throws RemoteException {
        Parcel in = Parcel.obtain();
        Parcel out = Parcel.obtain();
        try {
            in.writeInterfaceToken(DESCRIPTOR);
            in.writeInt(mute ? 1 : 0);
            mRemote.transact(TX_SET_MUTE, in, out, 0);
            out.readException();
        } finally {
            out.recycle();
            in.recycle();
        }
    }

    public boolean sendDTMF(char code) throws RemoteException {
        Parcel in = Parcel.obtain();
        Parcel out = Parcel.obtain();
        try {
            in.writeInterfaceToken(DESCRIPTOR);
            in.writeInt(code);
            mRemote.transact(TX_SEND_DTMF, in, out, 0);
            out.readException();
            return out.readInt() != 0;
        } finally {
            out.recycle();
            in.recycle();
        }
    }

    public void registPIMCallback(BTPIMCallback cb) throws RemoteException {
        Parcel in = Parcel.obtain();
        Parcel out = Parcel.obtain();
        try {
            in.writeInterfaceToken(DESCRIPTOR);
            in.writeStrongBinder(cb != null ? cb.asBinder() : null);
            mRemote.transact(TX_REG_PIM_CB, in, out, 0);
            out.readException();
        } finally {
            out.recycle();
            in.recycle();
        }
    }

    public void unregistPIMCallback(BTPIMCallback cb) throws RemoteException {
        Parcel in = Parcel.obtain();
        Parcel out = Parcel.obtain();
        try {
            in.writeInterfaceToken(DESCRIPTOR);
            in.writeStrongBinder(cb != null ? cb.asBinder() : null);
            mRemote.transact(TX_UNREG_PIM_CB, in, out, 0);
            out.readException();
        } finally {
            out.recycle();
            in.recycle();
        }
    }

    public boolean getContactCB() throws RemoteException {
        return callBool(TX_GET_CONTACT_CB);
    }

    public boolean getCallLogCB() throws RemoteException {
        return callBool(TX_GET_CALLLOG_CB);
    }

    public void loadContactFromPhone() throws RemoteException {
        Parcel in = Parcel.obtain();
        Parcel out = Parcel.obtain();
        try {
            in.writeInterfaceToken(DESCRIPTOR);
            mRemote.transact(TX_LOAD_CONTACT_FROM_PHONE, in, out, 0);
            out.readException();
        } finally {
            out.recycle();
            in.recycle();
        }
    }

    private boolean callBool(int tx) throws RemoteException {
        Parcel in = Parcel.obtain();
        Parcel out = Parcel.obtain();
        try {
            in.writeInterfaceToken(DESCRIPTOR);
            mRemote.transact(tx, in, out, 0);
            out.readException();
            return out.readInt() != 0;
        } finally {
            out.recycle();
            in.recycle();
        }
    }
}
