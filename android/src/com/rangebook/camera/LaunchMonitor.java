package com.rangebook.camera;

import org.json.JSONObject;

/** Common interface for launch monitor transports (Square BLE, Garmin R10 BLE, Universal Open Connect Wi-Fi). */
interface LaunchMonitor {
    String DRIVER_SQUARE="square";
    String DRIVER_GARMIN_R10="garmin_r10";
    String DRIVER_OPEN_CONNECT="open_connect";

    String[] DRIVER_IDS={DRIVER_SQUARE,DRIVER_GARMIN_R10,DRIVER_OPEN_CONNECT};
    String[] DRIVER_LABELS={
        "Square Golf (Bluetooth)",
        "Garmin Approach R10 (Bluetooth)",
        "Universal Open Connect (Wi-Fi TCP :9210)"
    };

    static String label(String id){
        if(DRIVER_GARMIN_R10.equals(id))return "Garmin R10";
        if(DRIVER_OPEN_CONNECT.equals(id))return "Open Connect";
        return "Square";
    }

    static boolean needsBluetooth(String id){
        return !DRIVER_OPEN_CONNECT.equals(id);
    }

    interface Events {
        void bluetooth(String state,boolean connected);
        void shot(JSONObject data,int club,boolean left);
        void battery(int percent);
        void paired(String driver,String address,String name);
        int club();
        boolean left();
    }

    void start(String savedAddress);
    void stop(String reason);
    String driverId();
}
