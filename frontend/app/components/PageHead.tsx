import type {ReactNode} from "react";

/** 页面标题栏：固定在面板顶部，不随内容滚动。 */
export function PageHead({title, children}: { title: string; children?: ReactNode }) {
    return (
        <header className="work-head">
            <h1 className="h-display">{title}</h1>
            {children && <div className="actions">{children}</div>}
        </header>
    );
}
