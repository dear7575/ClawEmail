import {useEffect, useMemo, useState} from "react";
import {
    type ClawAuthStatus,
    createDuckAccount,
    deleteDuckAccount,
    deleteDuckAddress,
    type DuckAccount,
    type DuckAddress,
    fetchDuckAccounts,
    fetchDuckAddresses,
    fetchDuckAddressOpenAiPassword,
    generateDuckAddress,
    type Mailbox,
    updateDuckAccountToken,
    updateDuckAddress,
    updateDuckAddressOpenAiPassword
} from "../api";
import type {PageSizeOption} from "../components/TablePager";
import {ALL_SELECT_VALUE, DEFAULT_LIST_PAGE_SIZE, type Notifier, REFRESH_INTERVAL_MS, type RefreshInterval} from "../shared";
import {copyText} from "../lib/clipboard";

function containsKeyword(value: string | null | undefined, keyword: string): boolean {
    return Boolean(value?.toLowerCase().includes(keyword));
}

function duckAddressMatchesKeyword(address: DuckAddress, keyword: string): boolean {
    return [
        address.address,
        address.local_part,
        address.forwarding_mailbox_email,
        address.note
    ].some((value) => containsKeyword(value, keyword));
}

type DuckMailboxesOptions = Notifier & {
    password: string;
    active: boolean;
    refreshInterval: RefreshInterval;
    activeMailboxes: Mailbox[];
    selectedConnection: ClawAuthStatus | null;
};

/** Duck Token、地址列表和相关弹窗的状态与操作。 */
export function useDuckMailboxes({
    password,
    active,
    refreshInterval,
    activeMailboxes,
    selectedConnection,
    showStatus,
    reportError
}: DuckMailboxesOptions) {
    const [duckAccounts, setDuckAccounts] = useState<DuckAccount[]>([]);
    const [duckAddresses, setDuckAddresses] = useState<DuckAddress[]>([]);
    const [duckAddressTotalCount, setDuckAddressTotalCount] = useState(0);
    const [duckAddressGlobalCount, setDuckAddressGlobalCount] = useState(0);
    const [duckAddressRefreshBusy, setDuckAddressRefreshBusy] = useState(false);
    const [duckAddressOffset, setDuckAddressOffset] = useState(0);
    const [duckAddressPageSize, setDuckAddressPageSize] = useState<PageSizeOption>(DEFAULT_LIST_PAGE_SIZE);
    const [duckAddressKeyword, setDuckAddressKeyword] = useState("");
    const [selectedDuckAccountId, setSelectedDuckAccountId] = useState("");
    const [duckPanel, setDuckPanel] = useState<"generate" | "tokens" | null>(null);
    const [generateDuckAccountId, setGenerateDuckAccountId] = useState("");
    const [duckLabel, setDuckLabel] = useState("");
    const [duckToken, setDuckToken] = useState("");
    const [duckForwardingMailbox, setDuckForwardingMailbox] = useState("");
    const [duckNote, setDuckNote] = useState("");
    const [duckBusy, setDuckBusy] = useState(false);
    const [duckAccountToRemove, setDuckAccountToRemove] = useState<DuckAccount | null>(null);
    const [duckAccountToUpdate, setDuckAccountToUpdate] = useState<DuckAccount | null>(null);
    const [duckAddressToDelete, setDuckAddressToDelete] = useState<DuckAddress | null>(null);
    const [duckTokenUpdate, setDuckTokenUpdate] = useState("");
    const [openAiPasswordCopyBusyDuckAddressId, setOpenAiPasswordCopyBusyDuckAddressId] = useState<number | null>(null);
    const [duckAddressEditorAddress, setDuckAddressEditorAddress] = useState<DuckAddress | null>(null);
    const [duckAddressEditorForwardingMailbox, setDuckAddressEditorForwardingMailbox] = useState("");
    const [duckAddressEditorNote, setDuckAddressEditorNote] = useState("");
    const [openAiCredentialPasswordInput, setOpenAiCredentialPasswordInput] = useState("");
    const [duckAddressEditorBusy, setDuckAddressEditorBusy] = useState(false);

    const activeDuckAccounts = useMemo(
        () => duckAccounts.filter((account) => account.status !== "disabled"),
        [duckAccounts]
    );

    const selectedDuckAccount = useMemo(
        () => duckAccounts.find((account) => account.id === selectedDuckAccountId) ?? null,
        [duckAccounts, selectedDuckAccountId]
    );

    // 生成地址用的 Token：弹窗里选的优先，其次是列表当前筛选的，最后是第一个。
    const generateDuckAccount = useMemo(
        () => activeDuckAccounts.find((account) => account.id === ( generateDuckAccountId || selectedDuckAccountId ))
            ?? activeDuckAccounts[ 0 ]
            ?? null,
        [activeDuckAccounts, generateDuckAccountId, selectedDuckAccountId]
    );

    const visibleDuckAddresses = useMemo(() => {
        return selectedDuckAccount?.id
            ? duckAddresses.filter((address) => address.account_id === selectedDuckAccount.id)
            : duckAddresses;
    }, [duckAddresses, selectedDuckAccount?.id]);

    const lastDuckForwardingMailbox = useMemo(() => {
        const item = duckAddresses
            .filter((address) => (
                address.account_id === generateDuckAccount?.id &&
                address.forwarding_mailbox_email &&
                activeMailboxes.some((mailbox) => mailbox.email === address.forwarding_mailbox_email)
            ))
            .sort((a, b) => b.id - a.id)[ 0 ];
        return item?.forwarding_mailbox_email ?? "";
    }, [activeMailboxes, duckAddresses, generateDuckAccount?.id]);

    const labeledDuckForwardingMailbox = useMemo(() => {
        const label = generateDuckAccount?.label.trim().toLowerCase();
        if (!label || !label.includes("@")) return "";
        return activeMailboxes.find((mailbox) => mailbox.email.toLowerCase() === label)?.email ?? "";
    }, [activeMailboxes, generateDuckAccount?.label]);

    const defaultDuckForwardingMailbox = useMemo(() => {
        if (labeledDuckForwardingMailbox) return labeledDuckForwardingMailbox;
        if (lastDuckForwardingMailbox) return lastDuckForwardingMailbox;
        if (selectedConnection?.id) {
            const rootEmail = selectedConnection.rootPrefix && selectedConnection.domain
                ? `${selectedConnection.rootPrefix}@${selectedConnection.domain}`
                : null;
            const rootMailbox = rootEmail
                ? activeMailboxes.find((mailbox) =>
                    mailbox.connection_id === selectedConnection.id && mailbox.email === rootEmail
                )
                : null;
            return rootMailbox?.email
                ?? activeMailboxes.find((mailbox) => mailbox.connection_id === selectedConnection.id)?.email
                ?? "";
        }
        return activeMailboxes[ 0 ]?.email ?? "";
    }, [activeMailboxes, labeledDuckForwardingMailbox, lastDuckForwardingMailbox, selectedConnection]);

    async function loadDuckAccounts(): Promise<DuckAccount[]> {
        const items = await fetchDuckAccounts();
        setDuckAccounts(items);
        setSelectedDuckAccountId((current) => {
            if (current && items.some((item) => item.id === current && item.status !== "disabled")) return current;
            return "";
        });
        return items;
    }

    async function loadDuckAddresses(accountId = selectedDuckAccountId): Promise<DuckAddress[]> {
        const data = await fetchDuckAddresses({
            accountId: accountId || undefined,
            limit: duckAddressPageSize,
            offset: duckAddressOffset,
            keyword: duckAddressKeyword.trim() || undefined
        });
        const normalizedKeyword = duckAddressKeyword.trim().toLowerCase();
        const hasUnmatchedDuckAddress = Boolean(normalizedKeyword)
            && data.items.some((address) => !duckAddressMatchesKeyword(address, normalizedKeyword));
        const items = normalizedKeyword
            ? data.items.filter((address) => duckAddressMatchesKeyword(address, normalizedKeyword))
            : data.items;
        setDuckAddressTotalCount(
            hasUnmatchedDuckAddress ? items.length : data.total ?? data.count ?? items.length
        );
        setDuckAddresses((current) => {
            if (!accountId) return items;
            // 当前账号的列表由后端分页和搜索结果完全决定，避免旧页数据混入搜索结果。
            const others = duckAddressKeyword.trim()
                ? []
                : current.filter((item) => item.account_id !== accountId);
            return [...items, ...others];
        });
        return items;
    }

    async function loadDuckAddressGlobalCount(): Promise<number> {
        const data = await fetchDuckAddresses({
            limit: 1,
            offset: 0
        });
        const count = data.total ?? data.count ?? data.items.length;
        setDuckAddressGlobalCount(count);
        return count;
    }

    async function handleRefreshDuckAddresses() {
        if (duckBusy || duckAddressRefreshBusy) return;
        setDuckAddressRefreshBusy(true);
        try {
            await Promise.all([
                loadDuckAddresses(selectedDuckAccountId),
                loadDuckAddressGlobalCount()
            ]);
        } catch (err) {
            reportError(err);
        } finally {
            setDuckAddressRefreshBusy(false);
        }
    }

    useEffect(() => {
        if (!password) return;
        loadDuckAccounts()
            .then(() => fetchDuckAddresses({limit: DEFAULT_LIST_PAGE_SIZE, offset: 0}))
            .then((data) => {
                setDuckAddresses(data.items);
                setDuckAddressTotalCount(data.total ?? data.count ?? data.items.length);
                loadDuckAddressGlobalCount().catch(reportError);
            })
            .catch(reportError);
    }, [password]);

    useEffect(() => {
        if (!password || !active) return;
        loadDuckAddresses(selectedDuckAccountId).catch(reportError);
    }, [password, active, selectedDuckAccountId, duckAddressOffset, duckAddressPageSize, duckAddressKeyword]);

    useEffect(() => {
        if (!password || !active) return;
        const intervalMs = REFRESH_INTERVAL_MS[ refreshInterval ];
        if (!intervalMs) return;
        const timer = window.setInterval(() => {
            if (duckBusy || duckAddressRefreshBusy) return;
            handleRefreshDuckAddresses();
        }, intervalMs);
        return () => window.clearInterval(timer);
    }, [
        password,
        active,
        refreshInterval,
        selectedDuckAccountId,
        duckAddressOffset,
        duckAddressPageSize,
        duckAddressKeyword,
        duckBusy,
        duckAddressRefreshBusy
    ]);

    useEffect(() => {
        if (!password || !active) return;
        if (selectedDuckAccountId && activeDuckAccounts.some((account) => account.id === selectedDuckAccountId)) return;
        if (selectedDuckAccountId) {
            setSelectedDuckAccountId("");
        }
    }, [activeDuckAccounts, password, selectedDuckAccountId, active]);

    useEffect(() => {
        setDuckAddressOffset(0);
    }, [selectedDuckAccountId]);

    useEffect(() => {
        if (!password || !active) return;
        if (!defaultDuckForwardingMailbox) return;
        setDuckForwardingMailbox(defaultDuckForwardingMailbox);
    }, [password, active, defaultDuckForwardingMailbox]);

    function handleSelectDuckAccount(value: string) {
        setSelectedDuckAccountId(value === ALL_SELECT_VALUE ? "" : value);
        setDuckAddressOffset(0);
    }

    async function handleCopyDuckOpenAiPassword(address: DuckAddress) {
        if (!address.has_openai_password) return;
        setOpenAiPasswordCopyBusyDuckAddressId(address.id);
        try {
            const passwordValue = await fetchDuckAddressOpenAiPassword(address.id);
            await copyText(passwordValue);
            showStatus("OpenAI 密码已复制");
        } catch (err) {
            reportError(err);
        } finally {
            setOpenAiPasswordCopyBusyDuckAddressId(null);
        }
    }

    function handleCopyDuckAddress(address: DuckAddress) {
        copyText(address.address)
            .then(() => showStatus("Duck 邮箱已复制"))
            .catch(reportError);
    }

    async function handleOpenDuckAddressEditor(address: DuckAddress) {
        setDuckAddressEditorAddress(address);
        setDuckAddressEditorForwardingMailbox(address.forwarding_mailbox_email ?? "");
        setDuckAddressEditorNote(address.note ?? "");
        setOpenAiCredentialPasswordInput("");
        setDuckAddressEditorBusy(true);
        try {
            const passwordValue = address.has_openai_password
                ? await fetchDuckAddressOpenAiPassword(address.id).catch(() => "")
                : "";
            setOpenAiCredentialPasswordInput(passwordValue);
        } catch (err) {
            reportError(err);
        } finally {
            setDuckAddressEditorBusy(false);
        }
    }

    async function handleSaveDuckAddressEditor() {
        if (!duckAddressEditorAddress) return;
        setDuckAddressEditorBusy(true);
        try {
            await updateDuckAddress(duckAddressEditorAddress.id, {
                forwardingMailboxEmail: duckAddressEditorForwardingMailbox || null,
                note: duckAddressEditorNote || null
            });
            const row = await updateDuckAddressOpenAiPassword(duckAddressEditorAddress.id, {
                password: openAiCredentialPasswordInput || null
            });
            setDuckAddresses((items) => items.map((item) => item.id === row.id ? row : item));
            setDuckAddressEditorAddress(null);
            showStatus("Duck 邮箱记录已保存");
        } catch (err) {
            reportError(err);
        } finally {
            setDuckAddressEditorBusy(false);
        }
    }

    async function handleCreateDuckAccount() {
        setDuckBusy(true);
        try {
            const account = await createDuckAccount({
                label: duckLabel.trim(),
                token: duckToken.trim()
            });
            setDuckLabel("");
            setDuckToken("");
            setDuckPanel(null);
            showStatus(`Duck Token 已保存 · ${account.label}`);
            await loadDuckAccounts();
            await loadDuckAddressGlobalCount();
            await loadDuckAddresses(selectedDuckAccountId);
        } catch (err) {
            reportError(err);
        } finally {
            setDuckBusy(false);
        }
    }

    async function handleGenerateDuckAddress() {
        const account = generateDuckAccount;
        if (!account) return;
        setDuckBusy(true);
        try {
            const row = await generateDuckAddress(account.id, {
                forwardingMailboxEmail: duckForwardingMailbox || undefined,
                note: duckNote || undefined
            });
            setDuckNote("");
            setDuckPanel(null);
            setGenerateDuckAccountId("");
            showStatus(`已生成 Duck 邮箱 · ${row.address}`);
            await loadDuckAccounts();
            await loadDuckAddressGlobalCount();
            // 回到能看到新地址的列表：条件有变化时由列表自动重新读取。
            const filteredOut = Boolean(selectedDuckAccountId) && selectedDuckAccountId !== account.id;
            if (filteredOut || duckAddressOffset > 0 || duckAddressKeyword) {
                if (filteredOut) setSelectedDuckAccountId(account.id);
                setDuckAddressOffset(0);
                setDuckAddressKeyword("");
            } else {
                await loadDuckAddresses(selectedDuckAccountId);
            }
        } catch (err) {
            reportError(err);
            await loadDuckAccounts().catch(() => undefined);
        } finally {
            setDuckBusy(false);
        }
    }

    async function handleDeleteDuckAddress() {
        if (!duckAddressToDelete) return;
        const address = duckAddressToDelete;
        setDuckBusy(true);
        try {
            await deleteDuckAddress(address.id);
            setDuckAddressToDelete(null);
            setDuckAddresses((items) => items.filter((item) => item.id !== address.id));
            setDuckAddressTotalCount((count) => Math.max(0, count - 1));
            setDuckAddressGlobalCount((count) => Math.max(0, count - 1));
            showStatus(`Duck 邮箱记录已删除 · ${address.address}`);
        } catch (err) {
            reportError(err);
        } finally {
            setDuckBusy(false);
        }
    }

    async function handleDisableDuckAccount() {
        if (!duckAccountToRemove) return;
        setDuckBusy(true);
        try {
            const removedId = duckAccountToRemove.id;
            await deleteDuckAccount(removedId);
            showStatus(`Duck Token 已删除 · ${duckAccountToRemove.label}`);
            setDuckAccountToRemove(null);
            setDuckAddresses((items) => items.filter((item) => item.account_id !== removedId));
            await loadDuckAccounts();
            await loadDuckAddressGlobalCount();
        } catch (err) {
            reportError(err);
        } finally {
            setDuckBusy(false);
        }
    }

    async function handleUpdateDuckAccountToken() {
        if (!duckAccountToUpdate || !duckTokenUpdate.trim()) return;
        setDuckBusy(true);
        try {
            const account = await updateDuckAccountToken(duckAccountToUpdate.id, duckTokenUpdate.trim());
            setDuckAccountToUpdate(null);
            setDuckTokenUpdate("");
            setDuckAccounts((items) => items.map((item) => item.id === account.id ? account : item));
            showStatus(`Duck Token 已更新 · ${account.label}`);
        } catch (err) {
            reportError(err);
        } finally {
            setDuckBusy(false);
        }
    }

    /** 退出登录时清空账号数据和已打开的弹窗。 */
    function reset() {
        setDuckAccounts([]);
        setDuckAddresses([]);
        setSelectedDuckAccountId("");
        setDuckPanel(null);
        setDuckAccountToUpdate(null);
        setDuckAddressEditorAddress(null);
    }

    return {
        activeDuckAccounts,
        selectedDuckAccount,
        duckPanel,
        setDuckPanel,
        generateDuckAccount,
        setGenerateDuckAccountId,
        visibleDuckAddresses,
        duckAddressTotalCount,
        duckAddressGlobalCount,
        duckAddressRefreshBusy,
        duckAddressOffset,
        setDuckAddressOffset,
        duckAddressPageSize,
        setDuckAddressPageSize,
        duckAddressKeyword,
        setDuckAddressKeyword,
        selectedDuckAccountId,
        duckLabel,
        setDuckLabel,
        duckToken,
        setDuckToken,
        duckForwardingMailbox,
        setDuckForwardingMailbox,
        duckNote,
        setDuckNote,
        duckBusy,
        duckAccountToRemove,
        setDuckAccountToRemove,
        duckAccountToUpdate,
        setDuckAccountToUpdate,
        duckAddressToDelete,
        setDuckAddressToDelete,
        duckTokenUpdate,
        setDuckTokenUpdate,
        openAiPasswordCopyBusyDuckAddressId,
        duckAddressEditorAddress,
        setDuckAddressEditorAddress,
        duckAddressEditorForwardingMailbox,
        setDuckAddressEditorForwardingMailbox,
        duckAddressEditorNote,
        setDuckAddressEditorNote,
        openAiCredentialPasswordInput,
        setOpenAiCredentialPasswordInput,
        duckAddressEditorBusy,
        handleSelectDuckAccount,
        handleRefreshDuckAddresses,
        handleCopyDuckOpenAiPassword,
        handleCopyDuckAddress,
        handleOpenDuckAddressEditor,
        handleSaveDuckAddressEditor,
        handleCreateDuckAccount,
        handleGenerateDuckAddress,
        handleDeleteDuckAddress,
        handleDisableDuckAccount,
        handleUpdateDuckAccountToken,
        reset
    };
}

export type DuckMailboxes = ReturnType<typeof useDuckMailboxes>;
