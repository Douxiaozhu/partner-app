package app.betweenus.diary;

import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.Reader;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashSet;
import java.util.Set;

import static app.betweenus.diary.DiaryModel.*;

/** Streams each backup image; only the bounded snapshot JSON is kept in memory. */
final class DiaryBackup {
    interface AcceptPhoto { String accept(String backupID, InputStream image) throws Exception; }
    interface OpenPhoto { InputStream open(String id) throws Exception; }

    interface ExportProgress { void photo(int completed,int total); }

    static void write(DiaryModel model, OutputStream out, OpenPhoto reader) throws Exception {
        write(model,out,reader,(completed,total)->{});
    }
    static void write(DiaryModel model, OutputStream out, OpenPhoto reader, ExportProgress progress) throws Exception {
        DiaryModel snapshotModel=model.copy();
        snapshotModel.normalizePortableFields();
        Set<String> ids=model.usedMedia();
        String snapshot=snapshotModel.diary.toString();
        byte[] metadata=snapshot.getBytes(StandardCharsets.UTF_8);
        if(metadata.length>METADATA_LIMIT)throw new IOException("文字记录超过当前版本支持的大小。");
        utf8(out,"{\"format\":"+JSONObject.quote(FORMAT)+",\"version\":"+ANDROID_BACKUP_VERSION
            +",\"snapshot\":");
        out.write(metadata);
        utf8(out,",\"media\":{");
        boolean first=true;int completed=0;
        progress.photo(0,ids.size());
        // Closing the encoder emits padding, not a close/flush of the app's destination.
        OutputStream nonClosing=new FilterOutputStream(out) {
            @Override public void close() {}
            @Override public void write(byte[] b,int off,int len) throws IOException { out.write(b,off,len); }
        };
        for(String key:ids){
            if(!first)out.write(',');
            first=false;
            utf8(out,JSONObject.quote(key)+":\"");
            try (InputStream in=reader.open(key);
                 OutputStream encoder=Base64.getEncoder().wrap(nonClosing)) {
                if(in==null)throw new IOException("找不到备份所需的照片。");
                copyPhoto(in,encoder);
            }
            out.write('"');
            progress.photo(++completed,ids.size());
        }
        utf8(out,"}}");
        out.flush();
    }

    static DiaryModel read(InputStream input,AcceptPhoto sink) throws Exception {
        if(input==null)throw new IOException("文件无法打开。");
        // Strict UTF-8 (including escaped slash in Apple's JSON) and total disk input bound.
        InputStream bounded=new InputStream() {
            private long remaining=BACKUP_LIMIT;
            private void count(long n) throws IOException {
                if(n>0 && (remaining-=n)<0)throw new IOException("备份超过 4 GiB 上限。");
            }
            @Override public int read() throws IOException {int b=input.read();if(b!=-1)count(1);return b;}
            @Override public int read(byte[] b,int off,int len) throws IOException {
                int n=input.read(b,off,len);count(n);return n;
            }
        };
        Reader buffered=new BufferedReader(new InputStreamReader(bounded,StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)));
        Parser p=new Parser(buffered);
        if(p.peek()==0xfeff)p.take();
        p.require('{');
        JSONObject header=new JSONObject(), attachments=new JSONObject();
        Set<String> keys=new HashSet<>();
        boolean comma=false;
        while(p.ws()!='}'){
            if(comma)p.require(',');
            String key=p.string(160);
            if(!keys.add(key) || keys.size()>64)throw new IOException("备份包含重复或过多字段。");
            p.require(':');
            switch(key){
                case "format":
                    header.put(key,p.string(80));
                    break;
                case "version":
                    String version=p.value(16);
                    if(!version.matches("[0-9]{1,4}"))throw new IOException("不支持这种备份格式或版本。");
                    header.put(key,Integer.parseInt(version));
                    break;
                case "snapshot":
                    header.put(key,new JSONObject(p.value(METADATA_LIMIT)));
                    break;
                case "media":
                    p.require('{');
                    boolean next=false;
                    while(p.ws()!='}'){
                        if(next)p.require(',');
                        String photo=p.string(160);
                        if(photo.isEmpty() || attachments.has(photo) || attachments.length()>=160000)
                            throw new IOException("备份包含无效或重复的照片。");
                        p.require(':'); p.require('"');
                        InputStream ascii=new BufferedInputStream(p.base64(),32 * 1024);
                        String id;
                        try (InputStream decoded=Base64.getDecoder().wrap(ascii)){
                            id=sink.accept(photo,decoded);
                            if(ascii.read()!=-1)throw new IOException("照片编码损坏。");
                        }
                        if(id==null || id.isEmpty())throw new IOException("无法保存照片。");
                        attachments.put(photo,id);
                        next=true;
                    }
                    p.require('}');
                    header.put(key,attachments);
                    break;
                default:
                    p.value(256 * 1024);
            }
            comma=true;
        }
        p.require('}');
        if(p.ws()!=-1)throw new IOException("备份结尾包含多余数据。");
        return DiaryModel.readModel(header,false,true);
    }

    static void copyPhoto(InputStream in,OutputStream out) throws IOException {
        int first=in.read(),second=in.read();
        if(first!=0xff || second!=0xd8)throw new IOException("备份中有不受支持的照片。");
        out.write(first);out.write(second);int size=2;
        byte[] scratch=new byte[64 * 1024];
        for(int n;(n=in.read(scratch))!=-1;){
            if(n>MAX_IMAGE-size)throw new IOException("备份中有一张照片超过 9 MiB。");
            out.write(scratch,0,n);size+=n;
        }
        if(size<4)throw new IOException("照片数据不完整。");
    }

    private static void utf8(OutputStream out,String value) throws IOException {
        out.write(value.getBytes(StandardCharsets.UTF_8));
    }

    private static final class Parser {
        final Reader in;
        int held=-2;
        Parser(Reader in){this.in=in;}
        int peek() throws IOException {if(held==-2)held=in.read();return held;}
        int take() throws IOException {int c=peek();held=-2;return c;}
        int ws() throws IOException {
            int c;
            while((c=peek())==' ' || c=='\n' || c=='\r' || c=='\t')take();
            return c;
        }
        void require(int c) throws IOException {
            if(ws()!=c)throw new IOException("备份 JSON 格式损坏。");
            take();
        }
        int strChar() throws IOException {
            int c=take();
            if(c=='"')return -1;
            if(c<32)throw new IOException("备份字符串不完整。");
            if(c!='\\')return c;
            switch(take()){
                case '"':return '"';
                case '\\':return '\\';
                case '/':return '/';
                case 'b':return '\b';
                case 'f':return '\f';
                case 'n':return '\n';
                case 'r':return '\r';
                case 't':return '\t';
                case 'u':int v=0;
                    for(int i=0;i<4;i++){
                        int h=Character.digit(take(),16);
                        if(h<0)throw new IOException("备份字符串编码错误。");
                        v=(v<<4)|h;
                    }
                    return v;
                default:throw new IOException("备份字符串编码错误。");
            }
        }
        String string(int max) throws IOException {
            require('"');
            StringBuilder s=new StringBuilder();
            for(int c;(c=strChar())!=-1;){
                if(s.length()==max)throw new IOException("备份字段过长。");
                s.append((char)c);
            }
            return s.toString();
        }
        InputStream base64(){
            return new InputStream(){
                boolean finished;
                @Override public int read() throws IOException {
                    if(finished)return -1;
                    int c=strChar();
                    if(c==-1){finished=true;return -1;}
                    if(!(c>='A'&&c<='Z' || c>='a'&&c<='z' || c>='0'&&c<='9' || c=='+' || c=='/' || c=='='))
                        throw new IOException("照片编码损坏。");
                    return c;
                }
                @Override public int read(byte[] b,int off,int len) throws IOException {
                    if(len==0)return 0;
                    int size=0;
                    for(;size<len;size++){int c=read();if(c==-1)break;b[off+size]=(byte)c;}
                    return size==0?-1:size;
                }
            };
        }
        String value(int max) throws IOException {
            int first=ws();
            StringBuilder out=new StringBuilder();
            if(first=='{' || first=='[' || first=='"'){
                char[] closer=new char[96];
                int depth=0,byteSize=0;
                boolean quoted=false,escape=false;
                do{
                    int c=take();
                    if(c==-1)throw new IOException("备份 JSON 不完整。");
                    byteSize+=c<0x80?1:c<0x800?2:Character.isSurrogate((char)c)?2:3;
                    if(byteSize>max)throw new IOException("备份文字记录过大。");
                    out.append((char)c);
                    if(quoted){
                        if(escape)escape=false;
                        else if(c=='\\')escape=true;
                        else if(c=='"')quoted=false;
                    }else if(c=='"')quoted=true;
                    else if(c=='{' || c=='['){
                        if(depth==closer.length)throw new IOException("备份嵌套层数过多。");
                        closer[depth++]=(char)(c=='{'?'}':']');
                    }else if(c=='}' || c==']'){
                        if(depth==0 || closer[--depth]!=c)throw new IOException("备份 JSON 格式损坏。");
                    }
                }while(quoted || depth>0);
            }else{
                int c;
                while((c=peek())!=-1 && c!=',' && c!='}' && c!=']' && c!=' ' && c!='\t' && c!='\r' && c!='\n'){
                    if(out.length()==max)throw new IOException("备份字段过长。");
                    out.append((char)take());
                }
                if(out.length()==0)throw new IOException("备份 JSON 格式损坏。");
            }
            return out.toString();
        }
    }
}
