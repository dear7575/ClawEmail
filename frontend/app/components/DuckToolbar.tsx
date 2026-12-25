import type {DuckMailboxes} from "../hooks/useDuckMailboxes";
import {ALL_SELECT_VALUE} from "../shared";
import {Select, SelectContent, SelectItem, SelectTrigger, SelectValue} from "./ui/select";

/** Duck 邮箱页顶部的 Token 筛选与管理按钮。 */
export function DuckToolbar({duck}: { duck: DuckMailboxes }) {
    const {
        activeDuckAccounts,
        selectedDuckAccount,
        selectedDuckAccountId,
        duckBusy,
        setDuckAccountToRemove,
        setDuckAccountToUpdate,
        setDuckTokenUpdate,
        handleSelectDuckAccount
    } = duck;

    if (activeDuckAccounts.length === 0) return null;
    return (
        <>
            <Select
                value={selectedDuckAccountId || ALL_SELECT_VALUE}
                onValueChange={handleSelectDuckAccount}
            >
                <SelectTrigger className="toolbar-select">
                    <SelectValue placeholder="全部 Duck Token"/>
                </SelectTrigger>
                <SelectContent>
                    <SelectItem value={ALL_SELECT_VALUE}>全部 Duck Token</SelectItem>
                    {activeDuckAccounts.map((account) => (
                        <SelectItem key={account.id} value={account.id}>
                            {account.label}
                        </SelectItem>
                    ))}
                </SelectContent>
            </Select>
            {selectedDuckAccount && (
                <>
                    <button
                        onClick={() => {
                            setDuckAccountToUpdate(selectedDuckAccount);
                            setDuckTokenUpdate("");
                        }}
                        disabled={duckBusy}
                    >
                        更新当前 Token
                    </button>
                    <button
                        className="danger"
                        onClick={() => setDuckAccountToRemove(selectedDuckAccount)}
                        disabled={duckBusy}
                    >
                        删除当前 Token
                    </button>
                </>
            )}
        </>
    );
}
