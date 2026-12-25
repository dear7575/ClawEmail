import type {View} from "../shared";

type DashboardViewProps = {
    onlineConnections: number;
    connectionCount: number;
    mailboxCount: number;
    inbucketMailboxCount: number;
    duckAddressCount: number;
    mailTotal: number;
    readCount: number;
    unreadCount: number;
    listenerSummary: { running: number; total: number; errors: number };
    selectedMailbox: string;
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
    readCount,
    unreadCount,
    listenerSummary,
    selectedMailbox,
    refreshing,
    onRefresh,
    onNavigate
}: DashboardViewProps) {
    return (
        <section className="dashboard-page">
            <div className="hero-board">
                <h2>{onlineConnections} 个连接正在服务 {mailboxCount} 个 Claw 邮箱，当前列表共 {mailTotal} 封邮件。</h2>
                <p>
                    {listenerSummary.errors > 0 ? "存在监听异常，建议先进入连接管理处理。" : "连接和监听状态正常，可以继续管理邮箱或查看收件。"}
                    {selectedMailbox ? ` 当前邮件统计范围：${selectedMailbox}。` : " 当前邮件统计范围：全部邮箱。"}
                </p>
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
                    <span>当前列表总共</span><strong>{mailTotal}</strong>
                </div>
                <div className="stat-card">
                    <span>已读/未读</span><strong>{readCount} / {unreadCount}</strong>
                </div>
            </div>
        </section>
    );
}
