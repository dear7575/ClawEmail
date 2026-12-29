import {Globe, Layers, RefreshCw, Send} from "lucide-react";
import type {ListenerSettings} from "../api";
import type {Preferences} from "../hooks/usePreferences";
import type {SystemSettings} from "../hooks/useSystemSettings";
import type {RefreshInterval} from "../shared";
import {PanelHead} from "./PanelHead";
import {Select, SelectContent, SelectItem, SelectTrigger, SelectValue} from "./ui/select";

type SettingsViewProps = {
    settings: SystemSettings;
    preferences: Preferences;
    listenerBusy: boolean;
    onRefreshListeners: () => void;
};

/** 系统设置页。 */
export function SettingsView({settings, preferences, listenerBusy, onRefreshListeners}: SettingsViewProps) {
    const {
        showListenerReconnectNotice,
        setShowListenerReconnectNotice,
        inboxAutoRefresh,
        setInboxAutoRefresh,
        listenerStatusRefreshInterval,
        setListenerStatusRefreshInterval,
        duckAddressRefreshInterval,
        setDuckAddressRefreshInterval
    } = preferences;
    const {
        serverListenerSettings,
        setServerListenerSettings,
        systemProxyInput,
        setSystemProxyInput,
        systemTimeoutInput,
        setSystemTimeoutInput,
        inbucketBaseUrlInput,
        setInbucketBaseUrlInput,
        inbucketUsernameInput,
        setInbucketUsernameInput,
        inbucketPasswordInput,
        setInbucketPasswordInput,
        inbucketHasPassword,
        telegramSettings,
        telegramEnabledInput,
        setTelegramEnabledInput,
        telegramBotTokenInput,
        setTelegramBotTokenInput,
        telegramChatIdInput,
        setTelegramChatIdInput,
        telegramWebhookBaseUrlInput,
        setTelegramWebhookBaseUrlInput,
        telegramMessageFormatInput,
        setTelegramMessageFormatInput,
        settingsBusy,
        handleSaveSettings
    } = settings;

    return (
        <section className="settings-page">
            <div className="settings-column">
                <div className="settings-panel">
                    <PanelHead
                        icon={RefreshCw}
                        title="监听与刷新"
                        description="后台同步设置保存在服务端；页面刷新设置只影响当前浏览器的展示。"
                    />
                    <label className="setting-row">
                        <span>
                            <strong>监听重连提示</strong>
                            <small>实时通道断开时是否弹出右上角消息。</small>
                        </span>
                        <input
                            type="checkbox"
                            checked={showListenerReconnectNotice}
                            onChange={(event) => setShowListenerReconnectNotice(event.target.checked)}
                        />
                    </label>
                    <label className="setting-row">
                        <span>
                            <strong>收件自动刷新</strong>
                            <small>收到实时新邮件事件后自动刷新当前收件列表。</small>
                        </span>
                        <input
                            type="checkbox"
                            checked={inboxAutoRefresh}
                            onChange={(event) => setInboxAutoRefresh(event.target.checked)}
                        />
                    </label>
                    <div className="setting-row">
                        <span>
                            <strong>后台收件同步</strong>
                            <small>API 进程运行时按固定频率同步全部活跃邮箱，收到新邮件时会发送通知。</small>
                        </span>
                        <Select
                            value={serverListenerSettings.inboxSyncInterval}
                            onValueChange={(value) => setServerListenerSettings({
                                ...serverListenerSettings,
                                inboxSyncInterval: value as ListenerSettings["inboxSyncInterval"]
                            })}
                            disabled={settingsBusy}
                        >
                            <SelectTrigger className="toolbar-select">
                                <SelectValue placeholder="同步频率"/>
                            </SelectTrigger>
                            <SelectContent>
                                <SelectItem value="manual">仅手动</SelectItem>
                                <SelectItem value="30">30 秒</SelectItem>
                                <SelectItem value="60">60 秒</SelectItem>
                                <SelectItem value="300">5 分钟</SelectItem>
                            </SelectContent>
                        </Select>
                    </div>
                    <div className="setting-row">
                        <span>
                            <strong>监听状态刷新</strong>
                            <small>控制连接管理里监听状态的自动刷新频率。</small>
                        </span>
                        <Select
                            value={listenerStatusRefreshInterval}
                            onValueChange={(value) => setListenerStatusRefreshInterval(value as RefreshInterval)}
                        >
                            <SelectTrigger className="toolbar-select">
                                <SelectValue placeholder="刷新频率"/>
                            </SelectTrigger>
                            <SelectContent>
                                <SelectItem value="manual">仅手动</SelectItem>
                                <SelectItem value="30">30 秒</SelectItem>
                                <SelectItem value="60">60 秒</SelectItem>
                                <SelectItem value="300">5 分钟</SelectItem>
                            </SelectContent>
                        </Select>
                    </div>
                    <div className="setting-row">
                        <span>
                            <strong>Duck 地址状态刷新</strong>
                            <small>Duck 邮箱页面打开时，按固定频率刷新推送状态和授权状态。</small>
                        </span>
                        <Select
                            value={duckAddressRefreshInterval}
                            onValueChange={(value) => setDuckAddressRefreshInterval(value as RefreshInterval)}
                        >
                            <SelectTrigger className="toolbar-select">
                                <SelectValue placeholder="刷新频率"/>
                            </SelectTrigger>
                            <SelectContent>
                                <SelectItem value="manual">仅手动</SelectItem>
                                <SelectItem value="30">30 秒</SelectItem>
                                <SelectItem value="60">60 秒</SelectItem>
                                <SelectItem value="300">5 分钟</SelectItem>
                            </SelectContent>
                        </Select>
                    </div>
                    <div className="setting-row">
                        <span>
                            <strong>服务端控制台日志</strong>
                            <small>控制后端是否输出监听连接/断开流水。默认静默，只保留真正异常。</small>
                        </span>
                        <Select
                            value={serverListenerSettings.logMode}
                            onValueChange={(value) => setServerListenerSettings({
                                ...serverListenerSettings,
                                logMode: value as ListenerSettings["logMode"]
                            })}
                            disabled={settingsBusy}
                        >
                            <SelectTrigger className="toolbar-select">
                                <SelectValue placeholder="日志模式"/>
                            </SelectTrigger>
                            <SelectContent>
                                <SelectItem value="quiet">静默</SelectItem>
                                <SelectItem value="lifecycle">连接/断开</SelectItem>
                                <SelectItem value="verbose">详细</SelectItem>
                            </SelectContent>
                        </Select>
                    </div>
                    <div className="setting-row">
                        <span>
                            <strong>服务端重连策略</strong>
                            <small>控制后端邮箱 WebSocket 断线后的重连间隔。</small>
                        </span>
                        <Select
                            value={serverListenerSettings.reconnectMode}
                            onValueChange={(value) => setServerListenerSettings({
                                ...serverListenerSettings,
                                reconnectMode: value as ListenerSettings["reconnectMode"]
                            })}
                            disabled={settingsBusy}
                        >
                            <SelectTrigger className="toolbar-select">
                                <SelectValue placeholder="重连策略"/>
                            </SelectTrigger>
                            <SelectContent>
                                <SelectItem value="standard">标准</SelectItem>
                                <SelectItem value="slow">慢速</SelectItem>
                            </SelectContent>
                        </Select>
                    </div>
                </div>
                <div className="settings-panel">
                    <PanelHead
                        icon={Globe}
                        title="网络"
                        description="访问 Duck、Telegram 和系统通知服务时使用。"
                    />
                    <div className="setting-row">
                        <span>
                            <strong>系统代理地址</strong>
                            <small>容器无法直连外部服务时填写，例如 http://host.docker.internal:7890。Duck、Telegram 和系统通知都会使用该代理。</small>
                        </span>
                        <input
                            value={systemProxyInput}
                            onChange={(event) => setSystemProxyInput(event.target.value)}
                            placeholder="http://host:port"
                            disabled={settingsBusy}
                        />
                    </div>
                    <div className="setting-row">
                        <span>
                            <strong>系统请求超时</strong>
                            <small>访问外部服务时等待响应的最长时间，单位毫秒。</small>
                        </span>
                        <input
                            type="number"
                            min={1000}
                            max={120000}
                            step={1000}
                            value={systemTimeoutInput}
                            onChange={(event) => setSystemTimeoutInput(event.target.value)}
                            disabled={settingsBusy}
                        />
                    </div>
                </div>
            </div>
            <div className="settings-column">
                <div className="settings-panel">
                    <PanelHead
                        icon={Layers}
                        title="Mailpit"
                        description="收取自建临时邮箱的邮件。"
                    />
                    <div className="setting-row">
                        <span>
                            <strong>Mailpit 服务地址</strong>
                            <small>Mailpit Web 界面的服务地址，例如 http://mailpit:8025。</small>
                        </span>
                        <input
                            type="url"
                            value={inbucketBaseUrlInput}
                            onChange={(event) => setInbucketBaseUrlInput(event.target.value)}
                            placeholder="http://localhost:9000"
                            disabled={settingsBusy}
                        />
                    </div>
                    <div className="setting-row">
                        <span>
                            <strong>NPM 用户名</strong>
                            <small>用于访问 Mailpit 的代理访问列表认证。</small>
                        </span>
                        <input
                            autoComplete="off"
                            data-bwignore="true"
                            data-1p-ignore="true"
                            data-lpignore="true"
                            value={inbucketUsernameInput}
                            onChange={(event) => setInbucketUsernameInput(event.target.value)}
                            placeholder="用户名"
                            disabled={settingsBusy}
                        />
                    </div>
                    <div className="setting-row">
                        <span>
                            <strong>NPM 密码</strong>
                            <small>{inbucketHasPassword ? "已配置；留空则保留当前密码。" : "用于访问 Mailpit 的代理访问列表认证。"}</small>
                        </span>
                        <input
                            type="password"
                            autoComplete="new-password"
                            data-bwignore="true"
                            data-1p-ignore="true"
                            data-lpignore="true"
                            value={inbucketPasswordInput}
                            onChange={(event) => setInbucketPasswordInput(event.target.value)}
                            placeholder={inbucketHasPassword ? "留空则保留当前密码" : "密码"}
                            disabled={settingsBusy}
                        />
                    </div>
                </div>
                <div className="settings-panel">
                    <PanelHead
                        icon={Send}
                        title="Telegram"
                        description="把新邮件转发到 Telegram，并支持用命令查邮件。"
                        status={{active: telegramSettings.enabled, label: telegramSettings.enabled ? "已启用" : "未启用"}}
                    />
                    <label className="setting-row">
                        <span>
                            <strong>Telegram 消息通知</strong>
                            <small>配置 Bot 后，新收到的邮件会自动发送到指定 Chat；消息通知页可发送自定义文本。</small>
                        </span>
                        <input
                            type="checkbox"
                            checked={telegramEnabledInput}
                            onChange={(event) => setTelegramEnabledInput(event.target.checked)}
                            disabled={settingsBusy}
                        />
                    </label>
                    <div className="setting-row">
                        <span>
                            <strong>Telegram Bot Token</strong>
                            <small>{telegramSettings.botTokenPreview ? `当前已配置：${telegramSettings.botTokenPreview}` : "从 BotFather 获取，保存后不会明文显示。"}</small>
                        </span>
                        <input
                            type="password"
                            autoComplete="new-password"
                            data-bwignore="true"
                            data-1p-ignore="true"
                            data-lpignore="true"
                            value={telegramBotTokenInput}
                            onChange={(event) => setTelegramBotTokenInput(event.target.value)}
                            placeholder={telegramSettings.hasBotToken ? "留空则保留当前 Token" : "Bot Token"}
                            disabled={settingsBusy}
                        />
                    </div>
                    <div className="setting-row">
                        <span>
                            <strong>Telegram Chat ID</strong>
                            <small>私聊、群组或频道的 Chat ID。机器人需要先能向该 Chat 发言。</small>
                        </span>
                        <input
                            value={telegramChatIdInput}
                            onChange={(event) => setTelegramChatIdInput(event.target.value)}
                            placeholder="Chat ID"
                            disabled={settingsBusy}
                        />
                    </div>
                    <div className="setting-row">
                        <span>
                            <strong>Telegram Webhook 公网地址</strong>
                            <small>填写外网可访问的 HTTPS 根地址，用于 Bot 命令回调和通知里的跳转按钮。</small>
                        </span>
                        <input
                            type="url"
                            value={telegramWebhookBaseUrlInput}
                            onChange={(event) => setTelegramWebhookBaseUrlInput(event.target.value)}
                            placeholder="https://mail.example.com"
                            disabled={settingsBusy || telegramSettings.commandsInstalled}
                        />
                    </div>
                    <div className="setting-row">
                        <span>
                            <strong>邮件通知格式</strong>
                            <small>HTML 会转义邮件字段，并在已配置 Webhook 地址时附带打开 ClawEmail 按钮。</small>
                        </span>
                        <Select
                            value={telegramMessageFormatInput}
                            onValueChange={(value) => setTelegramMessageFormatInput(value as "html" | "plain")}
                            disabled={settingsBusy}
                        >
                            <SelectTrigger className="toolbar-select">
                                <SelectValue placeholder="通知格式"/>
                            </SelectTrigger>
                            <SelectContent>
                                <SelectItem value="html">富文本</SelectItem>
                                <SelectItem value="plain">纯文本</SelectItem>
                            </SelectContent>
                        </Select>
                    </div>
                </div>
            </div>
            <div className="settings-actions">
                <button onClick={onRefreshListeners} disabled={listenerBusy}>
                    {listenerBusy ? "刷新中" : "立即刷新监听状态"}
                </button>
                <button
                    className="primary"
                    onClick={handleSaveSettings}
                    disabled={settingsBusy}
                >
                    {settingsBusy ? "保存中" : "保存配置"}
                </button>
            </div>
        </section>
    );
}
