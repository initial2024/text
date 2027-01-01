package app.omnipaws.browser;

/** Local presentation decisions only. Never issues a route permit or activates a registry lease. */
final class GeckoEntryState {
    enum Choice {
        STALE("列表或界面已更新，请重新选择此空间。"),
        BUSY("当前操作尚未关闭，请返回大厅后再试。"),
        FOCUS("界面尚未获得前台焦点，请稍后再点一次。"),
        UNAVAILABLE("连接状态无法核实，暂不进入。"),
        CONFIRM("进入前需要你明确确认本次普通网页连接。确认后请再点进入。"),
        ENTER("");
        final String message;
        Choice(String message){this.message=message;}
    }
    static String button(boolean permit){return permit?"进入":"先确认连接";}
    static Choice row(boolean exactRow,boolean focused,boolean permit) {
        if(!exactRow)return Choice.STALE;
        if(!focused)return Choice.FOCUS;
        return permit?Choice.ENTER:Choice.CONFIRM;
    }
    static Choice host(boolean selectable,boolean noModal,boolean focused,
                       boolean routeAvailable,boolean permit) {
        if(!selectable)return Choice.STALE;
        if(!noModal)return Choice.BUSY;
        if(!focused)return Choice.FOCUS;
        if(!routeAvailable)return Choice.UNAVAILABLE;
        return permit?Choice.ENTER:Choice.CONFIRM;
    }
    // Pinned Android SDK public View.setImportantForContentCapture(int) first exists in API30.
    static boolean contentCaptureSupported(int sdk){return sdk>=30;}

    enum Startup {
        HOST("本机空间登记与界面"),
        RUNTIME("Firefox 内核初始化"),
        SESSION("独立会话与空间绑定"),
        VIEW("浏览器视图准备"),
        OPEN("打开引擎会话"),
        ATTACH("连接浏览器视图"),
        READY("浏览器视图已准备");
        final String label;
        Startup(String label){this.label=label;}
        String failed(){return "未能完成："+label+"。本进程已停止继续打开，请退出后重新检查。";}
    }
}
