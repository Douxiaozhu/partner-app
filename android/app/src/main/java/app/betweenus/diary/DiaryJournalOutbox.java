package app.betweenus.diary;

import org.json.JSONObject;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.TreeMap;
import java.util.Map;

/**
 * Persist exact sealed requests before network I/O. No session, key or plaintext in this folder.
 * Replace or cancel a pending request only after a complete authenticated pull proves its base is current.
 * Pass an app-private no-backup directory and call on a serial disk queue.
 */
final class DiaryJournalOutbox {
    private static final int MAX_BODY=251000;
    private static final long MAX_TOTAL=68L*1024*1024;
    private final String space;
    private final File directory;

    DiaryJournalOutbox(File root,String account,String scope){
        if(!SharedCipher.username(account).equals(account)||!SharedCipher.isID(scope))
            throw new IllegalArgumentException();
        space=scope;
        directory=new File(new File(new File(root,"journal-v4-outbox"),account),scope);
    }
    private File path(String id) {
        if(!SharedCipher.key(id).equals(id))throw new IllegalArgumentException();
        return new File(directory,id+".json");
    }
    private String validate(JSONObject operation)throws Exception {
        String id=operation.getString("id");
        path(id);
        Object base=operation.get("base");
        Object deleted=operation.get("deleted");
        String cipher=operation.getString("cipher");
        if(!space.equals(operation.getString("space"))||operation.length()!=5||
            !(base instanceof Number)||!(deleted instanceof Boolean)||
            ((Number)base).doubleValue()!=operation.getInt("base")||
            operation.getInt("base")<0||operation.getInt("base")>=1000000000||
            ((Boolean)deleted&&operation.getInt("base")==0)||
            !cipher.matches("[A-Za-z0-9_-]{39,250000}")||cipher.length()%4==1)
            throw new IllegalArgumentException("同步请求格式无效。");
        return id;
    }
    private File acceptedPath(String id){return new File(directory,path(id).getName()+".accepted");}
    private JSONObject read(File f)throws Exception {
        long size=f.length();
        if(size<=0||size>MAX_BODY)throw new IOException("待同步记录损坏，未更改原手帐。");
        JSONObject item=new JSONObject(new String(Files.readAllBytes(f.toPath()),StandardCharsets.UTF_8));
        String id=validate(item);
        if(!f.equals(path(id))&&!f.equals(acceptedPath(id))&&!f.getName().startsWith(id+".superseded-"))throw new IOException("待同步记录编号不一致。");
        return item;
    }
    private File[] rows()throws IOException {
        if(!directory.exists())return new File[0];
        File[] files=directory.listFiles((d,n)->n.matches("[0-9a-f]{64}\\.json"));
        if(files==null||files.length>8192)throw new IOException("无法读取待同步记录。");
        return files;
    }
    synchronized JSONObject operation(String id)throws Exception {
        File f=path(id);return f.exists()?read(f):null;
    }
    synchronized Map<String,JSONObject> pending()throws Exception {
        Map<String,JSONObject> out=new TreeMap<>();
        for(File f:rows()){JSONObject row=read(f);out.put(row.getString("id"),row);}
        return out;
    }
    private static boolean same(JSONObject a,JSONObject b)throws Exception {
        return a.getInt("base")==b.getInt("base")&&a.getBoolean("deleted")==b.getBoolean("deleted")
            &&a.getString("space").equals(b.getString("space"))&&a.getString("id").equals(b.getString("id"))
            &&a.getString("cipher").equals(b.getString("cipher"));
    }
    synchronized void hold(JSONObject op)throws Exception {
        String id=validate(op);
        byte[] bytes=op.toString().getBytes(StandardCharsets.UTF_8);
        if(bytes.length>MAX_BODY)throw new IOException("待同步记录过大。");
        if(!directory.mkdirs()&&!directory.isDirectory())throw new IOException("无法保存待同步记录。");
        File finalFile=path(id);
        if(finalFile.exists()){
            if(!same(read(finalFile),op))throw new IOException("这一条有还未确认的同步改动。");
            return;
        }
        long used=0;
        File[] prior=rows();
        for(File f:prior)used+=f.length();
        if(prior.length>=8192||used+bytes.length>MAX_TOTAL)throw new IOException("待同步空间已满，原手帐未更改。");
        writeAtomic(finalFile,bytes);
    }
    private void writeAtomic(File target,byte[] bytes)throws Exception {
        if(bytes.length>MAX_BODY)throw new IOException("待同步记录过大。");
        File stage=File.createTempFile("journal-",".staged",directory);
        try{
            try(FileOutputStream out=new FileOutputStream(stage)){out.write(bytes);out.getFD().sync();}
            Files.move(stage.toPath(),target.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        }finally{Files.deleteIfExists(stage.toPath());}
    }
    synchronized void replaceUnaccepted(JSONObject former,JSONObject newer,int provenVersion)throws Exception {
        String id=validate(former);
        if(provenVersion!=former.getInt("base")||!same(read(path(id)),former))throw new IOException("同步基准已变化。");
        retainSuperseded(former);
        if(newer==null){Files.delete(path(id).toPath());return;}
        if(!id.equals(validate(newer))||newer.getInt("base")!=provenVersion)throw new IOException("同步基准已变化。");
        byte[] bytes=newer.toString().getBytes(StandardCharsets.UTF_8);
        long used=0;for(File f:rows())if(!f.equals(path(id)))used+=f.length();
        if(used+bytes.length>MAX_TOTAL)throw new IOException("待同步空间已满，原手帐未更改。");
        writeAtomic(path(id),bytes);
    }
    static final class Superseded {
        final File file;final JSONObject operation;
        Superseded(File file,JSONObject operation){this.file=file;this.operation=operation;}
    }
    synchronized java.util.List<Superseded> superseded()throws Exception{
        java.util.List<Superseded> output=new java.util.ArrayList<>();
        if(!directory.exists())return output;
        File[] entries=directory.listFiles((d,n)->n.matches("[0-9a-f]{64}\\.superseded-[0-9a-f]{64}"));
        if(entries==null||entries.length>8192)throw new IOException("无法读取尚未确认的同步记录。");
        for(File file:entries)output.add(new Superseded(file,read(file)));
        return output;
    }
    private void retainSuperseded(JSONObject former)throws Exception{
        String id=validate(former);
        byte[] bytes=former.toString().getBytes(StandardCharsets.UTF_8);
        byte[] digest=java.security.MessageDigest.getInstance("SHA-256").digest(former.getString("cipher").getBytes(StandardCharsets.UTF_8));
        StringBuilder name=new StringBuilder(id+".superseded-");
        for(byte b:digest)name.append(Character.forDigit((b&255)>>>4,16)).append(Character.forDigit(b&15,16));
        File saved=new File(directory,name.toString());
        if(saved.exists()){if(!same(read(saved),former))throw new IOException("无法确认上次同步。");return;}
        java.util.List<Superseded> items=superseded();
        long total=bytes.length;for(Superseded item:items)total+=item.file.length();
        if(items.size()>=8192||total>MAX_TOTAL)throw new IOException("待同步空间已满，原手帐未更改。");
        writeAtomic(saved,bytes);
    }
    synchronized void finishSuperseded(Superseded original,boolean accepted)throws Exception{
        if(!same(read(original.file),original.operation))throw new IOException("无法确认上次同步。");
        if(accepted)saveAcceptance(original.operation);
        Files.delete(original.file.toPath());
    }
    synchronized Map<String,JSONObject> accepted()throws Exception {
        Map<String,JSONObject> result=new TreeMap<>();
        if(!directory.exists())return result;
        File[] files=directory.listFiles((d,n)->n.matches("[0-9a-f]{64}\\.json\\.accepted"));
        if(files==null||files.length>8192)throw new IOException("无法读取同步确认。");
        for(File f:files){JSONObject op=read(f);result.put(op.getString("id"),op);}
        return result;
    }
    synchronized boolean retainAcceptance(JSONObject op,String returnedId,int returnedVersion)throws Exception {
        String id=validate(op);
        File pending=path(id);
        if(!id.equals(returnedId)||returnedVersion!=op.getInt("base")+1||!pending.exists()||!same(read(pending),op))return false;
        // If interrupted between these writes, the exact pending packet remains safe to acknowledge again.
        saveAcceptance(op);
        return Files.deleteIfExists(pending.toPath());
    }
    private void saveAcceptance(JSONObject op)throws Exception{
        File saved=acceptedPath(validate(op));
        if(saved.exists()){
            JSONObject prior=read(saved);
            if(prior.getInt("base")>op.getInt("base"))return;
            if(prior.getInt("base")==op.getInt("base")&&!same(prior,op))
                throw new IOException("无法确认上次同步。");
        }
        writeAtomic(saved,op.toString().getBytes(StandardCharsets.UTF_8));
    }
    synchronized void pruneAccepted(JSONObject checkpointRecords)throws Exception {
        for(JSONObject op:accepted().values()){
            JSONObject record=checkpointRecords.optJSONObject(op.getString("id"));
            if(record!=null&&record.getInt("version")>=op.getInt("base")+1)
                Files.deleteIfExists(acceptedPath(op.getString("id")).toPath());
        }
    }
    /** Park a sealed legacy request without deleting it or replaying it. */
    synchronized void quarantine(JSONObject op)throws Exception {
        File source=path(validate(op));
        if(!same(read(source),op))throw new IOException("无法隔离旧版待同步记录。");
        File parked=new File(directory,op.getString("id")+".private-"+java.util.UUID.randomUUID());
        Files.move(source.toPath(),parked.toPath(),StandardCopyOption.ATOMIC_MOVE);
    }
    synchronized boolean acknowledge(JSONObject sent,String returnedId,int returnedVersion)throws Exception {
        String id=validate(sent);
        if(!id.equals(returnedId)||returnedVersion!=sent.getInt("base")+1)return false;
        File f=path(id);
        if(!f.exists()||!same(read(f),sent))return false;
        return Files.deleteIfExists(f.toPath());
    }
}
