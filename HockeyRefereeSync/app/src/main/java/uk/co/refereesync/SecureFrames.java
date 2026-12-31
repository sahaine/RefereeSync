package uk.co.refereesync;

import java.io.*;
import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** Authenticated, ordered application frames over any reliable byte stream.
 * Keys are fresh per handshake and directional. Never reuse a stream instance. */
final class SecureFrames implements Closeable {
    private final DataInputStream in;
    private final DataOutputStream out;
    private final byte[] tx,rx;
    private final Closeable socket;
    private final CompactFrames codec=new CompactFrames();
    private long sent,received;
    SecureFrames(InputStream in,OutputStream out,Closeable socket,byte[] tx,byte[] rx){
        this.in=new DataInputStream(in);this.out=new DataOutputStream(out);
        this.socket=socket;this.tx=tx;this.rx=rx;
    }
    private static byte[] crypt(int mode,byte[] key,long sequence,byte[] data)throws IOException{
        if(sequence<0)throw new IOException("Sequence exhausted");
        try{
            byte[] iv=ByteBuffer.allocate(12).putInt(0).putLong(sequence).array();
            Cipher c=Cipher.getInstance("AES/GCM/NoPadding");
            c.init(mode,new SecretKeySpec(key,"AES"),new GCMParameterSpec(128,iv));
            return c.doFinal(data);
        }catch(GeneralSecurityException e){throw new IOException("Frame authentication failed",e);}
    }
    synchronized int write(String frame)throws IOException{
        byte[] plain=codec.encode(frame);
        if(plain.length>65535)throw new IOException("Frame too large");
        byte[] encrypted=crypt(Cipher.ENCRYPT_MODE,tx,sent++,plain);
        out.writeInt(encrypted.length);out.write(encrypted);out.flush();
        return encrypted.length+4;
    }
    String read()throws IOException{
        int n=in.readInt();if(n<18||n>65551)throw new IOException("Invalid frame length");
        byte[] encrypted=new byte[n];in.readFully(encrypted);
        return codec.decode(crypt(Cipher.DECRYPT_MODE,rx,received++,encrypted));
    }
    public void close()throws IOException{socket.close();}
}
