import type {Mailbox} from "../api";
import {usePrefs} from "../i18n";
import {relTime} from "./MailboxesView";

type InbucketViewProps = {
    mailboxes: Mailbox[];
    configured: boolean;
    onOpen: (mailbox: Mailbox) => void;
    onRemove: (mailbox: Mailbox) => void;
    onOpenSettings: () => void;
};

/** Mailpit 邮箱页：展示由 Mailpit 来信自动创建的临时邮箱。 */
export function InbucketView({mailboxes, configured, onOpen, onRemove, onOpenSettings}: InbucketViewProps) {
    const {t} = usePrefs();

    if (mailboxes.length === 0) {
        return (
            <div className="empty-state">
                <span className="big">暂无 Mailpit 邮箱。</span>
                {configured ? "Mailpit 收到新邮件后，对应的邮箱会自动出现在这里。" : "请先在系统设置中填写 Mailpit 服务地址。"}
                {!configured && (
                    <div className="hero-actions">
                        <button onClick={onOpenSettings}>前往系统设置</button>
                    </div>
                )}
            </div>
        );
    }

    return (
        <div className="mb-table">
            <div className="mb-row ib-row head">
                <span>邮箱</span>
                <span>首次收信</span>
                <span style={{textAlign: "right"}}>操作</span>
            </div>
            {mailboxes.map((mailbox) => (
                <div className="mb-row ib-row" key={mailbox.id}>
                    <div className="email-cell">
                        <span className="e">{mailbox.email}</span>
                    </div>
                    <div className="time-cell">{relTime(mailbox.created_at, t)}</div>
                    <div className="ops">
                        <button onClick={() => onOpen(mailbox)}>打开</button>
                        <button className="danger" onClick={() => onRemove(mailbox)}>移除</button>
                    </div>
                </div>
            ))}
        </div>
    );
}
