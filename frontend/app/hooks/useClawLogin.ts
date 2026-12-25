import {useState} from "react";
import {sendConnectionLoginCode, verifyConnectionLoginCode} from "../api";
import {usePrefs} from "../i18n";
import type {Notifier} from "../shared";

const CLAW_LOGIN_NAME_PATTERN = /^[^\s@]+$/;
export const CLAW_LOGIN_DOMAIN = "@163.com";

export function normalizeLoginName(value: string): string {
    const normalized = value.trim().replace(/＠/g, "@").toLowerCase();
    return normalized.endsWith(CLAW_LOGIN_DOMAIN)
        ? normalized.slice(0, -CLAW_LOGIN_DOMAIN.length)
        : normalized;
}

function loginEmailFromName(value: string): string {
    return `${normalizeLoginName(value)}${CLAW_LOGIN_DOMAIN}`;
}

type ClawLoginOptions = Notifier & {
    setBusy: (busy: boolean) => void;
    onBound: () => Promise<unknown>;
};

/** Claw 邮箱验证码绑定流程。 */
export function useClawLogin({setBusy, onBound, showStatus, showError, reportError}: ClawLoginOptions) {
    const {t} = usePrefs();
    const [clawLoginName, setClawLoginName] = useState("");
    const [clawLoginCode, setClawLoginCode] = useState("");
    const [clawCodeSent, setClawCodeSent] = useState(false);

    async function handleSendClawCode() {
        setBusy(true);
        try {
            const loginName = normalizeLoginName(clawLoginName);
            if (!CLAW_LOGIN_NAME_PATTERN.test(loginName)) {
                showError(t("conn.error.emailFormat"));
                return;
            }
            setClawLoginName(loginName);
            await sendConnectionLoginCode(loginEmailFromName(loginName));
            setClawCodeSent(true);
            showStatus(t("flash.code.sent"));
        } catch (err) {
            reportError(err);
        } finally {
            setBusy(false);
        }
    }

    async function handleVerifyClawCode() {
        setBusy(true);
        try {
            const loginName = normalizeLoginName(clawLoginName);
            const code = clawLoginCode.trim();
            if (!CLAW_LOGIN_NAME_PATTERN.test(loginName)) {
                showError(t("conn.error.emailFormat"));
                return;
            }
            if (!/^\d+$/.test(code)) {
                showError(t("conn.error.codeFormat"));
                return;
            }
            setClawLoginName(loginName);
            const result = await verifyConnectionLoginCode(loginEmailFromName(loginName), code);
            setClawLoginCode("");
            setClawCodeSent(false);
            setClawLoginName("");
            showStatus(t("flash.claw.bound", {n: result.syncedMailboxes}));
            await onBound();
        } catch (err) {
            reportError(err);
        } finally {
            setBusy(false);
        }
    }

    return {
        clawLoginName,
        setClawLoginName,
        clawLoginCode,
        setClawLoginCode,
        clawCodeSent,
        handleSendClawCode,
        handleVerifyClawCode
    };
}

export type ClawLogin = ReturnType<typeof useClawLogin>;
