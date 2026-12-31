package com.omnigate.integrated;

import java.util.Arrays;

/** Ephemeral, bounded attachment. Never writes image bytes or API credentials to disk. */
public final class OverlayAttachmentDraft {
    private static byte[] content;
    private static String fileName;
    private static String mime;
    private static String status = "未选择文件";
    private static final String DEFAULT_PROMPT="请描述附件内容。";
    private static MainAccountRequestGuard.ScopedText prompt;
    private static int revision;
    private static String reply="";
    private static int replySourceChars=0;
    private static boolean replyTruncated=false;
    private static final int MAX_REPLY_CHARS=65536;
    private OverlayAttachmentDraft() {}

    private static String pending;
    private static MainAccountRequestGuard.Ticket pendingOwner,owner;
    private static long generation;

    // Resolving native ownership can wait on the UI thread. Check outside
    // the monitor, then discard work superseded during that check.
    private static synchronized long version(){return generation;}
    static String beginPick(MainAccountRequestGuard.Binding binding){
        long before=version();
        if(binding==null||!binding.current())return null;
        synchronized(OverlayAttachmentDraft.class){
            if(before!=generation)return null;
            pending=java.util.UUID.randomUUID().toString();
            pendingOwner=new MainAccountRequestGuard.Ticket(binding);
            generation++;
            return pending;
        }
    }
    static boolean validPick(String token){
        MainAccountRequestGuard.Ticket ticket;
        synchronized(OverlayAttachmentDraft.class){
            if(token==null||!token.equals(pending))return false;
            ticket=pendingOwner;
        }
        return ticket.current()&&pending(token);
    }
    static synchronized boolean pending(String token){return token!=null&&token.equals(pending);}
    static boolean markReading(String token){
        if(!validPick(token))return false;
        synchronized(OverlayAttachmentDraft.class){
            if(!pending(token))return false;
            report("正在读取选中的文件…");
            return true;
        }
    }
    static synchronized void cancelPick(String token,String message){
        if(token==null||!token.equals(pending))return;
        pending=null;pendingOwner=null;report(message);
    }
    static boolean select(String token,byte[] data,String name,String type){
        if(!validPick(token))return false;
        synchronized(OverlayAttachmentDraft.class){
            if(!pending(token))return false;
            replace(data,name,type);
            owner=pendingOwner;
            pending=null;pendingOwner=null;
            generation++;
            return true;
        }
    }
    static final class Submission {
        final byte[] bytes;
        final String name,type,question;
        final long version;
        private final MainAccountRequestGuard.Ticket ticket;
        private Submission(MainAccountRequestGuard.Binding binding){
            ticket=owner;
            bytes=Arrays.copyOf(content,content.length);
            name=fileName;type=mime;question=promptLocked(binding);version=generation;
        }
        boolean current(){
            synchronized(OverlayAttachmentDraft.class){return version==generation&&pending==null;}
        }
        boolean publish(String answer,String evidence){
            if(!ticket.current())return false;
            synchronized(OverlayAttachmentDraft.class){
                if(!current())return false;
                setReply(answer);
                OverlayTextClient.presentAttachmentReply(answer,evidence,owner);
                return true;
            }
        }
        void report(String message){
            if(!ticket.current())return;
            synchronized(OverlayAttachmentDraft.class){
                if(current())OverlayAttachmentDraft.report(message);
            }
        }
    }
    static Submission snapshot(MainAccountRequestGuard.Binding binding){
        long before=version();
        if(binding==null||!binding.current())return null;
        synchronized(OverlayAttachmentDraft.class){
            if(before!=generation||content==null||pending!=null||owner==null||!owner.matches(binding))
                return null;
            OverlayTextClient.forgetAttachmentReply(owner);
            setReply("");
            return new Submission(binding);
        }
    }
    private static void replace(byte[] data, String name, String type) {
        if (data == null || data.length == 0 || data.length > 8*1024*1024)
            throw new IllegalArgumentException("Only nonempty files up to 8 MiB");
        clearBytes();
        content = Arrays.copyOf(data, data.length);
        fileName = name == null || name.trim().isEmpty() ? "attachment" : name;
        mime = type == null || type.trim().isEmpty() ? "application/octet-stream" : type;
        reply=""; replySourceChars=0; replyTruncated=false;
        status = "已选：" + fileName + " · " + content.length + " 字节";
        revision++;
    }

    private static void clearBytes() {
        OverlayTextClient.forgetAttachmentReply(owner);
        if (content != null) Arrays.fill(content, (byte)0);
        content = null;
    }
    public static synchronized void clear() {
        clearBytes();
        generation++;
        pending=null;pendingOwner=null;owner=null;prompt=null;
        fileName=null; mime=null; status="未选择文件";
        reply=""; replySourceChars=0; replyTruncated=false; revision++;
    }
    public static String status(){
        MainAccountRequestGuard.Ticket ticket;
        synchronized(OverlayAttachmentDraft.class){ticket=owner;}
        boolean valid=ticket==null||ticket.current();
        synchronized(OverlayAttachmentDraft.class){
            return valid&&owner==ticket?status:"附件属于上一会话，请重新选择";
        }
    }
    public static synchronized int revision() { return revision; }
    public static synchronized void report(String s) {
        status = s; revision++;
    }
    public static String reply(){
        MainAccountRequestGuard.Ticket ticket;
        synchronized(OverlayAttachmentDraft.class){ticket=owner;}
        return replyFor(ticket);
    }
    // A previous text-tab attachment pointer cannot read a newly selected file.
    static String replyFor(MainAccountRequestGuard.Ticket ticket){
        if(ticket==null||!ticket.current())return "";
        synchronized(OverlayAttachmentDraft.class){return ticket==owner?reply:"";}
    }
    static final class ReplyInfo {
        final int source,stored;
        final boolean truncated;
        ReplyInfo(int source,int stored,boolean truncated){
            this.source=source;this.stored=stored;this.truncated=truncated;
        }
    }
    private static final ReplyInfo EMPTY_INFO=new ReplyInfo(0,0,false);
    // Used by the owner-bound submission while holding the draft lock.
    // Never perform native/UI ownership lookups while holding this monitor.
    static synchronized ReplyInfo metadataFor(MainAccountRequestGuard.Ticket ticket){
        return ticket!=null&&ticket==owner
            ?new ReplyInfo(replySourceChars,reply.length(),replyTruncated):EMPTY_INFO;
    }
    private static ReplyInfo currentMetadata(){
        MainAccountRequestGuard.Ticket ticket;
        synchronized(OverlayAttachmentDraft.class){ticket=owner;}
        return ticket!=null&&ticket.current()?metadataFor(ticket):EMPTY_INFO;
    }
    public static int replySourceChars() { return currentMetadata().source; }
    public static int replyStoredChars() { return currentMetadata().stored; }
    public static boolean replyTruncated() { return currentMetadata().truncated; }
    /** Keep complete recoverable text up to a clearly reported safety bound;
     * never quietly cut a reply at 16k or 8k characters.
     */
    private static void setReply(String answer) {
        String source=answer==null?"":answer;
        replySourceChars=source.length();
        int length=Math.min(replySourceChars,MAX_REPLY_CHARS);
        if(length>0 && length<replySourceChars &&
                Character.isHighSurrogate(source.charAt(length-1)))length--;
        reply=source.substring(0,length);
        replyTruncated=length<replySourceChars;
        revision++;
    }
    private static String promptLocked(MainAccountRequestGuard.Binding binding) {
        return prompt==null?DEFAULT_PROMPT:prompt.read(binding,DEFAULT_PROMPT);
    }
    static String prompt(MainAccountRequestGuard.Binding binding) {
        if(binding==null||!binding.current())return DEFAULT_PROMPT;
        synchronized(OverlayAttachmentDraft.class){return promptLocked(binding);}
    }
    static void setPrompt(String s,MainAccountRequestGuard.Ticket editor) {
        MainAccountRequestGuard.ScopedText previous;
        long before;
        synchronized(OverlayAttachmentDraft.class){previous=prompt;before=generation;}
        if(s==null||editor==null||!editor.current())return;
        synchronized(OverlayAttachmentDraft.class){
            if(previous!=prompt||before!=generation)return;
            prompt=new MainAccountRequestGuard.ScopedText(editor,s.substring(0,Math.min(s.length(),1200)));
        }
    }
}
