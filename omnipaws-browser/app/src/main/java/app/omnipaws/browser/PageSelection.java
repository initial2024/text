package app.omnipaws.browser;

/** Invoked only by the selection toolbar. Return a preview, never a command or HTML. */
final class PageSelection {
    private PageSelection() {}
    static final int MAX = 2000;
    static final String SCRIPT =
            "(function(){try{" +
            "if(window!==window.top)return null;" +
            "const s=window.getSelection();" +
            "if(!s||s.rangeCount!==1||s.isCollapsed)return null;" +
            "const r=s.getRangeAt(0),n=r.startContainer;" +
            "if(!n||n!==r.endContainer||n.nodeType!==3||n.ownerDocument!==document)return null;" +
            "const el=n.parentElement,bad='input,textarea,select,option,form,script,style,[contenteditable],[role=textbox]';" +
            "if(!el||el.isContentEditable||el.closest(bad)||!document.body.contains(n))return null;" +
            "const a=document.activeElement;" +
            "if(a&&(a.isContentEditable||a.closest(bad)))return null;" +
            "if(r.endOffset<=r.startOffset||r.endOffset-r.startOffset>" + MAX + ")return null;" +
            "return n.data.slice(r.startOffset,r.endOffset);" +
            "}catch(e){return null;}})()";

    static boolean previewable(String value) {
        if (value == null || value.length() > MAX || value.trim().isEmpty()) return false;
        for (int i = 0; i < value.length();) {
            int c = value.codePointAt(i);
            if (Character.getType(c) == Character.FORMAT || Character.getType(c) == Character.SURROGATE ||
                    (Character.isISOControl(c) && c != '\n' && c != '\r' && c != '\t')) return false;
            i += Character.charCount(c);
        }
        return true;
    }
}
