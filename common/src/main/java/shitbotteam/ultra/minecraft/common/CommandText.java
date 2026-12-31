package shitbotteam.ultra.minecraft.common;

/** Shared command output strings for /sbu across all platforms. */
public final class CommandText {
    public static final String ADMIN_PERMISSION = "shitbotultra.admin";

    private CommandText() { }

    public static String usage() {
        return "[SBU] 用法: /sbu status | reload";
    }

    public static String noPermission() {
        return "[SBU] 你没有权限执行此命令 (" + ADMIN_PERMISSION + ")";
    }

    public static String statusLine(BridgeService service) {
        return "[SBU] " + (service == null ? "服务尚未启动" : service.describeStatus());
    }

    public static String reloading() {
        return "[SBU] 正在重新加载配置并重连 Core...";
    }

    public static String reloaded(BridgeService service) {
        return "[SBU] 配置已重载。" + (service == null ? "" : service.describeStatus());
    }

    public static String reloadFailed(String reason) {
        return "[SBU] 重载失败: " + TextFormat.singleLine(reason, 200);
    }
}
