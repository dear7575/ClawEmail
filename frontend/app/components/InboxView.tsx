import { useEffect, useMemo, useState } from "react";
import { ChevronDown } from "lucide-react";
import { clearMails, deleteMail, markMailsRead, replyMail, type MailDetail, type MailSummary } from "../api";
import { useResizableWidth } from "../hooks/useResizableWidth";
import { plural, usePrefs } from "../i18n";
import { parseMailTime, parseServerTime } from "../time";
import { Button } from "./ui/button";
import { Dialog, DialogContent, DialogDescription, DialogTitle } from "./ui/dialog";
import { TablePager, type PageSizeOption } from "./TablePager";

type Props = {
  selectedMailbox: string;
  /** 当前列表的来源筛选，批量操作必须使用同一范围。 */
  connectionId?: string;
  scopeLabel: string;
  mails: MailSummary[];
  total: number;
  offset: number;
  pageSize: PageSizeOption;
  keyword: string;
  onKeywordChange: (value: string) => void;
  onOffsetChange: (value: number) => void;
  onPageSizeChange: (value: PageSizeOption) => void;
  selectedMail: MailDetail | null;
  onSelectMail: (id: number) => void;
  onRefresh: () => void;
  refreshing?: boolean;
  replyUnavailable?: boolean;
  onMarkedRead: (updated: number, msg: string) => void;
  onCleared: (deleted: number, failed: number, msg: string) => void;
  onDeleted: (id: number, msg: string) => void;
  onReplied: (msg: string) => void;
  onError: (msg: string) => void;
  adminPassword: string;
};

function recipientAddress(value: string | null | undefined): string {
  const raw = value?.trim() || "";
  const addresses = Array.from(raw.matchAll(/<\s*([^<>]+?)\s*>/g), (match) => match[1].trim()).filter(Boolean);
  return addresses.length ? addresses.join(", ") : raw.replace(/^[<\s]+|[>\s]+$/g, "");
}

function fmtTime(value: string | null, source: "mail" | "db" = "db"): string {
  if (!value) return "—";
  const date = source === "mail" ? parseMailTime(value) : parseServerTime(value);
  if (Number.isNaN(date.getTime())) return value;
  const today = new Date();
  const sameDay = date.toDateString() === today.toDateString();
  if (sameDay) {
    return date.toLocaleTimeString([], { hour: "2-digit", minute: "2-digit" });
  }
  return date.toLocaleDateString([], { month: "short", day: "2-digit" });
}

function fmtFull(value: string | null, source: "mail" | "db" = "db"): string {
  if (!value) return "—";
  const date = source === "mail" ? parseMailTime(value) : parseServerTime(value);
  if (Number.isNaN(date.getTime())) return value;
  return date.toLocaleString();
}

function mailTime(mail: MailSummary | MailDetail): { value: string | null; source: "mail" | "db" } {
  return mail.received_at
    ? { value: mail.received_at, source: "mail" }
    : { value: mail.created_at, source: "db" };
}

export function InboxView({
  selectedMailbox,
  connectionId,
  scopeLabel,
  mails,
  total,
  offset,
  pageSize,
  keyword,
  onKeywordChange,
  onOffsetChange,
  onPageSizeChange,
  selectedMail,
  onSelectMail,
  onRefresh,
  refreshing = false,
  replyUnavailable = false,
  onMarkedRead,
  onCleared,
  onDeleted,
  onReplied,
  onError,
  adminPassword
}: Props) {
  const { t } = usePrefs();
  const list = useResizableWidth({
    storageKey: "inbox.listWidth",
    initial: 360,
    min: 260,
    max: 560
  });
  const [replyBody, setReplyBody] = useState("");
  const [replyAll, setReplyAll] = useState(false);
  const [replyHtml, setReplyHtml] = useState(false);
  const [replyBusy, setReplyBusy] = useState(false);
  const [deleteBusy, setDeleteBusy] = useState(false);
  const [deleteConfirmOpen, setDeleteConfirmOpen] = useState(false);
  const [markReadBusy, setMarkReadBusy] = useState(false);
  const [clearBusy, setClearBusy] = useState(false);
  const [clearConfirmOpen, setClearConfirmOpen] = useState(false);
  const [expandedMailboxGroups, setExpandedMailboxGroups] = useState<Set<string>>(() => new Set());
  const groupedMails = useMemo(() => {
    const groups = new Map<string, {key: string; label: string; items: MailSummary[]}>();
    for (const mail of mails) {
      const label = recipientAddress(mail.address) || "—";
      const key = label.toLowerCase();
      const group = groups.get(key) ?? {key, label, items: []};
      group.items.push(mail);
      groups.set(key, group);
    }
    return Array.from(groups.values());
  }, [mails, t]);

  useEffect(() => {
    setDeleteConfirmOpen(false);
  }, [selectedMail?.id]);

  async function handleReply() {
    if (!selectedMail || !replyBody) return;
    setReplyBusy(true);
    try {
      await replyMail({
        mailId: selectedMail.id,
        body: replyBody,
        html: replyHtml,
        toAll: replyAll
      });
      setReplyBody("");
      setReplyAll(false);
      setReplyHtml(false);
      onReplied(t("flash.reply.sent"));
    } catch (err) {
      onError(err instanceof Error ? err.message : String(err));
    } finally {
      setReplyBusy(false);
    }
  }

  async function handleDeleteMail() {
    if (!selectedMail) return;
    setDeleteBusy(true);
    try {
      const mailId = selectedMail.id;
      await deleteMail(mailId);
      setDeleteConfirmOpen(false);
      onDeleted(mailId, t("flash.mail.deleted"));
    } catch (err) {
      onError(err instanceof Error ? err.message : String(err));
    } finally {
      setDeleteBusy(false);
    }
  }

  async function handleClearMails() {
    setClearBusy(true);
    try {
      const result = await clearMails({
        mailbox: selectedMailbox || undefined,
        connectionId,
        keyword: keyword.trim() || undefined
      });
      setClearConfirmOpen(false);
      onCleared(
        result.deleted,
        result.failed,
        result.failed > 0
          ? `已删除 ${result.deleted} 封邮件，${result.failed} 封删除失败`
          : `已清空 ${result.deleted} 封邮件`
      );
    } catch (err) {
      onError(err instanceof Error ? err.message : String(err));
    } finally {
      setClearBusy(false);
    }
  }

  async function handleMarkAllRead() {
    setMarkReadBusy(true);
    try {
      const result = await markMailsRead({
        mailbox: selectedMailbox || undefined,
        connectionId,
        keyword: keyword.trim() || undefined
      });
      onMarkedRead(result.updated, result.updated > 0 ? `已标记 ${result.updated} 封邮件为已读` : "没有未读邮件");
    } catch (err) {
      onError(err instanceof Error ? err.message : String(err));
    } finally {
      setMarkReadBusy(false);
    }
  }

  function renderMailRow(mail: MailSummary, recipient?: string) {
    const time = mailTime(mail);
    const unread = !mail.read_at;
    return (
      <button
        key={mail.id}
        className={`mail-row ${selectedMail?.id === mail.id ? "selected" : ""} ${unread ? "unread" : "read"}`}
        onClick={() => onSelectMail(mail.id)}
      >
        <span className="subj">
          {mail.subject || t("inbox.subject.empty")}
          <span className={`read-badge ${unread ? "unread" : "read"}`}>
            {unread ? "未读" : "已读"}
          </span>
        </span>
        <span className="time">{fmtTime(time.value, time.source)}</span>
        <span className="meta">
          <span className="from">{mail.source || t("inbox.unknownSender")}</span>
          {recipient && <span className="from">→ {recipient}</span>}
          {mail.has_attachments ? <span className="att">◇</span> : null}
        </span>
      </button>
    );
  }

  return (
    <div
      className="inbox"
      style={{ ["--list-width" as string]: `${list.width}px` }}
    >
      <section className="list-pane">
        <div className="pane-head">
          <span className="label">{scopeLabel}</span>
          <span className="inbox-actions">
            <span className="tag muted">{plural(t, "inbox.list.count", total)}</span>
            <span className="inbox-action-buttons">
              <button
                onClick={handleMarkAllRead}
                disabled={mails.length === 0 || markReadBusy}
              >
                {markReadBusy ? "标记中" : "一键已读"}
              </button>
              <button
                className="danger"
                onClick={() => setClearConfirmOpen(true)}
                disabled={mails.length === 0 || clearBusy}
              >
                {clearBusy ? "清空中" : "清空邮件"}
              </button>
            </span>
          </span>
        </div>
        <TablePager
          className="inbox-pager"
          keyword={keyword}
          onKeywordChange={onKeywordChange}
          offset={offset}
          total={total}
          pageSize={pageSize}
          onOffsetChange={onOffsetChange}
          onPageSizeChange={onPageSizeChange}
          onRefresh={onRefresh}
          refreshing={refreshing}
          placeholder="搜索邮箱、发件人、主题、正文"
        />
        <div className="scroll">
          {mails.length === 0 && (
            <div className="empty-state" style={{ margin: 16, border: "1px dashed var(--line)" }}>
              <span className="big">{t("inbox.list.empty.head")}</span>
              {t("inbox.list.empty.body")}
            </div>
          )}
          {groupedMails.map((group) => {
            // 只有一个收件地址或地址下只有一封邮件时，折叠分组只会多一次点击。
            if (groupedMails.length === 1) return group.items.map((mail) => renderMailRow(mail));
            if (group.items.length === 1) return renderMailRow(group.items[0], group.label);
            const expanded = expandedMailboxGroups.has(group.key);
            const unreadCount = group.items.filter((mail) => !mail.read_at).length;
            return (
              <section className="mail-group" key={group.key}>
                <button
                  type="button"
                  className="mail-group-toggle"
                  onClick={() => setExpandedMailboxGroups((current) => {
                    const next = new Set(current);
                    if (next.has(group.key)) next.delete(group.key);
                    else next.add(group.key);
                    return next;
                  })}
                  aria-expanded={expanded}
                >
                  <ChevronDown className={expanded ? "mail-group-chevron" : "mail-group-chevron collapsed"} size={15} aria-hidden="true" />
                  <span className="mail-group-address">{group.label}</span>
                  <span className="mail-group-count">
                    {group.items.length} 封{unreadCount ? ` · ${unreadCount} 未读` : ""}
                  </span>
                </button>
                {expanded && group.items.map((mail) => renderMailRow(mail))}
              </section>
            );
          })}
        </div>
      </section>

      <div
        className={`list-resizer ${list.dragging ? "dragging" : ""}`}
        onPointerDown={list.onPointerDown}
        role="separator"
        aria-orientation="vertical"
        aria-label="resize mail list"
      />

      <section className="detail-pane">
        {!selectedMail && (
          <div className="detail-empty">
            {t("inbox.empty.head")}
            <small>{t("inbox.empty.hint")}</small>
          </div>
        )}
        {selectedMail && (() => {
          const time = mailTime(selectedMail);
          return (
          <>
            <div className="detail-head">
              <div className="crumbs">
                <span>{t("inbox.detail.thread")}</span>
                <span style={{ color: "var(--text-4)" }}>/</span>
                <span className="mono">#{selectedMail.id}</span>
                {selectedMail.has_attachments ? (
                  <span className="tag ok">{t("inbox.detail.attachments")}</span>
                ) : null}
                <button
                  className="danger detail-delete"
                  onClick={() => setDeleteConfirmOpen(true)}
                  disabled={deleteBusy}
                >
                  {deleteBusy ? t("inbox.detail.deleting") : t("inbox.detail.delete")}
                </button>
              </div>
              <h2>{selectedMail.subject || t("inbox.subject.empty")}</h2>
              <dl>
                <dt>{t("inbox.detail.from")}</dt>
                <dd className="mono">{selectedMail.source || "—"}</dd>
                <dt>{t("inbox.detail.to")}</dt>
                <dd className="mono">{recipientAddress(selectedMail.address) || t("time.dash")}</dd>
                <dt>{t("inbox.detail.at")}</dt>
                <dd className="mono">{fmtFull(time.value, time.source)}</dd>
              </dl>
            </div>

            <div className="detail-body">
              {selectedMail.html ? (
                <div className="frame">
                  {/* 邮件 HTML 不可信：不授予 allow-scripts / allow-same-origin，避免脚本读取后台凭据。 */}
                  <iframe
                    title="mail-html"
                    sandbox="allow-popups allow-popups-to-escape-sandbox"
                    srcDoc={selectedMail.html}
                  />
                </div>
              ) : (
                <pre>{selectedMail.text || t("inbox.body.empty")}</pre>
              )}
            </div>

            {selectedMail.attachments.length > 0 && (
              <div className="attachments">
                <span className="label">
                  {plural(t, "inbox.attCount", selectedMail.attachments.length)}
                </span>
                {selectedMail.attachments.map((item) => (
                  <a
                    key={item.id}
                    href={`/api/mails/${selectedMail.id}/attachments/${encodeURIComponent(item.provider_part_id)}?token=${encodeURIComponent(adminPassword)}`}
                  >
                    {item.filename || item.provider_part_id}
                    {item.size ? (
                      <span style={{ color: "var(--text-4)" }}>
                        {" · "}{Math.ceil(item.size / 1024)} {t("size.kb")}
                      </span>
                    ) : null}
                  </a>
                ))}
              </div>
            )}

            {replyUnavailable ? (
              <p>Mailpit 不支持从收件管理回复。</p>
            ) : (
              <div className="reply-box">
                <div className="head">
                  <span className="label">{t("inbox.reply.label")}</span>
                  <span className="opts">
                    <label>
                      <input type="checkbox" checked={replyAll} onChange={(event) => setReplyAll(event.target.checked)} />
                      {t("inbox.reply.all")}
                    </label>
                    <label>
                      <input type="checkbox" checked={replyHtml} onChange={(event) => setReplyHtml(event.target.checked)} />
                      {t("inbox.reply.html")}
                    </label>
                  </span>
                </div>
                <textarea
                  value={replyBody}
                  onChange={(event) => setReplyBody(event.target.value)}
                  placeholder={t("time.dash")}
                />
                <div className="row">
                  <span />
                  <button
                    className="primary"
                    onClick={handleReply}
                    disabled={!replyBody || replyBusy}
                  >
                    {replyBusy ? t("inbox.reply.sending") : t("inbox.reply.dispatch")}
                  </button>
                </div>
              </div>
            )}
          </>
          );
        })()}
      </section>

      <Dialog
        open={deleteConfirmOpen && Boolean(selectedMail)}
        onOpenChange={(open) => {
          if (!deleteBusy) setDeleteConfirmOpen(open);
        }}
      >
        {selectedMail ? (
          <DialogContent
            className="confirm-dialog"
            onEscapeKeyDown={(event) => {
              if (deleteBusy) event.preventDefault();
            }}
            onPointerDownOutside={(event) => {
              if (deleteBusy) event.preventDefault();
            }}
          >
            <div className="confirm-copy">
              <DialogTitle>{t("inbox.confirm.title")}</DialogTitle>
              <DialogDescription>{t("inbox.confirm.delete")}</DialogDescription>
            </div>
            <div className="confirm-mail">
              <strong>{selectedMail.subject || t("inbox.subject.empty")}</strong>
              <span className="mono">{selectedMail.source || t("inbox.unknownSender")}</span>
            </div>
            <div className="confirm-actions">
              <Button
                variant="ghost"
                onClick={() => setDeleteConfirmOpen(false)}
                disabled={deleteBusy}
              >
                {t("inbox.confirm.cancel")}
              </Button>
              <Button
                variant="danger"
                onClick={handleDeleteMail}
                disabled={deleteBusy}
              >
                {deleteBusy ? t("inbox.detail.deleting") : t("inbox.confirm.confirm")}
              </Button>
            </div>
          </DialogContent>
        ) : null}
      </Dialog>

      <Dialog
        open={clearConfirmOpen}
        onOpenChange={(open) => {
          if (!clearBusy) setClearConfirmOpen(open);
        }}
      >
        <DialogContent
          className="confirm-dialog"
          onEscapeKeyDown={(event) => {
            if (clearBusy) event.preventDefault();
          }}
          onPointerDownOutside={(event) => {
            if (clearBusy) event.preventDefault();
          }}
        >
          <div className="confirm-copy">
            <DialogTitle>清空邮件</DialogTitle>
            <DialogDescription>
              {keyword.trim()
                ? `将删除所有匹配“${keyword.trim()}”的邮件（包括其他分页），并同步删除远端邮件。`
                : "将删除当前范围内的全部邮件（包括其他分页），并同步删除远端邮件。"}
            </DialogDescription>
          </div>
          <div className="confirm-mail">
            <strong>{scopeLabel}</strong>
            <span className="mono">{total} 封邮件</span>
          </div>
          <div className="confirm-actions">
            <Button
              variant="ghost"
              onClick={() => setClearConfirmOpen(false)}
              disabled={clearBusy}
            >
              取消
            </Button>
            <Button
              variant="danger"
              onClick={handleClearMails}
              disabled={clearBusy || mails.length === 0}
            >
              {clearBusy ? "清空中..." : "确认清空"}
            </Button>
          </div>
        </DialogContent>
      </Dialog>
    </div>
  );
}
