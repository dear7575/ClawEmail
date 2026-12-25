import {useEffect, useState} from "react";
import {CircleAlert, RefreshCw} from "lucide-react";
import {type DailyMailCount, fetchDailyMailCounts, fetchMails, type MailSummary} from "../api";
import {usePrefs} from "../i18n";
import type {View} from "../shared";
import {DailyChart} from "./DailyChart";
import {Avatar, fmtTime, mailTime, parseSender} from "./InboxView";
import {WaveCanvas} from "./WaveCanvas";

const RECENT_MAIL_COUNT = 5;

type DashboardViewProps = {
    onlineConnections: number;
    connectionCount: number;
    inbucketMailboxCount: number;
    duckAddressCount: number;
    mailTotal: number;
    unreadCount: number;
    listenerSummary: { running: number; total: number; errors: number };
    offlineMailboxCount: number;
    refreshing: boolean;
    onRefresh: () => void;
    onNavigate: (view: View) => void;
    onOpenInbox: (mailId?: number) => void;
    onError: (error: unknown) => void;
};

/** 仪表盘概览：未读数、异常提醒、关键数字、收信曲线和最近邮件。 */
export function DashboardView({
    onlineConnections,
    connectionCount,
    inbucketMailboxCount,
    duckAddressCount,
    mailTotal,
    unreadCount,
    listenerSummary,
    offlineMailboxCount,
    refreshing,
    onRefresh,
    onNavigate,
    onOpenInbox,
    onError
}: DashboardViewProps) {
    const {t} = usePrefs();
    const [recentMails, setRecentMails] = useState<MailSummary[] | null>(null);
    const [dailyCounts, setDailyCounts] = useState<DailyMailCount[] | null>(null);

    // 总数或未读数变化说明有新邮件、读信或删除，此时重新读取。
    useEffect(() => {
        let cancelled = false;
        function report(error: unknown) {
            if (!cancelled) onError(error);
        }
        fetchMails(undefined, RECENT_MAIL_COUNT)
            .then((result) => {
                if (!cancelled) setRecentMails(result.items);
            })
            .catch(report);
        fetchDailyMailCounts()
            .then((items) => {
                if (!cancelled) setDailyCounts(items);
            })
            .catch(report);
        return () => {
            cancelled = true;
        };
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [mailTotal, unreadCount]);

    const issues = [
        offlineMailboxCount > 0 && `${offlineMailboxCount} 个邮箱离线`,
        listenerSummary.errors > 0 && `${listenerSummary.errors} 个监听异常`
    ].filter(Boolean).join("，");
    const today = new Date().toLocaleDateString("zh-CN", {month: "long", day: "numeric", weekday: "long"});
    const todayCount = dailyCounts?.[dailyCounts.length - 1]?.count;

    return (
        <div className="dashboard-page">
            <section className="dash-hero">
                <WaveCanvas center={0.32} amplitude={0.24}/>
                <p>{today}</p>
                <h1>{unreadCount > 0 ? `${unreadCount.toLocaleString()} 封未读邮件` : "全部看完了"}</h1>
                <div className="dash-actions">
                    <button type="button" className="primary" onClick={() => onOpenInbox()}>查看收件</button>
                    {issues && (
                        <button type="button" className="dash-issue" onClick={() => onNavigate("connections")}>
                            <CircleAlert aria-hidden="true"/>
                            {issues}
                        </button>
                    )}
                    <button
                        type="button"
                        className={`icon-btn ${refreshing ? "is-loading" : ""}`}
                        onClick={onRefresh}
                        disabled={refreshing}
                        title={refreshing ? "刷新中" : "刷新"}
                        aria-label={refreshing ? "刷新中" : "刷新"}
                        aria-busy={refreshing}
                    >
                        <RefreshCw aria-hidden="true"/>
                    </button>
                </div>
            </section>

            <dl className="dash-stats">
                <div><dt>邮件总数</dt><dd>{mailTotal.toLocaleString()}</dd></div>
                <div><dt>Mailpit 邮箱</dt><dd>{inbucketMailboxCount.toLocaleString()}</dd></div>
                <div><dt>Duck 地址</dt><dd>{duckAddressCount.toLocaleString()}</dd></div>
                <div>
                    <dt>连接在线</dt>
                    <dd>{onlineConnections}<small> / {connectionCount}</small></dd>
                </div>
            </dl>

            <div className="dash-columns">
                <section>
                    <header>
                        <h2>最近两周收信</h2>
                        {todayCount !== undefined && <span>今天 {todayCount.toLocaleString()} 封</span>}
                    </header>
                    {dailyCounts && <DailyChart items={dailyCounts}/>}
                </section>

                <section>
                    <header>
                        <h2>最近邮件</h2>
                        <button type="button" onClick={() => onOpenInbox()}>查看全部</button>
                    </header>
                    {recentMails?.length === 0 && <p className="dash-empty">还没有邮件，收到后会显示在这里。</p>}
                    {recentMails?.map((mail) => {
                        const time = mailTime(mail);
                        const sender = parseSender(mail.source).name || t("inbox.unknownSender");
                        return (
                            <button
                                key={mail.id}
                                type="button"
                                className={`dash-mail ${mail.read_at ? "" : "unread"}`}
                                onClick={() => onOpenInbox(mail.id)}
                            >
                                <Avatar name={sender}/>
                                <span className="from">
                                    {!mail.read_at && <span className="sr-only">未读 </span>}
                                    {sender}
                                </span>
                                <span className="time">{fmtTime(time.value, time.source)}</span>
                                <span className="subj">{mail.subject || t("inbox.subject.empty")}</span>
                            </button>
                        );
                    })}
                </section>
            </div>
        </div>
    );
}
