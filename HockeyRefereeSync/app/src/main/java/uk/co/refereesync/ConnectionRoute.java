package uk.co.refereesync;

/** The live, authenticated match transport, not the phone's radio settings. */
enum ConnectionRoute {
    NONE, WIFI, BLUETOOTH, INTERNET, OTHER;
    static ConnectionRoute of(boolean connected, String transport) {
        if (!connected) return NONE;
        if ("Local network".equals(transport) || "Wi-Fi LAN".equals(transport)) return WIFI;
        if ("Nearby radio".equals(transport) || "Bluetooth".equals(transport)) return BLUETOOTH;
        if ("Internet relay".equals(transport)) return INTERNET;
        return OTHER;
    }
}
