import com.nova.agent.NovaLocalSession;
import com.sun.net.httpserver.HttpServer;
import java.net.*;
import java.util.*;
import org.json.JSONObject;
class LocalSessionTest {
 public static void main(String[] args)throws Exception {
   var server=HttpServer.create(new InetSocketAddress("127.0.0.1",8080),0);
   var counts=Collections.synchronizedList(new ArrayList<Integer>());
   server.createContext("/v1/chat/completions",e->{
     try {
       var body=new JSONObject(new String(e.getRequestBody().readAllBytes()));
       counts.add(body.getJSONArray("messages").length());
       if(body.getString("model").equals("redirect")){
         e.getResponseHeaders().set("Location","http://127.0.0.1:8080/blocked");
         e.sendResponseHeaders(307,-1);
       } else {
         var bytes="{\"choices\":[{\"message\":{\"content\":\"fixture reply\"}}]}".getBytes();
         e.sendResponseHeaders(200,bytes.length);
         e.getResponseBody().write(bytes);
       }
     } catch(Exception ex){throw new RuntimeException(ex);} finally{e.close();}
   });
   server.createContext("/blocked",e->{counts.add(-1); e.close();});
   server.start();
   try{
     var client=new NovaLocalSession();
     for(int i=0;i<5;i++)if(!client.ask("fixture","question").equals("fixture reply"))throw new AssertionError();
     if(!counts.equals(List.of(1,3,5,7,7)))throw new AssertionError(counts);
     try{client.ask("redirect","test");throw new AssertionError();}catch(IllegalStateException expected){}
     client.close();
     try{client.ask("fixture","test");throw new AssertionError();}catch(IllegalStateException expected){}
     if(counts.size()!=6)throw new AssertionError(counts);
     for(String bad:List.of("100.128.0.1","100.64.0.999","example.org","user@foo.ts.net","100.64.2.3/path"))
       if(NovaLocalSession.Companion.validHost(bad))throw new AssertionError(bad);
     if(!NovaLocalSession.Companion.validHost("100.64.1.2"))throw new AssertionError();
     System.out.println("PASS loopback, history bounds, redirect refusal, close and display host validation");
   }finally{server.stop(0);}
 }
}
