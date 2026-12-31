package com.omnigate.integrated;

import android.app.Activity;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;

/** Transparent one-shot SAF picker. Keeps underlying GeckoView activity alive. */
public final class OverlayDocumentPickerActivity extends Activity {
    private static final int PICK = 940;
    private static final int LIMIT = 8 * 1024 * 1024;
    static final String TOKEN="omnigate.overlay.picker";
    private String token;
    private boolean started,received;

    @Override protected void onCreate(Bundle state) {
        setTheme(android.R.style.Theme_Translucent_NoTitleBar);
        super.onCreate(state);
        token=getIntent().getStringExtra(TOKEN);
        if(!OverlayAttachmentDraft.validPick(token)){finish();return;}
        started = state != null && state.getBoolean("started", false);
        if (started) return;
        started = true;
        try {
            Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            pick.addCategory(Intent.CATEGORY_OPENABLE);
            pick.setType("*/*");
            pick.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivityForResult(pick, PICK);
        } catch (RuntimeException e) {
            OverlayAttachmentDraft.cancelPick(token,"无法打开系统文件选择器：" + e.getClass().getSimpleName());
            finish();
        }
    }

    @Override protected void onDestroy(){
        if(isFinishing())OverlayAttachmentDraft.cancelPick(token,"文件选择已结束");
        super.onDestroy();
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        out.putBoolean("started", started);
        super.onSaveInstanceState(out);
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if(request!=PICK||received)return;
        received=true;
        if(!OverlayAttachmentDraft.validPick(token)){finish();return;}
        if (result != RESULT_OK || data == null || data.getData() == null) {
            OverlayAttachmentDraft.cancelPick(token,"已取消选择；不会发送文件");
            finish();
            return;
        }
        Uri uri = data.getData();
        if(!"content".equals(uri.getScheme())){
            OverlayAttachmentDraft.cancelPick(token,"文件来源无效");finish();return;
        }
        final String mime;
        try{mime=getContentResolver().getType(uri);}
        catch(RuntimeException denied){OverlayAttachmentDraft.cancelPick(token,"无法读取文件类型");finish();return;}
        if(!OverlayAttachmentDraft.validPick(token)){finish();return;}
        String name = "attachment";
        try (Cursor c = getContentResolver().query(uri,
                new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE},
                null,null,null)) {
            if (c != null && c.moveToFirst()) {
                int n = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (n >= 0 && !c.isNull(n)) name = c.getString(n);
                int sz = c.getColumnIndex(OpenableColumns.SIZE);
                if (sz >= 0 && !c.isNull(sz) && c.getLong(sz)>LIMIT) {
                    OverlayAttachmentDraft.cancelPick(token,"文件超过 8 MiB，未读取或发送");
                    finish(); return;
                }
            }
        } catch (Exception ignored) {}
        final String fileName = name;
        if(!OverlayAttachmentDraft.markReading(token)){finish();return;}
        new Thread(() -> {
            try {
                readSelection(uri,fileName,mime);
            } catch (Exception e) {
                OverlayAttachmentDraft.cancelPick(token,"读取失败：" + e.getClass().getSimpleName());
            } finally {
                runOnUiThread(this::finish);
            }
        },"omnigate-file-read").start();
    }

    private void readSelection(Uri uri,String fileName,String mime) throws java.io.IOException {
        long revision=MainAccountTargetStore.revision();
        if(!OverlayAttachmentDraft.validPick(token))return;
        try (InputStream input = getContentResolver().openInputStream(uri)) {
            if (input == null) throw new java.io.IOException("文件不可读");
            if(!OverlayAttachmentDraft.validPick(token))return;
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int nextCheck=0;
            long checkedAt=System.nanoTime();
            while(true) {
                int count=input.read(buf);
                // Clear, supersession and durable target changes invalidate every chunk.
                if(!OverlayAttachmentDraft.pending(token)||revision!=MainAccountTargetStore.revision())return;
                if(count<0)break;
                if(count==0||count>LIMIT-bytes.size())throw new java.io.IOException("文件读取无效或超过 8 MiB");
                // Native ownership checks can involve the UI thread and the local
                // listener. Recheck on first data, then by size or elapsed time.
                if(bytes.size()+count>=nextCheck||System.nanoTime()-checkedAt>=500_000_000L){
                    if(!OverlayAttachmentDraft.validPick(token))return;
                    nextCheck=bytes.size()+count+1024*1024;
                    checkedAt=System.nanoTime();
                }
                bytes.write(buf,0,count);
            }
            if(!OverlayAttachmentDraft.validPick(token))return;
            byte[] selected=bytes.toByteArray();
            try{
                if(!OverlayAttachmentDraft.select(token,selected,fileName,mime))
                    OverlayAttachmentDraft.cancelPick(token,"会话已变化，未接受文件");
            }finally{java.util.Arrays.fill(selected,(byte)0);}
        }
    }
}
