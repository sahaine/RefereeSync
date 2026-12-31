package uk.co.refereesync;
public final class ConnectionRouteTest {
    private static void check(boolean b){if(!b)throw new AssertionError();}
    public static void main(String[] args){
        check(ConnectionRoute.of(false,"Local network")==ConnectionRoute.NONE);
        check(ConnectionRoute.of(false,"Nearby radio")==ConnectionRoute.NONE);
        check(ConnectionRoute.of(true,"Local network")==ConnectionRoute.WIFI);
        check(ConnectionRoute.of(true,"Wi-Fi LAN")==ConnectionRoute.WIFI);
        check(ConnectionRoute.of(true,"Nearby radio")==ConnectionRoute.BLUETOOTH);
        check(ConnectionRoute.of(true,"Bluetooth")==ConnectionRoute.BLUETOOTH);
        check(ConnectionRoute.of(true,"Internet relay")==ConnectionRoute.INTERNET);
        check(ConnectionRoute.of(false,"Internet relay")==ConnectionRoute.NONE);
        check(ConnectionRoute.of(true,"Unknown")==ConnectionRoute.OTHER);
        System.out.println("PASS connection indicator route mapping");
    }
}
