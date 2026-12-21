package com.carmaps;

import org.junit.Test;
import static org.junit.Assert.*;

public class DashboardTest {
    @Test public void everySavedBoxFitsBesideFactorySpeedometer() {
        for(int width:new int[]{0,30,37,60,100})
            for(int x=-200;x<=1200;x+=13)
                for(int w:new int[]{0,70,400,1000,9999}) {
                    int[] b=Dashboard.fit(new int[]{x,850,w,250},width,false);
                    int side=Dashboard.side(width);
                    assertTrue(b[0]>=0 && b[0]+b[2]<=1000);
                    assertTrue(b[0]+b[2]<=side || b[0]>=1000-side);
                    assertTrue(b[1]+b[3]<=1000);
                    assertArrayEquals(b,Dashboard.fit(b,width,false));
                }
    }
    @Test public void centredLegacyPanelsChooseOppositeSides() {
        int[] old={0,0,1000,1000};
        assertEquals(0,Dashboard.fit(old,30,false)[0]);
        assertEquals(650,Dashboard.fit(old,30,true)[0]);
        assertEquals(350,Dashboard.side(0));
        assertEquals(200,Dashboard.side(100));
    }
    @Test public void splitAndFullScreenPreserveFloatingBounds(){
        int[][] expected={{12,18,400,600},{0,0,640,900},{960,0,640,900},{0,0,1600,900}};
        for(int i:new int[]{0,1,2,3,0})assertArrayEquals(expected[i],Dashboard.window(i,40,1600,900,12,18,400,600));
    }
}
