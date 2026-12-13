package app.betweenus.diary;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.util.List;
import java.util.UUID;

/** A non-exported provider can grant a camera temporary access to one new file, never to the diary. */
public final class GiftCaptureProvider extends ContentProvider {
    private static final long MAX_AGE = 24L * 60 * 60 * 1000;
    private static String authority(Context c) { return c.getPackageName()+".fileprovider"; }
    private static File dir(Context c) { return new File(c.getCacheDir(),"gift-camera"); }

    static Uri prepare(Context c) throws IOException {
        File directory=dir(c);
        if(!directory.isDirectory() && !directory.mkdirs()) throw new IOException("无法创建拍照临时文件。");
        File[] stale=directory.listFiles();
        if(stale!=null) for(File f:stale) if(System.currentTimeMillis()-f.lastModified()>MAX_AGE) f.delete();
        String token=UUID.randomUUID().toString()+".jpg";
        if(!new File(directory,token).createNewFile()) throw new IOException("无法创建拍照临时文件。");
        return new Uri.Builder().scheme("content").authority(authority(c)).appendPath(token).build();
    }
    private static File file(Context c,Uri u) throws FileNotFoundException {
        List<String> parts=u.getPathSegments();
        if(!"content".equals(u.getScheme()) || !authority(c).equals(u.getAuthority()) || parts.size()!=1
            || !parts.get(0).matches("[0-9a-f-]{36}\\.jpg")) throw new FileNotFoundException("Invalid capture URI");
        File selected=new File(dir(c),parts.get(0));
        if(!selected.isFile() || System.currentTimeMillis()-selected.lastModified()>MAX_AGE) throw new FileNotFoundException("No pending capture");
        return selected;
    }
    static boolean hasBytes(Context c,Uri u) {
        try { return file(c,u).length()>0; } catch(FileNotFoundException e) { return false; }
    }
    static void forget(Context c,Uri u) {
        if(u==null)return;
        try { file(c,u).delete(); } catch(FileNotFoundException ignored) {}
    }
    @Override public boolean onCreate(){return true;}
    @Override public String getType(Uri u){return "image/jpeg";}
    @Override public ParcelFileDescriptor openFile(Uri u,String mode) throws FileNotFoundException {
        File f=file(getContext(),u);
        if(!("r".equals(mode)||"w".equals(mode)||"wt".equals(mode)||"rw".equals(mode)||"rwt".equals(mode)))
            throw new FileNotFoundException("Unsupported capture mode");
        return ParcelFileDescriptor.open(f,ParcelFileDescriptor.parseMode(mode));
    }
    @Override public Cursor query(Uri u,String[] projection,String selection,String[] args,String order) {
        try {
            File f=file(getContext(),u);
            String[] cols=projection==null?new String[]{OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE}:projection;
            MatrixCursor result=new MatrixCursor(cols,1);
            Object[] row=new Object[cols.length];
            for(int i=0;i<cols.length;i++) if(OpenableColumns.DISPLAY_NAME.equals(cols[i]))row[i]="gift.jpg";
            else if(OpenableColumns.SIZE.equals(cols[i]))row[i]=f.length();
            result.addRow(row);return result;
        } catch(FileNotFoundException e) { return null; }
    }
    @Override public Uri insert(Uri u,ContentValues v){throw new UnsupportedOperationException();}
    @Override public int update(Uri u,ContentValues v,String s,String[] a){throw new UnsupportedOperationException();}
    @Override public int delete(Uri u,String s,String[] a){throw new UnsupportedOperationException();}
}
