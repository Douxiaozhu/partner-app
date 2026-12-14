package app.betweenus.diary;

/** Pixel layout for one photo or an offset deck of two/three within the measured chat bubble. */
final class PhotoStackGeometry {
    final int width,height,cardWidth,cardHeight,count,stepX,stepY;
    PhotoStackGeometry(int width,int height,int photos,int desiredX,int desiredY){
        this.width=Math.max(1,width);this.height=Math.max(1,height);
        count=Math.max(1,Math.min(3,photos));
        stepX=count==1?0:Math.min(Math.max(0,desiredX),this.width/(count+3));
        stepY=count==1?0:Math.min(Math.max(0,desiredY),this.height/(count+3));
        cardWidth=this.width-stepX*(count-1);
        cardHeight=this.height-stepY*(count-1);
    }
    int left(int index,boolean rtl){return rtl?width-cardWidth-stepX*index:stepX*index;}
    int top(int index){return stepY*index;}
}
