package uk.co.refereesync;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.spec.*;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.util.Arrays;

/** Common authenticated pairing and resume protocol for all nearby transports.
 * Initial pairing requires both operators to compare a short authentication
 * string. Resume proves possession of the in-memory pairing secret. */
final class LinkHandshake {
    private static final int MAGIC=0x52534631;
    private static final SecureRandom RANDOM=new SecureRandom();
    static final class Result {
        final SecureFrames frames;final byte[] token,id;
        Result(SecureFrames f,byte[] t,byte[] i){frames=f;token=t;id=i;}
    }
    private static byte[] random(int n){byte[] b=new byte[n];RANDOM.nextBytes(b);return b;}
    static byte[] newId(){return random(16);}
    private static byte[] hash(byte[]... parts)throws IOException{
        try{MessageDigest h=MessageDigest.getInstance("SHA-256");for(byte[] p:parts)h.update(p);return h.digest();}
        catch(GeneralSecurityException e){throw new IOException(e);}
    }
    private static byte[] mac(byte[] key,String label,byte[]... parts)throws IOException{
        try{
            Mac h=Mac.getInstance("HmacSHA256");h.init(new SecretKeySpec(key,"HmacSHA256"));
            h.update(label.getBytes(StandardCharsets.US_ASCII));h.update((byte)0);
            for(byte[] p:parts)h.update(p);return h.doFinal();
        }catch(GeneralSecurityException e){throw new IOException(e);}
    }
    private static KeyPair keys()throws IOException{
        try{
            KeyPairGenerator g=KeyPairGenerator.getInstance("EC");
            g.initialize(new ECGenParameterSpec("secp256r1"),RANDOM);return g.generateKeyPair();
        }catch(GeneralSecurityException e){throw new IOException(e);}
    }
    private static byte[] shared(KeyPair local,byte[] remote)throws IOException{
        try{
            PublicKey k=KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(remote));
            if(!(k instanceof java.security.interfaces.ECPublicKey)||
               !((java.security.interfaces.ECPublicKey)k).getParams().getOrder().equals(
                 ((java.security.interfaces.ECPublicKey)local.getPublic()).getParams().getOrder()))
                throw new GeneralSecurityException("Invalid curve");
            KeyAgreement a=KeyAgreement.getInstance("ECDH");a.init(local.getPrivate());a.doPhase(k,true);return a.generateSecret();
        }catch(GeneralSecurityException|RuntimeException e){throw new IOException("Invalid key",e);}
    }
    private static void put(DataOutputStream o,byte[] b)throws IOException{o.writeShort(b.length);o.write(b);}
    private static byte[] get(DataInputStream i,int max)throws IOException{
        int n=i.readUnsignedShort();if(n<1||n>max)throw new IOException("Invalid key length");
        byte[] b=new byte[n];i.readFully(b);return b;
    }
    private static byte[] fixed(DataInputStream i,int n)throws IOException{byte[] b=new byte[n];i.readFully(b);return b;}
    private static void equal(byte[] a,byte[] b)throws IOException{
        if(!MessageDigest.isEqual(a,b))throw new IOException("Authentication failed");
    }
    private static byte[] transcript(byte[] id,byte[] commit,byte[] guest,byte[] gn,byte[] host,byte[] hn)throws IOException{
        return hash(id,commit,guest,gn,host,hn);
    }
    private static Result finish(InputStream rawIn,OutputStream rawOut,Closeable socket,
            boolean host,byte[] id,byte[] previous,byte[] secret,byte[] transcript)throws IOException{
        byte[] master=mac(secret,"RefereeSync master v1",transcript);
        byte[] token=previous==null?mac(master,"resume"):previous.clone();
        byte[] h=mac(master,"host traffic"),g=mac(master,"guest traffic");
        return new Result(new SecureFrames(rawIn,rawOut,socket,host?h:g,host?g:h),token,id.clone());
    }
    static Result host(InputStream rawIn,OutputStream rawOut,Closeable socket,byte[] id,
            byte[] previous,PairingGate gate,Runnable changed)throws IOException{
        DataInputStream in=new DataInputStream(rawIn);DataOutputStream out=new DataOutputStream(rawOut);
        KeyPair k=keys();byte[] pub=k.getPublic().getEncoded(),hn=random(32),commit=hash(pub,hn);
        out.writeInt(MAGIC);out.write(id);out.write(commit);out.flush();
        int mode=in.readUnsignedByte();
        if(mode!=(previous==null?0:1))throw new IOException("Pairing mode rejected");
        byte[] gp=get(in,256),gn=fixed(in,32);
        if(previous!=null)equal(fixed(in,32),mac(previous,"guest resume",id,commit,gp,gn));
        byte[] tr=transcript(id,commit,gp,gn,pub,hn);
        byte[] secret=shared(k,gp);
        out.writeShort(pub.length);out.write(pub);out.write(hn);
        if(previous!=null)out.write(mac(previous,"host resume",tr));
        out.flush();
        if(previous==null){
            byte[] sas=mac(secret,"compare",tr);
            String code=PairingCode.derive(Arrays.copyOf(sas,16),gn,hn);
            boolean yes=gate.await(code,changed);
            int peer=in.readUnsignedByte();out.writeByte(yes&&peer==1?1:0);out.flush();
            if(!yes||peer!=1)throw new IOException("Link declined");
        }
        return finish(rawIn,rawOut,socket,true,id,previous,secret,tr);
    }
    static Result guest(InputStream rawIn,OutputStream rawOut,Closeable socket,byte[] expected,
            byte[] previous,PairingGate gate,Runnable changed)throws IOException{
        DataInputStream in=new DataInputStream(rawIn);DataOutputStream out=new DataOutputStream(rawOut);
        if(in.readInt()!=MAGIC)throw new IOException("Unsupported link");
        byte[] id=fixed(in,16),commit=fixed(in,32);
        if(expected!=null)equal(id,expected);
        KeyPair k=keys();byte[] pub=k.getPublic().getEncoded(),gn=random(32);
        out.writeByte(previous==null?0:1);put(out,pub);out.write(gn);
        if(previous!=null)out.write(mac(previous,"guest resume",id,commit,pub,gn));
        out.flush();
        byte[] hp=get(in,256),hn=fixed(in,32);equal(commit,hash(hp,hn));
        byte[] tr=transcript(id,commit,pub,gn,hp,hn),secret=shared(k,hp);
        if(previous!=null)equal(fixed(in,32),mac(previous,"host resume",tr));
        if(previous==null){
            byte[] sas=mac(secret,"compare",tr);
            String code=PairingCode.derive(Arrays.copyOf(sas,16),gn,hn);
            boolean yes=gate.await(code,changed);out.writeByte(yes?1:0);out.flush();
            if(!yes||in.readUnsignedByte()!=1)throw new IOException("Link declined");
        }
        return finish(rawIn,rawOut,socket,false,id,previous,secret,tr);
    }
}
