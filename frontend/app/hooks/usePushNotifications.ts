import {useEffect, useState} from "react";
import {
    deletePushDevice,
    fetchPushState,
    type PushDevice,
    savePushDevice,
    sendTestPush
} from "../api";
import type {Notifier} from "../shared";

/** 页面脚本加载前，浏览器可能已发出安装事件，由 layout 中的脚本暂存。 */
type InstallPromptEvent = Event & { prompt: () => Promise<void> };
declare global {
    interface Window {
        clawInstallPrompt?: InstallPromptEvent | null;
    }
}

/** 本机最近一次登记的设备 ID，用于区分“在别处被移除”和“浏览器更换了推送地址”。 */
const DEVICE_STORAGE_KEY = "claw.pushDevice";

type Options = Notifier & { password: string };

function isStandalone(): boolean {
    return window.matchMedia("(display-mode: standalone)").matches
        || Boolean((navigator as Navigator & { standalone?: boolean }).standalone);
}

/** 当前浏览器不能开启通知的原因；可以开启时返回 null。 */
function unsupportedReason(): string | null {
    if (!window.isSecureContext) return "需要通过 HTTPS 域名打开 ClawEmail 才能开启通知。";
    if (/iPhone|iPad/.test(navigator.userAgent) && !isStandalone()) {
        return "请先在 Safari 的分享菜单里选择“添加到主屏幕”，再从桌面图标打开。";
    }
    if (!("serviceWorker" in navigator) || !("PushManager" in window) || !("Notification" in window)) {
        return "当前浏览器不支持系统通知，安卓手机请使用 Chrome。";
    }
    return null;
}

function deviceLabel(): string {
    const agent = navigator.userAgent;
    const system = /Android/.test(agent) ? "安卓手机"
        : /iPhone/.test(agent) ? "iPhone"
            : /iPad/.test(agent) ? "iPad"
                : /Windows/.test(agent) ? "Windows 电脑"
                    : /Mac/.test(agent) ? "Mac" : "其他设备";
    const browser = /Edg/.test(agent) ? "Edge"
        : /Firefox/.test(agent) ? "Firefox"
            : /Chrome/.test(agent) ? "Chrome" : "浏览器";
    return `${system} · ${isStandalone() ? "桌面应用" : browser}`;
}

function decodeKey(value: string): Uint8Array<ArrayBuffer> {
    const binary = atob(value.replace(/-/g, "+").replace(/_/g, "/"));
    return Uint8Array.from(binary, (char) => char.charCodeAt(0));
}

function usesKey(subscription: PushSubscription, key: Uint8Array): boolean {
    const current = subscription.options.applicationServerKey;
    if (!current) return false;
    const bytes = new Uint8Array(current);
    return bytes.length === key.length && bytes.every((byte, index) => byte === key[index]);
}

/** 与后端相同的设备 ID 算法。 */
async function deviceIdOf(subscription: PushSubscription): Promise<string> {
    const digest = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(subscription.endpoint));
    return Array.from(new Uint8Array(digest), (byte) => byte.toString(16).padStart(2, "0")).join("").slice(0, 32);
}

async function currentSubscription(): Promise<PushSubscription | null> {
    const registration = await navigator.serviceWorker.getRegistration("/");
    return await registration?.pushManager.getSubscription() ?? null;
}

async function register(subscription: PushSubscription): Promise<string> {
    const id = await savePushDevice(subscription.toJSON(), deviceLabel());
    localStorage.setItem(DEVICE_STORAGE_KEY, id);
    return id;
}

/** 管理本机的系统通知，以及安装到桌面。 */
export function usePushNotifications({password, showStatus, reportError}: Options) {
    const [devices, setDevices] = useState<PushDevice[]>([]);
    const [deviceId, setDeviceId] = useState("");
    const [busy, setBusy] = useState(false);
    const [blocked, setBlocked] = useState(false);
    const [installable, setInstallable] = useState(false);
    const [standalone] = useState(isStandalone);
    const [problem] = useState(unsupportedReason);

    useEffect(() => {
        const update = () => setInstallable(Boolean(window.clawInstallPrompt));
        update();
        window.addEventListener("clawinstallchange", update);
        return () => window.removeEventListener("clawinstallchange", update);
    }, []);

    /** 登录后核对本机登记：浏览器更换过推送地址时自动更新，在别处被移除时保持关闭。 */
    async function restore() {
        const state = await fetchPushState();
        setDevices(state.devices);
        if (problem) return;
        setBlocked(Notification.permission === "denied");
        const subscription = await currentSubscription();
        if (!subscription) return;
        const id = await deviceIdOf(subscription);
        if (state.devices.some((device) => device.id === id)) {
            localStorage.setItem(DEVICE_STORAGE_KEY, id);
            setDeviceId(id);
            return;
        }
        const previousId = localStorage.getItem(DEVICE_STORAGE_KEY);
        if (previousId && previousId !== id && usesKey(subscription, decodeKey(state.publicKey))) {
            setDeviceId(await register(subscription));
            setDevices((await fetchPushState()).devices);
            return;
        }
        localStorage.removeItem(DEVICE_STORAGE_KEY);
        await subscription.unsubscribe();
    }

    useEffect(() => {
        if (!password) return;
        restore().catch(reportError);
    }, [password]);

    async function run(task: () => Promise<void>) {
        setBusy(true);
        try {
            await task();
        } catch (err) {
            reportError(err);
        } finally {
            setBusy(false);
        }
    }

    const enable = () => run(async () => {
        const permission = await Notification.requestPermission();
        setBlocked(permission === "denied");
        if (permission !== "granted") return;
        const key = decodeKey((await fetchPushState()).publicKey);
        await navigator.serviceWorker.register("/sw.js");
        const registration = await navigator.serviceWorker.ready;
        let subscription = await registration.pushManager.getSubscription();
        // 服务器更换过密钥（如重建数据库）后，旧订阅无法继续使用。
        if (subscription && !usesKey(subscription, key)) {
            await subscription.unsubscribe();
            subscription = null;
        }
        try {
            subscription ??= await registration.pushManager.subscribe({
                userVisibleOnly: true,
                applicationServerKey: key
            });
        } catch (err) {
            throw new Error(
                `浏览器连不上推送服务，安卓手机请检查谷歌服务和网络（${err instanceof Error ? err.message : String(err)}）`
            );
        }
        const id = await register(subscription);
        setDeviceId(id);
        setDevices((await fetchPushState()).devices);
        showStatus("已开启通知，可以发一条测试通知");
    });

    /** 停止向本机推送；退出登录时传入密码，避免随后清空密码导致请求失败。 */
    async function removeCurrent(adminPassword?: string) {
        const id = deviceId;
        if (!id) return;
        setDeviceId("");
        setDevices((items) => items.filter((device) => device.id !== id));
        localStorage.removeItem(DEVICE_STORAGE_KEY);
        const removal = deletePushDevice(id, adminPassword);
        // 即使服务器暂时无法访问，也要先让本机停止接收。
        await (await currentSubscription())?.unsubscribe();
        await removal;
    }

    const disable = () => run(async () => {
        await removeCurrent();
        showStatus("已关闭本机通知");
    });

    const removeDevice = (id: string) => (id === deviceId ? disable() : run(async () => {
        await deletePushDevice(id);
        setDevices((items) => items.filter((device) => device.id !== id));
    }));

    const test = () => run(async () => {
        try {
            await sendTestPush(deviceId);
        } catch (err) {
            // 推送已失效时服务器会移除登记，重新核对本机状态。
            await restore();
            if (!(await fetchPushState()).devices.some((device) => device.id === deviceId)) setDeviceId("");
            throw err;
        }
        showStatus("测试通知已发出，几秒内应会收到");
        setDevices((await fetchPushState()).devices);
    });

    const install = () => run(async () => {
        const event = window.clawInstallPrompt;
        if (!event) return;
        // 每个安装事件只能使用一次。
        window.clawInstallPrompt = null;
        setInstallable(false);
        await event.prompt();
    });

    return {
        devices, deviceId, busy, blocked, problem, installable, standalone,
        enable, disable, removeDevice, removeCurrent, test, install
    };
}

export type PushNotifications = ReturnType<typeof usePushNotifications>;
