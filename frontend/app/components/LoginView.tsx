import {Mail} from "lucide-react";
import {PrefsBar, usePrefs} from "../i18n";

type LoginViewProps = {
    value: string;
    error: string;
    busy: boolean;
    onChange: (value: string) => void;
    onSubmit: () => void;
};

/** 管理密码登录页。 */
export function LoginView({value, error, busy, onChange, onSubmit}: LoginViewProps) {
    const {t} = usePrefs();
    return (
        <main className="login-shell">
            <PrefsBar variant="login"/>
            <form
                className="login-form"
                onSubmit={(event) => {
                    event.preventDefault();
                    if (value && !busy) onSubmit();
                }}
            >
                <span className="login-mark"><Mail size={24} aria-hidden="true"/></span>
                <h1>登录 ClawEmail</h1>
                <p>统一管理 Claw、Mailpit 和 Duck 邮箱</p>
                <label htmlFor="admin-password">{t("login.field.password")}</label>
                <input
                    id="admin-password"
                    type="password"
                    autoComplete="current-password"
                    autoFocus
                    value={value}
                    placeholder={t("login.placeholder.password")}
                    disabled={busy}
                    onChange={(event) => onChange(event.target.value)}
                />
                {error && <div className="err" role="alert">{error}</div>}
                <button type="submit" className="primary" disabled={busy || !value}>
                    {busy ? t("login.btn.verifying") : t("login.btn.enter")}
                </button>
            </form>
        </main>
    );
}
