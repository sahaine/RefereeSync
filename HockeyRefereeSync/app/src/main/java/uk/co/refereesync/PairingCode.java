package uk.co.refereesync;

import java.security.MessageDigest;
import java.nio.ByteBuffer;
import java.util.Locale;

/** Short authentication string, bound to the pinned TLS server and fresh
 * nonces from both endpoints. Never used as a password or encryption key. */
public final class PairingCode {
    private PairingCode(){}
    public static String derive(byte[] pin,byte[] client,byte[] server){
        if(pin.length!=16||client.length!=32||server.length!=32)throw new IllegalArgumentException();
        try{
            MessageDigest h=MessageDigest.getInstance("SHA-256");
            h.update("RefereeSync-pair-v1".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            h.update(pin);h.update(client);h.update(server);
            long n=ByteBuffer.wrap(h.digest()).getInt()&0xffffffffL;
            // Rejection sampling avoids modulo bias for a six-digit display.
            int counter=0;
            while(n>=4294000000L){
                h.update(pin);h.update(client);h.update(server);h.update((byte)++counter);
                n=ByteBuffer.wrap(h.digest()).getInt()&0xffffffffL;
            }
            return String.format(Locale.ROOT,"%06d",n%1000000);
        }catch(java.security.GeneralSecurityException e){throw new IllegalStateException(e);}
    }
}
