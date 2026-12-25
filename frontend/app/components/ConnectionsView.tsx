import type {ClawAuthStatus} from "../api";
import {CLAW_LOGIN_DOMAIN, type ClawLogin, normalizeLoginName} from "../hooks/useClawLogin";
import {usePrefs} from "../i18n";

function statusLabel(connection: ClawAuthStatus): string {
    if (connection.connected) return "在线";
    if (connection.status === "disconnected") return "已断开";
    return "未完整";
}

type ConnectionsViewProps = {
    login: ClawLogin;
    connections: ClawAuthStatus[];
    busy: boolean;
    onRefresh: (connectionId: string) => void;
    onOpenListeners: (connection: ClawAuthStatus) => void;
    onDisconnect: (connectionId: string) => void;
    onDelete: (connection: ClawAuthStatus) => void;
};

/** 连接管理页：绑定、刷新、断开和删除 Claw 连接。 */
export function ConnectionsView({
    login,
    connections,
    busy,
    onRefresh,
    onOpenListeners,
    onDisconnect,
    onDelete
}: ConnectionsViewProps) {
    const {t} = usePrefs();
    const {
        clawLoginName,
        setClawLoginName,
        clawLoginCode,
        setClawLoginCode,
        clawCodeSent,
        handleSendClawCode,
        handleVerifyClawCode
    } = login;

    return (
        <section className="connections-page">
            <div className="connection-bind">
                <div>
                    <strong>新增连接</strong>
                    <p>连接管理只负责绑定、刷新、断开和监听健康。</p>
                </div>
                <div className="login-name-field">
                    <input
                        type="text"
                        inputMode="email"
                        value={clawLoginName}
                        onChange={(event) => setClawLoginName(normalizeLoginName(event.target.value))}
                        placeholder={t("conn.input.email")}
                        disabled={busy}
                    />
                    <span>{CLAW_LOGIN_DOMAIN}</span>
                </div>
                {clawCodeSent && (
                    <input
                        value={clawLoginCode}
                        onChange={(event) => setClawLoginCode(event.target.value.replace(/\D/g, ""))}
                        placeholder={t("conn.input.code")}
                        disabled={busy}
                    />
                )}
                <div className="actions">
                    <button onClick={handleSendClawCode} disabled={busy || !clawLoginName}>
                        {clawCodeSent ? t("conn.action.resendCode") : t("conn.action.sendCode")}
                    </button>
                    {clawCodeSent && (
                        <button className="primary" onClick={handleVerifyClawCode}
                                disabled={busy || !clawLoginCode}>
                            {t("conn.action.bind")}
                        </button>
                    )}
                </div>
            </div>

            <div className="connection-grid">
                {connections.map((connection) => (
                    <article className="connection-card"
                             key={connection.id ?? connection.userEmail ?? "unknown"}>
                        <div className="card-head">
                            <div>
                                <h2>{connection.label ?? connection.userEmail ?? connection.workspaceName ?? "未命名连接"}</h2>
                                <div
                                    className="subtle">{connection.workspaceName ?? connection.workspaceId ?? "未识别工作区"}</div>
                            </div>
                            <span
                                className={`tag ${connection.connected ? "ok" : connection.status === "disconnected" ? "muted" : "danger"}`}>
          <span
              className={`dot ${connection.connected ? "live" : connection.status === "disconnected" ? "" : "danger"}`}/>
                                {statusLabel(connection)}
        </span>
                        </div>
                        <dl className="connection-meta">
                            <dt>账号</dt>
                            <dd>{connection.userEmail ?? "—"}</dd>
                            <dt>根邮箱</dt>
                            <dd>{connection.rootPrefix && connection.domain ? `${connection.rootPrefix}@${connection.domain}` : "—"}</dd>
                            <dt>API Key</dt>
                            <dd>{connection.apiKeyPrefix ? `${connection.apiKeyPrefix}···${connection.apiKeySuffix}` : "—"}</dd>
                        </dl>
                        <div className="card-actions">
                            <button onClick={() => connection.id && onRefresh(connection.id)}
                                    disabled={busy || !connection.id}>刷新
                            </button>
                            <button onClick={() => onOpenListeners(connection)}>监听</button>
                            <button className="danger"
                                    onClick={() => connection.id && onDisconnect(connection.id)}
                                    disabled={busy || !connection.id || connection.status === "disconnected"}>断开
                            </button>
                            {!connection.connected && (
                                <button className="danger"
                                        onClick={() => onDelete(connection)}
                                        disabled={busy || !connection.id}>删除
                                </button>
                            )}
                        </div>
                    </article>
                ))}
            </div>
        </section>
    );
}
