package com.passatb7.callersync;

import android.content.Context;
import com.passatb7.shared.SharedMqttClient;

public final class MqttLightClient extends SharedMqttClient {
    public MqttLightClient(Context ctx, String clientId, String subTopic, Listener listener) {
        super(ctx, clientId, subTopic, listener, "Pb7PhoneMqtt");
    }
}
