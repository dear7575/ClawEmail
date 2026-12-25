import {useEffect, useState} from "react";
import {AtSign, ChevronRight, Mailbox, Shield, TriangleAlert} from "lucide-react";
import {fetchMails, type MailSummary} from "../api";
import {usePrefs} from "../i18n";
import type {View} from "../shared";
import {fmtTime, mailTime, parseSender} from "./InboxView";

const RECENT_MAIL_COUNT = 6;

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
    onNavigate: (view: View) => void;
    onOpenInbox: (mailId?: number) => void;
    onError: (error: unknown) => void;
};

/** 仪表盘概览：异常提醒、关键数字、最近邮件和邮箱入口。 */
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
    onNavigate,
    onOpenInbox,
    onError
}: DashboardViewProps) {
    const {t} = usePrefs();
    const [recentMails, setRecentMails] = useState<MailSummary[] | null>(null);

    // 总数或未读数变化说明有新邮件、读信或删除，此时重新读取最近邮件。
    useEffect(() => {
        let cancelled = false;
        fetchMails(undefined, RECENT_MAIL_COUNT)
            .then((result) => {
                if (!cancelled) setRecentMails(result.items);
            })
            .catch((error) => {
                if (!cancelled) onError(error);
            });
        return () => {
            cancelled = true;
        };
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [mailTotal, unreadCount]);

    const issues = [
        offlineMailboxCount > 0 && `${offlineMailboxCount} 个 Claw 邮箱的连接不在线，可能收不到新邮件。`,
        listenerSummary.errors > 0 && `${listenerSummary.errors} 个监听通道异常。`
    ].filter(Boolean);

    const mailboxLinks: Array<{ view: View; icon: typeof AtSign; name: string; hint: string; count: number }> = [
        {view: "mailboxes", icon: AtSign, name: "Claw", hint: "可收信和发信", count: mailboxCount},
        {view: "inbucket", icon: Mailbox, name: "Mailpit", hint: "临时邮箱，只收信", count: inbucketMailboxCount},
        {view: "duck", icon: Shield, name: "Duck", hint: "转发地址", count: duckAddressCount}
    ];

    return (
        <section className="dashboard-page">
            {issues.length > 0 && (
                <div className="dash-alert">
                    <TriangleAlert size={18} aria-hidden="true"/>
                    <span>{issues.join(" ")}</span>
                    <button type="button" onClick={() => onNavigate("connections")}>检查连接</button>
                </div>
            )}

            <dl className="dash-stats">
                <div><dt>未读邮件</dt><dd>{unreadCount}</dd></div>
                <div><dt>邮件总数</dt><dd>{mailTotal}</dd></div>
                <div><dt>连接在线</dt><dd>{onlineConnections}<small> / {connectionCount}</small></dd></div>
                <div><dt>监听通道</dt><dd>{listenerSummary.running}<small> / {listenerSummary.total}</small></dd></div>
            </dl>

            <div className="dash-columns">
                <section className="dash-panel">
                    <header>
                        <h2>最近邮件</h2>
                        <button type="button" className="ghost" onClick={() => onOpenInbox()}>查看全部</button>
                    </header>
                    {recentMails?.length === 0 && <p className="dash-empty">还没有邮件，收到后会显示在这里。</p>}
                    {recentMails?.map((mail) => {
                        const time = mailTime(mail);
                        return (
                            <button
                                key={mail.id}
                                type="button"
                                className={`dash-mail ${mail.read_at ? "" : "unread"}`}
                                onClick={() => onOpenInbox(mail.id)}
                            >
                                <span className="from">
                                    {!mail.read_at && <span className="sr-only">未读 </span>}
                                    {parseSender(mail.source).name || t("inbox.unknownSender")}
                                </span>
                                <span className="subj">{mail.subject || t("inbox.subject.empty")}</span>
                                <span className="time">{fmtTime(time.value, time.source)}</span>
                            </button>
                        );
                    })}
                </section>

                <section className="dash-panel">
                    <header><h2>邮箱</h2></header>
                    {mailboxLinks.map(({view, icon: Icon, name, hint, count}) => (
                        <button key={view} type="button" className="dash-link" onClick={() => onNavigate(view)}>
                            <Icon size={18} aria-hidden="true"/>
                            <span>{name}<small>{hint}</small></span>
                            <strong>{count}</strong>
                            <ChevronRight size={16} aria-hidden="true"/>
                        </button>
                    ))}
                </section>
            </div>
        </section>
    );
}
