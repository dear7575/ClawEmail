import type {Mailbox} from "../api";
import type {DuckMailboxes} from "../hooks/useDuckMailboxes";
import {ALL_SELECT_VALUE} from "../shared";
import {Button} from "./ui/button";
import {Dialog, DialogContent, DialogDescription, DialogTitle} from "./ui/dialog";
import {Select, SelectContent, SelectItem, SelectTrigger, SelectValue} from "./ui/select";

/** Duck Token 与地址记录的确认、编辑弹窗。 */
export function DuckDialogs({duck, activeMailboxes}: { duck: DuckMailboxes; activeMailboxes: Mailbox[] }) {
    const {
        duckBusy,
        duckAccountToRemove,
        setDuckAccountToRemove,
        duckAccountToUpdate,
        setDuckAccountToUpdate,
        duckAddressToDelete,
        setDuckAddressToDelete,
        duckTokenUpdate,
        setDuckTokenUpdate,
        duckAddressEditorAddress,
        setDuckAddressEditorAddress,
        duckAddressEditorForwardingMailbox,
        setDuckAddressEditorForwardingMailbox,
        duckAddressEditorNote,
        setDuckAddressEditorNote,
        openAiCredentialPasswordInput,
        setOpenAiCredentialPasswordInput,
        duckAddressEditorBusy,
        handleSaveDuckAddressEditor,
        handleDeleteDuckAddress,
        handleDisableDuckAccount,
        handleUpdateDuckAccountToken
    } = duck;

    return (
        <>
            <Dialog
                open={Boolean(duckAccountToRemove)}
                onOpenChange={(open) => {
                    if (!duckBusy && !open) setDuckAccountToRemove(null);
                }}
            >
                {duckAccountToRemove ? (
                    <DialogContent
                        className="confirm-dialog"
                        onEscapeKeyDown={(event) => {
                            if (duckBusy) event.preventDefault();
                        }}
                        onPointerDownOutside={(event) => {
                            if (duckBusy) event.preventDefault();
                        }}
                    >
                        <div className="confirm-copy">
                            <DialogTitle>移除 Duck Token</DialogTitle>
                            <DialogDescription>
                                这会从本地数据库删除该 Token 以及它下面的生成记录。此操作不会调用 DuckDuckGo 远端停用地址。
                            </DialogDescription>
                        </div>
                        <div className="confirm-mail">
                            <strong>{duckAccountToRemove.label}</strong>
                            <span className="mono">
                                {duckAccountToRemove.token_prefix
                                    ? `${duckAccountToRemove.token_prefix}···${duckAccountToRemove.token_suffix}`
                                    : "未保存掩码"}
                            </span>
                        </div>
                        <div className="confirm-actions">
                            <Button
                                variant="ghost"
                                onClick={() => setDuckAccountToRemove(null)}
                                disabled={duckBusy}
                            >
                                取消
                            </Button>
                            <Button
                                variant="danger"
                                onClick={handleDisableDuckAccount}
                                disabled={duckBusy}
                            >
                                {duckBusy ? "删除中..." : "确认删除"}
                            </Button>
                        </div>
                    </DialogContent>
                ) : null}
            </Dialog>

            <Dialog
                open={Boolean(duckAddressToDelete)}
                onOpenChange={(open) => {
                    if (!duckBusy && !open) setDuckAddressToDelete(null);
                }}
            >
                {duckAddressToDelete ? (
                    <DialogContent
                        className="confirm-dialog"
                        onEscapeKeyDown={(event) => {
                            if (duckBusy) event.preventDefault();
                        }}
                        onPointerDownOutside={(event) => {
                            if (duckBusy) event.preventDefault();
                        }}
                    >
                        <div className="confirm-copy">
                            <DialogTitle>删除 Duck 邮箱记录</DialogTitle>
                            <DialogDescription>
                                这只会删除本项目保存的生成记录，不会停用 DuckDuckGo 远端邮箱，也不会影响已经生成邮箱的转发能力。
                            </DialogDescription>
                        </div>
                        <div className="confirm-mail">
                            <strong>{duckAddressToDelete.address}</strong>
                            <span className="mono">
                                目标邮箱：{duckAddressToDelete.forwarding_mailbox_email ?? "未记录"}
                            </span>
                        </div>
                        <div className="confirm-actions">
                            <Button
                                variant="ghost"
                                onClick={() => setDuckAddressToDelete(null)}
                                disabled={duckBusy}
                            >
                                取消
                            </Button>
                            <Button
                                variant="danger"
                                onClick={handleDeleteDuckAddress}
                                disabled={duckBusy}
                            >
                                {duckBusy ? "删除中..." : "确认删除"}
                            </Button>
                        </div>
                    </DialogContent>
                ) : null}
            </Dialog>

            <Dialog
                open={Boolean(duckAddressEditorAddress)}
                onOpenChange={(open) => {
                    if (!duckAddressEditorBusy && !open) setDuckAddressEditorAddress(null);
                }}
            >
                {duckAddressEditorAddress ? (
                    <DialogContent
                        className="credential-dialog"
                        onEscapeKeyDown={(event) => {
                            if (duckAddressEditorBusy) event.preventDefault();
                        }}
                        onPointerDownOutside={(event) => {
                            if (duckAddressEditorBusy) event.preventDefault();
                        }}
                    >
                        <div className="confirm-copy">
                            <DialogTitle>编辑 Duck 邮箱记录</DialogTitle>
                            <DialogDescription>
                                目标邮箱、备注和 OpenAI 密码会一起保存。
                            </DialogDescription>
                        </div>
                        <div className="confirm-mail">
                            <strong>{duckAddressEditorAddress.address}</strong>
                            <span className="mono">
                                当前目标邮箱：{duckAddressEditorAddress.forwarding_mailbox_email ?? "未记录"}
                            </span>
                        </div>
                        <div className="credential-form">
                            <label>
                                <span>目标邮箱</span>
                                <Select
                                    value={duckAddressEditorForwardingMailbox || ALL_SELECT_VALUE}
                                    onValueChange={(value) => setDuckAddressEditorForwardingMailbox(value === ALL_SELECT_VALUE ? "" : value)}
                                    disabled={duckAddressEditorBusy}
                                >
                                    <SelectTrigger className="toolbar-select credential-select-trigger">
                                        <SelectValue placeholder="选择目标邮箱"/>
                                    </SelectTrigger>
                                    <SelectContent>
                                        <SelectItem value={ALL_SELECT_VALUE}>不绑定目标邮箱</SelectItem>
                                        {activeMailboxes.map((mailbox) => (
                                            <SelectItem key={mailbox.id} value={mailbox.email}>{mailbox.email}</SelectItem>
                                        ))}
                                    </SelectContent>
                                </Select>
                            </label>
                            <label>
                                <span>备注</span>
                                <input
                                    value={duckAddressEditorNote}
                                    onChange={(event) => setDuckAddressEditorNote(event.target.value)}
                                    disabled={duckAddressEditorBusy}
                                    maxLength={300}
                                />
                            </label>
                            <label>
                                <span>OpenAI 密码</span>
                                <input
                                    type="text"
                                    value={openAiCredentialPasswordInput}
                                    onChange={(event) => setOpenAiCredentialPasswordInput(event.target.value)}
                                    disabled={duckAddressEditorBusy}
                                    autoFocus
                                    spellCheck={false}
                                />
                            </label>
                        </div>
                        <div className="confirm-actions">
                            <Button
                                variant="ghost"
                                onClick={() => setDuckAddressEditorAddress(null)}
                                disabled={duckAddressEditorBusy}
                            >
                                取消
                            </Button>
                            <Button
                                variant="default"
                                onClick={handleSaveDuckAddressEditor}
                                disabled={duckAddressEditorBusy}
                            >
                                {duckAddressEditorBusy ? "保存中..." : "保存"}
                            </Button>
                        </div>
                    </DialogContent>
                ) : null}
            </Dialog>

            <Dialog
                open={Boolean(duckAccountToUpdate)}
                onOpenChange={(open) => {
                    if (!duckBusy && !open) {
                        setDuckAccountToUpdate(null);
                        setDuckTokenUpdate("");
                    }
                }}
            >
                {duckAccountToUpdate ? (
                    <DialogContent
                        className="confirm-dialog"
                        onEscapeKeyDown={(event) => {
                            if (duckBusy) event.preventDefault();
                        }}
                        onPointerDownOutside={(event) => {
                            if (duckBusy) event.preventDefault();
                        }}
                    >
                        <div className="confirm-copy">
                            <DialogTitle>更新 Duck Token</DialogTitle>
                            <DialogDescription>
                                替换当前保存的 Bearer Token。已有 Duck 邮箱记录会保留，后续生成邮箱会使用新 Token。
                            </DialogDescription>
                        </div>
                        <div className="confirm-mail">
                            <strong>{duckAccountToUpdate.label}</strong>
                            <span className="mono">
                                {duckAccountToUpdate.token_prefix
                                    ? `${duckAccountToUpdate.token_prefix}···${duckAccountToUpdate.token_suffix}`
                                    : "未保存掩码"}
                            </span>
                        </div>
                        <div className="confirm-input">
                            <input
                                type="password"
                                autoFocus
                                value={duckTokenUpdate}
                                onChange={(event) => setDuckTokenUpdate(event.target.value)}
                                placeholder="新的 Bearer Token"
                                disabled={duckBusy}
                            />
                        </div>
                        <div className="confirm-actions">
                            <Button
                                variant="ghost"
                                onClick={() => {
                                    setDuckAccountToUpdate(null);
                                    setDuckTokenUpdate("");
                                }}
                                disabled={duckBusy}
                            >
                                取消
                            </Button>
                            <Button
                                variant="primary"
                                onClick={handleUpdateDuckAccountToken}
                                disabled={duckBusy || !duckTokenUpdate.trim()}
                            >
                                {duckBusy ? "更新中..." : "确认更新"}
                            </Button>
                        </div>
                    </DialogContent>
                ) : null}
            </Dialog>
        </>
    );
}
