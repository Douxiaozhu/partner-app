package app.betweenus.diary;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.net.Uri;
import java.io.ByteArrayOutputStream;
import java.util.Base64;

final class AccountAvatar {
    private AccountAvatar() {}

    /** Import an explicitly selected photo, apply EXIF, square-crop and discard file metadata. */
    static String encode(Context context, Uri uri) throws Exception {
        byte[] bytes=DiaryStore.picture(context,uri);
        Bitmap source=BitmapFactory.decodeByteArray(bytes,0,bytes.length);
        if (source==null) throw new IllegalArgumentException("无法读取头像。");
        try {
            int side=Math.min(source.getWidth(),source.getHeight());
            int left=(source.getWidth()-side)/2, top=(source.getHeight()-side)/2;
            int output=Math.min(320,side);
            Bitmap fitted=Bitmap.createBitmap(output,output,Bitmap.Config.ARGB_8888);
            try {
                Canvas canvas=new Canvas(fitted);
                canvas.drawColor(Color.WHITE);
                canvas.drawBitmap(source,new Rect(left,top,left+side,top+side),new Rect(0,0,output,output),
                    new Paint(Paint.FILTER_BITMAP_FLAG|Paint.DITHER_FLAG));
                try (ByteArrayOutputStream out=new ByteArrayOutputStream()) {
                    for (int quality=85;quality>=40;quality-=15) {
                        out.reset();
                        if (!fitted.compress(Bitmap.CompressFormat.JPEG,quality,out)) break;
                        if (out.size()<=AccountDetails.MAX_AVATAR/4*3)
                            return AccountDetails.checkedAvatar(Base64.getEncoder().encodeToString(out.toByteArray()));
                    }
                }
            } finally { fitted.recycle(); }
            throw new IllegalArgumentException("头像文件过大，请选择另一张照片。");
        } finally { source.recycle(); }
    }

    /** Bounds are inspected before allocating any bitmap from the network or profile cache. */
    static Bitmap decode(String avatar) {
        if (avatar==null) return null;
        try {
            byte[] bytes=Base64.getDecoder().decode(AccountDetails.checkedAvatar(avatar));
            BitmapFactory.Options bounds=new BitmapFactory.Options();
            bounds.inJustDecodeBounds=true;
            BitmapFactory.decodeByteArray(bytes,0,bytes.length,bounds);
            if (bounds.outWidth<1 || bounds.outHeight<1 || bounds.outWidth>512 || bounds.outHeight>512 ||
                !"image/jpeg".equals(bounds.outMimeType)) return null;
            return BitmapFactory.decodeByteArray(bytes,0,bytes.length);
        } catch (IllegalArgumentException e) { return null; }
    }
}
