import {Send} from "lucide-react";
import type {PushNotifications} from "../hooks/usePushNotifications";
import type {SystemSettings} from "../hooks/useSystemSettings";
import {PanelHead} from "./PanelHead";
import {PushPanel} from "./PushPanel";

type Props = {
    settings: SystemSettings;
    push: PushNotifications;
    onOpenSettings: () => void;
};

/** 消息通知页：系统通知，以及 Telegram 命令安装与手动发送。 */
export function NotificationsView({settings, push, onOpenSettings}: Props) {
    const {
        telegramSettings,
        telegramCommandsBusy,
        telegramMessage,
        setTelegramMessage,
        telegramSendBusy,
        handleTelegramCommands,
        handleSendTelegramMessage
    } = settings;
    const {commandsInstalled, webhookBaseUrlConfigured} = telegramSettings;
    const ready = telegramSettings.enabled && telegramSettings.hasBotToken && Boolean(telegramSettings.chatId);

    return (
        <section className="notifications-page">
            <PushPanel push={push}/>

            <div className="notify-panel">
                <PanelHead
                    icon={Send}
                    title="Telegram"
                    description="新邮件由机器人转发到指定 Chat，还能在聊天里用命令查邮件。"
                    status={{active: ready, label: ready ? "已启用" : "未启用"}}
                />

                {ready ? (
                    <>
                        <div className="notify-row">
                            <div>
                                <strong>邮件命令</strong>
                                <small>
                                    {commandsInstalled
                                        ? "已安装，可发送 /latest、/unread、/help"
                                        : webhookBaseUrlConfigured
                                            ? "安装后可发送 /latest、/unread、/help 查邮件"
                                            : "需要先在系统设置里填写公网 HTTPS 地址"}
                                </small>
                            </div>
                            <button
                                type="button"
                                onClick={() => handleTelegramCommands(commandsInstalled ? "uninstall" : "install")}
                                disabled={telegramCommandsBusy || (!commandsInstalled && !webhookBaseUrlConfigured)}
                            >
                                {telegramCommandsBusy ? "处理中" : commandsInstalled ? "卸载" : "安装"}
                            </button>
                        </div>
                        <textarea
                            className="notify-textarea"
                            value={telegramMessage}
                            onChange={(event) => setTelegramMessage(event.target.value)}
                            placeholder="输入要发送到 Telegram 的内容"
                            aria-label="要发送到 Telegram 的内容"
                            maxLength={4096}
                            disabled={telegramSendBusy}
                        />
                        <div className="notify-actions">
                            <span>{telegramMessage.trim().length} / 4096</span>
                            <button
                                type="button"
                                className="primary"
                                onClick={handleSendTelegramMessage}
                                disabled={telegramSendBusy || !telegramMessage.trim()}
                            >
                                {telegramSendBusy ? "发送中" : "发送消息"}
                            </button>
                        </div>
                    </>
                ) : (
                    <div className="notify-setup">
                        <p>还差一步：填写 Bot Token 和 Chat ID，并打开 Telegram 消息通知。</p>
                        <button type="button" onClick={onOpenSettings}>去设置</button>
                    </div>
                )}
            </div>
        </section>
    );
}
