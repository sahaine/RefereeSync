package uk.co.refereesync;

import java.io.IOException;
import java.util.Locale;

/** Manual entry tolerates display wrapping and common separators, not missing digits. */
public final class PairingInput {
    private PairingInput(){}
    public static String[] validate(String address,String code)throws IOException{
        String ip=address==null?"":address.replaceAll("[\\s\\p{Z}\\u200B\\uFEFF]","");
        String key=code==null?"":code.replaceAll("[\\s\\p{Z}\\u200B\\uFEFF:-]","").toUpperCase(Locale.ROOT);
        try{LanAuth.parseIPv4(ip);}catch(IOException e){throw new IOException("Enter a valid host IPv4 address (for example 192.168.1.10).");}
        if(!key.matches("[0-9A-F]{64}"))throw new IOException("Pairing code must contain 64 hexadecimal characters; currently "+key.length()+".");
        return new String[]{ip,key};
    }
}
