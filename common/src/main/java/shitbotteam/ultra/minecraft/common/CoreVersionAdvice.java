package shitbotteam.ultra.minecraft.common;

import shitbotteam.ultra.minecraft.api.CompatibilityInfo;
import shitbotteam.ultra.minecraft.api.ConnectionState;
import shitbotteam.ultra.minecraft.api.ConnectionStatus;

/** Formats redacted, actionable version compatibility and status messages for logs and /sbu. */
public final class CoreVersionAdvice {
    private CoreVersionAdvice() { }

    public static String compatibilityBadge(CompatibilityInfo info) {
        if (info == null) return "未知";
        switch (info.status()) {
            case LATEST: return "最新";
            case COMPATIBLE: return "兼容";
            case OUTDATED: return "可更新";
            case AHEAD: return "较新(兼容)";
            case INCOMPATIBLE: return "不适配·需更新";
            default: return "未知";
        }
    }

    public static String formatIncompatible(ConnectionStatus status) {
        CompatibilityInfo c = status.compatibility();
        StringBuilder sb = new StringBuilder();
        sb.append("Core 与当前插件 / MC API 版本不兼容，已停止自动重连。");
        if (!status.errorMessage().isEmpty()) {
            sb.append(' ').append(status.errorMessage());
        } else if (!c.message().isEmpty()) {
            sb.append(' ').append(c.message());
        }
        if (!c.updateUrl().isEmpty()) {
            sb.append(" 更新地址: ").append(c.updateUrl());
        }
        return sb.toString();
    }

    public static String formatOutdated(CompatibilityInfo c) {
        StringBuilder sb = new StringBuilder();
        sb.append("检测到 MC API 新版本可用（当前仍可正常连接）：");
        if (!c.message().isEmpty()) {
            sb.append(c.message());
        } else if (!c.latestMcApiVersion().isEmpty()) {
            sb.append("最新 ").append(c.latestMcApiVersion());
        }
        if (!c.updateUrl().isEmpty()) {
            sb.append(" 更新地址: ").append(c.updateUrl());
        }
        return sb.toString();
    }

    public static String formatReady(ConnectionStatus status) {
        CompatibilityInfo c = status.compatibility();
        String coreVer = c.coreVersion().isEmpty() ? "unknown" : c.coreVersion();
        return "已连接 Core (" + coreVer
                + ", Bridge v" + c.coreProtocolVersion()
                + ", MC API " + c.clientMcApiVersion()
                + ", 状态: " + compatibilityBadge(c) + ")";
    }

    public static boolean isIncompatibleFailure(ConnectionStatus status) {
        return status != null
                && status.state() == ConnectionState.FAILED
                && ("INCOMPATIBLE_VERSION".equals(status.errorCode())
                    || "UPDATE_REQUIRED".equals(status.errorCode())
                    || status.compatibility().status() == CompatibilityInfo.Status.INCOMPATIBLE);
    }
}
