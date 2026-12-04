package com.bt;

import android.os.Binder;
import android.os.IBinder;
import android.os.IInterface;
import android.os.Parcel;
import android.os.RemoteException;

public interface BTPIMCallback extends IInterface {
    void onGetContact(String name, String number) throws RemoteException;
    void onGetCallLog(int type, String number, String name, String date) throws RemoteException;
    void onGetSMS(String sender, String body, int type) throws RemoteException;
    void onGetA2dpProgress(int pos, int total) throws RemoteException;
    void onGetA2dpCoverArt(int type, String path) throws RemoteException;

    abstract class Stub extends Binder implements BTPIMCallback {
        private static final String DESCRIPTOR = "com.bt.BTPIMCallback";

        public Stub() {
            attachInterface(this, DESCRIPTOR);
        }

        @Override
        public IBinder asBinder() {
            return this;
        }

        @Override
        public boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            switch (code) {
                case 1:
                    data.enforceInterface(DESCRIPTOR);
                    onGetContact(data.readString(), data.readString());
                    reply.writeNoException();
                    return true;
                case 2:
                    data.enforceInterface(DESCRIPTOR);
                    onGetCallLog(data.readInt(), data.readString(), data.readString(), data.readString());
                    reply.writeNoException();
                    return true;
                case 3:
                    data.enforceInterface(DESCRIPTOR);
                    onGetSMS(data.readString(), data.readString(), data.readInt());
                    reply.writeNoException();
                    return true;
                case 4:
                    data.enforceInterface(DESCRIPTOR);
                    onGetA2dpProgress(data.readInt(), data.readInt());
                    reply.writeNoException();
                    return true;
                case 5:
                    data.enforceInterface(DESCRIPTOR);
                    onGetA2dpCoverArt(data.readInt(), data.readString());
                    reply.writeNoException();
                    return true;
                case INTERFACE_TRANSACTION:
                    reply.writeString(DESCRIPTOR);
                    return true;
                default:
                    return super.onTransact(code, data, reply, flags);
            }
        }
    }
}
