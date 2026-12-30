import uk.co.refereesync.PairingInput;
public class PairingInputTest {
    public static void main(String[] args)throws Exception{
        String key="0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
        String[] p=PairingInput.validate(" 192.168. 68.86 ","\u200b"+key.substring(0,32)+"\n - "+key.substring(32));
        if(!p[0].equals("192.168.68.86")||!p[1].equals(key.toUpperCase(java.util.Locale.ROOT)))throw new AssertionError();
        for(String[] bad:new String[][]{{"999.1.1.1",key},{"192.168.1.1",key.substring(1)},{"192.168.1.1",key+"Z"}}){
            try{PairingInput.validate(bad[0],bad[1]);throw new AssertionError();}
            catch(java.io.IOException expected){}
        }
        System.out.println("PASS manual pairing validation");
    }
}
