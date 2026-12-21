package com.carmaps;

/** HUD coordinates use thousandths. Never let an imported layout claim the factory display. */
final class Dashboard {
    static int side(int percent) {
        return (100-Math.max(30, Math.min(60,percent)))*5;
    }

    static int[] fit(int[] box,int percent,boolean preferRight) {
        int side=side(percent);
        long centre=2L*box[0]+box[2];
        int left=centre>1000 || (centre==1000 && preferRight) ? 1000-side : 0;
        int width=Math.max(40,Math.min(side,box[2]));
        int height=Math.max(40,Math.min(1000,box[3]));
        return new int[]{Math.max(left,Math.min(left+side-width,box[0])),
                Math.max(0, Math.min(1000-height,box[1])),width,height};
    }

    static int[] window(int preset,int split,int sw,int sh,int x,int y,int w,int h) {
        if(preset==3) return new int[]{0,0,sw,sh};
        if(preset==1 || preset==2) {
            int width=Math.max(1,sw*Math.min(75,Math.max(35,split))/100);
            return new int[]{preset==1?0:sw-width,0,width,sh};
        }
        return new int[]{x,y,w,h};
    }

    static int accent(int style,boolean bright) {
        switch(style) {
            case 1: return bright?0xFF59E6CD:0xFF00796B;
            case 2: return bright?0xFFCEB5FF:0xFF7147B8;
            case 3: return bright?0xFFFFBC88:0xFFAB4C19;
            default:return bright?0xFF64B5FF:0xFF1769C9;
        }
    }
}
