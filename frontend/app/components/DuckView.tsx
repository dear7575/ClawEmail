import {KeyRound, Pencil, Plus, Trash2} from "lucide-react";
import type {DuckMailboxes} from "../hooks/useDuckMailboxes";
import {ALL_SELECT_VALUE, formatServerTime} from "../shared";
import {PageHead} from "./PageHead";
import {PagerControls, PagerSearch} from "./TablePager";
import {Select, SelectContent, SelectItem, SelectTrigger, SelectValue} from "./ui/select";

/** Duck 邮箱页：查看和管理生成记录；生成地址与 Token 管理在弹窗中完成。 */
export function DuckView({duck}: { duck: DuckMailboxes }) {
    const {
        activeDuckAccounts,
        selectedDuckAccountId,
        setDuckPanel,
        visibleDuckAddresses,
        duckAddressTotalCount,
        duckAddressRefreshBusy,
        duckAddressOffset,
        setDuckAddressOffset,
        duckAddressPageSize,
        setDuckAddressPageSize,
        duckAddressKeyword,
        setDuckAddressKeyword,
        duckBusy,
        setDuckAddressToDelete,
        openAiPasswordCopyBusyDuckAddressId,
        handleRefreshDuckAddresses,
        handleCopyDuckOpenAiPassword,
        handleCopyDuckAddress,
        handleOpenDuckAddressEditor,
        handleSelectDuckAccount
    } = duck;
    const hasToken = activeDuckAccounts.length > 0;

    return (
        <>
            <PageHead title="Duck 邮箱">
                {hasToken && (
                    <>
                        <PagerSearch
                            keyword={duckAddressKeyword}
                            onKeywordChange={setDuckAddressKeyword}
                            onOffsetChange={setDuckAddressOffset}
                            disabled={duckBusy}
                            placeholder="搜索 Duck、目标邮箱、备注"
                        />
                        {activeDuckAccounts.length > 1 && (
                            <Select
                                value={selectedDuckAccountId || ALL_SELECT_VALUE}
                                onValueChange={handleSelectDuckAccount}
                            >
                                <SelectTrigger className="toolbar-select" aria-label="按 Token 账号筛选">
                                    <SelectValue/>
                                </SelectTrigger>
                                <SelectContent>
                                    <SelectItem value={ALL_SELECT_VALUE}>全部账号</SelectItem>
                                    {activeDuckAccounts.map((account) => (
                                        <SelectItem key={account.id} value={account.id}>{account.label}</SelectItem>
                                    ))}
                                </SelectContent>
                            </Select>
                        )}
                        <button type="button" onClick={() => setDuckPanel("tokens")}>
                            <KeyRound aria-hidden="true"/>
                            管理 Token
                        </button>
                        <button type="button" className="primary" onClick={() => setDuckPanel("generate")}>
                            <Plus aria-hidden="true"/>
                            生成地址
                        </button>
                    </>
                )}
            </PageHead>

            {!hasToken ? (
                <div className="empty-state">
                    <span className="big">还没有 Duck Token</span>
                    绑定后就能在这里生成和管理 Duck 地址。
                    <div className="hero-actions">
                        <button type="button" className="primary" onClick={() => setDuckPanel("tokens")}>绑定 Token</button>
                    </div>
                </div>
            ) : (
                <>
                    <div className="list-scroll">
                        <div className="duck-row head">
                            <span>Duck 邮箱</span>
                            <span>目标邮箱</span>
                            <span>OpenAI 密码</span>
                            <span>备注</span>
                            <span>创建于</span>
                            <span>操作</span>
                        </div>
                        {visibleDuckAddresses.length === 0 ? (
                            <div className="empty-state">
                                <span className="big">{duckAddressKeyword ? "没有匹配的地址" : "暂无生成记录"}</span>
                                {duckAddressKeyword ? "换个关键词试试。" : "点右上角“生成地址”，新地址会出现在这里。"}
                            </div>
                        ) : visibleDuckAddresses.map((item) => (
                            <div className="duck-row" key={item.id}>
                                <div className="email-cell" data-label="Duck 邮箱">
                                    <button
                                        type="button"
                                        className="email-copy-button"
                                        onClick={() => handleCopyDuckAddress(item)}
                                        title="点击复制 Duck 邮箱"
                                    >
                                        <span className="e">{item.address}</span>
                                    </button>
                                </div>
                                <span className="time-cell" data-label="目标邮箱">{item.forwarding_mailbox_email ?? "—"}</span>
                                <div className="password-cell" data-label="OpenAI 密码">
                                    {item.has_openai_password ? (
                                        <button
                                            type="button"
                                            className="password-copy-button"
                                            onClick={() => handleCopyDuckOpenAiPassword(item)}
                                            disabled={openAiPasswordCopyBusyDuckAddressId === item.id}
                                            title="点击复制 OpenAI 密码"
                                        >
                                            <span className="mono">
                                                {openAiPasswordCopyBusyDuckAddressId === item.id ? "复制中..." : "********"}
                                            </span>
                                        </button>
                                    ) : (
                                        <span className="mono muted">—</span>
                                    )}
                                </div>
                                <span className="time-cell" data-label="备注">{item.note ?? "—"}</span>
                                <span className="time-cell" data-label="创建于">{formatServerTime(item.created_at)}</span>
                                <div className="ops" data-label="操作">
                                    <button
                                        className="icon-btn"
                                        onClick={() => handleOpenDuckAddressEditor(item)}
                                        title="编辑记录"
                                        aria-label="编辑记录"
                                    >
                                        <Pencil size={14} aria-hidden="true"/>
                                    </button>
                                    <button
                                        className="icon-btn danger"
                                        onClick={() => setDuckAddressToDelete(item)}
                                        title="删除"
                                        aria-label="删除"
                                    >
                                        <Trash2 size={14} aria-hidden="true"/>
                                    </button>
                                </div>
                            </div>
                        ))}
                    </div>
                    <footer className="list-foot">
                        <PagerControls
                            offset={duckAddressOffset}
                            total={duckAddressTotalCount}
                            pageSize={duckAddressPageSize}
                            onOffsetChange={setDuckAddressOffset}
                            onPageSizeChange={setDuckAddressPageSize}
                            onRefresh={handleRefreshDuckAddresses}
                            refreshing={duckAddressRefreshBusy}
                            disabled={duckBusy}
                        />
                    </footer>
                </>
            )}
        </>
    );
}
