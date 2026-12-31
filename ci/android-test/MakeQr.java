import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.File;
import javax.imageio.ImageIO;
import com.google.zxing.common.BitMatrix;
import uk.co.refereesync.PairingQr;
/** Render the exact production pairing payload for the emulator's virtual camera.
 * The secret is read only from the process environment and never printed. */
public class MakeQr {
 public static void main(String[] args)throws Exception{
  BitMatrix m=PairingQr.matrix(PairingQr.encode(System.getenv("PAIR_IP"),System.getenv("PAIR_CODE")));
  BufferedImage image=new BufferedImage(960,1280,BufferedImage.TYPE_INT_RGB);
  Graphics2D g=image.createGraphics();g.setColor(Color.WHITE);g.fillRect(0,0,960,1280);
  int size=560,x=(960-size)/2,y=(1280-size)/2;
  for(int j=0;j<size;j++)for(int i=0;i<size;i++)
   image.setRGB(x+i,y+j,m.get(i*m.getWidth()/size,j*m.getHeight()/size)?0xff000000:0xffffffff);
  g.dispose();ImageIO.write(image,"png",new File(args[0]));
 }
}
