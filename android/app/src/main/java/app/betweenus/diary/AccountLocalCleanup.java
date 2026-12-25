package app.betweenus.diary;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Arrays;
import java.util.Set;

/** Only known per-account directories and authenticated chat-scope hashes can be removed. */
final class AccountLocalCleanup {
    private AccountLocalCleanup(){}
    static boolean knownHash(String value){return value!=null&&value.matches("[A-Za-z0-9_-]{43}");}
    static boolean key(String key,String user){
        for(String name:Arrays.asList("account","profile","ai-history","cycle-v1","private-backup","chat-scope","journal-enabled"))
            if((name+":"+user).equals(key))return true;
        for(String name:Arrays.asList("chat-cache","chat-pending","circle","cycleShare","edit","journal-agree","journal-seed"))
            if(key.startsWith(name+":"+user+":"))return true;
        return false;
    }
    static String chatHash(String space,String actor,String peer)throws Exception{
        if(!SharedCipher.isID(space)||!SharedCipher.isID(actor)||!SharedCipher.isID(peer)||actor.equals(peer))return null;
        return ContactChat.fingerprint("partner-android-chat-history-v1\n"+space+"\n"+actor+"\n"+peer);
    }
    static void diary(Path root,String account)throws IOException{
        if(!account.equals(SharedCipher.username(account)))throw new IOException("Invalid account");
        IOException first=null;
        for(String group:Arrays.asList("paired-journal-v4","journal-v4-outbox","journal-live/journal-v4-outbox",
            "journal-bootstrap/journal-v4-outbox","private-date-footprints-v1")){
            try{
                Path home=root;
                for(String component:group.split("/"))home=safeDirectory(home.resolve(component));
                removeTree(home.resolve(account));
            }catch(IOException failure){if(first==null)first=failure;}
        }
        if(first!=null)throw first;
    }
    static void chat(Path root,Set<String> scopes)throws IOException{
        Path folder=safeDirectory(root.resolve("encrypted-chat-v1"));
        IOException first=null;
        for(String scope:scopes)if(knownHash(scope))
            for(String suffix:Arrays.asList(".sealed",".appended",".upload",".upload.tmp"))try{Files.deleteIfExists(folder.resolve(scope+suffix));}
            catch(IOException failure){if(first==null)first=failure;}
        if(first!=null)throw first;
    }
    private static Path safeDirectory(Path path)throws IOException{
        if(Files.isSymbolicLink(path)||(Files.exists(path,LinkOption.NOFOLLOW_LINKS)&&!Files.isDirectory(path,LinkOption.NOFOLLOW_LINKS)))
            throw new IOException("Unexpected cache directory");
        return path;
    }
    private static void removeTree(Path path)throws IOException{
        if(!Files.exists(path,LinkOption.NOFOLLOW_LINKS))return;
        Files.walkFileTree(path,new SimpleFileVisitor<Path>(){
            @Override public FileVisitResult visitFile(Path file,BasicFileAttributes attributes)throws IOException {
                Files.delete(file);return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult postVisitDirectory(Path dir,IOException failure)throws IOException{
                if(failure!=null)throw failure;
                Files.delete(dir);return FileVisitResult.CONTINUE;
            }
        });
    }
}
