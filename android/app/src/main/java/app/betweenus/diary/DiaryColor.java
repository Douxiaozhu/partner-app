package app.betweenus.diary;

/** Matches the ten iPhone themes; preference IDs are stable across Android upgrades. */
enum DiaryColor {
    ROSE("rose","玫瑰粉",0xFFBD4774,0xFFFFEDE8,0xFFF2BCD6,0xFF632945),
    LAVENDER("lavender","薰衣草紫",0xFF7850A8,0xFFFAEBFC,0xFFC9C2F5,0xFF4A2E63),
    AMBER("amber","蜜桃橙",0xFFBC593B,0xFFFFF0CF,0xFFFABFB8,0xFF663036),
    BLUE("blue","海盐蓝",0xFF2A709D,0xFFEDF9FF,0xFFB6D6F2,0xFF173D60),
    GREEN("green","薄荷绿",0xFF33775F,0xFFEFFAF1,0xFFAEE2C5,0xFF194D3A),
    BERRY("berry","莓果红",0xFFA63C57,0xFFFFF0F1,0xFFE7A3B7,0xFF63213A),
    NIGHT("night","夜空蓝",0xFF4A5BA2,0xFF293156,0xFF45518C,0xFFF6F3FF),
    MILK_TEA("milk-tea","奶茶棕",0xFF896047,0xFFFBF2E6,0xFFDDBA9E,0xFF5B3728),
    TEAL("teal","湖水青",0xFF28737C,0xFFE7FAF8,0xFFA5DAD9,0xFF184951),
    GRAPHITE("graphite","石墨灰",0xFF566273,0xFFEFF2F6,0xFFC1CCD9,0xFF283748);

    final String id,title;
    final int primary,cardStart,cardEnd,cardInk;

    DiaryColor(String id,String title,int primary,int cardStart,int cardEnd,int cardInk){
        this.id=id;this.title=title;this.primary=primary;this.cardStart=cardStart;this.cardEnd=cardEnd;this.cardInk=cardInk;
    }

    static DiaryColor fromId(String stored){
        for(DiaryColor value:values())if(value.id.equals(stored)||value.title.equals(stored))return value;
        return ROSE;
    }

    int accent(boolean night){return night?mix(primary,0xFFFFFFFF,0.46):primary;}
    // Small text may be on a tinted surface, where the exact display swatch is too low-contrast.
    int text(boolean night){return night?accent(true):mix(primary,0xFF000000,0.13);}
    int surface(boolean night){return mix(night?0xFF2C2C2E:0xFFFFFFFF,accent(night),0.12);}
    int[] previewGradient(boolean night){
        return night?new int[]{mix(0xFF1C1C1E,primary,0.20),mix(0xFF1C1C1E,primary,0.45)}:new int[]{cardStart,cardEnd};
    }

    static int mix(int base,int over,double share){
        int rgb=0xFF000000;
        for(int shift=0;shift<=16;shift+=8){
            int first=(base>>shift)&255,second=(over>>shift)&255;
            rgb|=((int)Math.round(first+(second-first)*share))<<shift;
        }
        return rgb;
    }
}
