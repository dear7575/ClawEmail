import {Pencil, Trash2} from "lucide-react";
import type {Mailbox} from "../api";
import type {DuckMailboxes} from "../hooks/useDuckMailboxes";
import {ALL_SELECT_VALUE, formatServerTime} from "../shared";
import {TablePager} from "./TablePager";
import {Select, SelectContent, SelectItem, SelectTrigger, SelectValue} from "./ui/select";

/** Duck 邮箱页：绑定 Token、生成地址和管理记录。 */
export function DuckView({duck, activeMailboxes}: { duck: DuckMailboxes; activeMailboxes: Mailbox[] }) {
    const {
        activeDuckAccounts,
        selectedDuckAccount,
        visibleDuckAddresses,
        duckAddressTotalCount,
        duckAddressRefreshBusy,
        duckAddressOffset,
        setDuckAddressOffset,
        duckAddressPageSize,
        setDuckAddressPageSize,
        duckAddressKeyword,
        setDuckAddressKeyword,
        duckLabel,
        setDuckLabel,
        duckToken,
        setDuckToken,
        duckForwardingMailbox,
        setDuckForwardingMailbox,
        duckNote,
        setDuckNote,
        duckBusy,
        setDuckAddressToDelete,
        openAiPasswordCopyBusyDuckAddressId,
        handleRefreshDuckAddresses,
        handleCopyDuckOpenAiPassword,
        handleCopyDuckAddress,
        handleOpenDuckAddressEditor,
        handleCreateDuckAccount,
        handleGenerateDuckAddress
    } = duck;

    return (
        <section className="duck-page">
            <div className="duck-bind">
                <div>
                    <strong>绑定 Duck Token</strong>
                    <p>Token 只保存在后端数据库，前端只显示掩码。接口来自 DuckDuckGo Email Protection
                        的非公开地址生成请求。</p>
                </div>
                <input
                    value={duckLabel}
                    onChange={(event) => setDuckLabel(event.target.value)}
                    placeholder="标签，例如 DDG 主账号"
                    disabled={duckBusy}
                />
                <input
                    type="password"
                    value={duckToken}
                    onChange={(event) => setDuckToken(event.target.value)}
                    placeholder="Bearer Token"
                    disabled={duckBusy}
                />
                <button
                    className="primary"
                    onClick={handleCreateDuckAccount}
                    disabled={duckBusy || !duckLabel.trim() || !duckToken.trim()}
                >
                    保存 Token
                </button>
            </div>

            {activeDuckAccounts.length === 0 ? (
                <div className="empty-state">
                    <span className="big">暂无 Duck Token</span>
                    先从 DuckDuckGo 扩展或页面请求里复制 Authorization Bearer Token，然后保存到这里。
                </div>
            ) : (
                <>
                    <div className="duck-generate">
                        <div>
                            <strong>生成 Private Duck Address</strong>
                            <p>{selectedDuckAccount ? `${selectedDuckAccount.label} · ${selectedDuckAccount.token_prefix ?? "********"}···${selectedDuckAccount.token_suffix ?? "****"}` : "请选择 Duck Token"}</p>
                        </div>
                        <Select
                            value={duckForwardingMailbox || ALL_SELECT_VALUE}
                            onValueChange={(value) => setDuckForwardingMailbox(value === ALL_SELECT_VALUE ? "" : value)}
                            disabled={activeMailboxes.length === 0}
                        >
                            <SelectTrigger className="toolbar-select mailbox-select">
                                <SelectValue placeholder="转发目标"/>
                            </SelectTrigger>
                            <SelectContent>
                                {activeMailboxes.map((mailbox) => (
                                    <SelectItem key={mailbox.id}
                                                value={mailbox.email}>{mailbox.email}</SelectItem>
                                ))}
                            </SelectContent>
                        </Select>
                        <input
                            value={duckNote}
                            onChange={(event) => setDuckNote(event.target.value)}
                            placeholder="备注，例如注册用途"
                            disabled={duckBusy}
                        />
                        <button
                            className="primary"
                            onClick={handleGenerateDuckAddress}
                            disabled={duckBusy || !selectedDuckAccount}
                        >
                            {duckBusy ? "生成中" : "生成地址"}
                        </button>
                    </div>
                    <div className="duck-note-line">
                        <span>
                            Duck 邮箱记录：{selectedDuckAccount?.label ?? "未选择 Token"} · {duckAddressTotalCount} 条
                        </span>
                    </div>
                    <TablePager
                        keyword={duckAddressKeyword}
                        onKeywordChange={setDuckAddressKeyword}
                        offset={duckAddressOffset}
                        total={duckAddressTotalCount}
                        pageSize={duckAddressPageSize}
                        onOffsetChange={setDuckAddressOffset}
                        onPageSizeChange={setDuckAddressPageSize}
                        onRefresh={handleRefreshDuckAddresses}
                        refreshing={duckAddressRefreshBusy}
                        disabled={duckBusy}
                        placeholder="搜索 Duck、目标邮箱、备注"
                    />

                    <div className="duck-table">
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
                                <span className="big">暂无生成记录</span>
                                点击“生成地址”后会保存到这里。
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
                </>
            )}
        </section>
    );
}
