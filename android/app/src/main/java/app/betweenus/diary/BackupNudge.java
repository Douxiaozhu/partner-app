package app.betweenus.diary;

/** Local backup reminder policy. It stores no diary content or destination URI. */
final class BackupNudge {
    static final int DEFAULT_DAYS=30;
    private static final long DAY=86_400_000L;
    private BackupNudge(){}

    static int interval(int days){return days>=1&&days<=365?days:DEFAULT_DAYS;}
    static boolean hasContent(DiaryModel diary){
        if(diary==null)return false;
        for(String section:DiaryModel.SECTIONS)if(DiaryModel.array(diary.diary,section).length()>0)return true;
        return !DiaryModel.str(diary.profile(),"first").trim().isEmpty()||
                !DiaryModel.str(diary.profile(),"second").trim().isEmpty()||
                !DiaryModel.str(diary.profile(),"startLocalDate").isEmpty()||
                DiaryModel.time(diary.profile(),"start")!=0||!diary.usedMedia().isEmpty();
    }
    static boolean shouldPrompt(boolean enabled,boolean hasContent,long lastBackupAt,long firstContentAt,long now,int days){
        if(!enabled||!hasContent)return false;
        long baseline=Math.max(lastBackupAt,firstContentAt);
        return baseline>0&&now>=baseline&&now-baseline>=interval(days)*DAY;
    }
}
