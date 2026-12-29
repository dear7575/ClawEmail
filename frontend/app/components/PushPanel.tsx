import {BellRing} from "lucide-react";
import type {PushNotifications} from "../hooks/usePushNotifications";
import {formatServerTime} from "../shared";
import {BrandMark} from "./BrandMark";
import {PanelHead} from "./PanelHead";

/** 系统通知：把 ClawEmail 装到桌面，并在收到新邮件时提醒。 */
export function PushPanel({push}: { push: PushNotifications }) {
    const {devices, deviceId, busy, blocked, problem, installable, standalone} = push;
    const enabled = Boolean(deviceId);
    const hint = problem
        ?? (blocked ? "通知权限已被拒绝，请在浏览器的网站设置里允许通知，再重新打开页面。" : null);

    return (
        <div className="notify-panel">
            <PanelHead
                icon={BellRing}
                title="系统通知"
                description="新邮件直接弹到手机或电脑上。内容加密传输，推送服务看不到。"
                status={{active: enabled, label: enabled ? "本机已开启" : "本机未开启"}}
            />

            <div className="push-preview" role="img" aria-label="通知样式示例">
                <BrandMark size={42}/>
                <div>
                    <strong>验证码 482913 · 云杉笔记</strong>
                    <small>登录验证码</small>
                    <small>发给 info@mail.example</small>
                </div>
                <span>示例</span>
            </div>

            <div className="notify-actions">
                <span>
                    {hint ?? (enabled
                        ? "发一条测试通知，确认锁屏时也能收到。"
                        : standalone ? "开启后，关闭应用也能收到提醒。" : "手机上建议先安装到桌面，再开启通知。")}
                </span>
                <div className="push-buttons">
                    {installable && !standalone && (
                        <button type="button" onClick={push.install} disabled={busy}>安装到桌面</button>
                    )}
                    {enabled ? (
                        <>
                            <button type="button" onClick={push.disable} disabled={busy}>关闭</button>
                            <button type="button" className="primary" onClick={push.test} disabled={busy}>
                                {busy ? "处理中" : "发送测试"}
                            </button>
                        </>
                    ) : (
                        <button
                            type="button"
                            className="primary"
                            onClick={push.enable}
                            disabled={busy || Boolean(hint)}
                        >
                            {busy ? "处理中" : "开启通知"}
                        </button>
                    )}
                </div>
            </div>

            {devices.map((device) => (
                <div className="notify-row" key={device.id}>
                    <div>
                        <strong>{device.label}{device.id === deviceId && "（本机）"}</strong>
                        <small>
                            {device.lastSentAt
                                ? `最近通知 ${formatServerTime(device.lastSentAt)}`
                                : `${formatServerTime(device.createdAt)} 开启，还没有发过通知`}
                        </small>
                    </div>
                    {device.id !== deviceId && (
                        <button type="button" onClick={() => push.removeDevice(device.id)} disabled={busy}>移除</button>
                    )}
                </div>
            ))}
        </div>
    );
}
