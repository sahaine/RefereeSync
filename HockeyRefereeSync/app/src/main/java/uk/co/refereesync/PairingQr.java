package uk.co.refereesync;

import com.google.zxing.*;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeWriter;
import java.io.IOException;

/** Versioned, strictly validated QR payload. Never log the pairing secret. */
public final class PairingQr {
    private PairingQr(){}
    private static final String PREFIX="refereesync:1:";
    public static String encode(String ip,String code)throws IOException{
        LanAuth.parseIPv4(ip);
        if(!code.matches("[0-9a-fA-F]{64}"))throw new IOException("Invalid pairing code");
        return PREFIX+ip+":"+code;
    }
    public static String[] parse(String payload)throws IOException{
        if(payload==null||!payload.startsWith(PREFIX)||payload.length()>110)throw new IOException("Not a RefereeSync QR code");
        String[] parts=payload.substring(PREFIX.length()).split(":",-1);
        if(parts.length!=2)throw new IOException("Invalid pairing code");
        encode(parts[0],parts[1]);return parts;
    }
    public static String internet(String room)throws IOException{
        if(room==null||!room.matches("[A-F0-9]{32}"))throw new IOException("Invalid room code");
        return "refereesync:internet:1:"+room;
    }
    public static String parseInternet(String payload)throws IOException{
        String prefix="refereesync:internet:1:";
        if(payload==null||!payload.startsWith(prefix))throw new IOException("Not an internet QR");
        String room=payload.substring(prefix.length());internet(room);return room;
    }
    public static BitMatrix matrix(String payload)throws WriterException{
        java.util.Map<EncodeHintType,Object> hints=new java.util.EnumMap<>(EncodeHintType.class);
        hints.put(EncodeHintType.MARGIN,4);
        hints.put(EncodeHintType.ERROR_CORRECTION,com.google.zxing.qrcode.decoder.ErrorCorrectionLevel.M);
        return new QRCodeWriter().encode(payload,BarcodeFormat.QR_CODE,512,512,hints);
    }
    private static String read(int[] pixels,int width,int height)throws NotFoundException{
        BinaryBitmap b=new BinaryBitmap(new HybridBinarizer(new RGBLuminanceSource(width,height,pixels)));
        java.util.Map<DecodeHintType,Object> hints=new java.util.EnumMap<>(DecodeHintType.class);
        hints.put(DecodeHintType.POSSIBLE_FORMATS,java.util.Collections.singletonList(BarcodeFormat.QR_CODE));
        hints.put(DecodeHintType.TRY_HARDER,Boolean.TRUE);
        hints.put(DecodeHintType.ALSO_INVERTED,Boolean.TRUE);
        return new MultiFormatReader().decode(b,hints).getText();
    }
    /** Camera implementations can rotate or mirror the stored pixels. Try those
     * orientations only after the normal decode fails. No image is retained. */
    public static String decode(int[] pixels,int width,int height)throws NotFoundException{
        try{return read(pixels,width,height);}catch(NotFoundException ignored){}
        int[] rotated=new int[pixels.length],mirrored=new int[pixels.length];
        for(int y=0;y<height;y++)for(int x=0;x<width;x++){
            rotated[x*height+(height-1-y)]=pixels[y*width+x];
            mirrored[y*width+(width-1-x)]=pixels[y*width+x];
        }
        try{return read(rotated,height,width);}catch(NotFoundException ignored){}
        try{return read(mirrored,width,height);}catch(NotFoundException ignored){}
        for(int y=0;y<height;y++)for(int x=0;x<width;x++)
            rotated[x*height+(height-1-y)]=mirrored[y*width+x];
        return read(rotated,height,width);
    }
}
