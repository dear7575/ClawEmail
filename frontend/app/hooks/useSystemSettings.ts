import {useEffect, useState} from "react";
import {
    fetchInbucketSettings,
    fetchListenerSettings,
    fetchSystemNetworkSettings,
    fetchTelegramSettings,
    installTelegramCommands,
    type ListenerSettings,
    sendTelegramNotification,
    type TelegramSettings,
    uninstallTelegramCommands,
    updateInbucketSettings,
    updateListenerSettings,
    updateSystemNetworkSettings,
    updateTelegramSettings
} from "../api";
import type {Notifier} from "../shared";

type SystemSettingsOptions = Notifier & {
    password: string;
    onSaved: () => Promise<unknown>;
};

/** 服务端系统设置与 Telegram 通知的状态和操作。 */
export function useSystemSettings({password, onSaved, showStatus, showError, reportError}: SystemSettingsOptions) {
    const [serverListenerSettings, setServerListenerSettings] = useState<ListenerSettings>({
        logMode: "quiet",
        reconnectMode: "standard",
        inboxSyncInterval: "manual"
    });
    const [systemProxyInput, setSystemProxyInput] = useState("");
    const [systemTimeoutInput, setSystemTimeoutInput] = useState("10000");
    const [inbucketBaseUrlInput, setInbucketBaseUrlInput] = useState("");
    const [inbucketUsernameInput, setInbucketUsernameInput] = useState("");
    const [inbucketPasswordInput, setInbucketPasswordInput] = useState("");
    const [inbucketHasPassword, setInbucketHasPassword] = useState(false);
    const [telegramSettings, setTelegramSettings] = useState<TelegramSettings>({
        enabled: false,
        chatId: "",
        hasBotToken: false,
        botTokenPreview: null,
        webhookBaseUrl: "",
        messageFormat: "html",
        commandsInstalled: false,
        webhookBaseUrlConfigured: false
    });
    const [telegramEnabledInput, setTelegramEnabledInput] = useState(false);
    const [telegramBotTokenInput, setTelegramBotTokenInput] = useState("");
    const [telegramChatIdInput, setTelegramChatIdInput] = useState("");
    const [telegramWebhookBaseUrlInput, setTelegramWebhookBaseUrlInput] = useState("");
    const [telegramMessageFormatInput, setTelegramMessageFormatInput] = useState<"html" | "plain">("html");
    const [telegramCommandsBusy, setTelegramCommandsBusy] = useState(false);
    const [settingsBusy, setSettingsBusy] = useState(false);
    const [telegramMessage, setTelegramMessage] = useState("");
    const [telegramSendBusy, setTelegramSendBusy] = useState(false);

    useEffect(() => {
        if (!password) return;
        loadServerListenerSettings();
        loadSystemNetworkSettings();
        loadInbucketSettings();
        loadTelegramSettings();
    }, [password]);

    async function loadServerListenerSettings() {
        try {
            setServerListenerSettings(await fetchListenerSettings());
        } catch (err) {
            reportError(err);
        }
    }

    async function loadSystemNetworkSettings() {
        try {
            const settings = await fetchSystemNetworkSettings();
            setSystemProxyInput(settings.proxyUrl);
            setSystemTimeoutInput(String(settings.timeoutMs));
        } catch (err) {
            reportError(err);
        }
    }

    async function handleSaveSettings() {
        const timeoutMs = Number(systemTimeoutInput);
        if (!Number.isFinite(timeoutMs)) {
            showError("系统请求超时时间必须是数字");
            return;
        }
        setSettingsBusy(true);
        try {
            const [listenerSaved, networkSaved, inbucketSaved, telegramSaved] = await Promise.all([
                updateListenerSettings(serverListenerSettings),
                updateSystemNetworkSettings({
                    proxyUrl: systemProxyInput.trim(),
                    timeoutMs
                }),
                updateInbucketSettings({
                    baseUrl: inbucketBaseUrlInput.trim(),
                    username: inbucketUsernameInput.trim(),
                    password: inbucketPasswordInput || undefined
                }),
                updateTelegramSettings({
                    enabled: telegramEnabledInput,
                    chatId: telegramChatIdInput.trim(),
                    messageFormat: telegramMessageFormatInput,
                    webhookBaseUrl: telegramWebhookBaseUrlInput.trim(),
                    botToken: telegramBotTokenInput.trim() || undefined
                })
            ]);
            setServerListenerSettings(listenerSaved);
            setSystemProxyInput(networkSaved.proxyUrl);
            setSystemTimeoutInput(String(networkSaved.timeoutMs));
            setInbucketBaseUrlInput(inbucketSaved.baseUrl);
            setInbucketUsernameInput(inbucketSaved.username);
            setInbucketHasPassword(inbucketSaved.hasPassword);
            setInbucketPasswordInput("");
            await onSaved();
            applyTelegramSettings(telegramSaved);
            showStatus("系统配置已保存");
        } catch (err) {
            reportError(err);
            await Promise.all([
                loadServerListenerSettings(),
                loadSystemNetworkSettings(),
                loadInbucketSettings(),
                loadTelegramSettings()
            ]);
        } finally {
            setSettingsBusy(false);
        }
    }

    function applyTelegramSettings(settings: TelegramSettings) {
        setTelegramSettings(settings);
        setTelegramEnabledInput(settings.enabled);
        setTelegramChatIdInput(settings.chatId);
        setTelegramWebhookBaseUrlInput(settings.webhookBaseUrl);
        setTelegramBotTokenInput("");
        setTelegramMessageFormatInput(settings.messageFormat);
    }

    async function loadInbucketSettings() {
        try {
            const settings = await fetchInbucketSettings();
            setInbucketBaseUrlInput(settings.baseUrl);
            setInbucketUsernameInput(settings.username);
            setInbucketHasPassword(settings.hasPassword);
            setInbucketPasswordInput("");
        } catch (err) {
            reportError(err);
        }
    }

    async function loadTelegramSettings() {
        try {
            applyTelegramSettings(await fetchTelegramSettings());
        } catch (err) {
            reportError(err);
        }
    }

    async function handleTelegramCommands(action: "install" | "uninstall") {
        setTelegramCommandsBusy(true);
        try {
            if (action === "install") {
                await installTelegramCommands();
                showStatus("Telegram 邮件命令已安装");
            } else {
                await uninstallTelegramCommands();
                showStatus("Telegram 邮件命令已卸载");
            }
            await loadTelegramSettings();
        } catch (err) {
            reportError(err);
        } finally {
            setTelegramCommandsBusy(false);
        }
    }

    async function handleSendTelegramMessage() {
        const text = telegramMessage.trim();
        if (!text) {
            showError("请输入要发送的消息内容");
            return;
        }
        setTelegramSendBusy(true);
        try {
            await sendTelegramNotification(text);
            setTelegramMessage("");
            showStatus("Telegram 消息已发送");
        } catch (err) {
            reportError(err);
        } finally {
            setTelegramSendBusy(false);
        }
    }

    return {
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
        telegramCommandsBusy,
        settingsBusy,
        telegramMessage,
        setTelegramMessage,
        telegramSendBusy,
        handleSaveSettings,
        handleTelegramCommands,
        handleSendTelegramMessage
    };
}

export type SystemSettings = ReturnType<typeof useSystemSettings>;
