import type {SystemSettings} from "../hooks/useSystemSettings";

/** 消息通知页：Telegram 命令安装与手动发送。 */
export function NotificationsView({settings}: { settings: SystemSettings }) {
    const {
        telegramSettings,
        telegramCommandsBusy,
        telegramMessage,
        setTelegramMessage,
        telegramSendBusy,
        handleTelegramCommands,
        handleSendTelegramMessage
    } = settings;

    return (
        <section className="notifications-page">
            <div className="notify-panel">
                <div className="notify-head">
                    <div>
                        <strong>Telegram 消息发送</strong>
                        <p>把要转发的内容粘贴到这里，点击发送后由已配置的机器人发送到指定 Chat。</p>
                    </div>
                    <span
                        className={`tag ${telegramSettings.enabled && telegramSettings.hasBotToken && telegramSettings.chatId ? "ok" : "muted"}`}>
                        <span
                            className={`dot ${telegramSettings.enabled && telegramSettings.hasBotToken && telegramSettings.chatId ? "live" : ""}`}/>
                        {telegramSettings.enabled ? "已启用" : "未启用"}
                    </span>
                </div>
                <div className="notify-actions">
                    <span>
                        {telegramSettings.commandsInstalled
                            ? "邮件命令已安装：/latest、/unread、/help"
                            : telegramSettings.webhookBaseUrlConfigured
                                ? "可安装 /latest、/unread、/help 邮件查询命令"
                                : "请在系统设置中填写公开 HTTPS 地址"}
                    </span>
                    {telegramSettings.commandsInstalled ? (
                        <button
                            onClick={() => handleTelegramCommands("uninstall")}
                            disabled={telegramCommandsBusy}
                        >
                            {telegramCommandsBusy ? "处理中" : "卸载命令"}
                        </button>
                    ) : (
                        <>
                            <button
                                onClick={() => handleTelegramCommands("install")}
                                disabled={telegramCommandsBusy || !telegramSettings.webhookBaseUrlConfigured || !telegramSettings.enabled || !telegramSettings.hasBotToken || !telegramSettings.chatId}
                            >
                                {telegramCommandsBusy ? "处理中" : "安装邮件命令"}
                            </button>
                        </>
                    )}
                </div>
                <textarea
                    className="notify-textarea"
                    value={telegramMessage}
                    onChange={(event) => setTelegramMessage(event.target.value)}
                    placeholder="输入要发送到 Telegram 的内容"
                    maxLength={4096}
                    disabled={telegramSendBusy}
                />
                <div className="notify-actions">
                    <span>{telegramMessage.trim().length} / 4096</span>
                    <button
                        className="primary"
                        onClick={handleSendTelegramMessage}
                        disabled={telegramSendBusy || !telegramMessage.trim()}
                    >
                        {telegramSendBusy ? "发送中" : "发送消息"}
                    </button>
                </div>
                {( !telegramSettings.enabled || !telegramSettings.hasBotToken || !telegramSettings.chatId ) && (
                    <div className="empty-state">
                        <span className="big">Telegram 尚未配置完整</span>
                        请先到系统设置里填写 Bot Token、Chat ID 并启用消息通知。
                    </div>
                )}
            </div>
        </section>
    );
}
