import {useState} from "react";
import type {ClawAuthStatus} from "../api";
import {usePrefs} from "../i18n";
import {Button} from "./ui/button";
import {Dialog, DialogContent, DialogDescription, DialogTitle} from "./ui/dialog";
import {Select, SelectContent, SelectItem, SelectTrigger, SelectValue} from "./ui/select";

type Props = {
    open: boolean;
    /** 可以创建邮箱的连接。 */
    connections: ClawAuthStatus[];
    /** 列表当前筛选的连接，作为默认选项。 */
    selectedConnectionId: string;
    onClose: () => void;
    onCreate: (suffix: string, connectionId: string) => Promise<boolean>;
};

/** 新建 Claw 子邮箱。 */
export function CreateMailboxDialog({open, connections, selectedConnectionId, onClose, onCreate}: Props) {
    const {t} = usePrefs();
    const [suffix, setSuffix] = useState("");
    const [pickedId, setPickedId] = useState("");
    const [busy, setBusy] = useState(false);
    const connection = connections.find((item) => item.id === (pickedId || selectedConnectionId)) ?? connections[0];

    function close() {
        if (busy) return;
        setSuffix("");
        setPickedId("");
        onClose();
    }

    async function submit() {
        if (!connection?.id || !suffix || busy) return;
        setBusy(true);
        const created = await onCreate(suffix, connection.id);
        setBusy(false);
        if (!created) return;
        setSuffix("");
        setPickedId("");
        onClose();
    }

    return (
        <Dialog open={open} onOpenChange={(next) => !next && close()}>
            <DialogContent className="form-dialog">
                <form
                    onSubmit={(event) => {
                        event.preventDefault();
                        void submit();
                    }}
                >
                    <div className="confirm-copy">
                        <DialogTitle>新建邮箱</DialogTitle>
                        <DialogDescription>后缀只能用小写字母和数字，最多 32 位。</DialogDescription>
                    </div>
                    <div className="credential-form">
                        {connections.length > 1 && (
                            <label>
                                <span>所属连接</span>
                                <Select value={connection?.id ?? ""} onValueChange={setPickedId} disabled={busy}>
                                    <SelectTrigger className="credential-select-trigger">
                                        <SelectValue/>
                                    </SelectTrigger>
                                    <SelectContent>
                                        {connections.flatMap((item) => item.id ? [
                                            <SelectItem key={item.id} value={item.id}>
                                                {item.label ?? item.userEmail ?? item.workspaceName ?? item.id}
                                            </SelectItem>
                                        ] : [])}
                                    </SelectContent>
                                </Select>
                            </label>
                        )}
                        <label>
                            <span>邮箱地址</span>
                            <span className="composer">
                                <span>{connection?.rootPrefix}.</span>
                                <input
                                    value={suffix}
                                    onChange={(event) => setSuffix(event.target.value.toLowerCase().replace(/[^a-z0-9]/g, ""))}
                                    placeholder={t("mb.placeholder.suffix")}
                                    aria-label="邮箱后缀"
                                    autoComplete="off"
                                    autoFocus
                                    maxLength={32}
                                    disabled={busy}
                                />
                                <span>@{connection?.domain}</span>
                            </span>
                        </label>
                    </div>
                    <div className="confirm-actions">
                        <Button type="button" variant="ghost" onClick={close} disabled={busy}>取消</Button>
                        <Button type="submit" variant="primary" disabled={busy || !suffix || !connection}>
                            {busy ? "创建中" : "创建"}
                        </Button>
                    </div>
                </form>
            </DialogContent>
        </Dialog>
    );
}
