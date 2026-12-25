import {useEffect, useState} from "react";
import type {RefreshInterval} from "../shared";

const LISTENER_RECONNECT_NOTICE_STORAGE_KEY = "claw.listener.reconnectNotice";
const INBOX_AUTO_REFRESH_STORAGE_KEY = "claw.inbox.autoRefresh";
const LISTENER_STATUS_REFRESH_STORAGE_KEY = "claw.listener.statusRefresh";
const DUCK_ADDRESS_REFRESH_STORAGE_KEY = "claw.duck.addressRefresh";

function readBooleanPreference(key: string, fallback: boolean): boolean {
    if (typeof localStorage === "undefined") return fallback;
    const saved = localStorage.getItem(key);
    if (saved === "true") return true;
    if (saved === "false") return false;
    return fallback;
}

function readRefreshInterval(key: string): RefreshInterval {
    if (typeof localStorage === "undefined") return "manual";
    const saved = localStorage.getItem(key);
    return saved === "30" || saved === "60" || saved === "300" ? saved : "manual";
}

/** 仅保存在当前浏览器的显示与刷新偏好。 */
export function usePreferences() {
    const [showListenerReconnectNotice, setShowListenerReconnectNotice] = useState(() => (
        readBooleanPreference(LISTENER_RECONNECT_NOTICE_STORAGE_KEY, false)
    ));
    const [inboxAutoRefresh, setInboxAutoRefresh] = useState(() => (
        readBooleanPreference(INBOX_AUTO_REFRESH_STORAGE_KEY, true)
    ));
    const [listenerStatusRefreshInterval, setListenerStatusRefreshInterval] =
        useState<RefreshInterval>(() => readRefreshInterval(LISTENER_STATUS_REFRESH_STORAGE_KEY));
    const [duckAddressRefreshInterval, setDuckAddressRefreshInterval] =
        useState<RefreshInterval>(() => readRefreshInterval(DUCK_ADDRESS_REFRESH_STORAGE_KEY));

    useEffect(() => {
        localStorage.setItem(LISTENER_RECONNECT_NOTICE_STORAGE_KEY, String(showListenerReconnectNotice));
    }, [showListenerReconnectNotice]);

    useEffect(() => {
        localStorage.setItem(INBOX_AUTO_REFRESH_STORAGE_KEY, String(inboxAutoRefresh));
    }, [inboxAutoRefresh]);

    useEffect(() => {
        localStorage.setItem(LISTENER_STATUS_REFRESH_STORAGE_KEY, listenerStatusRefreshInterval);
    }, [listenerStatusRefreshInterval]);

    useEffect(() => {
        localStorage.setItem(DUCK_ADDRESS_REFRESH_STORAGE_KEY, duckAddressRefreshInterval);
    }, [duckAddressRefreshInterval]);

    return {
        showListenerReconnectNotice,
        setShowListenerReconnectNotice,
        inboxAutoRefresh,
        setInboxAutoRefresh,
        listenerStatusRefreshInterval,
        setListenerStatusRefreshInterval,
        duckAddressRefreshInterval,
        setDuckAddressRefreshInterval
    };
}

export type Preferences = ReturnType<typeof usePreferences>;
