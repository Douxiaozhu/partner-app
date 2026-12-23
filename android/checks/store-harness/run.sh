#!/usr/bin/env bash
# JDK host test of real storage/backup code; Android service surfaces only are stubbed.
set -euo pipefail
cd "$(dirname "$0")/../.."
: "${ORG_JSON_JAR:?Set ORG_JSON_JAR to org.json JSON-java 20240303 JAR}"
scratch="$(mktemp -d)"
trap 'rm -rf "$scratch"' EXIT
mkdir -p "$scratch/src" "$scratch/classes" "$scratch/data"
python3 - "$scratch/src" <<'PY'
from pathlib import Path
import sys
stubs={
'android/content/Context': 'public class Context { private final java.io.File root; public Context(java.io.File root){this.root=root;} public Context getApplicationContext(){return this;} public java.io.File getNoBackupFilesDir(){return root;} public java.io.File getCacheDir(){return getFilesDir();} public java.io.File getFilesDir(){java.io.File f=new java.io.File(root.getParentFile(),"files");f.mkdirs();return f;} public ContentResolver getContentResolver(){throw new UnsupportedOperationException();} }',
'android/content/ContentResolver': 'public class ContentResolver { public java.io.InputStream openInputStream(android.net.Uri uri){throw new UnsupportedOperationException();} }',
'android/net/Uri':'public class Uri {}',
'android/util/AtomicFile':'public class AtomicFile { private final java.io.File file; public AtomicFile(java.io.File f){file=f;} public java.io.FileInputStream openRead() throws java.io.IOException {return new java.io.FileInputStream(file);} }',
'android/system/OsConstants':'public class OsConstants { public static final int O_RDONLY=0,O_DIRECTORY=65536; }',
'android/system/Os':'public class Os { public static java.io.FileDescriptor open(String ignored,int flag,int mode){return new java.io.FileDescriptor();} public static void fsync(java.io.FileDescriptor ignored){} public static void close(java.io.FileDescriptor ignored){} }',
'android/graphics/BitmapFactory':'public class BitmapFactory { public static class Options { public boolean inJustDecodeBounds;public int outWidth,outHeight,inSampleSize; public String outMimeType; } public static Bitmap decodeStream(java.io.InputStream b,Object padding,Options opt){throw new UnsupportedOperationException();} public static Bitmap decodeFile(String path,Options opt){opt.outWidth=2;opt.outHeight=2;opt.outMimeType="image/jpeg";return opt.inJustDecodeBounds?null:new Bitmap();} }',
'android/graphics/Bitmap':'public class Bitmap { public enum CompressFormat {JPEG} public enum Config {ARGB_8888} public boolean hasAlpha(){return false;} public void setHasAlpha(boolean v){} public static Bitmap createBitmap(int w,int h,Config c){throw new UnsupportedOperationException();} public static Bitmap createScaledBitmap(Bitmap value,int w,int h,boolean filtered){throw new UnsupportedOperationException();} public int getWidth(){return 0;} public int getHeight(){return 0;} public void recycle(){} public boolean compress(CompressFormat f,int q,java.io.OutputStream o){throw new UnsupportedOperationException();} public static Bitmap createBitmap(Bitmap a,int x,int y,int w,int h,Matrix m,boolean f){throw new UnsupportedOperationException();} }',
'android/graphics/Canvas':'public class Canvas { public Canvas(Bitmap image){} public void drawColor(int color){} public void drawBitmap(Bitmap image,float x,float y,Object paint){} }',
'android/graphics/Color':'public class Color { public static final int WHITE=-1; }',
'android/graphics/Matrix':'public class Matrix { public void setScale(float a,float b){} public void setRotate(float deg){} public void postScale(float a,float b){} public boolean isIdentity(){return true;} }',
'android/media/ExifInterface':'public class ExifInterface { public static final String TAG_ORIENTATION="Orientation"; public ExifInterface(java.io.InputStream ignored){} public int getAttributeInt(String ignored,int d){return d;} }',
'app/betweenus/diary/ReminderReceiver':'final class ReminderReceiver { interface Snapshot { DiaryModel get() throws Exception; } static void refresh(android.content.Context c,DiaryStore disk,DiaryModel model){} static void activate(android.content.Context c,DiaryStore disk,Snapshot snapshot,String token,String circle){} static void forgetDelivery(android.content.Context c,String user,String space){} static void confirmPair(android.content.Context c,String user,String space){} static void detach(android.content.Context c,String user,boolean clear){} }',
}
for name,contents in stubs.items():
    out=Path(sys.argv[1])/(name+'.java')
    out.parent.mkdir(parents=True,exist_ok=True)
    out.write_text('package '+name.rsplit('/',1)[0].replace('/','.')+';\n'+contents+'\n')
PY
src=app/src/main/java/app/betweenus/diary
stubs=()
while IFS= read -r f; do stubs+=("$f"); done < <(find "$scratch/src" -name '*.java')
sources=("${stubs[@]}" "$src/DiaryModel.java" "$src/DiaryBackup.java" "$src/BackupCipher.java" "$src/DiaryStore.java" "$src/PhotoSizing.java" "$src/LocalCopy.java" "$src/SharedCipher.java" "$src/ReminderAuthority.java" "$src/AccountLocalCleanup.java" "$src/ContactChat.java" "$src/ChatLocation.java" checks/StoreFilesystemTest.java)
sources+=("$src/ContactLocationWire.java" "$src/DateFootprintSampler.java" "$src/AccountDetails.java"
          "$src/PrivateBackup.java" "$src/PrivateCloud.java" checks/store-harness/PrivateCloudHarness.java)
if [[ -n "${ECJ_JAR:-}" ]]; then
  java -jar "$ECJ_JAR" -17 -proc:none -nowarn -cp "$ORG_JSON_JAR" -d "$scratch/classes" "${sources[@]}"
else
  javac -encoding UTF-8 --release 17 -cp "$ORG_JSON_JAR" -d "$scratch/classes" "${sources[@]}"
fi
java -Xmx96m -cp "$scratch/classes:$ORG_JSON_JAR" app.betweenus.diary.StoreFilesystemTest "$scratch/data"
java -Xmx96m -cp "$scratch/classes:$ORG_JSON_JAR" app.betweenus.diary.PrivateCloudHarness "$scratch/backup-data"

# Separate transport and vault doubles for the real foreground journal worker.
mkdir -p "$scratch/journal"
journal=("$src"/DiaryJournal*.java "$src/JournalBinding.java" checks/store-harness/journal/JournalForegroundHarness.java)
if [[ -n "${ECJ_JAR:-}" ]]; then
  java -jar "$ECJ_JAR" -17 -proc:none -nowarn -cp "$scratch/classes:$ORG_JSON_JAR" -d "$scratch/journal" "${journal[@]}"
else
  javac -encoding UTF-8 --release 17 -cp "$scratch/classes:$ORG_JSON_JAR" -d "$scratch/journal" "${journal[@]}"
fi
java -Xmx96m -cp "$scratch/journal:$scratch/classes:$ORG_JSON_JAR" app.betweenus.diary.JournalForegroundHarness "$scratch/journal-data"
