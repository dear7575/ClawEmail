import type {PageSizeOption} from "./components/TablePager";
import type {Mailbox} from "./api";
import {parseServerTime} from "./time";

export type View = "dashboard" | "connections" | "mailboxes" | "inbucket" | "duck" | "inbox" | "notifications" | "settings";
export type RefreshInterval = "manual" | "30" | "60" | "300";

/** 供各业务 hook 上报操作结果。 */
export type Notifier = {
    showStatus: (message: string) => void;
    showError: (message: string) => void;
    reportError: (err: unknown) => void;
};

export const ALL_SELECT_VALUE = "__all";
export const INBUCKET_CONNECTION_ID = "inbucket";
export const DEFAULT_LIST_PAGE_SIZE: PageSizeOption = 20;
export const REFRESH_INTERVAL_MS: Record<RefreshInterval, number | null> = {
    manual: null,
    "30": 30_000,
    "60": 60_000,
    "300": 300_000
};

/** 判断邮箱是否来自 Inbucket；它没有 Claw 的连接、通讯规则和发信能力。 */
export function isInbucketMailbox(mailbox: Pick<Mailbox, "connection_id">): boolean {
    return mailbox.connection_id === INBUCKET_CONNECTION_ID;
}

export function formatServerTime(value: string | null | undefined): string {
    if (!value) return "—";
    const date = parseServerTime(value);
    if (Number.isNaN(date.getTime())) return value;
    return date.toLocaleString("sv-SE", {hour12: false});
}
