package com.omnigate.integrated;

import android.app.Activity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;

/** Robolectric 4.14.1 + JUnit 4.13.2. Real Android Views; no Gecko, account or network. */
@RunWith(RobolectricTestRunner.class)
@Config(manifest=Config.NONE, sdk={34,35}, qualifiers="w360dp-h800dp-xhdpi")
public class BrowserViewportAndroidTest {
    private static Object field(Object instance,String name) throws Exception {
        Field f=instance.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(instance);
    }
    private static void measure(View view,int w,int h) {
        view.measure(View.MeasureSpec.makeMeasureSpec(w,View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(h,View.MeasureSpec.EXACTLY));
        view.layout(0,0,w,h);
    }

    private void checkLayout(String provider,int slot) throws Exception {
        Activity a=Robolectric.buildActivity(Activity.class).setup().get();
        Constructor<IsolatedGeckoBrowser> ctor=IsolatedGeckoBrowser.class
                .getDeclaredConstructor(Activity.class,String.class,int.class);
        ctor.setAccessible(true);
        Object browser=ctor.newInstance(a,provider,slot);
        LinearLayout root=(LinearLayout)field(browser,"root");
        FrameLayout display=(FrameLayout)field(browser,"display");
        Button toggle=(Button)field(browser,"toolsToggle");
        ScrollView panel=(ScrollView)field(browser,"toolsPanel");
        Button account=(Button)field(browser,"accountChip");
        LinearLayout footer=(LinearLayout)root.getChildAt(root.getChildCount()-1);
        Button fullscreen=(Button)footer.getChildAt(3);
        assertEquals(2f,a.getResources().getDisplayMetrics().density,0.01f);
        assertEquals(5,footer.getChildCount());
        assertEquals("全屏",fullscreen.getText().toString());
        View document=new View(a);
        display.addView(document,0,new FrameLayout.LayoutParams(-1,-1));
        root.setPadding(0,48,0,48); // synthetic system insets, not device data
        for (int[] size:new int[][]{{720,1600},{640,960},{1600,720},{720,540},{921,2048}}) {
            int w=size[0],h=size[1];
            measure(root,w,h);
            int available=h-96-240;
            assertEquals(View.GONE,panel.getVisibility());
            assertEquals(available,display.getHeight());
            assertEquals(w,display.getWidth());
            assertTrue(((View)field(browser,"siteChip")).getWidth()>96);
            assertEquals(available,document.getHeight());
            assertTrue((slot<0?account:toggle).performClick());
            measure(root,w,h);
            assertEquals(View.VISIBLE,panel.getVisibility());
            assertTrue(panel.getHeight()>0 && panel.getHeight()<=640);
            assertTrue(display.getHeight()>=available/2);
            assertEquals(available,display.getHeight()+panel.getHeight());
            assertTrue(panel.getChildAt(0).getHeight()>=panel.getHeight());
            System.out.println("FRAME "+provider+" "+slot+" "+w+"x"+h+
                    " default="+available+" expanded="+display.getHeight());
            assertTrue(fullscreen.performClick());
            measure(root,w,h);
            assertEquals(View.GONE,panel.getVisibility());
            assertEquals(h-96,display.getHeight()); // no synthetic system-bar dispatch
            java.lang.reflect.Method restore=IsolatedGeckoBrowser.class
                    .getDeclaredMethod("setFullscreen",boolean.class);
            restore.setAccessible(true);
            restore.invoke(browser,false);
            measure(root,w,h);
            assertEquals(View.VISIBLE,panel.getVisibility());
            assertTrue(toggle.performClick());
            measure(root,w,h);
            assertEquals(available,display.getHeight());
            assertSame(display,document.getParent());
            assertNull(field(browser,"session"));
        }
        a.finish();
    }
    @Test public void normal() throws Exception { checkLayout("chatgpt",0); }
    @Test public void webOnly() throws Exception { checkLayout("claude",1); }
    @Test public void privateGuest() throws Exception { checkLayout("grok",-1); }
}
