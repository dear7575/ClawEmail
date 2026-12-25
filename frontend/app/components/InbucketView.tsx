import {useEffect, useMemo, useState} from "react";
import {fetchMailboxSummaries, type Mailbox, type MailboxSummary} from "../api";
import {usePrefs} from "../i18n";
import {DEFAULT_LIST_PAGE_SIZE, INBUCKET_CONNECTION_ID} from "../shared";
import {PageHead} from "./PageHead";
import {Avatar} from "./InboxView";
import {relTime} from "./MailboxesView";
import {PagerControls, PagerSearch, type PageSizeOption} from "./TablePager";

type InbucketViewProps = {
    mailboxes: Mailbox[];
    /** 总数或未读数变化时重新读取当前页的邮件概况。 */
    mailTotal: number;
    unreadCount: number;
    configured: boolean;
    onRefresh: () => void;
    onOpen: (mailbox: Mailbox) => void;
    onRemove: (mailbox: Mailbox) => void;
    onError: (error: unknown) => void;
    onOpenSettings: () => void;
};

/** Mailpit 邮箱页：展示由 Mailpit 来信自动创建的临时邮箱。 */
export function InbucketView({
    mailboxes,
    mailTotal,
    unreadCount,
    configured,
    onRefresh,
    onOpen,
    onRemove,
    onError,
    onOpenSettings
}: InbucketViewProps) {
    const {t} = usePrefs();
    const [keyword, setKeyword] = useState("");
    const [offset, setOffset] = useState(0);
    const [pageSize, setPageSize] = useState<PageSizeOption>(DEFAULT_LIST_PAGE_SIZE);
    const matched = useMemo(() => {
        const normalized = keyword.trim().toLowerCase();
        return normalized ? mailboxes.filter((mailbox) => mailbox.email.toLowerCase().includes(normalized)) : mailboxes;
    }, [keyword, mailboxes]);
    // 移除最后一页的最后一条后回到仍有数据的页。
    const pageOffset = Math.min(offset, Math.max(0, Math.ceil(matched.length / pageSize) - 1) * pageSize);
    const pageMailboxes = matched.slice(pageOffset, pageOffset + pageSize);
    const pageKey = pageMailboxes.map((mailbox) => mailbox.email).join("\n");
    const [summaries, setSummaries] = useState<Map<string, MailboxSummary>>(new Map());

    // 只读取当前页，邮箱再多也不会拖慢页面。
    useEffect(() => {
        if (!pageKey) return;
        let cancelled = false;
        fetchMailboxSummaries(INBUCKET_CONNECTION_ID, pageKey.split("\n"))
            .then((items) => {
                if (!cancelled) setSummaries(new Map(items.map((item) => [item.email, item])));
            })
            .catch((error) => {
                if (!cancelled) onError(error);
            });
        return () => {
            cancelled = true;
        };
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [pageKey, mailTotal, unreadCount]);

    if (mailboxes.length === 0) {
        return (
            <>
            <PageHead title="Mailpit 邮箱"/>
            <div className="empty-state">
                <span className="big">暂无 Mailpit 邮箱。</span>
                {configured ? "Mailpit 收到新邮件后，对应的邮箱会自动出现在这里。" : "请先在系统设置中填写 Mailpit 服务地址。"}
                {!configured && (
                    <div className="hero-actions">
                        <button onClick={onOpenSettings}>前往系统设置</button>
                    </div>
                )}
            </div>
            </>
        );
    }

    return (
        <>
        <PageHead title="Mailpit 邮箱">
            <PagerSearch
                keyword={keyword}
                onKeywordChange={setKeyword}
                onOffsetChange={setOffset}
                placeholder="搜索邮箱地址"
            />
        </PageHead>
        <div className="list-scroll">
            <div className="mb-row ib-row head">
                <span>邮箱</span>
                <span>最近邮件</span>
                <span>数量</span>
                <span>首次收信</span>
                <span style={{textAlign: "right"}}>操作</span>
            </div>
            {matched.length === 0 && <div className="empty-state">没有匹配的邮箱。</div>}
            {pageMailboxes.map((mailbox) => {
                const summary = summaries.get(mailbox.email);
                return (
                <div className="mb-row ib-row" key={mailbox.id}>
                    <button type="button" className="mailbox-link" onClick={() => onOpen(mailbox)}>
                        <Avatar name={mailbox.email}/>
                        <span className="e">{mailbox.email}</span>
                    </button>
                    <div className="latest-cell">
                        {summary ? summary.latest_subject || t("inbox.subject.empty") : "还没有邮件"}
                    </div>
                    <div className={summary?.unread ? "count-cell unread" : "count-cell"}>
                        {summary?.unread ? `${summary.unread} 封未读` : `${summary?.total ?? 0} 封`}
                    </div>
                    <div className="time-cell">{relTime(mailbox.created_at, t)}</div>
                    <div className="ops">
                        <button onClick={() => onOpen(mailbox)}>打开</button>
                        <button className="danger" onClick={() => onRemove(mailbox)}>移除</button>
                    </div>
                </div>
                );
            })}
        </div>
        <footer className="list-foot">
            <PagerControls
                offset={pageOffset}
                total={matched.length}
                pageSize={pageSize}
                onOffsetChange={setOffset}
                onPageSizeChange={setPageSize}
                onRefresh={onRefresh}
            />
        </footer>
        </>
    );
}
