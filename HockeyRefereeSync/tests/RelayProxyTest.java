package uk.co.refereesync;
import java.net.*;
import java.io.*;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
public final class RelayProxyTest {
    public static void main(String[] args)throws Exception{
        ProxySelector old=ProxySelector.getDefault();
        try(ServerSocket proxy=new ServerSocket(0,1,InetAddress.getLoopbackAddress())){
            ExecutorService pool=Executors.newSingleThreadExecutor();
            Future<String> request=pool.submit(()->{
                try(Socket s=proxy.accept()){
                    BufferedReader r=new BufferedReader(new InputStreamReader(s.getInputStream(),StandardCharsets.US_ASCII));
                    String first=r.readLine(),line;while((line=r.readLine())!=null&&!line.isEmpty()){}
                    s.getOutputStream().write("HTTP/1.1 200 Connection established\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                    return first;
                }
            });
            ProxySelector.setDefault(new ProxySelector(){
                public List<Proxy> select(URI uri){return Collections.singletonList(new Proxy(Proxy.Type.HTTP,proxy.getLocalSocketAddress()));}
                public void connectFailed(URI u,SocketAddress a,IOException e){}
            });
            Method m=RelayWebSocket.class.getDeclaredMethod("connectSocket",URI.class,int.class);m.setAccessible(true);
            try(Socket ignored=(Socket)m.invoke(null,URI.create("https://example.org"),443)){
                if(!request.get(3,TimeUnit.SECONDS).equals("CONNECT example.org:443 HTTP/1.1"))throw new AssertionError();
            }finally{pool.shutdownNow();}
        }finally{ProxySelector.setDefault(old);}
        System.out.println("PASS relay HTTPS proxy CONNECT");
    }
}
