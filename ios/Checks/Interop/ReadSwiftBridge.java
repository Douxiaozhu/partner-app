package app.betweenus.diary;
import java.nio.file.*;
import static app.betweenus.diary.DiaryModel.*;
public class ReadSwiftBridge {
    public static void main(String[] a) throws Exception {
        DiaryModel m=DiaryModel.read(Files.readString(Path.of(a[0])));
        if(!FORMAT.equals(str(m.root,"format")) || m.root.optInt("version")!=3 ||
           m.archivedAt()!=1768127057789L || time(m.list("dates").get(0),"when")!=1768123456789L ||
           time(m.list("dates").get(0),"dateEnd")!=1768127056789L ||
           !m.list("dates").get(0).optBoolean("expenseReminder") ||
           !"0.000001".equals(str(m.list("expensesV2").get(0),"amount")) ||
           m.usedMedia().size()!=1 || array(m.list("expensesV2").get(0),"photos").length()!=1)
            throw new AssertionError("Swift-generated JSON parsed incorrectly");
        System.out.println("PASS: native Android parser accepted Swift export as v3 with exact epoch, gift image, decimal string and archive.");
    }
}
