import {useEffect, useRef} from "react";

const NARROW_SCREEN = "(max-width: 880px)";

/**
 * 手机上让系统返回键先关闭当前打开的层（邮件详情、侧栏、抽屉），而不是直接退出应用。
 *
 * @param depth 当前打开的层数。
 * @param closeTop 关闭最上面一层。
 */
export function useBackToClose(depth: number, closeTop: () => void) {
    // 已写入浏览历史的层数；历史记录里的 layers 与它对应。
    const pushedRef = useRef(0);
    const closeTopRef = useRef(closeTop);

    useEffect(() => {
        closeTopRef.current = closeTop;
    });

    useEffect(() => {
        const pushed = pushedRef.current;
        if (depth > pushed) {
            if (!window.matchMedia(NARROW_SCREEN).matches) return;
            for (let layers = pushed + 1; layers <= depth; layers++) {
                window.history.pushState({layers}, "");
            }
            pushedRef.current = depth;
        } else if (depth < pushed) {
            // 通过页面按钮关闭时，同步退回多出的历史记录。
            pushedRef.current = depth;
            window.history.go(depth - pushed);
        }
    }, [depth]);

    useEffect(() => {
        function handlePopState(event: PopStateEvent) {
            const layers = Number(event.state?.layers ?? 0);
            if (layers >= pushedRef.current) return;
            pushedRef.current = layers;
            closeTopRef.current();
        }

        window.addEventListener("popstate", handlePopState);
        return () => window.removeEventListener("popstate", handlePopState);
    }, []);
}
