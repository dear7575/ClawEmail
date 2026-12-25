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
    const stamp = new Date()
        .toLocaleString("sv-SE", {timeZone: "Asia/Shanghai", hour12: false})
        .slice(0, 19);
    return (
        <main className="login-shell">
            <PrefsBar variant="login"/>
            <section className="stage">
                <div className="brand-row">
                    <span className="mark">C</span>
                    <span className="brand-name">ClawEmail</span>
                    <span className="version">v0.1</span>
                </div>
                <div className="pitch">
                    <h1>
                        {t("login.headline.1")}<br/>
                        <span className="lime">{t("login.headline.2")}</span>
                    </h1>
                    <p>{t("login.pitch")}</p>
                </div>
                <div className="stamp">
                    {t("login.stamp.session")} · {stamp} utc+8
                    <span style={{marginLeft: 14, color: "var(--accent-fg)"}}>● {t("login.stamp.online")}</span>
                </div>
            </section>

            <section className="login-form">
                <div className="field">
                    <label>{t("login.field.password")}</label>
                    <div className="login-password-row">
                        <input
                            type="password"
                            autoFocus
                            value={value}
                            placeholder={t("login.placeholder.password")}
                            disabled={busy}
                            onChange={(event) => onChange(event.target.value)}
                            onKeyDown={(event) => {
                                if (event.key === "Enter") onSubmit();
                            }}
                        />
                        <button
                            className="primary"
                            onClick={() => onSubmit()}
                            disabled={busy || !value}
                        >
                            {busy ? t("login.btn.verifying") : t("login.btn.enter")}
                        </button>
                    </div>
                </div>
                {error && <div className="err" style={{marginTop: 18}}>{error}</div>}
            </section>
        </main>
    );
}
