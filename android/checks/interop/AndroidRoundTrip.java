package app.betweenus.diary;

import java.io.ByteArrayInputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Base64;

public final class AndroidRoundTrip {
    public static void main(String[] args) throws Exception {
        DiaryModel diary=DiaryModel.read(new String(Files.readAllBytes(Paths.get(args[0])),StandardCharsets.UTF_8));
        try(OutputStream out=Files.newOutputStream(Paths.get(args[1]))){
            DiaryBackup.write(diary,out,key->new ByteArrayInputStream(Base64.getDecoder().decode(diary.media.optString(key))));
        }
    }
}
