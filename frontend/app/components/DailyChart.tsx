import {useEffect, useId, useRef, useState} from "react";
import type {DailyMailCount} from "../api";

const HEIGHT = 230;
const BASELINE = 196;
const TOP = 26;

/** 把后端返回的 YYYY-MM-DD 显示为“12月25日”，不经过时区换算。 */
function dayLabel(date: string): string {
    const [, month, day] = date.split("-");
    return `${Number(month)}月${Number(day)}日`;
}

/** 最近每天收信数量的曲线，鼠标移动时显示当天数量。 */
export function DailyChart({items}: { items: DailyMailCount[] }) {
    const gradientId = useId();
    const rootRef = useRef<HTMLDivElement>(null);
    const [width, setWidth] = useState(0);
    const [active, setActive] = useState<number | null>(null);

    useEffect(() => {
        const root = rootRef.current;
        if (!root) return;
        const observer = new ResizeObserver(([entry]) => setWidth(entry.contentRect.width));
        observer.observe(root);
        return () => observer.disconnect();
    }, []);

    const peak = Math.max(1, ...items.map((item) => item.count));
    const step = (width - 12) / Math.max(1, items.length - 1);
    const points = items.map((item, index) => ({
        x: 6 + index * step,
        y: BASELINE - (item.count / peak) * (BASELINE - TOP)
    }));
    // 控制点与端点等高，曲线不会超出相邻两天的数值范围。
    const line = points.map((point, index) => {
        if (index === 0) return `M${point.x},${point.y}`;
        const previous = points[index - 1];
        const middle = (previous.x + point.x) / 2;
        return `C${middle},${previous.y} ${middle},${point.y} ${point.x},${point.y}`;
    }).join("");
    const shown = active ?? items.length - 1;
    const marker = points[shown];
    const summary = items.map((item) => `${dayLabel(item.date)} ${item.count} 封`).join("，");

    return (
        <div className="daily-chart" ref={rootRef}>
            {width > 0 && marker && (
                <svg
                    width={width}
                    height={HEIGHT}
                    role="img"
                    aria-label={summary}
                    onPointerMove={(event) => {
                        const x = event.clientX - event.currentTarget.getBoundingClientRect().left;
                        setActive(Math.min(items.length - 1, Math.max(0, Math.round((x - 6) / step))));
                    }}
                    onPointerLeave={() => setActive(null)}
                >
                    <defs>
                        <linearGradient id={gradientId} x1="0" y1="0" x2="0" y2="1">
                            <stop offset="0" stopColor="var(--accent)" stopOpacity="0.28"/>
                            <stop offset="1" stopColor="var(--accent)" stopOpacity="0"/>
                        </linearGradient>
                    </defs>
                    <path d={`M0 ${BASELINE}H${width}`} stroke="var(--line)"/>
                    <path
                        d={`${line}L${points[points.length - 1].x},${BASELINE}L${points[0].x},${BASELINE}Z`}
                        fill={`url(#${gradientId})`}
                    />
                    <path d={line} fill="none" stroke="var(--accent)" strokeWidth="1.8"/>
                    {active !== null && (
                        <path d={`M${marker.x} ${TOP - 8}V${BASELINE}`} stroke="var(--line-strong)"/>
                    )}
                    <circle cx={marker.x} cy={marker.y} r="5" fill="var(--accent)" stroke="var(--card)" strokeWidth="3"/>
                    {active !== null && (
                        <text
                            x={Math.min(width - 60, Math.max(60, marker.x))}
                            y="12"
                            textAnchor="middle"
                            className="value"
                        >
                            {dayLabel(items[active].date)}，{items[active].count} 封
                        </text>
                    )}
                    <text x="0" y="222">{dayLabel(items[0].date)}</text>
                    <text x={width} y="222" textAnchor="end">今天</text>
                </svg>
            )}
        </div>
    );
}
