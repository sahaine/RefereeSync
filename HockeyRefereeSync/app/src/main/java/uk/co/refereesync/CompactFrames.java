package uk.co.refereesync;

import java.io.*;
import java.nio.ByteBuffer;
import java.util.UUID;

/** Per-connection framing. Once a full STATE/PATCH establishes the match ID,
 * ordered packets may refer to that ID implicitly. Never reuse across sockets. */
public final class CompactFrames {
    private static final int FULL=0xd5, SHORT=0xd6;
    private volatile UUID match;
    private static boolean eligible(String type){
        switch(type){
            case "CLOCK_SET":case "CLOCK_REPLY":case "WANT":case "OFFER":case "READY":case "REVOKE":case "RELEASED":
            case "ACK":case "EDIT":case "CANCEL":case "DELTA":case "RESYNC":case "GRANT":case "TIME":return true;
            default:return false;
        }
    }
    private static UUID uuid(String s){
        try{UUID u=UUID.fromString(s);return u.toString().equalsIgnoreCase(s)?u:null;}
        catch(RuntimeException e){return null;}
    }
    private void observe(String frame)throws IOException{
        String[] f=Wire.unpack(frame);
        if(f.length<2||!(f[0].equals("STATE")||f[0].equals("PATCH")))return;
        String id=f[0].equals("STATE")?Wire.unpack(f[1])[0]:f[1];UUID u=uuid(id);
        if(u==null)return;
        UUID old=match;if(old!=null&&!old.equals(u))throw new IOException("Match changed on live connection");
        match=u;
    }
    public byte[] encode(String frame)throws IOException{
        byte[] full=PacketCodec.encode(frame);String[] f=Wire.unpack(frame);UUID u=match;
        if(u!=null&&eligible(f[0])&&f.length>1&&u.equals(uuid(f[1]))&&
           full.length>=19&&(full[0]&255)==FULL&&full[2]==1){
            byte[] compact=new byte[full.length-17];
            compact[0]=(byte)SHORT;compact[1]=full[1];
            System.arraycopy(full,19,compact,2,full.length-19);return compact;
        }
        observe(frame);return full;
    }
    public String decode(byte[] packet)throws IOException{
        if(packet.length<2)throw new IOException("Short packet");
        if((packet[0]&255)==SHORT){
            UUID u=match;if(u==null)throw new IOException("Unbound compact packet");
            byte[] full=new byte[packet.length+17];full[0]=(byte)FULL;full[1]=packet[1];full[2]=1;
            ByteBuffer.wrap(full,3,16).putLong(u.getMostSignificantBits()).putLong(u.getLeastSignificantBits());
            System.arraycopy(packet,2,full,19,packet.length-2);
            String frame=PacketCodec.decode(full);
            if(!eligible(Wire.unpack(frame)[0]))throw new IOException("Invalid compact type");
            return frame;
        }
        String frame=PacketCodec.decode(packet);observe(frame);return frame;
    }
    public int write(DataOutputStream out,String frame)throws IOException{
        byte[] b=encode(frame);
        if(b.length>65535)throw new IOException("Packet too large");
        byte[] packet=new byte[b.length+2];packet[0]=(byte)(b.length>>>8);packet[1]=(byte)b.length;
        System.arraycopy(b,0,packet,2,b.length);out.write(packet);out.flush();return packet.length;
    }
    public String read(DataInputStream in)throws IOException{
        int n=in.readUnsignedShort();if(n<2)throw new IOException("Packet size");
        byte[] b=new byte[n];in.readFully(b);return decode(b);
    }
}
