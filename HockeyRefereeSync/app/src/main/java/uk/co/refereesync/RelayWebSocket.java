package uk.co.refereesync;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import javax.net.ssl.*;

/** Minimal RFC 6455 binary client. TLS uses the platform trust store and hostname
 * verification. No credentials appear in URLs or logs. */
final class RelayWebSocket implements Closeable {
    private final SSLSocket socket;
    private final DataInputStream in;
    private final DataOutputStream out;
    private final SecureRandom random=new SecureRandom();
    private static final int MAX=65536;
    private byte[] pending=new byte[0];private int pos;
    private RelayWebSocket(SSLSocket s)throws IOException{
        socket=s;in=new DataInputStream(new BufferedInputStream(s.getInputStream()));
        out=new DataOutputStream(new BufferedOutputStream(s.getOutputStream()));
    }
    static RelayWebSocket open(String base,String room,String key,String role)throws IOException{
        URI u=URI.create(base);
        if(!"https".equals(u.getScheme())||u.getHost()==null||u.getUserInfo()!=null||
           u.getQuery()!=null||u.getFragment()!=null||!(u.getPath().isEmpty()||u.getPath().equals("/")))
            throw new IOException("Invalid relay HTTPS address");
        int port=u.getPort()<0?443:u.getPort();
        Socket raw=null;
        SSLSocket s=null;
        try{
            raw=connectSocket(u,port);
            s=(SSLSocket)((SSLSocketFactory)SSLSocketFactory.getDefault()).createSocket(raw,u.getHost(),port,true);s.setSoTimeout(75000);
            SSLParameters p=s.getSSLParameters();p.setEndpointIdentificationAlgorithm("HTTPS");s.setSSLParameters(p);s.startHandshake();
            RelayWebSocket w=new RelayWebSocket(s);
            byte[] nonce=new byte[16];new SecureRandom().nextBytes(nonce);
            String k=Base64.getEncoder().encodeToString(nonce);
            String request="GET /v1/socket HTTP/1.1\r\nHost: "+u.getHost()+(port==443?"":":"+port)+
                "\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Version: 13\r\nSec-WebSocket-Key: "+k+
                "\r\nX-Room: "+room+"\r\nX-Role: "+role+"\r\nAuthorization: Bearer "+key+"\r\n\r\n";
            w.out.write(request.getBytes(StandardCharsets.US_ASCII));w.out.flush();
            String status=w.line();Map<String,String> headers=new HashMap<>();
            for(int i=0;i<64;i++){String l=w.line();if(l.isEmpty())break;int c=l.indexOf(':');
                if(c>0)headers.put(l.substring(0,c).toLowerCase(Locale.ROOT),l.substring(c+1).trim());}
            if(!status.startsWith("HTTP/1.1 101"))throw new IOException("Relay refused connection");
            String accept=Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1")
                .digest((k+"258EAFA5-E914-47DA-95CA-C5AB0DC85B11").getBytes(StandardCharsets.US_ASCII)));
            if(!accept.equals(headers.get("sec-websocket-accept")))throw new IOException("Invalid relay upgrade");
            return w;
        }catch(GeneralSecurityException|RuntimeException|IOException e){try{if(s!=null)s.close();else if(raw!=null)raw.close();}catch(IOException ignored){}throw new IOException("Secure relay connection failed",e);}
    }
    /** Respect the platform HTTPS proxy where one is configured. */
    private static Socket connectSocket(URI u,int port)throws IOException{
        Proxy proxy=Proxy.NO_PROXY;
        ProxySelector selector=ProxySelector.getDefault();
        if(selector!=null){
            List<Proxy> choices=selector.select(u);
            if(choices!=null&&!choices.isEmpty())proxy=choices.get(0);
        }
        Socket raw=proxy.type()==Proxy.Type.SOCKS?new Socket(proxy):new Socket();
        try{
            if(proxy.type()==Proxy.Type.HTTP){
                raw.connect(proxy.address(),12000);raw.setSoTimeout(12000);
                String target=u.getHost()+":"+port;
                raw.getOutputStream().write(("CONNECT "+target+" HTTP/1.1\r\nHost: "+target+"\r\n\r\n")
                    .getBytes(StandardCharsets.US_ASCII));raw.getOutputStream().flush();
                InputStream in=raw.getInputStream();ByteArrayOutputStream h=new ByteArrayOutputStream();
                int state=0;
                for(int i=0;i<8192&&state<4;i++){
                    int b=in.read();if(b<0)throw new EOFException();h.write(b);
                    state=(state==0&&b=='\r')?1:(state==1&&b=='\n')?2:
                          (state==2&&b=='\r')?3:(state==3&&b=='\n')?4:0;
                }
                if(state!=4||!new String(h.toByteArray(),StandardCharsets.US_ASCII).matches("(?s)HTTP/1\\.[01] 200(?: .*|\\r.*)"))
                    throw new IOException("HTTPS proxy refused tunnel");
            }else raw.connect(new InetSocketAddress(u.getHost(),port),12000);
            return raw;
        }catch(IOException|RuntimeException e){try{raw.close();}catch(IOException ignored){}throw e;}
    }
    private String line()throws IOException{
        ByteArrayOutputStream b=new ByteArrayOutputStream();
        for(int i=0;i<8192;i++){int c=in.read();if(c<0)throw new EOFException();if(c=='\n')return new String(b.toByteArray(),StandardCharsets.US_ASCII).trim();b.write(c);}
        throw new IOException("Header too long");
    }
    private synchronized void send(int op,byte[] b)throws IOException{
        if(b.length>MAX)throw new IOException("Frame too large");
        out.writeByte(0x80|op);
        if(b.length<126)out.writeByte(0x80|b.length);
        else if(b.length<65536){out.writeByte(0x80|126);out.writeShort(b.length);}
        else{out.writeByte(0x80|127);out.writeLong(b.length);}
        byte[] mask=new byte[4];random.nextBytes(mask);out.write(mask);
        byte[] v=b.clone();for(int i=0;i<v.length;i++)v[i]^=mask[i&3];out.write(v);out.flush();
    }
    private static final class Frame {final int op;final byte[] data;Frame(int o,byte[] d){op=o;data=d;}}
    private Frame frame()throws IOException{
        int a=in.readUnsignedByte(),b=in.readUnsignedByte();
        if((a&0x70)!=0||(a&0x80)==0||(b&0x80)!=0)throw new IOException("Unsupported relay frame");
        long n=b&127;if(n==126)n=in.readUnsignedShort();else if(n==127)n=in.readLong();
        if(n<0||n>MAX)throw new IOException("Relay frame too large");
        byte[] data=new byte[(int)n];in.readFully(data);return new Frame(a&15,data);
    }
    /** Wait until the relay has both authenticated room participants. */
    void awaitPeer()throws IOException{awaitPeer(75000);}
    void awaitPeer(int timeoutMs)throws IOException{
        socket.setSoTimeout(timeoutMs);
        while(true){Frame f=frame();
            if(f.op==1){String s=new String(f.data,StandardCharsets.UTF_8);
                if(s.equals("paired")){socket.setSoTimeout(0);return;}
                if(!s.equals("waiting"))throw new IOException("Unexpected relay control");}
            else if(f.op==9)send(10,f.data);
            else if(f.op==8)throw new EOFException("Relay closed");
            else throw new IOException("Unexpected relay frame");
        }
    }
    InputStream input(){return new InputStream(){
        public int read()throws IOException{byte[] b=new byte[1];return read(b,0,1)<0?-1:b[0]&255;}
        public int read(byte[] b,int off,int len)throws IOException{
            if(len==0)return 0;
            while(pos==pending.length){
                Frame f=frame();
                if(f.op==9){send(10,f.data);continue;}
                if(f.op==10)continue;
                if(f.op==8)return -1;
                if(f.op!=2)throw new IOException("Relay link replaced");
                pending=f.data;pos=0;
            }
            int n=Math.min(len,pending.length-pos);System.arraycopy(pending,pos,b,off,n);pos+=n;return n;
        }
    };}
    OutputStream output(){return new OutputStream(){
        public void write(int b)throws IOException{send(2,new byte[]{(byte)b});}
        public void write(byte[] b,int off,int len)throws IOException{
            while(len>0){int n=Math.min(60000,len);send(2,Arrays.copyOfRange(b,off,off+n));off+=n;len-=n;}
        }
    };}
    public void close()throws IOException{socket.close();}
}
