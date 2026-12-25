import type {View} from "../shared";

type DashboardViewProps = {
    onlineConnections: number;
    connectionCount: number;
    mailboxCount: number;
    inbucketMailboxCount: number;
    duckAddressCount: number;
    mailTotal: number;
    unreadCount: number;
    listenerSummary: { running: number; total: number; errors: number };
    offlineMailboxCount: number;
    refreshing: boolean;
    onRefresh: () => void;
    onNavigate: (view: View) => void;
};

/** 仪表盘概览。 */
export function DashboardView({
    onlineConnections,
    connectionCount,
    mailboxCount,
    inbucketMailboxCount,
    duckAddressCount,
    mailTotal,
    unreadCount,
    listenerSummary,
    offlineMailboxCount,
    refreshing,
    onRefresh,
    onNavigate
}: DashboardViewProps) {
    const issues = [
        offlineMailboxCount > 0 && `${offlineMailboxCount} 个 Claw 邮箱的连接不在线，可能收不到新邮件，请到连接管理检查或重新绑定。`,
        listenerSummary.errors > 0 && `${listenerSummary.errors} 个监听通道异常，请到连接管理处理。`
    ].filter(Boolean);

    return (
        <section className="dashboard-page">
            <div className="hero-board">
                <h2>共 {mailTotal} 封邮件，{unreadCount} 封未读。</h2>
                <p>{issues.length > 0 ? issues.join(" ") : "没有需要处理的异常。"}</p>
                <div className="hero-actions">
                    <button className="primary" onClick={() => onNavigate("connections")}>查看连接</button>
                    <button onClick={() => onNavigate("mailboxes")}>管理邮箱</button>
                    <button onClick={() => onNavigate("inbox")}>查看邮件</button>
                    <button
                        disabled={refreshing}
                        onClick={onRefresh}
                    >
                        {refreshing ? "刷新中..." : "刷新统计"}
                    </button>
                </div>
            </div>
            <div className="stats-grid">
                <div className="stat-card">
                    <span>连接在线</span><strong>{onlineConnections} / {connectionCount}</strong>
                </div>
                <div className="stat-card">
                    <span>监听通道</span><strong>{listenerSummary.running} / {listenerSummary.total}</strong>
                </div>
                <div className="stat-card"><span>Claw / Mailpit 邮箱</span><strong>{mailboxCount} / {inbucketMailboxCount}</strong>
                </div>
                <div className="stat-card"><span>Duck 邮箱</span><strong>{duckAddressCount}</strong>
                </div>
                <div className="stat-card">
                    <span>邮件总数</span><strong>{mailTotal}</strong>
                </div>
                <div className="stat-card">
                    <span>未读邮件</span><strong>{unreadCount}</strong>
                </div>
            </div>
        </section>
    );
}
