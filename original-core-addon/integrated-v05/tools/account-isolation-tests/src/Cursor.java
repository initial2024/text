package android.database;
public interface Cursor extends AutoCloseable {
 boolean moveToFirst();
 int getColumnIndex(String column);
 boolean isNull(int index);
 String getString(int index);
 long getLong(int index);
 void close();
}
