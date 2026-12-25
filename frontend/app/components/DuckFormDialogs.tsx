import type {Mailbox} from "../api";
import type {DuckMailboxes} from "../hooks/useDuckMailboxes";
import {MailboxInput} from "./MailboxInput";
import {Button} from "./ui/button";
import {Dialog, DialogContent, DialogDescription, DialogTitle} from "./ui/dialog";
import {Select, SelectContent, SelectItem, SelectTrigger, SelectValue} from "./ui/select";

/** 生成 Duck 地址与管理 Token 的弹窗。 */
export function DuckFormDialogs({duck, activeMailboxes}: { duck: DuckMailboxes; activeMailboxes: Mailbox[] }) {
    const {
        duckBusy,
        duckPanel,
        setDuckPanel,
        activeDuckAccounts,
        generateDuckAccount,
        setGenerateDuckAccountId,
        duckForwardingMailbox,
        setDuckForwardingMailbox,
        duckNote,
        setDuckNote,
        duckLabel,
        setDuckLabel,
        duckToken,
        setDuckToken,
        setDuckAccountToRemove,
        setDuckAccountToUpdate,
        setDuckTokenUpdate,
        handleGenerateDuckAddress,
        handleCreateDuckAccount
    } = duck;

    function close() {
        if (duckBusy) return;
        setDuckPanel(null);
        setGenerateDuckAccountId("");
        setDuckLabel("");
        setDuckToken("");
    }

    return (
        <>
            <Dialog open={duckPanel === "generate"} onOpenChange={(open) => !open && close()}>
                <DialogContent className="form-dialog">
                    <form
                        onSubmit={(event) => {
                            event.preventDefault();
                            if (generateDuckAccount && !duckBusy) void handleGenerateDuckAddress();
                        }}
                    >
                        <div className="confirm-copy">
                            <DialogTitle>生成 Duck 地址</DialogTitle>
                            <DialogDescription>生成后会出现在列表最上面，点一下地址就能复制。</DialogDescription>
                        </div>
                        <div className="credential-form">
                            {activeDuckAccounts.length > 1 && (
                                <label>
                                    <span>使用的 Token</span>
                                    <Select
                                        value={generateDuckAccount?.id ?? ""}
                                        onValueChange={setGenerateDuckAccountId}
                                        disabled={duckBusy}
                                    >
                                        <SelectTrigger className="credential-select-trigger">
                                            <SelectValue/>
                                        </SelectTrigger>
                                        <SelectContent>
                                            {activeDuckAccounts.map((account) => (
                                                <SelectItem key={account.id} value={account.id}>{account.label}</SelectItem>
                                            ))}
                                        </SelectContent>
                                    </Select>
                                </label>
                            )}
                            <label>
                                <span>目标邮箱</span>
                                <MailboxInput
                                    value={duckForwardingMailbox}
                                    onChange={setDuckForwardingMailbox}
                                    mailboxes={activeMailboxes}
                                    placeholder="可输入搜索"
                                    disabled={duckBusy}
                                />
                            </label>
                            <label>
                                <span>备注</span>
                                <input
                                    value={duckNote}
                                    onChange={(event) => setDuckNote(event.target.value)}
                                    placeholder="例如注册用途"
                                    autoComplete="off"
                                    maxLength={300}
                                    disabled={duckBusy}
                                />
                            </label>
                        </div>
                        <div className="confirm-actions">
                            <Button type="button" variant="ghost" onClick={close} disabled={duckBusy}>取消</Button>
                            <Button type="submit" variant="primary" disabled={duckBusy || !generateDuckAccount}>
                                {duckBusy ? "生成中" : "生成地址"}
                            </Button>
                        </div>
                    </form>
                </DialogContent>
            </Dialog>

            <Dialog open={duckPanel === "tokens"} onOpenChange={(open) => !open && close()}>
                <DialogContent className="form-dialog">
                    <form
                        autoComplete="off"
                        onSubmit={(event) => {
                            event.preventDefault();
                            if (duckLabel.trim() && duckToken.trim() && !duckBusy) void handleCreateDuckAccount();
                        }}
                    >
                        <div className="confirm-copy">
                            <DialogTitle>Duck Token</DialogTitle>
                            <DialogDescription>
                                从 DuckDuckGo 扩展或页面请求里复制 Authorization Bearer Token。保存后只显示掩码。
                            </DialogDescription>
                        </div>
                        {activeDuckAccounts.length > 0 && (
                            <ul className="token-list">
                                {activeDuckAccounts.map((account) => (
                                    <li key={account.id}>
                                        <div>
                                            <strong>{account.label}</strong>
                                            <small>
                                                {account.token_prefix
                                                    ? `${account.token_prefix}···${account.token_suffix ?? "****"}`
                                                    : "未保存掩码"}
                                            </small>
                                        </div>
                                        <button
                                            type="button"
                                            disabled={duckBusy}
                                            onClick={() => {
                                                close();
                                                setDuckTokenUpdate("");
                                                setDuckAccountToUpdate(account);
                                            }}
                                        >
                                            更新
                                        </button>
                                        <button
                                            type="button"
                                            className="danger"
                                            disabled={duckBusy}
                                            onClick={() => {
                                                close();
                                                setDuckAccountToRemove(account);
                                            }}
                                        >
                                            删除
                                        </button>
                                    </li>
                                ))}
                            </ul>
                        )}
                        {/* 避免浏览器和密码管理器把登录密码填进 Token。 */}
                        <div className="credential-form">
                            <label>
                                <span>新 Token 的标签</span>
                                <input
                                    name="duck-token-label"
                                    value={duckLabel}
                                    onChange={(event) => setDuckLabel(event.target.value)}
                                    placeholder="例如 DDG 主账号"
                                    autoComplete="off"
                                    data-bwignore="true"
                                    data-1p-ignore="true"
                                    data-lpignore="true"
                                    disabled={duckBusy}
                                />
                            </label>
                            <label>
                                <span>Bearer Token</span>
                                <input
                                    type="password"
                                    name="duck-token"
                                    value={duckToken}
                                    onChange={(event) => setDuckToken(event.target.value)}
                                    autoComplete="new-password"
                                    data-bwignore="true"
                                    data-1p-ignore="true"
                                    data-lpignore="true"
                                    disabled={duckBusy}
                                />
                            </label>
                        </div>
                        <div className="confirm-actions">
                            <Button type="button" variant="ghost" onClick={close} disabled={duckBusy}>关闭</Button>
                            <Button
                                type="submit"
                                variant="primary"
                                disabled={duckBusy || !duckLabel.trim() || !duckToken.trim()}
                            >
                                {duckBusy ? "保存中" : "保存 Token"}
                            </Button>
                        </div>
                    </form>
                </DialogContent>
            </Dialog>
        </>
    );
}
