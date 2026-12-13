package app.betweenus.diary;

public final class BackupNudgeTest {
    private static int checks;
    private static void verify(boolean b){if(!b)throw new AssertionError("Backup prompt case "+(checks+1));checks++;}
    public static void main(String[] args){
        final long DAY=86400000L,start=1709164800000L;
        DiaryModel diary=new DiaryModel();
        verify(!BackupNudge.hasContent(diary));
        diary.save("plans",DiaryModel.object("id",DiaryModel.id(),"title","Plan"));
        verify(BackupNudge.hasContent(diary));
        verify(!BackupNudge.shouldPrompt(false,true,0,start,start+90*DAY,30));
        verify(!BackupNudge.shouldPrompt(true,false,0,start,start+90*DAY,30));
        verify(!BackupNudge.shouldPrompt(true,true,0,0,start+90*DAY,30));
        verify(!BackupNudge.shouldPrompt(true,true,0,start,start+30*DAY-1,30));
        verify(BackupNudge.shouldPrompt(true,true,0,start,start+30*DAY,30));
        verify(!BackupNudge.shouldPrompt(true,true,start+20*DAY,start,start+35*DAY,30));
        verify(BackupNudge.shouldPrompt(true,true,start+5*DAY,start,start+12*DAY,7));
        verify(!BackupNudge.shouldPrompt(true,true,start+20*DAY,start,start+15*DAY,7));
        verify(BackupNudge.interval(0)==30&&BackupNudge.interval(366)==30);
        verify(BackupNudge.interval(1)==1&&BackupNudge.interval(365)==365);
        System.out.println(checks+" backup nudge checks passed");
    }
}
