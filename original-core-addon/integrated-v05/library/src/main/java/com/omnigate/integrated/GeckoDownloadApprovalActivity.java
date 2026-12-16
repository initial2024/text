package com.omnigate.integrated;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;

/** User must explicitly accept the original Gecko response before disk write. */
public final class GeckoDownloadApprovalActivity extends Activity {
    private String token;
    private boolean resolved;
    @Override protected void onCreate(Bundle state){
        super.onCreate(state);
        token=getIntent().getStringExtra(GeckoBrowserDownloads.EXTRA_TOKEN);
        String[] info=token==null?null:GeckoBrowserDownloads.pendingInfo(token);
        if(info==null){finish();return;}
        boolean guest=Boolean.parseBoolean(info[2]);
        new AlertDialog.Builder(this).setTitle(guest?"下载到访客临时空间？":"下载到 OmniPaws 私有空间？")
            .setMessage("文件："+info[0]+"\n站点："+GeckoDownloadResponsePolicy.displaySource(info[1])+
                "\n\n文件只保存在当前账号空间下的应用私有目录，不会自动放入手机公共下载文件夹。"+
                "不会再次请求下载网址，不复制网站 Cookie 或登录状态。最大 128 MiB。"+
                (guest ? "关闭访客后会清理这份临时文件。想保留，请在退出前打开“文件”并主动另存。"
                       : "可在“下载管理”中删除或另存到手机。"))
            .setNegativeButton("拒绝",(d,w)->cancel())
            .setPositiveButton("保存",(d,w)->{
                resolved=true;
                boolean started=GeckoBrowserDownloads.accept(this,token);
                android.widget.Toast.makeText(this,
                    started?(guest?"开始保存；请在访客“文件”查看状态":"开始保存；请到当前账号下载空间查看状态"):
                        "下载请求已失效，未开始保存",
                    android.widget.Toast.LENGTH_LONG).show();
                finish();
            })
            .setOnCancelListener(d->cancel()).show();
    }
    private void cancel(){
        if(!resolved&&token!=null){
            resolved=true;GeckoBrowserDownloads.cancel(token);
        }
        finish();
    }
    @Override protected void onDestroy(){
        if(isFinishing()&&!resolved&&token!=null)
            GeckoBrowserDownloads.cancel(token);
        super.onDestroy();
    }
}
