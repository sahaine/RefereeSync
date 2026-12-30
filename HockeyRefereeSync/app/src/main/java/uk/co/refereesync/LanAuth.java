package uk.co.refereesync;

import java.io.*;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** Shared by Android and the real TCP loopback test. Authenticates, but does not encrypt. */
public final class LanAuth {
    private LanAuth(){}
    private static String mac(String secret,String challenge,String side)throws IOException{
        try{
            if(!secret.matches("[0-9]{8}"))throw new IOException("Invalid pairing code");
            Mac m=Mac.getInstance("HmacSHA256");
            m.init(new SecretKeySpec(secret.getBytes(StandardCharsets.US_ASCII),"HmacSHA256"));
            return Base64.getEncoder().encodeToString(m.doFinal((side+":"+challenge).getBytes(StandardCharsets.US_ASCII)));
        }catch(GeneralSecurityException ex){throw new IOException("HMAC unavailable",ex);}
    }
    private static boolean same(String a,String b){
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.US_ASCII),b.getBytes(StandardCharsets.US_ASCII));
    }
    public static void server(DataInputStream in,DataOutputStream out,String secret,SecureRandom random)throws IOException{
        byte[] nonce=new byte[32];random.nextBytes(nonce);
        String challenge=Base64.getEncoder().encodeToString(nonce);
        out.writeUTF(challenge);out.flush();
        String reply=in.readUTF();
        if(!same(mac(secret,challenge,"client"),reply))throw new IOException("Pairing rejected");
        out.writeUTF(mac(secret,challenge,"server"));out.flush();
    }
    public static void client(DataInputStream in,DataOutputStream out,String secret)throws IOException{
        String challenge=in.readUTF();
        if(challenge.length()!=44)throw new IOException("Invalid challenge");
        out.writeUTF(mac(secret,challenge,"client"));out.flush();
        if(!same(mac(secret,challenge,"server"),in.readUTF()))throw new IOException("Pairing rejected");
    }
    public static byte[] parseIPv4(String s)throws IOException{
        String[] p=s.trim().split("\\.",-1);if(p.length!=4)throw new IOException("Invalid IPv4");
        byte[] b=new byte[4];
        for(int i=0;i<4;i++){
            if(!p[i].matches("[0-9]{1,3}"))throw new IOException("Invalid IPv4");
            int n=Integer.parseInt(p[i]);if(n>255)throw new IOException("Invalid IPv4");b[i]=(byte)n;
        }return b;
    }
}
