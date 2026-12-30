package org.mozilla.geckoview;
public final class GeckoSession {
 public static class Settings {
  public String id;
  public Boolean mode;
  public String getContextId(){return id;}
  public Boolean getUsePrivateMode(){return mode;}
 }
 public boolean open=true;
 public boolean isOpen(){return open;}
 private final Settings settings=new Settings();
 public Settings getSettings(){return settings;}
 public interface ContentDelegate { void onExternalResponse(Object s,Object r); }
 public interface PromptDelegate {
  class FilePrompt {
   public static final class Type { public static final int SINGLE=0,MULTIPLE=1,FOLDER=2; }
   public int type=1;
   public String[] mimeTypes={"text/plain"};
   public String dismiss(){return "dismissed";}
   public String confirm(android.content.Context c,android.net.Uri u){return "confirmed";}
   public String confirm(android.content.Context c,android.net.Uri[] u){return "confirmed";}
  }
  GeckoResult onFilePrompt(Object s,FilePrompt p);
 }
 private PromptDelegate prompt;
 private ContentDelegate content;
 public void setPromptDelegate(PromptDelegate p){prompt=p;}
 public PromptDelegate getPromptDelegate(){return prompt;}
 public void setContentDelegate(ContentDelegate d){content=d;}
 public ContentDelegate getContentDelegate(){return content;}
}
