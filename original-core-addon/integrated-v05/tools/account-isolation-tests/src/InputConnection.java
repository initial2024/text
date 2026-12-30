package android.view.inputmethod;
public interface InputConnection {
 boolean commitText(CharSequence text,int position);
 CharSequence getTextBeforeCursor(int n,int flags);
 void closeConnection();
}
