package com.passatb7.headunit;

import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.ServiceConnection;
import android.os.Binder;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.RemoteException;
import android.util.Log;

/**
 * Connects directly to CanAllInOne (com.nwd.can.service.CanService) via AIDL transaction codes
 * and NWD broadcasts to extract Passat B7 PQ46 CAN telemetry into CarTelemetry.
 */
public final class CanBusMonitor {
    private static final String TAG = "PassatB7Can";
    private static final String FEATURE_DESC = "com.nwd.can.sdk.outer.adil.ICanRemote4OuterFeature";
    private static final String CB_DESC = "com.nwd.can.sdk.outer.adil.ICanRemoteModelCallback";

    private static final int TX_ADD_AIR_CB = 9;
    private static final int TX_ADD_DOOR_CB = 11;
    private static final int TX_ADD_SWC_ANGLE_CB = 13;
    private static final int TX_ADD_RADAR_CB = 15;
    private static final int TX_ADD_CAR_INFO_CB = 17;
    private static final int TX_GET_AC_STATE = 37;

    private static final int CB_CAN_DATA = 1;
    private static final int CB_CAR_INFO = 2;
    private static final int CB_AMP_STATE = 3;
    private static final int CB_TPMS_INFO = 4;
    private static final int CB_AC_STATE = 5;

    public interface EventListener {
        void onAcStateUpdated();
        void onDoorStateUpdated();
        void onDoorBaselineClosed();
        void onGearStateUpdated();
    }

    private final Context ctx;
    private final CarTelemetry telemetry;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private volatile EventListener eventListener;
    private volatile IBinder canFeature;
    private volatile boolean bound = false;

    public void setEventListener(EventListener listener) {
        this.eventListener = listener;
    }

    private final Binder modelCallback = new Binder() {
        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            if (code >= FIRST_CALL_TRANSACTION && code <= LAST_CALL_TRANSACTION) {
                try {
                    data.enforceInterface(CB_DESC);
                    if (code == CB_CAR_INFO) {
                        if (data.readInt() != 0) parseCarInfoParcel(data);
                        if (reply != null) reply.writeNoException();
                        return true;
                    } else if (code == CB_AC_STATE) {
                        if (data.readInt() != 0) parseAcStateParcel(data);
                        if (reply != null) reply.writeNoException();
                        return true;
                    } else if (code == CB_CAN_DATA) {
                        byte[] raw = data.createByteArray();
                        parseRawCanData(raw);
                        if (reply != null) reply.writeNoException();
                        return true;
                    } else if (code == CB_AMP_STATE || code == CB_TPMS_INFO) {
                        if (reply != null) reply.writeNoException();
                        return true;
                    }
                } catch (Throwable t) {
                    Log.w(TAG, "CB parse err", t);
                }
            }
            return super.onTransact(code, data, reply, flags);
        }
    };

    private final ServiceConnection conn = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            canFeature = service;
            telemetry.canConnected = (service != null);
            registerCallback(TX_ADD_CAR_INFO_CB);
            registerCallback(TX_ADD_AIR_CB);
            registerCallback(TX_ADD_SWC_ANGLE_CB);
            registerCallback(TX_ADD_RADAR_CB);
            pollAcState();
            Log.i(TAG, "Connected to CanService AIDL");
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            canFeature = null;
            telemetry.canConnected = false;
            handler.postDelayed(new Runnable() {
                @Override public void run() { tryBind(); }
            }, 4000L);
        }
    };

    private final BroadcastReceiver canReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null) return;
            String act = intent.getAction();
            telemetry.canUpdateMs = System.currentTimeMillis();
            if ("com.nwd.action.ACTION_HAND_BREAK_STATE_CHANGE".equals(act)) {
                boolean hb = intent.getBooleanExtra("extra_hand_break_state", false);
                telemetry.canHandbrake = (byte) (hb ? 1 : 0);
            } else if ("com.nwd.can.action_show_car_door".equals(act)
                    || "com.nwd.can.action_show_car_door_4volkswagen".equals(act)) {
                int mask = 0;
                if (intent.getBooleanExtra("front_left", false)) mask |= 1;
                if (intent.getBooleanExtra("front_right", false)) mask |= 2;
                if (intent.getBooleanExtra("back_left", false)) mask |= 4;
                if (intent.getBooleanExtra("back_right", false)) mask |= 8;
                if (intent.getBooleanExtra("trunk", false) || intent.getBooleanExtra("back_door", false)) mask |= 16;
                if (intent.getBooleanExtra("front_cover", false)) mask |= 32;
                telemetry.doorMask = mask;
                dispatchDoorUpdated();
            }
        }
    };

    private void dispatchAcUpdated() {
        final EventListener l = eventListener;
        if (l == null) return;
        handler.post(new Runnable() {
            @Override public void run() { l.onAcStateUpdated(); }
        });
    }

    private void dispatchDoorUpdated() {
        final EventListener l = eventListener;
        if (l == null) return;
        handler.post(new Runnable() {
            @Override public void run() { l.onDoorStateUpdated(); }
        });
    }

    private void dispatchDoorBaselineClosed() {
        final EventListener l = eventListener;
        if (l == null) return;
        handler.post(new Runnable() {
            @Override public void run() { l.onDoorBaselineClosed(); }
        });
    }

    private void dispatchGearUpdated() {
        final EventListener l = eventListener;
        if (l == null) return;
        handler.post(new Runnable() {
            @Override public void run() { l.onGearStateUpdated(); }
        });
    }

    public CanBusMonitor(Context ctx, CarTelemetry telemetry) {
        this.ctx = ctx.getApplicationContext();
        this.telemetry = telemetry;
    }

    public void start() {
        try {
            IntentFilter f = new IntentFilter();
            f.addAction("com.nwd.action.ACTION_HAND_BREAK_STATE_CHANGE");
            f.addAction("com.nwd.can.action_show_car_door");
            f.addAction("com.nwd.can.action_show_car_door_4volkswagen");
            f.addAction("com.nwd.action.ACTION_MCU_STATE_CHANGE");
            ctx.registerReceiver(canReceiver, f);
        } catch (Throwable ignored) {}
        tryBind();
    }

    public void stop() {
        handler.removeCallbacksAndMessages(null);
        try { ctx.unregisterReceiver(canReceiver); } catch (Throwable ignored) {}
        if (bound) {
            try { ctx.unbindService(conn); } catch (Throwable ignored) {}
            bound = false;
        }
        canFeature = null;
        telemetry.canConnected = false;
    }

    private void tryBind() {
        try {
            Intent i = new Intent("com.nwd.can.service.impl.carcase.ACTION_CAN_SERVICE");
            i.setPackage("com.nwd.can.setting");
            bound = ctx.bindService(i, conn, Context.BIND_AUTO_CREATE);
            if (!bound) {
                handler.postDelayed(new Runnable() {
                    @Override public void run() { tryBind(); }
                }, 5000L);
            }
        } catch (Throwable t) {
            Log.w(TAG, "Bind CanService warn", t);
        }
    }

    private void registerCallback(int txCode) {
        IBinder f = canFeature;
        if (f == null) return;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(FEATURE_DESC);
            data.writeStrongBinder(modelCallback);
            f.transact(txCode, data, reply, 0);
            reply.readException();
        } catch (Throwable t) {
            Log.w(TAG, "registerCallback tx=" + txCode, t);
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    public void pollAcState() {
        IBinder f = canFeature;
        if (f == null) return;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(FEATURE_DESC);
            f.transact(TX_GET_AC_STATE, data, reply, 0);
            reply.readException();
            if (reply.readInt() != 0) parseAcStateParcel(reply);
        } catch (Throwable ignored) {
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    /** Exact 142-field Parcel layout from com.nwd.can.sdk.data.CarInfo */
    private void parseCarInfoParcel(Parcel p) {
        int mDrivingMile = p.readInt();
        p.readInt(); p.readInt(); p.readInt(); // mile1..3
        int mCanDriverMileage = p.readInt();
        p.readInt(); p.readInt(); // driver2..3
        p.readFloat(); p.readFloat(); p.readFloat(); // elecPow1..3
        p.readInt(); p.readInt(); p.readInt(); // elecDriver1..3
        float tripA = p.readFloat();
        p.readFloat(); // tripB
        int instSpeed = p.readInt();
        int eqSpeed = p.readInt();
        p.readInt(); p.readInt(); // eq2..3
        p.readByte(); // speedUnit
        p.readInt(); p.readInt(); p.readInt(); // driverTime1..3
        int rpm = p.readInt();
        float coolant = p.readFloat();
        float instOil = p.readFloat();
        float avgOil = p.readFloat();
        p.readFloat(); p.readFloat(); // avgOil2..3
        p.readByte(); // oilUnit
        float oilSurplus = p.readFloat();
        byte oilLow = p.readByte();
        float battVolt = p.readFloat();
        p.readFloat(); // mElectric
        byte battStatus = p.readByte();
        p.readInt(); // battCap
        byte belt = p.readByte();
        p.readByte(); // rightBelt
        byte handbrake = p.readByte();
        byte cleaningLiquid = p.readByte();
        int flLock = p.readInt();
        int frLock = p.readInt();
        int blLock = p.readInt();
        int brLock = p.readInt();
        int trunkLock = p.readInt();
        byte highbeam = p.readByte();
        byte dipped = p.readByte();
        for (int i = 0; i < 11; i++) p.readByte(); // fog/turn/hazard/lamps
        p.readByte(); // mComfurtableUnit
        p.readInt(); // comfurtableValue
        p.readByte(); // mComfurtableMax
        p.readByte(); // mCurrentMachineOil
        p.readByte(); // mMileageUnit
        p.readByte(); // mMachineOilCheckSign
        int oilCheckDay = p.readInt(); p.readByte(); int oilCheckMile = p.readInt(); p.readByte(); // oilCheck
        p.readByte(); p.readInt(); p.readByte(); p.readInt(); p.readByte(); // tireCheck
        p.readByte(); p.readByte(); int carCheckDay = p.readInt(); p.readByte(); int carCheckMile = p.readInt(); p.readByte(); // carCheck
        p.readByte(); // mTempUnit
        String strOutTemp = p.readString();
        String strWaterTemp = p.readString();
        p.readInt(); p.readInt(); // pm
        p.readByte(); // wiper
        byte accStatus = p.readByte();
        float waterTemp = p.readFloat();
        for (int i = 0; i < 5; i++) p.readFloat(); // tyrePulse*5
        p.readByte(); p.readByte(); p.readByte(); // key/road/tireStatus
        byte doorOpen = p.readByte();
        byte checkEngine = p.readByte();
        p.readByte(); // mTransmission
        byte airbag = p.readByte();
        p.readByte(); // mAirBag2
        p.readByte(); // mCoolantTempStatus
        byte epsStatus = p.readByte();
        byte espStatus = p.readByte();
        p.readByte(); // mParkingIndicator
        byte gear = p.readByte();
        byte absInd = -1;
        byte absFail = -1;
        byte brakeWarn = -1;
        try {
            for (int i = 0; i < 4; i++) p.readByte(); // powerLimit/ready/chargingCable/chargingInd
            absInd = p.readByte();
            for (int i = 0; i < 3; i++) p.readByte(); // driveMode/drivingMode/theme
            p.readFloat(); p.readFloat(); // chargingV/A
            for (int i = 0; i < 5; i++) p.readInt(); // chargingPwr/singleMile/recovery/remH/remM
            p.readByte(); p.readByte(); // battFail/battCoolant
            absFail = p.readByte();
            for (int i = 0; i < 14; i++) p.readByte(); // BUV..WaveLight
            p.readByte(); // mSystemWarning
            brakeWarn = p.readByte();
        } catch (Throwable ignored) {}

        telemetry.canConnected = true;
        telemetry.canUpdateMs = System.currentTimeMillis();
        if (mDrivingMile >= 0) telemetry.canTotalMileageKm = mDrivingMile;
        if (mCanDriverMileage >= 0) telemetry.canRangeKm = mCanDriverMileage;
        if (tripA >= 0f) telemetry.canTripAKm = tripA;
        if (eqSpeed >= 0 && eqSpeed < 350) telemetry.canEquallySpeed = eqSpeed;
        if (instSpeed >= 0 && instSpeed < 350) telemetry.canSpeedKmh = instSpeed;
        else if (eqSpeed >= 0 && eqSpeed < 350) telemetry.canSpeedKmh = eqSpeed;
        if (rpm >= 0 && rpm < 12000) telemetry.canRpm = rpm;
        if (coolant > -60f && coolant < 200f && coolant != 0f) telemetry.canCoolantC = coolant;
        else if (waterTemp > -60f && waterTemp < 200f && waterTemp != 0f) telemetry.canCoolantC = waterTemp;
        if (instOil >= 0f && instOil < 100f) telemetry.canInstantFuelL100 = instOil;
        if (avgOil >= 0f && avgOil < 100f) telemetry.canAvgFuelL100 = avgOil;
        if (oilSurplus >= 0f) telemetry.canFuelRemaining = oilSurplus;
        if (battVolt > 4f && battVolt < 25f) telemetry.canBatteryVolt = battVolt;
        telemetry.canSafetyBelt = belt;
        telemetry.canHandbrake = handbrake;
        if (strOutTemp != null && !strOutTemp.isEmpty()) telemetry.canOutTemp = strOutTemp.trim();
        telemetry.canAccOn = accStatus;
        telemetry.canDoorOpen = doorOpen;
        telemetry.canCheckEngine = checkEngine;
        telemetry.canOilLowWarning = oilLow;
        telemetry.canWasherLow = cleaningLiquid;
        telemetry.canBattWarn = battStatus;
        telemetry.canAirbagWarn = airbag;
        telemetry.canEpsWarn = epsStatus;
        telemetry.canEspWarn = espStatus;
        if (absInd >= 0 || absFail >= 0) telemetry.canAbsWarn = (byte) ((absInd == 1 || absFail == 1) ? 1 : 0);
        if (brakeWarn >= 0) telemetry.canBrakeWarn = brakeWarn;
        if (oilCheckMile >= 0) telemetry.canOilCheckMile = oilCheckMile;
        if (oilCheckDay >= 0) telemetry.canOilCheckDay = oilCheckDay;
        if (carCheckMile >= 0) telemetry.canCarCheckMile = carCheckMile;
        if (carCheckDay >= 0) telemetry.canCarCheckDay = carCheckDay;
        byte prevGear = telemetry.canGear;
        telemetry.canGear = gear;
        if (gear != prevGear) {
            dispatchGearUpdated();
        }
        telemetry.canHighBeam = highbeam != 0;
        telemetry.canLowBeam = dipped != 0;
        // Door flags from locks/open if provided
        if (doorOpen == 0) {
            if (telemetry.doorMask != 0) {
                telemetry.doorMask = 0;
                dispatchDoorUpdated();
            } else {
                dispatchDoorBaselineClosed();
            }
        }
    }

    /** Exact head field order from com.nwd.can.sdk.data.AirConditionState (verified fields only) */
    private void parseAcStateParcel(Parcel p) {
        boolean acSwitch = p.readByte() != 0;
        p.readByte(); p.readByte(); p.readByte(); // acMode, ptc, econ
        boolean auto = p.readByte() != 0;
        boolean frontDefog = p.readByte() != 0;
        boolean backDefog = p.readByte() != 0;
        boolean dual = p.readByte() != 0;
        p.readByte(); p.readByte(); p.readByte(); p.readByte(); p.readByte(); // insideOut..down (unverified)
        byte fan = p.readByte();
        int seatL = clampSeat(p.readByte());
        int seatR = clampSeat(p.readByte());
        float leftT = p.readFloat();
        float rightT = p.readFloat();
        telemetry.acOn = acSwitch;
        telemetry.acAuto = auto;
        telemetry.acFrontDefog = frontDefog;
        telemetry.acRearDefog = backDefog;
        telemetry.acDual = dual;
        telemetry.acFanLevel = fan;
        telemetry.acSeatHeatL = seatL;
        telemetry.acSeatHeatR = seatR;
        if (leftT > 5f && leftT < 45f) telemetry.acLeftTemp = leftT;
        if (rightT > 5f && rightT < 45f) telemetry.acRightTemp = rightT;
        telemetry.acUpdateMs = System.currentTimeMillis();
        dispatchAcUpdated();
    }

    private static int clampSeat(byte raw) {
        int v = raw & 0xFF;
        return (v >= 0 && v <= 3) ? v : 0;
    }

    /** Decodes NWD CAN raw packets: 0x04 = 8-zone PDC Radar levels, 0x06 = Steering Wheel Angle. */
    private void parseRawCanData(byte[] raw) {
        if (raw == null || raw.length < 2) return;
        if (raw[1] == 0x04 && raw.length >= 11) {
            telemetry.canRadarBl = raw[3];
            telemetry.canRadarBml = raw[4];
            telemetry.canRadarBmr = raw[5];
            telemetry.canRadarBr = raw[6];
            telemetry.canRadarFl = raw[7];
            telemetry.canRadarFml = raw[8];
            telemetry.canRadarFmr = raw[9];
            telemetry.canRadarFr = raw[10];
        } else if (raw[1] == 0x06 && raw.length >= 5) {
            int b4 = raw[4] & 0xFF;
            int lo = raw[3] & 0xFF;
            int mag = (b4 & 0x7F) * 256 + lo;
            int deg = ((b4 & 0x80) != 0) ? -mag : mag;
            if (deg >= -720 && deg <= 720) {
                telemetry.canSteerDeg = deg;
            }
        }
    }
}
