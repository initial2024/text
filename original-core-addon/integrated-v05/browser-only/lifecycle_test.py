#!/usr/bin/env python3
"""Load the actual SDK-compiled provider and callback classes on a synthetic JVM.

Only Android lifecycle objects and the four unrelated initialization hooks plus
language sync are recorders. No gateway implementation, settings store or live
browser is provided. A missing gateway reference must fail class loading.
"""
from pathlib import Path
import os
import subprocess
import sys
import tempfile

SOURCES = {
    "android.content.Context": """
        public class Context {
            public Context getApplicationContext(){ return this; }
            public ComponentName startForegroundService(Intent i){throw new AssertionError("fgs");}
            public ComponentName startService(Intent i){throw new AssertionError("service");}
        }""",
    "android.content.ContentProvider": """
        public class ContentProvider {
            public static Context context;
            public Context getContext(){return context;}
        }""",
    "android.app.Application": """
        public class Application extends android.content.Context {
            public interface ActivityLifecycleCallbacks {
                void onActivityCreated(Activity a, android.os.Bundle b);
                void onActivityStarted(Activity a);
                void onActivityResumed(Activity a);
                void onActivityPaused(Activity a);
                void onActivityStopped(Activity a);
                void onActivitySaveInstanceState(Activity a, android.os.Bundle b);
                void onActivityDestroyed(Activity a);
            }
            public ActivityLifecycleCallbacks registered;
            public void registerActivityLifecycleCallbacks(ActivityLifecycleCallbacks callback){
                if(registered!=null) throw new AssertionError("duplicate registration");
                registered=callback;
            }
        }""",
    "android.app.Activity": "public class Activity extends android.content.Context {}",
    "com.deepseek2.app.ui.MainActivity": "public class MainActivity extends android.app.Activity {}",
    "com.deepseek2.app.ui.ProviderActivity": "public class ProviderActivity extends android.app.Activity {}",
    "com.omnigate.integrated.Lifecycle": """
        import android.app.*;
        import android.content.*;
        class CompatSettingsActivity extends Activity {}
        class OmniGateHomeActivity extends Activity {}
        class AccountBrowserStore {static void scheduleProtection(Context c){Lifecycle.events+="P";}}
        class GuestFileLease {static void start(Context c){Lifecycle.events+="G";}}
        class GeckoSharedWebTimeZone {static void applyAtAppBootstrap(Context c){Lifecycle.events+="Z";}}
        class OmniGateAppLanguage {static void register(Context c){Lifecycle.events+="L";}}
        class OmniGateBrowserLanguage {static boolean syncIfExisting(Context c){
            Lifecycle.synced++;return false;
        }}
        public class Lifecycle {
            static String events="";
            static int synced;
            public static void main(String[] args){
                var provider=new CompatBootstrapProvider();
                if(provider.onCreate())throw new AssertionError("missing context");
                var app=new Application();
                ContentProvider.context=app;
                if(!provider.onCreate()||!events.equals("PGZL")||app.registered==null)
                    throw new AssertionError("startup contracts");
                Activity[] pages={new OmniGateHomeActivity(),new CompatSettingsActivity(),
                    new com.deepseek2.app.ui.MainActivity(),new com.deepseek2.app.ui.ProviderActivity(),
                    new Activity()};
                for(int i=0;i<50;i++) for(Activity page:pages){
                    var sink=app.registered;
                    sink.onActivityCreated(page,null);
                    sink.onActivityStarted(page);
                    sink.onActivityResumed(page);
                    sink.onActivityPaused(page);
                    sink.onActivityStopped(page);
                    sink.onActivityDestroyed(page);
                }
                if(synced!=200||!events.equals("PGZL"))throw new AssertionError("unexpected callbacks");
                System.out.println("PROVIDER_JVM PASS cycles=250 language=200 ANDROID=NOT_TESTED");
            }
        }"""
}


def run(classes, sdk):
    with tempfile.TemporaryDirectory() as tmp:
        sources = []
        for name, body in SOURCES.items():
            package, cls = name.rsplit(".", 1)
            file = Path(tmp) / (cls + ".java")
            file.write_text("package " + package + ";\n" + body)
            sources.append(file)
        cp = os.pathsep.join((classes, sdk))
        subprocess.run(["javac", "-proc:none", "-cp", cp, "-d", tmp, *sources], check=True)
        command = ["java", "-Xverify:all", "-cp", tmp + os.pathsep + cp,
                   "com.omnigate.integrated.Lifecycle"]
        subprocess.run(command, check=True, timeout=30)


if __name__ == "__main__":
    run(*sys.argv[1:])
