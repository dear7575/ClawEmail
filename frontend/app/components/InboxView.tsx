import { type KeyboardEvent, type ReactNode, useEffect, useMemo, useState } from "react";
import { ArrowLeft, CheckCheck, MailOpen, Paperclip, RefreshCw, SquarePen, Trash2 } from "lucide-react";
import { clearMails, deleteMail, markMailsRead, replyMail, type MailDetail, type MailSummary } from "../api";
import { useResizableWidth } from "../hooks/useResizableWidth";
import { plural, usePrefs } from "../i18n";
import { copyText } from "../lib/clipboard";
import { mailVerificationCode } from "../lib/verificationCode";
import { parseMailTime, parseServerTime } from "../time";
import { Button } from "./ui/button";
import { Dialog, DialogContent, DialogDescription, DialogTitle } from "./ui/dialog";
import { MoreMenu } from "./MoreMenu";
import { PagerControls, PagerSearch, type PageSizeOption } from "./TablePager";

type Props = {
  selectedMailbox: string;
  /** 当前列表的来源筛选，批量操作必须使用同一范围。 */
  connectionId?: string;
  scopeLabel: string;
  mailboxSelect: ReactNode;
  onCompose: () => void;
  /** 非空时不能写信，内容为原因。 */
  composeHint: string;
  mails: MailSummary[];
  total: number;
  offset: number;
  pageSize: PageSizeOption;
  keyword: string;
  onKeywordChange: (value: string) => void;
  unreadOnly: boolean;
  onUnreadOnlyChange: (value: boolean) => void;
  onOffsetChange: (value: number) => void;
  onPageSizeChange: (value: PageSizeOption) => void;
  selectedMail: MailDetail | null;
  onSelectMail: (id: number) => void;
  /** 手机上从正文返回列表。 */
  onCloseMail: () => void;
  onCopied: (msg: string) => void;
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

/** 发件人首字头像。 */
export function Avatar({ name }: { name: string }) {
  return <span className="avatar" aria-hidden="true">{(Array.from(name)[0] ?? "?").toUpperCase()}</span>;
}

function recipientAddress(value: string | null | undefined): string {
  const raw = value?.trim() || "";
  const addresses = Array.from(raw.matchAll(/<\s*([^<>]+?)\s*>/g), (match) => match[1].trim()).filter(Boolean);
  return addresses.length ? addresses.join(", ") : raw.replace(/^[<\s]+|[>\s]+$/g, "");
}

/** 拆分 "名称 <地址>" 形式的发件人；没有名称时用地址代替。 */
export function parseSender(value: string | null | undefined): { name: string; address: string } {
  const raw = value?.trim() || "";
  const match = raw.match(/^(.*?)<\s*([^<>]+?)\s*>\s*$/);
  if (!match) return { name: raw, address: raw };
  const name = match[1].trim().replace(/^"(.*)"$/, "$1").trim();
  return { name: name || match[2], address: match[2] };
}

/** 在邮件列表中用上下键移动焦点，回车由按钮自身处理。 */
function handleListKeyDown(event: KeyboardEvent<HTMLElement>) {
  if (event.key !== "ArrowDown" && event.key !== "ArrowUp") return;
  const rows = Array.from(event.currentTarget.querySelectorAll<HTMLButtonElement>(".mail-row"));
  const current = rows.indexOf(document.activeElement as HTMLButtonElement);
  if (current < 0) return;
  event.preventDefault();
  rows[current + (event.key === "ArrowDown" ? 1 : -1)]?.focus();
}

export function fmtTime(value: string | null, source: "mail" | "db" = "db"): string {
  if (!value) return "—";
  const date = source === "mail" ? parseMailTime(value) : parseServerTime(value);
  if (Number.isNaN(date.getTime())) return value;
  const today = new Date();
  const sameDay = date.toDateString() === today.toDateString();
  if (sameDay) {
    return date.toLocaleTimeString("zh-CN", { hour: "2-digit", minute: "2-digit", hour12: false });
  }
  return date.toLocaleDateString("zh-CN", { month: "long", day: "numeric" });
}

function fmtFull(value: string | null, source: "mail" | "db" = "db"): string {
  if (!value) return "—";
  const date = source === "mail" ? parseMailTime(value) : parseServerTime(value);
  if (Number.isNaN(date.getTime())) return value;
  return date.toLocaleString("zh-CN", { dateStyle: "long", timeStyle: "short", hour12: false });
}

export function mailTime(mail: MailSummary | MailDetail): { value: string | null; source: "mail" | "db" } {
  return mail.received_at
    ? { value: mail.received_at, source: "mail" }
    : { value: mail.created_at, source: "db" };
}

export function InboxView({
  selectedMailbox,
  connectionId,
  scopeLabel,
  mailboxSelect,
  onCompose,
  composeHint,
  mails,
  total,
  offset,
  pageSize,
  keyword,
  onKeywordChange,
  unreadOnly,
  onUnreadOnlyChange,
  onOffsetChange,
  onPageSizeChange,
  selectedMail,
  onSelectMail,
  onCloseMail,
  onCopied,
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
    initial: 388,
    min: 300,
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

  const verificationCode = useMemo(
    () => (selectedMail ? mailVerificationCode(selectedMail) : null),
    [selectedMail]
  );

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

  function renderMailRow(mail: MailSummary) {
    const time = mailTime(mail);
    const unread = !mail.read_at;
    const recipient = recipientAddress(mail.address) || mail.mailbox_email;
    const senderName = parseSender(mail.source).name || t("inbox.unknownSender");
    return (
      <button
        key={mail.id}
        type="button"
        className={`mail-row ${selectedMail?.id === mail.id ? "selected" : ""} ${unread ? "unread" : "read"}`}
        onClick={() => onSelectMail(mail.id)}
      >
        <Avatar name={senderName} />
        <span className="from">
          {unread && <span className="sr-only">未读 </span>}
          {senderName}
        </span>
        <span className="time">{fmtTime(time.value, time.source)}</span>
        <span className="subj">
          {mail.subject || t("inbox.subject.empty")}
          {mail.has_attachments ? <Paperclip size={13} aria-label={t("inbox.detail.attachments")} /> : null}
        </span>
        {!selectedMailbox && <span className="to">发给 {recipient}</span>}
      </button>
    );
  }

  return (
    <div
      className={`inbox ${selectedMail ? "reading" : ""}`}
      style={{ ["--list-width" as string]: `${list.width}px` }}
    >
      <section className="list-pane">
        <div className="pane-head">
          {mailboxSelect}
          <span className="inbox-actions">
            <button
              type="button"
              className="ghost icon-btn"
              onClick={onCompose}
              disabled={Boolean(composeHint)}
              title={composeHint || "写信"}
              aria-label="写信"
            >
              <SquarePen size={17} aria-hidden="true" />
            </button>
            <button
              type="button"
              className={`ghost icon-btn ${refreshing ? "is-loading" : ""}`}
              onClick={onRefresh}
              disabled={refreshing}
              title={refreshing ? "刷新中" : "刷新"}
              aria-label={refreshing ? "刷新中" : "刷新"}
              aria-busy={refreshing}
            >
              <RefreshCw size={16} aria-hidden="true" />
            </button>
            <MoreMenu label="更多操作">
              <button
                type="button"
                role="menuitem"
                onClick={handleMarkAllRead}
                disabled={mails.length === 0 || markReadBusy}
              >
                <CheckCheck size={16} aria-hidden="true" />
                {markReadBusy ? "标记中" : "一键已读"}
              </button>
              <button
                type="button"
                role="menuitem"
                className="danger"
                onClick={() => setClearConfirmOpen(true)}
                // 清空会连已读邮件一起删除，只看未读时不提供，避免误删。
                disabled={mails.length === 0 || clearBusy || unreadOnly}
                title={unreadOnly ? "切换到“全部”后才能清空" : undefined}
              >
                <Trash2 size={16} aria-hidden="true" />
                {clearBusy ? "清空中" : "清空邮件"}
              </button>
            </MoreMenu>
          </span>
        </div>
        <PagerSearch
          keyword={keyword}
          onKeywordChange={onKeywordChange}
          onOffsetChange={onOffsetChange}
          placeholder="搜索邮件或邮箱地址"
        />
        <div className="list-tabs" role="group" aria-label="筛选邮件">
          <button type="button" aria-pressed={!unreadOnly} onClick={() => onUnreadOnlyChange(false)}>全部</button>
          <button type="button" aria-pressed={unreadOnly} onClick={() => onUnreadOnlyChange(true)}>未读</button>
        </div>
        <div className="scroll" onKeyDown={handleListKeyDown}>
          {mails.length === 0 && (
            <div className="empty-state">
              <span className="big">{unreadOnly ? "没有未读邮件" : t("inbox.list.empty.head")}</span>
              {!unreadOnly && t("inbox.list.empty.body")}
            </div>
          )}
          {mails.map(renderMailRow)}
        </div>
        <PagerControls
          offset={offset}
          total={total}
          pageSize={pageSize}
          onOffsetChange={onOffsetChange}
          onPageSizeChange={onPageSizeChange}
        />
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
            <MailOpen aria-hidden="true" />
            {t("inbox.empty.head")}
            <small>{t("inbox.empty.hint")}</small>
          </div>
        )}
        {selectedMail && (() => {
          const time = mailTime(selectedMail);
          const sender = parseSender(selectedMail.source);
          const senderName = sender.name || t("inbox.unknownSender");
          return (
          <>
            <div className="detail-head">
              <div className="detail-tools">
                <button type="button" className="ghost icon-btn detail-back" onClick={onCloseMail} aria-label="返回列表">
                  <ArrowLeft size={18} aria-hidden="true" />
                </button>
                <button
                  type="button"
                  className="ghost icon-btn"
                  onClick={() => setDeleteConfirmOpen(true)}
                  disabled={deleteBusy}
                  title={deleteBusy ? t("inbox.detail.deleting") : t("inbox.detail.delete")}
                  aria-label={deleteBusy ? t("inbox.detail.deleting") : t("inbox.detail.delete")}
                >
                  <Trash2 size={17} aria-hidden="true" />
                </button>
              </div>
              <h2>{selectedMail.subject || t("inbox.subject.empty")}</h2>
              <div className="detail-sender">
                <Avatar name={senderName} />
                <div>
                  <strong>{senderName}</strong>
                  {sender.address !== sender.name && <small>{sender.address}</small>}
                  <small>
                    发给 {recipientAddress(selectedMail.address) || selectedMail.mailbox_email}
                  </small>
                </div>
                <time>{fmtFull(time.value, time.source)}</time>
              </div>
            </div>

            {verificationCode && (
              <div className="code-card">
                <div>
                  <small>验证码</small>
                  <strong>{verificationCode}</strong>
                </div>
                <button
                  type="button"
                  className="primary"
                  onClick={() => copyText(verificationCode)
                    .then(() => onCopied(`已复制验证码 ${verificationCode}`))
                    .catch((error) => onError(error instanceof Error ? error.message : String(error)))}
                >
                  复制
                </button>
              </div>
            )}

            <div className="detail-body">
              {selectedMail.html ? (
                /* 邮件 HTML 不可信：不授予 allow-scripts / allow-same-origin，避免脚本读取后台凭据。 */
                <iframe
                  title="mail-html"
                  sandbox="allow-popups allow-popups-to-escape-sandbox"
                  srcDoc={selectedMail.html}
                />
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
                      <span className="size">
                        {" · "}{Math.ceil(item.size / 1024)} {t("size.kb")}
                      </span>
                    ) : null}
                  </a>
                ))}
              </div>
            )}

            {replyUnavailable ? (
              <p className="reply-note">Mailpit 邮箱只能收信，不能回复。</p>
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
