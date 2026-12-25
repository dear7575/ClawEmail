import type {LucideIcon} from "lucide-react";

type Props = {
    icon: LucideIcon;
    title: string;
    description: string;
    /** 右侧状态；不传则不显示。 */
    status?: { active: boolean; label: string };
};

/** 设置与通知页的分组标题。 */
export function PanelHead({icon: Icon, title, description, status}: Props) {
    return (
        <div className="panel-head">
            <span className="panel-icon"><Icon aria-hidden="true"/></span>
            <div>
                <strong>{title}</strong>
                <p>{description}</p>
            </div>
            {status && (
                <span className={`tag ${status.active ? "ok" : "muted"}`}>
                    <span className={`dot ${status.active ? "live" : ""}`}/>
                    {status.label}
                </span>
            )}
        </div>
    );
}
