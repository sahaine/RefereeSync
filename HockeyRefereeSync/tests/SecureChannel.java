package uk.co.refereesync;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.spec.X509EncodedKeySpec;
import javax.crypto.*;
import javax.crypto.spec.*;

/** Ephemeral P-256, transcript authentication with a random 128-bit pairing secret,
 * directional AES-256-GCM keys. One monotonically numbered record per protocol packet. */
public final class SecureChannel {
    private static final int MAX=65537;
    private final DataInputStream in;
    private final DataOutputStream out;
    private final byte[] txKey,rxKey;
    private long tx=0,rx=0;
    private SecureChannel(DataInputStream i,DataOutputStream o,byte[] t,byte[] r){
        in=i;out=o;txKey=t;rxKey=r;
    }
    public static String newCode(SecureRandom random){
        byte[] b=new byte[16];random.nextBytes(b);
        StringBuilder s=new StringBuilder(32);for(byte v:b)s.append(String.format(java.util.Locale.US,"%02X",v&255));return s.toString();
    }
    private static byte[] secret(String code)throws IOException{
        if(code==null||!code.matches("[0-9A-Fa-f]{32}"))throw new IOException("Invalid pairing code");
        byte[] b=new byte[16];for(int j=0;j<16;j++)b[j]=(byte)Integer.parseInt(code.substring(j*2,j*2+2),16);return b;
    }
    private static byte[] mac(byte[] key,byte[] data)throws GeneralSecurityException{
        Mac m=Mac.getInstance("HmacSHA256");m.init(new SecretKeySpec(key,"HmacSHA256"));return m.doFinal(data);
    }
    private static byte[] cat(byte[]... parts)throws IOException{
        ByteArrayOutputStream b=new ByteArrayOutputStream();for(byte[] p:parts)b.write(p);return b.toByteArray();
    }
    private static byte[] label(String s){return s.getBytes(StandardCharsets.US_ASCII);}
    private static void put(DataOutputStream o,byte[] b)throws IOException{
        if(b.length>256)throw new IOException("Handshake size");o.writeShort(b.length);o.write(b);o.flush();
    }
    private static byte[] get(DataInputStream i,int max)throws IOException{
        int n=i.readUnsignedShort();if(n<1||n>max)throw new IOException("Handshake size");
        byte[] b=new byte[n];i.readFully(b);return b;
    }
    private static KeyPair pair(SecureRandom r)throws GeneralSecurityException{
        KeyPairGenerator g=KeyPairGenerator.getInstance("EC");g.initialize(new java.security.spec.ECGenParameterSpec("secp256r1"),r);return g.generateKeyPair();
    }
    private static byte[] hello(KeyPair p,SecureRandom r)throws IOException{
        byte[] n=new byte[32];r.nextBytes(n);return cat(n,p.getPublic().getEncoded());
    }
    private static byte[] shared(KeyPair p,byte[] peer)throws GeneralSecurityException,IOException{
        if(peer.length<33)throw new IOException("Invalid key");
        PublicKey k=KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(java.util.Arrays.copyOfRange(peer,32,peer.length)));
        if(!(k instanceof java.security.interfaces.ECPublicKey) ||
           ((java.security.interfaces.ECPublicKey)k).getParams().getCurve().getField().getFieldSize()!=256)
            throw new IOException("Invalid curve");
        KeyAgreement a=KeyAgreement.getInstance("ECDH");a.init(p.getPrivate());a.doPhase(k,true);return a.generateSecret();
    }
    private static SecureChannel finish(DataInputStream i,DataOutputStream o,byte[] key,KeyPair p,byte[] peer,byte[] transcript,boolean server)
            throws GeneralSecurityException,IOException{
        byte[] salt=mac(key,cat(label("RefereeSync-v6 salt"),transcript));
        byte[] prk=mac(salt,shared(p,peer));
        // HKDF-Expand, one SHA-256 block per directional key.
        byte[] c=mac(prk,cat(label("RefereeSync-v6 client key"),new byte[]{1}));
        byte[] s=mac(prk,cat(label("RefereeSync-v6 server key"),new byte[]{1}));
        return new SecureChannel(i,o,server?s:c,server?c:s);
    }
    public static SecureChannel server(DataInputStream i,DataOutputStream o,String code,SecureRandom r)throws IOException{
        try{
            byte[] key=secret(code);KeyPair p=pair(r);byte[] sh=hello(p,r);put(o,sh);
            byte[] ch=get(i,256),tag=get(i,32),tr=cat(label("RefereeSync-v6"),sh,ch);
            if(!MessageDigest.isEqual(tag,mac(key,cat(label("client"),tr))))throw new IOException("Pairing rejected");
            put(o,mac(key,cat(label("server"),tr)));
            return finish(i,o,key,p,ch,tr,true);
        }catch(GeneralSecurityException|IllegalArgumentException e){throw new IOException("Secure pairing failed",e);}
    }
    public static SecureChannel client(DataInputStream i,DataOutputStream o,String code,SecureRandom r)throws IOException{
        try{
            byte[] key=secret(code),sh=get(i,256);KeyPair p=pair(r);byte[] ch=hello(p,r),tr=cat(label("RefereeSync-v6"),sh,ch);
            put(o,ch);put(o,mac(key,cat(label("client"),tr)));
            if(!MessageDigest.isEqual(get(i,32),mac(key,cat(label("server"),tr))))throw new IOException("Pairing rejected");
            return finish(i,o,key,p,sh,tr,false);
        }catch(GeneralSecurityException|IllegalArgumentException e){throw new IOException("Secure pairing failed",e);}
    }
    private static byte[] crypt(int mode,byte[] key,long seq,byte[] data)throws GeneralSecurityException{
        byte[] nonce=ByteBuffer.allocate(12).putInt(0).putLong(seq).array();
        Cipher c=Cipher.getInstance("AES/GCM/NoPadding");
        c.init(mode,new SecretKeySpec(key,"AES"),new GCMParameterSpec(128,nonce));
        c.updateAAD(ByteBuffer.allocate(8).putLong(seq).array());return c.doFinal(data);
    }
    public synchronized int write(String frame)throws IOException{
        if(tx==Long.MAX_VALUE)throw new IOException("Key exhausted");
        byte[] packet=PacketCodec.encode(frame);
        try{
            byte[] sealed=crypt(Cipher.ENCRYPT_MODE,txKey,tx++,packet);
            out.writeInt(sealed.length);out.write(sealed);out.flush();return sealed.length+4;
        }catch(GeneralSecurityException e){throw new IOException("Encryption failed",e);}
    }
    public String read()throws IOException{
        if(rx==Long.MAX_VALUE)throw new IOException("Key exhausted");
        int n=in.readInt();if(n<18||n>MAX+16)throw new IOException("Encrypted record size");
        byte[] b=new byte[n];in.readFully(b);
        try{byte[] plain=crypt(Cipher.DECRYPT_MODE,rxKey,rx,b);rx++;return PacketCodec.decode(plain);}
        catch(GeneralSecurityException e){throw new IOException("Record authentication failed",e);}
    }
}
