package app.betweenus.diary;

/** Pure geometry shared by the Android decoder and regression tests. */
final class PhotoSizing {
    static final int LONG_EDGE=2200;
    private PhotoSizing(){}
    static int sample(int width,int height){
        int longEdge=Math.max(width,height), ratio=1;
        while(longEdge/(ratio*2L)>=LONG_EDGE)ratio*=2;
        return ratio;
    }
    static int fit(int edge,int longEdge){
        if(longEdge<=LONG_EDGE)return edge;
        return Math.max(1,(int)(((long)edge*LONG_EDGE+longEdge/2L)/longEdge));
    }
}
