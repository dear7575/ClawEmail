import {useEffect, useMemo, useRef, useState} from "react";
import {
    AtSign, Bell, Inbox, Layers, LayoutGrid, Link2, LogOut, Mail, Menu, Settings2, Shield, SunMoon, TriangleAlert, X
} from "lucide-react";
import {
    type ClawAuthStatus,
    createEventSource,
    createMailbox,
    deleteConnection,
    deleteMailbox,
    disconnectConnection,
    fetchConnections,
    fetchListeners,
    fetchMail,
    fetchMailboxes,
    fetchMails,
    fetchMailStats,
    getAdminPassword,
    type ListenerSnapshot,
    type Mailbox,
    type MailDetail,
    type MailStats,
    type MailSummary,
    refreshConnection,
    setAdminPassword,
    verifyAdminPassword
} from "./api";
import {CommunicationRulesDrawer} from "./components/CommunicationRulesDrawer";
import {ComposeDrawer} from "./components/ComposeDrawer";
import {ConnectionsView} from "./components/ConnectionsView";
import {DashboardView} from "./components/DashboardView";
import {DuckDialogs} from "./components/DuckDialogs";
import {DuckToolbar} from "./components/DuckToolbar";
import {DuckView} from "./components/DuckView";
import {InboxView} from "./components/InboxView";
import {InbucketView} from "./components/InbucketView";
import {ListenersDrawer} from "./components/ListenersDrawer";
import {LoginView} from "./components/LoginView";
import {MailboxesView} from "./components/MailboxesView";
import {NotificationsView} from "./components/NotificationsView";
import {SettingsView} from "./components/SettingsView";
import type {PageSizeOption} from "./components/TablePager";
import {Select, SelectContent, SelectItem, SelectTrigger, SelectValue} from "./components/ui/select";
import {useClawLogin} from "./hooks/useClawLogin";
import {useDuckMailboxes} from "./hooks/useDuckMailboxes";
import {usePreferences} from "./hooks/usePreferences";
import {useSystemSettings} from "./hooks/useSystemSettings";
import {usePrefs} from "./i18n";
import {
    ALL_SELECT_VALUE,
    DEFAULT_LIST_PAGE_SIZE,
    INBUCKET_CONNECTION_ID,
    isInbucketMailbox,
    REFRESH_INTERVAL_MS,
    type View
} from "./shared";

type ToastItem = {
    id: number;
    type: "success" | "error";
    message: string;
};

const VIEW_STORAGE_KEY = "claw.currentView";
const LIVE_LISTENER_STATUSES = new Set(["running", "open"]);
const MAIL_EVENT_DEBOUNCE_MS = 300;
const ALL_MAILPIT_VALUE = "__mailpit";

function readInitialView(): View {
    if (typeof localStorage === "undefined") return "dashboard";
    const saved = localStorage.getItem(VIEW_STORAGE_KEY);
    return saved === "connections" || saved === "mailboxes" || saved === "inbox" || saved === "settings"
    || saved === "notifications"
    || saved === "duck"
    || saved === "inbucket"
        ? saved
        : "dashboard";
}

function titleForView(view: View): string {
    const map: Record<View, string> = {
        dashboard: "仪表盘",
        connections: "连接管理",
        mailboxes: "Claw 邮箱",
        inbucket: "Mailpit 邮箱",
        duck: "Duck 邮箱",
        inbox: "收件管理",
        notifications: "消息通知",
        settings: "系统设置"
    };
    return map[ view ];
}

/** Mailpit 邮箱由首封邮件自动创建，据此判断是否需要重新读取邮箱列表。 */
function isNewInbucketMailbox(data: string, known: Mailbox[]): boolean {
    try {
        const {connectionId, mailboxEmail} = JSON.parse(data) as {connectionId?: string; mailboxEmail?: string};
        return connectionId === INBUCKET_CONNECTION_ID
            && !known.some((mailbox) => isInbucketMailbox(mailbox) && mailbox.email === mailboxEmail);
    } catch {
        return false;
    }
}

function Brand() {
    return (
        <div className="topbar-brand">
            <span className="brand-mark"><Mail aria-hidden="true"/></span>
            <span>ClawEmail</span>
        </div>
    );
}

export function App() {
    const {t, toggleTheme} = usePrefs();

    const initialAdminPassword = getAdminPassword();
    const [password, setPassword] = useState("");
    const [loginInput, setLoginInput] = useState(initialAdminPassword);
    const [loginError, setLoginError] = useState("");
    const [loginBusy, setLoginBusy] = useState(Boolean(initialAdminPassword));

    const [view, setView] = useState<View>(readInitialView);
    const [mobileNavOpen, setMobileNavOpen] = useState(false);
    const [connections, setConnections] = useState<ClawAuthStatus[]>([]);
    const [selectedConnectionId, setSelectedConnectionId] = useState("");
    const [mailboxes, setMailboxes] = useState<Mailbox[]>([]);
    const [selectedMailbox, setSelectedMailbox] = useState("");
    // 未选中具体邮箱时的来源筛选；空值表示全部来源。
    const [mailSource, setMailSource] = useState<"" | typeof INBUCKET_CONNECTION_ID>("");
    const [mailStats, setMailStats] = useState<MailStats>({total: 0, unread: 0});
    const [connectionsLoaded, setConnectionsLoaded] = useState(false);
    const [mails, setMails] = useState<MailSummary[]>([]);
    const [mailTotalCount, setMailTotalCount] = useState(0);
    const [mailOffset, setMailOffset] = useState(0);
    const [mailPageSize, setMailPageSize] = useState<PageSizeOption>(DEFAULT_LIST_PAGE_SIZE);
    const [mailKeyword, setMailKeyword] = useState("");
    const [mailUnreadOnly, setMailUnreadOnly] = useState(false);
    const [mailRefreshBusy, setMailRefreshBusy] = useState(false);
    const mailRefreshInFlightRef = useRef(false);
    const mailRequestSeqRef = useRef(0);
    const [selectedMail, setSelectedMail] = useState<MailDetail | null>(null);

    const [toasts, setToasts] = useState<ToastItem[]>([]);

    const [suffix, setSuffix] = useState("");
    const [mailboxSyncBusy, setMailboxSyncBusy] = useState(false);
    const [rulesMailbox, setRulesMailbox] = useState<Mailbox | null>(null);
    const [composeOpen, setComposeOpen] = useState(false);

    const [clawBusy, setClawBusy] = useState(false);

    const [listenerItems, setListenerItems] = useState<ListenerSnapshot[]>([]);
    const [listenerBusy, setListenerBusy] = useState(false);
    const listenerLoadRef = useRef<Promise<void> | null>(null);
    const [listenersDrawerOpen, setListenersDrawerOpen] = useState(false);

    const activeConnections = useMemo(
        () => connections.filter((connection) => connection.status !== "disconnected"),
        [connections]
    );

    const selectedConnection = useMemo(
        () => connections.find((connection) => connection.id === selectedConnectionId) ?? null,
        [connections, selectedConnectionId]
    );

    const activeMailboxes = useMemo(
        () => mailboxes.filter((mailbox) => mailbox.status !== "deleted"),
        [mailboxes]
    );

    const clawMailboxes = useMemo(
        () => activeMailboxes.filter((mailbox) => !isInbucketMailbox(mailbox)),
        [activeMailboxes]
    );

    const inbucketMailboxes = useMemo(() => activeMailboxes.filter(isInbucketMailbox), [activeMailboxes]);

    // 旧版 Inbucket 留下的记录只有邮箱名、没有域名，不能作为 Duck 的转发目标。
    const forwardingMailboxes = useMemo(
        () => [...clawMailboxes, ...inbucketMailboxes].filter((mailbox) => mailbox.email.includes("@")),
        [clawMailboxes, inbucketMailboxes]
    );

    // 所属连接不在线或已删除的 Claw 邮箱可能无法继续收信，需要提示检查。
    const offlineMailboxCount = useMemo(() => {
        if (!connectionsLoaded) return 0;
        const connectionIds = new Set(
            activeConnections.filter((connection) => connection.connected).map((connection) => connection.id)
        );
        return clawMailboxes.filter((mailbox) => !connectionIds.has(mailbox.connection_id)).length;
    }, [activeConnections, clawMailboxes, connectionsLoaded]);

    const visibleMailboxes = useMemo(() => (
        selectedConnection
            ? clawMailboxes.filter((mailbox) => mailbox.connection_id === selectedConnection.id)
            : clawMailboxes
    ), [clawMailboxes, selectedConnection]);

    const visibleListeners = useMemo(() => (
        selectedConnection
            ? listenerItems.filter((item) => item.connectionId === selectedConnection.id)
            : listenerItems
    ), [listenerItems, selectedConnection]);


    const listenerSummary = useMemo(() => {
        let running = 0;
        let errors = 0;
        for (const item of listenerItems) {
            if (LIVE_LISTENER_STATUSES.has(item.status)) running++;
            if (item.status === "error" || item.error) errors++;
        }
        return {running, total: listenerItems.length, errors};
    }, [listenerItems]);

    const preferences = usePreferences();
    const {showListenerReconnectNotice, inboxAutoRefresh, listenerStatusRefreshInterval} = preferences;
    const notifier = {showStatus, showError, reportError};
    const settings = useSystemSettings({...notifier, password, onSaved: () => loadMailboxes(false)});
    const duck = useDuckMailboxes({
        ...notifier,
        password,
        active: view === "duck",
        refreshInterval: preferences.duckAddressRefreshInterval,
        activeMailboxes: forwardingMailboxes,
        selectedConnection
    });
    const clawLogin = useClawLogin({
        ...notifier,
        setBusy: setClawBusy,
        onBound: async () => {
            await loadConnections();
            await loadMailboxes();
            loadListeners();
        }
    });

    function removeToast(id: number) {
        setToasts((items) => items.filter((item) => item.id !== id));
    }

    function switchView(nextView: View) {
        setView(nextView);
        setMobileNavOpen(false);
    }

    function notify(type: ToastItem["type"], message: string) {
        if (!message) return;
        const id = Date.now() + Math.floor(Math.random() * 1000);
        setToasts((items) => [...items.slice(-3), {id, type, message}]);
        window.setTimeout(() => removeToast(id), type === "error" ? 6500 : 3800);
    }

    function showStatus(message: string) {
        notify("success", message);
    }

    function showError(message: string) {
        notify("error", message);
    }

    function reportError(err: unknown) {
        showError(err instanceof Error ? err.message : String(err));
    }

    function formatLoginError(err: unknown): string {
        const message = err instanceof Error ? err.message : String(err);
        return message === "unauthorized" ? t("login.error.unauthorized") : message;
    }

    async function handleLogin(nextPassword = loginInput) {
        if (!nextPassword) return;
        setLoginBusy(true);
        setLoginError("");
        try {
            await verifyAdminPassword(nextPassword);
            setAdminPassword(nextPassword);
            setPassword(nextPassword);
        } catch (err) {
            const loginMessage = formatLoginError(err);
            setAdminPassword("");
            setPassword("");
            setLoginError(loginMessage);
            if (loginMessage === t("login.error.unauthorized")) {
                setLoginInput("");
            }
        } finally {
            setLoginBusy(false);
        }
    }

    async function loadConnections(): Promise<ClawAuthStatus[]> {
        const items = await fetchConnections();
        setConnections(items);
        setConnectionsLoaded(true);
        setSelectedConnectionId((current) => {
            if (current && items.some((item) => item.id === current && item.status !== "disconnected")) return current;
            return "";
        });
        return items;
    }

    async function loadMailboxes(sync = false, connectionId = selectedConnection?.id): Promise<Mailbox[]> {
        const items = await fetchMailboxes(sync, sync ? connectionId ?? undefined : undefined);
        setMailboxes(items);
        return items;
    }

    function mailConnectionFilter(mailbox = selectedMailbox): string | undefined {
        if (!mailbox) return mailSource || undefined;
        return activeMailboxes.find((item) => item.email === mailbox)?.connection_id ?? undefined;
    }

    async function loadMailStats() {
        setMailStats(await fetchMailStats());
    }

    async function loadMails(mailbox = selectedMailbox, sync = false, connectionId = mailConnectionFilter(mailbox)) {
        const requestSeq = ++mailRequestSeqRef.current;
        const data = await fetchMails(
            mailbox || undefined,
            mailPageSize,
            mailOffset,
            sync,
            connectionId ?? undefined,
            mailKeyword.trim() || undefined,
            mailUnreadOnly
        );
        loadMailStats().catch(reportError);
        // 期间已有更新的列表请求时丢弃本次结果，避免旧页码或旧关键字覆盖当前列表。
        const superseded = requestSeq !== mailRequestSeqRef.current;
        if (!superseded) {
            setMails(data.items);
            setMailTotalCount(data.total ?? data.count ?? data.items.length);
            setSelectedMail((current) => (
                // “未读”列表刷新后不再包含刚打开的邮件，正在阅读的内容应保留。
                current && (mailUnreadOnly || data.items.some((mail) => mail.id === current.id)) ? current : null
            ));
        }
        return {syncErrors: data.syncErrors ?? [], superseded};
    }

    async function handleRefreshMails() {
        if (mailRefreshInFlightRef.current) return;
        mailRefreshInFlightRef.current = true;
        setMailRefreshBusy(true);
        try {
            const {syncErrors, superseded} = await loadMails(selectedMailbox, true, mailConnectionFilter(selectedMailbox));
            // 同步期间切换过列表时，按当前筛选条件重新读取同步后的结果。
            if (superseded) await latestRef.current.loadMails();
            if (syncErrors.length > 0) {
                showError(`邮件列表已更新，但 ${syncErrors.length} 个邮箱同步失败：${syncErrors[0].mailbox}`);
            }
        } catch (err) {
            reportError(err);
        } finally {
            mailRefreshInFlightRef.current = false;
            setMailRefreshBusy(false);
        }
    }

    async function loadMail(id: number) {
        const detail = await fetchMail(id);
        setSelectedMail(detail);
        setMails((items) => items.map((mail) => (
            mail.id === detail.id ? {...mail, read_at: detail.read_at} : mail
        )));
        loadMailStats().catch(reportError);
    }

    // 供长连接和定时回调读取最新状态，避免闭包停留在旧页码或旧关键字。
    const latestRef = useRef({loadMails, loadMailStats, loadMailboxes, activeMailboxes, inboxAutoRefresh, showListenerReconnectNotice, showStatus, reportError, t});
    useEffect(() => {
        latestRef.current = {loadMails, loadMailStats, loadMailboxes, activeMailboxes, inboxAutoRefresh, showListenerReconnectNotice, showStatus, reportError, t};
    });

    async function loadListeners() {
        if (listenerLoadRef.current) return listenerLoadRef.current;
        const task = (async () => {
            setListenerBusy(true);
            try {
                const data = await fetchListeners();
                setListenerItems(data);
            } catch (err) {
                reportError(err);
            } finally {
                setListenerBusy(false);
                listenerLoadRef.current = null;
            }
        })();
        listenerLoadRef.current = task;
        return task;
    }

    useEffect(() => {
        const savedPassword = getAdminPassword();
        if (!savedPassword) return;
        handleLogin(savedPassword);
    }, []);

    useEffect(() => {
        localStorage.setItem(VIEW_STORAGE_KEY, view);
    }, [view]);

    useEffect(() => {
        if (!password) return;
        setAdminPassword(password);
        loadConnections().catch(reportError);
        loadMailboxes().catch(reportError);
    }, [password]);

    useEffect(() => {
        if (!password) return;
        const events = createEventSource();
        let timer: number | undefined;
        let hasNewMailbox = false;
        events.addEventListener("mail", (event) => {
            hasNewMailbox ||= isNewInbucketMailbox(event.data, latestRef.current.activeMailboxes);
            // 批量同步会连续推送事件，合并为一次刷新。
            window.clearTimeout(timer);
            timer = window.setTimeout(() => {
                const latest = latestRef.current;
                if (hasNewMailbox) latest.loadMailboxes().catch(latest.reportError);
                hasNewMailbox = false;
                // 关闭自动刷新时只更新统计，不改动正在查看的列表。
                (latest.inboxAutoRefresh ? latest.loadMails() : latest.loadMailStats()).catch(latest.reportError);
            }, MAIL_EVENT_DEBOUNCE_MS);
        });
        events.onerror = () => {
            const latest = latestRef.current;
            if (!latest.showListenerReconnectNotice) return;
            latest.showStatus(latest.t("flash.events.reconnecting"));
        };
        return () => {
            window.clearTimeout(timer);
            events.close();
        };
    }, [password]);

    useEffect(() => {
        if (!password) return;
        setSelectedMail(null);
        loadMails(selectedMailbox, false, mailConnectionFilter(selectedMailbox)).catch(reportError);
        loadListeners();
    }, [password, selectedConnection?.id]);

    useEffect(() => {
        if (!password) return;
        const intervalMs = REFRESH_INTERVAL_MS[ listenerStatusRefreshInterval ];
        if (!intervalMs) return;
        const timer = window.setInterval(() => {
            loadListeners();
        }, intervalMs);
        return () => window.clearInterval(timer);
    }, [password, listenerStatusRefreshInterval, selectedConnection?.id]);

    useEffect(() => {
        if (!password) return;
        loadMails(selectedMailbox, false, mailConnectionFilter(selectedMailbox)).catch(reportError);
    }, [password, selectedMailbox, mailSource, mailOffset, mailPageSize, mailKeyword, mailUnreadOnly]);

    useEffect(() => {
        setMailOffset(0);
        setSelectedMail(null);
    }, [selectedMailbox, mailSource, mailUnreadOnly, selectedConnection?.id]);

    async function handleCreateMailbox() {
        try {
            const created = await createMailbox(suffix, selectedConnection?.id ?? undefined);
            setSuffix("");
            showStatus(t("flash.mb.created", {email: created.email}));
            await loadMailboxes();
        } catch (err) {
            reportError(err);
        }
    }

    async function handleDeleteMailbox(mailbox: Mailbox) {
        const message = isInbucketMailbox(mailbox)
            ? `从列表移除 ${mailbox.email}？不会删除 Mailpit 中的邮件，再次收到新邮件时会自动出现。`
            : t("mb.confirm.delete", {email: mailbox.email});
        if (!confirm(message)) return;
        try {
            await deleteMailbox(mailbox.id);
            showStatus(isInbucketMailbox(mailbox)
                ? `已移除 ${mailbox.email}`
                : t("flash.mb.deleted", {email: mailbox.email}));
            await loadMailboxes();
            if (selectedMailbox === mailbox.email) {
                setSelectedMailbox("");
                setMails([]);
            }
        } catch (err) {
            reportError(err);
        }
    }

    function handleSelectInboxMailbox(value: string) {
        if (value === ALL_SELECT_VALUE || value === ALL_MAILPIT_VALUE) {
            setMailSource(value === ALL_MAILPIT_VALUE ? INBUCKET_CONNECTION_ID : "");
            setSelectedMailbox("");
            return;
        }
        const mailbox = activeMailboxes.find((item) => item.email === value);
        if (mailbox) selectMailbox(mailbox);
    }

    function selectMailbox(mailbox: Mailbox) {
        setMailSource("");
        setSelectedConnectionId(isInbucketMailbox(mailbox) ? "" : mailbox.connection_id ?? "");
        setSelectedMailbox(mailbox.email);
    }

    function handleOpenMailbox(mailbox: Mailbox) {
        selectMailbox(mailbox);
        // 从邮箱页打开时应看到该邮箱的全部邮件，不沿用之前的筛选。
        setMailKeyword("");
        setMailUnreadOnly(false);
        setView("inbox");
    }

    /** 从仪表盘进入收件页：清除已有筛选，确保看到全部邮件。 */
    function handleOpenInbox(mailId?: number) {
        setMailSource("");
        setSelectedMailbox("");
        setMailKeyword("");
        setMailUnreadOnly(false);
        setMailOffset(0);
        setView("inbox");
        if (mailId !== undefined) loadMail(mailId).catch(reportError);
    }

    async function handleRefreshConnection(connectionId = selectedConnection?.id) {
        if (!connectionId) return;
        setClawBusy(true);
        try {
            const result = await refreshConnection(connectionId);
            showStatus(t("flash.claw.refreshed", {n: result.syncedMailboxes}));
            await loadConnections();
            await loadMailboxes();
            loadListeners();
        } catch (err) {
            reportError(err);
        } finally {
            setClawBusy(false);
        }
    }

    async function handleSyncMailboxes() {
        showStatus(t("flash.mb.syncing"));
        setMailboxSyncBusy(true);
        try {
            let items: Mailbox[];
            if (selectedConnection?.id) {
                items = await loadMailboxes(true, selectedConnection.id);
            } else {
                for (const connection of activeConnections) {
                    if (connection.id && connection.hasDashboardCookie) {
                        await fetchMailboxes(true, connection.id);
                    }
                }
                items = await loadMailboxes(false);
            }
            showStatus(t("flash.mb.synced", {
                n: items.filter((mailbox) => mailbox.status !== "deleted" && !isInbucketMailbox(mailbox)).length
            }));
            loadListeners();
        } catch (err) {
            reportError(err);
        } finally {
            setMailboxSyncBusy(false);
        }
    }

    async function handleDisconnectConnection(connectionId: string) {
        if (!confirm(t("confirm.disconnect"))) return;
        setClawBusy(true);
        try {
            await disconnectConnection(connectionId);
            showStatus(t("flash.claw.severed"));
            await loadConnections();
            loadListeners();
        } catch (err) {
            reportError(err);
        } finally {
            setClawBusy(false);
        }
    }

    async function handleDeleteConnection(connection: ClawAuthStatus) {
        if (!connection.id) return;
        const label = connection.label ?? connection.userEmail ?? connection.workspaceName ?? connection.id;
        if (!confirm(`删除连接 ${label}？这只会删除本地连接记录和缓存，不会注销 Claw 账号。`)) return;
        const selectedMailboxBelongsToConnection = activeMailboxes.some((mailbox) => (
            mailbox.email === selectedMailbox && mailbox.connection_id === connection.id
        ));
        setClawBusy(true);
        try {
            await deleteConnection(connection.id);
            showStatus(`连接已删除 · ${label}`);
            if (selectedConnectionId === connection.id) {
                setSelectedConnectionId("");
            }
            if (selectedMailboxBelongsToConnection) {
                setSelectedMailbox("");
                setSelectedMail(null);
            }
            await loadConnections();
            await loadMailboxes();
            await loadMails(selectedMailboxBelongsToConnection ? "" : selectedMailbox, false);
            loadListeners();
        } catch (err) {
            reportError(err);
        } finally {
            setClawBusy(false);
        }
    }

    function handleOpenConnectionListeners(connection: ClawAuthStatus) {
        if (connection.id) {
            setSelectedConnectionId(connection.id);
        }
        setListenersDrawerOpen(true);
    }

    function handleLogout() {
        setAdminPassword("");
        setPassword("");
        setLoginInput("");
        setLoginError("");
        setConnections([]);
        setConnectionsLoaded(false);
        setMailSource("");
        setMailUnreadOnly(false);
        setMailStats({total: 0, unread: 0});
        duck.reset();
        setSelectedConnectionId("");
        setListenerItems([]);
        setListenersDrawerOpen(false);
        setRulesMailbox(null);
        setMailboxes([]);
        setSelectedMailbox("");
        setMails([]);
        setSelectedMail(null);
    }

    if (!password) {
        return (
            <LoginView
                value={loginInput}
                error={loginError}
                busy={loginBusy}
                onChange={(value) => {
                    setLoginInput(value);
                    setLoginError("");
                }}
                onSubmit={() => handleLogin()}
            />
        );
    }

    const {total: mailTotal, unread: unreadCount} = mailStats;
    const issueCount = listenerSummary.errors + offlineMailboxCount;
    const issueLabel = listenerSummary.errors === 0
        ? `${offlineMailboxCount} 个邮箱离线`
        : `${issueCount} 项异常待处理`;
    const onlineConnections = activeConnections.filter((connection) => connection.connected).length;
    const duckAddressCount = duck.duckAddressGlobalCount;
    const inbucketSelected = inbucketMailboxes.some((mailbox) => mailbox.email === selectedMailbox);

    const mailboxSelect = (
        <Select
            value={selectedMailbox || (mailSource ? ALL_MAILPIT_VALUE : ALL_SELECT_VALUE)}
            onValueChange={handleSelectInboxMailbox}
        >
            <SelectTrigger className="mailbox-select">
                <SelectValue placeholder="全部邮箱"/>
            </SelectTrigger>
            <SelectContent>
                <SelectItem value={ALL_SELECT_VALUE}>全部邮箱</SelectItem>
                <SelectItem value={ALL_MAILPIT_VALUE}>全部 Mailpit 邮箱</SelectItem>
                {/* Mailpit 每个收件地址都是一个邮箱，数量不限，只列出当前打开的那个。 */}
                {inbucketSelected && (
                    <SelectItem value={selectedMailbox}>Mailpit · {selectedMailbox}</SelectItem>
                )}
                {clawMailboxes.map((mailbox) => (
                    <SelectItem key={mailbox.id} value={mailbox.email}>
                        Claw · {mailbox.email}
                    </SelectItem>
                ))}
            </SelectContent>
        </Select>
    );

    return (
        <main className="app-shell resource-shell">
            <div className="toast-stack" aria-live="polite" aria-atomic="false">
                {toasts.map((toast) => (
                    <div className={`toast toast-${toast.type}`} key={toast.id}>
                        <span className="toast-dot" aria-hidden="true"/>
                        <span>{toast.message}</span>
                        <button
                            type="button"
                            className="toast-close"
                            onClick={() => removeToast(toast.id)}
                            aria-label="关闭消息"
                        >
                            ×
                        </button>
                    </div>
                ))}
            </div>

            <div
                className={`mobile-rail-veil ${mobileNavOpen ? "open" : ""}`}
                onClick={() => setMobileNavOpen(false)}
                aria-hidden="true"
            />

            <aside className={`rail resource-rail ${mobileNavOpen ? "open" : ""}`}>
                <div className="rail-head">
                    <Brand/>
                    <button
                        type="button"
                        className="ghost icon-btn rail-close"
                        onClick={() => setMobileNavOpen(false)}
                        aria-label="关闭菜单"
                    >
                        <X size={18} aria-hidden="true"/>
                    </button>
                </div>
                <nav>
                    <button className={view === "dashboard" ? "active" : ""} onClick={() => switchView("dashboard")}>
                        <LayoutGrid aria-hidden="true"/>
                        <span>仪表盘</span>
                    </button>
                    <button className={view === "inbox" ? "active" : ""} onClick={() => switchView("inbox")}>
                        <Inbox aria-hidden="true"/>
                        <span>收件</span>
                        {unreadCount > 0 && <span className="count" title="未读邮件">{unreadCount}</span>}
                    </button>
                    <span className="nav-gap" aria-hidden="true"/>
                    <button className={view === "mailboxes" ? "active" : ""} onClick={() => switchView("mailboxes")}>
                        <AtSign aria-hidden="true"/>
                        <span>Claw</span>
                        <span className="count">{clawMailboxes.length}</span>
                    </button>
                    <button className={view === "inbucket" ? "active" : ""} onClick={() => switchView("inbucket")}>
                        <Layers aria-hidden="true"/>
                        <span>Mailpit</span>
                        <span className="count">{inbucketMailboxes.length}</span>
                    </button>
                    <button className={view === "duck" ? "active" : ""} onClick={() => switchView("duck")}>
                        <Shield aria-hidden="true"/>
                        <span>Duck</span>
                        <span className="count">{duckAddressCount}</span>
                    </button>
                    <span className="nav-gap" aria-hidden="true"/>
                    <button className={view === "connections" ? "active" : ""} onClick={() => switchView("connections")}>
                        <Link2 aria-hidden="true"/>
                        <span>连接</span>
                    </button>
                    <button className={view === "notifications" ? "active" : ""} onClick={() => switchView("notifications")}>
                        <Bell aria-hidden="true"/>
                        <span>通知</span>
                    </button>
                    <button className={view === "settings" ? "active" : ""} onClick={() => switchView("settings")}>
                        <Settings2 aria-hidden="true"/>
                        <span>设置</span>
                    </button>
                </nav>

                <div className="rail-foot">
                    <button type="button" className="rail-item" onClick={handleLogout}>
                        <LogOut aria-hidden="true"/>
                        <span>{t("rail.logout")}</span>
                    </button>
                    {issueCount > 0 && (
                        <button
                            type="button"
                            className="rail-icon alert"
                            title={issueLabel}
                            aria-label={issueLabel}
                            onClick={() => switchView("connections")}
                        >
                            <TriangleAlert aria-hidden="true"/>
                        </button>
                    )}
                    <button
                        type="button"
                        className="rail-icon"
                        title="切换深浅色"
                        aria-label="切换深浅色"
                        onClick={toggleTheme}
                    >
                        <SunMoon aria-hidden="true"/>
                    </button>
                </div>
            </aside>

            <nav className="mobile-tabs" aria-label="常用页面">
                {([["dashboard", LayoutGrid, "仪表盘"], ["inbox", Inbox, "收件"], ["inbucket", Layers, "Mailpit"]] as const)
                    .map(([target, Icon, label]) => (
                        <button
                            key={target}
                            type="button"
                            className={view === target ? "active" : ""}
                            aria-current={view === target ? "page" : undefined}
                            onClick={() => switchView(target)}
                        >
                            <Icon aria-hidden="true"/>
                            <span>{label}</span>
                        </button>
                    ))}
                <button type="button" onClick={() => setMobileNavOpen(true)} aria-expanded={mobileNavOpen}>
                    <Menu aria-hidden="true"/>
                    <span>更多</span>
                </button>
            </nav>

            <section className={`work resource-work ${view === "inbox" ? "inbox-work" : view === "dashboard" ? "dash-work" : ""}`}>
                {view === "inbox" ? <h1 className="sr-only">{titleForView(view)}</h1> : view !== "dashboard" && (
                    <header className="work-head">
                        <div className="meta">
                            <h1 className="h-display">{titleForView(view)}</h1>
                        </div>
                        <div className="actions">
                            {view === "mailboxes" && (
                                <Select
                                    value={selectedConnectionId || ALL_SELECT_VALUE}
                                    onValueChange={(value) => setSelectedConnectionId(value === ALL_SELECT_VALUE ? "" : value)}
                                >
                                    <SelectTrigger className="toolbar-select">
                                        <SelectValue placeholder="全部连接"/>
                                    </SelectTrigger>
                                    <SelectContent>
                                        <SelectItem value={ALL_SELECT_VALUE}>全部连接</SelectItem>
                                        {activeConnections.flatMap((connection) => {
                                            if (!connection.id) return [];
                                            return (
                                                <SelectItem key={connection.id} value={connection.id}>
                                                    {connection.label ?? connection.userEmail ?? connection.workspaceName ?? connection.id}
                                                </SelectItem>
                                            );
                                        })}
                                    </SelectContent>
                                </Select>
                            )}
                            {view === "mailboxes" && (
                                <button
                                    className={`sync-btn ${mailboxSyncBusy ? "syncing" : ""}`}
                                    onClick={handleSyncMailboxes}
                                    disabled={mailboxSyncBusy || ( selectedConnectionId ? !selectedConnection?.hasDashboardCookie : activeConnections.length === 0 )}
                                    title={t("toolbar.syncHint")}
                                    aria-busy={mailboxSyncBusy}
                                >
                                    <span className="sync-icon" aria-hidden="true">↻</span>
                                    <span>{mailboxSyncBusy ? t("toolbar.syncing") : t("toolbar.sync")}</span>
                                </button>
                            )}
                            {view === "duck" && <DuckToolbar duck={duck}/>}
                        </div>
                    </header>
                )}

                {view === "dashboard" && (
                    <DashboardView
                        onlineConnections={onlineConnections}
                        connectionCount={activeConnections.length}
                        inbucketMailboxCount={inbucketMailboxes.length}
                        duckAddressCount={duckAddressCount}
                        mailTotal={mailTotal}
                        unreadCount={unreadCount}
                        listenerSummary={listenerSummary}
                        offlineMailboxCount={offlineMailboxCount}
                        refreshing={mailRefreshBusy}
                        onRefresh={handleRefreshMails}
                        onNavigate={setView}
                        onOpenInbox={handleOpenInbox}
                        onError={reportError}
                    />
                )}

                {view === "connections" && (
                    <ConnectionsView
                        login={clawLogin}
                        connections={connections}
                        busy={clawBusy}
                        onRefresh={handleRefreshConnection}
                        onOpenListeners={handleOpenConnectionListeners}
                        onDisconnect={handleDisconnectConnection}
                        onDelete={handleDeleteConnection}
                    />
                )}

                {view === "mailboxes" && (
                    <MailboxesView
                        mailboxes={visibleMailboxes}
                        clawAuth={selectedConnection}
                        suffix={suffix}
                        setSuffix={setSuffix}
                        onCreate={handleCreateMailbox}
                        onDelete={handleDeleteMailbox}
                        onOpen={handleOpenMailbox}
                        onConfigureRules={(mailbox) => setRulesMailbox(mailbox)}
                    />
                )}

                {view === "inbucket" && (
                    <InbucketView
                        mailboxes={inbucketMailboxes}
                        mailTotal={mailTotal}
                        unreadCount={unreadCount}
                        configured={Boolean(settings.inbucketBaseUrlInput)}
                        onRefresh={() => loadMailboxes().catch(reportError)}
                        onError={reportError}
                        onOpen={handleOpenMailbox}
                        onRemove={handleDeleteMailbox}
                        onOpenSettings={() => setView("settings")}
                    />
                )}

                {view === "duck" && <DuckView duck={duck} activeMailboxes={forwardingMailboxes}/>}

                {view === "inbox" && (
                    <InboxView
                        selectedMailbox={selectedMailbox}
                        connectionId={mailConnectionFilter()}
                        mailboxSelect={mailboxSelect}
                        onCompose={() => setComposeOpen(true)}
                        composeHint={inbucketSelected ? "Mailpit 邮箱只能收信" : selectedMailbox ? "" : "先选择一个 Claw 邮箱才能写信"}
                        scopeLabel={selectedMailbox || (mailSource ? "全部 Mailpit 邮箱" : "全部邮箱")}
                        mails={mails}
                        total={mailTotalCount}
                        offset={mailOffset}
                        pageSize={mailPageSize}
                        keyword={mailKeyword}
                        onKeywordChange={setMailKeyword}
                        unreadOnly={mailUnreadOnly}
                        onUnreadOnlyChange={setMailUnreadOnly}
                        onOffsetChange={setMailOffset}
                        onPageSizeChange={setMailPageSize}
                        selectedMail={selectedMail}
                        onCloseMail={() => setSelectedMail(null)}
                        onSelectMail={(id) => loadMail(id).catch(reportError)}
                        onRefresh={handleRefreshMails}
                        refreshing={mailRefreshBusy}
                        replyUnavailable={selectedMail?.connection_id === INBUCKET_CONNECTION_ID}
                        onMarkedRead={(updated, msg) => {
                            if (updated > 0) {
                                const readAt = new Date().toISOString();
                                // “未读”列表标记后会清空，回到第一页避免停在不存在的页。
                                if (mailUnreadOnly) setMailOffset(0);
                                setMails((items) => items.map((mail) => (
                                    mail.read_at ? mail : {...mail, read_at: readAt}
                                )));
                                if (selectedMail && !selectedMail.read_at) {
                                    setSelectedMail({...selectedMail, read_at: readAt});
                                }
                                loadMails(selectedMailbox, false, mailConnectionFilter(selectedMailbox)).catch(reportError);
                            }
                            showStatus(msg);
                        }}
                        onCleared={(deleted, failed, msg) => {
                            if (deleted > 0) {
                                setMails([]);
                                setSelectedMail(null);
                                setMailOffset(0);
                                loadMails(selectedMailbox, false, mailConnectionFilter(selectedMailbox)).catch(reportError);
                            }
                            showStatus(msg);
                            if (failed > 0) {
                                loadMails(selectedMailbox, false, mailConnectionFilter(selectedMailbox)).catch(reportError);
                            }
                        }}
                        onDeleted={(id, msg) => {
                            setMails((items) => items.filter((mail) => mail.id !== id));
                            setMailTotalCount((count) => Math.max(0, count - 1));
                            loadMailStats().catch(reportError);
                            setSelectedMail(null);
                            showStatus(msg);
                        }}
                        onCopied={showStatus}
                        onReplied={(msg) => showStatus(msg)}
                        onError={reportError}
                        adminPassword={password}
                    />
                )}

                {view === "notifications" && <NotificationsView settings={settings}/>}

                {view === "settings" && (
                    <SettingsView
                        settings={settings}
                        preferences={preferences}
                        listenerBusy={listenerBusy}
                        onRefreshListeners={() => loadListeners()}
                    />
                )}
            </section>

            <ComposeDrawer
                open={composeOpen}
                fromMailbox={selectedMailbox}
                onClose={() => setComposeOpen(false)}
                onSent={(msg) => showStatus(msg)}
                onError={reportError}
            />

            <CommunicationRulesDrawer
                open={Boolean(rulesMailbox)}
                mailbox={rulesMailbox}
                onClose={() => setRulesMailbox(null)}
                onSaved={(updated, msg) => {
                    setMailboxes((items) => items.map((item) => item.id === updated.id ? updated : item));
                    setRulesMailbox(null);
                    showStatus(msg);
                }}
                onError={reportError}
            />

            <ListenersDrawer
                open={listenersDrawerOpen}
                busy={listenerBusy}
                items={visibleListeners}
                onClose={() => setListenersDrawerOpen(false)}
                onRefresh={loadListeners}
            />

            <DuckDialogs duck={duck} activeMailboxes={forwardingMailboxes}/>
        </main>
    );
}
