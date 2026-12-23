package app.betweenus.diary;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URL;
import javax.net.ssl.HttpsURLConnection;

/** Fixed app origins; no redirect, vendor URL, filename, or plaintext attachment bytes. */
final class ContactMediaTransport implements ContactMedia.Transport {
    interface Gate{void check()throws Exception;}
    private final String space,token;
    private final Gate gate;
    private final java.util.function.BooleanSupplier foreground;
    ContactMediaTransport(String space,String token,Gate gate,java.util.function.BooleanSupplier foreground){
        if(!SharedCipher.isID(space)||!SyncPilot.key(token).equals(token)||gate==null||foreground==null)throw new IllegalArgumentException();
        this.space=space;this.token=token;this.gate=gate;this.foreground=foreground;
    }
    private void alive()throws IOException{if(!foreground.getAsBoolean()||Thread.currentThread().isInterrupted())throw new java.io.InterruptedIOException();}
    @Override public ContactMedia.Reply request(String method,String path,byte[] ciphertext,int responseLimit)throws Exception{
        boolean upload="POST".equals(method);
        if((!"GET".equals(method)&&!upload)||upload!=(ciphertext!=null)||responseLimit<1||responseLimit>ContactMedia.MAX_PACKET||
            !("media/capabilities".equals(path)&&!upload||path.startsWith("media/")&&SharedCipher.isID(path.substring(6)))||
            upload&&(ciphertext.length<=ContactMedia.OVERHEAD||ciphertext.length>ContactMedia.MAX_PACKET))throw new IllegalArgumentException();
        alive();gate.check();
        ContactMedia.Reply reply=SyncPilot.contactRequest(method,route->{
            // A cold GET or POST may have awaited an anonymous route check.
            alive();gate.check();
            return exchange(route,method,path,ciphertext,responseLimit);
        });
        alive();gate.check();
        return reply;
    }
    private ContactMedia.Reply exchange(SyncPilot.Route route,String method,String path,byte[] ciphertext,int responseLimit)throws Exception{
        boolean upload=ciphertext!=null;
        HttpsURLConnection c=(HttpsURLConnection)new URL(route.origin()+"/v6/contact/"+path).openConnection();
        c.setInstanceFollowRedirects(false);c.setUseCaches(false);route.timeouts(c,false,15_000);
        c.setRequestMethod(method);c.setRequestProperty("Authorization","Bearer "+token);
        c.setRequestProperty("X-Partner-Space",space);
        c.setRequestProperty("Accept-Encoding","identity");
        c.setRequestProperty("Accept",upload||path.endsWith("/capabilities")?"application/json":"application/octet-stream");
        c.setRequestProperty("Cache-Control","no-store");
        try{
            if(upload){
                c.setDoOutput(true);c.setRequestProperty("Content-Type","application/octet-stream");
                c.setFixedLengthStreamingMode(ciphertext.length);
                try(OutputStream out=route.output(c)){
                    for(int pos=0;pos<ciphertext.length;pos+=64*1024){alive();out.write(ciphertext,pos,Math.min(64*1024,ciphertext.length-pos));}
                }
            }
            int status=route.status(c);
            if(SyncPilot.transientGateway(status)&&!"application/json".equals(ContactMedia.mediaType(c.getContentType())))
                throw new SyncPilot.Problem(status,"media_unavailable");
            if(status>=300&&status<400)throw new SyncPilot.Problem(status,"media_unavailable");
            int limit=status>=400?8192:responseLimit;
            long expected=c.getContentLengthLong();
            if(expected>limit)throw new IOException("invalid_media");
            try(InputStream input=status>=400?c.getErrorStream():c.getInputStream();
                ByteArrayOutputStream result=new ByteArrayOutputStream(expected>0?(int)expected:1024)){
                if(input!=null){
                    byte[] bytes=new byte[32*1024];int n;
                    while((n=input.read(bytes))!=-1){
                        alive();
                        if(result.size()+n>limit)throw new IOException("invalid_media");
                        result.write(bytes,0,n);
                    }
                }
                alive();
                ContactMedia.Reply reply=new ContactMedia.Reply(status,result.toByteArray(),c.getContentType(),c.getHeaderField("X-Partner-Cipher-SHA256"));
                if(SyncPilot.transientGateway(status))ContactMedia.status(reply);
                return reply;
            }
        }finally{c.disconnect();}
    }
}
