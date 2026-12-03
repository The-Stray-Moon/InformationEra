package cc.sighs.informationera.net;

/**
 * 客户端 → 服务端 的共享窗口请求。
 */
public final class ShareRequestType {

    /** 打开共享窗口/刷新列表；可选择带 drive + node 载入编辑器。 */
    public static final int OPEN = 1;
    /** 选择一块盘/文件夹进入编辑器。 */
    public static final int SELECT = 2;
    /** 保存当前文件夹的规则（带 revision）。 */
    public static final int SAVE = 3;
    /** 停止共享当前文件夹。 */
    public static final int CLEAR = 4;
    /** 所有者停止整块盘的共享。 */
    public static final int REVOKE = 5;
    /** 只刷新已知玩家/队伍选择器。 */
    public static final int SUBJECTS = 6;

    private ShareRequestType() {
    }
}
