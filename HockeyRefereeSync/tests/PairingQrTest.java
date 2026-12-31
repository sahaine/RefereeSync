import uk.co.refereesync.PairingQr;
import com.google.zxing.common.BitMatrix;
public class PairingQrTest {
    public static void main(String[] args)throws Exception{
        String code="0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
        String payload=PairingQr.encode("192.168.68.86",code);
        BitMatrix m=PairingQr.matrix(payload);int w=m.getWidth(),h=m.getHeight();
        int[] pixels=new int[w*h];
        for(int y=0;y<h;y++)for(int x=0;x<w;x++)pixels[y*w+x]=m.get(x,y)?0xff000000:0xffffffff;
        String[] pair=PairingQr.parse(PairingQr.decode(pixels,w,h));
        if(!pair[0].equals("192.168.68.86")||!pair[1].equals(code))throw new AssertionError();
        int[] rotated=new int[w*h],mirror=new int[w*h];
        for(int y=0;y<h;y++)for(int x=0;x<w;x++){
            rotated[x*h+(h-1-y)]=pixels[y*w+x];
            mirror[y*w+(w-1-x)]=pixels[y*w+x];
        }
        if(!PairingQr.decode(rotated,h,w).equals(payload))throw new AssertionError("rotation");
        if(!PairingQr.decode(mirror,w,h).equals(payload))throw new AssertionError("mirror");
        for(String bad:new String[]{"https://example.com","refereesync:2:192.168.1.2:"+code,
            "refereesync:1:999.1.1.1:"+code,"refereesync:1:192.168.1.2:abc"}){
            try{PairingQr.parse(bad);throw new AssertionError("Accepted invalid QR");}
            catch(java.io.IOException expected){}
        }
        String room="ABCDEF0123456789ABCDEF0123456789";
        if(!PairingQr.parseInternet(PairingQr.internet(room)).equals(room))throw new AssertionError("internet QR");
        try{PairingQr.parseInternet("refereesync:internet:1:bad");throw new AssertionError("bad internet QR");}
        catch(java.io.IOException expected){}
        System.out.println("PASS QR encode/decode and invalid payload checks");
    }
}
