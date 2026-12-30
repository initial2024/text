package android.widget;

/** Counts entry to the platform menu, without an actual clipboard. */
public class EditText extends android.view.View {
 public boolean attached=true,showing=true,focus=true,enabled=true;
 public boolean save=true,freeze=true,filtered;
 public int calls,autofill,ime;
 public String value="";
 public Runnable onAction=()->{};
 public EditText(android.content.Context context){}
 public android.view.inputmethod.InputConnection onCreateInputConnection(android.view.inputmethod.EditorInfo info){
  info.imeOptions=ime;return new android.view.inputmethod.InputConnection(){};
 }
 public void setSaveEnabled(boolean v){save=v;}
 public void setFreezesText(boolean v){freeze=v;}
 public void setImportantForAutofill(int v){autofill=v;}
 public void setFilterTouchesWhenObscured(boolean v){filtered=v;}
 public void setImeOptions(int v){ime=v;}
 public int getImeOptions(){return ime;}
 public void clearFocus(){}
 public void setText(String s){value=s;}
 public void setEnabled(boolean v){enabled=v;}
 public boolean isAttachedToWindow(){return attached;}
 public boolean isShown(){return showing;}
 public boolean hasWindowFocus(){return focus;}
 public boolean onTextContextMenuItem(int id){calls++;value="fake input";onAction.run();return true;}
}
