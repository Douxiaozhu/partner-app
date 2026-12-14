package app.betweenus.diary;

import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.*;
import java.util.function.Function;

/** Pair-scoped, in-memory memo of canonical encrypted-media packet digests, never photo bytes. */
final class DiaryJournalMediaMemo {
    enum Check { MISS, COMPLETE, CONFLICT }
    static final class Stamp {
        final Object identity;
        final FileTime modified,created;
        final long size;
        private Stamp(Object identity,FileTime modified,FileTime created,long size){
            this.identity=identity;this.modified=modified;this.created=created;this.size=size;
        }
        static Stamp from(BasicFileAttributes a){
            // No stable inode/device identity means no fast path, even if size/mtime happen to match.
            if(a==null||!a.isRegularFile()||a.isSymbolicLink()||a.fileKey()==null||
               a.size()<=0||a.size()>DiaryModel.MAX_IMAGE)return null;
            return new Stamp(a.fileKey(),a.lastModifiedTime(),a.creationTime(),a.size());
        }
        int pieces(){return (int)((size+DiaryJournalProjection.CHUNK-1)/DiaryJournalProjection.CHUNK);}
        @Override public boolean equals(Object value){
            if(!(value instanceof Stamp))return false;
            Stamp s=(Stamp)value;
            return size==s.size&&identity.equals(s.identity)&&Objects.equals(modified,s.modified)&&Objects.equals(created,s.created);
        }
        @Override public int hashCode(){return Objects.hash(identity,modified,created,size);}
    }
    private static final class Expected {
        final String local;
        final Stamp file;
        final Map<String,String> chunks;
        Expected(String local,Stamp file,Map<String,String> chunks){
            this.local=local;this.file=file;this.chunks=new LinkedHashMap<>(chunks);
        }
    }
    private final Map<String,Expected> photos=new LinkedHashMap<>(16,.75f,true);
    private final Map<DiaryJournalInbox.Entry,String> authenticated=new WeakHashMap<>();
    void clear(){photos.clear();authenticated.clear();}
    void remember(String photo,String local,Stamp before,Stamp after,Map<String,String> expected){
        if(before==null||!before.equals(after)||before.pieces()!=expected.size())return;
        photos.put(photo,new Expected(local,before,expected));
        if(photos.size()>96)photos.remove(photos.keySet().iterator().next());
    }
    Check check(String photo,String local,Stamp stamp,Function<String,DiaryJournalInbox.Entry> lookup)throws Exception{
        Expected expected=photos.get(photo);
        if(expected==null||stamp==null||!local.equals(expected.local)||!stamp.equals(expected.file))return Check.MISS;
        boolean missing=false;
        for(Map.Entry<String,String> piece:expected.chunks.entrySet()){
            DiaryJournalInbox.Entry remote=lookup.apply(piece.getKey());
            if(remote==null){missing=true;continue;}
            if(!matches(remote,piece.getValue()))return Check.CONFLICT;
        }
        return missing?Check.MISS:Check.COMPLETE;
    }
    boolean matches(DiaryJournalInbox.Entry remote,String expected)throws Exception{
        if(remote.deleted||!"media".equals(remote.collection))return false;
        String known=authenticated.get(remote);
        if(known==null){
            known=DiaryJournalDelta.digest(new DiaryJournalProjection.Row(remote.collection,remote.stable,remote.value));
            authenticated.put(remote,known);
        }
        return expected.equals(known);
    }
}
