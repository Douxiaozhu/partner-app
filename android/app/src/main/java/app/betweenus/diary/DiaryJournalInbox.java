package app.betweenus.diary;

import org.json.*;
import java.io.*;
import java.util.*;

/** A page is not usable until every row authenticates. The caller stages a whole checkpoint. */
final class DiaryJournalInbox {
    private static final long MAX_SEQ=999999999999999L;
    private static final int CHUNK=DiaryJournalProjection.CHUNK, MAX_PARTS=DiaryModel.MAX_IMAGE/CHUNK;
    private static IOException invalid(){return new IOException("共同手帐的同步批次未能验证，本机记录未更改。");}
    static final class Entry {
        final String id, collection, stable;
        final JSONObject value;
        final int version;
        final long seq;
        final boolean deleted;
        Entry(String i,String c,String s,JSONObject v,int rev,long q,boolean d){id=i;collection=c;stable=s;value=v;version=rev;seq=q;deleted=d;}
        DiaryJournalProjection.Row record(){
            if(deleted||"media".equals(collection))throw new IllegalStateException();
            return new DiaryJournalProjection.Row(collection,stable,value);
        }
    }
    static final class Page {
        final long cursor;
        final boolean more;
        final List<Entry> entries;
        Page(long q,boolean m,List<Entry> items){cursor=q;more=m;entries=Collections.unmodifiableList(items);}
    }
    private static String text(JSONObject row,String field)throws Exception {
        Object v=row.get(field);if(!(v instanceof String))throw invalid();return (String)v;
    }
    private static long exact(JSONObject row,String field,long low,long high)throws Exception {
        Object v=row.get(field);if(!(v instanceof Number))throw invalid();
        Number n=(Number)v;long l=n.longValue();if(l<low||l>high||n.doubleValue()!=l)throw invalid();return l;
    }
    private static String uuid(String raw)throws Exception {
        if(!DiaryJournalProjection.id(raw).equals(raw))throw invalid();return raw;
    }
    private static int partIndex(String stable)throws Exception {
        if(stable.length()<38||stable.charAt(36)!=':')throw invalid();
        String s=stable.substring(37);if(!s.matches("0|[1-9][0-9]{0,2}"))throw invalid();
        int index=Integer.parseInt(s);if(index>=MAX_PARTS)throw invalid();return index;
    }
    private static byte[] chunk(JSONObject j)throws Exception {
        if(j.length()!=4)throw invalid();
        uuid(text(j,"id"));
        int index=(int)exact(j,"index",0,MAX_PARTS-1),count=(int)exact(j,"count",1,MAX_PARTS);
        if(index>=count)throw invalid();
        String encoded=text(j,"data");
        if(encoded.length()>4*((CHUNK+2)/3))throw invalid();
        byte[] bytes=Base64.getDecoder().decode(encoded);
        if(bytes.length==0||bytes.length>CHUNK||(index+1<count&&bytes.length!=CHUNK)||
           !Base64.getEncoder().encodeToString(bytes).equals(encoded))throw invalid();
        return bytes;
    }
    static Page read(JSONObject page,String space,String circle,long after,Map<String,Entry> applied)throws IOException {
        try {
            if(after<0||after>MAX_SEQ||!SharedCipher.isID(space)||!SharedCipher.key(circle).equals(circle)||
                !space.equals(text(page,"space"))||page.length()!=4)throw invalid();
            JSONArray rows=page.getJSONArray("rows");
            Object rawMore=page.get("more");
            if(rows.length()>3||!(rawMore instanceof Boolean))throw invalid();
            boolean more=(Boolean)rawMore;
            if(more&&rows.length()!=3)throw invalid();
            ArrayList<Entry> checked=new ArrayList<>(rows.length());
            Set<String> seen=new HashSet<>();
            long end=after;
            for(int i=0;i<rows.length();i++){
                JSONObject row=rows.getJSONObject(i);if(row.length()!=5)throw invalid();
                String id=text(row,"id");
                if(!id.matches("[0-9a-f]{64}")||!seen.add(id))throw invalid();
                long seq=exact(row,"seq",1,MAX_SEQ);
                int version=(int)exact(row,"version",1,1000000000);
                Entry known=applied.get(id);
                if(seq<=end||version>seq||(known!=null&&(known.deleted||version<=known.version)))throw invalid();
                boolean deleted=exact(row,"deleted",0,1)==1;
                if(deleted&&version<2)throw invalid();
                JSONTokener tokener=new JSONTokener(DiaryJournalCipher.open(circle,space,id,version,text(row,"cipher")));
                Object object=tokener.nextValue();
                if(!(object instanceof JSONObject)||tokener.nextClean()!=0)throw invalid();
                JSONObject clear=(JSONObject)object;
                if(clear.length()!=(deleted?3:2)||(deleted&&!Boolean.TRUE.equals(clear.opt("deleted")))||
                   (!deleted&&clear.has("deleted")))throw invalid();
                String table=text(clear,"collection"),stable;
                JSONObject value=clear.getJSONObject("value");
                if("profile".equals(table)){
                    stable="main";
                    if(deleted){if(!stable.equals(text(value,"id")))throw invalid();}
                    else {
                        if(value.length()==0)throw invalid();
                        for(Iterator<?> k=value.keys();k.hasNext();)if(!DiaryJournalProjection.PROFILE.contains(k.next()))throw invalid();
                        for(String field:new String[]{"firstPhoto","secondPhoto"})if(value.has(field))uuid(text(value,field));
                    }
                }else if("media".equals(table)){
                    stable=deleted?text(value,"id"):uuid(text(value,"id"))+":"+exact(value,"index",0,MAX_PARTS-1);
                    if(deleted){partIndex(stable);uuid(stable.substring(0,36));}else chunk(value);
                }else{
                    if(!Arrays.asList(DiaryJournalProjection.SECTIONS).contains(table))throw invalid();
                    stable=uuid(text(value,"id"));
                    if(!deleted&&("journals".equals(table)&&!value.isNull("unlock")||
                         "plans".equals(table)&&value.has("calendarLink")))throw invalid();
                }
                if(deleted&&value.length()!=1||!id.equals(DiaryJournalCipher.identity(circle,table,stable)))throw invalid();
                end=seq;checked.add(new Entry(id,table,stable,value,version,seq,deleted));
            }
            if(exact(page,"cursor",0,MAX_SEQ)!=end)throw invalid();
            return new Page(end,more,checked);
        }catch(Exception e){throw invalid();}
    }
    /** Validates all parts before writing to a temporary file; native installer rechecks JPEG decode. */
    static int writePhoto(String wireUUID,Iterable<Entry> parts,OutputStream to)throws Exception {
        String expected=uuid(wireUUID);
        JSONObject[] components=new JSONObject[MAX_PARTS];
        int count=0,found=0;
        for(Entry e:parts){
            if(e.deleted||!"media".equals(e.collection)||!expected.equals(text(e.value,"id")))throw invalid();
            int index=partIndex(e.stable), partsCount=(int)exact(e.value,"count",1,MAX_PARTS);
            if((count!=0&&count!=partsCount)||index>=partsCount||components[index]!=null||
                !e.stable.equals(expected+":"+index))throw invalid();
            count=partsCount;components[index]=e.value;found++;
        }
        if(found==0||found!=count)throw invalid();
        int total=0,penultimate=-1,last=-1;
        for(int i=0;i<count;i++){
            byte[] bytes=chunk(components[i]);
            if(i==0&&(bytes.length<2||(bytes[0]&255)!=0xff||(bytes[1]&255)!=0xd8))throw invalid();
            penultimate=bytes.length==1?last:(bytes[bytes.length-2]&255);
            last=bytes[bytes.length-1]&255;total+=bytes.length;
        }
        if(total<4||total>DiaryModel.MAX_IMAGE||penultimate!=0xff||last!=0xd9)throw invalid();
        for(int i=0;i<count;i++)to.write(chunk(components[i]));
        return total;
    }
}
