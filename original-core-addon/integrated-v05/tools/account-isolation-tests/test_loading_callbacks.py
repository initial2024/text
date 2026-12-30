#!/usr/bin/env python3
"""Compile the real progress indicator with a deterministic JVM view queue."""
from pathlib import Path
import subprocess
import tempfile

SOURCE = (Path(__file__).resolve().parents[2] / "library/src/main/java"
          / "com/omnigate/integrated/GeckoLoadIndicator.java")

STUBS = {
    "android.R": """public class R {
        public static class attr { public static int progressBarStyleHorizontal; }
    }""",
    "android.content.Context": """public class Context {
        public float density = 1;
        public Context getResources(){return this;}
        public Context getDisplayMetrics(){return this;}
    }""",
    "android.content.res.ColorStateList": """public class ColorStateList {
        public static ColorStateList valueOf(int c){return new ColorStateList();}
    }""",
    "android.view.Gravity": "public class Gravity { public static final int TOP=48, CENTER=17; }",
    "android.view.View": """public class View {
        public static final int VISIBLE=0, GONE=8, IMPORTANT_FOR_ACCESSIBILITY_NO=2;
        public int visibility;
        public String description;
        public void setVisibility(int v){visibility=v;}
        public void setContentDescription(String s){description=s;}
        public void setClickable(boolean b){}
        public void setFocusable(boolean b){}
    }""",
    "android.widget.FrameLayout": """public class FrameLayout {
        public LinearLayout panel;
        public static class LayoutParams { public LayoutParams(int a,int b,int c){} }
        public void addView(LinearLayout view,LayoutParams params){panel=view;}
    }""",
    "android.widget.LinearLayout": """public class LinearLayout extends android.view.View {
        public LinearLayout(android.content.Context c){}
        public TextView label;
        public ProgressBar bar;
        public static final int VERTICAL=1;
        public static class LayoutParams { public LayoutParams(int a,int b){} }
        public void addView(TextView v,LayoutParams p){label=v;}
        public void addView(ProgressBar v,LayoutParams p){bar=v;}
        public void setOrientation(int o){}
        public void setBackgroundColor(int c){}
        public void setPadding(int a,int b,int c,int d){}
        public void setElevation(float e){}
        public void bringToFront(){}
    }""",
    "android.widget.TextView": """public class TextView extends android.view.View {
        public String text;
        public TextView(android.content.Context c){}
        public void setText(String s){text=s;}
        public void setTextSize(float s){}
        public void setGravity(int g){}
        public void setTextColor(int c){}
        public void setImportantForAccessibility(int x){}
    }""",
    "android.widget.ProgressBar": """
    import android.content.res.ColorStateList;
    import java.util.ArrayDeque;
    public class ProgressBar extends android.view.View {
        public ProgressBar(android.content.Context c,Object unused,int style){}
        public boolean indeterminate;
        public int progress;
        public void setMax(int n){}
        public void setProgressTintList(ColorStateList c){}
        public void setIndeterminateTintList(ColorStateList c){}
        public void setProgressBackgroundTintList(ColorStateList c){}
        public void setIndeterminate(boolean b){indeterminate=b;}
        public boolean isIndeterminate(){return indeterminate;}
        public void setProgress(int n){progress=n;}

        record Item(long due,Runnable action){}
        long now;
        public int peak, fired;
        final ArrayDeque<Item> queue = new ArrayDeque<>();
        public boolean postDelayed(Runnable action,long delay){
            if(delay!=15000)throw new AssertionError("timeout changed");
            queue.addLast(new Item(now+delay,action));
            peak=Math.max(peak,queue.size());
            return true;
        }
        public boolean removeCallbacks(Runnable action){
            return queue.removeIf(item -> item.action()==action);
        }
        public int pending(){return queue.size();}
        public Runnable dequeue(){return queue.removeFirst().action();}
        public void advance(long millis){
            now+=millis;
            while(!queue.isEmpty() && queue.getFirst().due()<=now){
                fired++;
                dequeue().run();
            }
        }
    }""",
}

TEST = """
package com.omnigate.integrated;
import static android.view.View.*;
import android.widget.*;

public class IndicatorTest {
    static void check(boolean ok,String message){
        if(!ok)throw new AssertionError(message);
    }
    public static void main(String[] args){
        FrameLayout parent=new FrameLayout();
        GeckoLoadIndicator ui=new GeckoLoadIndicator(new android.content.Context(),parent);
        LinearLayout panel=parent.panel;
        ProgressBar bar=panel.bar;
        Object a=new Object(),b=new Object();
        check(panel.visibility==GONE && bar.visibility==GONE,"initially hidden");

        for(int i=0;i<1000;i++)ui.request(new Object());
        int burst=bar.pending();
        ui.clear();
        int cleared=bar.pending();
        bar.advance(15000);
        int expired=bar.fired;
        check(panel.visibility==GONE && bar.visibility==GONE,"clear and expiry");

        ui.request(a);
        bar.advance(14999);
        ui.request(a);
        bar.advance(1);
        ui.request(null);
        ui.start(null);
        ui.stop(b);
        ui.progress(b,45);
        ui.progress(a,-1);
        ui.progress(a,101);
        bar.advance(14998);
        check(panel.visibility==VISIBLE && bar.visibility==VISIBLE && bar.isIndeterminate()
              && "网页加载中…".equals(panel.label.text),"request deadline or wrong owner");
        bar.advance(1);
        check(panel.visibility==GONE && bar.visibility==GONE && !bar.isIndeterminate()
              && panel.label.text.isEmpty() && bar.progress==0,"request timeout at 15000ms");

        ui.request(a);
        Runnable old=bar.dequeue();
        ui.request(a);
        old.run();
        check(bar.pending()==1 && panel.visibility==VISIBLE,"dequeued same-owner timeout");
        old=bar.dequeue();
        ui.request(b);
        old.run();
        check(bar.pending()==1 && panel.visibility==VISIBLE,"dequeued after switch");
        ui.start(b);
        int started=bar.pending();
        bar.advance(15000);
        check(panel.visibility==VISIBLE && bar.isIndeterminate(),"real page start must persist");
        ui.stop(b);

        ui.request(a);
        ui.progress(a,42);
        int progress=bar.pending();
        bar.advance(15000);
        check(panel.visibility==VISIBLE && !bar.isIndeterminate() && bar.progress==42
              && "网页加载 42%".equals(panel.label.text)
              && panel.label.text.equals(bar.description),"real progress must persist");
        ui.stop(a);
        ui.request(b);
        old=bar.dequeue();
        ui.clear();
        old.run();
        check(panel.visibility==GONE && bar.pending()==0,"dequeued after clear");

        System.out.printf("JVM_FAKE_VIEW requests=1000 burst=%d peak=%d after_clear=%d fired_after_clear=%d "
            +"after_start=%d after_progress=%d timeout_ms=15000 UI_BEHAVIOR=PASS ANDROID=NOT_TESTED%n",
            burst,bar.peak,cleared,expired,started,progress);
        check(burst==1 && bar.peak==1 && cleared==0 && expired==0 && started==0 && progress==0,
              "obsolete callbacks retained");

        ui.request(a);
        ui.request(b);
        ui.stop(a);
        ui.progress(a,100);
        check(bar.pending()==1 && panel.visibility==VISIBLE && bar.isIndeterminate(),
              "old owner must not cancel new timeout");
        ui.stop(b);
        check(bar.pending()==0 && bar.visibility==GONE && panel.visibility==GONE,
              "matching stop cancels timeout");

        for(int percent:new int[]{0,100}){
            ui.request(a);
            ui.progress(a,percent);
            check(bar.pending()==0 && bar.progress==percent && !bar.isIndeterminate(),
                  "valid progress boundary");
            bar.advance(15000);
            check(panel.visibility==VISIBLE && panel.label.text.equals(bar.description),
                  "real progress must outlive request timeout");
            ui.clear();
        }
        System.out.println("JVM_PROGRESS_VALID_BOUNDARIES_AND_OWNER_STOP=PASS");
    }
}
"""


def main():
    with tempfile.TemporaryDirectory(prefix="indicator-jvm-") as folder:
        root = Path(folder)
        for qualified, body in STUBS.items():
            package, name = qualified.rsplit(".", 1)
            (root / (name + ".java")).write_text("package " + package + ";\n" + body, encoding="utf-8")
        (root / "IndicatorTest.java").write_text(TEST, encoding="utf-8")
        subprocess.run(["javac", "-proc:none", "-encoding", "UTF-8", "-d", root,
                        SOURCE, *root.glob("*.java")], check=True)
        subprocess.run(["java", "-cp", root, "com.omnigate.integrated.IndicatorTest"], check=True)


if __name__ == "__main__":
    main()
